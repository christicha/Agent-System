package com.kama.jchatmind.service.strategy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.mapper.ChunkBgeM3Mapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.PaddleOcrService;
import com.kama.jchatmind.service.RagService;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
public class PdfKnowledgeDocumentImportStrategy implements KnowledgeDocumentImportStrategy {

    private final DocumentStorageService documentStorageService;
    private final RagService ragService;
    private final ChunkBgeM3Mapper chunkBgeM3Mapper;
    private final PdfTextCleaningStrategy pdfTextCleaningStrategy;
    private final PaddleOcrService paddleOcrService;
    private final ObjectMapper objectMapper;

    @Value("${rag.pdf.ocr.min-text-chars:30}")
    private int minTextChars;

    @Value("${rag.pdf.embedding-batch-size:32}")
    private int embeddingBatchSize;

    public PdfKnowledgeDocumentImportStrategy(
            DocumentStorageService documentStorageService,
            RagService ragService,
            ChunkBgeM3Mapper chunkBgeM3Mapper,
            PdfTextCleaningStrategy pdfTextCleaningStrategy,
            PaddleOcrService paddleOcrService,
            ObjectMapper objectMapper
    ) {
        this.documentStorageService = documentStorageService;
        this.ragService = ragService;
        this.chunkBgeM3Mapper = chunkBgeM3Mapper;
        this.pdfTextCleaningStrategy = pdfTextCleaningStrategy;
        this.paddleOcrService = paddleOcrService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String[] supportedFileTypes() {
        return new String[]{"pdf"};
    }

    @Override
    public void importDocument(String kbId, String documentId, String filePath) {
        try {
            log.info("Start importing pdf document: kbId={}, documentId={}, filePath={}",
                    kbId, documentId, filePath);

            Path path = documentStorageService.getFilePath(filePath);
            try (PDDocument document = PDDocument.load(path.toFile())) {
                int pageCount = document.getNumberOfPages();
                Map<Integer, String> extractedPages = extractPages(document, pageCount);
                List<Integer> ocrPages = findOcrPages(extractedPages);
                Map<Integer, String> ocrResults = paddleOcrService.recognize(document, ocrPages);
                List<PdfPageContent> validPages = buildPageContents(
                        extractedPages,
                        ocrResults,
                        pageCount
                );

                if (validPages.isEmpty()) {
                    log.warn("No usable text extracted from pdf: documentId={}", documentId);
                    return;
                }

                List<float[]> embeddings = embedInBatches(validPages);
                int chunkCount = persistPages(
                        kbId,
                        documentId,
                        validPages,
                        embeddings,
                        pageCount
                );
                log.info(
                        "Finished importing pdf document: documentId={}, pages={}, ocrPages={}, chunks={}",
                        documentId,
                        pageCount,
                        ocrResults.size(),
                        chunkCount
                );
            }
        } catch (Exception e) {
            log.error("Failed to import pdf document: documentId={}", documentId, e);
            throw new IllegalStateException("Failed to import pdf document: " + e.getMessage(), e);
        }
    }

    private Map<Integer, String> extractPages(PDDocument document, int pageCount) throws Exception {
        PDFTextStripper stripper = new PDFTextStripper();
        Map<Integer, String> pages = new LinkedHashMap<>();
        for (int page = 1; page <= pageCount; page++) {
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            pages.put(page, stripper.getText(document));
        }
        return pages;
    }

    private List<Integer> findOcrPages(Map<Integer, String> extractedPages) {
        List<Integer> pages = new ArrayList<>();
        int threshold = Math.max(minTextChars, 0);
        for (Map.Entry<Integer, String> entry : extractedPages.entrySet()) {
            String cleaned = pdfTextCleaningStrategy.clean(entry.getValue());
            if (meaningfulLength(cleaned) < threshold) {
                pages.add(entry.getKey());
            }
        }
        return pages;
    }

    private List<PdfPageContent> buildPageContents(
            Map<Integer, String> extractedPages,
            Map<Integer, String> ocrResults,
            int pageCount
    ) {
        List<PdfPageContent> pages = new ArrayList<>();
        for (int page = 1; page <= pageCount; page++) {
            String extracted = pdfTextCleaningStrategy.clean(extractedPages.get(page));
            String ocrText = pdfTextCleaningStrategy.clean(ocrResults.get(page));
            boolean usedOcr = meaningfulLength(ocrText) > meaningfulLength(extracted);
            String content = usedOcr ? ocrText : extracted;
            if (content.isBlank()) {
                log.warn("Skip blank pdf page after extraction and OCR: page={}", page);
                continue;
            }
            pages.add(new PdfPageContent(page, content, usedOcr));
        }
        return pages;
    }

    private List<float[]> embedInBatches(List<PdfPageContent> pages) {
        int batchSize = Math.max(embeddingBatchSize, 1);
        List<float[]> embeddings = new ArrayList<>(pages.size());
        for (int start = 0; start < pages.size(); start += batchSize) {
            int end = Math.min(start + batchSize, pages.size());
            List<String> texts = pages.subList(start, end)
                    .stream()
                    .map(PdfPageContent::content)
                    .toList();
            log.info("Embedding pdf pages in batch: start={}, end={}, size={}",
                    start, end, texts.size());
            embeddings.addAll(ragService.embedAll(texts));
        }
        if (embeddings.size() != pages.size()) {
            throw new IllegalStateException(
                    "PDF embedding count mismatch: pages=" + pages.size()
                            + ", embeddings=" + embeddings.size()
            );
        }
        return embeddings;
    }

    private int persistPages(
            String kbId,
            String documentId,
            List<PdfPageContent> pages,
            List<float[]> embeddings,
            int pageCount
    ) throws JsonProcessingException {
        LocalDateTime now = LocalDateTime.now();
        int chunkCount = 0;
        for (int index = 0; index < pages.size(); index++) {
            PdfPageContent page = pages.get(index);
            ChunkBgeM3 chunk = ChunkBgeM3.builder()
                    .id(UUID.randomUUID().toString())
                    .kbId(kbId)
                    .docId(documentId)
                    .content(page.content())
                    .metadata(toMetadata(page, pageCount, index))
                    .embedding(embeddings.get(index))
                    .createdAt(now)
                    .updatedAt(now)
                    .build();

            if (chunkBgeM3Mapper.insert(chunk) > 0) {
                chunkCount++;
                log.debug("Created pdf page chunk: page={}, chunkId={}, ocr={}",
                        page.page(), chunk.getId(), page.ocr());
            } else {
                log.warn("Failed to create pdf page chunk: page={}", page.page());
            }
        }
        return chunkCount;
    }

    private String toMetadata(PdfPageContent page, int pageCount, int chunkIndex)
            throws JsonProcessingException {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("type", "pdf");
        metadata.put("page", page.page());
        metadata.put("pageStart", page.page());
        metadata.put("pageEnd", page.page());
        metadata.put("pageCount", pageCount);
        metadata.put("chunkIndex", chunkIndex);
        metadata.put("ocr", page.ocr());
        metadata.put("charCount", meaningfulLength(page.content()));
        return objectMapper.writeValueAsString(metadata);
    }

    private int meaningfulLength(String text) {
        return text == null ? 0 : text.replaceAll("\\s+", "").length();
    }

    private record PdfPageContent(int page, String content, boolean ocr) {
    }
}
