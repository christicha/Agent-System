package com.kama.jchatmind.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.dto.SkillMetadata;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.agent.output.AgentOutput;
import com.kama.jchatmind.agent.output.AgentOutputClassifier;
import com.kama.jchatmind.agent.output.FinalAnswerOutput;
import com.kama.jchatmind.agent.output.InvalidOutput;
import com.kama.jchatmind.agent.output.ToolCallOutput;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.message.SseMessage;
import com.kama.jchatmind.model.dto.AgentDTO;
import com.kama.jchatmind.model.dto.ChatMessageDTO;
import com.kama.jchatmind.model.dto.KnowledgeBaseDTO;
import com.kama.jchatmind.model.response.CreateChatMessageResponse;
import com.kama.jchatmind.model.vo.ChatMessageVO;
import com.kama.jchatmind.service.AgentRunControlService;
import com.kama.jchatmind.service.ChatMessageFacadeService;
import com.kama.jchatmind.service.SseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Slf4j
public class JChatMind {
    // 智能体 ID
    private String agentId;

    // 名称
    private String name;

    // 描述
    private String description;

    // 默认系统提示词
    private String systemPrompt;

    // 交互实例
    private ChatClient chatClient;

    // 状态
    private AgentState agentState;

    // 可用的工具
    private List<ToolCallback> availableTools;

    // 可访问的知识库
    private List<KnowledgeBaseDTO> availableKbs;

    private List<Skill> availableSkills;

    private String skillRuntimePrompt;

    // 工具调用管理器
    private ToolCallingManager toolCallingManager;

    // 模型的聊天记录
    private ChatMemory chatMemory;

    // 模型的聊天会话 ID
    private String chatSessionId;

    private String turnId;

    // 最多循环次数
    private static final Integer MAX_STEPS = 20;

    private static final Integer MAX_TOOL_RETRY_TIMES = 10;

    private static final Integer DEFAULT_MAX_MESSAGES = 20;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final Map<String, Integer> retryableFailureCounts = new HashMap<>();

    private final Map<String, Integer> invalidOutputFailureCounts = new HashMap<>();

    // SpringAI 自带的 ChatOptions, 不是 AgentDTO.ChatOptions
    private ChatOptions chatOptions;

    // SSE 服务, 用于发送消息给前端
    private SseService sseService;

    private ChatMessageConverter chatMessageConverter;

    private ChatMessageFacadeService chatMessageFacadeService;

    private AgentRunControlService agentRunControlService;

    private final AgentOutputClassifier agentOutputClassifier = new AgentOutputClassifier();

    // 最后一次的 ChatResponse
    private ChatResponse lastChatResponse;

    // AI 返回的，已经持久化，但是需要 sse 发给前端的消息
    private final List<ChatMessageDTO> pendingChatMessages = new ArrayList<>();

    private boolean terminalStatusSent = false;

    private boolean modelOutputRetryRequested = false;


    public JChatMind() {
    }

    public JChatMind(String agentId,
                     String name,
                     String description,
                     String systemPrompt,
                     ChatClient chatClient,
                     Integer maxMessages,
                     AgentDTO.ChatOptions agentChatOptions,
                     List<Message> memory,
                      List<ToolCallback> availableTools,
                      List<KnowledgeBaseDTO> availableKbs,
                      List<Skill> availableSkills,
                      String skillRuntimePrompt,
                      String chatSessionId,
                      String turnId,
                      SseService sseService,
                      ChatMessageFacadeService chatMessageFacadeService,
                      ChatMessageConverter chatMessageConverter,
                      AgentRunControlService agentRunControlService
    ) {
        this.agentId = agentId;
        this.name = name;
        this.description = description;
        this.systemPrompt = systemPrompt;

        this.chatClient = chatClient;

        this.availableTools = availableTools;
        this.availableKbs = availableKbs;
        this.availableSkills = availableSkills == null ? List.of() : availableSkills;
        this.skillRuntimePrompt = StringUtils.hasText(skillRuntimePrompt) ? skillRuntimePrompt : "[]";

        this.chatSessionId = chatSessionId;
        this.turnId = turnId;
        this.sseService = sseService;

        this.chatMessageFacadeService = chatMessageFacadeService;
        this.chatMessageConverter = chatMessageConverter;
        this.agentRunControlService = agentRunControlService;

        this.agentState = AgentState.IDLE;

        // 保存聊天记录
        this.chatMemory = MessageWindowChatMemory.builder()
                .maxMessages(maxMessages == null ? DEFAULT_MAX_MESSAGES : maxMessages)
                .build();
        this.chatMemory.add(chatSessionId, memory);

        // 添加系统提示
        if (StringUtils.hasLength(systemPrompt)) {
            this.chatMemory.add(chatSessionId, new SystemMessage(systemPrompt));
        }

        // 关闭 SpringAI 自带的内部的工具调用自动执行功能
        this.chatOptions = buildRequestChatOptions(agentChatOptions);
        bindToolCallbacksToChatOptions();

        // 工具调用管理器
        this.toolCallingManager = ToolCallingManager.builder().build();
    }

