package com.kama.jchatmind.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.agent.context.ConversationContextBuilder;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.service.SkillService;
import com.kama.jchatmind.service.SkillRouterService;
import com.kama.jchatmind.service.SkillScriptRuntimeService;
import com.kama.jchatmind.agent.tools.ScopedKnowledgeTool;
import com.kama.jchatmind.agent.tools.Tool;
import com.kama.jchatmind.config.ChatClientRegistry;
import com.kama.jchatmind.converter.AgentConverter;
import com.kama.jchatmind.converter.ChatMessageConverter;
import com.kama.jchatmind.converter.KnowledgeBaseConverter;
import com.kama.jchatmind.mapper.AgentMapper;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.model.dto.AgentDTO;
import com.kama.jchatmind.model.dto.KnowledgeBaseDTO;
import com.kama.jchatmind.model.entity.Agent;
import com.kama.jchatmind.model.entity.KnowledgeBase;
import com.kama.jchatmind.service.AgentRunControlService;
import com.kama.jchatmind.service.ChatMessageFacadeService;
import com.kama.jchatmind.service.RagService;
import com.kama.jchatmind.service.SseService;
import com.kama.jchatmind.service.ToolFacadeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.aop.support.AopUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class JChatMindFactory {

    private static final Logger log = LoggerFactory.getLogger(JChatMindFactory.class);
    private final ChatClientRegistry chatClientRegistry;
    private final SseService sseService;
    private final AgentMapper agentMapper;
    private final AgentConverter agentConverter;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeBaseConverter knowledgeBaseConverter;
    private final ToolFacadeService toolFacadeService;
    private final ChatMessageFacadeService chatMessageFacadeService;
    private final ChatMessageConverter chatMessageConverter;
    private final RagService ragService;
    private final ConversationContextBuilder conversationContextBuilder;
    private final SkillService skillService;
    private final SkillRouterService skillRouterService;
    private final SkillScriptRuntimeService skillScriptRuntimeService;
    private final AgentRunControlService agentRunControlService;

    // 运行时 Agent 配置
    public JChatMindFactory(
            ChatClientRegistry chatClientRegistry,
            SseService sseService,
            AgentMapper agentMapper,
            AgentConverter agentConverter,
            KnowledgeBaseMapper knowledgeBaseMapper,
            KnowledgeBaseConverter knowledgeBaseConverter,
            ToolFacadeService toolFacadeService,
            ChatMessageFacadeService chatMessageFacadeService,
            ChatMessageConverter chatMessageConverter,
            RagService ragService,
            ConversationContextBuilder conversationContextBuilder,
            SkillService skillService,
            SkillRouterService skillRouterService,
            SkillScriptRuntimeService skillScriptRuntimeService,
            AgentRunControlService agentRunControlService
    ) {
        this.chatClientRegistry = chatClientRegistry;
        this.sseService = sseService;
        this.agentMapper = agentMapper;
        this.agentConverter = agentConverter;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.knowledgeBaseConverter = knowledgeBaseConverter;
        this.toolFacadeService = toolFacadeService;
        this.chatMessageFacadeService = chatMessageFacadeService;
        this.chatMessageConverter = chatMessageConverter;
        this.ragService = ragService;
        this.conversationContextBuilder = conversationContextBuilder;
        this.skillService = skillService;
        this.skillRouterService = skillRouterService;
        this.skillScriptRuntimeService = skillScriptRuntimeService;
        this.agentRunControlService = agentRunControlService;
    }

    private Agent loadAgent(String agentId) {
        return agentMapper.selectById(agentId);
    }

    /**
     * 将数据库中存储的记忆恢复成 List<Message> 结构
     */
    private List<Message> loadMemory(AgentDTO agentConfig, String chatSessionId, String currentUserInput) {
        int messageLength = agentConfig.getChatOptions().getMessageLength();
        List<Message> memory = conversationContextBuilder.build(chatSessionId, messageLength);
        if (StringUtils.hasText(currentUserInput) && !endsWithUserInput(memory, currentUserInput)) {
            memory.add(new UserMessage(currentUserInput));
        }
        return memory;
    }

    private boolean endsWithUserInput(List<Message> memory, String currentUserInput) {
        if (memory.isEmpty()) {
            return false;
        }
        Message lastMessage = memory.get(memory.size() - 1);
        return lastMessage instanceof UserMessage userMessage
                && currentUserInput.equals(userMessage.getText());
    }

    private AgentDTO toAgentConfig(Agent agent) {
        try {
            return agentConverter.toDTO(agent);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("解析 Agent 配置失败", e);
        }
    }

    private List<KnowledgeBaseDTO> resolveRuntimeKnowledgeBases(AgentDTO agentConfig, String userId) {
        List<String> allowedKbIds = agentConfig.getAllowedKbs();
        if (allowedKbIds == null || allowedKbIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<KnowledgeBase> knowledgeBases = knowledgeBaseMapper.selectByIdBatchAndUserId(allowedKbIds, userId);
        if (knowledgeBases.isEmpty()) {
            return Collections.emptyList();
        }
        List<KnowledgeBaseDTO> kbDTOs = new ArrayList<>();
        try {
            for (KnowledgeBase knowledgeBase : knowledgeBases) {
                KnowledgeBaseDTO kbDTO = knowledgeBaseConverter.toDTO(knowledgeBase);
                kbDTOs.add(kbDTO);
            }
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
        return kbDTOs;
    }

    private List<KnowledgeBaseDTO> resolveSkillKnowledgeBases(List<Skill> skills) {
        if (skills == null || skills.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> kbIds = skills.stream()
                .map(Skill::getKbId)
                .filter(Objects::nonNull)
                .toList();
        if (kbIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<KnowledgeBase> knowledgeBases = knowledgeBaseMapper.selectByIdBatch(kbIds);
        List<KnowledgeBaseDTO> kbDTOs = new ArrayList<>();
        try {
            for (KnowledgeBase knowledgeBase : knowledgeBases) {
                kbDTOs.add(knowledgeBaseConverter.toDTO(knowledgeBase));
            }
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
        return kbDTOs;
    }

    private List<Tool> resolveRuntimeTools(AgentDTO agentConfig, List<String> runtimeKbIds) {
        // 固定工具（系统强制）
        List<Tool> runtimeTools = toolFacadeService.getFixedTools()
                .stream()
                .filter(tool -> !"KnowledgeTool".equals(tool.getName()))
                .collect(Collectors.toCollection(ArrayList::new));
        runtimeTools.add(new ScopedKnowledgeTool(ragService, runtimeKbIds));

        // 可选工具（按 Agent 配置）
        List<String> allowedToolNames = agentConfig.getAllowedTools();
        if (allowedToolNames == null || allowedToolNames.isEmpty()) {
            return runtimeTools;
        }

        Map<String, Tool> optionalToolMap = toolFacadeService.getOptionalTools()
                .stream()
                .collect(Collectors.toMap(Tool::getName, Function.identity()));

        for (String toolName : allowedToolNames) {
            Tool tool = optionalToolMap.get(toolName);
            if (tool != null) {
                runtimeTools.add(tool);
            }
        }
        return runtimeTools;
    }

    private List<ToolCallback> buildToolCallbacks(List<Tool> runtimeTools) {
        List<ToolCallback> callbacks = new ArrayList<>();
        for (Tool tool : runtimeTools) {
            Object target = resolveToolTarget(tool);
            ToolCallback[] toolCallbacks = MethodToolCallbackProvider.builder()
                    .toolObjects(target)
                    .build()
                    .getToolCallbacks();
            callbacks.addAll(Arrays.asList(toolCallbacks));
        }
        return callbacks;
    }

    private Object resolveToolTarget(Tool tool) {
        try {
            return AopUtils.isAopProxy(tool)
                    ? AopUtils.getTargetClass(tool)
                    : tool;
        } catch (Exception e) {
            throw new IllegalStateException(
                    "解析工具目标对象失败: " + tool.getName(), e);
        }
    }

    private JChatMind buildAgentRuntime(
            Agent agent,
            AgentDTO agentConfig,
            List<Message> memory,
            List<KnowledgeBaseDTO> knowledgeBases,
            List<Skill> skills,
            String skillRuntimePrompt,
            List<ToolCallback> toolCallbacks,
            String chatSessionId,
            String turnId
    ) {
        ChatClient chatClient = chatClientRegistry.get(agent.getModel());
        if (Objects.isNull(chatClient)) {
            throw new IllegalStateException("未找到对应的 ChatClient: " + agent.getModel());
        }
        return new JChatMind(
                agent.getId(),
                agent.getName(),
                agent.getDescription(),
                agent.getSystemPrompt(),
                chatClient,
                agentConfig.getChatOptions().getMessageLength(),
                agentConfig.getChatOptions(),
                memory,
                toolCallbacks,
                knowledgeBases,
                skills,
                skillRuntimePrompt,
                chatSessionId,
                turnId,
                sseService,
                chatMessageFacadeService,
                chatMessageConverter,
                agentRunControlService
        );
    }

    /**
     * 创建一个 JChatMind 实例
     */
    public JChatMind create(String agentId, String chatSessionId, String currentUserInput, String turnId) {
        Agent agent = loadAgent(agentId);
        AgentDTO agentConfig = toAgentConfig(agent);
        List<Message> memory = loadMemory(agentConfig, chatSessionId, currentUserInput);

        // 解析 agent 的支持的知识库
        List<KnowledgeBaseDTO> knowledgeBases = resolveRuntimeKnowledgeBases(agentConfig, agent.getUserId());
        List<Skill> allowedSkills = skillService.findSkillsForAgent(agentConfig.getAllowedSkills(), agent.getUserId());
        List<Skill> skills = skillRouterService.route(currentUserInput, allowedSkills);
        log.info("Agent skill routing: agentId={}, sessionId={}, allowedSkills={}, activatedSkills={}",
                agentId,
                chatSessionId,
                formatSkillNames(allowedSkills),
                formatSkillNames(skills));
        knowledgeBases = new ArrayList<>(knowledgeBases);
        knowledgeBases.addAll(resolveSkillKnowledgeBases(skills));
        List<String> runtimeKbIds = knowledgeBases.stream()
                .map(KnowledgeBaseDTO::getId)
                .filter(Objects::nonNull)
                .toList();
        log.info("Agent runtime knowledge bases: agentId={}, sessionId={}, kbIds={}",
                agentId,
                chatSessionId,
                runtimeKbIds);
        // 解析 agent 支持的工具调用
        List<Tool> runtimeTools = resolveRuntimeTools(agentConfig, runtimeKbIds);
        // 将工具调用转换成 ToolCallback 的形式
        List<ToolCallback> toolCallbacks = buildToolCallbacks(runtimeTools);
        List<ToolCallback> skillToolCallbacks = skillScriptRuntimeService.buildToolCallbacks(skills);
        toolCallbacks.addAll(skillToolCallbacks);
        String skillRuntimePrompt = skillScriptRuntimeService.describeSkillRuntime(
                skillScriptRuntimeService.findScriptsForSkills(skills),
                skillScriptRuntimeService.findAssetsForSkills(skills)
        );
        log.info("Agent skill runtime tools: agentId={}, sessionId={}, count={}",
                agentId,
                chatSessionId,
                skillToolCallbacks.size());
        log.info("Agent runtime tool callbacks: agentId={}, sessionId={}, tools={}",
                agentId,
                chatSessionId,
                formatToolCallbackNames(toolCallbacks));

        return buildAgentRuntime(
                agent,
                agentConfig,
                memory,
                knowledgeBases,
                skills,
                skillRuntimePrompt,
                toolCallbacks,
                chatSessionId,
                turnId
        );
    }

    private String formatSkillNames(List<Skill> skills) {
        if (skills == null || skills.isEmpty()) {
            return "[]";
        }
        return skills.stream()
                .map(skill -> skill.getName() + "(" + skill.getId() + ")")
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private String formatToolCallbackNames(List<ToolCallback> callbacks) {
        if (callbacks == null || callbacks.isEmpty()) {
            return "[]";
        }
        return callbacks.stream()
                .map(callback -> callback.getToolDefinition().name())
                .collect(Collectors.joining(", ", "[", "]"));
    }
}
