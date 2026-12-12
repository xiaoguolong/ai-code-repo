package com.aicode.enterprise.dto;

import com.aicode.enterprise.domain.model.IngestAdminAudit;

import java.time.Instant;

/**
 * 运维审计记录（Week 34）。
 *
 * @param auditId      审计 ID
 * @param action       动作
 * @param jobId        作业
 * @param actor        操作者（令牌指纹）
 * @param clientIp     来源 IP
 * @param clearedSteps 清空的步骤数
 * @param createdAt    时间
 */
public record IngestAdminAuditDto(
        String auditId,
        String action,
        String jobId,
        String actor,
        String clientIp,
        int clearedSteps,
        Instant createdAt
) {

    /**
     * @param audit 领域对象
     * @return DTO
     */
    public static IngestAdminAuditDto from(IngestAdminAudit audit) {
        return new IngestAdminAuditDto(audit.auditId(), audit.action(), audit.jobId(), audit.actor(),
                audit.clientIp(), audit.clearedSteps(), audit.createdAt());
    }
}
