package com.kama.jchatmind.service.strategy;

import com.kama.jchatmind.mapper.ChunkBgeM3Mapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.MarkdownParserService;
import com.kama.jchatmind.service.RagService;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
@AllArgsConstructor
@Slf4j
public class MarkdownKnowledgeDocumentImportStrategy implements KnowledgeDocumentImportStrategy {

    private final DocumentStorageService documentStorageService;
    private final MarkdownParserService markdownParserService;
    private final RagService ragService;
    private final ChunkBgeM3Mapper chunkBgeM3Mapper;

    @Override
    public String[] supportedFileTypes() {
        return new String[]{"md", "markdown"};
    }

    @Override
    public void importDocument(String kbId, String documentId, String filePath) {
        try {
            log.info("Start importing markdown document: kbId={}, documentId={}, filePath={}",
                    kbId, documentId, filePath);

            Path path = documentStorageService.getFilePath(filePath);
            try (InputStream inputStream = Files.newInputStream(path)) {
                List<MarkdownParserService.MarkdownSection> sections = markdownParserService.parseMarkdown(inputStream);
                if (sections.isEmpty()) {
                    log.warn("No markdown sections parsed: documentId={}", documentId);
                    return;
                }

                List<MarkdownParserService.MarkdownSection> validSections = new ArrayList<>();
                List<String> titles = new ArrayList<>();
                for (MarkdownParserService.MarkdownSection section : sections) {
                    String title = section.getTitle();
                    if (title == null || title.isBlank()) {
                        continue;
                    }
                    validSections.add(section);
                    titles.add(title);
                }
                if (validSections.isEmpty()) {
                    log.warn("No markdown sections with titles: documentId={}", documentId);
                    return;
                }

                log.info("Embedding markdown titles in one batch: documentId={}, titleCount={}",
                        documentId, titles.size());
                List<float[]> embeddings = ragService.embedAll(titles);

                LocalDateTime now = LocalDateTime.now();
                int chunkCount = 0;
                for (int index = 0; index < validSections.size(); index++) {
                    MarkdownParserService.MarkdownSection section = validSections.get(index);
                    String title = section.getTitle();
                    String content = section.getContent() == null ? "" : section.getContent();
                    float[] embedding = embeddings.get(index);
                    ChunkBgeM3 chunk = ChunkBgeM3.builder()
                            .id(UUID.randomUUID().toString())
                            .kbId(kbId)
                            .docId(documentId)
                            .content(content)
                            .metadata(toMetadata(title))
                            .embedding(embedding)
                            .createdAt(now)
                            .updatedAt(now)
                            .build();

                    if (chunkBgeM3Mapper.insert(chunk) > 0) {
                        chunkCount++;
                        log.debug("Created markdown chunk: title={}, chunkId={}", title, chunk.getId());
                    } else {
                        log.warn("Failed to create markdown chunk: title={}", title);
                    }
                }
                log.info("Finished importing markdown document: documentId={}, chunks={}", documentId, chunkCount);
            }
        } catch (Exception e) {
            log.error("Failed to import markdown document: documentId={}", documentId, e);
            throw new IllegalStateException("Failed to import markdown document: " + e.getMessage(), e);
        }
    }

    private String toMetadata(String title) {
        return "{\"type\":\"markdown\",\"title\":\"" + escapeJson(title) + "\"}";
    }

    private String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
