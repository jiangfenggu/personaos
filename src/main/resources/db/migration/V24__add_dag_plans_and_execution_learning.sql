-- v1 rows retain their original linear semantics. Only newly created plans use schema_version=2.
ALTER TABLE task_plan ADD COLUMN schema_version INT NOT NULL DEFAULT 1;
ALTER TABLE task_plan ADD COLUMN owner_id VARCHAR(128);
ALTER TABLE task_plan ADD COLUMN goal TEXT;
ALTER TABLE task_plan ADD COLUMN definition JSONB;
ALTER TABLE task_plan ADD COLUMN approval_status VARCHAR(24) NOT NULL DEFAULT 'APPROVED';
ALTER TABLE task_plan ADD COLUMN version BIGINT NOT NULL DEFAULT 1;
ALTER TABLE task_plan ADD COLUMN active_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE task_plan ADD COLUMN budget_ms BIGINT NOT NULL DEFAULT 600000;
ALTER TABLE task_plan ADD COLUMN source_path_id BIGINT;
ALTER TABLE task_plan ADD COLUMN selection_reason TEXT;
ALTER TABLE task_plan_step ADD COLUMN attempt_token VARCHAR(64);
ALTER TABLE task_plan_step ADD COLUMN attempt_started_at TIMESTAMP;
ALTER TABLE task_plan_step ADD COLUMN attempt_deadline TIMESTAMP;
CREATE TABLE task_plan_dependency (
    plan_id BIGINT NOT NULL REFERENCES task_plan(id),step_key VARCHAR(64) NOT NULL,depends_on VARCHAR(64) NOT NULL,
    PRIMARY KEY(plan_id,step_key,depends_on),CHECK(step_key<>depends_on),
    FOREIGN KEY(plan_id,step_key) REFERENCES task_plan_step(plan_id,step_key),
    FOREIGN KEY(plan_id,depends_on) REFERENCES task_plan_step(plan_id,step_key)
);
CREATE TABLE plan_approval (
    id BIGSERIAL PRIMARY KEY,plan_id BIGINT NOT NULL REFERENCES task_plan(id),step_key VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',version BIGINT NOT NULL DEFAULT 1,note TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,decided_at TIMESTAMP,
    UNIQUE(plan_id,step_key),CHECK(status IN ('PENDING','APPROVED','REJECTED'))
);
CREATE TABLE plan_experience_outbox (
    plan_id BIGINT PRIMARY KEY REFERENCES task_plan(id),task_type VARCHAR(64) NOT NULL,
    success BOOLEAN NOT NULL,processed BOOLEAN NOT NULL DEFAULT FALSE,created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE procedural_memory ADD COLUMN owner_id VARCHAR(128);
ALTER TABLE procedural_memory ADD COLUMN schema_version INT NOT NULL DEFAULT 1;
ALTER TABLE procedural_memory ADD COLUMN path_hash VARCHAR(64);
ALTER TABLE procedural_memory ADD COLUMN confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE procedural_memory ADD COLUMN reusable BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE procedural_memory ADD COLUMN success_count BIGINT NOT NULL DEFAULT 0;
ALTER TABLE procedural_memory ADD COLUMN failure_count BIGINT NOT NULL DEFAULT 0;
ALTER TABLE procedural_memory ADD COLUMN total_duration_ms BIGINT NOT NULL DEFAULT 0;
ALTER TABLE procedural_memory ADD COLUMN version BIGINT NOT NULL DEFAULT 1;
CREATE UNIQUE INDEX uq_procedural_owned_path ON procedural_memory(owner_id,task_type,path_hash) WHERE path_hash IS NOT NULL;
CREATE TABLE plan_report (
    id BIGSERIAL PRIMARY KEY,plan_id BIGINT NOT NULL UNIQUE REFERENCES task_plan(id),owner_id VARCHAR(128) NOT NULL,
    title TEXT NOT NULL,content JSONB NOT NULL,created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
