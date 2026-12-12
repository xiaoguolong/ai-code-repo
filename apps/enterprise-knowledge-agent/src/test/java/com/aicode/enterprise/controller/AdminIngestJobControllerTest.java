package com.aicode.enterprise.controller;

import com.aicode.core.domain.exception.NotFoundException;
import com.aicode.enterprise.application.PurgeIngestPromptUseCase;
import com.aicode.enterprise.domain.model.IngestAdminAudit;
import com.aicode.enterprise.infrastructure.sso.AdminProperties;
import com.aicode.enterprise.infrastructure.sso.AdminTokenGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 入库运维端点 MVC 契约（Week 34）：令牌守卫、清空返回条数、审计查询、404。
 *
 * <p>standalone MockMvc，不启动 Spring 上下文；真实落库见
 * {@code JdbcIngestJobAdapterTest} / {@code JdbcIngestAdminAuditAdapterTest}。</p>
 */
class AdminIngestJobControllerTest {

    private static final String TOKEN = "test-admin-token";

    private PurgeIngestPromptUseCase useCase;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        useCase = mock(PurgeIngestPromptUseCase.class);
        AdminTokenGuard guard = new AdminTokenGuard(new AdminProperties(TOKEN));
        mockMvc = MockMvcBuilders
                .standaloneSetup(new AdminIngestJobController(useCase, guard))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void rejectsMissingOrWrongToken() throws Exception {
        mockMvc.perform(delete("/api/v1/admin/ingest-jobs/job-1/prompt"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/admin/ingest-jobs/audit").header("X-Admin-Token", "wrong"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void purgeReturnsClearedStepCount() throws Exception {
        when(useCase.purge(eq("job-1"), eq(TOKEN), anyString())).thenReturn(3);

        mockMvc.perform(delete("/api/v1/admin/ingest-jobs/job-1/prompt")
                        .header("X-Admin-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data").value(3));
    }

    @Test
    void purgeUnknownJobReturns404() throws Exception {
        when(useCase.purge(eq("missing"), eq(TOKEN), anyString()))
                .thenThrow(new NotFoundException("ingest job not found"));

        mockMvc.perform(delete("/api/v1/admin/ingest-jobs/missing/prompt")
                        .header("X-Admin-Token", TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void listsRecentAudits() throws Exception {
        when(useCase.recentAudits(20)).thenReturn(List.of(new IngestAdminAudit("a1",
                IngestAdminAudit.ACTION_PURGE_PROMPT, "job-1", "admin-token:1234abcd", "127.0.0.1",
                3, Instant.parse("2026-12-12T00:00:00Z"))));

        mockMvc.perform(get("/api/v1/admin/ingest-jobs/audit")
                        .header("X-Admin-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].jobId").value("job-1"))
                .andExpect(jsonPath("$.data[0].action").value("PURGE_PROMPT"))
                .andExpect(jsonPath("$.data[0].clearedSteps").value(3));
        verify(useCase).recentAudits(20);
    }
}