    private void bindToolCallbacksToChatOptions() {
        if (this.chatOptions instanceof ToolCallingChatOptions toolCallingChatOptions) {
            toolCallingChatOptions.setToolCallbacks(this.availableTools == null ? List.of() : this.availableTools);
        }
    }

    private ChatOptions buildRequestChatOptions(AgentDTO.ChatOptions agentChatOptions) {
        DefaultToolCallingChatOptions.Builder builder = DefaultToolCallingChatOptions.builder();
        builder.internalToolExecutionEnabled(false);

        if (agentChatOptions != null) {
            if (agentChatOptions.getTemperature() != null) {
                builder.temperature(agentChatOptions.getTemperature());
            }
            if (agentChatOptions.getTopP() != null) {
                builder.topP(agentChatOptions.getTopP());
            }
        }
        return builder.build();
    }

    // 打印工具调用信息
    private void logToolCalls(List<AssistantMessage.ToolCall> toolCalls) {
        if (toolCalls == null || toolCalls.isEmpty()) {
            log.info("\n\n[ToolCalling] 无工具调用");
            return;
        }
        String logMessage = IntStream.range(0, toolCalls.size())
                .mapToObj(i -> {
                    AssistantMessage.ToolCall call = toolCalls.get(i);
                    return String.format(
                            "[ToolCalling #%d]\n- name      : %s\n- arguments : %s",
                            i + 1,
                            call.name(),
                            call.arguments()
                    );
                })
                .collect(Collectors.joining("\n\n"));
        log.info("\n\n========== Tool Calling ==========\n{}\n=================================\n", logMessage);
    }

    // 持久化 Message, 返回 chatMessageId
    // 需要 Agent 持久化的 Message 子类有以下两类
    // AssistantMessage
    // ToolResponseMessage

