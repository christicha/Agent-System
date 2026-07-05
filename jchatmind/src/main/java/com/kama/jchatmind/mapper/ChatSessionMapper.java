package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.ChatSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @author charon
 * @description 针对表【chat_session】的数据库操作Mapper
 * @createDate 2025-12-02 14:52:46
 * @Entity com.kama.jchatmind.model.entity.ChatSession
 */
@Mapper
public interface ChatSessionMapper {
    int insert(ChatSession chatSession);

    ChatSession selectById(String id);

    ChatSession selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<ChatSession> selectAll();

    List<ChatSession> selectAllByUserId(@Param("userId") String userId);

    List<ChatSession> selectByAgentId(String agentId);

    List<ChatSession> selectByAgentIdAndUserId(@Param("agentId") String agentId, @Param("userId") String userId);

    int deleteById(String id);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    int deleteByAgentIdAndUserId(@Param("agentId") String agentId, @Param("userId") String userId);

    int updateById(ChatSession chatSession);

    int updateByIdAndUserId(@Param("chatSession") ChatSession chatSession, @Param("userId") String userId);
}
