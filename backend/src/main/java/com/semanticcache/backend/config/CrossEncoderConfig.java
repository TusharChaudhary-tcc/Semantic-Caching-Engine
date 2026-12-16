package com.semanticcache.backend.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration properties for Stage-2 in-process Cross-Encoder Dual-Verification
 * (Query-Equivalence + Answer-Entailment).
 */
@Configuration
public class CrossEncoderConfig {

    private final boolean enabled;
    private final String modelPath;
    private final String vocabPath;
    private final String tokenizerJsonPath;
    private final boolean symmetric;
    private final float threshold;
    private final float stage1Threshold;
    private final int topK;
    private final int maxSequenceLength;
    private final boolean failOnMissingModel;

    private final boolean answerEnabled;
    private final String answerModelPath;
    private final String answerTokenizerJsonPath;
    private final float answerThreshold;
    private final float answerStage1Threshold;

    public CrossEncoderConfig(
            boolean enabled,
            String modelPath,
            String vocabPath,
            float threshold,
            float stage1Threshold,
            int topK,
            int maxSequenceLength,
            boolean failOnMissingModel
    ) {
        this(enabled, modelPath, vocabPath, "models/tokenizer.json", false,
                threshold, stage1Threshold, topK, maxSequenceLength, failOnMissingModel,
                false, "models/answer-verifier.onnx", "models/answer-verifier-tokenizer.json",
                0.90f, 0.75f);
    }

    public CrossEncoderConfig(
            boolean enabled,
            String modelPath,
            String vocabPath,
            String tokenizerJsonPath,
            boolean symmetric,
            float threshold,
            float stage1Threshold,
            int topK,
            int maxSequenceLength,
            boolean failOnMissingModel
    ) {
        this(enabled, modelPath, vocabPath, tokenizerJsonPath, symmetric,
                threshold, stage1Threshold, topK, maxSequenceLength, failOnMissingModel,
                false, "models/answer-verifier.onnx", "models/answer-verifier-tokenizer.json",
                0.90f, 0.75f);
    }

    @Autowired
    public CrossEncoderConfig(
            @Value("${cache.cross-encoder.enabled:true}") boolean enabled,
            @Value("${cache.cross-encoder.model-path:models/cross-encoder.onnx}") String modelPath,
            @Value("${cache.cross-encoder.vocab-path:models/vocab.txt}") String vocabPath,
            @Value("${cache.cross-encoder.tokenizer-path:models/tokenizer.json}") String tokenizerJsonPath,
            @Value("${cache.cross-encoder.symmetric:true}") boolean symmetric,
            @Value("${cache.cross-encoder.threshold:0.85}") float threshold,
            @Value("${cache.cross-encoder.stage1-threshold:0.75}") float stage1Threshold,
            @Value("${cache.cross-encoder.top-k:3}") int topK,
            @Value("${cache.cross-encoder.max-sequence-length:256}") int maxSequenceLength,
            @Value("${cache.cross-encoder.fail-on-missing-model:false}") boolean failOnMissingModel,
            @Value("${cache.cross-encoder.answer-enabled:true}") boolean answerEnabled,
            @Value("${cache.cross-encoder.answer-model-path:models/answer-verifier.onnx}") String answerModelPath,
            @Value("${cache.cross-encoder.answer-tokenizer-path:models/answer-verifier-tokenizer.json}") String answerTokenizerJsonPath,
            @Value("${cache.cross-encoder.answer-threshold:0.90}") float answerThreshold,
            @Value("${cache.cross-encoder.answer-stage1-threshold:0.75}") float answerStage1Threshold
    ) {
        validateUnitInterval(threshold, "cache.cross-encoder.threshold");
        validateUnitInterval(stage1Threshold, "cache.cross-encoder.stage1-threshold");
        validateUnitInterval(answerThreshold, "cache.cross-encoder.answer-threshold");
        validateUnitInterval(answerStage1Threshold, "cache.cross-encoder.answer-stage1-threshold");
        if (topK <= 0 || topK > 20) {
            throw new IllegalArgumentException("cache.cross-encoder.top-k must be between 1 and 20");
        }
        if (maxSequenceLength < 16 || maxSequenceLength > 512) {
            throw new IllegalArgumentException("cache.cross-encoder.max-sequence-length must be between 16 and 512");
        }

        this.enabled = enabled;
        this.modelPath = modelPath;
        this.vocabPath = vocabPath;
        this.tokenizerJsonPath = tokenizerJsonPath;
        this.symmetric = symmetric;
        this.threshold = threshold;
        this.stage1Threshold = stage1Threshold;
        this.topK = topK;
        this.maxSequenceLength = maxSequenceLength;
        this.failOnMissingModel = failOnMissingModel;
        this.answerEnabled = answerEnabled;
        this.answerModelPath = answerModelPath;
        this.answerTokenizerJsonPath = answerTokenizerJsonPath;
        this.answerThreshold = answerThreshold;
        this.answerStage1Threshold = answerStage1Threshold;
    }

    private static void validateUnitInterval(float value, String name) {
        if (!Float.isFinite(value) || value < 0.0f || value > 1.0f) {
            throw new IllegalArgumentException(name + " must be between 0.0 and 1.0");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getModelPath() {
        return modelPath;
    }

    public String getVocabPath() {
        return vocabPath;
    }

    public String getTokenizerJsonPath() {
        return tokenizerJsonPath;
    }

    public boolean isSymmetric() {
        return symmetric;
    }

    public float getThreshold() {
        return threshold;
    }

    public float getStage1Threshold() {
        return stage1Threshold;
    }

    public int getTopK() {
        return topK;
    }

    public int getMaxSequenceLength() {
        return maxSequenceLength;
    }

    public boolean isFailOnMissingModel() {
        return failOnMissingModel;
    }

    public boolean isAnswerEnabled() {
        return answerEnabled;
    }

    public String getAnswerModelPath() {
        return answerModelPath;
    }

    public String getAnswerTokenizerJsonPath() {
        return answerTokenizerJsonPath;
    }

    public float getAnswerThreshold() {
        return answerThreshold;
    }

    public float getAnswerStage1Threshold() {
        return answerStage1Threshold;
    }
}
