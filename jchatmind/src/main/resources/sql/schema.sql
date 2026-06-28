CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS app_user (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,

    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS agent (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,

    name TEXT NOT NULL,
    description TEXT,
    system_prompt TEXT,
    model TEXT,
    allowed_tools JSONB,
    allowed_kbs JSONB,
    allowed_skills JSONB NOT NULL DEFAULT '[]'::jsonb,
    chat_options JSONB,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS chat_session (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    agent_id UUID NOT NULL REFERENCES agent(id) ON DELETE CASCADE,

    title TEXT,
    metadata JSONB,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS chat_message (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    session_id UUID NOT NULL REFERENCES chat_session(id) ON DELETE CASCADE,

    role TEXT NOT NULL,
    content TEXT,
    metadata JSONB,
    turn_id UUID NOT NULL,
    message_type TEXT NOT NULL CHECK (
        message_type IN (
            'USER_INPUT',
            'FINAL_ANSWER',
            'TOOL_CALL',
            'TOOL_RESULT',
            'RETRY_GUIDANCE',
            'SYSTEM_MESSAGE'
        )
    ),
    include_in_context BOOLEAN NOT NULL DEFAULT FALSE,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS knowledge_base (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,

    name TEXT NOT NULL,
    description TEXT,
    metadata JSONB,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS skill (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    kb_id UUID NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,

    name TEXT NOT NULL,
    description TEXT,
    root_path TEXT NOT NULL,
    skill_md_path TEXT NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    status TEXT NOT NULL DEFAULT 'READY',

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS document (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    kb_id UUID NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,

    filename TEXT NOT NULL,
    filetype TEXT,
    size BIGINT,
    metadata JSONB,
    status TEXT NOT NULL DEFAULT 'PENDING',
    progress INTEGER NOT NULL DEFAULT 0,
    error_message TEXT,
    processed_at TIMESTAMP,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS chunk_bge_m3 (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    kb_id UUID NOT NULL REFERENCES knowledge_base(id) ON DELETE CASCADE,
    doc_id UUID NOT NULL REFERENCES document(id) ON DELETE CASCADE,

    content TEXT NOT NULL,
    metadata JSONB,

    embedding VECTOR(1024) NOT NULL,

    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_agent_user_id_created_at
ON agent (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_chat_session_agent_id_created_at
ON chat_session (agent_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_chat_message_session_id_created_at
ON chat_message (session_id, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_chat_message_session_cursor
ON chat_message (session_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_chat_message_context
ON chat_message (session_id, created_at DESC)
WHERE include_in_context = TRUE;

CREATE INDEX IF NOT EXISTS idx_chat_message_turn_id
ON chat_message (turn_id, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_document_kb_id_created_at
ON document (kb_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_status_updated_at
ON document (status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_kb_id_status_updated_at
ON document (kb_id, status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_knowledge_base_user_id_updated_at
ON knowledge_base (user_id, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_skill_user_id_created_at
ON skill (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_skill_kb_id
ON skill (kb_id);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_kb_id_doc_id
ON chunk_bge_m3 (kb_id, doc_id);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_embedding_cosine_hnsw
ON chunk_bge_m3
USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_content_fts
ON chunk_bge_m3
USING gin (to_tsvector('simple', coalesce(content, '')));
