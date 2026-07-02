package com.kama.jchatmind.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.util.FileCopyUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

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

    @Value("${rag.reranker.provider:local}")
    private String provider;

    @Value("${rag.reranker.api-url:}")
    private String apiUrl;

    @Value("${rag.reranker.api-key:}")
    private String apiKey;

    @Value("${rag.reranker.model-name:BAAI/bge-reranker-base}")
    private String modelName;

    @Value("${rag.reranker.timeout-seconds:60}")
    private long timeoutSeconds;

    @PostConstruct
    public void logRerankerProvider() {
        log.info("RAG reranker provider initialized: enabled={}, provider={}, model={}", enabled, provider, modelName);
    }

    public List<ChunkBgeM3> rerank(String query, List<ChunkBgeM3> candidates, int topK) {
        if (!enabled || candidates.isEmpty()) {
            return candidates.stream().limit(topK).toList();
        }
        if ("remote".equalsIgnoreCase(provider)) {
            return rerankRemote(query, candidates, topK);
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

    private List<ChunkBgeM3> rerankRemote(String query, List<ChunkBgeM3> candidates, int topK) {
        if (!StringUtils.hasText(apiUrl)) {
            log.warn("Remote reranker api-url is empty, fallback to RRF order");
            return candidates.stream().limit(topK).toList();
        }
        try {
            List<String> documents = candidates.stream()
                    .map(ChunkBgeM3::getContent)
                    .toList();
            RerankRequest requestBody = new RerankRequest();
            requestBody.setQuery(query);
            requestBody.setModel(modelName);
            requestBody.setTopK(topK);
            requestBody.setTopN(topK);
            requestBody.setDocuments(documents);
            List<RerankCandidate> requestCandidates = new ArrayList<>();
            for (ChunkBgeM3 candidate : candidates) {
                requestCandidates.add(new RerankCandidate(candidate.getId(), candidate.getContent()));
            }
            requestBody.setCandidates(requestCandidates);

            RestClient.RequestBodySpec request = RestClient.create()
                    .post()
                    .uri(resolveApiUrl("/rerank"))
                    .body(requestBody);
            if (StringUtils.hasText(apiKey)) {
                request.header("Authorization", "Bearer " + apiKey);
            }
            RemoteRerankResponse response = request.retrieve().body(RemoteRerankResponse.class);
            return applyRemoteRerankResult(response, candidates, topK);
        } catch (Exception e) {
            log.warn("Remote reranker unavailable, fallback to RRF order", e);
            return candidates.stream().limit(topK).toList();
        }
    }

    private String resolveApiUrl(String endpoint) {
        String normalized = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        if (normalized.endsWith(endpoint)) {
            return normalized;
        }
        return normalized + endpoint;
    }

    private void writeInput(Path inputFile, String query, List<ChunkBgeM3> candidates, int topK) throws IOException {
        RerankRequest request = new RerankRequest();
        request.setQuery(query);
        request.setTopK(topK);
        request.setTopN(topK);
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

    private List<ChunkBgeM3> applyRemoteRerankResult(
            RemoteRerankResponse response,
            List<ChunkBgeM3> candidates,
            int topK
    ) {
        List<RemoteRerankResult> results = response == null ? null : response.results();
        if (results == null || results.isEmpty()) {
            return candidates.stream().limit(topK).toList();
        }

        List<ChunkBgeM3> reranked = results.stream()
                .sorted(Comparator.comparingDouble(RemoteRerankResult::score).reversed())
                .map(result -> resolveCandidate(result, candidates))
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

    private ChunkBgeM3 resolveCandidate(RemoteRerankResult result, List<ChunkBgeM3> candidates) {
        if (StringUtils.hasText(result.getId())) {
            for (ChunkBgeM3 candidate : candidates) {
                if (result.getId().equals(candidate.getId())) {
                    return candidate;
                }
            }
        }
        if (result.getIndex() != null && result.getIndex() >= 0 && result.getIndex() < candidates.size()) {
            return candidates.get(result.getIndex());
        }
        return null;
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
        private int topN;
        private List<RerankCandidate> candidates;
        private List<String> documents;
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

    @Data
    @NoArgsConstructor
    private static class RemoteRerankResponse {
        private List<RemoteRerankResult> results;
        private RemoteRerankOutput output;

        List<RemoteRerankResult> results() {
            if (results != null && !results.isEmpty()) {
                return results;
            }
            return output == null ? null : output.getResults();
        }
    }

    @Data
    @NoArgsConstructor
    private static class RemoteRerankOutput {
        private List<RemoteRerankResult> results;
    }

    @Data
    @NoArgsConstructor
    private static class RemoteRerankResult {
        private String id;
        private Integer index;
        private Double score;
        private Double relevanceScore;
        private Double relevance_score;

        double score() {
            if (score != null) {
                return score;
            }
            if (relevanceScore != null) {
                return relevanceScore;
            }
            if (relevance_score != null) {
                return relevance_score;
            }
            return 0.0;
        }
    }
}
