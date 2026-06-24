package com.kama.jchatmind.controller;

import com.kama.jchatmind.config.ChatClientRegistry;
import com.kama.jchatmind.config.ChatModelConfigLoader;
import com.kama.jchatmind.model.common.ApiResponse;
import com.kama.jchatmind.model.response.GetChatModelsResponse;
import com.kama.jchatmind.model.vo.ChatModelVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatModelController {

    private final ChatClientRegistry chatClientRegistry;
    private final ChatModelConfigLoader chatModelConfigLoader;
    private volatile String lastConfigSource;

    @GetMapping("/models")
    public ApiResponse<GetChatModelsResponse> getModels() {
        return ApiResponse.success(buildModelsResponse());
    }

    @PostMapping("/models/reload")
    public ApiResponse<GetChatModelsResponse> reloadModels() {
        try {
            ChatModelConfigLoader.LoadedChatModelConfig properties = chatModelConfigLoader.loadFromApplicationYaml();
            chatClientRegistry.reload(properties.properties().getModels());
            lastConfigSource = properties.source();
            return ApiResponse.success(buildModelsResponse(), "模型注册表已刷新");
        } catch (RuntimeException e) {
            return ApiResponse.error("模型注册表刷新失败: " + e.getMessage());
        }
    }

    private GetChatModelsResponse buildModelsResponse() {
        return GetChatModelsResponse.builder()
                .models(chatClientRegistry.listModels().toArray(new ChatModelVO[0]))
                .configSource(lastConfigSource)
                .build();
    }
}
