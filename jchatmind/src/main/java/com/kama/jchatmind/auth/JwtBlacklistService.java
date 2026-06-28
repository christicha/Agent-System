package com.kama.jchatmind.auth;

public interface JwtBlacklistService {

    void blacklist(String token, long expiresAtEpochSecond);

    boolean isBlacklisted(String token);
}
