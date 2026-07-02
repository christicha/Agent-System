package com.kama.jchatmind.controller;

import com.kama.jchatmind.model.common.ApiResponse;
import com.kama.jchatmind.service.ChatRunControlFacadeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ChatRunControlController {

    private final ChatRunControlFacadeService chatRunControlFacadeService;

    @PostMapping("/chat-sessions/{chatSessionId}/cancel")
    public ApiResponse<Void> cancel(@PathVariable String chatSessionId) {
        chatRunControlFacadeService.cancel(chatSessionId);
        return ApiResponse.success();
    }
}
