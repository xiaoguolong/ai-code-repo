package com.aicode.enterprise.domain.port;

import com.aicode.enterprise.domain.model.IngestJob;
import com.aicode.enterprise.domain.model.IngestJobBatch;
import com.aicode.enterprise.domain.model.IngestJobStep;
import com.aicode.enterprise.domain.model.IngestStepKey;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 入库作业与步骤的持久化端口（Week 32）。
 *
 * <p>作业与步骤分两次写：先建 Job（PENDING），再逐条 upsert Step；步骤更新必须幂等
 * （主键 job_id + step_no）。Week 34 增加延迟重试查询与 OCR 批次断点。</p>
 */
public interface IngestJobPort {

    /**
     * 新建作业（PENDING）。重复的 (kbId, contentHash) 由唯一索引拒绝，调用方应先查。
     *
     * @param job 作业
     */
    void create(IngestJob job);

    /**
     * 更新作业（状态/OCR 产物/计数/错误/重试元数据）。
     *
     * @param job 作业
     */
    void update(IngestJob job);

    /**
     * @param jobId 作业 ID
     * @return 作业
     */
    Optional<IngestJob> findById(String jobId);

    /**
     * 幂等查询：同一知识库下内容相同的历史作业。
     *
     * @param kbId        知识库
     * @param contentHash sha256
     * @return 作业
     */
    Optional<IngestJob> findByKbAndHash(long kbId, String contentHash);

    /**
     * @param kbId  知识库
     * @param limit 上限
     * @return 最近的作业（按创建时间倒序）
     */
    List<IngestJob> listByKb(long kbId, int limit);

    /**
     * 到点可自动重试的作业：{@code status='FAILED' AND next_retry_at <= now}。
     *
     * @param now   当前时间
     * @param limit 单次扫描上限
     * @return 按 next_retry_at 升序
     */
    List<IngestJob> findDueRetries(Instant now, int limit);

    /**
     * 原子地把"已排期"的失败作业置回 PENDING 并清空排期。
     *
     * <p>条件更新（{@code status='FAILED' AND next_retry_at IS NOT NULL}）保证扫描器
     * 与人工重试并发时只有一方成功。</p>
     *
     * @param jobId 作业
     * @return true=本次拿到了执行权
     */
    boolean resetForRetry(String jobId);

    /**
     * 插入或更新步骤（job_id + step_no 主键）。
     *
     * @param step 步骤
     */
    void saveStep(IngestJobStep step);

    /**
     * @param jobId 作业
     * @return 按 step_no 升序的步骤
     */
    List<IngestJobStep> listSteps(String jobId);

    /**
     * 保存一个成功的 OCR 批次（断点续跑用，主键 job_id + step_key + batch_no）。
     *
     * @param batch 批次
     */
    void saveBatch(IngestJobBatch batch);

    /**
     * @param jobId 作业
     * @param key   步骤
     * @return 已保存的成功批次（按批序号升序）
     */
    List<IngestJobBatch> listBatches(String jobId, IngestStepKey key);

    /**
     * 删除某作业的全部批次断点（OCR 整步成功后调用，避免重复占用空间）。
     *
     * @param jobId 作业
     * @return 删除行数
     */
    int deleteBatches(String jobId);

    /**
     * 启动恢复：把遗留的 RUNNING/PENDING 置 FAILED。
     *
     * @param reason 失败原因（写入 error_message）
     * @return 受影响行数
     */
    int failUnfinished(String reason);

    /**
     * 清空某作业所有步骤的 prompt 原文（保留 token/耗时/版本）。
     *
     * @param jobId 作业
     * @return 清空的步骤数
     */
    int clearPrompt(String jobId);
}
