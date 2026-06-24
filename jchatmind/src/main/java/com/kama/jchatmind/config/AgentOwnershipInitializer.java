package com.kama.jchatmind.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class AgentOwnershipInitializer {
    private final JdbcTemplate jdbcTemplate;

    public AgentOwnershipInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostConstruct
    public void init() {
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE agent
                    ADD COLUMN IF NOT EXISTS user_id UUID
                    """);
            jdbcTemplate.execute("""
                    CREATE INDEX IF NOT EXISTS idx_agent_user_id_created_at
                    ON agent (user_id, created_at DESC)
                    """);
        } catch (Exception e) {
            log.warn("Skip agent ownership compatibility initialization because database is unavailable: {}",
                    e.getMessage());
        }
    }
}
