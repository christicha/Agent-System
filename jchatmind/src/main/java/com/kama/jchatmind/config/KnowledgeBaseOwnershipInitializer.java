package com.kama.jchatmind.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class KnowledgeBaseOwnershipInitializer {
    private final JdbcTemplate jdbcTemplate;

    public KnowledgeBaseOwnershipInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostConstruct
    public void init() {
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE knowledge_base
                    ADD COLUMN IF NOT EXISTS user_id UUID
                    """);
            jdbcTemplate.execute("""
                    CREATE INDEX IF NOT EXISTS idx_knowledge_base_user_id_updated_at
                    ON knowledge_base (user_id, updated_at DESC)
                    """);
        } catch (Exception e) {
            log.warn("Skip knowledge base ownership compatibility initialization because database is unavailable: {}",
                    e.getMessage());
        }
    }
}
