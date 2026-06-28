ALTER TABLE document
ADD COLUMN IF NOT EXISTS status TEXT NOT NULL DEFAULT 'PENDING';

ALTER TABLE document
ADD COLUMN IF NOT EXISTS progress INTEGER NOT NULL DEFAULT 0;

ALTER TABLE document
ADD COLUMN IF NOT EXISTS error_message TEXT;

ALTER TABLE document
ADD COLUMN IF NOT EXISTS processed_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_document_status_updated_at
ON document (status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_document_kb_id_status_updated_at
ON document (kb_id, status, updated_at DESC);
