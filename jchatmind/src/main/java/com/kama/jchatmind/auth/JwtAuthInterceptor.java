package com.kama.jchatmind.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.model.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

@Component
public class JwtAuthInterceptor implements HandlerInterceptor {
    private final JwtService jwtService;
    private final JwtBlacklistService jwtBlacklistService;
    private final CurrentUser currentUser;
    private final ObjectMapper objectMapper;

    public JwtAuthInterceptor(JwtService jwtService,
                              JwtBlacklistService jwtBlacklistService,
                              CurrentUser currentUser,
                              ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.jwtBlacklistService = jwtBlacklistService;
        this.currentUser = currentUser;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            writeUnauthorized(response, "Missing Authorization bearer token");
            return false;
        }
        try {
            String token = authorization.substring("Bearer ".length()).trim();
            JwtService.JwtClaims claims = jwtService.verify(token);
            if (jwtBlacklistService.isBlacklisted(token)) {
                writeUnauthorized(response, "JWT has been logged out");
                return false;
            }
            currentUser.setUserId(claims.userId());
            currentUser.setEmail(claims.email());
            request.setAttribute("userId", claims.userId());
            request.setAttribute("email", claims.email());
            return true;
        } catch (IllegalArgumentException e) {
            writeUnauthorized(response, e.getMessage());
            return false;
        }
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(message)));
    }
}