    // SystemMessage 不需要持久化
    // UserMessage 在每次用户发送问题之间就已经持久化过了
    private void saveMessage(Message message) {
        ChatMessageDTO.ChatMessageDTOBuilder builder = ChatMessageDTO.builder();
        if (message instanceof AssistantMessage assistantMessage) {
            boolean toolCall = assistantMessage.getToolCalls() != null
                    && !assistantMessage.getToolCalls().isEmpty();
            ChatMessageDTO chatMessageDTO = builder.role(ChatMessageDTO.RoleType.ASSISTANT)
                    .content(assistantMessage.getText())
                    .sessionId(this.chatSessionId)
                    .turnId(this.turnId)
                    .messageType(toolCall
                            ? ChatMessageDTO.MessageType.TOOL_CALL
                            : ChatMessageDTO.MessageType.FINAL_ANSWER)
                    .includeInContext(!toolCall)
                    .metadata(ChatMessageDTO.MetaData.builder()
                            .toolCalls(assistantMessage.getToolCalls())
                            .build())
                    .build();
            CreateChatMessageResponse chatMessage = chatMessageFacadeService.createChatMessage(chatMessageDTO);
            chatMessageDTO.setId(chatMessage.getChatMessageId());
            pendingChatMessages.add(chatMessageDTO);
        } else if (message instanceof ToolResponseMessage toolResponseMessage) {
            // 持久化 ToolResponseMessage
            for (ToolResponseMessage.ToolResponse toolResponse : toolResponseMessage.getResponses()) {
                ChatMessageDTO chatMessageDTO = builder.role(ChatMessageDTO.RoleType.TOOL)
                        .content(toolResponse.responseData())
                        .sessionId(this.chatSessionId)
                        .turnId(this.turnId)
                        .messageType(ChatMessageDTO.MessageType.TOOL_RESULT)
                        .includeInContext(false)
                        .metadata(ChatMessageDTO.MetaData.builder()
                                .toolResponse(toolResponse)
                                .build())
                        .build();
                CreateChatMessageResponse chatMessage = chatMessageFacadeService.createChatMessage(chatMessageDTO);
                chatMessageDTO.setId(chatMessage.getChatMessageId());
                pendingChatMessages.add(chatMessageDTO);
            }
        } else {
            throw new IllegalArgumentException("不支持的 Message 类型: " + message.getClass().getName());
        }
    }

    // 刷新 pendingMessages, 将数据通过 sse 发送给前端
    private void refreshPendingMessages() {
        for (ChatMessageDTO message : pendingChatMessages) {
            ChatMessageVO vo = chatMessageConverter.toVO(message);
            SseMessage sseMessage = SseMessage.builder()
                    .type(SseMessage.Type.AI_GENERATED_CONTENT)
                    .payload(SseMessage.Payload.builder()
                            .message(vo)
                            .build())
                    .metadata(SseMessage.Metadata.builder()
                            .chatMessageId(message.getId())
                            .build())
                    .build();
            sseService.send(this.chatSessionId, sseMessage);
        }
        pendingChatMessages.clear();
    }

    private void sendAgentStatus(SseMessage.Type type, String statusText, boolean done) {
        if (done && terminalStatusSent) {
            return;
        }
        SseMessage sseMessage = SseMessage.builder()
                .type(type)
                .payload(SseMessage.Payload.builder()
                        .statusText(statusText)
                        .done(done)
                        .build())
                .metadata(SseMessage.Metadata.builder().build())
                .build();
        try {
            sseService.send(this.chatSessionId, sseMessage);
        } catch (Exception e) {
            log.warn("Agent status SSE send failed: sessionId={}, type={}, statusText={}",
                    this.chatSessionId, type, statusText, e);
        }
        if (done) {
            terminalStatusSent = true;
        }
    }

    private String formatSkillsForPrompt() {
        if (availableSkills == null || availableSkills.isEmpty()) {
            return "[]";
        }
        return availableSkills.stream()
                .map(skill -> {
                    SkillMetadata metadata = parseSkillMetadata(skill);
                    return """
                            {id=%s, name=%s, knowledgeBaseId=%s,
                             description=%s,
                             whenToUse=%s,
                             howToUse=%s,
                             constraints=%s,
                             outputFormat=%s,
                             skillPrompt=
                             <<<SKILL_PROMPT
                             %s
                             SKILL_PROMPT>>>}
                            """.formatted(
                            skill.getId(),
                            skill.getName(),
                            skill.getKbId(),
                            or(metadata.getDescription(), skill.getDescription()),
                            metadata.getWhenToUse(),
                            metadata.getHowToUse(),
                            metadata.getConstraints(),
                            metadata.getOutputFormat(),
                            readSkillPrompt(skill)
                    );
                })
                .collect(Collectors.joining("\n"));
    }

    private String readSkillPrompt(Skill skill) {
        if (skill == null || !StringUtils.hasText(skill.getSkillMdPath())) {
            return "";
        }
        try {
            Path skillPromptPath = Path.of(skill.getSkillMdPath()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(skillPromptPath)) {
                return "";
            }
            return Files.readString(skillPromptPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Failed to read activated skill prompt: skillId={}, path={}",
                    skill.getId(), skill.getSkillMdPath(), e);
            return "";
        }
    }

