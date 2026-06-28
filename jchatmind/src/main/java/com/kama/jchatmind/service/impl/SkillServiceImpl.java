package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.dto.SkillMetadata;
import com.kama.jchatmind.model.response.CreateSkillResponse;
import com.kama.jchatmind.model.response.GetSkillsResponse;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.mapper.SkillMapper;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.DocumentMapper;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.model.entity.Document;
import com.kama.jchatmind.model.entity.KnowledgeBase;
import com.kama.jchatmind.model.vo.SkillVO;
import com.kama.jchatmind.service.DocumentIndexQueueService;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.SkillMetadataService;
import com.kama.jchatmind.service.SkillService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
@RequiredArgsConstructor
@Slf4j
public class SkillServiceImpl implements SkillService {
    private static final List<String> README_CANDIDATES = List.of(
            "README.md",
            "readme.md",
            "skill/README.md",
            "skill/readme.md"
    );
    private static final List<String> SKILL_MD_CANDIDATES = List.of(
            "SKILL.md",
            "skill.md",
            "skill/SKILL.md",
            "skill/skill.md"
    );
    private static final String STATUS_READY = "READY";
    private static final String STATUS_INDEXING = "INDEXING";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_PARTIAL_READY = "PARTIAL_READY";
    private static final String UPLOAD_STATUS_RECEIVED = "RECEIVED";
    private static final String DOCUMENT_STATUS_COMPLETED = "COMPLETED";
    private static final String DOCUMENT_STATUS_FAILED = "FAILED";

    private final SkillMapper skillMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentMapper documentMapper;
    private final DocumentStorageService documentStorageService;
    private final DocumentIndexQueueService documentIndexQueueService;
    private final SkillMetadataService skillMetadataService;
    private final ObjectMapper objectMapper;
    private final CurrentUser currentUser;

    @Value("${skill.storage.base-path:./data/skills}")
    private String skillStorageBasePath;

    @Override
    public GetSkillsResponse getSkills() {
        String userId = requireCurrentUserId();
        List<SkillVO> result = skillMapper.selectAllByUserId(userId)
                .stream()
                .map(this::toVO)
                .toList();
        return GetSkillsResponse.builder()
                .skills(result.toArray(new SkillVO[0]))
                .build();
    }

    @Override
    public CreateSkillResponse uploadSkill(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException("Skill zip cannot be empty");
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.toLowerCase().endsWith(".zip")) {
            throw new BizException("Skill package must be a zip file");
        }

        String userId = requireCurrentUserId();
        String skillId = UUID.randomUUID().toString();
        Path skillRoot = Path.of(skillStorageBasePath, userId, skillId).toAbsolutePath().normalize();

