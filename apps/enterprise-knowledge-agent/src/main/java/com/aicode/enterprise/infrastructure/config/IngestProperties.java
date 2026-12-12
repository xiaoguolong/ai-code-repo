package com.aicode.enterprise.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 入库流水线配置（Week 32；Week 34 增加延迟重试）。
 *
 * <p>prompt 原文永久保存在 {@code ingest_job_step.prompt_text}，本配置只管流程开关，
 * 不提供保留期/TTL（用户已确认"用个表存就行"）。</p>
 */
@Component
@ConfigurationProperties(prefix = "ingest")
public class IngestProperties {

    /** 是否执行 clean（LLM 清洗）步骤；false 时 OCR 原文直接切片。 */
    private boolean cleanEnabled = true;

    /** 单次 OCR 最大页数，超过直接失败（防跑飞）。 */
    private int maxPages = 200;

    /** 每个 OCR 批次的页数（千帆单次 10 页上限，默认 8 留余量）。 */
    private int ocrBatchPages = 8;

    /**
     * 清洗步骤模型；空 = 沿用 llm.model。
     * 生产建议显式配 {@code deepseek-chat}（非推理模型，输出不易夹带分析过程）。
     */
    private String cleanModel = "";

    /** 异步执行线程数（企业侧有界）。 */
    private int workerCount = 2;

    /** 排队上限，满了拒绝新作业（返回 429）。 */
    private int queueCapacity = 64;

    /** 额度耗尽时自动延迟重试的最大次数；0 = 关闭自动重试。 */
    private int retryMaxAttempts = 3;

    /** 退避间隔（分钟）：第 n 次失败取第 n 档，越界取最后一档。 */
    private List<Long> retryDelaysMinutes = List.of(5L, 15L, 60L);

    /** 厂商 Retry-After 的封顶（分钟），防止厂商给几小时把作业挂死。 */
    private int retryMaxDelayMinutes = 180;

    /** 延迟重试扫描间隔（毫秒）。 */
    private long retryScanIntervalMs = 60_000L;

    /** 单次扫描最多处理的作业数（防止一次拉太多把线程池打满）。 */
    private int retryScanLimit = 20;

    /**
     * 第 {@code attempt} 次自动重试（1 起）应等待的秒数。
     *
     * @param attempt 重试序号（1 起）
     * @return 退避秒数；间隔列表为空时回退 5 分钟
     */
    public long retryDelaySeconds(int attempt) {
        if (retryDelaysMinutes == null || retryDelaysMinutes.isEmpty()) {
            return 300L;
        }
        int index = Math.min(Math.max(attempt, 1), retryDelaysMinutes.size()) - 1;
        long minutes = retryDelaysMinutes.get(index) == null ? 5L : retryDelaysMinutes.get(index);
        return Math.max(minutes, 1L) * 60L;
    }

    public boolean isCleanEnabled() {
        return cleanEnabled;
    }

    public void setCleanEnabled(boolean cleanEnabled) {
        this.cleanEnabled = cleanEnabled;
    }

    public int getMaxPages() {
        return maxPages;
    }

    public void setMaxPages(int maxPages) {
        this.maxPages = maxPages;
    }

    public int getOcrBatchPages() {
        return ocrBatchPages;
    }

    public void setOcrBatchPages(int ocrBatchPages) {
        this.ocrBatchPages = ocrBatchPages;
    }

    public String getCleanModel() {
        return cleanModel;
    }

    public void setCleanModel(String cleanModel) {
        this.cleanModel = cleanModel;
    }

    public int getWorkerCount() {
        return workerCount;
    }

    public void setWorkerCount(int workerCount) {
        this.workerCount = workerCount;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
        this.queueCapacity = queueCapacity;
    }

    public int getRetryMaxAttempts() {
        return retryMaxAttempts;
    }

    public void setRetryMaxAttempts(int retryMaxAttempts) {
        this.retryMaxAttempts = retryMaxAttempts;
    }

    public List<Long> getRetryDelaysMinutes() {
        return retryDelaysMinutes;
    }

    public void setRetryDelaysMinutes(List<Long> retryDelaysMinutes) {
        this.retryDelaysMinutes = retryDelaysMinutes;
    }

    public int getRetryMaxDelayMinutes() {
        return retryMaxDelayMinutes;
    }

    public void setRetryMaxDelayMinutes(int retryMaxDelayMinutes) {
        this.retryMaxDelayMinutes = retryMaxDelayMinutes;
    }

    public long getRetryScanIntervalMs() {
        return retryScanIntervalMs;
    }

    public void setRetryScanIntervalMs(long retryScanIntervalMs) {
        this.retryScanIntervalMs = retryScanIntervalMs;
    }

    public int getRetryScanLimit() {
        return retryScanLimit;
    }

    public void setRetryScanLimit(int retryScanLimit) {
        this.retryScanLimit = retryScanLimit;
    }
}
