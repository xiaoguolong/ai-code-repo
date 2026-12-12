package com.aicode.core.domain.exception;

/**
 * 厂商 OCR 配额/限流耗尽（Week 34）。
 *
 * <p>与普通 {@link OcrException} 区分：调用方据此把失败归类为 {@code QUOTA_EXHAUSTED}
 * 并安排延迟重试，而不是当作一次性故障。{@code retryAfterSeconds} 来自厂商
 * {@code Retry-After} 响应头，{@code 0} 表示厂商未给出建议。</p>
 */
public class OcrQuotaExceededException extends OcrException {

    /** 厂商建议的等待秒数；0 表示未知。 */
    private final long retryAfterSeconds;

    /**
     * @param message           错误摘要（不含密钥/原始报文）
     * @param retryAfterSeconds 厂商建议等待秒数，≤0 视为未知
     */
    public OcrQuotaExceededException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = Math.max(retryAfterSeconds, 0);
    }

    /**
     * @return 厂商建议等待秒数；0 表示未知（调用方按退避计划处理）
     */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
