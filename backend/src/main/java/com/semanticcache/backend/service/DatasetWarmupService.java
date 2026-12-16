package com.semanticcache.backend.service;

import com.semanticcache.backend.dto.VectorRecord;
import com.semanticcache.backend.repository.VectorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Seeds the VectorRepository and SemanticEvictionManager on startup with pre-embedded
 * popular Q&A pairs from {@code Knowledge/chatbot_arena_dataset.csv}
 * ({@code classpath:seed/warmup_cache.json}), enabling instant semantic cache hits
 * out of the box without burning startup API quota.
 */
@Service
public class DatasetWarmupService {

    private static final Logger log = LoggerFactory.getLogger(DatasetWarmupService.class);

    private final VectorRepository vectorRepository;
    private final SemanticEvictionManager evictionManager;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final String seedLocation;

    private volatile int seededCount = 0;
    private volatile List<String> samplePrompts = List.of();

    @Autowired
    public DatasetWarmupService(
            @Autowired(required = false) VectorRepository vectorRepository,
            @Autowired(required = false) SemanticEvictionManager evictionManager,
            ResourceLoader resourceLoader,
            @Autowired(required = false) ObjectMapper objectMapper,
            @Value("${cache.warmup.enabled:true}") boolean enabled,
            @Value("${cache.warmup.seed-location:classpath:seed/warmup_cache.json}") String seedLocation
    ) {
        this.vectorRepository = vectorRepository;
        this.evictionManager = evictionManager;
        this.resourceLoader = Objects.requireNonNull(resourceLoader, "resourceLoader must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.enabled = enabled;
        this.seedLocation = seedLocation;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUpOnStartup() {
        if (!enabled) {
            log.info("Dataset cache warm-up is disabled (cache.warmup.enabled=false).");
            return;
        }
        if (vectorRepository == null) {
            log.warn("No VectorRepository bean available; skipping dataset cache warm-up.");
            return;
        }
        seedFromResource(seedLocation);
    }

    public int seedFromResource(String location) {
        long startNanos = System.nanoTime();
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            log.warn("Dataset warm-up seed file not found at [{}]. Starting with empty cache.", location);
            return 0;
        }

        try (InputStream is = resource.getInputStream()) {
            JsonNode root = objectMapper.readTree(is);
            if (root == null || !root.isArray()) {
                log.warn("Invalid warm-up seed JSON at [{}]: expected JSON array.", location);
                return 0;
            }

            int count = 0;
            List<String> samples = new ArrayList<>();
            Instant now = Instant.now();

            for (JsonNode node : root) {
                try {
                    UUID id = UUID.fromString(node.get("id").asString());
                    String prompt = node.get("prompt").asString();
                    String answer = node.get("answer").asString();
                    String model = node.has("model") ? node.get("model").asString() : "dataset-warmup";
                    String embModel = node.has("embeddingModel") ? node.get("embeddingModel").asString() : "gemini-embedding-001";
                    long latencyMs = node.has("generationLatencyMs") ? node.get("generationLatencyMs").asLong(1200L) : 1200L;
                    int estTokens = node.has("estimatedTokens") ? node.get("estimatedTokens").asInt(150) : 150;

                    JsonNode vecNode = node.get("vector");
                    if (vecNode == null || !vecNode.isArray() || vecNode.isEmpty()) {
                        continue;
                    }
                    List<Float> vector = new ArrayList<>(vecNode.size());
                    for (JsonNode val : vecNode) {
                        vector.add((float) val.asDouble());
                    }

                    VectorRecord record = new VectorRecord(id, vector, prompt, answer, model, now, embModel);
                    vectorRepository.upsert(record);
                    if (evictionManager != null) {
                        evictionManager.recordInsert(id, latencyMs, estTokens, 0.75);
                    }
                    if (samples.size() < 12) {
                        samples.add(prompt);
                    }
                    count++;
                } catch (Exception itemEx) {
                    log.debug("Skipped malformed warm-up entry: {}", itemEx.getMessage());
                }
            }

            this.seededCount = count;
            this.samplePrompts = Collections.unmodifiableList(samples);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("Dataset cache warm-up complete: seeded [{}] pre-embedded dataset Q&A entries in {} ms.", count, elapsedMs);
            return count;
        } catch (Exception e) {
            log.warn("Failed to run dataset cache warm-up from [{}]: {}", location, e.getMessage());
            return 0;
        }
    }

    public int getSeededCount() {
        return seededCount;
    }

    public List<String> getSamplePrompts() {
        return samplePrompts;
    }
}
