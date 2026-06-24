package com.kama.jchatmind.model.request;

import lombok.Data;

@Data
public class SendEmailVerificationCodeRequest {
    private String email;
}
