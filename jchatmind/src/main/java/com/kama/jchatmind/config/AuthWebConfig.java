package com.kama.jchatmind.config;

import com.kama.jchatmind.auth.JwtAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AuthWebConfig implements WebMvcConfigurer {
    private final JwtAuthInterceptor jwtAuthInterceptor;

    public AuthWebConfig(JwtAuthInterceptor jwtAuthInterceptor) {
        this.jwtAuthInterceptor = jwtAuthInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtAuthInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/register",
                        "/api/auth/email-code",
                        "/api/auth/register/email-code",
                        "/api/auth/login/email-code",
                        "/api/auth/login/email-code/verify",
                        "/api/email-code",
                        "/api/login",
                        "/api/login/email-code",
                        "/api/login/email-code/verify",
                        "/api/register",
                        "/api/register/email-code"
                );
    }
}
