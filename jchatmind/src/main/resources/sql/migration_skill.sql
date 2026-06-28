ALTER TABLE agent
ADD COLUMN IF NOT EXISTS allowed_skills JSONB NOT NULL DEFAULT '[]'::jsonb;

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

CREATE INDEX IF NOT EXISTS idx_skill_user_id_created_at
ON skill (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_skill_kb_id
ON skill (kb_id);

ALTER TABLE skill
DROP COLUMN IF EXISTS scripts;

ALTER TABLE skill
ADD COLUMN IF NOT EXISTS metadata JSONB NOT NULL DEFAULT '{}'::jsonb;
