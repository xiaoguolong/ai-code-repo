package com.aicode.enterprise.domain.model;

import java.time.Instant;

/**
 * 作业失败与重试元数据（Week 34）。
 *
 * <p>{@code retryCount} 是"自动延迟重试"已消耗的次数（人工重试会清零）；
 * {@code retryAfterSeconds} 只来自厂商 {@code Retry-After}，0 表示厂商没给；
 * {@code nextRetryAt} 非空表示还有一次已排期的自动重试。</p>
 *
 * @param code              失败分类
 * @param retryCount        已消耗的自动重试次数
 * @param retryAfterSeconds 厂商建议等待秒数（0=未知）
 * @param nextRetryAt       下次自动重试时间（null=不再自动重试）
 */
public record IngestFailureInfo(
        IngestFailureCode code,
        int retryCount,
        long retryAfterSeconds,
        Instant nextRetryAt
) {

    /** 无失败的初始值。 */
    public static final IngestFailureInfo NONE = new IngestFailureInfo(IngestFailureCode.NONE, 0, 0, null);

    public IngestFailureInfo {
        code = code == null ? IngestFailureCode.NONE : code;
        retryCount = Math.max(retryCount, 0);
        retryAfterSeconds = Math.max(retryAfterSeconds, 0);
    }

    /**
     * @param code 失败分类
     * @return 不带重试排期的失败（仅替换分类，保留次数）
     */
    public IngestFailureInfo withCode(IngestFailureCode code) {
        return new IngestFailureInfo(code, retryCount, 0, null);
    }

    /**
     * @param code        失败分类
     * @param nextAttempt 下次自动重试次数（1 起）
     * @param retryAfter  厂商建议秒数
     * @param nextRetryAt 下次重试时间
     * @return 带排期的失败
     */
    public IngestFailureInfo scheduled(
            IngestFailureCode code, int nextAttempt, long retryAfter, Instant nextRetryAt) {
        return new IngestFailureInfo(code, nextAttempt, retryAfter, nextRetryAt);
    }

    /**
     * @return 是否还有已排期的自动重试
     */
    public boolean awaitingRetry() {
        return nextRetryAt != null;
    }

    /**
     * 保留重试次数、清掉失败信息（成功时用）。
     *
     * @return 计数保留的"无失败"值
     */
    public IngestFailureInfo cleared() {
        return new IngestFailureInfo(IngestFailureCode.NONE, retryCount, 0, null);
    }
}
