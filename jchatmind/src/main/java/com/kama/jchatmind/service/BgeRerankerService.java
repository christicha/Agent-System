package com.kama.jchatmind.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.util.FileCopyUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class BgeRerankerService {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    private final ObjectMapper objectMapper;
    private final ResourceLoader resourceLoader;

    @Value("${rag.reranker.enabled:true}")
    private boolean enabled;

    @Value("${rag.reranker.python-command:python}")
    private String pythonCommand;

    @Value("${rag.reranker.model-name:BAAI/bge-reranker-base}")
    private String modelName;

    @Value("${rag.reranker.timeout-seconds:60}")
    private long timeoutSeconds;

    public List<ChunkBgeM3> rerank(String query, List<ChunkBgeM3> candidates, int topK) {
        if (!enabled || candidates.isEmpty()) {
            return candidates.stream().limit(topK).toList();
        }

        Path inputFile = null;
        Path errorFile = null;
        try {
            inputFile = Files.createTempFile("jchatmind-rerank-", ".json");
            errorFile = Files.createTempFile("jchatmind-rerank-", ".err");
            writeInput(inputFile, query, candidates, topK);

            Path scriptPath = resolveScriptPath();
            Process process = new ProcessBuilder(
                    pythonCommand,
                    scriptPath.toString(),
                    inputFile.toString()
            ).redirectError(errorFile.toFile()).start();

            boolean finished = process.waitFor(timeout(), TimeUnit.MILLISECONDS);
            String stdout = read(process.getInputStream());
            String stderr = Files.readString(errorFile, StandardCharsets.UTF_8);
            if (!finished) {
                process.destroyForcibly();
                log.warn("BGE reranker timed out after {} seconds, fallback to RRF order", timeoutSeconds);
                return candidates.stream().limit(topK).toList();
            }
            if (process.exitValue() != 0) {
                log.warn("BGE reranker failed, fallback to RRF order. stderr={}", stderr);
                return candidates.stream().limit(topK).toList();
            }

            return applyRerankResult(stdout, candidates, topK);
        } catch (Exception e) {
            log.warn("BGE reranker unavailable, fallback to RRF order", e);
            return candidates.stream().limit(topK).toList();
        } finally {
            if (inputFile != null) {
                try {
                    Files.deleteIfExists(inputFile);
                } catch (IOException e) {
                    log.debug("Failed to delete reranker input file: {}", inputFile, e);
                }
            }
            if (errorFile != null) {
                try {
                    Files.deleteIfExists(errorFile);
                } catch (IOException e) {
                    log.debug("Failed to delete reranker error file: {}", errorFile, e);
                }
            }
        }
    }

    private void writeInput(Path inputFile, String query, List<ChunkBgeM3> candidates, int topK) throws IOException {
        RerankRequest request = new RerankRequest();
        request.setQuery(query);
        request.setTopK(topK);
        request.setModel(modelName);
        List<RerankCandidate> requestCandidates = new ArrayList<>();
        for (ChunkBgeM3 candidate : candidates) {
            requestCandidates.add(new RerankCandidate(candidate.getId(), candidate.getContent()));
        }
        request.setCandidates(requestCandidates);
        objectMapper.writeValue(inputFile.toFile(), request);
    }

    private List<ChunkBgeM3> applyRerankResult(String stdout, List<ChunkBgeM3> candidates, int topK) throws IOException {
        List<RerankResult> results = objectMapper.readValue(stdout, new TypeReference<>() {
        });
        Map<String, ChunkBgeM3> chunksById = new HashMap<>();
        for (ChunkBgeM3 candidate : candidates) {
            chunksById.put(candidate.getId(), candidate);
        }

        List<ChunkBgeM3> reranked = results.stream()
                .sorted(Comparator.comparingDouble(RerankResult::getScore).reversed())
                .map(result -> chunksById.get(result.getId()))
                .filter(chunk -> chunk != null)
                .limit(topK)
                .toList();

        if (reranked.size() >= topK) {
            return reranked;
        }

        List<ChunkBgeM3> fallback = new ArrayList<>(reranked);
        for (ChunkBgeM3 candidate : candidates) {
            boolean alreadySelected = fallback.stream()
                    .anyMatch(selected -> selected.getId().equals(candidate.getId()));
            if (!alreadySelected) {
                fallback.add(candidate);
            }
            if (fallback.size() >= topK) {
                break;
            }
        }
        return fallback;
    }

    private Path resolveScriptPath() throws IOException {
        Resource resource = resourceLoader.getResource("classpath:scripts/bge_reranker.py");
        if (resource.isFile()) {
            try {
                return Path.of(resource.getURI());
            } catch (Exception e) {
                log.debug("Failed to resolve reranker script URI directly", e);
            }
        }

        Path scriptPath = Files.createTempFile("jchatmind-bge-reranker-", ".py");
        try (InputStream inputStream = resource.getInputStream();
             OutputStream outputStream = Files.newOutputStream(scriptPath)) {
            FileCopyUtils.copy(inputStream, outputStream);
        }
        scriptPath.toFile().deleteOnExit();
        return scriptPath;
    }

    private long timeout() {
        return Optional.of(timeoutSeconds)
                .filter(value -> value > 0)
                .map(Duration::ofSeconds)
                .orElse(DEFAULT_TIMEOUT)
                .toMillis();
    }

    private String read(InputStream inputStream) throws IOException {
        return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
    }

    @Data
    @NoArgsConstructor
    private static class RerankRequest {
        private String query;
        private String model;
        private int topK;
        private List<RerankCandidate> candidates;
    }

    @Data
    @NoArgsConstructor
    private static class RerankCandidate {
        private String id;
        private String content;

        RerankCandidate(String id, String content) {
            this.id = id;
            this.content = content;
        }
    }

    @Data
    @NoArgsConstructor
    private static class RerankResult {
        private String id;
        private double score;
    }
}
