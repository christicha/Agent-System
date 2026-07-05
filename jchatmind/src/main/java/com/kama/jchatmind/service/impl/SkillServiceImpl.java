package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.dto.SkillMetadata;
import com.kama.jchatmind.model.response.CreateSkillResponse;
import com.kama.jchatmind.model.response.GetSkillsResponse;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.mapper.SkillMapper;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.AgentMapper;
import com.kama.jchatmind.mapper.DocumentMapper;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.mapper.SkillAssetMapper;
import com.kama.jchatmind.mapper.SkillScriptMapper;
import com.kama.jchatmind.model.entity.Document;
import com.kama.jchatmind.model.entity.KnowledgeBase;
import com.kama.jchatmind.model.entity.SkillAsset;
import com.kama.jchatmind.model.entity.SkillScript;
import com.kama.jchatmind.model.vo.SkillVO;
import com.kama.jchatmind.service.DocumentIndexQueueService;
import com.kama.jchatmind.service.DocumentStorageService;
import com.kama.jchatmind.service.SkillMetadataService;
import com.kama.jchatmind.service.SkillService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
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
    private static final int ASSET_PREVIEW_LIMIT = 2000;
    private static final int MAX_TOOL_NAME_LENGTH = 64;
    private static final String REFERENCES_DIR = "references";
    private static final String SCRIPTS_DIR = "scripts";
    private static final String ASSETS_DIR = "assets";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final List<String> SCRIPT_DECLARATION_CANDIDATES = List.of(
            "skill-scripts.json",
            "scripts.json",
            "skill/skill-scripts.json",
            "skill/scripts.json",
            "scripts/skill-scripts.json",
            "scripts/scripts.json"
    );

    private final SkillMapper skillMapper;
    private final SkillScriptMapper skillScriptMapper;
    private final SkillAssetMapper skillAssetMapper;
    private final AgentMapper agentMapper;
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

            SkillPackageLayout layout = normalizeSkillPackage(skillRoot, skillMd);
            registerSkillScripts(skillRoot, layout.scripts(), skillId, userId);
            registerSkillAssets(skillRoot, layout.assets(), skillId, userId);
            indexSkillDocuments(layout.references(), skillMd, kbId, skillId, userId);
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
        agentMapper.removeSkillFromAgents(skillId, userId);
        skillScriptMapper.deleteBySkillIdAndUserId(skillId, userId);
        skillAssetMapper.deleteBySkillIdAndUserId(skillId, userId);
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
        for (String candidate : SKILL_MD_CANDIDATES) {
            Path skillMd = skillRoot.resolve(candidate).normalize();
            if (skillMd.startsWith(skillRoot) && Files.isRegularFile(skillMd)) {
                return skillMd;
            }
        }
        for (String candidate : README_CANDIDATES) {
            Path readme = skillRoot.resolve(candidate).normalize();
            if (readme.startsWith(skillRoot) && Files.isRegularFile(readme)) {
                return readme;
            }
        }
        try (var stream = Files.walk(skillRoot)) {
            List<Path> allMarkdown = stream
                    .filter(Files::isRegularFile)
                    .filter(this::isSkillMarkdownName)
                    .toList();
            return allMarkdown.stream()
                    .filter(path -> path.getFileName().toString().equalsIgnoreCase("SKILL.md"))
                    .findFirst()
                    .or(() -> allMarkdown.stream()
                            .filter(path -> path.getFileName().toString().equalsIgnoreCase("README.md"))
                            .findFirst())
                    .orElseThrow(() -> new BizException("Skill package must contain SKILL.md, skill.md, or README.md"));
        } catch (IOException e) {
            throw new BizException("Failed to scan skill package: " + e.getMessage());
        }
    }

    private boolean isSkillMarkdownName(Path path) {
        String filename = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase();
        return "skill.md".equals(filename) || "readme.md".equals(filename);
    }

    private SkillPackageLayout normalizeSkillPackage(Path skillRoot, Path skillMd) throws Exception {
        List<Path> scripts = new ArrayList<>();
        List<Path> references = new ArrayList<>();
        List<Path> assets = new ArrayList<>();

        for (Path source : collectPackageFiles(skillRoot)) {
            if (samePath(source, skillMd)) {
                continue;
            }
            if (isSupportedScript(source)) {
                scripts.add(source.toAbsolutePath().normalize());
            } else if (isSupportedReferenceDocument(source)) {
                references.add(copyToNormalizedDirectory(skillRoot, source, REFERENCES_DIR));
            } else if (isAssetCandidate(source)) {
                assets.add(source.toAbsolutePath().normalize());
            }
        }

        SkillPackageLayout layout = new SkillPackageLayout(
                scripts.stream().distinct().toList(),
                assets.stream().distinct().toList(),
                references.stream().distinct().toList()
        );
        writeSkillManifest(skillRoot, layout);
        log.info("Skill package normalized: root={}, scripts={}, references={}, assets={}",
                skillRoot, layout.scripts().size(), layout.references().size(), layout.assets().size());
        return layout;
    }

    private List<Path> collectPackageFiles(Path skillRoot) throws IOException {
        try (var stream = Files.walk(skillRoot)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> !isInsideRunsDirectory(skillRoot, path))
                    .filter(path -> !MANIFEST_FILE.equalsIgnoreCase(path.getFileName().toString()))
                    .toList();
        }
    }

    private Path copyToNormalizedDirectory(Path skillRoot, Path source, String directoryName) throws IOException {
        Path targetDir = skillRoot.resolve(directoryName).toAbsolutePath().normalize();
        Path normalizedSource = source.toAbsolutePath().normalize();
        if (normalizedSource.startsWith(targetDir)) {
            return source;
        }

        Files.createDirectories(targetDir);
        String filename = normalizedFilename(skillRoot, source);
        Path target = uniqueTargetPath(targetDir.resolve(filename));
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    private String normalizedFilename(Path skillRoot, Path source) {
        String relative = skillRoot.relativize(source).toString().replace("\\", "__").replace("/", "__");
        String sanitized = relative.replaceAll("[^a-zA-Z0-9._-]", "_");
        return sanitized.isBlank() ? source.getFileName().toString().replaceAll("[^a-zA-Z0-9._-]", "_") : sanitized;
    }

    private Path uniqueTargetPath(Path target) {
        if (!Files.exists(target)) {
            return target;
        }
        String filename = target.getFileName().toString();
        String base = stripExtension(filename);
        String extension = filename.contains(".") ? filename.substring(filename.lastIndexOf('.')) : "";
        Path parent = target.getParent();
        int index = 1;
        Path candidate;
        do {
            candidate = parent.resolve(base + "_" + index++ + extension);
        } while (Files.exists(candidate));
        return candidate;
    }

    private boolean samePath(Path left, Path right) {
        return left.toAbsolutePath().normalize().equals(right.toAbsolutePath().normalize());
    }

    private boolean isAssetCandidate(Path path) {
        String filename = path.getFileName() == null ? "" : path.getFileName().toString();
        return !filename.isBlank() && !filename.startsWith(".");
    }

    private void writeSkillManifest(Path skillRoot, SkillPackageLayout layout) throws IOException {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("references", toRelativePaths(skillRoot, layout.references()));
        manifest.put("scripts", toRelativePaths(skillRoot, layout.scripts()));
        manifest.put("assets", toRelativePaths(skillRoot, layout.assets()));
        Files.writeString(
                skillRoot.resolve(MANIFEST_FILE),
                objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(manifest),
                StandardCharsets.UTF_8
        );
    }

    private List<String> toRelativePaths(Path skillRoot, List<Path> paths) {
        return paths.stream()
                .map(path -> skillRoot.relativize(path).toString().replace("\\", "/"))
                .toList();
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

    private void indexSkillDocuments(List<Path> referenceDocs, Path skillMd, String kbId, String skillId, String userId) throws Exception {
        List<Path> docs = new ArrayList<>();
        for (Path referenceDoc : referenceDocs) {
            if (!docs.contains(referenceDoc)) {
                docs.add(referenceDoc);
            }
        }

        for (Path doc : docs) {
            createDocumentAndEnqueue(kbId, skillId, userId, doc);
        }
    }

    private void registerSkillScripts(Path skillRoot, List<Path> scripts, String skillId, String userId) throws Exception {
        Map<String, SkillScriptDeclaration> declarations = loadScriptDeclarations(skillRoot);
        int index = 0;
        for (Path script : scripts) {
            String scriptId = UUID.randomUUID().toString();
            String filename = script.getFileName().toString();
            String relativePath = skillRoot.relativize(script).toString().replace("\\", "/");
            SkillScriptDeclaration declaration = declarations.get(relativePath);
            String runtime = StringUtils.hasText(declaration == null ? null : declaration.runtime())
                    ? declaration.runtime()
                    : runtimeOf(filename);
            String toolName = StringUtils.hasText(declaration == null ? null : declaration.toolName())
                    ? declaration.toolName()
                    : buildToolName(skillId, filename, index++);
            LocalDateTime now = LocalDateTime.now();
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("relativePath", relativePath);
            metadata.put("sourceType", "SKILL_SCRIPT");
            metadata.put("executionMode", scriptExecutionMode(declaration));
            if (declaration != null) {
                metadata.put("command", declaration.command());
                metadata.put("workingDirectory", declaration.workingDirectory());
                metadata.put("requiredArgs", declaration.requiredArgs());
                metadata.put("argStyle", declaration.argStyle());
            }
            SkillScript skillScript = SkillScript.builder()
                    .id(scriptId)
                    .skillId(skillId)
                    .userId(userId)
                    .toolName(toolName)
                    .name(stripExtension(filename))
                    .description(StringUtils.hasText(declaration == null ? null : declaration.description())
                            ? declaration.description()
                            : extractScriptDescription(script))
                    .scriptPath(script.toAbsolutePath().normalize().toString())
                    .runtime(runtime)
                    .metadata(objectMapper.writeValueAsString(metadata))
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            skillScriptMapper.insert(skillScript);
            log.info("Skill script registered: skillId={}, toolName={}, path={}", skillId, toolName, script);
        }
    }

    private Map<String, SkillScriptDeclaration> loadScriptDeclarations(Path skillRoot) {
        for (String candidate : SCRIPT_DECLARATION_CANDIDATES) {
            Path config = skillRoot.resolve(candidate).normalize();
            if (!config.startsWith(skillRoot) || !Files.isRegularFile(config)) {
                continue;
            }
            try {
                Map<String, Object> root = objectMapper.readValue(
                        Files.readString(config, StandardCharsets.UTF_8),
                        new TypeReference<>() {
                        }
                );
                Object scriptsValue = root.get("scripts");
                if (!(scriptsValue instanceof List<?> scriptsList)) {
                    return Map.of();
                }
                Map<String, SkillScriptDeclaration> declarations = new LinkedHashMap<>();
                for (Object item : scriptsList) {
                    if (!(item instanceof Map<?, ?> raw)) {
                        continue;
                    }
                    SkillScriptDeclaration declaration = toScriptDeclaration(raw);
                    if (declaration == null || !StringUtils.hasText(declaration.path())) {
                        continue;
                    }
                    declarations.put(normalizeRelativePath(declaration.path()), declaration);
                }
                log.info("Loaded skill script declarations: config={}, count={}", config, declarations.size());
                return declarations;
            } catch (Exception e) {
                log.warn("Failed to load skill script declaration file: {}", config, e);
                return Map.of();
            }
        }
        return Map.of();
    }

    private SkillScriptDeclaration toScriptDeclaration(Map<?, ?> raw) {
        String path = stringValue(raw.get("path"));
        List<String> command = stringList(raw.get("command"));
        return new SkillScriptDeclaration(
                path,
                stringValue(raw.get("toolName")),
                stringValue(raw.get("description")),
                StringUtils.hasText(stringValue(raw.get("runtime"))) ? stringValue(raw.get("runtime")) : "command",
                command,
                stringValue(raw.get("workingDirectory")),
                stringList(raw.get("requiredArgs")),
                stringValue(raw.get("argStyle")),
                normalizeScriptExecutionMode(raw)
        );
    }

    private String normalizeScriptExecutionMode(Map<?, ?> raw) {
        String rawMode = firstText(
                raw.get("mode"),
                raw.get("executionMode"),
                raw.get("exposure"),
                raw.get("type")
        );
        Object cliOnly = raw.get("cliOnly");
        if (cliOnly instanceof Boolean bool && bool) {
            return "CLI_ONLY";
        }
        if (!StringUtils.hasText(rawMode)) {
            return "DIRECT";
        }
        String normalized = rawMode.trim().toLowerCase().replace("-", "_");
        return switch (normalized) {
            case "cli", "cli_only", "command_only", "hidden_cli" -> "CLI_ONLY";
            case "direct", "tool", "direct_tool" -> "DIRECT";
            default -> "DIRECT";
        };
    }

    private String firstText(Object... values) {
        for (Object value : values) {
            String text = stringValue(value);
            if (StringUtils.hasText(text)) {
                return text;
            }
        }
        return "";
    }

    private String scriptExecutionMode(SkillScriptDeclaration declaration) {
        return declaration == null || !StringUtils.hasText(declaration.executionMode())
                ? "DIRECT"
                : declaration.executionMode();
    }

    private List<String> stringList(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(this::stringValue)
                    .filter(StringUtils::hasText)
                    .toList();
        }
        String text = stringValue(value);
        if (!StringUtils.hasText(text)) {
            return List.of();
        }
        return splitCommandLine(text);
    }

    private List<String> splitCommandLine(String command) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char ch = command.charAt(i);
            if ((ch == '"' || ch == '\'') && (!quoted || quote == ch)) {
                quoted = !quoted;
                quote = quoted ? ch : 0;
                continue;
            }
            if (Character.isWhitespace(ch) && !quoted) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(ch);
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private String stringValue(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private String normalizeRelativePath(String value) {
        return value == null ? "" : value.replace("\\", "/").replaceAll("^/+", "");
    }

    private void registerSkillAssets(Path skillRoot, List<Path> assets, String skillId, String userId) throws Exception {
        for (Path asset : assets) {
            String assetId = UUID.randomUUID().toString();
            String filename = asset.getFileName().toString();
            LocalDateTime now = LocalDateTime.now();
            String relativePath = skillRoot.relativize(asset).toString().replace("\\", "/");
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("sourceType", "SKILL_ASSET");
            metadata.put("relativePath", relativePath);
            SkillAsset skillAsset = SkillAsset.builder()
                    .id(assetId)
                    .skillId(skillId)
                    .userId(userId)
                    .filename(filename)
                    .relativePath(relativePath)
                    .filePath(asset.toAbsolutePath().normalize().toString())
                    .contentType(resolveContentType(asset))
                    .size(Files.size(asset))
                    .contentPreview(readAssetPreview(asset))
                    .metadata(objectMapper.writeValueAsString(metadata))
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            skillAssetMapper.insert(skillAsset);
            log.info("Skill asset registered: skillId={}, assetId={}, path={}", skillId, assetId, asset);
        }
    }

    private boolean isInsideRunsDirectory(Path skillRoot, Path path) {
        Path runs = skillRoot.resolve("runs").toAbsolutePath().normalize();
        return path.toAbsolutePath().normalize().startsWith(runs);
    }

    private boolean isSupportedScript(Path path) {
        String filename = path.getFileName().toString().toLowerCase();
        return filename.endsWith(".py")
                || filename.endsWith(".js")
                || filename.endsWith(".mjs")
                || filename.endsWith(".sh")
                || filename.endsWith(".ps1")
                || filename.endsWith(".bat")
                || filename.endsWith(".cmd");
    }

    private String runtimeOf(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".py")) return "python";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "node";
        if (lower.endsWith(".sh")) return "bash";
        if (lower.endsWith(".ps1")) return "powershell";
        if (lower.endsWith(".bat") || lower.endsWith(".cmd")) return "cmd";
        return "unknown";
    }

    private String buildToolName(String skillId, String filename, int index) {
        String base = stripExtension(filename)
                .replaceAll("[^a-zA-Z0-9_]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "")
                .toLowerCase();
        if (!base.matches("[a-zA-Z].*")) {
            base = "script_" + base;
        }
        String prefix = skillId.replace("-", "").substring(0, 8);
        String toolName = "skill_" + prefix + "_" + base + "_" + index;
        if (toolName.length() <= MAX_TOOL_NAME_LENGTH) {
            return toolName;
        }
        String suffix = "_" + index;
        return toolName.substring(0, MAX_TOOL_NAME_LENGTH - suffix.length()).replaceAll("_+$", "") + suffix;
    }

    private String extractScriptDescription(Path script) {
        try {
            List<String> lines = Files.readAllLines(script, StandardCharsets.UTF_8);
            for (String line : lines.stream().limit(12).toList()) {
                String trimmed = line.trim();
                if (trimmed.startsWith("#") || trimmed.startsWith("//") || trimmed.startsWith("REM")) {
                    String description = trimmed.replaceFirst("^(#|//|REM)\\s*", "").trim();
                    if (!description.isBlank()) {
                        return description;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Execute skill script " + script.getFileName();
    }

    private String resolveContentType(Path path) {
        try {
            String detected = Files.probeContentType(path);
            if (detected != null) {
                return detected;
            }
        } catch (IOException ignored) {
        }
        String guessed = URLConnection.guessContentTypeFromName(path.getFileName().toString());
        return guessed == null ? "application/octet-stream" : guessed;
    }

    private String readAssetPreview(Path path) {
        String contentType = resolveContentType(path);
        if (!contentType.startsWith("text/")
                && !path.getFileName().toString().toLowerCase().matches(".*\\.(json|md|csv|txt|xml|html|css|js)$")) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            String content = new String(bytes, StandardCharsets.UTF_8);
            return content.length() <= ASSET_PREVIEW_LIMIT
                    ? content
                    : content.substring(0, ASSET_PREVIEW_LIMIT);
        } catch (Exception e) {
            return "";
        }
    }

    private String stripExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    private boolean isSupportedReferenceDocument(Path path) {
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
        int scriptCount = skillScriptMapper.selectBySkillIdAndUserId(skill.getId(), skill.getUserId()).size();
        int assetCount = skillAssetMapper.selectBySkillIdAndUserId(skill.getId(), skill.getUserId()).size();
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
                .scriptCount(scriptCount)
                .assetCount(assetCount)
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

    private record SkillPackageLayout(List<Path> scripts, List<Path> assets, List<Path> references) {
    }

    private record SkillScriptDeclaration(
            String path,
            String toolName,
            String description,
            String runtime,
            List<String> command,
            String workingDirectory,
            List<String> requiredArgs,
            String argStyle,
            String executionMode
    ) {
    }
}
