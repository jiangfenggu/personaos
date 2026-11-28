-- A plan exists before its first model request. Attempts are durable reservations;
-- closing one attempt and incrementing active_ms must happen in the same transaction.
CREATE TABLE plan_execution_attempt (
    token VARCHAR(64) PRIMARY KEY,
    plan_id BIGINT NOT NULL REFERENCES task_plan(id),
    phase VARCHAR(16) NOT NULL CHECK (phase IN ('PLANNING','STEP','TOOL')),
    operation_id VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'RUNNING' CHECK (status IN ('RUNNING','CLOSED')),
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    deadline TIMESTAMPTZ NOT NULL,
    reserved_ms BIGINT NOT NULL CHECK(reserved_ms > 0),
    used_ms BIGINT,
    ended_at TIMESTAMPTZ,
    model_call BOOLEAN NOT NULL DEFAULT FALSE,
    input_tokens BIGINT,
    output_tokens BIGINT,
    usage_known BOOLEAN NOT NULL DEFAULT FALSE,
    outcome VARCHAR(32),
    CHECK(input_tokens IS NULL OR input_tokens >= 0),
    CHECK(output_tokens IS NULL OR output_tokens >= 0)
);
CREATE UNIQUE INDEX uq_plan_running_operation ON plan_execution_attempt(plan_id,phase,operation_id) WHERE status='RUNNING';
CREATE INDEX idx_plan_attempts ON plan_execution_attempt(plan_id,started_at);

-- Preserve outstanding v2 attempts without counting already-committed historical time twice.
INSERT INTO plan_execution_attempt(token,plan_id,phase,operation_id,started_at,deadline,reserved_ms,model_call)
SELECT s.attempt_token,s.plan_id,'STEP',s.id::text,s.attempt_started_at,s.attempt_deadline,
       GREATEST(1,ceil(extract(epoch FROM (s.attempt_deadline-s.attempt_started_at))*1000)::bigint),s.step_type='AI_CALL'
FROM task_plan_step s JOIN task_plan p ON p.id=s.plan_id
WHERE p.schema_version=2 AND s.status='RUNNING' AND s.attempt_token IS NOT NULL
  AND s.attempt_started_at IS NOT NULL AND s.attempt_deadline IS NOT NULL;

ALTER TABLE task_plan ADD COLUMN accounting_version INT NOT NULL DEFAULT 1;
-- Historical totals may exclude planner/tool time: do not label them complete measurements.
ALTER TABLE task_plan ADD COLUMN planning_error TEXT;

ALTER TABLE task_plan ADD COLUMN planning_response TEXT;
