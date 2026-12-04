ALTER TABLE project ADD COLUMN agent_max_iterations integer CHECK (agent_max_iterations > 0);
