package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.agent.tools.ToolResult;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.SkillAssetMapper;
import com.kama.jchatmind.mapper.SkillMapper;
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
import java.nio.file.FileVisitResult;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class SkillScriptRuntimeServiceImpl implements SkillScriptRuntimeService {

    private static final int MAX_TOOL_NAME_LENGTH = 64;
    private static final List<String> SUPPORTED_ARG_STYLES = List.of(
            "separate", "equals", "positional", "stdinJson"
    );

    private static final List<String> GENERATED_FILE_EXCLUDED_DIRS = List.of(
            "script", "scripts", "asset", "assets", "references", "runs"
    );
    private static final List<String> GENERATED_FILE_PRUNED_DIRS = List.of(
            "script", "scripts", "asset", "assets", "references", "runs",
            "node_modules", ".git", ".idea", ".vscode", "__pycache__", "target", "build"
    );

    private static final String INPUT_SCHEMA = """
            {
              "type": "object",
              "description": "Arguments for the skill script. Put all script inputs as JSON fields.",
              "additionalProperties": true
            }
            """;

    private static final String SKILL_CLI_TOOL_NAME = "execute_skill_cli";
    private static final String FIND_SKILL_ASSET_TOOL_NAME = "find_skill_asset";
    private static final String SKILL_CLI_INPUT_SCHEMA = """
            {
              "type": "object",
              "description": "Execute a CLI command inside one active skill sandbox. Do not use shell syntax.",
              "properties": {
                "skillId": {"type": "string", "description": "The active skill id."},
                "command": {
                  "description": "Command tokens, for example [\\"python\\", \\"-m\\", \\"pkg.cli\\"] or [\\"your-cli\\", \\"subcommand\\"].",
                  "oneOf": [
                    {"type": "array", "items": {"type": "string"}},
                    {"type": "string"}
                  ]
                },
                "workingDirectory": {"type": "string", "description": "Optional path relative to the skill root."},
                "args": {"type": "object", "description": "Optional JSON args expanded to CLI options."},
                "argStyle": {"type": "string", "enum": ["separate", "equals", "positional", "stdinJson"], "description": "separate means --key value; equals means --key=value; positional means positional values; stdinJson means JSON via stdin. Complex JSON values are automatically materialized to JSON files before command construction."}
              },
              "required": ["skillId", "command"]
            }
            """;
    private static final String FIND_SKILL_ASSET_INPUT_SCHEMA = """
            {
              "type": "object",
              "description": "Find one static asset from currently active skills by assetId, filename, or relativePath.",
              "properties": {
                "query": {"type": "string", "description": "assetId, filename, or relativePath to find."}
              },
              "required": ["query"]
            }
            """;

    private final SkillScriptMapper skillScriptMapper;
    private final SkillAssetMapper skillAssetMapper;
    private final SkillMapper skillMapper;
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

    @Value("${skill.asset.max-read-bytes:65536}")
    private long maxAssetReadBytes;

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
        if (!skillById.isEmpty() && !assets.isEmpty()) {
            callbacks.add(FunctionToolCallback
                    .builder(FIND_SKILL_ASSET_TOOL_NAME, (Map<String, Object> args) ->
                            findSkillAsset(assets, args))
                    .description("""
                            Find full content or metadata for one static asset from active skills.
                            Use this only when the lightweight asset index is insufficient.
                            Query by assetId, filename, or relativePath. For script arguments, prefer returned argumentValue=asset://assetId.
                            """)
                    .inputType(new ParameterizedTypeReference<Map<String, Object>>() {
                    })
                    .inputSchema(FIND_SKILL_ASSET_INPUT_SCHEMA)
                    .build());
        }
        boolean hasCliOnlyScript = scripts.stream().anyMatch(this::isCliOnlyScript);
        if (!skillById.isEmpty() && hasCliOnlyScript) {
            callbacks.add(FunctionToolCallback
                    .builder(SKILL_CLI_TOOL_NAME, (Map<String, Object> args) ->
                            executeSkillCli(skillById, assetsBySkillId, args))
                    .description(buildSkillCliToolDescription(activatedSkills))
                    .inputType(new ParameterizedTypeReference<Map<String, Object>>() {
                    })
                    .inputSchema(SKILL_CLI_INPUT_SCHEMA)
                    .build());
        }
        for (SkillScript script : scripts) {
            if (isCliOnlyScript(script)) {
                continue;
            }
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
            List<SkillScript> directScripts = scripts.stream()
                    .filter(script -> !isCliOnlyScript(script))
                    .toList();
            List<SkillScript> cliOnlyScripts = scripts.stream()
                    .filter(this::isCliOnlyScript)
                    .toList();
            if (!directScripts.isEmpty()) {
                builder.append("Direct skill script tools exposed to the model:\n");
            }
            for (SkillScript script : directScripts) {
                ScriptRuntimeConfig runtimeConfig = parseRuntimeConfig(script);
                builder.append("- tool=").append(effectiveToolName(script))
                        .append(", skillId=").append(script.getSkillId())
                        .append(", runtime=").append(script.getRuntime())
                        .append(", requiredArgs=").append(runtimeConfig.requiredArgs())
                        .append(", argStyle=").append(runtimeConfig.argStyle())
                        .append(", description=").append(script.getDescription())
                        .append('\n');
            }
            if (!cliOnlyScripts.isEmpty()) {
                builder.append("CLI-only skill scripts. Do not call them as direct tools; run them through execute_skill_cli:\n");
            }
            for (SkillScript script : cliOnlyScripts) {
                ScriptRuntimeConfig runtimeConfig = parseRuntimeConfig(script);
                builder.append("- scriptName=").append(script.getName())
                        .append(", skillId=").append(script.getSkillId())
                        .append(", script=").append(runtimeConfig.relativePath())
                        .append(", command=").append(cliCommandForPrompt(script, runtimeConfig))
                        .append(", workingDirectory=").append(runtimeConfig.workingDirectory())
                        .append(", requiredArgs=").append(runtimeConfig.requiredArgs())
                        .append(", argStyle=").append(runtimeConfig.argStyle())
                        .append(", description=").append(script.getDescription())
                        .append(". Use execute_skill_cli with this skillId, command, workingDirectory, args, and argStyle.")
                        .append('\n');
            }
        }
        if (assets != null && !assets.isEmpty()) {
            builder.append("Skill static assets available to active skill scripts. Lightweight index only; use find_skill_asset by filename/relativePath when full content is needed. Use asset://assetId or relativePath as script arguments when a tool needs a template/static file; do not search RAG for these files:\n");
            for (SkillAsset asset : distinctAssets(assets)) {
                builder.append("- filename=").append(asset.getFilename())
                        .append(", relativePath=").append(asset.getRelativePath())
                        .append(", argumentValue=").append("asset://").append(asset.getId())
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
        Skill skill = skillMapper.selectByIdAndUserId(skillId, userId);
        if (skill == null || !StringUtils.hasText(skill.getRootPath())) {
            throw new BizException("Skill does not exist or is not accessible: " + skillId);
        }
        Path skillRoot = Path.of(skill.getRootPath()).toAbsolutePath().normalize();
        Path output = skillRoot.resolve("runs").resolve(runId).resolve(filename).toAbsolutePath().normalize();
        Path runsRoot = skillRoot.resolve("runs").toAbsolutePath().normalize();
        if (!output.startsWith(runsRoot) || !Files.isRegularFile(output)) {
            throw new BizException("Script output does not exist or is not accessible");
        }
        return new FileSystemResource(output);
    }

    private ToolResult<Map<String, Object>> findSkillAsset(List<SkillAsset> assets, Map<String, Object> args) {
        assets = distinctAssets(assets);
        String query = stringValue(args == null ? null : args.get("query"));
        if (!StringUtils.hasText(query)) {
            return ToolResult.failure(
                    "Missing asset query.",
                    true,
                    "Call find_skill_asset with query set to an assetId, filename, or relativePath from the active skill runtime resources."
            );
        }
        List<SkillAsset> candidates = matchAssets(assets, query);
        if (candidates.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("query", query);
            result.put("availableAssets", assetIndex(assets));
            return ToolResult.<Map<String, Object>>builder()
                    .success(false)
                    .result(result)
                    .errorMessage("No active skill asset matched query: " + query)
                    .retryable(true)
                    .retryTimes(0)
                    .maxRetryTimes(ToolResult.DEFAULT_MAX_RETRY_TIMES)
                    .retryExhausted(false)
                    .llmAdvice("Pick one filename, relativePath, or asset://assetId from availableAssets and call find_skill_asset again.")
                    .build();
        }
        if (candidates.size() > 1) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("query", query);
            result.put("matches", assetIndex(candidates));
            result.put("message", "Multiple assets matched. Use a more specific filename, relativePath, or asset://assetId.");
            return ToolResult.success(result, "Multiple active skill assets matched; returned a lightweight disambiguation list.");
        }
        SkillAsset asset = candidates.get(0);
        Map<String, Object> result = assetSummary(asset);
        Path file = Path.of(asset.getFilePath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            return ToolResult.failure(
                    "Matched asset file does not exist: " + asset.getRelativePath(),
                    false,
                    "Do not use this missing asset. Select another active asset or explain that the skill asset is unavailable."
            );
        }
        long maxBytes = Math.max(0, maxAssetReadBytes);
        long size = safeSize(file);
        result.put("readLimitBytes", maxBytes);
        if (!isReadableTextAsset(asset, file)) {
            result.put("contentAvailable", false);
            result.put("message", "Binary asset matched. Use argumentValue as a script argument; full text content is not returned.");
            return ToolResult.success(result, "Matched a binary/static asset and returned metadata plus argumentValue.");
        }
        if (maxBytes > 0 && size > maxBytes) {
            result.put("contentAvailable", false);
            result.put("message", "Text asset matched but is larger than readLimitBytes. Use argumentValue as a script argument instead of loading full content.");
            return ToolResult.success(result, "Matched a large text asset and returned metadata plus argumentValue.");
        }
        try {
            result.put("contentAvailable", true);
            result.put("content", Files.readString(file, StandardCharsets.UTF_8));
            return ToolResult.success(result, "Matched active skill asset and returned full UTF-8 content.");
        } catch (IOException e) {
            return ToolResult.failure(
                    "Failed to read matched asset: " + e.getMessage(),
                    true,
                    "Retry with another asset query or use argumentValue directly as a script argument."
            );
        }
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
            ScriptRuntimeConfig runtimeConfig = parseRuntimeConfig(script);
            Path scriptWorkingDir = resolveWorkingDirectory(skillRoot, scriptPath, runtimeConfig);
            if (!scriptWorkingDir.startsWith(skillRoot)) {
                return ToolResult.failure(
                        "Skill script working directory is invalid",
                        false,
                        "Stop using this skill script and report that the skill package is invalid."
                );
            }
            if (!outputDir.startsWith(skillRoot.resolve("runs").toAbsolutePath().normalize())) {
                return ToolResult.failure("Invalid script output directory", false, "Stop using this skill script.");
            }
            Files.createDirectories(outputDir);

            Map<String, Object> normalizedArgs = normalizeScriptArgs(
                    skill.getId(),
                    skillRoot,
                    scriptWorkingDir,
                    scriptPath,
                    outputDir,
                    runtimeConfig,
                    assets,
                    nullToEmpty(args)
            );
            List<String> missingArgs = missingRequiredArgs(runtimeConfig.requiredArgs(), normalizedArgs);
            if (!missingArgs.isEmpty()) {
                return ToolResult.failure(
                        "Missing required script args: " + String.join(", ", missingArgs),
                        true,
                        "Retry this skill tool with these JSON fields filled: " + String.join(", ", missingArgs)
                );
            }
            ExecutionAttempt attempt = executeWithAdaptiveArgStyle(
                    skill,
                    script,
                    runtimeConfig,
                    skillRoot,
                    scriptPath,
                    scriptWorkingDir,
                    outputDir,
                    normalizedArgs,
                    assets,
                    () -> buildBaseCommand(script, runtimeConfig, skillRoot, scriptPath, scriptWorkingDir)
            );
            if (attempt.timedOut()) {
                return ToolResult.failure(
                        "Skill script execution timed out after " + Duration.ofMillis(timeoutMs).toSeconds() + " seconds",
                        true,
                        "Retry with smaller inputs, or tell the user the skill script timed out."
                );
            }
            SkillScriptExecutionResult result = toExecutionResult(skill.getId(), runId, outputDir, attempt);

            if (attempt.exitCode() != 0) {
                return ToolResult.failure(
                        "Skill script failed with exit code " + attempt.exitCode() + ": " + trim(result.getStderr(), 1000),
                        true,
                        "Inspect stderr, fix the script arguments, and retry at most once. If it still fails, summarize the error."
                );
            }
            persistSuccessfulArgStyle(script, runtimeConfig, attempt.argStyle());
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

    private ToolResult<SkillScriptExecutionResult> executeSkillCli(
            Map<String, Skill> activeSkillById,
            Map<String, List<SkillAsset>> assetsBySkillId,
            Map<String, Object> args
    ) {
        try {
            String skillId = stringValue(args == null ? null : args.get("skillId"));
            Skill skill = activeSkillById.get(skillId);
            if (skill == null) {
                return ToolResult.failure(
                        "Skill is not active or not accessible: " + skillId,
                        false,
                        "Use only one of the active skill ids listed in the current agent context."
                );
            }
            List<String> command = stringList(args.get("command"));
            if (command.isEmpty()) {
                return ToolResult.failure(
                        "CLI command cannot be empty",
                        true,
                        "Retry with command as an array of command tokens, for example [\"python\", \"-m\", \"pkg.cli\"]."
                );
            }

            Path skillRoot = Path.of(skill.getRootPath()).toAbsolutePath().normalize();
            Path workingDirectory = resolveCliWorkingDirectory(skillRoot, stringValue(args.get("workingDirectory")));
            List<String> safeCommand = validateAndNormalizeCliCommand(skillRoot, workingDirectory, command);
            List<SkillAsset> assets = assetsBySkillId.getOrDefault(skill.getId(), List.of());
            Map<String, Object> cliArgs = resolveArtifactArgs(
                    skill.getId(),
                    skillRoot,
                    workingDirectory,
                    assets,
                    mapValue(args.get("args"))
            );
            String argStyle = normalizeArgStyle(stringValue(args.get("argStyle")));

            String runId = UUID.randomUUID().toString();
            Path outputDir = skillRoot.resolve("runs").resolve(runId).toAbsolutePath().normalize();
            if (!outputDir.startsWith(skillRoot.resolve("runs").toAbsolutePath().normalize())) {
                return ToolResult.failure("Invalid CLI output directory", false, "Stop using this skill CLI command.");
            }
            Files.createDirectories(outputDir);

            ExecutionAttempt attempt = executeWithArgStyleFallback(
                    skillRoot,
                    workingDirectory,
                    outputDir,
                    cliArgs,
                    assets,
                    safeCommand,
                    argStyle,
                    StringUtils.hasText(stringValue(args.get("argStyle"))),
                    null,
                    null
            );
            if (attempt.timedOut()) {
                return ToolResult.failure(
                        "Skill CLI execution timed out after " + Duration.ofMillis(timeoutMs).toSeconds() + " seconds",
                        true,
                        "Retry with smaller inputs, or tell the user the skill CLI command timed out."
                );
            }
            SkillScriptExecutionResult result = toExecutionResult(skill.getId(), runId, outputDir, attempt);

            if (attempt.exitCode() != 0) {
                return ToolResult.failure(
                        "Skill CLI failed with exit code " + attempt.exitCode() + ": " + trim(result.getStderr(), 1000),
                        true,
                        "Inspect stderr, fix the CLI command tokens or JSON args, and retry at most once."
                );
            }
            return ToolResult.success(result, "CLI exited with code 0; outputMode tells the model whether to answer directly or provide downloads.");
        } catch (Exception e) {
            log.warn("Skill CLI execution failed", e);
            return ToolResult.failure(
                    "Skill CLI execution failed: " + e.getMessage(),
                    true,
                    "Retry with a command array, safe relative workingDirectory, and corrected JSON args."
            );
        }
    }

    private ExecutionAttempt executeWithAdaptiveArgStyle(Skill skill,
                                                         SkillScript script,
                                                         ScriptRuntimeConfig runtimeConfig,
                                                         Path skillRoot,
                                                         Path scriptPath,
                                                         Path scriptWorkingDir,
                                                         Path outputDir,
                                                         Map<String, Object> args,
                                                         List<SkillAsset> assets,
                                                         Supplier<List<String>> baseCommandSupplier) throws Exception {
        String detectedStyle = runtimeConfig.argStyleConfigured()
                ? runtimeConfig.argStyle()
                : detectArgStyle(script, runtimeConfig, skillRoot, scriptPath, scriptWorkingDir);
        return executeWithArgStyleFallback(
                skillRoot,
                scriptWorkingDir,
                outputDir,
                args,
                assets,
                baseCommandSupplier.get(),
                detectedStyle,
                runtimeConfig.argStyleConfigured(),
                runtimeConfig.requiredArgs(),
                scriptPath
        );
    }

    private ExecutionAttempt executeWithArgStyleFallback(Path skillRoot,
                                                         Path workingDirectory,
                                                         Path outputDir,
                                                         Map<String, Object> args,
                                                         List<SkillAsset> assets,
                                                         List<String> baseCommand,
                                                         String firstArgStyle,
                                                         boolean metadataConfigured,
                                                         List<String> positionalOrder,
                                                         Path scriptPath) throws Exception {
        List<String> styles = orderedArgStyles(firstArgStyle, metadataConfigured);
        ExecutionAttempt lastAttempt = null;
        for (String style : styles) {
            ExecutionAttempt attempt = executeOnce(
                    skillRoot,
                    workingDirectory,
                    outputDir,
                    args,
                    assets,
                    baseCommand,
                    style,
                    positionalOrder == null ? List.of() : positionalOrder
            );
            lastAttempt = attempt;
            if (attempt.timedOut() || attempt.exitCode() == 0) {
                return attempt;
            }
            if (looksLikeDirectoryOutputFailure(attempt.stderr(), attempt.stdout(), args)) {
                Map<String, Object> fileOutputArgs = new LinkedHashMap<>(args);
                fileOutputArgs.put("output", outputDir.resolve(defaultFallbackOutputFilename(scriptPath)).toString());
                ExecutionAttempt retry = executeOnce(
                        skillRoot,
                        workingDirectory,
                        outputDir,
                        fileOutputArgs,
                        assets,
                        baseCommand,
                        style,
                        positionalOrder == null ? List.of() : positionalOrder
                );
                lastAttempt = retry;
                if (retry.timedOut() || retry.exitCode() == 0) {
                    return retry;
                }
            }
            if (metadataConfigured && !looksLikeArgStyleFailure(attempt.stderr(), attempt.stdout())) {
                return attempt;
            }
        }
        return lastAttempt == null ? new ExecutionAttempt("", "", 1, firstArgStyle, false) : lastAttempt;
    }

    private ExecutionAttempt executeOnce(Path skillRoot,
                                         Path workingDirectory,
                                         Path outputDir,
                                         Map<String, Object> args,
                                         List<SkillAsset> assets,
                                         List<String> baseCommand,
                                         String argStyle,
                                         List<String> positionalOrder) throws Exception {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        List<String> command = new ArrayList<>(baseCommand);
        command.addAll(toCliArgs(safeArgs, argStyle, outputDir, positionalOrder));
        ProcessBuilder processBuilder = new ProcessBuilder(command);
        processBuilder.directory(workingDirectory.toFile());
        processBuilder.environment().put("SKILL_ROOT", skillRoot.toString());
        processBuilder.environment().put("SKILL_SCRIPT_DIR", workingDirectory.toString());
        processBuilder.environment().put("SKILL_REFERENCES_DIR", skillRoot.resolve("references").toAbsolutePath().normalize().toString());
        processBuilder.environment().put("SKILL_ASSETS_DIR", skillRoot.resolve("assets").toAbsolutePath().normalize().toString());
        processBuilder.environment().put("SKILL_OUTPUT_DIR", outputDir.toString());
        processBuilder.environment().put("SKILL_ASSET_DIRS", assetDirs(assets));
        processBuilder.environment().put("SKILL_ASSETS_JSON", assetsJson(assets));
        processBuilder.environment().put("SKILL_ARGS_JSON", objectMapper.writeValueAsString(safeArgs));
        processBuilder.environment().put("PYTHONIOENCODING", "utf-8");
        processBuilder.environment().put("PYTHONUTF8", "1");
        processBuilder.environment().putIfAbsent("LANG", "zh_CN.UTF-8");
        processBuilder.environment().putIfAbsent("LC_ALL", "zh_CN.UTF-8");
        prependPath(processBuilder, skillRoot);

        Instant executionStart = Instant.now();
        Process process = processBuilder.start();
        CompletableFuture<String> stdout = readAsync(process.getInputStream());
        CompletableFuture<String> stderr = readAsync(process.getErrorStream());
        try (OutputStream stdin = process.getOutputStream()) {
            if ("stdinJson".equals(argStyle)) {
                stdin.write(objectMapper.writeValueAsBytes(safeArgs));
            }
            stdin.flush();
        }

        boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        if (!finished) {
            process.destroyForcibly();
            return new ExecutionAttempt(stdout.get(1, TimeUnit.SECONDS), stderr.get(1, TimeUnit.SECONDS), -1, argStyle, true);
        }

        collectGeneratedFiles(skillRoot, workingDirectory, outputDir, safeArgs, executionStart);
        return new ExecutionAttempt(
                stdout.get(1, TimeUnit.SECONDS),
                stderr.get(1, TimeUnit.SECONDS),
                process.exitValue(),
                argStyle,
                false
        );
    }

    private SkillScriptExecutionResult toExecutionResult(String skillId,
                                                         String runId,
                                                         Path outputDir,
                                                         ExecutionAttempt attempt) throws IOException {
        List<SkillScriptExecutionResult.DownloadFile> downloads = collectDownloads(skillId, runId, outputDir);
        boolean hasDownloads = !downloads.isEmpty();
        return SkillScriptExecutionResult.builder()
                .outputMode(hasDownloads ? "DOWNLOAD_OUTPUT" : "DIRECT_OUTPUT")
                .hasDownloads(hasDownloads)
                .modelInstruction(hasDownloads
                        ? "Generated files are available. Summarize stdout briefly, show downloadUrl values to the user, and use artifactId/relativePath only when chaining another skill script."
                        : "No generated files are available. Answer the user directly from stdout; do not invent a download link.")
                .stdout(attempt.stdout())
                .stderr(attempt.stderr())
                .exitCode(attempt.exitCode())
                .downloads(downloads)
                .build();
    }

    private List<String> buildBaseCommand(SkillScript script,
                                          ScriptRuntimeConfig runtimeConfig,
                                          Path skillRoot,
                                          Path scriptPath,
                                          Path scriptWorkingDir) {
        if (!runtimeConfig.command().isEmpty()) {
            return runtimeConfig.command().stream()
                    .map(token -> expandCommandToken(token, skillRoot, scriptPath, scriptWorkingDir))
                    .filter(StringUtils::hasText)
                    .collect(Collectors.toCollection(ArrayList::new));
        }
        String runtime = script.getRuntime();
        String normalizedRuntime = runtime == null ? "" : runtime.toLowerCase();
        return switch (normalizedRuntime) {
            case "python", "py" -> new ArrayList<>(List.of(pythonCommand, scriptPath.toString()));
            case "node", "js", "javascript" -> new ArrayList<>(List.of(nodeCommand, scriptPath.toString()));
            case "bash", "sh" -> new ArrayList<>(List.of(bashCommand, scriptPath.toString()));
            case "powershell", "ps1" -> new ArrayList<>(List.of(powershellCommand, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", scriptPath.toString()));
            case "cmd", "bat" -> new ArrayList<>(List.of("cmd", "/c", scriptPath.toString()));
            default -> throw new BizException("Unsupported skill script runtime: " + runtime);
        };
    }

    private String expandCommandToken(String token, Path skillRoot, Path scriptPath, Path scriptWorkingDir) {
        if (token == null) {
            return "";
        }
        Path relativeScript = skillRoot.relativize(scriptPath);
        return token
                .replace("{script}", scriptPath.toString())
                .replace("{scriptRelative}", relativeScript.toString().replace("\\", "/"))
                .replace("{scriptName}", scriptPath.getFileName().toString())
                .replace("{scriptDir}", scriptWorkingDir.toString())
                .replace("{skillRoot}", skillRoot.toString());
    }

    private Path resolveCliWorkingDirectory(Path skillRoot, String workingDirectory) {
        if (!StringUtils.hasText(workingDirectory)) {
            return skillRoot;
        }
        Path cwd = Path.of(workingDirectory);
        if (!cwd.isAbsolute()) {
            cwd = skillRoot.resolve(cwd);
        }
        cwd = cwd.toAbsolutePath().normalize();
        if (!cwd.startsWith(skillRoot)) {
            throw new BizException("CLI workingDirectory must stay inside active skill root");
        }
        return cwd;
    }

    private List<String> validateAndNormalizeCliCommand(Path skillRoot, Path workingDirectory, List<String> command) {
        List<String> normalized = new ArrayList<>();
        for (String rawToken : command) {
            String token = rawToken == null ? "" : rawToken.trim();
            if (!StringUtils.hasText(token)) {
                continue;
            }
            if (containsShellOperator(token)) {
                throw new BizException("Shell operators are not allowed in skill CLI command tokens: " + token);
            }
            normalized.add(normalizeCliPathToken(skillRoot, workingDirectory, token));
        }
        if (normalized.isEmpty()) {
            throw new BizException("CLI command cannot be empty");
        }
        rejectShellEval(normalized);
        return normalized;
    }

    private boolean containsShellOperator(String token) {
        return token.contains("|")
                || token.contains("&&")
                || token.contains("||")
                || token.contains(";")
                || token.contains(">")
                || token.contains("<")
                || token.contains("`");
    }

    private void rejectShellEval(List<String> command) {
        String executable = Path.of(command.get(0)).getFileName().toString().toLowerCase();
        if ((executable.equals("bash") || executable.equals("sh") || executable.equals("cmd")
                || executable.equals("powershell") || executable.equals("pwsh"))
                && command.stream().skip(1).anyMatch(token -> token.equals("-c") || token.equals("/c") || token.equals("-Command"))) {
            throw new BizException("Shell eval commands such as bash -c, cmd /c, or powershell -Command are not allowed");
        }
    }

    private String normalizeCliPathToken(Path skillRoot, Path workingDirectory, String token) {
        if (token.startsWith("-") || token.contains("=") || token.startsWith("{") || token.startsWith("$")) {
            return token;
        }
        if (!looksLikePathToken(token)) {
            return token;
        }
        Path path = Path.of(token);
        if (!path.isAbsolute()) {
            path = workingDirectory.resolve(path);
        }
        path = path.toAbsolutePath().normalize();
        if (Files.exists(path)) {
            if (!path.startsWith(skillRoot)) {
                throw new BizException("CLI path token must stay inside active skill root: " + token);
            }
            return path.toString();
        }
        return token;
    }

    private boolean looksLikePathToken(String token) {
        String lower = token.toLowerCase();
        return token.contains("/")
                || token.contains("\\")
                || lower.endsWith(".py")
                || lower.endsWith(".js")
                || lower.endsWith(".mjs")
                || lower.endsWith(".ts")
                || lower.endsWith(".tsx")
                || lower.endsWith(".sh")
                || lower.endsWith(".ps1")
                || lower.endsWith(".cmd")
                || lower.endsWith(".bat");
    }

    private Map<String, Object> normalizeScriptArgs(String skillId,
                                                    Path skillRoot,
                                                    Path scriptWorkingDir,
                                                    Path scriptPath,
                                                    Path outputDir,
                                                    ScriptRuntimeConfig runtimeConfig,
                                                    List<SkillAsset> assets,
                                                    Map<String, Object> args)
            throws IOException {
        Map<String, Object> normalized = resolveArtifactArgs(skillId, skillRoot, scriptWorkingDir, assets, args);
        if (scriptDeclaresOutputOption(scriptPath)) {
            normalized.put("output", normalizeOutputArgument(normalized.get("output"), outputDir));
        }
        String jsonFileOption = detectJsonFileOptionName(scriptPath);
        if (StringUtils.hasText(jsonFileOption) && !normalized.containsKey(jsonFileOption)) {
            normalized.put(jsonFileOption, extractJsonPayload(normalized));
        }
        if (scriptDeclaresInputPositional(scriptPath) && !normalized.containsKey("input")) {
            normalized.put("input", extractJsonPayload(normalized));
        }
        return normalized;
    }

    private String normalizeOutputArgument(Object requestedOutput, Path outputDir) {
        String output = stringValue(requestedOutput);
        if (!StringUtils.hasText(output)) {
            return outputDir.toString();
        }
        Path outputPath = Path.of(output);
        if (outputPath.isAbsolute()) {
            outputPath = outputPath.getFileName() == null
                    ? outputDir
                    : outputDir.resolve(outputPath.getFileName().toString());
        } else {
            outputPath = outputDir.resolve(outputPath).normalize();
        }
        Path normalizedOutputDir = outputDir.toAbsolutePath().normalize();
        Path normalizedOutput = outputPath.toAbsolutePath().normalize();
        if (!normalizedOutput.startsWith(normalizedOutputDir)) {
            normalizedOutput = normalizedOutputDir.resolve(safeFilenamePart(outputPath.getFileName() == null
                    ? "output"
                    : outputPath.getFileName().toString()));
        }
        return normalizedOutput.toString();
    }

    private boolean scriptDeclaresOutputOption(Path scriptPath) throws IOException {
        if (!Files.isRegularFile(scriptPath) || Files.size(scriptPath) > 1024 * 1024) {
            return false;
        }
        String content = Files.readString(scriptPath, StandardCharsets.UTF_8);
        return content.contains("--output");
    }

    private boolean scriptDeclaresInputPositional(Path scriptPath) throws IOException {
        if (!Files.isRegularFile(scriptPath) || Files.size(scriptPath) > 1024 * 1024) {
            return false;
        }
        String content = Files.readString(scriptPath, StandardCharsets.UTF_8);
        return content.matches("(?s).*add_argument\\s*\\(\\s*['\"]input['\"].*")
                || content.matches("(?s).*program\\.argument\\s*\\(\\s*['\"]<input>['\"].*")
                || content.matches("(?s).*Usage:.*\\sinput\\s.*");
    }

    private String detectJsonFileOptionName(Path scriptPath) throws IOException {
        if (!Files.isRegularFile(scriptPath) || Files.size(scriptPath) > 1024 * 1024) {
            return "";
        }
        return detectJsonFileOptionName(Files.readString(scriptPath, StandardCharsets.UTF_8));
    }

    private String detectJsonFileOptionName(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        List<String> candidates = List.of("config", "input", "data", "json", "resume-json", "resume_json");
        String lower = text.toLowerCase();
        for (String candidate : candidates) {
            String option = "--" + candidate.replace("_", "-");
            if (lower.contains(option) && lower.contains(".json")) {
                return normalizeArgKey(candidate);
            }
        }
        return "";
    }

    private Object extractJsonPayload(Map<String, Object> args) {
        if (args == null || args.isEmpty()) {
            return Map.of();
        }
        Object payload = firstPresent(args, "data", "json", "payload", "content", "resume", "resumeData");
        if (payload != null) {
            return payload;
        }
        Map<String, Object> payloadMap = new LinkedHashMap<>(args);
        payloadMap.remove("output");
        payloadMap.entrySet().removeIf(entry -> normalizeArgKey(entry.getKey()).startsWith("_")
                || isReservedCliArgKey(normalizeArgKey(entry.getKey())));
        return payloadMap;
    }

    private Map<String, Object> resolveArtifactArgs(String currentSkillId,
                                                    Path skillRoot,
                                                    Path workingDirectory,
                                                    List<SkillAsset> assets,
                                                    Map<String, Object> args) {
        Map<String, Object> resolved = new LinkedHashMap<>();
        if (args == null || args.isEmpty()) {
            return resolved;
        }
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            String key = normalizeArgKey(entry.getKey());
            Object value = resolveArtifactValue(currentSkillId, skillRoot, workingDirectory, assets, entry.getValue());
            if (StringUtils.hasText(key) && key.endsWith("ArtifactId") && value instanceof String text) {
                String baseKey = key.substring(0, key.length() - "ArtifactId".length());
                if (StringUtils.hasText(baseKey) && !containsNormalizedKey(args, baseKey)) {
                    resolved.put(baseKey, text);
                }
            }
            resolved.put(key, value);
        }
        return resolved;
    }

    private Object resolveArtifactValue(String currentSkillId,
                                        Path skillRoot,
                                        Path workingDirectory,
                                        List<SkillAsset> assets,
                                        Object value) {
        if (value instanceof String text) {
            String resolved = resolveArtifactReference(currentSkillId, skillRoot, workingDirectory, assets, text);
            return StringUtils.hasText(resolved) ? resolved : value;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(item -> resolveArtifactValue(currentSkillId, skillRoot, workingDirectory, assets, item))
                    .toList();
        }
        if (value instanceof Map<?, ?> raw) {
            Object artifactId = firstPresent(raw, "artifactId", "assetId", "relativePath");
            if (artifactId instanceof String text) {
                String resolved = resolveArtifactReference(currentSkillId, skillRoot, workingDirectory, assets, text);
                if (StringUtils.hasText(resolved)) {
                    return resolved;
                }
            }
            Map<String, Object> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> item : raw.entrySet()) {
                String key = normalizeArgKey(stringValue(item.getKey()));
                if (StringUtils.hasText(key)) {
                    nested.put(key, resolveArtifactValue(currentSkillId, skillRoot, workingDirectory, assets, item.getValue()));
                }
            }
            return nested;
        }
        return value;
    }

    private String resolveArtifactReference(String currentSkillId,
                                            Path skillRoot,
                                            Path workingDirectory,
                                            List<SkillAsset> assets,
                                            String reference) {
        if (!StringUtils.hasText(reference)) {
            return "";
        }
        String text = reference.trim();
        String assetPath = resolveAssetReference(skillRoot, assets, text);
        if (StringUtils.hasText(assetPath)) {
            return assetPath;
        }
        if (text.startsWith("artifact://")) {
            return resolveArtifactUri(currentSkillId, skillRoot, text.substring("artifact://".length()));
        }
        if (text.startsWith("skill-artifact:")) {
            return resolveLegacyArtifactId(currentSkillId, skillRoot, text.substring("skill-artifact:".length()));
        }
        if (text.startsWith("/api/skills/")) {
            return resolveDownloadUrlArtifact(currentSkillId, skillRoot, text);
        }
        if (text.replace("\\", "/").startsWith("runs/")) {
            return resolveSkillRelativeArtifact(skillRoot, text);
        }
        if (looksLikePathToken(text)) {
            for (Path base : List.of(workingDirectory, skillRoot)) {
                Path path = Path.of(text);
                if (!path.isAbsolute()) {
                    path = base.resolve(path);
                }
                path = path.toAbsolutePath().normalize();
                if (path.startsWith(skillRoot) && Files.isRegularFile(path)) {
                    return path.toString();
                }
            }
        }
        return "";
    }

    private String resolveAssetReference(Path skillRoot, List<SkillAsset> assets, String reference) {
        if (assets == null || assets.isEmpty() || !StringUtils.hasText(reference)) {
            return "";
        }
        String text = reference.trim();
        if (text.startsWith("asset://")) {
            text = text.substring("asset://".length());
        }
        String normalized = text.replace("\\", "/");
        for (SkillAsset asset : assets) {
            if (text.equals(asset.getId())
                    || normalized.equals(asset.getRelativePath())
                    || text.equals(asset.getFilename())) {
                Path path = Path.of(asset.getFilePath()).toAbsolutePath().normalize();
                if (path.startsWith(skillRoot) && Files.isRegularFile(path)) {
                    return path.toString();
                }
            }
        }
        return "";
    }

    private String resolveArtifactUri(String currentSkillId, Path skillRoot, String payload) {
        String normalized = payload.replace("\\", "/");
        int firstSlash = normalized.indexOf('/');
        int secondSlash = firstSlash < 0 ? -1 : normalized.indexOf('/', firstSlash + 1);
        if (firstSlash < 0 || secondSlash < 0) {
            return "";
        }
        String skillId = normalized.substring(0, firstSlash);
        String runId = normalized.substring(firstSlash + 1, secondSlash);
        String relativeFile = normalized.substring(secondSlash + 1);
        return resolveRunArtifact(currentSkillId, skillRoot, skillId, runId, relativeFile);
    }

    private String resolveLegacyArtifactId(String currentSkillId, Path skillRoot, String payload) {
        String[] parts = payload.split(":", 3);
        if (parts.length != 3) {
            return "";
        }
        return resolveRunArtifact(currentSkillId, skillRoot, parts[0], parts[1], parts[2]);
    }

    private String resolveDownloadUrlArtifact(String currentSkillId, Path skillRoot, String downloadUrl) {
        String marker = "/api/skills/";
        int skillStart = downloadUrl.indexOf(marker);
        if (skillStart < 0) {
            return "";
        }
        String rest = downloadUrl.substring(skillStart + marker.length());
        int queryStart = rest.indexOf('?');
        String pathPart = queryStart >= 0 ? rest.substring(0, queryStart) : rest;
        String query = queryStart >= 0 ? rest.substring(queryStart + 1) : "";
        String[] downloadParts = pathPart.split("/", 4);
        if (downloadParts.length == 4
                && "script-runs".equals(downloadParts[1])
                && "download".equals(downloadParts[3])) {
            String relativeFile = queryParam(query, "path");
            return resolveRunArtifact(currentSkillId, skillRoot, downloadParts[0], downloadParts[2], relativeFile);
        }
        String[] parts = rest.split("/", 5);
        if (parts.length < 5 || !"script-runs".equals(parts[1]) || !"files".equals(parts[3])) {
            return "";
        }
        return resolveRunArtifact(currentSkillId, skillRoot, parts[0], parts[2], urlDecode(parts[4]));
    }

    private String queryParam(String query, String name) {
        if (!StringUtils.hasText(query) || !StringUtils.hasText(name)) {
            return "";
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            if (name.equals(urlDecode(key))) {
                return equals >= 0 ? urlDecode(pair.substring(equals + 1)) : "";
            }
        }
        return "";
    }

    private String resolveRunArtifact(String currentSkillId,
                                      Path skillRoot,
                                      String artifactSkillId,
                                      String runId,
                                      String relativeFile) {
        if (!currentSkillId.equals(artifactSkillId) || !StringUtils.hasText(runId) || !StringUtils.hasText(relativeFile)) {
            return "";
        }
        return resolveSkillRelativeArtifact(skillRoot, "runs/" + runId + "/" + relativeFile);
    }

    private String resolveSkillRelativeArtifact(Path skillRoot, String relativePath) {
        Path resolved = skillRoot.resolve(relativePath).toAbsolutePath().normalize();
        Path runsRoot = skillRoot.resolve("runs").toAbsolutePath().normalize();
        if (!resolved.startsWith(runsRoot) || !Files.isRegularFile(resolved)) {
            return "";
        }
        return resolved.toString();
    }

    private String buildToolDescription(Skill skill, SkillScript script, List<SkillAsset> assets) {
        return """
                Skill script tool from active skill "%s".
                Use only when the current user request matches this active skill.
                Description: %s
                Input: a JSON object containing all arguments required by the script.
                The script receives JSON in SKILL_ARGS_JSON. Depending on argStyle, JSON fields can be expanded as --key value, --key=value, positional values, or stdin JSON. Complex JSON argument values are automatically materialized to files and passed as that argument's value.
                If it creates files in SKILL_OUTPUT_DIR, download URLs and internal artifactId values will be returned.
                Tool result protocol: check result.outputMode. DIRECT_OUTPUT means answer directly from stdout. DOWNLOAD_OUTPUT means summarize stdout and provide returned downloadUrl values.
                For script chaining, pass the previous file's artifactId or relativePath as the next script's input argument; do not pass downloadUrl as a file path.
                If the script accepts output and no output is provided, the backend passes the run output directory. If SKILL.md explicitly requires an output filename, provide that filename and the backend will place it under the run directory. Always use returned downloads as the source of truth.
                For static templates/assets, pass asset://assetId or the listed relativePath as the script argument; the backend resolves it to a local file path.
                Static assets are listed once in Activated skill runtime resources. Use find_skill_asset when exact asset content is needed.
                """.formatted(
                skill.getName(),
                StringUtils.hasText(script.getDescription())
                        ? script.getDescription()
                        : script.getName()
        );
    }

    private String buildSkillCliToolDescription(List<Skill> activatedSkills) {
        String skills = activatedSkills == null ? "" : activatedSkills.stream()
                .map(skill -> skill.getName() + "(" + skill.getId() + ")")
                .collect(Collectors.joining(", "));
        return """
                Execute a CLI command inside one active skill sandbox.
                Use this when a skill's capability must be invoked through a CLI entrypoint, regardless of language.
                Safety rules: command must be an array of tokens, not a shell string; do not use pipes, redirects, bash -c, cmd /c, or powershell -Command.
                Paths and workingDirectory must stay inside the selected active skill root.
                Pass command arguments in args. Supported argStyle values: separate (--key value), equals (--key=value), positional (value order), stdinJson (JSON via stdin). Complex JSON values are materialized to JSON files before they are inserted into the selected CLI style.
                Active skills: %s
                Example: {"skillId":"...","command":["python","-m","my_pkg.cli"],"args":{"year":2000,"gender":"male"}}
                Example: {"skillId":"...","command":["your-cli","subcommand"],"workingDirectory":"scripts","argStyle":"equals","args":{"year":2000}}
                """.formatted(skills);
    }

    private List<SkillAsset> distinctAssets(List<SkillAsset> assets) {
        if (assets == null || assets.isEmpty()) {
            return List.of();
        }
        Map<String, SkillAsset> unique = new LinkedHashMap<>();
        for (SkillAsset asset : assets) {
            if (asset == null) {
                continue;
            }
            String key = assetDedupKey(asset);
            unique.putIfAbsent(key, asset);
        }
        return new ArrayList<>(unique.values());
    }

    private String assetDedupKey(SkillAsset asset) {
        String relativePath = normalizeRelativePath(asset.getRelativePath());
        if (StringUtils.hasText(relativePath)) {
            return asset.getSkillId() + ":" + relativePath.toLowerCase(Locale.ROOT);
        }
        String filename = asset.getFilename();
        if (StringUtils.hasText(filename)) {
            return asset.getSkillId() + ":" + filename.toLowerCase(Locale.ROOT);
        }
        return asset.getId();
    }

    private String normalizeRelativePath(String value) {
        return value == null ? "" : value.replace("\\", "/").replaceAll("^/+", "");
    }

    private List<SkillAsset> matchAssets(List<SkillAsset> assets, String query) {
        if (assets == null || assets.isEmpty() || !StringUtils.hasText(query)) {
            return List.of();
        }
        String raw = query.trim();
        String normalized = raw.startsWith("asset://") ? raw.substring("asset://".length()) : raw;
        String pathNormalized = normalized.replace("\\", "/");
        List<SkillAsset> exact = assets.stream()
                .filter(asset -> normalized.equals(asset.getId())
                        || pathNormalized.equals(asset.getRelativePath())
                        || normalized.equals(asset.getFilename()))
                .toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        String lowered = pathNormalized.toLowerCase(Locale.ROOT);
        return assets.stream()
                .filter(asset -> containsIgnoreCase(asset.getFilename(), lowered)
                        || containsIgnoreCase(asset.getRelativePath(), lowered))
                .toList();
    }

    private boolean containsIgnoreCase(String value, String loweredQuery) {
        return StringUtils.hasText(value)
                && StringUtils.hasText(loweredQuery)
                && value.toLowerCase(Locale.ROOT).contains(loweredQuery);
    }

    private List<Map<String, Object>> assetIndex(List<SkillAsset> assets) {
        if (assets == null || assets.isEmpty()) {
            return List.of();
        }
        return assets.stream()
                .map(this::assetSummary)
                .toList();
    }

    private Map<String, Object> assetSummary(SkillAsset asset) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("assetId", asset.getId());
        item.put("filename", asset.getFilename());
        item.put("relativePath", asset.getRelativePath());
        item.put("argumentValue", "asset://" + asset.getId());
        item.put("contentType", asset.getContentType());
        item.put("size", asset.getSize());
        return item;
    }

    private boolean isReadableTextAsset(SkillAsset asset, Path file) {
        String contentType = asset.getContentType();
        if (StringUtils.hasText(contentType)) {
            String lowered = contentType.toLowerCase(Locale.ROOT);
            if (lowered.startsWith("text/")
                    || lowered.contains("json")
                    || lowered.contains("xml")
                    || lowered.contains("javascript")
                    || lowered.contains("typescript")
                    || lowered.contains("html")
                    || lowered.contains("css")
                    || lowered.contains("yaml")
                    || lowered.contains("markdown")) {
                return true;
            }
        }
        String filename = file.getFileName() == null ? "" : file.getFileName().toString().toLowerCase(Locale.ROOT);
        return filename.endsWith(".txt")
                || filename.endsWith(".md")
                || filename.endsWith(".json")
                || filename.endsWith(".yaml")
                || filename.endsWith(".yml")
                || filename.endsWith(".html")
                || filename.endsWith(".htm")
                || filename.endsWith(".css")
                || filename.endsWith(".js")
                || filename.endsWith(".ts")
                || filename.endsWith(".csv")
                || filename.endsWith(".xml");
    }

    private long safeSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }

    private List<String> cliCommandForPrompt(SkillScript script, ScriptRuntimeConfig runtimeConfig) {
        Path scriptPath = Path.of(script.getScriptPath()).toAbsolutePath().normalize();
        Path skillRoot = findSkillRoot(scriptPath);
        Path workingDirectory = resolveWorkingDirectory(skillRoot, scriptPath, runtimeConfig);
        if (!runtimeConfig.command().isEmpty()) {
            return runtimeConfig.command().stream()
                    .map(token -> expandCommandToken(token, skillRoot, scriptPath, workingDirectory))
                    .filter(StringUtils::hasText)
                    .toList();
        }
        String scriptToken = StringUtils.hasText(runtimeConfig.relativePath())
                ? runtimeConfig.relativePath()
                : skillRoot.relativize(scriptPath).toString().replace("\\", "/");
        String runtime = script.getRuntime() == null ? "" : script.getRuntime().toLowerCase();
        return switch (runtime) {
            case "python", "py" -> List.of(pythonCommand, scriptToken);
            case "node", "js", "javascript" -> List.of(nodeCommand, scriptToken);
            case "bash", "sh" -> List.of(bashCommand, scriptToken);
            case "powershell", "ps1" -> List.of(powershellCommand, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", scriptToken);
            case "cmd", "bat" -> List.of("cmd", scriptToken);
            default -> List.of(scriptToken);
        };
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
                                       Path scriptWorkingDir,
                                       Path outputDir,
                                       Map<String, Object> args,
                                       Instant executionStart) throws IOException {
        copyDeclaredOutput(skillRoot, scriptWorkingDir, outputDir, args);
        List<Path> generatedFiles = collectGeneratedFilesRecursively(skillRoot, outputDir, executionStart);
        for (Path generatedFile : generatedFiles) {
            Path target = outputDir.resolve(artifactFilename(skillRoot, generatedFile)).normalize();
            if (target.startsWith(outputDir)) {
                Files.copy(generatedFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private List<Path> collectGeneratedFilesRecursively(Path skillRoot, Path outputDir, Instant executionStart)
            throws IOException {
        Path normalizedSkillRoot = skillRoot.toAbsolutePath().normalize();
        Path normalizedOutputDir = outputDir.toAbsolutePath().normalize();
        List<Path> generatedFiles = new ArrayList<>();
        Files.walkFileTree(normalizedSkillRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                Path normalizedDir = dir.toAbsolutePath().normalize();
                if (normalizedDir.equals(normalizedSkillRoot)) {
                    return FileVisitResult.CONTINUE;
                }
                if (normalizedDir.startsWith(normalizedOutputDir) || shouldPruneGeneratedScanDir(normalizedSkillRoot, normalizedDir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                Path normalizedFile = file.toAbsolutePath().normalize();
                if (attrs.isRegularFile()
                        && !normalizedFile.startsWith(normalizedOutputDir)
                        && !isStaticSkillPackageFile(normalizedSkillRoot, normalizedFile)
                        && wasModifiedAfter(normalizedFile, executionStart)) {
                    generatedFiles.add(normalizedFile);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return generatedFiles;
    }

    private boolean shouldPruneGeneratedScanDir(Path skillRoot, Path dir) {
        Path relative = skillRoot.relativize(dir);
        if (relative.getNameCount() == 0) {
            return false;
        }
        String dirname = dir.getFileName() == null ? "" : dir.getFileName().toString().toLowerCase();
        String first = relative.getName(0).toString().toLowerCase();
        return GENERATED_FILE_PRUNED_DIRS.contains(dirname) || GENERATED_FILE_PRUNED_DIRS.contains(first);
    }

    private String artifactFilename(Path skillRoot, Path generatedFile) {
        String relative = skillRoot.toAbsolutePath().normalize()
                .relativize(generatedFile.toAbsolutePath().normalize())
                .toString()
                .replace("\\", "__")
                .replace("/", "__");
        String sanitized = relative.replaceAll("[^a-zA-Z0-9._-]", "_");
        return StringUtils.hasText(sanitized) ? sanitized : generatedFile.getFileName().toString();
    }

    private void copyDeclaredOutput(Path skillRoot, Path scriptWorkingDir, Path outputDir, Map<String, Object> args) throws IOException {
        Object output = args == null ? null : args.get("output");
        if (output == null || !StringUtils.hasText(output.toString())) {
            return;
        }
        Path outputPath = Path.of(output.toString());
        if (!outputPath.isAbsolute()) {
            outputPath = scriptWorkingDir.resolve(outputPath);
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
            String relativeOutputPath = outputDir.relativize(path).toString().replace("\\", "/");
            String relativePath = "runs/" + runId + "/" + relativeOutputPath;
            return SkillScriptExecutionResult.DownloadFile.builder()
                    .filename(filename)
                    .artifactId("artifact://" + skillId + "/" + runId + "/" + relativeOutputPath)
                    .relativePath(relativePath)
                    .downloadUrl("/api/skills/" + skillId + "/script-runs/" + runId
                            + "/download?path=" + urlEncode(relativeOutputPath))
                    .size(Files.size(path))
                    .build();
        } catch (Exception e) {
            return null;
        }
    }

    private String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String urlDecode(String value) {
        if (value == null) {
            return "";
        }
        return java.net.URLDecoder.decode(value, StandardCharsets.UTF_8);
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

    private ScriptRuntimeConfig parseRuntimeConfig(SkillScript script) {
        if (!StringUtils.hasText(script.getMetadata())) {
            return ScriptRuntimeConfig.defaults();
        }
        try {
            Map<String, Object> metadata = objectMapper.readValue(script.getMetadata(), new TypeReference<>() {
            });
            boolean argStyleConfigured = StringUtils.hasText(stringValue(metadata.get("argStyle")));
            return new ScriptRuntimeConfig(
                    stringList(metadata.get("command")),
                    stringValue(metadata.get("workingDirectory")),
                    stringList(metadata.get("requiredArgs")),
                    argStyleConfigured ? normalizeArgStyle(stringValue(metadata.get("argStyle"))) : "separate",
                    normalizeExecutionMode(metadata.get("executionMode")),
                    stringValue(metadata.get("relativePath")),
                    argStyleConfigured
            );
        } catch (Exception e) {
            log.warn("Failed to parse skill script runtime metadata: scriptId={}", script.getId(), e);
            return ScriptRuntimeConfig.defaults();
        }
    }

    private boolean isCliOnlyScript(SkillScript script) {
        return "CLI_ONLY".equals(parseRuntimeConfig(script).executionMode());
    }

    private String normalizeExecutionMode(Object value) {
        String mode = stringValue(value).toLowerCase().replace("-", "_");
        return switch (mode) {
            case "cli", "cli_only", "command_only", "hidden_cli" -> "CLI_ONLY";
            default -> "DIRECT";
        };
    }

    private String detectArgStyle(SkillScript script,
                                  ScriptRuntimeConfig runtimeConfig,
                                  Path skillRoot,
                                  Path scriptPath,
                                  Path scriptWorkingDir) {
        String fromContent = detectArgStyleFromText(readSmallText(scriptPath));
        if (StringUtils.hasText(fromContent)) {
            return fromContent;
        }
        String fromHelp = detectArgStyleFromHelp(script, runtimeConfig, skillRoot, scriptPath, scriptWorkingDir);
        if (StringUtils.hasText(fromHelp)) {
            return fromHelp;
        }
        return "separate";
    }

    private String detectArgStyleFromText(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String lower = text.toLowerCase();
        if ((lower.contains("add_argument('input'")
                || lower.contains("add_argument(\"input\"")
                || lower.matches("(?s).*usage:.*\\sinput\\s.*"))
                && (lower.contains("-o") || lower.contains("--output") || lower.contains("output"))) {
            return "positional";
        }
        if (lower.contains("process.stdin") || lower.contains("sys.stdin") || lower.contains("stdin")) {
            return "stdinJson";
        }
        if (text.matches("(?s).*--[a-zA-Z][a-zA-Z0-9_-]*=\\S+.*")) {
            return "equals";
        }
        if (text.matches("(?s).*--[a-zA-Z][a-zA-Z0-9_-]*\\s+<[^>]+>.*")
                || text.matches("(?s).*--[a-zA-Z][a-zA-Z0-9_-]*\\s+[A-Z][A-Z0-9_-]*.*")) {
            return "separate";
        }
        return "";
    }

    private String detectArgStyleFromHelp(SkillScript script,
                                          ScriptRuntimeConfig runtimeConfig,
                                          Path skillRoot,
                                          Path scriptPath,
                                          Path scriptWorkingDir) {
        try {
            List<String> command = buildBaseCommand(script, runtimeConfig, skillRoot, scriptPath, scriptWorkingDir);
            command.add("--help");
            ProcessBuilder processBuilder = new ProcessBuilder(command);
            processBuilder.directory(scriptWorkingDir.toFile());
            prependPath(processBuilder, skillRoot);
            Process process = processBuilder.start();
            CompletableFuture<String> stdout = readAsync(process.getInputStream());
            CompletableFuture<String> stderr = readAsync(process.getErrorStream());
            boolean finished = process.waitFor(Math.min(timeoutMs, 3000), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return "";
            }
            return detectArgStyleFromText(stdout.get(1, TimeUnit.SECONDS) + "\n" + stderr.get(1, TimeUnit.SECONDS));
        } catch (Exception e) {
            log.debug("Failed to auto-detect skill argStyle from --help: scriptId={}", script.getId(), e);
            return "";
        }
    }

    private String readSmallText(Path path) {
        try {
            if (!Files.isRegularFile(path) || Files.size(path) > 1024 * 1024) {
                return "";
            }
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private boolean looksLikeArgStyleFailure(String stderr, String stdout) {
        String text = ((stderr == null ? "" : stderr) + "\n" + (stdout == null ? "" : stdout)).toLowerCase();
        return text.contains("missing required")
                || text.contains("required arg")
                || text.contains("required option")
                || text.contains("unknown option")
                || text.contains("unknown argument")
                || text.contains("unrecognized argument")
                || text.contains("invalid option")
                || text.contains("usage:");
    }

    private boolean looksLikeDirectoryOutputFailure(String stderr, String stdout, Map<String, Object> args) {
        Object output = args == null ? null : args.get("output");
        if (output == null || !StringUtils.hasText(output.toString())) {
            return false;
        }
        String text = ((stderr == null ? "" : stderr) + "\n" + (stdout == null ? "" : stdout)).toLowerCase();
        return text.contains("eisdir")
                || text.contains("is a directory")
                || text.contains("illegal operation on a directory")
                || text.contains("permission denied")
                || text.contains("access is denied");
    }

    private String defaultFallbackOutputFilename(Path scriptPath) {
        String base = scriptPath == null || scriptPath.getFileName() == null
                ? "output"
                : stripExtensionLocal(scriptPath.getFileName().toString());
        return safeFilenamePart(base) + ".json";
    }

    private String stripExtensionLocal(String filename) {
        if (!StringUtils.hasText(filename)) {
            return "output";
        }
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    private void persistSuccessfulArgStyle(SkillScript script, ScriptRuntimeConfig runtimeConfig, String argStyle) {
        if (script == null || runtimeConfig.argStyleConfigured() || !StringUtils.hasText(argStyle)) {
            return;
        }
        try {
            Map<String, Object> metadata = StringUtils.hasText(script.getMetadata())
                    ? objectMapper.readValue(script.getMetadata(), new TypeReference<>() {
                    })
                    : new LinkedHashMap<>();
            metadata.put("argStyle", normalizeArgStyle(argStyle));
            metadata.put("argStyleSource", "AUTO_LEARNED");
            metadata.put("argStyleLearnedAt", Instant.now().toString());
            String updated = objectMapper.writeValueAsString(metadata);
            skillScriptMapper.updateMetadataByIdAndUserId(script.getId(), script.getUserId(), updated);
            script.setMetadata(updated);
            log.info("Skill script argStyle learned: scriptId={}, toolName={}, argStyle={}",
                    script.getId(), script.getToolName(), argStyle);
        } catch (Exception e) {
            log.warn("Failed to persist learned skill argStyle: scriptId={}", script.getId(), e);
        }
    }

    private Path resolveWorkingDirectory(Path skillRoot, Path scriptPath, ScriptRuntimeConfig runtimeConfig) {
        if (StringUtils.hasText(runtimeConfig.workingDirectory())) {
            Path workingDirectory = Path.of(runtimeConfig.workingDirectory());
            if (!workingDirectory.isAbsolute()) {
                workingDirectory = skillRoot.resolve(workingDirectory);
            }
            return workingDirectory.toAbsolutePath().normalize();
        }
        return scriptPath.getParent() == null ? skillRoot : scriptPath.getParent().toAbsolutePath().normalize();
    }

    private List<String> missingRequiredArgs(List<String> requiredArgs, Map<String, Object> args) {
        if (requiredArgs == null || requiredArgs.isEmpty()) {
            return List.of();
        }
        List<String> missing = new ArrayList<>();
        for (String arg : requiredArgs) {
            Object value = args == null ? null : args.get(arg);
            if (value == null || (value instanceof String text && !StringUtils.hasText(text))) {
                missing.add(arg);
            }
        }
        return missing;
    }

    private void prependPath(ProcessBuilder processBuilder, Path skillRoot) {
        String separator = System.getProperty("path.separator");
        List<Path> candidates = List.of(
                skillRoot.resolve("node_modules").resolve(".bin"),
                skillRoot.resolve("scripts").resolve("node_modules").resolve(".bin")
        );
        String extraPath = candidates.stream()
                .filter(Files::isDirectory)
                .map(path -> path.toAbsolutePath().normalize().toString())
                .collect(Collectors.joining(separator));
        if (!StringUtils.hasText(extraPath)) {
            return;
        }
        Map<String, String> env = processBuilder.environment();
        String currentPath = env.getOrDefault("PATH", env.getOrDefault("Path", ""));
        env.put("PATH", StringUtils.hasText(currentPath) ? extraPath + separator + currentPath : extraPath);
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

    private String normalizeArgKey(String key) {
        if (key == null) {
            return "";
        }
        return key.trim().replaceFirst("^-+", "");
    }

    private boolean containsNormalizedKey(Map<String, Object> args, String expectedKey) {
        if (args == null || !StringUtils.hasText(expectedKey)) {
            return false;
        }
        return args.keySet().stream().map(this::normalizeArgKey).anyMatch(expectedKey::equals);
    }

    private Object firstPresent(Map<?, ?> raw, String... keys) {
        if (raw == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            if (raw.containsKey(key)) {
                return raw.get(key);
            }
            String dashed = "--" + key;
            if (raw.containsKey(dashed)) {
                return raw.get(dashed);
            }
        }
        return null;
    }

    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                String key = normalizeArgKey(stringValue(entry.getKey()));
                if (StringUtils.hasText(key)) {
                    result.put(key, entry.getValue());
                }
            }
            return result;
        }
        return new LinkedHashMap<>();
    }

    private List<String> toCliArgs(Map<String, Object> args, String argStyle) {
        return toCliArgs(args, argStyle, null, List.of());
    }

    private List<String> toCliArgs(Map<String, Object> args, String argStyle, Path outputDir, List<String> positionalOrder) {
        if (args == null || args.isEmpty()) {
            return List.of();
        }
        String style = normalizeArgStyle(argStyle);
        if ("stdinJson".equals(style)) {
            return List.of();
        }
        if ("positional".equals(style)) {
            return toPositionalArgs(materializeComplexArgValues(args, outputDir), positionalOrder);
        }
        Map<String, Object> cliReadyArgs = materializeComplexArgValues(args, outputDir);
        List<String> cliArgs = new ArrayList<>();
        boolean equalsStyle = "equals".equalsIgnoreCase(style);
        for (Map.Entry<String, Object> entry : cliReadyArgs.entrySet()) {
            String key = normalizeArgKey(entry.getKey());
            Object value = entry.getValue();
            if (!StringUtils.hasText(key) || key.startsWith("_") || isReservedCliArgKey(key) || value == null) {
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
                        addOptionValue(cliArgs, option, item.toString(), equalsStyle);
                    }
                }
                continue;
            }
            addOptionValue(cliArgs, option, value.toString(), equalsStyle);
        }
        return cliArgs;
    }

    private Map<String, Object> materializeComplexArgValues(Map<String, Object> args, Path outputDir) {
        if (args == null || args.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            String key = normalizeArgKey(entry.getKey());
            Object value = entry.getValue();
            if (!StringUtils.hasText(key)) {
                continue;
            }
            result.put(key, materializeComplexArgValue(key, value, outputDir));
        }
        return result;
    }

    private Object materializeComplexArgValue(String key, Object value, Path outputDir) {
        if (outputDir == null || value == null) {
            return value;
        }
        if (!(value instanceof Map<?, ?>) && !(value instanceof List<?>)) {
            return value;
        }
        try {
            Files.createDirectories(outputDir);
            String filename = "skill_arg_" + safeFilenamePart(key) + ".json";
            Path argFile = outputDir.resolve(filename).toAbsolutePath().normalize();
            Files.writeString(argFile, objectMapper.writeValueAsString(value), StandardCharsets.UTF_8);
            return argFile.toString();
        } catch (Exception e) {
            log.warn("Failed to materialize JSON argument value: key={}", key, e);
            return value;
        }
    }

    private String safeFilenamePart(String key) {
        String normalized = normalizeArgKey(key)
                .replaceAll("([a-z])([A-Z])", "$1-$2")
                .replace("_", "-")
                .replaceAll("[^a-zA-Z0-9._-]+", "-")
                .replaceAll("^-+|-+$", "");
        return StringUtils.hasText(normalized) ? normalized : "value";
    }

    private List<String> toPositionalArgs(Map<String, Object> args, List<String> positionalOrder) {
        List<Object> values = new ArrayList<>();
        if (positionalOrder != null && !positionalOrder.isEmpty()) {
            for (String key : positionalOrder) {
                if (args.containsKey(key)) {
                    values.add(args.get(key));
                }
            }
        } else if (args.containsKey("input")) {
            values.add(args.get("input"));
        } else {
            for (Map.Entry<String, Object> entry : args.entrySet()) {
                String key = normalizeArgKey(entry.getKey());
                if (!StringUtils.hasText(key) || key.startsWith("_") || isReservedCliArgKey(key) || "output".equals(key)) {
                    continue;
                }
                values.add(entry.getValue());
            }
        }
        List<String> result = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    if (item != null) {
                        result.add(item.toString());
                    }
                }
            } else if (value != null) {
                result.add(value.toString());
            }
        }
        Object output = firstPresent(args, "output");
        if (output != null && StringUtils.hasText(output.toString())) {
            result.add("-o");
            result.add(output.toString());
        }
        return result;
    }

    private List<String> orderedArgStyles(String firstArgStyle, boolean metadataConfigured) {
        String first = normalizeArgStyle(firstArgStyle);
        List<String> styles = new ArrayList<>();
        styles.add(first);
        if (!metadataConfigured) {
            for (String candidate : SUPPORTED_ARG_STYLES) {
                if (!styles.contains(candidate)) {
                    styles.add(candidate);
                }
            }
            return styles;
        }
        for (String candidate : SUPPORTED_ARG_STYLES) {
            if (!styles.contains(candidate)) {
                styles.add(candidate);
            }
        }
        return styles;
    }

    private String normalizeArgStyle(String argStyle) {
        String style = argStyle == null ? "" : argStyle.trim();
        if (!StringUtils.hasText(style)) {
            return "separate";
        }
        String normalized = style.replace("-", "").replace("_", "").toLowerCase();
        return switch (normalized) {
            case "equals", "equal" -> "equals";
            case "positional", "position" -> "positional";
            case "stdinjson", "stdin", "jsonstdin" -> "stdinJson";
            case "jsonfile", "filejson", "configfile", "inputjsonfile", "inputfile", "jsoninputfile", "positionaljsonfile" -> "separate";
            default -> "separate";
        };
    }

    private boolean isReservedCliArgKey(String key) {
        return "skillId".equals(key)
                || "command".equals(key)
                || "workingDirectory".equals(key)
                || "argStyle".equals(key)
                || "args".equals(key);
    }

    private void addOptionValue(List<String> cliArgs, String option, String value, boolean equalsStyle) {
        if (equalsStyle) {
            cliArgs.add(option + "=" + value);
        } else {
            cliArgs.add(option);
            cliArgs.add(value);
        }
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

    private String assetsJson(List<SkillAsset> assets) {
        if (assets == null || assets.isEmpty()) {
            return "[]";
        }
        try {
            List<Map<String, Object>> payload = assets.stream()
                    .map(asset -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", asset.getId());
                        item.put("filename", asset.getFilename());
                        item.put("relativePath", asset.getRelativePath());
                        item.put("filePath", asset.getFilePath());
                        item.put("contentType", asset.getContentType());
                        item.put("size", asset.getSize());
                        return item;
                    })
                    .toList();
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            return "[]";
        }
    }

    private Path findSkillRoot(Path scriptPath) {
        Path current = scriptPath.getParent();
        while (current != null && current.getFileName() != null) {
            if (Files.isRegularFile(current.resolve("manifest.json")) || Files.isDirectory(current.resolve("runs"))
                    || Files.isRegularFile(current.resolve("SKILL.md"))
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

    private record ScriptRuntimeConfig(
            List<String> command,
            String workingDirectory,
            List<String> requiredArgs,
            String argStyle,
            String executionMode,
            String relativePath,
            boolean argStyleConfigured
    ) {
        private static ScriptRuntimeConfig defaults() {
            return new ScriptRuntimeConfig(List.of(), "", List.of(), "separate", "DIRECT", "", false);
        }
    }

    private record ExecutionAttempt(
            String stdout,
            String stderr,
            int exitCode,
            String argStyle,
            boolean timedOut
    ) {
    }
}
