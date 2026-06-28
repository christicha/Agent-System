package com.kama.jchatmind.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.util.FileCopyUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaddleOcrService {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(180);

    private final ObjectMapper objectMapper;
    private final ResourceLoader resourceLoader;

    @Value("${rag.pdf.ocr.enabled:true}")
    private boolean enabled;

    @Value("${rag.pdf.ocr.python-command:python}")
    private String pythonCommand;

    @Value("${rag.pdf.ocr.language:ch}")
    private String language;

    @Value("${rag.pdf.ocr.dpi:200}")
    private int dpi;

    @Value("${rag.pdf.ocr.timeout-seconds:180}")
    private long timeoutSeconds;

    public Map<Integer, String> recognize(PDDocument document, List<Integer> pageNumbers) {
        if (!enabled || pageNumbers.isEmpty()) {
            return Map.of();
        }

        Path inputFile = null;
        Path outputFile = null;
        Path errorFile = null;
        List<Path> imageFiles = new ArrayList<>();
        try {
            PDFRenderer renderer = new PDFRenderer(document);
            OcrRequest request = new OcrRequest();
            request.setLanguage(language);
            List<OcrPageRequest> pages = new ArrayList<>();

            for (Integer pageNumber : pageNumbers) {
                Path imageFile = Files.createTempFile(
                        "jchatmind-pdf-page-" + pageNumber + "-",
                        ".png"
                );
                BufferedImage image = renderer.renderImageWithDPI(
                        pageNumber - 1,
                        Math.max(dpi, 72),
                        ImageType.RGB
                );
                ImageIO.write(image, "png", imageFile.toFile());
                imageFiles.add(imageFile);
                pages.add(new OcrPageRequest(pageNumber, imageFile.toString()));
            }
            request.setPages(pages);

            inputFile = Files.createTempFile("jchatmind-paddle-ocr-", ".json");
            outputFile = Files.createTempFile("jchatmind-paddle-ocr-", ".out");
            errorFile = Files.createTempFile("jchatmind-paddle-ocr-", ".err");
            objectMapper.writeValue(inputFile.toFile(), request);

            Path scriptPath = resolveScriptPath();
            ProcessBuilder builder = new ProcessBuilder(
                    pythonCommand,
                    scriptPath.toString(),
                    inputFile.toString()
            );
            builder.environment().put("PYTHONUNBUFFERED", "1");
            Process process = builder
                    .redirectOutput(outputFile.toFile())
                    .redirectError(errorFile.toFile())
                    .start();

            boolean finished = process.waitFor(timeout(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
                log.warn("PaddleOCR timed out after {} seconds for {} pages",
                        timeoutSeconds, pageNumbers.size());
                return Map.of();
            }

            String stderr = Files.readString(errorFile, StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                log.warn("PaddleOCR failed, exitCode={}, stderr={}", process.exitValue(), stderr);
                return Map.of();
            }

            OcrResponse response = objectMapper.readValue(outputFile.toFile(), OcrResponse.class);
            Map<Integer, String> result = new HashMap<>();
            if (response.getPages() != null) {
                for (OcrPageResponse page : response.getPages()) {
                    if (page.getPage() > 0 && page.getText() != null) {
                        result.put(page.getPage(), page.getText());
                    }
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("PaddleOCR unavailable; scanned pages will be skipped", e);
            return Map.of();
        } finally {
            deleteQuietly(inputFile);
            deleteQuietly(outputFile);
            deleteQuietly(errorFile);
            imageFiles.forEach(this::deleteQuietly);
        }
    }

    private Path resolveScriptPath() throws IOException {
        Resource resource = resourceLoader.getResource("classpath:scripts/paddle_ocr.py");
        if (resource.isFile()) {
            try {
                return Path.of(resource.getURI());
            } catch (Exception e) {
                log.debug("Failed to resolve PaddleOCR script URI directly", e);
            }
        }

        Path scriptPath = Files.createTempFile("jchatmind-paddle-ocr-", ".py");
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
            log.debug("Failed to delete PaddleOCR temporary file: {}", path, e);
        }
    }

    @Data
    @NoArgsConstructor
    private static class OcrRequest {
        private String language;
        private List<OcrPageRequest> pages;
    }

    @Data
    @NoArgsConstructor
    private static class OcrPageRequest {
        private int page;
        private String path;

        private OcrPageRequest(int page, String path) {
            this.page = page;
            this.path = path;
        }
    }

    @Data
    @NoArgsConstructor
    private static class OcrResponse {
        private List<OcrPageResponse> pages;
    }

    @Data
    @NoArgsConstructor
    private static class OcrPageResponse {
        private int page;
        private String text;
    }
}
