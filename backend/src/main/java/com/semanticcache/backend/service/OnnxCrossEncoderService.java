package com.semanticcache.backend.service;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.semanticcache.backend.config.CrossEncoderConfig;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * In-process Stage-2 Cross-Encoder powered by ONNX Runtime Java.
 * Supports universal HuggingFace {@code tokenizer.json} (RoBERTa BPE, BGE, DeBERTa, BERT)
 * via DJL Tokenizers with fallback to pure-Java {@link WordPieceTokenizer} ({@code vocab.txt}),
 * plus optional bidirectional symmetric scoring: 0.5 * (score(q, c) + score(c, q)).
 */
@Service
public class OnnxCrossEncoderService implements CrossEncoderService, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OnnxCrossEncoderService.class);

    private final CrossEncoderConfig config;
    private OrtEnvironment environment;
    private OrtSession session;
    private HuggingFaceTokenizer hfTokenizer;
    private WordPieceTokenizer wordPieceTokenizer;
    private volatile boolean available = false;

    public OnnxCrossEncoderService(CrossEncoderConfig config) {
        this.config = Objects.requireNonNull(config, "config must not be null");
    }

    @PostConstruct
    public void init() {
        if (!config.isEnabled()) {
            log.info("Stage-2 Cross-Encoder is disabled via configuration.");
            return;
        }

        Path modelPath = Path.of(config.getModelPath());
        Path tokenizerJsonPath = Path.of(config.getTokenizerJsonPath());
        Path vocabPath = Path.of(config.getVocabPath());

        boolean hasHfTokenizer = Files.exists(tokenizerJsonPath);
        boolean hasWordPiece = Files.exists(vocabPath);

        if (!Files.exists(modelPath) || (!hasHfTokenizer && !hasWordPiece)) {
            String message = String.format(
                    "Stage-2 Cross-Encoder artifacts not found (model=%s, tokenizerJson=%s, vocab=%s). Stage-2 verification will be bypassed.",
                    modelPath.toAbsolutePath(), tokenizerJsonPath.toAbsolutePath(), vocabPath.toAbsolutePath()
            );
            if (config.isFailOnMissingModel()) {
                throw new IllegalStateException(message);
            }
            log.warn(message);
            return;
        }

        try {
            if (hasHfTokenizer) {
                Map<String, String> tokOptions = Map.of(
                        "maxLength", String.valueOf(config.getMaxSequenceLength()),
                        "truncation", "LONGEST_FIRST"
                );
                this.hfTokenizer = HuggingFaceTokenizer.newInstance(tokenizerJsonPath, tokOptions);
            } else {
                this.wordPieceTokenizer = WordPieceTokenizer.fromVocabFile(vocabPath);
            }
            this.environment = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions options = new OrtSession.SessionOptions();
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            this.session = environment.createSession(modelPath.toString(), options);
            this.available = true;
            log.info("Stage-2 Cross-Encoder ONNX model loaded successfully from [{}] (tokenizer={}, symmetric={})",
                    modelPath, hasHfTokenizer ? "HuggingFaceTokenizer" : "WordPieceTokenizer", config.isSymmetric());
        } catch (IOException | OrtException e) {
            this.available = false;
            if (config.isFailOnMissingModel()) {
                throw new IllegalStateException("Failed to initialize ONNX Cross-Encoder", e);
            }
            log.error("Failed to initialize ONNX Cross-Encoder; falling back to Stage-1 only.", e);
        }
    }

    @Override
    public boolean isAvailable() {
        return available && session != null && (hfTokenizer != null || wordPieceTokenizer != null);
    }

    @Override
    public float score(String query, String candidatePrompt) {
        if (query == null || query.isBlank() || candidatePrompt == null || candidatePrompt.isBlank()) {
            throw new IllegalArgumentException("query and candidatePrompt must not be null or blank");
        }
        if (!isAvailable()) {
            throw new IllegalStateException("CrossEncoderService is not available (model not loaded)");
        }

        String q = query.trim();
        String c = candidatePrompt.trim();
        float forward = scoreSingleDirection(q, c);
        if (!config.isSymmetric() || q.equals(c)) {
            return forward;
        }
        float reverse = scoreSingleDirection(c, q);
        return 0.5f * (forward + reverse);
    }

    private float scoreSingleDirection(String textA, String textB) {
        long[] inputIds;
        long[] attentionMask;
        long[] tokenTypeIds;

        if (hfTokenizer != null) {
            Encoding encoding = hfTokenizer.encode(textA, textB);
            inputIds = truncate(encoding.getIds(), config.getMaxSequenceLength());
            attentionMask = truncate(encoding.getAttentionMask(), config.getMaxSequenceLength());
            long[] rawTypeIds = encoding.getTypeIds();
            tokenTypeIds = rawTypeIds != null ? truncate(rawTypeIds, config.getMaxSequenceLength()) : new long[inputIds.length];
        } else {
            WordPieceTokenizer.EncodingResult encoding =
                    wordPieceTokenizer.encodePair(textA, textB, config.getMaxSequenceLength());
            inputIds = encoding.inputIds();
            attentionMask = encoding.attentionMask();
            tokenTypeIds = encoding.tokenTypeIds();
        }

        long seqLen = inputIds.length;
        long[] shape = new long[]{1L, seqLen};

        try (OnnxTensor inputIdsTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(inputIds), shape);
             OnnxTensor attentionMaskTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(attentionMask), shape);
             OnnxTensor tokenTypeIdsTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(tokenTypeIds), shape)) {

            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", inputIdsTensor);
            inputs.put("attention_mask", attentionMaskTensor);
            if (session.getInputNames().contains("token_type_ids")) {
                inputs.put("token_type_ids", tokenTypeIdsTensor);
            }

            try (OrtSession.Result result = session.run(inputs)) {
                Object outputValue = result.get(0).getValue();
                return extractProbability(outputValue);
            }
        } catch (OrtException e) {
            throw new IllegalStateException("ONNX Cross-Encoder inference failed", e);
        }
    }

    private static long[] truncate(long[] arr, int maxLen) {
        return arr.length <= maxLen ? arr : Arrays.copyOf(arr, maxLen);
    }

    static float extractProbability(Object outputValue) {
        if (outputValue instanceof float[][] matrix && matrix.length > 0 && matrix[0].length > 0) {
            if (matrix[0].length >= 2) {
                return softmaxPositive(matrix[0][0], matrix[0][1]);
            }
            return sigmoid(matrix[0][0]);
        }
        if (outputValue instanceof float[] array && array.length > 0) {
            if (array.length >= 2) {
                return softmaxPositive(array[0], array[1]);
            }
            return sigmoid(array[0]);
        }
        throw new IllegalStateException("Unexpected ONNX output tensor type: "
                + (outputValue != null ? outputValue.getClass().getName() : "null"));
    }

    static float sigmoid(float logit) {
        return (float) (1.0 / (1.0 + Math.exp(-logit)));
    }

    static float softmaxPositive(float negLogit, float posLogit) {
        float max = Math.max(negLogit, posLogit);
        double expNeg = Math.exp(negLogit - max);
        double expPos = Math.exp(posLogit - max);
        return (float) (expPos / (expNeg + expPos));
    }

    @PreDestroy
    @Override
    public void close() {
        available = false;
        if (hfTokenizer != null) {
            hfTokenizer.close();
        }
        if (session != null) {
            try {
                session.close();
            } catch (OrtException e) {
                log.warn("Error closing ONNX session", e);
            }
        }
    }
}
