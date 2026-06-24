package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.auth.JwtBlacklistService;
import com.kama.jchatmind.auth.JwtService;
import com.kama.jchatmind.auth.PasswordHasher;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.mapper.UserMapper;
import com.kama.jchatmind.model.entity.User;
import com.kama.jchatmind.model.request.LoginRequest;
import com.kama.jchatmind.model.request.RegisterRequest;
import com.kama.jchatmind.model.response.AuthResponse;
import com.kama.jchatmind.model.response.SendEmailVerificationCodeResponse;
import com.kama.jchatmind.service.AuthService;
import com.kama.jchatmind.service.EmailVerificationQueueService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class AuthServiceImpl implements AuthService {
    private final UserMapper userMapper;
    private final PasswordHasher passwordHasher;
    private final JwtService jwtService;
    private final JwtBlacklistService jwtBlacklistService;
    private final EmailVerificationQueueService emailVerificationQueueService;

    public AuthServiceImpl(UserMapper userMapper,
                           PasswordHasher passwordHasher,
                           JwtService jwtService,
                           JwtBlacklistService jwtBlacklistService,
                           EmailVerificationQueueService emailVerificationQueueService) {
        this.userMapper = userMapper;
        this.passwordHasher = passwordHasher;
        this.jwtService = jwtService;
        this.jwtBlacklistService = jwtBlacklistService;
        this.emailVerificationQueueService = emailVerificationQueueService;
    }

    @Override
    public SendEmailVerificationCodeResponse sendRegisterEmailCode(String email) {
        String normalizedEmail = normalizeEmail(email);
        if (userMapper.selectByEmail(normalizedEmail) != null) {
            throw new BizException("Email is already registered");
        }
        String taskId = emailVerificationQueueService.enqueueVerificationCode(normalizedEmail);
        return new SendEmailVerificationCodeResponse(taskId, normalizedEmail);
    }

    @Override
    public SendEmailVerificationCodeResponse sendLoginEmailCode(String email) {
        String normalizedEmail = normalizeEmail(email);
        if (userMapper.selectByEmail(normalizedEmail) == null) {
            throw new BizException("Email is not registered");
        }
        String taskId = emailVerificationQueueService.enqueueVerificationCode(normalizedEmail);
        return new SendEmailVerificationCodeResponse(taskId, normalizedEmail);
    }

    @Override
    public AuthResponse register(RegisterRequest request) {
        if (request == null) {
            throw new BizException("Register request cannot be empty");
        }
        String email = normalizeEmail(request.getEmail());
        validatePassword(request.getPassword());
        if (userMapper.selectByEmail(email) != null) {
            throw new BizException("Email is already registered");
        }
        if (!emailVerificationQueueService.verifyCode(email, request.getVerificationCode())) {
            throw new BizException("Email verification code is invalid or expired");
        }

        LocalDateTime now = LocalDateTime.now();
        User user = User.builder()
                .id(UUID.randomUUID().toString())
                .email(email)
                .passwordHash(passwordHasher.hash(request.getPassword()))
                .createdAt(now)
                .updatedAt(now)
                .build();
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BizException("Email is already registered");
        }
        return toAuthResponse(user);
    }

    @Override
    public AuthResponse login(LoginRequest request) {
        if (request == null) {
            throw new BizException("Login request cannot be empty");
        }
        String email = normalizeEmail(request.getEmail());
        User user = userMapper.selectByEmail(email);
        if (user == null || !passwordHasher.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BizException("Email or password is incorrect");
        }
        return toAuthResponse(user);
    }

    @Override
    public AuthResponse loginWithEmailCode(String email, String verificationCode) {
        String normalizedEmail = normalizeEmail(email);
        User user = userMapper.selectByEmail(normalizedEmail);
        if (user == null) {
            throw new BizException("Email is not registered");
        }
        if (!emailVerificationQueueService.verifyCode(normalizedEmail, verificationCode)) {
            throw new BizException("Email verification code is invalid or expired");
        }
        return toAuthResponse(user);
    }

    @Override
    public void logout(String token) {
        JwtService.JwtClaims claims = jwtService.verify(token);
        jwtBlacklistService.blacklist(token, claims.expiresAtEpochSecond());
    }

    private AuthResponse toAuthResponse(User user) {
        return new AuthResponse(user.getId(), user.getEmail(), jwtService.createToken(user.getId(), user.getEmail()));
    }

    private String normalizeEmail(String email) {
        if (!StringUtils.hasText(email) || !email.contains("@")) {
            throw new BizException("Email format is invalid");
        }
        return email.trim().toLowerCase();
    }

    private void validatePassword(String password) {
        if (!StringUtils.hasText(password) || password.length() < 8) {
            throw new BizException("Password length must be at least 8 characters");
        }
    }
}
