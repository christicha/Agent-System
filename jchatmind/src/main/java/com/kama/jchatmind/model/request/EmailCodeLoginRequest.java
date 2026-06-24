package com.kama.jchatmind.model.request;

import lombok.Data;

@Data
public class EmailCodeLoginRequest {
    private String email;

    private String verificationCode;
}
