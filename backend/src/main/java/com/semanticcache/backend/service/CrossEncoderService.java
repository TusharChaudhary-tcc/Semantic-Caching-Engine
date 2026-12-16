package com.semanticcache.backend.service;

/**
 * Stage-2 Cross-Encoder intent verification service.
 * Supports Dual-Verification:
 * 1) Query-Equivalence: evaluates (query, candidatePrompt) jointly.
 * 2) Answer-Entailment (optional): evaluates (query, cachedAnswer) to determine if a cached answer already answers the query.
 */
public interface CrossEncoderService {

    /**
     * Computes the intent-alignment probability between the incoming query and a cached candidate prompt.
     *
     * @param query           the incoming user prompt
     * @param candidatePrompt the cached prompt from Stage-1 retrieval
     * @return relevance probability in [0.0, 1.0]
     */
    float score(String query, String candidatePrompt);

    /**
     * Indicates whether the primary query-equivalence cross-encoder runtime and model weights are loaded and ready.
     */
    boolean isAvailable();

    /**
     * Indicates whether the secondary answer-entailment verifier is loaded and ready.
     */
    default boolean isAnswerVerificationAvailable() {
        return false;
    }

    /**
     * Computes the answer-entailment probability: whether {@code cachedAnswer} answers {@code query}.
     */
    default float scoreAnswer(String query, String cachedAnswer) {
        return 0.0f;
    }
}
