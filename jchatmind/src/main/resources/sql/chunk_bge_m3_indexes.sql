CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_embedding_cosine_hnsw
    ON chunk_bge_m3
    USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_content_fts
    ON chunk_bge_m3
    USING gin (to_tsvector('simple', coalesce(content, '')));

CREATE INDEX IF NOT EXISTS idx_document_filename_trgm
    ON document
    USING gin (filename gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_document_filename_fts
    ON document
    USING gin (to_tsvector('simple', coalesce(filename, '')));
