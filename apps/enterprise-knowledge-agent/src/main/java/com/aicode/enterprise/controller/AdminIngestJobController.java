package com.aicode.enterprise.controller;

import com.aicode.enterprise.application.PurgeIngestPromptUseCase;
import com.aicode.enterprise.dto.ApiResponse;
import com.aicode.enterprise.dto.IngestAdminAuditDto;
import com.aicode.enterprise.infrastructure.sso.AdminTokenGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 入库作业运维 API（Week 33，A1 运维令牌；Week 34 增加审计）。
 *
 * <p>仅 {@code X-Admin-Token}；提供"清空某作业 prompt 原文"的治理入口
 * （永久保留不等于不可删）与最近管理动作查询。令牌未配置时一律 403（fail closed）。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/ingest-jobs")
public class AdminIngestJobController {

    private final PurgeIngestPromptUseCase purgeUseCase;
    private final AdminTokenGuard tokenGuard;

    public AdminIngestJobController(PurgeIngestPromptUseCase purgeUseCase, AdminTokenGuard tokenGuard) {
        this.purgeUseCase = purgeUseCase;
        this.tokenGuard = tokenGuard;
    }

    /**
     * 清空某作业所有步骤的 prompt 原文，并落审计。
     *
     * @param token   运维令牌
     * @param jobId   作业
     * @param request 用于取来源 IP
     * @return 清空的步骤数
     */
    @DeleteMapping("/{jobId}/prompt")
    public ApiResponse<Integer> purgePrompt(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @PathVariable String jobId,
            HttpServletRequest request
    ) {
        tokenGuard.verify(token);
        return ApiResponse.success(purgeUseCase.purge(jobId, token, clientIp(request)));
    }

    /**
     * 最近的管理动作（清空 prompt 等）。
     *
     * @param token 运维令牌
     * @param limit 条数（1..100）
     * @return 审计记录
     */
    @GetMapping("/audit")
    public ApiResponse<List<IngestAdminAuditDto>> audit(
            @RequestHeader(value = "X-Admin-Token", required = false) String token,
            @RequestParam(defaultValue = "20") int limit
    ) {
        tokenGuard.verify(token);
        return ApiResponse.success(purgeUseCase.recentAudits(limit).stream()
                .map(IngestAdminAuditDto::from).toList());
    }

    /** 优先取代理头，其次 remoteAddr；不写日志。 */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr() == null ? "" : request.getRemoteAddr();
    }
}
