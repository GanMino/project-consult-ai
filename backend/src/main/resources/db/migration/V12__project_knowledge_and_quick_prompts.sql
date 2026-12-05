ALTER TABLE project
    ADD COLUMN knowledge_notes TEXT,
    ADD COLUMN quick_prompts JSONB NOT NULL DEFAULT '[]'::jsonb;
