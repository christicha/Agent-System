package com.kama.jchatmind.model.vo;

import com.kama.jchatmind.model.dto.ChatMessageDTO;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class ChatMessageVO {
    private String id;
    private String sessionId;
    private ChatMessageDTO.RoleType role;
    private String content;
    private ChatMessageDTO.MetaData metadata;
    private String turnId;
    private ChatMessageDTO.MessageType messageType;
    private Boolean includeInContext;
    private LocalDateTime createdAt;
}
