ALTER TABLE message
    ADD COLUMN attachment_name varchar(200),
    ADD COLUMN attachment_type varchar(32),
    ADD COLUMN attachment_data bytea;
