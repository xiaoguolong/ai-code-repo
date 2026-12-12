package com.aicode.enterprise.infrastructure.persistence;

import com.aicode.enterprise.domain.model.IngestFailureCode;
import com.aicode.enterprise.domain.model.IngestFailureInfo;
import com.aicode.enterprise.domain.model.IngestJob;
import com.aicode.enterprise.domain.model.IngestJobBatch;
import com.aicode.enterprise.domain.model.IngestJobStatus;
import com.aicode.enterprise.domain.model.IngestJobStep;
import com.aicode.enterprise.domain.model.IngestStepKey;
import com.aicode.enterprise.domain.model.IngestStepStatus;
import com.aicode.enterprise.domain.port.IngestJobPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 入库作业/步骤落库适配器（Week 32，表 {@code ingest_job}/{@code ingest_job_step}，迁移 V8）。
 *
 * <p>步骤写入用「先 UPDATE 影响 0 行再 INSERT」：PostgreSQL 与 H2 的 upsert 语法不同
 * （与 {@link JdbcSsoUserLinkAdapter} 同口径）。Week 34 增加失败分类/延迟重试列
 * 与 {@code ingest_job_batch} 批次断点。</p>
 */
@Component
public class JdbcIngestJobAdapter implements IngestJobPort {

    private static final String JOB_COLUMNS = """
            SELECT job_id, kb_id, user_id, file_name, file_id, content_hash, status,
                   page_count, chunk_count, ocr_markdown, clean_markdown, document_id, error_message,
                   error_code, retry_count, retry_after_seconds, next_retry_at,
                   created_at, started_at, finished_at
            FROM ingest_job
            """;

    private static final String STEP_COLUMNS = """
            SELECT job_id, step_no, step_key, status, input_summary, output_summary,
                   prompt_version, prompt_text, prompt_tokens, completion_tokens,
                   duration_ms, error_message, created_at, updated_at
            FROM ingest_job_step
            """;

    private static final String BATCH_COLUMNS = """
            SELECT job_id, step_key, batch_no, page_from, page_to, page_count, markdown, created_at
            FROM ingest_job_batch
            """;

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<IngestJob> jobMapper = new IngestJobRowMapper();
    private final RowMapper<IngestJobStep> stepMapper = new IngestJobStepRowMapper();
    private final RowMapper<IngestJobBatch> batchMapper = new IngestJobBatchRowMapper();

