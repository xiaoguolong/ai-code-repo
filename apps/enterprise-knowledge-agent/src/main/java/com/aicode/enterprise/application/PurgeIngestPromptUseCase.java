package com.aicode.enterprise.application;

import com.aicode.core.domain.exception.NotFoundException;
import com.aicode.enterprise.domain.model.IngestAdminAudit;
import com.aicode.enterprise.domain.port.IngestAdminAuditPort;
import com.aicode.enterprise.domain.port.IngestJobPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * 清空某作业 prompt 原文的运维用例（Week 33 引入，Week 34 补审计）。
 *
 * <p>只清 {@code ingest_job_step.prompt_text}，保留 token/耗时/版本；
 * 每次操作写一条 {@code ingest_admin_audit}（actor 为令牌 sha256 前 8 位），
 * 并打 WARN 日志，满足"谁在何时清了哪个 Job"的追溯要求。</p>
 */
@Service
public class PurgeIngestPromptUseCase {

    private static final Logger log = LoggerFactory.getLogger(PurgeIngestPromptUseCase.class);

    /** 审计里 actor 的前缀，便于区分其它管理动作。 */
    private static final String ACTOR_PREFIX = "admin-token:";

    private final IngestJobPort ingestJobPort;
    private final IngestAdminAuditPort auditPort;
    private final Clock clock;

    public PurgeIngestPromptUseCase(
            IngestJobPort ingestJobPort,
            IngestAdminAuditPort auditPort,
            Clock clock
    ) {
        this.ingestJobPort = ingestJobPort;
        this.auditPort = auditPort;
        this.clock = clock;
    }

    /**
     * 清空并审计。
     *
     * @param jobId      作业
     * @param adminToken 运维令牌原始值（只用于算指纹，不落库、不写日志）
     * @param clientIp   来源 IP（可空）
     * @return 清空的步骤数
     * @throws NotFoundException 作业不存在
     */
    public int purge(String jobId, String adminToken, String clientIp) {
        ingestJobPort.findById(jobId)
                .orElseThrow(() -> new NotFoundException("ingest job not found"));
        int cleared = ingestJobPort.clearPrompt(jobId);
        String actor = ACTOR_PREFIX + fingerprint(adminToken);
        auditPort.record(new IngestAdminAudit(UUID.randomUUID().toString(),
                IngestAdminAudit.ACTION_PURGE_PROMPT, jobId, actor, clientIp, cleared, clock.instant()));
        log.warn("[ingest-admin] 清空 prompt：job={} clearedSteps={} actor={} ip={}",
                jobId, cleared, actor, clientIp);
        return cleared;
    }

    /**
     * 最近的管理动作。
     *
     * @param limit 条数（1..100）
     * @return 按时间倒序
     */
    public List<IngestAdminAudit> recentAudits(int limit) {
        return auditPort.listRecent(Math.min(Math.max(limit, 1), 100));
    }

    /**
     * 令牌指纹：sha256 前 8 位十六进制。空令牌返回 "unset"。
     *
     * @param token 原始令牌
     * @return 指纹（不含原始值）
     */
    static String fingerprint(String token) {
        if (token == null || token.isBlank()) {
            return "unset";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }
}
