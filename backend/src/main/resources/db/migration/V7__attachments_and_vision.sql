CREATE TABLE message_attachment (
    id uuid PRIMARY KEY,
    message_id uuid NOT NULL REFERENCES message(id) ON DELETE CASCADE,
    ordinal integer NOT NULL CHECK (ordinal >= 0),
    name varchar(200) NOT NULL,
    media_type varchar(32) NOT NULL,
    data bytea NOT NULL,
    UNIQUE (message_id, ordinal)
);
INSERT INTO message_attachment(id, message_id, ordinal, name, media_type, data)
SELECT id, id, 0, attachment_name, attachment_type, attachment_data
FROM message WHERE attachment_name IS NOT NULL AND attachment_data IS NOT NULL;
ALTER TABLE llm_config ADD COLUMN vision_status varchar(16) NOT NULL DEFAULT 'UNKNOWN';