    public JdbcIngestJobAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void create(IngestJob job) {
        jdbcTemplate.update("""
                        INSERT INTO ingest_job (job_id, kb_id, user_id, file_name, file_id, content_hash,
                                                status, page_count, chunk_count, ocr_markdown, clean_markdown,
                                                document_id, error_message, error_code, retry_count,
                                                retry_after_seconds, next_retry_at,
                                                created_at, started_at, finished_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                job.jobId(), job.kbId(), job.userId(), job.fileName(), job.fileId(), job.contentHash(),
                job.status().name(), job.pageCount(), job.chunkCount(), job.ocrMarkdown(), job.cleanMarkdown(),
                job.documentId(), job.errorMessage(), job.failure().code().name(), job.failure().retryCount(),
                toNullableSeconds(job.failure().retryAfterSeconds()), ts(job.failure().nextRetryAt()),
                ts(job.createdAt()), ts(job.startedAt()), ts(job.finishedAt()));
    }

    @Override
    public void update(IngestJob job) {
        jdbcTemplate.update("""
                        UPDATE ingest_job
                        SET file_id = ?, status = ?, page_count = ?, chunk_count = ?, ocr_markdown = ?,
                            clean_markdown = ?, document_id = ?, error_message = ?, error_code = ?,
                            retry_count = ?, retry_after_seconds = ?, next_retry_at = ?,
                            started_at = ?, finished_at = ?
                        WHERE job_id = ?
                        """,
                job.fileId(), job.status().name(), job.pageCount(), job.chunkCount(), job.ocrMarkdown(),
                job.cleanMarkdown(), job.documentId(), job.errorMessage(), job.failure().code().name(),
                job.failure().retryCount(), toNullableSeconds(job.failure().retryAfterSeconds()),
                ts(job.failure().nextRetryAt()), ts(job.startedAt()), ts(job.finishedAt()), job.jobId());
    }

    @Override
    public Optional<IngestJob> findById(String jobId) {
        return jdbcTemplate.query(JOB_COLUMNS + " WHERE job_id = ?", jobMapper, jobId)
                .stream().findFirst();
    }

    @Override
    public Optional<IngestJob> findByKbAndHash(long kbId, String contentHash) {
        return jdbcTemplate.query(
                        JOB_COLUMNS + " WHERE kb_id = ? AND content_hash = ?",
                        jobMapper, kbId, contentHash)
                .stream().findFirst();
    }

    @Override
    public List<IngestJob> listByKb(long kbId, int limit) {
        return jdbcTemplate.query(
                JOB_COLUMNS + " WHERE kb_id = ? ORDER BY created_at DESC, job_id DESC LIMIT ?",
                jobMapper, kbId, Math.max(limit, 0));
    }

    @Override
    public List<IngestJob> findDueRetries(Instant now, int limit) {
        return jdbcTemplate.query(
                JOB_COLUMNS + " WHERE status = 'FAILED' AND next_retry_at IS NOT NULL AND next_retry_at <= ?"
                        + " ORDER BY next_retry_at ASC LIMIT ?",
                jobMapper, ts(now), Math.max(limit, 0));
    }

    @Override
    public boolean resetForRetry(String jobId) {
        int updated = jdbcTemplate.update("""
                        UPDATE ingest_job
                        SET status = 'PENDING', error_message = '', error_code = '',
                            retry_after_seconds = NULL, next_retry_at = NULL, finished_at = NULL
                        WHERE job_id = ? AND status = 'FAILED' AND next_retry_at IS NOT NULL
                        """, jobId);
        return updated > 0;
    }

    @Override
    public void saveStep(IngestJobStep step) {
        int updated = jdbcTemplate.update("""
                        UPDATE ingest_job_step
                        SET status = ?, input_summary = ?, output_summary = ?, prompt_version = ?,
                            prompt_text = ?, prompt_tokens = ?, completion_tokens = ?,
                            duration_ms = ?, error_message = ?, updated_at = ?
                        WHERE job_id = ? AND step_no = ?
                        """,
                step.status().name(), step.inputSummary(), step.outputSummary(), step.promptVersion(),
                step.promptText(), step.promptTokens(), step.completionTokens(), step.durationMs(),
                step.errorMessage(), ts(step.updatedAt()), step.jobId(), step.stepNo());
        if (updated == 0) {
            jdbcTemplate.update("""
                            INSERT INTO ingest_job_step (job_id, step_no, step_key, status, input_summary,
                                output_summary, prompt_version, prompt_text, prompt_tokens, completion_tokens,
                                duration_ms, error_message, created_at, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    step.jobId(), step.stepNo(), step.key().apiKey(), step.status().name(),
                    step.inputSummary(), step.outputSummary(), step.promptVersion(), step.promptText(),
                    step.promptTokens(), step.completionTokens(), step.durationMs(), step.errorMessage(),
                    ts(step.createdAt()), ts(step.updatedAt()));
        }
    }

    @Override
    public List<IngestJobStep> listSteps(String jobId) {
        return jdbcTemplate.query(
                STEP_COLUMNS + " WHERE job_id = ? ORDER BY step_no ASC", stepMapper, jobId);
    }

