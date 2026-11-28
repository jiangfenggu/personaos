ALTER TABLE task_plan_step ADD COLUMN measured_tokens BIGINT NOT NULL DEFAULT 0;
ALTER TABLE task_plan_step ADD COLUMN usage_unknown BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE procedural_memory ADD COLUMN measured_token_sum BIGINT NOT NULL DEFAULT 0;
ALTER TABLE procedural_memory ADD COLUMN measured_run_count BIGINT NOT NULL DEFAULT 0;
