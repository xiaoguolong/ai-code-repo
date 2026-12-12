-- Week 34：额度耗尽失败分类 + 延迟重试 + 按批续跑 + 运维审计（enterprise）
-- 1) ingest_job 增加重试元数据：历史行默认 ''/0/NULL，可无痛升级；
-- 2) ingest_job_batch 保存"已成功的 OCR 批次"，整步失败后重试按页区间复用；
-- 3) ingest_admin_audit 记录清空 prompt 原文的管理动作（actor 只存令牌指纹）。
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS error_code VARCHAR(32) NOT NULL DEFAULT '';
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS retry_after_seconds INT;
ALTER TABLE ingest_job ADD COLUMN IF NOT EXISTS next_retry_at TIMESTAMP WITH TIME ZONE;

CREATE TABLE IF NOT EXISTS ingest_job_batch (
    job_id     VARCHAR(64) NOT NULL,
    step_key   VARCHAR(32) NOT NULL,
    batch_no   INT         NOT NULL,
    page_from  INT         NOT NULL,
    page_to    INT         NOT NULL,
    page_count INT         NOT NULL,
    markdown   TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (job_id, step_key, batch_no),
    CONSTRAINT fk_ingest_job_batch_job FOREIGN KEY (job_id) REFERENCES ingest_job(job_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS ingest_admin_audit (
    audit_id      VARCHAR(64) PRIMARY KEY,
    action        VARCHAR(32) NOT NULL,
    job_id        VARCHAR(64) NOT NULL,
    actor         VARCHAR(64) NOT NULL,
    client_ip     VARCHAR(64) NOT NULL DEFAULT '',
    cleared_steps INT         NOT NULL DEFAULT 0,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_ingest_job_retry ON ingest_job(next_retry_at);
CREATE INDEX IF NOT EXISTS idx_ingest_admin_audit_created ON ingest_admin_audit(created_at DESC);
