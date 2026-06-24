BEGIN;

CREATE EXTENSION IF NOT EXISTS pgcrypto;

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
    ALTER COLUMN turn_id SET NOT NULL,
    ALTER COLUMN message_type SET NOT NULL,
    ALTER COLUMN include_in_context SET DEFAULT FALSE,
    ALTER COLUMN include_in_context SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_chat_message_type'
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

CREATE INDEX IF NOT EXISTS idx_chat_message_context
ON chat_message (session_id, created_at DESC)
WHERE include_in_context = TRUE;

CREATE INDEX IF NOT EXISTS idx_chat_message_turn_id
ON chat_message (turn_id, created_at ASC);

COMMIT;
