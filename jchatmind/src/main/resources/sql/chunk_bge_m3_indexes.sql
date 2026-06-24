CREATE EXTENSION IF NOT EXISTS vector;

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_embedding_cosine_hnsw
    ON chunk_bge_m3
    USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_content_fts
    ON chunk_bge_m3
    USING gin (to_tsvector('simple', coalesce(content, '')));