    private SkillMetadata parseSkillMetadata(Skill skill) {
        try {
            if (StringUtils.hasText(skill.getMetadata())) {
                return objectMapper.readValue(skill.getMetadata(), SkillMetadata.class);
            }
        } catch (Exception e) {
            log.debug("Failed to parse skill metadata: skillId={}", skill.getId(), e);
        }
        return SkillMetadata.builder()
                .description(skill.getDescription())
                .whenToUse(skill.getDescription())
                .howToUse("")
                .constraints("")
                .outputFormat("")
                .build();
    }

    private String or(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }

    // thinkPrompt 应该放到 system 中还是
    private boolean think() {
        if (isCancellationRequested()) {
            agentState = AgentState.FINISHED;
            return false;
        }
        this.agentState = AgentState.THINKING;
        sendAgentStatus(SseMessage.Type.AI_THINKING, "正在分析上下文并选择下一步动作", false);

        String thinkPrompt = """
                现在你是一个智能的的具体「决策模块」
                请根据当前对话上下文，决定下一步的动作。
                                \s
                【额外信息】
                - 你目前拥有的知识库列表以及描述：%s
                - 如果有缺失的上下文时，优先从知识库中进行搜索
                - 调用 KnowledgeTool 时，kbsId 只能填写“你目前拥有的知识库列表”中明确列出的 id。不要使用旧上下文、未激活 Skill、或 Skill 列表里没有出现在当前知识库列表中的 knowledgeBaseId。
                - 激活的 Skill 可能额外提供脚本工具和静态资源。只有下方列出的脚本工具可以调用；未列出的 Skill 脚本禁止假设存在。
                - Skill asset 不进入 RAG，它们只作为静态资源元数据供你理解脚本可参考的文件。需要下载脚本输出时，使用工具结果里的 downloadUrl。
                - Skill 脚本工具返回 ToolResult<SkillScriptExecutionResult>。必须读取 result.outputMode：DIRECT_OUTPUT 表示直接根据 stdout 回答；DOWNLOAD_OUTPUT 表示总结 stdout 并把 downloads 中的 downloadUrl 提供给用户。
                - 如果要把一个脚本生成的文件传给下一个脚本，不要把 downloadUrl 当成本地文件路径；请优先传 downloads 里的 artifactId，其次传 relativePath。

                【天气工具调用规则】
                - 用户查询任何新地点的天气时，必须先调用 resolve_adcode，参数是用户提供的地点名称。
                - resolve_adcode 成功后，从结果中读取六位 adcode，再调用 weather。
                - weather 的 adcode 参数只能填写 resolve_adcode 返回的六位数字，禁止直接填写城市名称。
                - 用户改查另一个地点时，必须重新调用 resolve_adcode，不能复用上一个地点的 adcode。
                - weather 成功返回后，必须根据返回的 lives 或 forecasts 数据立即生成用户可读的最终天气答复，不要返回空文本。

                【最终回答规则】
                - 工具执行完成后，必须直接输出面向用户的自然语言最终回答。
                - 如果脚本工具结果的 hasDownloads=false，不要编造下载文件；如果 hasDownloads=true，必须明确列出可下载文件名和链接。
                - 没有下一步工具时直接输出回答文本。
                """.formatted(this.availableKbs + "\nEnabled skills: " + formatSkillsForPrompt()
                        + "\nOnly the skills selected by the configured skill router for this user request are listed above. "
                        + "Their knowledge bases are merged into the available knowledge bases. "
                        + "Follow the selected skill's howToUse, constraints, and outputFormat when relevant. "
                        + "If SKILL.md asks you to consult another prompt/document inside the skill references, call the RAG/KnowledgeTool against the listed skill knowledge base before proceeding. "
                        + "Direct skill script tools may be called by their exposed tool names. "
                        + "CLI-only skill scripts are not exposed as direct tools; use execute_skill_cli with the listed command tokens, workingDirectory, args, and argStyle. "
                        + "Do not claim a skill script is unavailable when it is listed below; choose either the direct tool or execute_skill_cli according to its exposure mode. "
                        + "When a later script needs a file generated by an earlier script, pass the download item artifactId as the next script argument; do not pass downloadUrl or invent a local path. "
                        + "For script chaining, artifactId is the required stable reference; use relativePath only when artifactId is missing. "
                        + "When a script returns downloads, use the returned download filename and downloadUrl as the source of truth; do not invent or rename output files. "
                        + "When SKILL.md requires an output filename, pass only a simple relative filename such as chart.json or report.html; never pass an absolute output path. "
                        + "When a script needs a static template or asset, choose it from Activated skill runtime resources and pass asset://assetId or the listed relativePath as the argument. "
                        + "If full static asset content is needed, call find_skill_asset by filename, relativePath, or asset://assetId instead of guessing. "
                        + "Never prefix JSON argument keys with --; use input/chart/template instead of --input/--chart/--template. "
                        + "Activated skill runtime resources:\n" + this.skillRuntimePrompt);

        // 将 thinkPrompt 通过 .user(thinkPrompt) 的方式构造进入 chatClient 中
        // 既能让每次 messageList 的最后一条是 本条提示词，
        // 又能够避免将 thinkPrompt 加入到聊天记录中
        Prompt prompt = Prompt.builder()
                .chatOptions(this.chatOptions)
                .messages(sanitizeMessagesForModel(this.chatMemory.get(this.chatSessionId)))
                .build();

        this.lastChatResponse = this.chatClient
                .prompt(prompt)
                .system(thinkPrompt)
                .toolCallbacks(this.availableTools.toArray(new ToolCallback[0]))
                .call()
                .chatClientResponse()
                .chatResponse();

        if (isCancellationRequested()) {
            agentState = AgentState.FINISHED;
            return false;
        }

        Assert.notNull(lastChatResponse, "Last chat client response cannot be null");

        AssistantMessage output = this.lastChatResponse
                .getResult()
                .getOutput();

        AgentOutput adaptedOutput = this.agentOutputClassifier.classify(output);
        if (adaptedOutput instanceof InvalidOutput invalidOutput) {
            handleInvalidModelOutput(invalidOutput);
            return false;
        }

        List<AssistantMessage.ToolCall> toolCalls = adaptedOutput instanceof ToolCallOutput toolCallOutput
                ? toolCallOutput.toolCalls()
                : List.of();

        // 保存
        saveMessage(output);
        refreshPendingMessages();

        if (adaptedOutput instanceof FinalAnswerOutput) {
            invalidOutputFailureCounts.clear();
        }

        // 打印工具调用
        logToolCalls(toolCalls);

        // 如果工具调用不为空，则进入执行阶段
        return !toolCalls.isEmpty();
    }

