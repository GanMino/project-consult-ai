ALTER TABLE conversation ADD COLUMN related_projects uuid[] NOT NULL DEFAULT '{}';
ALTER TABLE message ADD COLUMN related_projects uuid[] NOT NULL DEFAULT '{}';
