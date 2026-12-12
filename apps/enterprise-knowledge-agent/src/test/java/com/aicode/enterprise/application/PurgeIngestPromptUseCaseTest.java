package com.aicode.enterprise.application;

import com.aicode.core.domain.exception.NotFoundException;
import com.aicode.enterprise.domain.model.IngestAdminAudit;
import com.aicode.enterprise.domain.model.IngestJob;
import com.aicode.enterprise.domain.model.IngestJobBatch;
import com.aicode.enterprise.domain.model.IngestJobStep;
import com.aicode.enterprise.domain.model.IngestStepKey;
import com.aicode.enterprise.domain.port.IngestAdminAuditPort;
import com.aicode.enterprise.domain.port.IngestJobPort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 清空 prompt 原文的运维用例：清空 + 审计（Week 34）。
 */
class PurgeIngestPromptUseCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");

    private final FakeJobs jobs = new FakeJobs();
    private final FakeAudits audits = new FakeAudits();
    private final PurgeIngestPromptUseCase useCase = new PurgeIngestPromptUseCase(
            jobs, audits, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void clearsPromptAndRecordsFingerprintedAudit() {
        jobs.jobs.put("job-1", IngestJob.pending("job-1", 1L, 2L, "a.pdf", "h", NOW));

        int cleared = useCase.purge("job-1", "secret-token", "10.0.0.1");

        assertThat(cleared).isEqualTo(2);
        assertThat(audits.recorded).hasSize(1);
        IngestAdminAudit audit = audits.recorded.get(0);
        assertThat(audit.jobId()).isEqualTo("job-1");
        assertThat(audit.action()).isEqualTo(IngestAdminAudit.ACTION_PURGE_PROMPT);
        assertThat(audit.actor()).startsWith("admin-token:");
        assertThat(audit.actor()).doesNotContain("secret-token");
        assertThat(audit.clientIp()).isEqualTo("10.0.0.1");
        assertThat(audit.clearedSteps()).isEqualTo(2);
        assertThat(audit.createdAt()).isEqualTo(NOW);
    }

    @Test
    void rejectsUnknownJob() {
        assertThatThrownBy(() -> useCase.purge("missing", "token", "ip"))
                .isInstanceOf(NotFoundException.class);
        assertThat(audits.recorded).isEmpty();
    }

    @Test
    void clampsAuditLimit() {
        useCase.recentAudits(0);
        useCase.recentAudits(1000);

        assertThat(audits.lastLimit).isEqualTo(100);
    }

    @Test
    void fingerprintsAreStableAndDoNotLeakToken() {
        String fingerprint = PurgeIngestPromptUseCase.fingerprint("secret-token");

        assertThat(fingerprint).hasSize(8);
        assertThat(fingerprint).isEqualTo(PurgeIngestPromptUseCase.fingerprint("secret-token"));
        assertThat(PurgeIngestPromptUseCase.fingerprint("")).isEqualTo("unset");
    }

    private static final class FakeAudits implements IngestAdminAuditPort {
        private final List<IngestAdminAudit> recorded = new ArrayList<>();
        private int lastLimit;

        @Override
        public void record(IngestAdminAudit audit) {
            recorded.add(audit);
        }

        @Override
        public List<IngestAdminAudit> listRecent(int limit) {
            lastLimit = limit;
            return recorded;
        }
    }

    private static final class FakeJobs implements IngestJobPort {
        private final Map<String, IngestJob> jobs = new LinkedHashMap<>();

        @Override
        public void create(IngestJob job) {
            jobs.put(job.jobId(), job);
        }

        @Override
        public void update(IngestJob job) {
            jobs.put(job.jobId(), job);
        }

        @Override
        public Optional<IngestJob> findById(String jobId) {
            return Optional.ofNullable(jobs.get(jobId));
        }

        @Override
        public Optional<IngestJob> findByKbAndHash(long kbId, String contentHash) {
            return Optional.empty();
        }

        @Override
        public List<IngestJob> listByKb(long kbId, int limit) {
            return List.of();
        }

        @Override
        public List<IngestJob> findDueRetries(Instant now, int limit) {
            return List.of();
        }

        @Override
        public boolean resetForRetry(String jobId) {
            return false;
        }

        @Override
        public void saveStep(IngestJobStep step) {
        }

        @Override
        public List<IngestJobStep> listSteps(String jobId) {
            return List.of();
        }

        @Override
        public void saveBatch(IngestJobBatch batch) {
        }

        @Override
        public List<IngestJobBatch> listBatches(String jobId, IngestStepKey key) {
            return List.of();
        }

        @Override
        public int deleteBatches(String jobId) {
            return 0;
        }

        @Override
        public int failUnfinished(String reason) {
            return 0;
        }

        @Override
        public int clearPrompt(String jobId) {
            return 2;
        }
    }
}
