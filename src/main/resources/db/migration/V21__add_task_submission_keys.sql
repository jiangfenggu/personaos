-- A request key and the accepted READY task commit atomically; Redis is only a wake-up signal.
CREATE TABLE task_submission (
    scope VARCHAR(160) NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    task_id VARCHAR(64) NOT NULL REFERENCES task_snapshot(task_id) DEFERRABLE INITIALLY DEFERRED,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(scope, request_key)
);
COMMENT ON TABLE task_submission IS '任务请求幂等键；键保留期间同域同参数返回原任务，不代表任务执行成功';
