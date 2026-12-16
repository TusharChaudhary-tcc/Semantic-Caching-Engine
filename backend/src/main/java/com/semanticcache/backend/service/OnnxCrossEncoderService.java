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
 * Supports Dual-Verification:
 * 1) Primary Query-Equivalence (e.g., quora-distilroberta-base with optional bidirectional symmetry)
 * 2) Secondary Answer-Entailment (e.g., ms-marco-MiniLM-L-6-v2 scoring (query, cachedAnswer))
 */
@Service
public class OnnxCrossEncoderService implements CrossEncoderService, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(OnnxCrossEncoderService.class);

    private record ModelBundle(
            OrtSession session,
            HuggingFaceTokenizer hfTokenizer,
            WordPieceTokenizer wordPieceTokenizer
    ) implements AutoCloseable {
        @Override
        public void close() {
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

    private final CrossEncoderConfig config;
    private OrtEnvironment environment;
    private volatile ModelBundle primaryModel;
    private volatile ModelBundle answerModel;

    public OnnxCrossEncoderService(CrossEncoderConfig config) {
        this.config = Objects.requireNonNull(config, "config must not be null");
    }

    @PostConstruct
    public void init() {
        if (!config.isEnabled()) {
            log.info("Stage-2 Cross-Encoder is disabled via configuration.");
            return;
        }

        this.environment = OrtEnvironment.getEnvironment();
        this.primaryModel = loadBundle(
                "Primary Query-Equivalence",
                Path.of(config.getModelPath()),
                Path.of(config.getTokenizerJsonPath()),
                Path.of(config.getVocabPath()),
                config.isFailOnMissingModel()
        );

        if (config.isAnswerEnabled()) {
            this.answerModel = loadBundle(
                    "Secondary Answer-Entailment",
                    Path.of(config.getAnswerModelPath()),
                    Path.of(config.getAnswerTokenizerJsonPath()),
                    Path.of(config.getVocabPath()),
                    false
            );
        }
    }

    private ModelBundle loadBundle(
            String label,
            Path modelPath,
            Path tokenizerJsonPath,
            Path vocabPath,
            boolean failOnMissing
    ) {
        boolean hasHfTokenizer = Files.exists(tokenizerJsonPath);
        boolean hasWordPiece = Files.exists(vocabPath);

        if (!Files.exists(modelPath) || (!hasHfTokenizer && !hasWordPiece)) {
            String message = String.format(
                    "%s ONNX artifacts not found (model=%s, tokenizerJson=%s, vocab=%s).",
                    label, modelPath.toAbsolutePath(), tokenizerJsonPath.toAbsolutePath(), vocabPath.toAbsolutePath()
            );
            if (failOnMissing) {
                throw new IllegalStateException(message);
            }
            log.warn("{} Verification for this stage will be bypassed.", message);
            return null;
        }

        try {
            HuggingFaceTokenizer hfTok = null;
            WordPieceTokenizer wpTok = null;
            if (hasHfTokenizer) {
                Map<String, String> tokOptions = Map.of(
                        "maxLength", String.valueOf(config.getMaxSequenceLength()),
                        "truncation", "LONGEST_FIRST"
                );
                hfTok = HuggingFaceTokenizer.newInstance(tokenizerJsonPath, tokOptions);
            } else {
                wpTok = WordPieceTokenizer.fromVocabFile(vocabPath);
            }
            OrtSession.SessionOptions options = new OrtSession.SessionOptions();
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            OrtSession session = environment.createSession(modelPath.toString(), options);
            log.info("{} ONNX model loaded successfully from [{}] (tokenizer={})",
                    label, modelPath, hasHfTokenizer ? "HuggingFaceTokenizer" : "WordPieceTokenizer");
            return new ModelBundle(session, hfTok, wpTok);
        } catch (IOException | OrtException e) {
            if (failOnMissing) {
                throw new IllegalStateException("Failed to initialize " + label + " ONNX model", e);
            }
            log.error("Failed to initialize {} ONNX model; bypassing.", label, e);
            return null;
        }
    }

    @Override
    public boolean isAvailable() {
        return primaryModel != null;
    }

    @Override
    public boolean isAnswerVerificationAvailable() {
        return answerModel != null;
    }

    @Override
    public float score(String query, String candidatePrompt) {
        if (query == null || query.isBlank() || candidatePrompt == null || candidatePrompt.isBlank()) {
            throw new IllegalArgumentException("query and candidatePrompt must not be null or blank");
        }
        ModelBundle bundle = this.primaryModel;
        if (bundle == null) {
            throw new IllegalStateException("CrossEncoderService is not available (model not loaded)");
        }

        String q = query.trim();
        String c = candidatePrompt.trim();
        float forward = runOnnxInference(bundle, q, c);
        if (!config.isSymmetric() || q.equals(c)) {
            return forward;
        }
        float reverse = runOnnxInference(bundle, c, q);
        return 0.5f * (forward + reverse);
    }

    @Override
    public float scoreAnswer(String query, String cachedAnswer) {
        if (query == null || query.isBlank() || cachedAnswer == null || cachedAnswer.isBlank()) {
            return 0.0f;
        }
        ModelBundle bundle = this.answerModel;
        if (bundle == null) {
            return 0.0f;
        }
        // Answer-Entailment (query, cachedAnswer) is inherently asymmetric
        return runOnnxInference(bundle, query.trim(), cachedAnswer.trim());
    }

    private float runOnnxInference(ModelBundle bundle, String textA, String textB) {
        long[] inputIds;
        long[] attentionMask;
        long[] tokenTypeIds;

        if (bundle.hfTokenizer() != null) {
            Encoding encoding = bundle.hfTokenizer().encode(textA, textB);
            inputIds = truncate(encoding.getIds(), config.getMaxSequenceLength());
            attentionMask = truncate(encoding.getAttentionMask(), config.getMaxSequenceLength());
            long[] rawTypeIds = encoding.getTypeIds();
            tokenTypeIds = rawTypeIds != null ? truncate(rawTypeIds, config.getMaxSequenceLength()) : new long[inputIds.length];
        } else {
            WordPieceTokenizer.EncodingResult encoding =
                    bundle.wordPieceTokenizer().encodePair(textA, textB, config.getMaxSequenceLength());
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
            if (bundle.session().getInputNames().contains("token_type_ids")) {
                inputs.put("token_type_ids", tokenTypeIdsTensor);
            }

            try (OrtSession.Result result = bundle.session().run(inputs)) {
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
        if (primaryModel != null) {
            primaryModel.close();
            primaryModel = null;
        }
        if (answerModel != null) {
            answerModel.close();
            answerModel = null;
        }
    }
}
