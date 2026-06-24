package com.kama.jchatmind.controller;

import com.kama.jchatmind.auth.CurrentUser;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.model.common.ApiResponse;
import com.kama.jchatmind.model.request.EmailCodeLoginRequest;
import com.kama.jchatmind.model.request.LoginRequest;
import com.kama.jchatmind.model.request.RegisterRequest;
import com.kama.jchatmind.model.request.SendEmailVerificationCodeRequest;
import com.kama.jchatmind.model.response.AuthResponse;
import com.kama.jchatmind.model.response.SendEmailVerificationCodeResponse;
import com.kama.jchatmind.service.AuthService;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping({"/api/auth", "/api"})
@AllArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final CurrentUser currentUser;

    @PostMapping("/email-code")
    public ApiResponse<SendEmailVerificationCodeResponse> sendEmailCode(
            @RequestBody SendEmailVerificationCodeRequest request) {
        return sendRegisterEmailCode(request);
    }

    @PostMapping("/register/email-code")
    public ApiResponse<SendEmailVerificationCodeResponse> sendRegisterEmailCode(
            @RequestBody SendEmailVerificationCodeRequest request) {
        if (request == null) {
            throw new BizException("Email cannot be empty");
        }
        return ApiResponse.success(authService.sendRegisterEmailCode(request.getEmail()));
    }

    @PostMapping("/login/email-code")
    public ApiResponse<SendEmailVerificationCodeResponse> sendLoginEmailCode(
            @RequestBody SendEmailVerificationCodeRequest request) {
        if (request == null) {
            throw new BizException("Email cannot be empty");
        }
        return ApiResponse.success(authService.sendLoginEmailCode(request.getEmail()));
    }

    @PostMapping("/register")
    public ApiResponse<AuthResponse> register(@RequestBody RegisterRequest request) {
        return ApiResponse.success(authService.register(request));
    }

    @PostMapping("/login")
    public ApiResponse<AuthResponse> login(@RequestBody LoginRequest request) {
        return ApiResponse.success(authService.login(request));
    }

    @PostMapping("/login/email-code/verify")
    public ApiResponse<AuthResponse> loginWithEmailCode(@RequestBody EmailCodeLoginRequest request) {
        if (request == null) {
            throw new BizException("Login request cannot be empty");
        }
        return ApiResponse.success(authService.loginWithEmailCode(request.getEmail(), request.getVerificationCode()));
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, String>> me() {
        return ApiResponse.success(Map.of(
                "userId", currentUser.getUserId(),
                "email", currentUser.getEmail() == null ? "" : currentUser.getEmail()
        ));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestHeader("Authorization") String authorization) {
        authService.logout(extractBearerToken(authorization));
        return ApiResponse.success();
    }

    private String extractBearerToken(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new BizException("Missing Authorization bearer token");
        }
        String token = authorization.substring("Bearer ".length()).trim();
        if (token.isEmpty()) {
            throw new BizException("JWT cannot be empty");
        }
        return token;
    }
}
