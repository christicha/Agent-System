package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.converter.DocumentConverter;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.DocumentMapper;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.model.dto.DocumentDTO;
import com.kama.jchatmind.model.entity.Document;
import com.kama.jchatmind.model.request.CreateDocumentRequest;
import com.kama.jchatmind.model.request.UpdateDocumentRequest;
import com.kama.jchatmind.model.response.CreateDocumentResponse;
import com.kama.jchatmind.model.response.GetDocumentsResponse;
import com.kama.jchatmind.model.vo.DocumentVO;
import com.kama.jchatmind.service.DocumentFacadeService;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.strategy.KnowledgeDocumentImportStrategyFactory;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@AllArgsConstructor
@Slf4j
public class DocumentFacadeServiceImpl implements DocumentFacadeService {

    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentConverter documentConverter;
    private final DocumentStorageService documentStorageService;
    private final KnowledgeDocumentImportStrategyFactory importStrategyFactory;
    private final CurrentUser currentUser;

    @Override
    public GetDocumentsResponse getDocuments() {
        List<Document> documents = documentMapper.selectAllByUserId(requireCurrentUserId());
        return toResponse(documents);
    }

    @Override
    public GetDocumentsResponse getDocumentsByKbId(String kbId) {
        String userId = requireCurrentUserId();
        requireKnowledgeBase(kbId, userId);
        List<Document> documents = documentMapper.selectByKbIdAndUserId(kbId, userId);
        return toResponse(documents);
    }

    @Override
    public CreateDocumentResponse createDocument(CreateDocumentRequest request) {
        try {
            String userId = requireCurrentUserId();
            requireKnowledgeBase(request.getKbId(), userId);

            DocumentDTO documentDTO = documentConverter.toDTO(request);
            Document document = documentConverter.toEntity(documentDTO);

            LocalDateTime now = LocalDateTime.now();
            document.setCreatedAt(now);
            document.setUpdatedAt(now);

            int result = documentMapper.insert(document);
            if (result <= 0) {
                throw new BizException("Failed to create document");
            }

            return CreateDocumentResponse.builder()
                    .documentId(document.getId())
                    .build();
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize document: " + e.getMessage());
        }
    }

    @Override
    public CreateDocumentResponse uploadDocument(String kbId, MultipartFile file) {
        try {
            String userId = requireCurrentUserId();
            requireKnowledgeBase(kbId, userId);

            if (file.isEmpty()) {
                throw new BizException("Uploaded file is empty");
            }

            String originalFilename = file.getOriginalFilename();
            String filetype = getFileType(originalFilename);
            long fileSize = file.getSize();
            LocalDateTime now = LocalDateTime.now();

            DocumentDTO documentDTO = DocumentDTO.builder()
                    .kbId(kbId)
                    .filename(originalFilename)
                    .filetype(filetype)
                    .size(fileSize)
                    .build();

            Document document = documentConverter.toEntity(documentDTO);
            document.setCreatedAt(now);
            document.setUpdatedAt(now);

            int result = documentMapper.insert(document);
            if (result <= 0) {
                throw new BizException("Failed to create document record");
            }

            String documentId = document.getId();
            String filePath = documentStorageService.saveFile(kbId, documentId, file);
            updateDocumentFilePath(documentDTO, documentId, filePath, now, userId);

            log.info("Document uploaded: kbId={}, documentId={}, filename={}",
                    kbId, documentId, originalFilename);

            importStrategyFactory.getStrategy(filetype)
                    .ifPresentOrElse(
                            strategy -> strategy.importDocument(kbId, documentId, filePath),
                            () -> log.warn("No knowledge import strategy found for file type: {}", filetype)
                    );

            return CreateDocumentResponse.builder()
                    .documentId(documentId)
                    .build();
        } catch (IOException e) {
            log.error("Failed to save uploaded file", e);
            throw new BizException("Failed to save uploaded file: " + e.getMessage());
        }
    }

    @Override
    public void deleteDocument(String documentId) {
        String userId = requireCurrentUserId();
        Document document = documentMapper.selectByIdAndUserId(documentId, userId);
        if (document == null) {
            throw new BizException("Document does not exist or is not accessible: " + documentId);
        }

        try {
            DocumentDTO documentDTO = documentConverter.toDTO(document);
            if (documentDTO.getMetadata() != null && documentDTO.getMetadata().getFilePath() != null) {
                documentStorageService.deleteFile(documentDTO.getMetadata().getFilePath());
            }
        } catch (Exception e) {
            log.warn("Failed to delete stored file, continuing with document record deletion: documentId={}, error={}",
                    documentId, e.getMessage());
        }

        int result = documentMapper.deleteByIdAndUserId(documentId, userId);
        if (result <= 0) {
            throw new BizException("Failed to delete document");
        }
    }

    @Override
    public void updateDocument(String documentId, UpdateDocumentRequest request) {
        try {
            String userId = requireCurrentUserId();
            Document existingDocument = documentMapper.selectByIdAndUserId(documentId, userId);
            if (existingDocument == null) {
                throw new BizException("Document does not exist or is not accessible: " + documentId);
            }

            DocumentDTO documentDTO = documentConverter.toDTO(existingDocument);
            documentConverter.updateDTOFromRequest(documentDTO, request);

            Document updatedDocument = documentConverter.toEntity(documentDTO);
            updatedDocument.setId(existingDocument.getId());
            updatedDocument.setKbId(existingDocument.getKbId());
            updatedDocument.setCreatedAt(existingDocument.getCreatedAt());
            updatedDocument.setUpdatedAt(LocalDateTime.now());

            int result = documentMapper.updateByIdAndUserId(updatedDocument, userId);
            if (result <= 0) {
                throw new BizException("Failed to update document");
            }
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize document update: " + e.getMessage());
        }
    }

    private GetDocumentsResponse toResponse(List<Document> documents) {
        List<DocumentVO> result = new ArrayList<>();
        for (Document document : documents) {
            try {
                result.add(documentConverter.toVO(document));
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return GetDocumentsResponse.builder()
                .documents(result.toArray(new DocumentVO[0]))
                .build();
    }

    private void updateDocumentFilePath(
            DocumentDTO documentDTO,
            String documentId,
            String filePath,
            LocalDateTime now,
            String userId
    ) throws JsonProcessingException {
        DocumentDTO.MetaData metadata = new DocumentDTO.MetaData();
        metadata.setFilePath(filePath);
        documentDTO.setMetadata(metadata);
        documentDTO.setId(documentId);
        documentDTO.setCreatedAt(now);
        documentDTO.setUpdatedAt(now);

        Document updatedDocument = documentConverter.toEntity(documentDTO);
        updatedDocument.setId(documentId);
        updatedDocument.setCreatedAt(now);
        updatedDocument.setUpdatedAt(now);

        documentMapper.updateByIdAndUserId(updatedDocument, userId);
    }

    private void requireKnowledgeBase(String kbId, String userId) {
        if (kbId == null || kbId.isBlank()) {
            throw new BizException("Knowledge base cannot be empty");
        }
        if (knowledgeBaseMapper.selectByIdAndUserId(kbId, userId) == null) {
            throw new BizException("Knowledge base does not exist or is not accessible: " + kbId);
        }
    }

    private String requireCurrentUserId() {
        String userId = currentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BizException("User is not logged in");
        }
        return userId;
    }

    private String getFileType(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "unknown";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }
}
