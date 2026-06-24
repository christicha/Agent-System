package com.kama.jchatmind.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.FileCopyUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class LocalEmbeddingService {
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    private final ObjectMapper objectMapper;
    private final ResourceLoader resourceLoader;

    @Value("${rag.embedding.python-command:python}")
    private String pythonCommand;

    @Value("${rag.embedding.model-name:BAAI/bge-large-zh-v1.5}")
    private String modelName;

    @Value("${rag.embedding.timeout-seconds:120}")
    private long timeoutSeconds;

    @Value("${rag.embedding.offline:true}")
    private boolean offline;

    public float[] embed(String text) {
        Assert.hasText(text, "Embedding text cannot be empty");
        return embedAll(List.of(text)).get(0);
    }

    public List<float[]> embedAll(List<String> texts) {
        Assert.notEmpty(texts, "Embedding texts cannot be empty");
        for (String text : texts) {
            Assert.hasText(text, "Embedding text cannot be empty");
        }

        Path inputFile = null;
        Path outputFile = null;
        Path errorFile = null;
        try {
            inputFile = Files.createTempFile("jchatmind-embedding-", ".json");
            outputFile = Files.createTempFile("jchatmind-embedding-", ".out");
            errorFile = Files.createTempFile("jchatmind-embedding-", ".err");
            writeInput(inputFile, texts);

            Path scriptPath = resolveScriptPath();
            ProcessBuilder processBuilder = new ProcessBuilder(
                    pythonCommand,
                    scriptPath.toString(),
                    inputFile.toString()
            );
            processBuilder.environment().put("PYTHONUNBUFFERED", "1");
            if (offline) {
                processBuilder.environment().put("HF_HUB_OFFLINE", "1");
                processBuilder.environment().put("TRANSFORMERS_OFFLINE", "1");
            }
            Process process = processBuilder
                    .redirectOutput(outputFile.toFile())
                    .redirectError(errorFile.toFile())
                    .start();

            boolean finished = process.waitFor(timeout(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
                String stderr = Files.readString(errorFile, StandardCharsets.UTF_8);
                log.error("Local embedding timed out. model={}, texts={}, stderr={}",
                        modelName, texts.size(), stderr);
                throw new IllegalStateException("Local embedding timed out after " + timeoutSeconds + " seconds");
            }
            String stdout = Files.readString(outputFile, StandardCharsets.UTF_8);
            String stderr = Files.readString(errorFile, StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw new IllegalStateException("Local embedding failed: " + stderr);
            }

            EmbeddingResponse response = objectMapper.readValue(stdout, EmbeddingResponse.class);
            List<float[]> embeddings = response.getEmbeddings();
            if (embeddings == null || embeddings.isEmpty()) {
                if (response.getEmbedding() != null && response.getEmbedding().length > 0) {
                    embeddings = List.of(response.getEmbedding());
                }
            }
            if (embeddings == null || embeddings.size() != texts.size()) {
                throw new IllegalStateException("Local embedding response is empty");
            }
            for (float[] embedding : embeddings) {
                if (embedding == null || embedding.length != 1024) {
                    throw new IllegalStateException(
                            "Local embedding dimension must be 1024, actual="
                                    + (embedding == null ? 0 : embedding.length)
                    );
                }
            }
            return embeddings;
        } catch (Exception e) {
            log.error("Local embedding unavailable", e);
            throw new IllegalStateException("Local embedding unavailable: " + e.getMessage(), e);
        } finally {
            deleteQuietly(inputFile);
            deleteQuietly(outputFile);
            deleteQuietly(errorFile);
        }
    }

    private void writeInput(Path inputFile, List<String> texts) throws IOException {
        EmbeddingRequest request = new EmbeddingRequest();
        request.setModel(modelName);
        request.setTexts(texts);
        objectMapper.writeValue(inputFile.toFile(), request);
    }

    private Path resolveScriptPath() throws IOException {
        Resource resource = resourceLoader.getResource("classpath:scripts/local_embedding.py");
        if (resource.isFile()) {
            try {
                return Path.of(resource.getURI());
            } catch (Exception e) {
                log.debug("Failed to resolve local embedding script URI directly", e);
            }
        }

        Path scriptPath = Files.createTempFile("jchatmind-local-embedding-", ".py");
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

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.debug("Failed to delete temporary embedding file: {}", path, e);
        }
    }

    @Data
    @NoArgsConstructor
    private static class EmbeddingRequest {
        private String model;
        private List<String> texts;
    }

    @Data
    @NoArgsConstructor
    private static class EmbeddingResponse {
        private float[] embedding;
        private List<float[]> embeddings;
    }
}
