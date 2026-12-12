package com.aicode.enterprise.application;

import com.aicode.enterprise.domain.model.IngestFailureCode;
import com.aicode.enterprise.domain.model.IngestFailureInfo;
import com.aicode.enterprise.domain.model.IngestJob;
import com.aicode.enterprise.domain.port.IngestJobLauncher;
import com.aicode.enterprise.domain.port.IngestJobPort;
import com.aicode.enterprise.infrastructure.config.IngestProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 到点自动重试用例（Week 34）。
 *
 * <p>由 {@code IngestRetryScheduler} 定时调用：拉取 {@code next_retry_at <= now} 的 FAILED 作业，
 * 用条件更新抢执行权（并发/人工重试时只有一方成功），再提交线程池。线程池满不丢作业，
 * 重新排到 5 分钟后。</p>
 */
@Service
public class RetryDueIngestJobsUseCase {

    private static final Logger log = LoggerFactory.getLogger(RetryDueIngestJobsUseCase.class);

    /** 入队被拒后的重排间隔（秒）。 */
    private static final long REQUEUE_DELAY_SECONDS = 300L;

    private final IngestJobPort jobs;
    private final IngestPipeline pipeline;
    private final IngestJobLauncher launcher;
    private final IngestProperties properties;
    private final Clock clock;

    public RetryDueIngestJobsUseCase(
            IngestJobPort jobs,
            IngestPipeline pipeline,
            IngestJobLauncher launcher,
            IngestProperties properties,
            Clock clock
    ) {
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.launcher = launcher;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 扫描一轮到期作业并提交执行。
     *
     * @return 成功提交的作业数
     */
    public int runDue() {
        List<IngestJob> due = jobs.findDueRetries(clock.instant(), properties.getRetryScanLimit());
        int launched = 0;
        for (IngestJob job : due) {
            if (!pipeline.prepareAutoRetry(job.jobId())) {
                continue;
            }
            try {
                launcher.launch(job.jobId());
                launched++;
                log.info("[ingest] job={} 自动重试第 {} 次已提交", job.jobId(),
                        job.failure().retryCount());
            } catch (TaskRejectedException ex) {
                rescheduleAfterRejection(job.jobId());
            }
        }
        return launched;
    }

    /** 线程池满：把作业重新排期，避免停在 PENDING 直到重启。 */
    private void rescheduleAfterRejection(String jobId) {
        IngestJob current = jobs.findById(jobId).orElse(null);
        if (current == null) {
            return;
        }
        Instant at = clock.instant();
        IngestFailureInfo retry = new IngestFailureInfo(IngestFailureCode.QUOTA_EXHAUSTED,
                current.failure().retryCount(), 0, at.plusSeconds(REQUEUE_DELAY_SECONDS));
        jobs.update(current.failedWith(IngestFailureCode.QUOTA_EXHAUSTED,
                "retry queue is full, rescheduled", retry, at));
        log.warn("[ingest] job={} 自动重试入队被拒，{}s 后重排", jobId, REQUEUE_DELAY_SECONDS);
    }
}
