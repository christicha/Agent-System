CREATE INDEX IF NOT EXISTS idx_chat_message_session_cursor
ON chat_message (session_id, created_at DESC, id DESC);