    // 执行
    private void execute() {
        Assert.notNull(this.lastChatResponse, "Last chat client response cannot be null");

        if (isCancellationRequested() || !this.lastChatResponse.hasToolCalls()) {
            return;
        }
        this.agentState = AgentState.EXECUTING;
        sendAgentStatus(SseMessage.Type.AI_EXECUTING, "正在执行工具调用并校验结果", false);

        Prompt prompt = Prompt.builder()
                .messages(sanitizeMessagesForModel(this.chatMemory.get(this.chatSessionId)))
                .chatOptions(this.chatOptions)
                .build();

        ToolExecutionResult toolExecutionResult = toolCallingManager.executeToolCalls(prompt, this.lastChatResponse);

        if (isCancellationRequested()) {
            agentState = AgentState.FINISHED;
            return;
        }

        this.chatMemory.clear(this.chatSessionId);
        this.chatMemory.add(this.chatSessionId, toolExecutionResult.conversationHistory());

        ToolResponseMessage toolResponseMessage = (ToolResponseMessage) toolExecutionResult
                .conversationHistory()
                .get(toolExecutionResult.conversationHistory().size() - 1);

        String collect = toolResponseMessage.getResponses()
                .stream()
                .map(resp -> "工具" + resp.name() + "的返回结果为：" + resp.responseData())
                .collect(Collectors.joining("\n"));

        log.info("工具调用结果：{}", collect);

        // 保存工具调用
        saveMessage(toolResponseMessage);
        refreshPendingMessages();


        ToolRetryDecision retryDecision = evaluateToolRetryDecision(toolResponseMessage);
        if (retryDecision.retryExhausted()) {
            this.agentState = AgentState.ERROR;
            sendAgentStatus(SseMessage.Type.AI_ERROR, "工具调用失败且重试次数已耗尽：" + retryDecision.message(), true);
            log.warn("工具调用失败且重试次数已耗尽: {}", retryDecision.message());
        } else if (retryDecision.nonRetryableFailure()) {
            this.agentState = AgentState.ERROR;
            sendAgentStatus(SseMessage.Type.AI_ERROR, "工具调用失败且不可重试：" + retryDecision.message(), true);
            log.warn("工具调用失败且不可重试: {}", retryDecision.message());
        } else if (retryDecision.retryableFailure()) {
            appendRetryGuidance(retryDecision);
            sendAgentStatus(
                    SseMessage.Type.AI_THINKING,
                    "工具调用失败，正在根据反馈重试：" + retryDecision.message(),
                    false
            );
            log.info("工具调用失败但允许重试: {}", retryDecision.message());
        }
    }

