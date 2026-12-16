package com.semanticcache.backend.service;

import com.semanticcache.backend.config.CacheConfig;
import com.semanticcache.backend.config.CrossEncoderConfig;
import com.semanticcache.backend.dto.CacheLookupResult;
import com.semanticcache.backend.dto.SearchFilter;
import com.semanticcache.backend.dto.SearchResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    @DisplayName("Live ONNX Dual-Verification verifies paraphrases, entails cached answers, and rejects traps")
    void liveOnnxDualVerification() {
        Path modelPath = Path.of("models/cross-encoder.onnx");
        Path tokPath = Path.of("models/tokenizer.json");
        Path ansModelPath = Path.of("models/answer-verifier.onnx");
        Path ansTokPath = Path.of("models/answer-verifier-tokenizer.json");
        if (!Files.exists(modelPath) || !Files.exists(tokPath)) {
            return;
        }

        boolean hasAnswerModel = Files.exists(ansModelPath) && Files.exists(ansTokPath);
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
                true,
                hasAnswerModel,
                ansModelPath.toString(),
                ansTokPath.toString(),
                0.90f,
                0.75f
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

            if (hasAnswerModel) {
                assertTrue(service.isAnswerVerificationAvailable());
                DefaultCacheDecisionService decisionService = new DefaultCacheDecisionService(
                        new CacheConfig(0.85f), service, cfg
                );

                // Panda scenario: Q1 != Q2, but A1 entails Q2
                SearchResult pandaCandidate = new SearchResult(
                        UUID.randomUUID(),
                        "which animal eats bamboo a lot",
                        "The most famous animal that eats bamboo is the Giant Panda. Bamboo makes up about 99% of its diet, and an adult panda eats 20 to 40 pounds every day.",
                        "gemini-flash-lite-latest",
                        Instant.now(),
                        "gemini-embedding-001",
                        0.91f,
                        null,
                        "PUBLIC"
                );
                CacheLookupResult pandaDecision = decisionService.evaluateCandidates(
                        "what does giant panda eat", List.of(pandaCandidate), SearchFilter.publicOnly()
                );
                assertTrue(pandaDecision.isHit(), "Expected Answer-Entailment HIT on panda diet");
                assertEquals("ANSWER_ENTAILMENT_VERIFIED", pandaDecision.reason());
                assertTrue(pandaDecision.crossEncoderScore().orElse(0.0f) >= 0.90f);

                // Trap scenario: password strength answer must NOT satisfy password reset
                SearchResult strengthCandidate = new SearchResult(
                        UUID.randomUUID(),
                        "What is a good password strength?",
                        "A strong password should be at least 12 characters long with uppercase, lowercase, numbers, and symbols.",
                        "gemini-flash-lite-latest",
                        Instant.now(),
                        "gemini-embedding-001",
                        0.86f,
                        null,
                        "PUBLIC"
                );
                CacheLookupResult trapDecision = decisionService.evaluateCandidates(
                        "How do I reset my password?", List.of(strengthCandidate), SearchFilter.publicOnly()
                );
                assertFalse(trapDecision.isHit(), "Password strength answer must not satisfy password reset");
            }
        }
    }
}
