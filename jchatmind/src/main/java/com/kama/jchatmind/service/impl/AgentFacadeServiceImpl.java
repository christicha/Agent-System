package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.service.SkillService;
import com.kama.jchatmind.agent.tools.Tool;
import com.kama.jchatmind.config.ChatModelConfigLoader;
import com.kama.jchatmind.config.ChatClientRegistry;
import com.kama.jchatmind.config.ChatModelProperties;
import com.kama.jchatmind.converter.AgentConverter;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.AgentMapper;
import com.kama.jchatmind.mapper.ChatSessionMapper;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.model.dto.AgentDTO;
import com.kama.jchatmind.model.entity.Agent;
import com.kama.jchatmind.model.entity.ChatSession;
import com.kama.jchatmind.model.entity.KnowledgeBase;
import com.kama.jchatmind.model.request.CreateAgentRequest;
import com.kama.jchatmind.model.request.UpdateAgentRequest;
import com.kama.jchatmind.model.response.CreateAgentResponse;
import com.kama.jchatmind.model.response.GetAgentsResponse;
import com.kama.jchatmind.model.vo.AgentVO;
import com.kama.jchatmind.service.AgentFacadeService;
import com.kama.jchatmind.agent.context.ConversationContextCache;
import com.kama.jchatmind.service.ToolFacadeService;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@AllArgsConstructor
public class AgentFacadeServiceImpl implements AgentFacadeService {

    private final AgentMapper agentMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final AgentConverter agentConverter;
    private final ChatClientRegistry chatClientRegistry;
    private final ChatModelConfigLoader chatModelConfigLoader;
    private final ToolFacadeService toolFacadeService;
    private final SkillService skillService;
    private final CurrentUser currentUser;
    private final ConversationContextCache conversationContextCache;

