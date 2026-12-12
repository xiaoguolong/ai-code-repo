package com.aicode.enterprise.domain.port;

import com.aicode.enterprise.domain.model.IngestAdminAudit;

import java.util.List;

/**
 * 入库运维审计端口（Week 34）。
 *
 * <p>记录管理动作（当前只有清空 prompt 原文），供合规追溯；写入失败不得影响主操作，
 * 由调用方保证（先落主操作，再尽力写审计）。</p>
 */
public interface IngestAdminAuditPort {

    /**
     * 写一条审计记录。
     *
     * @param audit 审计
     */
    void record(IngestAdminAudit audit);

    /**
     * @param limit 上限
     * @return 最近的管理动作（按时间倒序）
     */
    List<IngestAdminAudit> listRecent(int limit);
}
