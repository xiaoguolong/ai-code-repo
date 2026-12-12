package com.aicode.enterprise.domain.model;

import java.time.Instant;

/**
 * OCR 批次断点（Week 34，表 {@code ingest_job_batch}）。
 *
 * <p>只记录**已成功**的批次：整步失败后重试时按「批序号 + 页区间」复用，
 * 不再重跑已成功的批次（W33 P1）。页区间不一致（改了 {@code ingest.ocr-batch-pages}）
 * 视为不可复用，避免拼接错位。</p>
 *
 * @param jobId     作业
 * @param key       步骤（当前只有 OCR）
 * @param batchNo   批序号（1 起）
 * @param pageFrom  该批起始页（1 起，含）
 * @param pageTo    该批结束页（含）
 * @param pageCount 厂商返回的该批页数
 * @param markdown  该批 OCR 合并文本
 * @param createdAt 落库时间
 */
public record IngestJobBatch(
        String jobId,
        IngestStepKey key,
        int batchNo,
        int pageFrom,
        int pageTo,
        int pageCount,
        String markdown,
        Instant createdAt
) {

    public IngestJobBatch {
        markdown = markdown == null ? "" : markdown;
    }

    /**
     * @param pageFrom 本批起始页
     * @param pageTo   本批结束页
     * @return 页区间是否与当前拆分一致（可复用）
     */
    public boolean matchesRange(int pageFrom, int pageTo) {
        return this.pageFrom == pageFrom && this.pageTo == pageTo && !markdown.isBlank();
    }
}
