package com.kama.jchatmind.service;

import java.util.concurrent.CompletableFuture;

public interface EmailService {
    CompletableFuture<Boolean> sendEmailAsync(String to, String subject, String content);
}
