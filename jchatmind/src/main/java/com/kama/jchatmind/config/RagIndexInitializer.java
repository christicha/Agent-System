package com.kama.jchatmind.config;

import jakarta.annotation.PostConstruct;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@AllArgsConstructor
@Slf4j
public class RagIndexInitializer {

    private final JdbcTemplate jdbcTemplate;

    @PostConstruct
    public void initIndexes() {
        execute("CREATE EXTENSION IF NOT EXISTS vector");
        execute("""
                CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_embedding_cosine_hnsw
                    ON chunk_bge_m3
                    USING hnsw (embedding vector_cosine_ops)
                """);
        execute("""
                CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_content_fts
                    ON chunk_bge_m3
                    USING gin (to_tsvector('simple', coalesce(content, '')))
                """);
    }

    private void execute(String sql) {
        try {
            jdbcTemplate.execute(sql);
        } catch (Exception e) {
            log.warn("Failed to initialize RAG index, sql={}", sql, e);
        }
    }
}
