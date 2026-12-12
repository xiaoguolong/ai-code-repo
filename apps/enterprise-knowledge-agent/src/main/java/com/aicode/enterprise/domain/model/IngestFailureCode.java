package com.aicode.enterprise.domain.model;

/**
 * 入库失败分类（Week 34）。
 *
 * <p>只用于"可解释的失败"：页面按 code 给出不同提示，调度器按 {@link #retryableByDelay()}
 * 决定是否进入延迟重试队列。落库到 {@code ingest_job.error_code}。</p>
 */
public enum IngestFailureCode {

    /** 无失败（成功/运行中） */
    NONE,
    /** 厂商 OCR 配额/限流耗尽（429 或含配额措辞的 403） */
    QUOTA_EXHAUSTED,
    /** OCR 其它失败（网络/500/解析） */
    OCR_FAILED,
    /** 清洗模型调用失败 */
    LLM_FAILED,
    /** 向量化/建索引失败 */
    EMBEDDING_FAILED,
    /** 页数超过 ingest.max-pages */
    PAGE_LIMIT,
    /** 其它未分类异常 */
    INTERNAL;

    /**
     * @return 是否应进入延迟重试队列（只有额度耗尽可自愈）
     */
    public boolean retryableByDelay() {
        return this == QUOTA_EXHAUSTED;
    }

    /**
     * 从库里恢复；空/未知一律归 {@link #INTERNAL}，避免历史数据导致启动失败。
     *
     * @param code 库里的字符串
     * @return 分类
     */
    public static IngestFailureCode fromStored(String code) {
        if (code == null || code.isBlank()) {
            return NONE;
        }
        for (IngestFailureCode value : values()) {
            if (value.name().equals(code)) {
                return value;
            }
        }
        return INTERNAL;
    }
}
