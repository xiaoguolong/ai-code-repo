package com.aicode.enterprise.infrastructure.persistence;

import com.aicode.enterprise.domain.model.IngestAdminAudit;
import com.aicode.enterprise.domain.port.IngestAdminAuditPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * 入库运维审计落库适配器（Week 34，表 {@code ingest_admin_audit}，迁移 V9）。
 *
 * <p>只存令牌指纹与来源 IP，**不存原始运维令牌**；查询按时间倒序取最近 N 条。</p>
 */
@Component
public class JdbcIngestAdminAuditAdapter implements IngestAdminAuditPort {

    private static final String COLUMNS = """
            SELECT audit_id, action, job_id, actor, client_ip, cleared_steps, created_at
            FROM ingest_admin_audit
            """;

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<IngestAdminAudit> mapper = new AuditRowMapper();

    public JdbcIngestAdminAuditAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void record(IngestAdminAudit audit) {
        jdbcTemplate.update("""
                        INSERT INTO ingest_admin_audit
                            (audit_id, action, job_id, actor, client_ip, cleared_steps, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                audit.auditId(), audit.action(), audit.jobId(), audit.actor(), audit.clientIp(),
                audit.clearedSteps(), Timestamp.from(audit.createdAt()));
    }

    @Override
    public List<IngestAdminAudit> listRecent(int limit) {
        return jdbcTemplate.query(
                COLUMNS + " ORDER BY created_at DESC, audit_id DESC LIMIT ?", mapper, Math.max(limit, 0));
    }

    /** ingest_admin_audit 行映射。 */
    private static final class AuditRowMapper implements RowMapper<IngestAdminAudit> {
        @Override
        public IngestAdminAudit mapRow(ResultSet rs, int rowNum) throws SQLException {
            Instant created = rs.getTimestamp("created_at").toInstant();
            return new IngestAdminAudit(
                    rs.getString("audit_id"),
                    rs.getString("action"),
                    rs.getString("job_id"),
                    rs.getString("actor"),
                    rs.getString("client_ip"),
                    rs.getInt("cleared_steps"),
                    created);
        }
    }
}
