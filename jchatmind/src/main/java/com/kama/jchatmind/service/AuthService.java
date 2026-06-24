package com.kama.jchatmind.service;

import com.kama.jchatmind.model.request.LoginRequest;
import com.kama.jchatmind.model.request.RegisterRequest;
import com.kama.jchatmind.model.response.AuthResponse;
import com.kama.jchatmind.model.response.SendEmailVerificationCodeResponse;

public interface AuthService {
    SendEmailVerificationCodeResponse sendRegisterEmailCode(String email);

    SendEmailVerificationCodeResponse sendLoginEmailCode(String email);

    AuthResponse register(RegisterRequest request);

    AuthResponse login(LoginRequest request);

    AuthResponse loginWithEmailCode(String email, String verificationCode);

    void logout(String token);
}
