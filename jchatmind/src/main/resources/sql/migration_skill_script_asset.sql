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

CREATE INDEX IF NOT EXISTS idx_skill_script_skill_id
ON skill_script (skill_id);

CREATE INDEX IF NOT EXISTS idx_skill_script_user_id_tool_name
ON skill_script (user_id, tool_name);

CREATE INDEX IF NOT EXISTS idx_skill_asset_skill_id
ON skill_asset (skill_id);

CREATE INDEX IF NOT EXISTS idx_skill_asset_user_id_filename
ON skill_asset (user_id, filename);
