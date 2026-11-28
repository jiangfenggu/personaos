-- 研究 Agent 的每日复盘报告表。
--
-- 这是系统说明"研究 Agent / 每日复盘"的第一步落地：研究 Agent 对系统内部运行事实
-- （失败任务、卡死草稿、被拒草稿、网关失败、记忆召回）做一次只读聚合，生成一份每日复盘
-- 并落库，由控制台展示。本阶段严格只读，不感知外部信息（网页/热点），那是后续 RAG/MCP 层。

CREATE TABLE IF NOT EXISTS research_report (
    id BIGSERIAL PRIMARY KEY,
    report_date DATE NOT NULL,
    window_from TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    window_to TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    summary TEXT,
    failed_task_count INTEGER DEFAULT 0,
    pending_draft_count INTEGER DEFAULT 0,
    rejected_draft_count INTEGER DEFAULT 0,
    gateway_failure_count INTEGER DEFAULT 0,
    recall_count INTEGER DEFAULT 0,
    created_at TIMESTAMP WITHOUT TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_research_report_date ON research_report(report_date DESC);
CREATE INDEX IF NOT EXISTS idx_research_report_created_at ON research_report(created_at DESC);

COMMENT ON TABLE research_report IS '研究 Agent 每日复盘报告，对系统内部运行事实做只读聚合';
COMMENT ON COLUMN research_report.summary IS '中立风格的每日复盘正文（Markdown）';
COMMENT ON COLUMN research_report.report_date IS '被复盘的日期';
