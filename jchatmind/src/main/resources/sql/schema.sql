-- JChatMind consolidated database schema.
-- Run this file once for a fresh PostgreSQL database, or re-run it to add missing columns/indexes.
-- Requirements: PostgreSQL with pgcrypto and pgvector installed on the server.

CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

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
    turn_id UUID NOT NULL DEFAULT gen_random_uuid(),
    message_type TEXT NOT NULL DEFAULT 'SYSTEM_MESSAGE',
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

CREATE TABLE IF NOT EXISTS skill_script (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    skill_id UUID NOT NULL REFERENCES skill(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    tool_name TEXT NOT NULL,
    name TEXT NOT NULL,
    description TEXT,
    script_path TEXT NOT NULL,
    runtime TEXT NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMP DEFAULT NOW(),
    updated_at TIMESTAMP DEFAULT NOW(),
    CONSTRAINT uq_skill_script_tool_name UNIQUE (skill_id, tool_name)
);

CREATE TABLE IF NOT EXISTS skill_asset (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    skill_id UUID NOT NULL REFERENCES skill(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    filename TEXT NOT NULL,
    relative_path TEXT NOT NULL,
    file_path TEXT NOT NULL,
    content_type TEXT,
    size BIGINT,
    content_preview TEXT,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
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

-- Compatibility block for databases created from older scripts.
ALTER TABLE agent
    ADD COLUMN IF NOT EXISTS allowed_skills JSONB NOT NULL DEFAULT '[]'::jsonb;

UPDATE agent
SET allowed_skills = '[]'::jsonb
WHERE allowed_skills IS NULL;

ALTER TABLE agent
    ALTER COLUMN allowed_skills SET DEFAULT '[]'::jsonb,
    ALTER COLUMN allowed_skills SET NOT NULL;

ALTER TABLE chat_message
    ADD COLUMN IF NOT EXISTS turn_id UUID,
    ADD COLUMN IF NOT EXISTS message_type TEXT,
    ADD COLUMN IF NOT EXISTS include_in_context BOOLEAN;

WITH ordered_messages AS (
    SELECT
        id,
        session_id,
        SUM(CASE WHEN role = 'user' THEN 1 ELSE 0 END) OVER (
            PARTITION BY session_id
            ORDER BY created_at ASC, id ASC
        ) AS turn_number
    FROM chat_message
    WHERE turn_id IS NULL
),
generated_turns AS (
    SELECT
        session_id,
        turn_number,
        gen_random_uuid() AS turn_id
    FROM ordered_messages
    GROUP BY session_id, turn_number
)
UPDATE chat_message message
SET turn_id = generated_turns.turn_id
FROM ordered_messages
JOIN generated_turns
  ON generated_turns.session_id = ordered_messages.session_id
 AND generated_turns.turn_number = ordered_messages.turn_number
WHERE message.id = ordered_messages.id;

UPDATE chat_message
SET message_type = CASE
    WHEN role = 'user' THEN 'USER_INPUT'
    WHEN role = 'tool' THEN 'TOOL_RESULT'
    WHEN role = 'system' THEN 'SYSTEM_MESSAGE'
    WHEN role = 'assistant'
         AND metadata IS NOT NULL
         AND jsonb_typeof(metadata->'toolCalls') = 'array'
         AND jsonb_array_length(metadata->'toolCalls') > 0
        THEN 'TOOL_CALL'
    WHEN role = 'assistant' THEN 'FINAL_ANSWER'
    ELSE 'SYSTEM_MESSAGE'
END
WHERE message_type IS NULL;

UPDATE chat_message
SET include_in_context = message_type IN ('USER_INPUT', 'FINAL_ANSWER')
WHERE include_in_context IS NULL;

ALTER TABLE chat_message
    ALTER COLUMN turn_id SET DEFAULT gen_random_uuid(),
    ALTER COLUMN turn_id SET NOT NULL,
    ALTER COLUMN message_type SET DEFAULT 'SYSTEM_MESSAGE',
    ALTER COLUMN message_type SET NOT NULL,
    ALTER COLUMN include_in_context SET DEFAULT FALSE,
    ALTER COLUMN include_in_context SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_chat_message_type'
          AND conrelid = 'chat_message'::regclass
    ) THEN
        ALTER TABLE chat_message
            ADD CONSTRAINT chk_chat_message_type CHECK (
                message_type IN (
                    'USER_INPUT',
                    'FINAL_ANSWER',
                    'TOOL_CALL',
                    'TOOL_RESULT',
                    'RETRY_GUIDANCE',
                    'SYSTEM_MESSAGE'
                )
            );
    END IF;
END
$$;

ALTER TABLE document
    ADD COLUMN IF NOT EXISTS status TEXT NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS progress INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS error_message TEXT,
    ADD COLUMN IF NOT EXISTS processed_at TIMESTAMP;

UPDATE document
SET status = 'PENDING'
WHERE status IS NULL;

UPDATE document
SET progress = 0
WHERE progress IS NULL;

ALTER TABLE document
    ALTER COLUMN status SET DEFAULT 'PENDING',
    ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN progress SET DEFAULT 0,
    ALTER COLUMN progress SET NOT NULL;

ALTER TABLE skill
    DROP COLUMN IF EXISTS scripts,
    ADD COLUMN IF NOT EXISTS metadata JSONB NOT NULL DEFAULT '{}'::jsonb;

UPDATE skill
SET metadata = '{}'::jsonb
WHERE metadata IS NULL;

ALTER TABLE skill
    ALTER COLUMN metadata SET DEFAULT '{}'::jsonb,
    ALTER COLUMN metadata SET NOT NULL;

-- User and ownership indexes.
CREATE INDEX IF NOT EXISTS idx_agent_user_id_created_at
ON agent (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_knowledge_base_user_id_updated_at
ON knowledge_base (user_id, updated_at DESC);

-- Chat indexes.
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

-- Knowledge base and async document indexing indexes.
CREATE INDEX IF NOT EXISTS idx_document_kb_id_created_at
ON document (kb_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_status_updated_at
ON document (status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_kb_id_status_updated_at
ON document (kb_id, status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_filename_trgm
ON document
USING gin (filename gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_document_filename_fts
ON document
USING gin (to_tsvector('simple', coalesce(filename, '')));

-- Skill indexes.
CREATE INDEX IF NOT EXISTS idx_skill_user_id_created_at
ON skill (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_skill_kb_id
ON skill (kb_id);

CREATE INDEX IF NOT EXISTS idx_skill_script_skill_id
ON skill_script (skill_id);

CREATE INDEX IF NOT EXISTS idx_skill_script_user_id_tool_name
ON skill_script (user_id, tool_name);

CREATE INDEX IF NOT EXISTS idx_skill_asset_skill_id
ON skill_asset (skill_id);

CREATE INDEX IF NOT EXISTS idx_skill_asset_user_id_filename
ON skill_asset (user_id, filename);

-- RAG indexes.
CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_kb_id_doc_id
ON chunk_bge_m3 (kb_id, doc_id);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_embedding_cosine_hnsw
ON chunk_bge_m3
USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_chunk_bge_m3_content_fts
ON chunk_bge_m3
USING gin (to_tsvector('simple', coalesce(content, '')));
