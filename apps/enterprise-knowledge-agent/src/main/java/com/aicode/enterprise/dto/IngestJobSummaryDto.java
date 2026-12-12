package com.aicode.enterprise.dto;

import com.aicode.enterprise.domain.model.IngestFailureCode;
import com.aicode.enterprise.domain.model.IngestJob;

import java.time.Instant;

/**
 * 入库作业列表项。
 *
 * @param jobId            作业 ID
 * @param fileName         文件名
 * @param status           状态
 * @param pageCount        页数
 * @param chunkCount       切片数
 * @param documentId       文档 ID
 * @param errorCode        失败分类（Week 34；空=无失败）
 * @param errorMessage     失败原因
 * @param retryCount       已消耗的自动重试次数
 * @param retryAfterSeconds 厂商建议等待秒数（0=未给出）
 * @param nextRetryAt      下次自动重试时间（null=不再自动重试）
 * @param createdAt        创建时间
 * @param finishedAt       完成时间
 */
public record IngestJobSummaryDto(
        String jobId,
        String fileName,
        String status,
        int pageCount,
        int chunkCount,
        String documentId,
        String errorCode,
        String errorMessage,
        int retryCount,
        long retryAfterSeconds,
        Instant nextRetryAt,
        Instant createdAt,
        Instant finishedAt
) {

    /**
     * @param job 作业
     * @return DTO
     */
    public static IngestJobSummaryDto from(IngestJob job) {
        String errorCode = job.failure().code() == IngestFailureCode.NONE
                ? "" : job.failure().code().name();
        return new IngestJobSummaryDto(job.jobId(), job.fileName(), job.status().name(), job.pageCount(),
                job.chunkCount(), job.documentId(), errorCode, job.errorMessage(),
                job.failure().retryCount(), job.failure().retryAfterSeconds(), job.failure().nextRetryAt(),
                job.createdAt(), job.finishedAt());
    }
}
