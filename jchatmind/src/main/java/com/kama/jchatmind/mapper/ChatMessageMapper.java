package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.ChatMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * @author charon
 * @description 针对表【chat_message】的数据库操作Mapper
 * @createDate 2025-12-02 15:40:13
 * @Entity com.kama.jchatmind.model.entity.ChatMessage
 */
@Mapper
public interface ChatMessageMapper {
    int insert(ChatMessage chatMessage);

    ChatMessage selectById(String id);

    ChatMessage selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<ChatMessage> selectBySessionId(String sessionId);

    List<ChatMessage> selectBySessionIdAndUserId(@Param("sessionId") String sessionId, @Param("userId") String userId);

    List<ChatMessage> selectBySessionIdRecently(@Param("sessionId") String sessionId, @Param("limit") int limit);

    List<ChatMessage> selectContextBySessionIdRecently(
            @Param("sessionId") String sessionId,
            @Param("limit") int limit
    );

    ChatMessage selectByTurnIdAndMessageType(
            @Param("sessionId") String sessionId,
            @Param("turnId") String turnId,
            @Param("messageType") String messageType
    );

    List<ChatMessage> selectPageBySessionIdAndUserId(
            @Param("sessionId") String sessionId,
            @Param("userId") String userId,
            @Param("beforeCreatedAt") LocalDateTime beforeCreatedAt,
            @Param("beforeId") String beforeId,
            @Param("limit") int limit
    );

    int deleteById(String id);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    int updateById(ChatMessage chatMessage);

    int updateByIdAndUserId(@Param("chatMessage") ChatMessage chatMessage, @Param("userId") String userId);
}
