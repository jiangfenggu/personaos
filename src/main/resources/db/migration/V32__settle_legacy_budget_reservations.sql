-- Legacy task timestamps had no zone. Never interpret their wall-clock values as
-- a precise elapsed measurement after upgrade. Settle the imported reservations
-- conservatively and keep accounting_version=1 to disclose incomplete history.
WITH settled AS (
    UPDATE plan_execution_attempt a
    SET status='CLOSED',used_ms=reserved_ms,ended_at=clock_timestamp(),
        usage_known=FALSE,outcome='LEGACY_RECOVERY'
    FROM task_plan p
    WHERE p.id=a.plan_id AND p.accounting_version=1 AND a.status='RUNNING' AND a.phase='STEP'
    RETURNING a.plan_id,a.used_ms
), totals AS (SELECT plan_id,sum(used_ms) AS used_ms FROM settled GROUP BY plan_id)
UPDATE task_plan p SET active_ms=p.active_ms+t.used_ms FROM totals t WHERE p.id=t.plan_id;
