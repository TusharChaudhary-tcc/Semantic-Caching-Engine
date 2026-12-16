package com.semanticcache.backend.service;

import com.semanticcache.backend.config.CrossEncoderConfig;
import com.semanticcache.backend.dto.CacheLookupResult;
import com.semanticcache.backend.dto.CacheRequest;
import com.semanticcache.backend.dto.CacheResponse;
import com.semanticcache.backend.dto.CacheRetrievalResult;
import com.semanticcache.backend.dto.SearchFilter;
import com.semanticcache.backend.dto.SearchResult;
import com.semanticcache.backend.dto.TopCandidatesResult;
import com.semanticcache.backend.dto.VectorRecord;
import com.semanticcache.backend.repository.VectorRepository;
import com.semanticcache.backend.telemetry.CacheMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class CacheService {

    private static final Logger log = LoggerFactory.getLogger(CacheService.class);

    private final CacheRetrievalService cacheRetrievalService;
    private final CacheDecisionService cacheDecisionService;
    private final GeminiProvider geminiProvider;
    private final VectorRepository vectorRepository;
    private final CacheMetrics cacheMetrics;
    private final String geminiModel;
    private final String embeddingModel;
    private final CrossEncoderService crossEncoderService;
    private final CrossEncoderConfig crossEncoderConfig;
    private final SemanticEvictionManager evictionManager;
    private final LlmRouterService llmRouterService;
    private final ConcurrentHashMap<String, CompletableFuture<CacheResponse>> inFlightRequests = new ConcurrentHashMap<>();

    @Autowired
    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            VectorRepository vectorRepository,
            CacheMetrics cacheMetrics,
            @Value("${gemini.model:gemini-3.8-flash}") String geminiModel,
            @Value("${gemini.embedding-model:gemini-embedding-001}") String embeddingModel,
            @Autowired(required = false) CrossEncoderService crossEncoderService,
            @Autowired(required = false) CrossEncoderConfig crossEncoderConfig,
            @Autowired(required = false) SemanticEvictionManager evictionManager,
            @Autowired(required = false) LlmRouterService llmRouterService
    ) {
        this.cacheRetrievalService = Objects.requireNonNull(cacheRetrievalService, "cacheRetrievalService must not be null");
        this.cacheDecisionService = Objects.requireNonNull(cacheDecisionService, "cacheDecisionService must not be null");
        this.geminiProvider = Objects.requireNonNull(geminiProvider, "geminiProvider must not be null");
        this.vectorRepository = vectorRepository;
        this.cacheMetrics = Objects.requireNonNull(cacheMetrics, "cacheMetrics must not be null");
        this.geminiModel = (geminiModel != null && !geminiModel.isBlank()) ? geminiModel.trim() : "gemini-3.8-flash";
        this.embeddingModel = (embeddingModel != null && !embeddingModel.isBlank()) ? embeddingModel.trim() : "gemini-embedding-001";
        this.crossEncoderService = crossEncoderService;
        this.crossEncoderConfig = crossEncoderConfig;
        this.evictionManager = evictionManager;
        this.llmRouterService = llmRouterService;
    }

    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            VectorRepository vectorRepository,
            CacheMetrics cacheMetrics,
            String geminiModel,
            String embeddingModel,
            CrossEncoderService crossEncoderService,
            CrossEncoderConfig crossEncoderConfig,
            SemanticEvictionManager evictionManager
    ) {
        this(cacheRetrievalService, cacheDecisionService, geminiProvider, vectorRepository, cacheMetrics,
                geminiModel, embeddingModel, crossEncoderService, crossEncoderConfig, evictionManager, null);
    }

    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            VectorRepository vectorRepository,
            CacheMetrics cacheMetrics,
            String geminiModel,
            String embeddingModel,
            CrossEncoderService crossEncoderService,
            CrossEncoderConfig crossEncoderConfig
    ) {
        this(cacheRetrievalService, cacheDecisionService, geminiProvider, vectorRepository, cacheMetrics,
                geminiModel, embeddingModel, crossEncoderService, crossEncoderConfig, null, null);
    }

    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            VectorRepository vectorRepository,
            CacheMetrics cacheMetrics,
            String geminiModel,
            String embeddingModel
    ) {
        this(cacheRetrievalService, cacheDecisionService, geminiProvider, vectorRepository, cacheMetrics,
                geminiModel, embeddingModel, null, null, null, null);
    }

    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            VectorRepository vectorRepository,
            CacheMetrics cacheMetrics
    ) {
        this(cacheRetrievalService, cacheDecisionService, geminiProvider, vectorRepository, cacheMetrics, "gemini-3.8-flash", "gemini-embedding-001");
    }

    public CacheService(
            CacheRetrievalService cacheRetrievalService,
            CacheDecisionService cacheDecisionService,
            GeminiProvider geminiProvider,
            CacheMetrics cacheMetrics
    ) {
        this(cacheRetrievalService, cacheDecisionService, geminiProvider, null, cacheMetrics, "gemini-3.8-flash", "gemini-embedding-001");
    }

    /**
     * Processes an incoming prompt according to Privacy-First Policy (Option A).
     * 1. Retrieves candidates using SearchFilter.publicOnly() (anonymous caller context).
     * 2. Evaluates retrieved candidate through CacheDecisionService.
     * 3. On cache HIT: returns cached answer with cacheHit=true without invoking Gemini or persisting.
     * 4. On cache MISS: generates answer via GeminiProvider and writes back to vector store with cacheHit=false.
     *
     * @param request the incoming CacheRequest containing the prompt
     * @return CacheResponse with answer and cacheHit flag
     * @throws IllegalArgumentException if request or prompt is null/blank
     * @throws IllegalStateException if retrieval/decision service returns unexpected null or inconsistent state
     */
    public CacheResponse processPrompt(CacheRequest request) {
        if (request == null || request.prompt() == null || request.prompt().trim().isEmpty()) {
            throw new IllegalArgumentException("Prompt must not be null or blank");
        }

        String prompt = request.prompt().trim();
        String coalesceKey = buildCoalescingKey(prompt, request.provider());
        CompletableFuture<CacheResponse> ownFuture = new CompletableFuture<>();
        CompletableFuture<CacheResponse> existing = inFlightRequests.putIfAbsent(coalesceKey, ownFuture);

        if (existing != null) {
            long waitStartNanos = System.nanoTime();
            log.debug("Request coalesced onto in-flight leader for key [{}]", coalesceKey);
            try {
                CacheResponse leaderResponse = existing.join();
                long waitedMs = Duration.ofNanos(System.nanoTime() - waitStartNanos).toMillis();
                return new CacheResponse(
                        leaderResponse.answer(),
                        true,
                        leaderResponse.stage1Similarity(),
                        leaderResponse.stage2CrossEncoderScore(),
                        "REQUEST_COALESCED",
                        waitedMs,
                        "coalesced"
                );
            } catch (CompletionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                }
                if (cause instanceof Error err) {
                    throw err;
                }
                throw new IllegalStateException("Coalesced request failed", cause);
            }
        }

        try {
            CacheResponse response = executeProcessPrompt(request, prompt);
            ownFuture.complete(response);
            return response;
        } catch (Throwable t) {
            ownFuture.completeExceptionally(t);
            throw t;
        } finally {
            inFlightRequests.remove(coalesceKey, ownFuture);
        }
    }

    private static String buildCoalescingKey(String prompt, String provider) {
        String providerKey = (provider == null || provider.isBlank())
                ? "default"
                : provider.trim().toLowerCase(Locale.ROOT);
        String normalizedPrompt = prompt.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return providerKey + "::" + normalizedPrompt;
    }

    private CacheResponse executeProcessPrompt(CacheRequest request, String prompt) {
        SearchFilter anonymousFilter = SearchFilter.publicOnly();
        long startNanos = System.nanoTime();

        boolean useCrossEncoder = crossEncoderService != null
                && crossEncoderService.isAvailable()
                && (crossEncoderConfig == null || crossEncoderConfig.isEnabled());

        boolean hasCandidate;
        List<Float> queryVector;
        CacheLookupResult decision;
        try {
            log.debug("Initiating semantic cache retrieval for prompt with filter [{}] (crossEncoder={})",
                    anonymousFilter, useCrossEncoder);
            if (useCrossEncoder) {
                int topK = crossEncoderConfig != null ? crossEncoderConfig.getTopK() : 3;
                TopCandidatesResult retrieval = cacheRetrievalService.findTopCandidatesWithVector(prompt, topK, anonymousFilter);
                if (retrieval == null) {
                    throw new IllegalStateException("CacheRetrievalService returned an unexpected null TopCandidatesResult");
                }
                hasCandidate = retrieval.candidates() != null && !retrieval.candidates().isEmpty();
                queryVector = retrieval.queryVector();
                decision = cacheDecisionService.evaluateCandidates(prompt, retrieval.candidates(), anonymousFilter);
            } else {
                CacheRetrievalResult retrieval = cacheRetrievalService.findBestCandidateWithVector(prompt, anonymousFilter);
                if (retrieval == null) {
                    throw new IllegalStateException("CacheRetrievalService returned an unexpected null CacheRetrievalResult");
                }
                Optional<SearchResult> candidate = retrieval.candidate();
                if (candidate == null) {
                    throw new IllegalStateException("CacheRetrievalService returned an unexpected null candidate Optional");
                }
                hasCandidate = candidate.isPresent();
                queryVector = retrieval.queryVector();
                decision = cacheDecisionService.evaluate(candidate, anonymousFilter);
            }

            if (decision == null) {
                throw new IllegalStateException("CacheDecisionService returned an unexpected null CacheLookupResult");
            }
        } catch (Exception e) {
            Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
            cacheMetrics.recordCacheError(duration);
            throw e;
        }

        if (decision.isHit()) {
            if (decision.matchedResult() == null || decision.matchedResult().isEmpty()) {
                Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
                cacheMetrics.recordCacheError(duration);
                throw new IllegalStateException("Inconsistent CacheLookupResult: isHit is true but matchedResult is empty");
            }
            SearchResult match = decision.matchedResult().get();
            if (evictionManager != null) {
                evictionManager.recordHit(match.id());
            }
            Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
            cacheMetrics.recordSimilarityScore(decision.score(), CacheMetrics.CacheOutcome.HIT);
            cacheMetrics.recordCacheHit(match.visibility(), duration);
            String stage = "ANSWER_ENTAILMENT_VERIFIED".equals(decision.reason())
                    ? "ANSWER_ENTAILMENT_VERIFIED"
                    : (decision.crossEncoderScore().isPresent() ? "CROSS_ENCODER_VERIFIED" : "VECTOR_SIMILARITY");
            log.info("Semantic cache HIT [{}] for prompt (stage1={}, stage2={})",
                    stage, decision.score(), decision.crossEncoderScore().orElse(null));
            return new CacheResponse(
                    match.answer(),
                    true,
                    decision.score(),
                    decision.crossEncoderScore().orElse(null),
                    stage,
                    duration.toMillis(),
                    "cache"
            );
        }

        if (hasCandidate) {
            cacheMetrics.recordSimilarityScore(decision.score(), CacheMetrics.CacheOutcome.MISS);
        }

        CacheMetrics.MissReason missReason = resolveMissReason(decision);
        cacheMetrics.recordCacheMiss(missReason);

        LlmProvider activeProvider = llmRouterService != null
                ? llmRouterService.resolve(request.provider())
                : geminiProvider;

        log.info("Semantic cache MISS for prompt (reason: [{}]). Delegating to [{}] provider.",
                decision.reason(), activeProvider.getProviderName());
        long llmStartNanos = System.nanoTime();
        String generatedAnswer;
        try {
            generatedAnswer = activeProvider.generateAnswer(prompt);
        } catch (Exception e) {
            Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
            cacheMetrics.recordCacheError(duration);
            throw e;
        }
        long llmLatencyMs = Duration.ofNanos(System.nanoTime() - llmStartNanos).toMillis();

        String resolvedModelName = (activeProvider.getModelName() != null && !"unknown".equals(activeProvider.getModelName()))
                ? activeProvider.getModelName()
                : geminiModel;

        if (vectorRepository != null && queryVector != null && !queryVector.isEmpty()) {
            try {
                VectorRecord newRecord = new VectorRecord(
                        UUID.randomUUID(),
                        queryVector,
                        prompt,
                        generatedAnswer,
                        resolvedModelName,
                        Instant.now(),
                        embeddingModel
                );
                vectorRepository.upsert(newRecord);
                if (evictionManager != null) {
                    int estimatedTokens = Math.max(1, (prompt.length() + generatedAnswer.length()) / 4);
                    double clusterDensity = hasCandidate ? Math.max(0.0, Math.min(1.0, decision.score())) : 0.0;
                    evictionManager.recordInsert(newRecord.id(), llmLatencyMs, estimatedTokens, clusterDensity);
                }
                log.debug("Successfully persisted newly generated response to semantic cache for prompt");
            } catch (Exception e) {
                log.warn("Failed to persist entry to Qdrant vector repository: exception class [{}]", e.getClass().getName());
            }
        }

        Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
        cacheMetrics.recordCacheMissCompleted(duration);
        String missStage = decision.crossEncoderScore().isPresent() ? "CROSS_ENCODER_REJECTED" : "LLM_GENERATED";
        return new CacheResponse(
                generatedAnswer,
                false,
                hasCandidate ? decision.score() : null,
                decision.crossEncoderScore().orElse(null),
                missStage,
                duration.toMillis(),
                activeProvider.getProviderName()
        );
    }

    private CacheMetrics.MissReason resolveMissReason(CacheLookupResult decision) {
        String reason = decision.reason();
        if (reason == null) {
            return CacheMetrics.MissReason.NO_CANDIDATE;
        }

        String normalized = reason.trim().toUpperCase(Locale.ROOT);
        switch (normalized) {
            case "SCORE_BELOW_SIMILARITY_THRESHOLD":
            case "SCORE_BELOW_CROSS_ENCODER_THRESHOLD":
                return CacheMetrics.MissReason.BELOW_THRESHOLD;
            case "CANDIDATE_NOT_PUBLIC":
            case "OWNERSHIP_MISMATCH":
            case "UNSUPPORTED_FILTER_STATE":
            case "PRIVACY_FILTER_RESTRICTION":
                return CacheMetrics.MissReason.PRIVACY_RESTRICTION;
            case "NO_CANDIDATE_FOUND":
            default:
                return CacheMetrics.MissReason.NO_CANDIDATE;
        }
    }
}
