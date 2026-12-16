package com.semanticcache.backend.service;

import com.semanticcache.backend.config.CrossEncoderConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnnxCrossEncoderServiceTest {

    @Test
    @DisplayName("extractProbability handles 1-logit sigmoid and 2-logit softmax")
    void extractProbabilityHandlesBothShapes() {
        float p1 = OnnxCrossEncoderService.extractProbability(new float[][]{{0.0f}});
        assertEquals(0.5f, p1, 1e-5f);

        float p2 = OnnxCrossEncoderService.extractProbability(new float[][]{{0.0f, 2.0f}});
        assertTrue(p2 > 0.85f && p2 < 0.90f);
    }

    @Test
    @DisplayName("Live ONNX quora-distilroberta-base scores paraphrases high, traps low, and is symmetric")
    void liveOnnxSymmetricVerification() {
        Path modelPath = Path.of("models/cross-encoder.onnx");
        Path tokPath = Path.of("models/tokenizer.json");
        if (!Files.exists(modelPath) || !Files.exists(tokPath)) {
            return;
        }

        CrossEncoderConfig cfg = new CrossEncoderConfig(
                true,
                modelPath.toString(),
                "models/vocab.txt",
                tokPath.toString(),
                true,
                0.85f,
                0.75f,
                3,
                256,
                true
        );

        try (OnnxCrossEncoderService service = new OnnxCrossEncoderService(cfg)) {
            service.init();
            assertTrue(service.isAvailable());

            String q = "How do I reset my password?";
            String paraphrase = "I forgot my password, how can I reset it?";
            String trap = "What is a good password strength?";

            float hitScore = service.score(q, paraphrase);
            float reverseHitScore = service.score(paraphrase, q);
            float trapScore = service.score(q, trap);

            assertTrue(hitScore >= 0.85f, "Expected paraphrase >= 0.85 but got " + hitScore);
            assertTrue(trapScore <= 0.05f, "Expected trap <= 0.05 but got " + trapScore);
            assertEquals(hitScore, reverseHitScore, 1e-6f, "Symmetric scoring must be order-invariant");
        }
    }
}
