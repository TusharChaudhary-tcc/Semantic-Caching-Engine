package com.semanticcache.backend.service;

import com.semanticcache.backend.dto.CacheLookupResult;
import com.semanticcache.backend.dto.CacheRequest;
import com.semanticcache.backend.dto.CacheResponse;
import com.semanticcache.backend.dto.CacheRetrievalResult;
import com.semanticcache.backend.dto.SearchFilter;
import com.semanticcache.backend.repository.VectorRepository;
import com.semanticcache.backend.telemetry.CacheMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RequestCoalescingStampedeTest {

    @Mock
    private CacheRetrievalService retrievalService;

    @Mock
    private CacheDecisionService decisionService;

    @Mock
    private GeminiProvider geminiProvider;

    @Mock
    private VectorRepository vectorRepository;

    private CacheService cacheService;

    @BeforeEach
    void setUp() {
        cacheService = new CacheService(
                retrievalService,
                decisionService,
                geminiProvider,
                vectorRepository,
                new CacheMetrics(new SimpleMeterRegistry())
        );
    }

    @Test
    @DisplayName("50 concurrent identical requests coalesce to 1 upstream LLM call (98% stampede reduction)")
    void fiftyConcurrentRequestsCoalesceToSingleLlmCall() throws Exception {
        int concurrency = 50;
        AtomicInteger llmCalls = new AtomicInteger(0);

        when(retrievalService.findBestCandidateWithVector(anyString(), any(SearchFilter.class)))
                .thenReturn(new CacheRetrievalResult(Optional.empty(), List.of(0.1f, 0.2f)));
        when(decisionService.evaluate(any(), any(SearchFilter.class)))
                .thenReturn(CacheLookupResult.missNoCandidate());
        when(geminiProvider.getProviderName()).thenReturn("gemini");
        when(geminiProvider.getModelName()).thenReturn("gemini-3.8-flash");
        when(geminiProvider.generateAnswer(anyString())).thenAnswer(inv -> {
            llmCalls.incrementAndGet();
            Thread.sleep(120);
            return "Coalesced answer for stampede";
        });

        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CacheResponse>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(concurrency)) {
            for (int i = 0; i < concurrency; i++) {
                final String prompt = (i % 2 == 0) ? "How does HNSW work?" : "  how does   hnsw work? ";
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return cacheService.processPrompt(new CacheRequest(prompt));
                }));
            }

            ready.await(5, TimeUnit.SECONDS);
            start.countDown();

            int coalescedCount = 0;
            int leaderCount = 0;
            for (Future<CacheResponse> f : futures) {
                CacheResponse res = f.get(10, TimeUnit.SECONDS);
                assertEquals("Coalesced answer for stampede", res.answer());
                if ("REQUEST_COALESCED".equals(res.verificationStage())) {
                    coalescedCount++;
                } else {
                    leaderCount++;
                }
            }

            assertEquals(1, llmCalls.get(), "Upstream LLM must be invoked exactly once across 50 concurrent requests");
            assertEquals(1, leaderCount);
            assertEquals(49, coalescedCount);
            verify(geminiProvider, times(1)).generateAnswer(anyString());
        }
    }

    @Test
    @DisplayName("Coalescing cleans up in-flight entry after leader failure so subsequent retry succeeds")
    void cleansUpInFlightOnLeaderFailure() {
        when(retrievalService.findBestCandidateWithVector(anyString(), any(SearchFilter.class)))
                .thenReturn(new CacheRetrievalResult(Optional.empty(), List.of(0.1f, 0.2f)));
        when(decisionService.evaluate(any(), any(SearchFilter.class)))
                .thenReturn(CacheLookupResult.missNoCandidate());
        when(geminiProvider.getProviderName()).thenReturn("gemini");
        when(geminiProvider.getModelName()).thenReturn("gemini-3.8-flash");
        when(geminiProvider.generateAnswer(anyString()))
                .thenThrow(new IllegalStateException("Transient upstream error"))
                .thenReturn("Recovered answer");

        assertThrows(IllegalStateException.class,
                () -> cacheService.processPrompt(new CacheRequest("Retry prompt")));

        CacheResponse retry = cacheService.processPrompt(new CacheRequest("Retry prompt"));
        assertEquals("Recovered answer", retry.answer());
    }
}
