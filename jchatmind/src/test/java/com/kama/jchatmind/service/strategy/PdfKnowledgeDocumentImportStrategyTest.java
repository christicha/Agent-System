package com.kama.jchatmind.service.strategy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.mapper.ChunkBgeM3Mapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.PaddleOcrService;
import com.kama.jchatmind.service.RagService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PdfKnowledgeDocumentImportStrategyTest {

    @TempDir
    Path tempDir;

    @Test
    void cleansPagesAndEmbedsThemInOneBatch() throws Exception {
        Path pdf = tempDir.resolve("batch.pdf");
        createPdf(pdf, List.of(
                "First page contains enough searchable text.",
                "Second page also contains searchable text."
        ));

        DocumentStorageService storage = mock(DocumentStorageService.class);
        RagService ragService = mock(RagService.class);
        ChunkBgeM3Mapper mapper = mock(ChunkBgeM3Mapper.class);
        PaddleOcrService paddleOcrService = mock(PaddleOcrService.class);
        when(storage.getFilePath("batch.pdf")).thenReturn(pdf);
        when(paddleOcrService.recognize(any(PDDocument.class), anyList())).thenReturn(Map.of());
        when(ragService.embedAll(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return texts.stream().map(ignored -> new float[1024]).toList();
        });
        when(mapper.insert(any(ChunkBgeM3.class))).thenReturn(1);

        PdfKnowledgeDocumentImportStrategy strategy = new PdfKnowledgeDocumentImportStrategy(
                storage,
                ragService,
                mapper,
                new DefaultPdfTextCleaningStrategy(),
                paddleOcrService,
                new ObjectMapper()
        );
        ReflectionTestUtils.setField(strategy, "minTextChars", 5);
        ReflectionTestUtils.setField(strategy, "embeddingBatchSize", 32);

        strategy.importDocument("00000000-0000-0000-0000-000000000001",
                "00000000-0000-0000-0000-000000000002", "batch.pdf");

        ArgumentCaptor<List<String>> textsCaptor = ArgumentCaptor.forClass(List.class);
        verify(ragService, times(1)).embedAll(textsCaptor.capture());
        assertEquals(2, textsCaptor.getValue().size());

        ArgumentCaptor<ChunkBgeM3> chunkCaptor = ArgumentCaptor.forClass(ChunkBgeM3.class);
        verify(mapper, times(2)).insert(chunkCaptor.capture());
        assertEquals(2, chunkCaptor.getAllValues().size());
        assertTrue(chunkCaptor.getAllValues().get(0).getMetadata().contains("\"page\":1"));
        assertTrue(chunkCaptor.getAllValues().get(1).getMetadata().contains("\"page\":2"));
    }

    private void createPdf(Path path, List<String> pages) throws Exception {
        try (PDDocument document = new PDDocument()) {
            for (String text : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(PDType1Font.HELVETICA, 12);
                    content.newLineAtOffset(72, 720);
                    content.showText(text);
                    content.endText();
                }
            }
            document.save(path.toFile());
        }
    }
}
