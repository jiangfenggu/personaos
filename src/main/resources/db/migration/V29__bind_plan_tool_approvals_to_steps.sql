-- The originating step stays identifiable even when approval notification arrives before suspension.
ALTER TABLE pending_tool_call ADD COLUMN plan_step_id BIGINT REFERENCES task_plan_step(id);
CREATE INDEX idx_pending_tool_plan_step ON pending_tool_call(plan_step_id) WHERE plan_step_id IS NOT NULL;
