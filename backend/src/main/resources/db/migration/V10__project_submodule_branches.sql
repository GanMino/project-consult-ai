ALTER TABLE project
    ADD COLUMN submodule_branches jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(submodule_branches) = 'object');
