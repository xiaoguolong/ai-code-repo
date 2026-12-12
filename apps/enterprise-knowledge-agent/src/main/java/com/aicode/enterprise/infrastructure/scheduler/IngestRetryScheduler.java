package com.aicode.enterprise.infrastructure.scheduler;

import com.aicode.enterprise.application.RetryDueIngestJobsUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 延迟重试扫描器（Week 34）。
 *
 * <p>单机 {@code fixedDelay} 轮询：只做"取到期作业 → 抢执行权 → 提交线程池"。
 * 不引入 MQ/Redis（触发条件未到）；扫描异常只记 WARN，不影响下一次 tick。</p>
 */
@Component
public class IngestRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(IngestRetryScheduler.class);

    private final RetryDueIngestJobsUseCase useCase;

    public IngestRetryScheduler(RetryDueIngestJobsUseCase useCase) {
        this.useCase = useCase;
    }

    /** 按 ingest.retry-scan-interval-ms（默认 60s）扫描一轮。 */
    @Scheduled(fixedDelayString = "${ingest.retry-scan-interval-ms:60000}")
    public void scanDueRetries() {
        try {
            int launched = useCase.runDue();
            if (launched > 0) {
                log.info("[ingest] 延迟重试扫描：提交 {} 个作业", launched);
            }
        } catch (RuntimeException ex) {
            log.warn("[ingest] 延迟重试扫描失败：{}", ex.getMessage());
        }
    }
}
