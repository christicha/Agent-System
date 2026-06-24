package com.kama.jchatmind.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kama.jchatmind.auth.EmailVerificationTask;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.service.EmailService;
import com.kama.jchatmind.service.EmailVerificationQueueService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class RedisEmailVerificationQueueService implements EmailVerificationQueueService {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final EmailService emailService;

    @Value("${auth.email-code.pending-queue:jchatmind:auth:email-code:pending}")
    private String pendingQueue;

    @Value("${auth.email-code.processing-queue:jchatmind:auth:email-code:processing}")
    private String processingQueue;

    @Value("${auth.email-code.ttl-seconds:300}")
    private long codeTtlSeconds;

    @Value("${auth.email-code.processing-timeout-seconds:10}")
    private long processingTimeoutSeconds;

    @Value("${auth.email-code.lock-ttl-seconds:10}")
    private long lockTtlSeconds;

    public RedisEmailVerificationQueueService(StringRedisTemplate redisTemplate,
                                              ObjectMapper objectMapper,
                                              EmailService emailService) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.emailService = emailService;
    }

    @Override
    public String enqueueVerificationCode(String email) {
        if (!StringUtils.hasText(email) || !email.contains("@")) {
            throw new BizException("Email format is invalid");
        }

        EmailVerificationTask task = new EmailVerificationTask();
        task.setUuid(UUID.randomUUID().toString());
        task.setEmail(email.trim().toLowerCase());
        task.setCode(generateCode());
        task.setCreatedAt(System.currentTimeMillis());
        task.setRetryTimes(0);

        try {
            redisTemplate.opsForValue().set(codeKey(task.getEmail()), task.getCode(), Duration.ofSeconds(codeTtlSeconds));
            redisTemplate.opsForList().leftPush(pendingQueue, objectMapper.writeValueAsString(task));
            return task.getUuid();
        } catch (Exception e) {
            throw new BizException("Failed to enqueue email verification code: " + e.getMessage());
        }
    }

    @Override
    public boolean verifyCode(String email, String code) {
        if (!StringUtils.hasText(email) || !StringUtils.hasText(code)) {
            return false;
        }
        String key = codeKey(email.trim().toLowerCase());
        String stored = redisTemplate.opsForValue().get(key);
        if (stored != null && stored.equals(code.trim())) {
            redisTemplate.delete(key);
            return true;
        }
        return false;
    }

    @Scheduled(fixedDelayString = "${auth.email-code.consume-delay-ms:1000}")
    public void consumePendingQueue() {
        for (int i = 0; i < 5; i++) {
            String rawTask = redisTemplate.opsForList().rightPopAndLeftPush(pendingQueue, processingQueue);
            if (rawTask == null) {
                return;
            }
            processMovedTask(rawTask);
        }
    }

    @Scheduled(fixedDelayString = "${auth.email-code.retry-check-delay-ms:5000}")
    public void retryTimedOutProcessingTasks() {
        List<String> tasks = redisTemplate.opsForList().range(processingQueue, 0, -1);
        if (tasks == null || tasks.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        for (String rawTask : tasks) {
            try {
                EmailVerificationTask task = objectMapper.readValue(rawTask, EmailVerificationTask.class);
                long timeoutBase = task.getProcessingAt() > 0 ? task.getProcessingAt() : task.getCreatedAt();
                boolean timedOut = timeoutBase > 0
                        && now - timeoutBase > TimeUnit.SECONDS.toMillis(processingTimeoutSeconds);
                boolean alreadySent = Boolean.TRUE.equals(redisTemplate.hasKey(sentKey(task.getUuid())));
                if (timedOut && !alreadySent) {
                    redisTemplate.opsForList().remove(processingQueue, 1, rawTask);
                    task.setProcessingAt(0);
                    redisTemplate.opsForList().leftPush(pendingQueue, objectMapper.writeValueAsString(task));
                    log.warn("Email verification task timed out and requeued: uuid={}, email={}",
                            task.getUuid(), task.getEmail());
                }
            } catch (Exception e) {
                log.warn("Failed to inspect processing email task: {}", e.getMessage(), e);
            }
        }
    }

    private void processMovedTask(String rawTask) {
        try {
            EmailVerificationTask task = objectMapper.readValue(rawTask, EmailVerificationTask.class);
            if (Boolean.TRUE.equals(redisTemplate.hasKey(sentKey(task.getUuid())))) {
                redisTemplate.opsForList().remove(processingQueue, 1, rawTask);
                return;
            }

            task.setProcessingAt(System.currentTimeMillis());
            task.setRetryTimes(task.getRetryTimes() + 1);
            String processingTask = objectMapper.writeValueAsString(task);
            redisTemplate.opsForList().remove(processingQueue, 1, rawTask);
            redisTemplate.opsForList().leftPush(processingQueue, processingTask);

            Boolean locked = redisTemplate.opsForValue().setIfAbsent(
                    lockKey(task.getUuid()),
                    "1",
                    Duration.ofSeconds(lockTtlSeconds)
            );
            if (!Boolean.TRUE.equals(locked)) {
                return;
            }

            Boolean sent = emailService.sendEmailAsync(
                    task.getEmail(),
                    "JChatMind email verification code",
                    "Your JChatMind verification code is " + task.getCode()
                            + ". It is valid for " + (codeTtlSeconds / 60) + " minutes."
            ).get();
            if (!Boolean.TRUE.equals(sent)) {
                throw new IllegalStateException("Mail sender returned false");
            }

            redisTemplate.opsForValue().set(sentKey(task.getUuid()), "1", Duration.ofSeconds(codeTtlSeconds));
            redisTemplate.opsForList().remove(processingQueue, 1, processingTask);
            log.info("Email verification task sent: uuid={}, email={}", task.getUuid(), task.getEmail());
        } catch (Exception e) {
            log.warn("Email verification task send failed and will be retried after timeout: {}", e.getMessage(), e);
        }
    }

    private String generateCode() {
        return String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
    }

    private String codeKey(String email) {
        return "jchatmind:auth:email-code:value:" + email;
    }

    private String lockKey(String uuid) {
        return "jchatmind:auth:email-code:lock:" + uuid;
    }

    private String sentKey(String uuid) {
        return "jchatmind:auth:email-code:sent:" + uuid;
    }
}