    @Override
    public void saveBatch(IngestJobBatch batch) {
        int updated = jdbcTemplate.update("""
                        UPDATE ingest_job_batch
                        SET page_from = ?, page_to = ?, page_count = ?, markdown = ?, created_at = ?
                        WHERE job_id = ? AND step_key = ? AND batch_no = ?
                        """,
                batch.pageFrom(), batch.pageTo(), batch.pageCount(), batch.markdown(), ts(batch.createdAt()),
                batch.jobId(), batch.key().apiKey(), batch.batchNo());
        if (updated == 0) {
            jdbcTemplate.update("""
                            INSERT INTO ingest_job_batch (job_id, step_key, batch_no, page_from, page_to,
                                page_count, markdown, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    batch.jobId(), batch.key().apiKey(), batch.batchNo(), batch.pageFrom(), batch.pageTo(),
                    batch.pageCount(), batch.markdown(), ts(batch.createdAt()));
        }
    }

    @Override
    public List<IngestJobBatch> listBatches(String jobId, IngestStepKey key) {
        return jdbcTemplate.query(
                BATCH_COLUMNS + " WHERE job_id = ? AND step_key = ? ORDER BY batch_no ASC",
                batchMapper, jobId, key.apiKey());
    }

    @Override
    public int deleteBatches(String jobId) {
        return jdbcTemplate.update("DELETE FROM ingest_job_batch WHERE job_id = ?", jobId);
    }

    @Override
    public int failUnfinished(String reason) {
        return jdbcTemplate.update("""
                        UPDATE ingest_job
                        SET status = 'FAILED', error_message = ?, error_code = 'INTERNAL',
                            next_retry_at = NULL, finished_at = CURRENT_TIMESTAMP
                        WHERE status IN ('RUNNING', 'PENDING')
                        """, reason);
    }

    @Override
    public int clearPrompt(String jobId) {
        return jdbcTemplate.update(
                "UPDATE ingest_job_step SET prompt_text = '' WHERE job_id = ? AND prompt_text <> ''",
                jobId);
    }

    /**
     * 把"0 表示未知"映射为 NULL，避免把 0 当真实建议写进库。
     *
     * @param seconds 秒数（0=未知）
     * @return 可空整数
     */
    private static Integer toNullableSeconds(long seconds) {
        return seconds <= 0 ? null : (int) Math.min(seconds, Integer.MAX_VALUE);
    }
    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** ingest_job 行映射。 */
    private static final class IngestJobRowMapper implements RowMapper<IngestJob> {
        @Override
        public IngestJob mapRow(ResultSet rs, int rowNum) throws SQLException {
            // wasNull() 只反映最近一次读取，必须先取 retry_after_seconds 再判断
            int retryAfterRaw = rs.getInt("retry_after_seconds");
            long retryAfter = rs.wasNull() ? 0 : retryAfterRaw;
            int retryCount = rs.getInt("retry_count");
            IngestFailureInfo failure = new IngestFailureInfo(
                    IngestFailureCode.fromStored(rs.getString("error_code")),
                    retryCount,
                    retryAfter,
                    instant(rs.getTimestamp("next_retry_at")));
            return new IngestJob(
                    rs.getString("job_id"),
                    rs.getLong("kb_id"),
                    rs.getLong("user_id"),
                    rs.getString("file_name"),
                    rs.getString("file_id"),
                    rs.getString("content_hash"),
                    IngestJobStatus.valueOf(rs.getString("status")),
                    rs.getInt("page_count"),
                    rs.getInt("chunk_count"),
                    rs.getString("ocr_markdown"),
                    rs.getString("clean_markdown"),
                    rs.getString("document_id"),
                    rs.getString("error_message"),
                    instant(rs.getTimestamp("created_at")),
                    instant(rs.getTimestamp("started_at")),
                    instant(rs.getTimestamp("finished_at")),
                    failure);
        }
    }

    /** ingest_job_step 行映射。 */
    private static final class IngestJobStepRowMapper implements RowMapper<IngestJobStep> {
        @Override
        public IngestJobStep mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new IngestJobStep(
                    rs.getString("job_id"),
                    rs.getInt("step_no"),
                    IngestStepKey.fromKey(rs.getString("step_key")),
                    IngestStepStatus.valueOf(rs.getString("status")),
                    rs.getString("input_summary"),
                    rs.getString("output_summary"),
                    rs.getString("prompt_version"),
                    rs.getString("prompt_text"),
                    rs.getInt("prompt_tokens"),
                    rs.getInt("completion_tokens"),
                    rs.getLong("duration_ms"),
                    rs.getString("error_message"),
                    instant(rs.getTimestamp("created_at")),
                    instant(rs.getTimestamp("updated_at")));
        }
    }

    /** ingest_job_batch 行映射。 */
    private static final class IngestJobBatchRowMapper implements RowMapper<IngestJobBatch> {
        @Override
        public IngestJobBatch mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new IngestJobBatch(
                    rs.getString("job_id"),
                    IngestStepKey.fromKey(rs.getString("step_key")),
                    rs.getInt("batch_no"),
                    rs.getInt("page_from"),
                    rs.getInt("page_to"),
                    rs.getInt("page_count"),
                    rs.getString("markdown"),
                    instant(rs.getTimestamp("created_at")));
        }
    }
}
