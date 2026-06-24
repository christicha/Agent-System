package com.kama.jchatmind.auth;

import lombok.Data;

@Data
public class EmailVerificationTask {
    private String uuid;

    private String email;

    private String code;

    private long createdAt;

    private long processingAt;

    private int retryTimes;
}
