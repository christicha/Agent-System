package com.kama.jchatmind.model.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class SendEmailVerificationCodeResponse {
    private String taskId;

    private String email;
}
