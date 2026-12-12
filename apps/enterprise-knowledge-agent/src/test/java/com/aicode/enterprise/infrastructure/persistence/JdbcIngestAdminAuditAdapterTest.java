package com.aicode.enterprise.infrastructure.persistence;

import com.aicode.enterprise.domain.model.IngestAdminAudit;
import com.aicode.enterprise.domain.port.IngestAdminAuditPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 入库运维审计落库测试（H2 MODE=PostgreSQL + Flyway V9）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Transactional
class JdbcIngestAdminAuditAdapterTest {

    @Autowired
    private IngestAdminAuditPort auditPort;

    @Test
    void recordsAndListsRecentAudits() {
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        auditPort.record(new IngestAdminAudit("a1", IngestAdminAudit.ACTION_PURGE_PROMPT, "job-1",
                "admin-token:1234abcd", "127.0.0.1", 3, now));
        auditPort.record(new IngestAdminAudit("a2", IngestAdminAudit.ACTION_PURGE_PROMPT, "job-2",
                "admin-token:1234abcd", "", 0, now.plusSeconds(1)));

        List<IngestAdminAudit> recent = auditPort.listRecent(10);

        assertThat(recent).hasSize(2);
        assertThat(recent.get(0).jobId()).isEqualTo("job-2");
        assertThat(recent.get(0).actor()).isEqualTo("admin-token:1234abcd");
        assertThat(recent.get(1).clearedSteps()).isEqualTo(3);
        assertThat(recent.get(1).clientIp()).isEqualTo("127.0.0.1");
        assertThat(auditPort.listRecent(1)).hasSize(1);
    }
}
