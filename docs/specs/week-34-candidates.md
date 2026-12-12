# Week 34 候选（2026-12-12 记录）

> 来源：W33 真机 429（千帆 OCR 配额耗尽）复盘 + 用户确认"DeepSeek 不能兜底向量/OCR"。
> 状态：候选，未排期。确认后升格为 `docs/specs/week-34.md`。

## 1. 额度耗尽：清晰报错 + 延迟重试（主候选）

**问题**：当前 429 被当作普通失败：作业 `FAILED`，`error_message="OCR HTTP 429"`，
页面只有"从失败步重试"；用户不知道是额度问题、也不知道何时能再试。
20 页作业连续 3 轮重试都卡在同一处，只能人工等待。

**目标**：

1. **失败分类**：把厂商 429 / 配额错误识别为 `QUOTA_EXHAUSTED`（而不是通用 `OCR_FAILED`），
   落 `ingest_job.error_code` + `retry_after`（能解析 `Retry-After` 就用，否则默认 30 分钟）；
2. **延迟重试**：作业失败后进入延迟队列（5m → 15m → 1h，最多 3 次），到点自动重跑；
   仍失败则停在 `FAILED` 并保留 `next_retry_at`，不无限重试；
3. **页面提示**：企业页节点抽屉显示"上游额度不足，已安排在 HH:mm 自动重试"，
   管理员可手动"立即重试"；
4. **指标**：`ingest_quota_exhausted_total{provider}`、`ingest_retry_scheduled`，
   便于 Grafana 看额度耗尽频率；
5. **不静默降级**：向量/OCR 不在失败时切换到语义不同的实现（hashing 向量会污染检索）；
   备用供应商只做**显式配置切换**。

**验收**：模拟 429 → 作业 `FAILED` 且 `error_code=QUOTA_EXHAUSTED`、`next_retry_at` 有值；
到点自动重跑并成功（假 OCR 第一次 429、第二次成功）；页面展示重试时间；指标可查。

**工作量**：约 2 天（后端队列 + 字段 + 前端提示 + 指标）。

## 2. 备用供应商（可选，非 DeepSeek）

- **向量**：本地 `BGE-large-zh-v1.5`（1024 维，同维度不用改 pgvector 列）或第二家 embedding；
  换模型必须**重建索引**，所以只做显式切换 + 重建任务，不做自动兜底；
- **OCR**：第二家 OCR（百度/腾讯/阿里云）或本地 PaddleOCR 服务，适配器的 `ocr.provider` 切换；
- **明确排除 DeepSeek**：实测 `/embeddings` 404、且纯文本模型不能读图（W33 已记录）。

## 3. W33 遗留 P1

1. **按批续跑**：现在 OCR 整步重试会重跑已成功批次；改成"已成功批跳过"（批次结果落 step 明细）；
2. `INGEST_CLEAN_MODEL` 生产默认改 `deepseek-chat`（W33 只做了可配，云端仍空=deepseek-v4-pro）；
3. prompt 清理接口的**审计日志**（谁在何时清了哪个 Job）；
4. platform 绑定页 admin 的「导入绑定」操作指引（operator 提示已加）。

## 4. 其他候选（更远）

- Dify 式**可编辑节点/单步重跑**（当前只读节点视图）；
- 知识库**分块预览/编辑/重建**（W33 只做了只读分块列表）；
- 多租户/科室级授权、TLS、容器化（触发条件未到）。
