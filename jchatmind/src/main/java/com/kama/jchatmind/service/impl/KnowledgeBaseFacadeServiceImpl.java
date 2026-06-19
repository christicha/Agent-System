package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.converter.KnowledgeBaseConverter;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.KnowledgeBaseMapper;
import com.kama.jchatmind.model.dto.KnowledgeBaseDTO;
import com.kama.jchatmind.model.entity.KnowledgeBase;
import com.kama.jchatmind.model.request.CreateKnowledgeBaseRequest;
import com.kama.jchatmind.model.request.UpdateKnowledgeBaseRequest;
import com.kama.jchatmind.model.response.CreateKnowledgeBaseResponse;
import com.kama.jchatmind.model.response.GetKnowledgeBasesResponse;
import com.kama.jchatmind.model.vo.KnowledgeBaseVO;
import com.kama.jchatmind.service.KnowledgeBaseFacadeService;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@AllArgsConstructor
public class KnowledgeBaseFacadeServiceImpl implements KnowledgeBaseFacadeService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KnowledgeBaseConverter knowledgeBaseConverter;
    private final CurrentUser currentUser;

    @Override
    public GetKnowledgeBasesResponse getKnowledgeBases() {
        List<KnowledgeBase> knowledgeBases = knowledgeBaseMapper.selectAllByUserId(requireCurrentUserId());
        List<KnowledgeBaseVO> result = new ArrayList<>();
        for (KnowledgeBase knowledgeBase : knowledgeBases) {
            try {
                result.add(knowledgeBaseConverter.toVO(knowledgeBase));
            } catch (JsonProcessingException e) {
                throw new RuntimeException(e);
            }
        }
        return GetKnowledgeBasesResponse.builder()
                .knowledgeBases(result.toArray(new KnowledgeBaseVO[0]))
                .build();
    }

    @Override
    public CreateKnowledgeBaseResponse createKnowledgeBase(CreateKnowledgeBaseRequest request) {
        try {
            KnowledgeBaseDTO knowledgeBaseDTO = knowledgeBaseConverter.toDTO(request);
            KnowledgeBase knowledgeBase = knowledgeBaseConverter.toEntity(knowledgeBaseDTO);
            knowledgeBase.setUserId(requireCurrentUserId());

            LocalDateTime now = LocalDateTime.now();
            knowledgeBase.setCreatedAt(now);
            knowledgeBase.setUpdatedAt(now);

            int result = knowledgeBaseMapper.insert(knowledgeBase);
            if (result <= 0) {
                throw new BizException("Failed to create knowledge base");
            }

            return CreateKnowledgeBaseResponse.builder()
                    .knowledgeBaseId(knowledgeBase.getId())
                    .build();
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize knowledge base: " + e.getMessage());
        }
    }

    @Override
    public void deleteKnowledgeBase(String knowledgeBaseId) {
        String userId = requireCurrentUserId();
        KnowledgeBase knowledgeBase = knowledgeBaseMapper.selectByIdAndUserId(knowledgeBaseId, userId);
        if (knowledgeBase == null) {
            throw new BizException("Knowledge base does not exist or is not accessible: " + knowledgeBaseId);
        }

        int result = knowledgeBaseMapper.deleteByIdAndUserId(knowledgeBaseId, userId);
        if (result <= 0) {
            throw new BizException("Failed to delete knowledge base");
        }
    }

    @Override
    public void updateKnowledgeBase(String knowledgeBaseId, UpdateKnowledgeBaseRequest request) {
        try {
            String userId = requireCurrentUserId();
            KnowledgeBase existingKnowledgeBase = knowledgeBaseMapper.selectByIdAndUserId(knowledgeBaseId, userId);
            if (existingKnowledgeBase == null) {
                throw new BizException("Knowledge base does not exist or is not accessible: " + knowledgeBaseId);
            }

            KnowledgeBaseDTO knowledgeBaseDTO = knowledgeBaseConverter.toDTO(existingKnowledgeBase);
            knowledgeBaseConverter.updateDTOFromRequest(knowledgeBaseDTO, request);
            KnowledgeBase updatedKnowledgeBase = knowledgeBaseConverter.toEntity(knowledgeBaseDTO);

            updatedKnowledgeBase.setId(existingKnowledgeBase.getId());
            updatedKnowledgeBase.setUserId(existingKnowledgeBase.getUserId());
            updatedKnowledgeBase.setCreatedAt(existingKnowledgeBase.getCreatedAt());
            updatedKnowledgeBase.setUpdatedAt(LocalDateTime.now());

            int result = knowledgeBaseMapper.updateByIdAndUserId(updatedKnowledgeBase, userId);
            if (result <= 0) {
                throw new BizException("Failed to update knowledge base");
            }
        } catch (JsonProcessingException e) {
            throw new BizException("Failed to serialize knowledge base update: " + e.getMessage());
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
