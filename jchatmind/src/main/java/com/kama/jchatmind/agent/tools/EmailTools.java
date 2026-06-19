package com.kama.jchatmind.agent.tools;

import com.kama.jchatmind.service.EmailService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class EmailTools implements Tool {

    private final EmailService emailService;

    public EmailTools(EmailService emailService) {
        this.emailService = emailService;
    }

    @Override
    public String getName() {
        return "emailTool";
    }

    @Override
    public String getDescription() {
        return "Send email asynchronously and verify the delivery task in a background feedback loop.";
    }

    @Override
    public ToolType getType() {
        return ToolType.OPTIONAL;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Validate recipient, subject, and body before submission, then poll the async mail task for delivery feedback.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "sendEmail",
            description = "Send an email. Required parameters: to, subject, content. Returns a structured ToolResult."
    )
    public ToolResult<String> sendEmail(String to, String subject, String content) {
        if (to == null || to.trim().isEmpty()) {
            return ToolResult.failure("Recipient email cannot be empty", true,
                    "Ask the user for a valid recipient email address.");
        }
        if (subject == null || subject.trim().isEmpty()) {
            return ToolResult.failure("Email subject cannot be empty", true,
                    "Ask the user for the email subject.");
        }
        if (content == null || content.trim().isEmpty()) {
            return ToolResult.failure("Email content cannot be empty", true,
                    "Ask the user for the email body.");
        }
        if (!to.contains("@") || !to.contains(".")) {
            return ToolResult.failure("Recipient email format is invalid", true,
                    "Ask the user to provide a valid email address.");
        }

        CompletableFuture<Boolean> sendFuture = emailService.sendEmailAsync(
                to.trim(),
                subject.trim(),
                content.trim()
        );
        pollDeliveryResult(sendFuture, to.trim(), subject.trim());

        return validateFeedback(ToolResult.success(
                String.format("Email send task submitted. recipient=%s, subject=%s", to, subject),
                "Submission accepted; background polling thread is verifying delivery result."
        ));
    }

    private void pollDeliveryResult(CompletableFuture<Boolean> sendFuture, String to, String subject) {
        Thread pollingThread = new Thread(() -> {
            for (int attempt = 1; attempt <= 30; attempt++) {
                if (sendFuture.isDone()) {
                    try {
                        Boolean sent = sendFuture.get();
                        if (Boolean.TRUE.equals(sent)) {
                            log.info("Email delivery validation succeeded: to={}, subject={}", to, subject);
                        } else {
                            log.warn("Email delivery validation failed without exception: to={}, subject={}", to, subject);
                        }
                    } catch (Exception e) {
                        log.warn("Email delivery validation failed: to={}, subject={}, error={}",
                                to, subject, e.getMessage(), e);
                    }
                    return;
                }
                try {
                    TimeUnit.SECONDS.sleep(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            log.warn("Email delivery validation timed out: to={}, subject={}", to, subject);
        }, "email-delivery-validator");
        pollingThread.setDaemon(true);
        pollingThread.start();
    }
}