    @Override
    public GetAgentsResponse getAgents() {
        String userId = requireCurrentUserId();
        List<Agent> agents = agentMapper.selectAllByUserId(userId);
        List<AgentVO> result = new ArrayList<>();
        for (Agent agent : agents) {
            try {
                result.add(agentConverter.toVO(agent));
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return GetAgentsResponse.builder()
                .agents(result.toArray(new AgentVO[0]))
                .build();
    }

    @Override
    public CreateAgentResponse createAgent(CreateAgentRequest request) {
        try {
            String userId = requireCurrentUserId();
            AgentDTO agentDTO = agentConverter.toDTO(request);
            validateModel(agentDTO.getModel());
            validateAllowedTools(agentDTO.getAllowedTools());
            validateAllowedKnowledgeBases(agentDTO.getAllowedKbs(), userId);
            validateAllowedSkills(agentDTO.getAllowedSkills(), userId);

            Agent agent = agentConverter.toEntity(agentDTO);
            agent.setId(UUID.randomUUID().toString());
            agent.setUserId(userId);

            LocalDateTime now = LocalDateTime.now();
            agent.setCreatedAt(now);
            agent.setUpdatedAt(now);

            int result = agentMapper.insert(agent);
            if (result <= 0) {
                throw new BizException("Failed to create agent");
            }
            if (agentMapper.selectById(agent.getId()) == null) {
                throw new BizException("Agent insert was not persisted: " + agent.getId());
            }

            return CreateAgentResponse.builder()
                    .agentId(agent.getId())
                    .build();
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize agent: " + e.getMessage());
        }
    }

    @Override
    public void deleteAgent(String agentId) {
        String userId = requireCurrentUserId();
        Agent agent = agentMapper.selectByIdAndUserId(agentId, userId);
        if (agent == null) {
            throw new BizException("Agent does not exist or is not accessible: " + agentId);
        }

        List<ChatSession> sessions = chatSessionMapper.selectByAgentIdAndUserId(agentId, userId);
        chatSessionMapper.deleteByAgentIdAndUserId(agentId, userId);
        for (ChatSession session : sessions) {
            conversationContextCache.evict(session.getId());
        }

        int result = agentMapper.deleteByIdAndUserId(agentId, userId);
        if (result <= 0) {
            throw new BizException("Failed to delete agent");
        }
    }

    @Override
    public void updateAgent(String agentId, UpdateAgentRequest request) {
        try {
            String userId = requireCurrentUserId();
            Agent existingAgent = agentMapper.selectByIdAndUserId(agentId, userId);
            if (existingAgent == null) {
                throw new BizException("Agent does not exist or is not accessible: " + agentId);
            }

            AgentDTO agentDTO = agentConverter.toDTO(existingAgent);
            agentConverter.updateDTOFromRequest(agentDTO, request);
            validateModel(agentDTO.getModel());
            validateAllowedTools(agentDTO.getAllowedTools());
            validateAllowedKnowledgeBases(agentDTO.getAllowedKbs(), userId);
            validateAllowedSkills(agentDTO.getAllowedSkills(), userId);

            Agent updatedAgent = agentConverter.toEntity(agentDTO);
            updatedAgent.setId(existingAgent.getId());
            updatedAgent.setUserId(existingAgent.getUserId());
            updatedAgent.setCreatedAt(existingAgent.getCreatedAt());
            updatedAgent.setUpdatedAt(LocalDateTime.now());

            int result = agentMapper.updateByIdAndUserId(updatedAgent, userId);
            if (result <= 0) {
                throw new BizException("Failed to update agent");
            }
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize agent update: " + e.getMessage());
        }
    }

    private void validateModel(String model) {
        boolean existsInYaml = chatModelConfigLoader.loadFromApplicationYaml()
                .properties()
                .getModels()
                .stream()
                .map(ChatModelProperties.ModelConfig::getId)
                .anyMatch(model::equals);
        if (!existsInYaml) {
            throw new BizException("Model has been removed from configuration: " + model);
        }
        if (!chatClientRegistry.contains(model)) {
            throw new BizException("Model exists in configuration but is not loaded. Please reload model registry: " + model);
        }
    }

    private void validateAllowedTools(List<String> allowedTools) {
        if (allowedTools == null || allowedTools.isEmpty()) {
            return;
        }
        Set<String> optionalToolNames = toolFacadeService.getOptionalTools()
                .stream()
                .map(Tool::getName)
                .collect(java.util.stream.Collectors.toSet());
        Set<String> seenToolNames = new HashSet<>();
        for (String toolName : allowedTools) {
            if (toolName == null || toolName.isBlank()) {
                throw new BizException("Tool name cannot be empty");
            }
            if (!seenToolNames.add(toolName)) {
                throw new BizException("Duplicate tool in agent config: " + toolName);
            }
            if (!optionalToolNames.contains(toolName)) {
                throw new BizException("Tool does not exist or is not optional: " + toolName);
            }
        }
    }

    private void validateAllowedKnowledgeBases(List<String> allowedKbs, String userId) {
        if (allowedKbs == null || allowedKbs.isEmpty()) {
            return;
        }
        List<KnowledgeBase> knowledgeBases = knowledgeBaseMapper.selectByIdBatchAndUserId(allowedKbs, userId);
        Set<String> accessibleIds = new HashSet<>();
        for (KnowledgeBase knowledgeBase : knowledgeBases) {
            accessibleIds.add(knowledgeBase.getId());
        }
        for (String kbId : allowedKbs) {
            if (!accessibleIds.contains(kbId)) {
                throw new BizException("Knowledge base does not exist or is not accessible: " + kbId);
            }
        }
    }

    private void validateAllowedSkills(List<String> allowedSkills, String userId) {
        if (allowedSkills == null || allowedSkills.isEmpty()) {
            return;
        }
        Set<String> seenSkillIds = new HashSet<>();
        for (String skillId : allowedSkills) {
            if (skillId == null || skillId.isBlank()) {
                throw new BizException("Skill id cannot be empty");
            }
            if (!seenSkillIds.add(skillId)) {
                throw new BizException("Duplicate skill in agent config: " + skillId);
            }
        }
        List<Skill> skills = skillService.findSkillsForAgent(allowedSkills, userId);
        Set<String> accessibleIds = new HashSet<>();
        for (Skill skill : skills) {
            accessibleIds.add(skill.getId());
        }
        for (String skillId : allowedSkills) {
            if (!accessibleIds.contains(skillId)) {
                throw new BizException("Skill does not exist or is not accessible: " + skillId);
            }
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