        try {
            Files.createDirectories(skillRoot);
            unzip(file.getInputStream(), skillRoot);

            Path skillMd = findSkillMarkdown(skillRoot);

            String skillMdContent = Files.readString(skillMd);
            SkillMetadata metadata = skillMetadataService.extract(originalFilename, skillMdContent);
            String name = metadata.getName();
            String description = metadata.getDescription();
            String kbId = createSkillKnowledgeBase(userId, skillId, name, description);

            Skill skill = Skill.builder()
                    .id(skillId)
                    .userId(userId)
                    .kbId(kbId)
                    .name(name)
                    .description(description)
                    .rootPath(skillRoot.toString())
                    .skillMdPath(skillMd.toString())
                    .metadata(objectMapper.writeValueAsString(metadata))
                    .status(STATUS_READY)
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build();

            if (skillMapper.insert(skill) <= 0) {
                throw new BizException("Failed to create skill");
            }

            indexSkillDocuments(skillRoot, skillMd, kbId, skillId, userId);
            return CreateSkillResponse.builder().skillId(skillId).build();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to upload skill", e);
            throw new BizException("Failed to upload skill: " + e.getMessage());
        }
    }

    @Override
    public void deleteSkill(String skillId) {
        String userId = requireCurrentUserId();
        Skill skill = skillMapper.selectByIdAndUserId(skillId, userId);
        if (skill == null) {
            throw new BizException("Skill does not exist or is not accessible: " + skillId);
        }
        int deleted = skillMapper.deleteByIdAndUserId(skillId, userId);
        if (deleted <= 0) {
            throw new BizException("Failed to delete skill");
        }
        knowledgeBaseMapper.deleteByIdAndUserId(skill.getKbId(), userId);
        deleteDirectoryQuietly(Path.of(skill.getRootPath()));
    }

    @Override
    public List<Skill> findSkillsForAgent(List<String> skillIds, String userId) {
        if (skillIds == null || skillIds.isEmpty()) {
            return List.of();
        }
        return skillMapper.selectByIdBatchAndUserId(skillIds, userId);
    }

    private void unzip(InputStream inputStream, Path targetRoot) throws IOException {
        try (ZipInputStream zipInputStream = new ZipInputStream(inputStream)) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                String normalizedName = entry.getName().replace("\\", "/");
                if (normalizedName.startsWith("/") || normalizedName.contains("../")) {
                    throw new BizException("Illegal zip entry path: " + entry.getName());
                }
                Path target = targetRoot.resolve(normalizedName).normalize();
                if (!target.startsWith(targetRoot)) {
                    throw new BizException("Illegal zip entry path: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                Path parent = target.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.copy(zipInputStream, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private Path findSkillMarkdown(Path skillRoot) {
        for (String candidate : README_CANDIDATES) {
            Path readme = skillRoot.resolve(candidate).normalize();
            if (readme.startsWith(skillRoot) && Files.isRegularFile(readme)) {
                return readme;
            }
        }
        for (String candidate : SKILL_MD_CANDIDATES) {
            Path skillMd = skillRoot.resolve(candidate).normalize();
            if (skillMd.startsWith(skillRoot) && Files.isRegularFile(skillMd)) {
                return skillMd;
            }
        }
        throw new BizException("Skill package must contain README.md, SKILL.md, or skill.md");
    }

    private String createSkillKnowledgeBase(String userId, String skillId, String name, String description)
            throws JsonProcessingException {
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sourceType", "SKILL_KB");
        metadata.put("skillId", skillId);
        KnowledgeBase knowledgeBase = KnowledgeBase.builder()
                .userId(userId)
                .name("Skill: " + name)
                .description(description)
                .metadata(objectMapper.writeValueAsString(metadata))
                .createdAt(now)
                .updatedAt(now)
                .build();
        if (knowledgeBaseMapper.insert(knowledgeBase) <= 0) {
            throw new BizException("Failed to create skill knowledge base");
        }
        return knowledgeBase.getId();
    }

    private void indexSkillDocuments(Path skillRoot, Path skillMd, String kbId, String skillId, String userId) throws Exception {
        List<Path> docs = new ArrayList<>();
        docs.add(skillMd);
        collectNestedKnowledgeDocuments(skillRoot, docs);

        for (Path doc : docs) {
            createDocumentAndEnqueue(kbId, skillId, userId, doc);
        }
    }

    private void collectNestedKnowledgeDocuments(Path skillRoot, List<Path> docs) throws IOException {
        try (var stream = Files.walk(skillRoot)) {
            List<Path> knowledgeDirs = stream
                    .filter(Files::isDirectory)
                    .filter(this::isKnowledgeDirectory)
                    .toList();
            for (Path knowledgeDir : knowledgeDirs) {
                collectKnowledgeDocuments(knowledgeDir, docs);
            }
        }
    }

    private boolean isKnowledgeDirectory(Path path) {
        String dirName = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase();
        return "references".equals(dirName) || "knowledge".equals(dirName);
    }

    private void collectKnowledgeDocuments(Path knowledgeDir, List<Path> docs) throws IOException {
        try (var stream = Files.walk(knowledgeDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(this::isSupportedKnowledgeDocument)
                    .filter(path -> !docs.contains(path))
                    .forEach(docs::add);
        }
    }

    private boolean isSupportedKnowledgeDocument(Path path) {
        String fileName = path.getFileName().toString().toLowerCase();
        return fileName.endsWith(".md") || fileName.endsWith(".markdown") || fileName.endsWith(".pdf");
    }

    private void createDocumentAndEnqueue(String kbId, String skillId, String userId, Path source) throws Exception {
        String documentId = UUID.randomUUID().toString();
        String filename = source.getFileName().toString();
        String fileType = getFileType(filename);
        String safeFilename = filename.replaceAll("[^a-zA-Z0-9._-]", "_");
        String relativePath = Path.of(kbId, documentId, safeFilename).toString().replace("\\", "/");
        Path target = documentStorageService.getFilePath(relativePath).toAbsolutePath().normalize();
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("filePath", relativePath);
        metadata.put("sourceType", "SKILL_PACKAGE");
        metadata.put("skillId", skillId);
        metadata.put("originalPath", source.toString());

        LocalDateTime now = LocalDateTime.now();
        Document document = Document.builder()
                .id(documentId)
                .kbId(kbId)
                .filename(filename)
                .filetype(fileType)
                .size(Files.size(source))
                .metadata(objectMapper.writeValueAsString(metadata))
                .status("PENDING")
                .progress(0)
                .createdAt(now)
                .updatedAt(now)
                .build();
        if (documentMapper.insert(document) <= 0) {
            throw new BizException("Failed to create skill document: " + filename);
        }
        documentIndexQueueService.enqueue(kbId, documentId, fileType, relativePath);
        log.info("Skill document enqueued: skillId={}, documentId={}, filename={}", skillId, documentId, filename);
    }

    private SkillVO toVO(Skill skill) {
        SkillMetadata metadata = parseMetadata(skill);
        List<Document> documents = documentMapper.selectByKbId(skill.getKbId());
        int total = documents.size();
        int completed = 0;
        int failed = 0;
        int indexing = 0;
        for (Document document : documents) {
            String status = document.getStatus();
            if (DOCUMENT_STATUS_COMPLETED.equals(status)) {
                completed++;
            } else if (DOCUMENT_STATUS_FAILED.equals(status)) {
                failed++;
            } else {
                indexing++;
            }
        }
        String indexStatus = resolveIndexStatus(total, completed, failed, indexing);
        int progress = total == 0 ? 0 : Math.round((completed * 100.0f) / total);
        return SkillVO.builder()
                .id(skill.getId())
                .name(skill.getName())
                .description(skill.getDescription())
                .knowledgeBaseId(skill.getKbId())
                .whenToUse(metadata.getWhenToUse())
                .howToUse(metadata.getHowToUse())
                .constraints(metadata.getConstraints())
                .outputFormat(metadata.getOutputFormat())
                .uploadStatus(UPLOAD_STATUS_RECEIVED)
                .status(indexStatus)
                .totalDocuments(total)
                .completedDocuments(completed)
                .failedDocuments(failed)
                .indexingDocuments(indexing)
                .indexProgress(progress)
                .build();
    }

    private SkillMetadata parseMetadata(Skill skill) {
        try {
            if (skill.getMetadata() != null && !skill.getMetadata().isBlank()) {
                return objectMapper.readValue(skill.getMetadata(), SkillMetadata.class);
            }
        } catch (Exception e) {
            log.warn("Failed to parse skill metadata: skillId={}", skill.getId(), e);
        }
        return SkillMetadata.builder()
                .name(skill.getName())
                .description(skill.getDescription())
                .whenToUse(skill.getDescription())
                .howToUse("")
                .constraints("")
                .outputFormat("")
                .build();
    }

    private String resolveIndexStatus(int total, int completed, int failed, int indexing) {
        if (total == 0 || indexing > 0) {
            return STATUS_INDEXING;
        }
        if (failed == total) {
            return STATUS_FAILED;
        }
        if (completed > 0 && failed > 0) {
            return STATUS_PARTIAL_READY;
        }
        return STATUS_READY;
    }

    private String getFileType(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "unknown";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }

    private void deleteDirectoryQuietly(Path path) {
        if (path == null || !Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted((left, right) -> right.compareTo(left))
                    .forEach(item -> {
                        try {
                            Files.deleteIfExists(item);
                        } catch (IOException e) {
                            log.warn("Failed to delete skill file: {}", item, e);
                        }
                    });
        } catch (IOException e) {
            log.warn("Failed to delete skill root: {}", path, e);
        }
    }

    private String requireCurrentUserId() {
        String userId = currentUser.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BizException("User is not logged in");
        }
        return userId;
    }
}