    // 单个步骤模板
    private void step() {
        if (isCancellationRequested()) {
            agentState = AgentState.FINISHED;
            return;
        }
        if (think()) {
            execute();
        } else if (agentState == AgentState.ERROR) {
            return;
        } else if (modelOutputRetryRequested) {
            modelOutputRetryRequested = false;
        } else { // 没有工具调用
            agentState = AgentState.ANSWER_READY;
        }
    }

    // 运行
    public void run() {
        if (agentState != AgentState.IDLE) {
            throw new IllegalStateException("Agent is not idle");
        }

        try {
            this.agentState = AgentState.PLANNING;
            sendAgentStatus(SseMessage.Type.AI_PLANNING, "正在规划任务执行步骤", false);

            for (int i = 0; i < MAX_STEPS
                    && agentState != AgentState.ANSWER_READY
                    && agentState != AgentState.FINISHED
                    && agentState != AgentState.ERROR; i++) {
                if (isCancellationRequested()) {
                    agentState = AgentState.FINISHED;
                    sendAgentStatus(SseMessage.Type.AI_DONE, "回答已中断", true);
                    log.info("Agent run cancelled: sessionId={}, turnId={}", chatSessionId, turnId);
                    return;
                }
                // 当前步骤，用于实现 Agent Loop
                int currentStep = i + 1;
                step();
                if (isCancellationRequested()) {
                    agentState = AgentState.FINISHED;
                    sendAgentStatus(SseMessage.Type.AI_DONE, "回答已中断", true);
                    log.info("Agent run cancelled: sessionId={}, turnId={}", chatSessionId, turnId);
                    return;
                }
                if (currentStep >= MAX_STEPS && agentState != AgentState.ERROR && agentState != AgentState.ANSWER_READY) {
                    agentState = AgentState.FINISHED;
                    sendAgentStatus(SseMessage.Type.AI_DONE, "已达到最大执行步数，任务结束", true);
                    log.warn("Max steps reached, stopping agent");
                }
            }
            if (agentState != AgentState.ERROR) {
                agentState = AgentState.FINISHED;
                sendAgentStatus(SseMessage.Type.AI_DONE, "任务已完成", true);
            }
        } catch (Exception e) {
            agentState = AgentState.ERROR;
            sendAgentStatus(SseMessage.Type.AI_ERROR, "Agent 执行异常：" + e.getMessage(), true);
            log.error("Error running agent", e);
            throw new RuntimeException("Error running agent", e);
        } finally {
            if (agentRunControlService != null) {
                agentRunControlService.finishTurn(chatSessionId, turnId);
            }
        }
    }

