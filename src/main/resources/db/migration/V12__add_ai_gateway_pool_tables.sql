-- 动态 AI 中转池。
--
-- ai_gateway_candidate 是候选发现池：手动录入、批量导入、未来爬虫发现的数据先进入这里。
-- ai_gateway_endpoint 是生产调用池：只有验证通过并晋升后的中转才会被 AiRouterService 调用。
-- API Key 只保存密文和不可逆指纹，不在配置文件和数据库中保存明文。

CREATE TABLE IF NOT EXISTS ai_gateway_candidate (
    id BIGSERIAL PRIMARY KEY,
    source_type VARCHAR(32) NOT NULL,
    source_id VARCHAR(128),
    source_url TEXT,
    name VARCHAR(128),
    base_url TEXT NOT NULL,
    base_url_fingerprint VARCHAR(96) NOT NULL,
    api_key_ciphertext TEXT NOT NULL,
    key_fingerprint VARCHAR(96) NOT NULL,
    provider_type VARCHAR(64) NOT NULL DEFAULT 'OPENAI_COMPATIBLE',
    model VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'NEW',
    validation_error TEXT,
    latency_ms INTEGER,
    first_seen_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    last_seen_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ai_gateway_candidate_identity
    ON ai_gateway_candidate(base_url_fingerprint, key_fingerprint, provider_type, model);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_candidate_status ON ai_gateway_candidate(status);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_candidate_source ON ai_gateway_candidate(source_type, source_id);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_candidate_last_seen ON ai_gateway_candidate(last_seen_at DESC);

CREATE TABLE IF NOT EXISTS ai_gateway_endpoint (
    id BIGSERIAL PRIMARY KEY,
    source_candidate_id BIGINT,
    source_type VARCHAR(32),
    name VARCHAR(128),
    base_url TEXT NOT NULL,
    base_url_fingerprint VARCHAR(96) NOT NULL,
    api_key_ciphertext TEXT NOT NULL,
    key_fingerprint VARCHAR(96) NOT NULL,
    provider_type VARCHAR(64) NOT NULL DEFAULT 'OPENAI_COMPATIBLE',
    model VARCHAR(128) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    weight INTEGER NOT NULL DEFAULT 1,
    priority INTEGER NOT NULL DEFAULT 100,
    timeout_ms INTEGER NOT NULL DEFAULT 30000,
    failure_count INTEGER NOT NULL DEFAULT 0,
    success_count INTEGER NOT NULL DEFAULT 0,
    last_success_at TIMESTAMP WITHOUT TIME ZONE,
    last_failure_at TIMESTAMP WITHOUT TIME ZONE,
    circuit_status VARCHAR(32) NOT NULL DEFAULT 'CLOSED',
    circuit_open_until TIMESTAMP WITHOUT TIME ZONE,
    trust_level VARCHAR(32) NOT NULL DEFAULT 'LOW',
    validation_status VARCHAR(32) NOT NULL DEFAULT 'VALID',
    last_validated_at TIMESTAMP WITHOUT TIME ZONE,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ai_gateway_endpoint_identity
    ON ai_gateway_endpoint(base_url_fingerprint, key_fingerprint, provider_type, model);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_endpoint_enabled ON ai_gateway_endpoint(enabled);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_endpoint_circuit ON ai_gateway_endpoint(circuit_status, circuit_open_until);
CREATE INDEX IF NOT EXISTS idx_ai_gateway_endpoint_priority ON ai_gateway_endpoint(priority, weight);

COMMENT ON TABLE ai_gateway_candidate IS 'AI 中转候选发现池；手动录入、导入和未来爬虫发现的数据先进入这里';
COMMENT ON COLUMN ai_gateway_candidate.source_type IS '来源类型：MANUAL/CRAWLER/IMPORT/SYNC';
COMMENT ON COLUMN ai_gateway_candidate.status IS '状态：NEW/VALIDATING/VALID/INVALID/QUARANTINED/PROMOTED';
COMMENT ON TABLE ai_gateway_endpoint IS 'AI 中转生产调用池；只有验证并晋升后的 endpoint 才参与路由';
COMMENT ON COLUMN ai_gateway_endpoint.circuit_status IS '熔断状态：CLOSED/OPEN/HALF_OPEN';
COMMENT ON COLUMN ai_gateway_endpoint.trust_level IS '可信等级：LOW/MEDIUM/HIGH';
