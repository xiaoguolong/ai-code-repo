package com.aicode.enterprise.domain.model;

import java.time.Instant;

/**
 * 入库运维审计记录（Week 34，表 {@code ingest_admin_audit}）。
 *
 * <p>记录"谁在何时对哪个作业做了什么"：目前只有清空 prompt 原文一种动作。
 * {@code actor} 是运维令牌指纹（sha256 前 8 位），**不落原始令牌**。</p>
 *
 * @param auditId      审计 ID
 * @param action       动作（PURGE_PROMPT）
 * @param jobId        作业
 * @param actor        操作者（令牌指纹）
 * @param clientIp     来源 IP（可为空）
 * @param clearedSteps 清空的步骤数
 * @param createdAt    时间
 */
public record IngestAdminAudit(
        String auditId,
        String action,
        String jobId,
        String actor,
        String clientIp,
        int clearedSteps,
        Instant createdAt
) {

    /** 清空 prompt 原文的动作名。 */
    public static final String ACTION_PURGE_PROMPT = "PURGE_PROMPT";

    public IngestAdminAudit {
        action = action == null ? "" : action;
        jobId = jobId == null ? "" : jobId;
        actor = actor == null ? "" : actor;
        clientIp = clientIp == null ? "" : clientIp;
    }
}
