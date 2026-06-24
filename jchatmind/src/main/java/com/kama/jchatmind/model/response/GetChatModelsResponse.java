package com.kama.jchatmind.model.response;

import com.kama.jchatmind.model.vo.ChatModelVO;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class GetChatModelsResponse {
    private ChatModelVO[] models;
    private String configSource;
}
