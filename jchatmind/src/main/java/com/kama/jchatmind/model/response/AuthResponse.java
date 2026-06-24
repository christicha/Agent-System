package com.kama.jchatmind.model.response;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class AuthResponse {
    private String userId;

    private String email;

    private String token;
}