    private boolean isCancellationRequested() {
        return agentRunControlService != null && agentRunControlService.isCancelRequested(chatSessionId);
    }

    private ToolRetryDecision evaluateToolRetryDecision(ToolResponseMessage toolResponseMessage) {
        ToolRetryDecision decision = ToolRetryDecision.none();
        for (ToolResponseMessage.ToolResponse response : toolResponseMessage.getResponses()) {
            ToolResultSnapshot snapshot = parseToolResult(response);
            if (snapshot == null) {
                continue;
            }
            if (snapshot.success()) {
                retryableFailureCounts.keySet().removeIf(key -> key.startsWith(response.name() + "::"));
                continue;
            }
            String retryKey = response.name() + "::" + snapshot.errorMessage();
            if (!snapshot.retryable()) {
                retryableFailureCounts.remove(retryKey);
                decision = decision.merge(ToolRetryDecision.nonRetryable(
                        "tool=" + response.name() + ", error=" + snapshot.errorMessage()
                ));
                continue;
            }

            int retryTimes = retryableFailureCounts.getOrDefault(retryKey, 0) + 1;
            retryableFailureCounts.put(retryKey, retryTimes);
            if (retryTimes > MAX_TOOL_RETRY_TIMES) {
                decision = decision.merge(ToolRetryDecision.exhausted(
                        response.name(),
                        snapshot.errorMessage(),
                        snapshot.llmAdvice(),
                        retryTimes,
                        MAX_TOOL_RETRY_TIMES
                ));
            } else {
                decision = decision.merge(ToolRetryDecision.retryable(
                        response.name(),
                        snapshot.errorMessage(),
                        snapshot.llmAdvice(),
                        retryTimes,
                        MAX_TOOL_RETRY_TIMES
                ));
            }
        }
        return decision;
    }

    private void handleInvalidModelOutput(InvalidOutput invalidOutput) {
        String retryKey = invalidOutput.reason();
        int retryTimes = invalidOutputFailureCounts.getOrDefault(retryKey, 0) + 1;
        invalidOutputFailureCounts.put(retryKey, retryTimes);

        if (!invalidOutput.retryable() || retryTimes > MAX_TOOL_RETRY_TIMES) {
            this.agentState = AgentState.ERROR;
            sendAgentStatus(
                    SseMessage.Type.AI_ERROR,
                    "模型输出格式无效，无法继续执行：" + invalidOutput.reason(),
                    true
            );
            log.warn("Invalid model output exhausted: retry={}/{}, reason={}, raw={}",
                    retryTimes, MAX_TOOL_RETRY_TIMES, invalidOutput.reason(), invalidOutput.rawOutput());
            return;
        }

        String retryPrompt = """
                上一次模型输出无法被 Agent 解析，这是第 %d/%d 次格式修正重试。
                - 错误原因：%s
                - 修正建议：%s
                请严格输出一种结果：
                1. 如果需要工具，使用系统提供的 tool-calling 协议调用工具，不要把工具调用打印成普通 JSON 文本。
                2. 如果不需要工具，直接输出最终回答文本。
                """.formatted(
                retryTimes,
                MAX_TOOL_RETRY_TIMES,
                invalidOutput.reason(),
                StringUtils.hasText(invalidOutput.llmAdvice()) ? invalidOutput.llmAdvice() : "修正输出格式后重试。"
        );
        this.chatMemory.add(this.chatSessionId, new SystemMessage(retryPrompt));
        this.modelOutputRetryRequested = true;
        sendAgentStatus(
                SseMessage.Type.AI_THINKING,
                "模型输出格式需要修正，正在重试：" + invalidOutput.reason(),
                false
        );
        log.info("Invalid model output is retryable: retry={}/{}, reason={}",
                retryTimes, MAX_TOOL_RETRY_TIMES, invalidOutput.reason());
    }

