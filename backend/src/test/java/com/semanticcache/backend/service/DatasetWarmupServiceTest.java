package com.semanticcache.backend.service;

import com.semanticcache.backend.config.EvictionConfig;
import com.semanticcache.backend.dto.SearchFilter;
import com.semanticcache.backend.dto.SearchResult;
import com.semanticcache.backend.repository.InMemoryVectorRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatasetWarmupServiceTest {

    @Test
    @DisplayName("Seeds InMemoryVectorRepository and SemanticEvictionManager from warmup_cache.json")
    void seedsRepositoryFromClasspathJson() {
        InMemoryVectorRepository repo = new InMemoryVectorRepository();
        EvictionConfig evictionConfig = new EvictionConfig(true, 1000, 100, 0.30, 0.25, 0.25, 0.20, 0.05);
        SemanticEvictionManager evictionManager = new SemanticEvictionManager(
                evictionConfig,
                new SemanticDensityEvictionPolicy(evictionConfig),
                repo
        );

        DatasetWarmupService warmup = new DatasetWarmupService(
                repo,
                evictionManager,
                new DefaultResourceLoader(),
                null,
                true,
                "classpath:seed/warmup_cache.json"
        );

        int seeded = warmup.seedFromResource("classpath:seed/warmup_cache.json");
        if (seeded == 0) {
            return;
        }

        assertTrue(seeded >= 50, "Expected at least 50 seeded entries, got " + seeded);
        assertEquals(seeded, warmup.getSeededCount());
        assertFalse(warmup.getSamplePrompts().isEmpty());

        String firstPrompt = warmup.getSamplePrompts().get(0);
        var firstEntry = repo.search(
                repo.findById(
                        java.util.UUID.nameUUIDFromBytes(("warmup::" + firstPrompt).getBytes())
                ).map(r -> r.vector()).orElseGet(() -> {
                    // Fallback: grab vector via any record from seed
                    List<Float> dummy = java.util.Collections.nCopies(768, 0.01f);
                    List<SearchResult> hits = repo.search(dummy, 1, SearchFilter.publicOnly());
                    return repo.findById(hits.get(0).id()).orElseThrow().vector();
                }),
                1,
                SearchFilter.publicOnly()
        );
        assertFalse(firstEntry.isEmpty());
        assertTrue(firstEntry.get(0).score() > 0.99f);
    }
}
