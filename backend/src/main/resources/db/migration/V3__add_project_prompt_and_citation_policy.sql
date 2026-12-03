ALTER TABLE project
    ADD COLUMN system_prompt TEXT,
    ADD COLUMN citation_visibility VARCHAR(16) NOT NULL DEFAULT 'ADMIN_ONLY';