    private ToolResultSnapshot parseToolResult(ToolResponseMessage.ToolResponse response) {
        try {
            JsonNode root = objectMapper.readTree(response.responseData());
            if (!root.has("success")) {
                return null;
            }
            boolean success = root.path("success").asBoolean(false);
            boolean retryable = root.path("retryable").asBoolean(false);
            String errorMessage = root.path("errorMessage").asText("");
            String llmAdvice = root.path("llmAdvice").asText("");
            return new ToolResultSnapshot(success, retryable, errorMessage, llmAdvice);
        } catch (Exception e) {
            log.debug("工具返回不是 ToolResult JSON, tool={}, response={}", response.name(), response.responseData());
            return null;
        }
    }

    private List<Message> sanitizeMessagesForModel(List<Message> messages) {
        List<Message> sanitized = ToolMessageSequenceSanitizer.sanitize(messages);
        if (sanitized.size() != messages.size()) {
            log.warn("Removed incomplete tool-call sequence before model call: before={}, after={}",
                    messages.size(), sanitized.size());
        }
        return sanitized;
    }

    private void appendRetryGuidance(ToolRetryDecision retryDecision) {
        String retryPrompt = """
                工具调用返回了可重试错误，这是第 %d/%d 次重试机会。
                - 工具名称：%s
                - 错误信息：%s
                - 修正建议：%s
                请不要重复完全相同的失败调用；如果仍缺少必要参数，先向用户澄清。
                """.formatted(
                retryDecision.retryTimes(),
                retryDecision.maxRetryTimes(),
                retryDecision.toolName(),
                retryDecision.errorMessage(),
                StringUtils.hasText(retryDecision.llmAdvice()) ? retryDecision.llmAdvice() : "请根据错误信息修正工具参数后再试。"
        );
        this.chatMemory.add(this.chatSessionId, new SystemMessage(retryPrompt));
    }

    private record ToolResultSnapshot(
            boolean success,
            boolean retryable,
            String errorMessage,
            String llmAdvice
    ) {
    }

    private record ToolRetryDecision(
            boolean retryableFailure,
            boolean retryExhausted,
            boolean nonRetryableFailure,
            String toolName,
            String errorMessage,
            String llmAdvice,
            int retryTimes,
            int maxRetryTimes,
            String message
    ) {
        static ToolRetryDecision none() {
            return new ToolRetryDecision(false, false, false, "", "", "", 0, MAX_TOOL_RETRY_TIMES, "");
        }

        static ToolRetryDecision retryable(String toolName, String errorMessage, String llmAdvice,
                                           int retryTimes, int maxRetryTimes) {
            return new ToolRetryDecision(
                    true,
                    false,
                    false,
                    toolName,
                    errorMessage,
                    llmAdvice,
                    retryTimes,
                    maxRetryTimes,
                    "tool=" + toolName + ", retry=" + retryTimes + "/" + maxRetryTimes + ", error=" + errorMessage
            );
        }

        static ToolRetryDecision exhausted(String toolName, String errorMessage, String llmAdvice,
                                           int retryTimes, int maxRetryTimes) {
            return new ToolRetryDecision(
                    true,
                    true,
                    false,
                    toolName,
                    errorMessage,
                    llmAdvice,
                    retryTimes,
                    maxRetryTimes,
                    "tool=" + toolName + ", retry exhausted=" + retryTimes + "/" + maxRetryTimes + ", error=" + errorMessage
            );
        }

        static ToolRetryDecision nonRetryable(String message) {
            return new ToolRetryDecision(false, false, true, "", "", "", 0, MAX_TOOL_RETRY_TIMES, message);
        }

        ToolRetryDecision merge(ToolRetryDecision other) {
            if (other.retryExhausted || other.nonRetryableFailure) {
                return other;
            }
            if (this.retryExhausted || this.nonRetryableFailure) {
                return this;
            }
            if (other.retryableFailure) {
                return other;
            }
            return this;
        }
    }

    @Override
    public String toString() {
        return "JChatMind {" +
                "name = " + name + ",\n" +
                "description = " + description + ",\n" +
                "agentId = " + agentId + ",\n" +
                "systemPrompt = " + systemPrompt + "}";
    }
}
