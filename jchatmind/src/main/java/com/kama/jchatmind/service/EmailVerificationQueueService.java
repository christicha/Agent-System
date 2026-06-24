package com.kama.jchatmind.service;

public interface EmailVerificationQueueService {
    String enqueueVerificationCode(String email);

    boolean verifyCode(String email, String code);
}
