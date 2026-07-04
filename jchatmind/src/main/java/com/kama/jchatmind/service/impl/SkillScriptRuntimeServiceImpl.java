package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.agent.tools.ToolResult;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.SkillAssetMapper;
import com.kama.jchatmind.mapper.SkillScriptMapper;
import com.kama.jchatmind.model.dto.SkillScriptExecutionResult;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.model.entity.SkillAsset;
import com.kama.jchatmind.model.entity.SkillScript;
import com.kama.jchatmind.service.SkillScriptRuntimeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class SkillScriptRuntimeServiceImpl implements SkillScriptRuntimeService {

    private static final int MAX_TOOL_NAME_LENGTH = 64;

    private static final List<String> GENERATED_FILE_EXCLUDED_DIRS = List.of(
            "script", "scripts", "asset", "assets", "knowledge", "references", "runs"
    );

    private static final String INPUT_SCHEMA = """
            {
              "type": "object",
              "description": "Arguments for the skill script. Put all script inputs as JSON fields.",
              "additionalProperties": true
            }
            """;

    private final SkillScriptMapper skillScriptMapper;
    private final SkillAssetMapper skillAssetMapper;
    private final CurrentUser currentUser;
    private final ObjectMapper objectMapper;

    @Value("${skill.sandbox.timeout-ms:15000}")
    private long timeoutMs;

    @Value("${skill.sandbox.python-command:python}")
    private String pythonCommand;

    @Value("${skill.sandbox.node-command:node}")
    private String nodeCommand;

    @Value("${skill.sandbox.bash-command:bash}")
    private String bashCommand;

    @Value("${skill.sandbox.powershell-command:powershell}")
    private String powershellCommand;

    @Override
    public List<SkillScript> findScriptsForSkills(List<Skill> skills) {
        List<String> skillIds = skillIds(skills);
        if (skillIds.isEmpty()) {
            return List.of();
        }
        String userId = resolveUserId(skills);
        return skillScriptMapper.selectBySkillIdsAndUserId(skillIds, userId);
    }

    @Override
    public List<SkillAsset> findAssetsForSkills(List<Skill> skills) {
        List<String> skillIds = skillIds(skills);
        if (skillIds.isEmpty()) {
            return List.of();
        }
        String userId = resolveUserId(skills);
        return skillAssetMapper.selectBySkillIdsAndUserId(skillIds, userId);
    }

    @Override
    public List<ToolCallback> buildToolCallbacks(List<Skill> activatedSkills) {
        Map<String, Skill> skillById = activatedSkills == null
                ? Map.of()
                : activatedSkills.stream().collect(Collectors.toMap(Skill::getId, skill -> skill));
        List<SkillScript> scripts = findScriptsForSkills(activatedSkills);
        List<SkillAsset> assets = findAssetsForSkills(activatedSkills);
        Map<String, List<SkillAsset>> assetsBySkillId = assets.stream()
                .collect(Collectors.groupingBy(SkillAsset::getSkillId));

        List<ToolCallback> callbacks = new ArrayList<>();
        for (SkillScript script : scripts) {
            Skill skill = skillById.get(script.getSkillId());
            if (skill == null) {
                continue;
            }
            String toolName = effectiveToolName(script);
            callbacks.add(FunctionToolCallback
                    .builder(toolName, (Map<String, Object> args) ->
                            executeScript(skill, script, assetsBySkillId.getOrDefault(skill.getId(), List.of()), args))
                    .description(buildToolDescription(skill, script, assetsBySkillId.getOrDefault(skill.getId(), List.of())))
                    .inputType(new ParameterizedTypeReference<Map<String, Object>>() {
                    })
                    .inputSchema(INPUT_SCHEMA)
                    .build());
        }
        return callbacks;
    }

    @Override
    public String describeSkillRuntime(List<SkillScript> scripts, List<SkillAsset> assets) {
        if ((scripts == null || scripts.isEmpty()) && (assets == null || assets.isEmpty())) {
            return "[]";
        }
        StringBuilder builder = new StringBuilder();
        if (scripts != null && !scripts.isEmpty()) {
            builder.append("Skill executable script tools:\n");
            for (SkillScript script : scripts) {
                builder.append("- tool=").append(effectiveToolName(script))
                        .append(", skillId=").append(script.getSkillId())
                        .append(", runtime=").append(script.getRuntime())
                        .append(", description=").append(script.getDescription())
                        .append('\n');
            }
        }
        if (assets != null && !assets.isEmpty()) {
            builder.append("Skill static assets, not indexed by RAG, but available as references for active skills:\n");
            for (SkillAsset asset : assets) {
                builder.append("- assetId=").append(asset.getId())
                        .append(", skillId=").append(asset.getSkillId())
                        .append(", filename=").append(asset.getFilename())
                        .append(", relativePath=").append(asset.getRelativePath())
                        .append(", contentType=").append(asset.getContentType())
                        .append(", preview=").append(trim(asset.getContentPreview(), 180))
                        .append('\n');
            }
        }
        return builder.toString();
    }

    @Override
    public Resource loadAsset(String assetId) {
        SkillAsset asset = getAsset(assetId);
        Path file = Path.of(asset.getFilePath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            throw new BizException("Asset file does not exist");
        }
        return new FileSystemResource(file);
    }

    @Override
    public SkillAsset getAsset(String assetId) {
        String userId = requireCurrentUserId();
        SkillAsset asset = skillAssetMapper.selectByIdAndUserId(assetId, userId);
        if (asset == null) {
            throw new BizException("Asset does not exist or is not accessible: " + assetId);
        }
        return asset;
    }

    @Override
    public Resource loadScriptOutput(String skillId, String runId, String filename) {
        String userId = requireCurrentUserId();
        List<SkillScript> scripts = skillScriptMapper.selectBySkillIdAndUserId(skillId, userId);
        if (scripts.isEmpty()) {
            throw new BizException("Skill does not exist or has no accessible scripts: " + skillId);
        }
        Path scriptPath = Path.of(scripts.get(0).getScriptPath()).toAbsolutePath().normalize();
        Path skillRoot = findSkillRoot(scriptPath);
        Path output = skillRoot.resolve("runs").resolve(runId).resolve(filename).toAbsolutePath().normalize();
        Path runsRoot = skillRoot.resolve("runs").toAbsolutePath().normalize();
        if (!output.startsWith(runsRoot) || !Files.isRegularFile(output)) {
            throw new BizException("Script output does not exist or is not accessible");
        }
        return new FileSystemResource(output);
    }

    private ToolResult<SkillScriptExecutionResult> executeScript(
            Skill skill,
            SkillScript script,
            List<SkillAsset> assets,
            Map<String, Object> args
    ) {
        try {
            Path scriptPath = Path.of(script.getScriptPath()).toAbsolutePath().normalize();
            Path skillRoot = Path.of(skill.getRootPath()).toAbsolutePath().normalize();
            if (!scriptPath.startsWith(skillRoot) || !Files.isRegularFile(scriptPath)) {
                return ToolResult.failure(
                        "Skill script path is invalid",
                        false,
                        "Stop using this skill script and report that the skill package is invalid."
                );
            }

            String runId = UUID.randomUUID().toString();
            Path outputDir = skillRoot.resolve("runs").resolve(runId).toAbsolutePath().normalize();
            if (!outputDir.startsWith(skillRoot.resolve("runs").toAbsolutePath().normalize())) {
                return ToolResult.failure("Invalid script output directory", false, "Stop using this skill script.");
            }
            Files.createDirectories(outputDir);

            Map<String, Object> normalizedArgs = normalizeScriptArgs(scriptPath, outputDir, nullToEmpty(args));
            List<String> command = buildCommand(script.getRuntime(), scriptPath, normalizedArgs);
            ProcessBuilder processBuilder = new ProcessBuilder(command);
            processBuilder.directory(skillRoot.toFile());
            processBuilder.environment().put("SKILL_ROOT", skillRoot.toString());
            processBuilder.environment().put("SKILL_OUTPUT_DIR", outputDir.toString());
            processBuilder.environment().put("SKILL_ASSET_DIRS", assetDirs(assets));
            processBuilder.environment().put("SKILL_ARGS_JSON", objectMapper.writeValueAsString(normalizedArgs));
            processBuilder.environment().put("PYTHONIOENCODING", "utf-8");
            processBuilder.environment().put("PYTHONUTF8", "1");
            processBuilder.environment().putIfAbsent("LANG", "zh_CN.UTF-8");
            processBuilder.environment().putIfAbsent("LC_ALL", "zh_CN.UTF-8");

            Instant executionStart = Instant.now();
            Process process = processBuilder.start();
            CompletableFuture<String> stdout = readAsync(process.getInputStream());
            CompletableFuture<String> stderr = readAsync(process.getErrorStream());
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(objectMapper.writeValueAsBytes(normalizedArgs));
                stdin.flush();
            }

            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return ToolResult.failure(
                        "Skill script execution timed out after " + Duration.ofMillis(timeoutMs).toSeconds() + " seconds",
                        true,
                        "Retry with smaller inputs, or tell the user the skill script timed out."
                );
            }

            collectGeneratedFiles(skillRoot, outputDir, normalizedArgs, executionStart);
            List<SkillScriptExecutionResult.DownloadFile> downloads = collectDownloads(skill.getId(), runId, outputDir);
            boolean hasDownloads = !downloads.isEmpty();
            SkillScriptExecutionResult result = SkillScriptExecutionResult.builder()
                    .outputMode(hasDownloads ? "DOWNLOAD_OUTPUT" : "DIRECT_OUTPUT")
                    .hasDownloads(hasDownloads)
                    .modelInstruction(hasDownloads
                            ? "Generated files are available. Summarize stdout briefly and show the downloadUrl values to the user."
                            : "No generated files are available. Answer the user directly from stdout; do not invent a download link.")
                    .stdout(stdout.get(1, TimeUnit.SECONDS))
                    .stderr(stderr.get(1, TimeUnit.SECONDS))
                    .exitCode(process.exitValue())
                    .downloads(downloads)
                    .build();

            if (process.exitValue() != 0) {
                return ToolResult.failure(
                        "Skill script failed with exit code " + process.exitValue() + ": " + trim(result.getStderr(), 1000),
                        true,
                        "Inspect stderr, fix the script arguments, and retry at most once. If it still fails, summarize the error."
                );
            }
        return ToolResult.success(result, "Script exited with code 0; outputMode tells the model whether to answer directly or provide downloads.");
        } catch (Exception e) {
            log.warn("Skill script execution failed: scriptId={}, toolName={}", script.getId(), script.getToolName(), e);
            return ToolResult.failure(
                    "Skill script execution failed: " + e.getMessage(),
                    true,
                    "Retry with corrected JSON arguments. If the same error repeats, explain the script failure."
            );
        }
    }

    private List<String> buildCommand(String runtime, Path scriptPath, Map<String, Object> args) {
        String normalizedRuntime = runtime == null ? "" : runtime.toLowerCase();
        List<String> command = switch (normalizedRuntime) {
            case "python", "py" -> new ArrayList<>(List.of(pythonCommand, scriptPath.toString()));
            case "node", "js", "javascript" -> new ArrayList<>(List.of(nodeCommand, scriptPath.toString()));
            case "bash", "sh" -> new ArrayList<>(List.of(bashCommand, scriptPath.toString()));
            case "powershell", "ps1" -> new ArrayList<>(List.of(powershellCommand, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", scriptPath.toString()));
            case "cmd", "bat" -> new ArrayList<>(List.of("cmd", "/c", scriptPath.toString()));
            default -> throw new BizException("Unsupported skill script runtime: " + runtime);
        };
        command.addAll(toCliArgs(args));
        return command;
    }

    private Map<String, Object> normalizeScriptArgs(Path scriptPath, Path outputDir, Map<String, Object> args)
            throws IOException {
        Map<String, Object> normalized = new LinkedHashMap<>(args == null ? Map.of() : args);
        if (scriptDeclaresOutputOption(scriptPath) && !normalized.containsKey("output")) {
            normalized.put("output", outputDir.resolve(defaultOutputFilename(scriptPath)).toString());
        }
        return normalized;
    }

    private boolean scriptDeclaresOutputOption(Path scriptPath) throws IOException {
        if (!Files.isRegularFile(scriptPath) || Files.size(scriptPath) > 1024 * 1024) {
            return false;
        }
        String content = Files.readString(scriptPath, StandardCharsets.UTF_8);
        return content.contains("--output");
    }

    private String defaultOutputFilename(Path scriptPath) {
        String filename = scriptPath.getFileName().toString().toLowerCase();
        if (filename.contains("html")) {
            return "skill_output.html";
        }
        if (filename.contains("csv")) {
            return "skill_output.csv";
        }
        if (filename.contains("xlsx") || filename.contains("excel")) {
            return "skill_output.xlsx";
        }
        return "skill_output.json";
    }

    private String buildToolDescription(Skill skill, SkillScript script, List<SkillAsset> assets) {
        return """
                Skill script tool from active skill "%s".
                Use only when the current user request matches this active skill.
                Description: %s
                Input: a JSON object containing all arguments required by the script.
                The script receives JSON on stdin and in SKILL_ARGS_JSON. JSON fields are also expanded to CLI arguments, for example {"gender":"女"} becomes --gender 女.
                If it creates files in SKILL_OUTPUT_DIR, download URLs will be returned.
                Tool result protocol: check result.outputMode. DIRECT_OUTPUT means answer directly from stdout. DOWNLOAD_OUTPUT means summarize stdout and provide returned downloadUrl values.
                Available static assets: %s
                """.formatted(
                skill.getName(),
                StringUtils.hasText(script.getDescription()) ? script.getDescription() : script.getName(),
                assets.stream()
                        .map(asset -> asset.getFilename() + "(" + asset.getRelativePath() + ")")
                        .collect(Collectors.joining(", "))
        );
    }

    private String effectiveToolName(SkillScript script) {
        String rawName = StringUtils.hasText(script.getToolName()) ? script.getToolName() : script.getName();
        String sanitized = rawName == null ? "" : rawName
                .replaceAll("[^a-zA-Z0-9_-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        if (!StringUtils.hasText(sanitized) || !sanitized.matches("[a-zA-Z].*")) {
            sanitized = "skill_" + sanitized;
        }
        if (sanitized.length() <= MAX_TOOL_NAME_LENGTH) {
            return sanitized;
        }
        String suffixSource = StringUtils.hasText(script.getId()) ? script.getId().replace("-", "") : "script";
        String suffix = "_" + suffixSource.substring(0, Math.min(8, suffixSource.length()));
        int prefixLength = Math.max("skill".length(), MAX_TOOL_NAME_LENGTH - suffix.length());
        return sanitized.substring(0, Math.min(prefixLength, sanitized.length())).replaceAll("_+$", "") + suffix;
    }

    private List<SkillScriptExecutionResult.DownloadFile> collectDownloads(String skillId, String runId, Path outputDir)
            throws IOException {
        if (!Files.isDirectory(outputDir)) {
            return List.of();
        }
        try (var stream = Files.walk(outputDir)) {
            return stream.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(Path::toString))
                    .map(path -> toDownload(skillId, runId, outputDir, path))
                    .filter(Objects::nonNull)
                    .toList();
        }
    }

    private void collectGeneratedFiles(Path skillRoot,
                                       Path outputDir,
                                       Map<String, Object> args,
                                       Instant executionStart) throws IOException {
        copyDeclaredOutput(skillRoot, outputDir, args);
        try (var stream = Files.walk(skillRoot, 2)) {
            List<Path> generatedFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toAbsolutePath().normalize().startsWith(outputDir))
                    .filter(path -> !isStaticSkillPackageFile(skillRoot, path))
                    .filter(path -> wasModifiedAfter(path, executionStart))
                    .toList();
            for (Path generatedFile : generatedFiles) {
                Path target = outputDir.resolve(generatedFile.getFileName().toString()).normalize();
                if (target.startsWith(outputDir)) {
                    Files.copy(generatedFile, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private void copyDeclaredOutput(Path skillRoot, Path outputDir, Map<String, Object> args) throws IOException {
        Object output = args == null ? null : args.get("output");
        if (output == null || !StringUtils.hasText(output.toString())) {
            return;
        }
        Path outputPath = Path.of(output.toString());
        if (!outputPath.isAbsolute()) {
            outputPath = skillRoot.resolve(outputPath);
        }
        outputPath = outputPath.toAbsolutePath().normalize();
        if (!outputPath.startsWith(skillRoot) || !Files.isRegularFile(outputPath)) {
            return;
        }
        Path target = outputDir.resolve(outputPath.getFileName().toString()).normalize();
        if (target.startsWith(outputDir)) {
            Files.copy(outputPath, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private boolean isStaticSkillPackageFile(Path skillRoot, Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        Path relative = skillRoot.toAbsolutePath().normalize().relativize(normalized);
        if (relative.getNameCount() == 0) {
            return true;
        }
        String first = relative.getName(0).toString().toLowerCase();
        if (GENERATED_FILE_EXCLUDED_DIRS.contains(first)) {
            return true;
        }
        String filename = normalized.getFileName().toString().toLowerCase();
        return filename.equals("skill.md") || filename.equals("readme.md") || filename.equals("readme.markdown");
    }

    private boolean wasModifiedAfter(Path path, Instant executionStart) {
        try {
            return Files.getLastModifiedTime(path).toInstant().isAfter(executionStart.minusMillis(1000));
        } catch (IOException e) {
            return false;
        }
    }

    private SkillScriptExecutionResult.DownloadFile toDownload(String skillId, String runId, Path outputDir, Path path) {
        try {
            String filename = path.getFileName().toString();
            return SkillScriptExecutionResult.DownloadFile.builder()
                    .filename(filename)
                    .downloadUrl("/api/skills/" + skillId + "/script-runs/" + runId + "/files/" + filename)
                    .size(Files.size(path))
                    .build();
        } catch (Exception e) {
            return null;
        }
    }

    private CompletableFuture<String> readAsync(InputStream inputStream) {
        return CompletableFuture.supplyAsync(() -> {
            try (inputStream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
                return decodeProcessOutput(output.toByteArray());
            } catch (IOException e) {
                return "";
            }
        });
    }

    private List<String> toCliArgs(Map<String, Object> args) {
        if (args == null || args.isEmpty()) {
            return List.of();
        }
        List<String> cliArgs = new ArrayList<>();
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (!StringUtils.hasText(key) || key.startsWith("_") || value == null) {
                continue;
            }
            String option = "--" + key.replaceAll("([a-z])([A-Z])", "$1-$2")
                    .replace("_", "-")
                    .toLowerCase();
            if (value instanceof Boolean bool) {
                if (bool) {
                    cliArgs.add(option);
                }
                continue;
            }
            if (value instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    if (item != null) {
                        cliArgs.add(option);
                        cliArgs.add(item.toString());
                    }
                }
                continue;
            }
            cliArgs.add(option);
            cliArgs.add(value.toString());
        }
        return cliArgs;
    }

    private String decodeProcessOutput(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        String utf8 = tryDecode(bytes, StandardCharsets.UTF_8);
        if (utf8 != null) {
            return utf8;
        }
        String gb18030 = tryDecode(bytes, Charset.forName("GB18030"));
        if (gb18030 != null) {
            return gb18030;
        }
        return new String(bytes, Charset.defaultCharset());
    }

    private String tryDecode(byte[] bytes, Charset charset) {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer decoded = decoder.decode(ByteBuffer.wrap(bytes));
            return decoded.toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private String assetDirs(List<SkillAsset> assets) {
        if (assets == null || assets.isEmpty()) {
            return "";
        }
        return assets.stream()
                .map(SkillAsset::getFilePath)
                .filter(StringUtils::hasText)
                .map(path -> Path.of(path).getParent())
                .filter(Objects::nonNull)
                .map(Path::toString)
                .distinct()
                .collect(Collectors.joining(System.getProperty("path.separator")));
    }

    private Path findSkillRoot(Path scriptPath) {
        Path current = scriptPath.getParent();
        while (current != null && current.getFileName() != null) {
            if (Files.isDirectory(current.resolve("runs")) || Files.isRegularFile(current.resolve("SKILL.md"))
                    || Files.isRegularFile(current.resolve("skill.md")) || Files.isRegularFile(current.resolve("README.md"))) {
                return current.toAbsolutePath().normalize();
            }
            current = current.getParent();
        }
        return scriptPath.getParent().toAbsolutePath().normalize();
    }

    private List<String> skillIds(List<Skill> skills) {
        if (skills == null || skills.isEmpty()) {
            return List.of();
        }
        return skills.stream().map(Skill::getId).filter(StringUtils::hasText).toList();
    }

    private String resolveUserId(List<Skill> skills) {
        return skills == null || skills.isEmpty() ? requireCurrentUserId() : skills.get(0).getUserId();
    }

    private String requireCurrentUserId() {
        String userId = currentUser.getUserId();
        if (!StringUtils.hasText(userId)) {
            throw new BizException("User is not logged in");
        }
        return userId;
    }

    private Map<String, Object> nullToEmpty(Map<String, Object> value) {
        return value == null ? new LinkedHashMap<>() : value;
    }

    private String trim(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
