package com.aicode.enterprise.application;

import com.aicode.core.domain.exception.OcrQuotaExceededException;
import com.aicode.core.domain.model.ChatMessage;
import com.aicode.core.domain.model.ChatOptions;
import com.aicode.core.domain.model.ChatResult;
import com.aicode.core.domain.model.DocumentChunk;
import com.aicode.core.domain.model.FileContent;
import com.aicode.core.domain.model.FileReference;
import com.aicode.core.domain.model.FinishReason;
import com.aicode.core.domain.model.OcrFileType;
import com.aicode.core.domain.model.OcrResult;
import com.aicode.core.domain.model.PromptDescriptor;
import com.aicode.core.domain.model.PromptTemplate;
import com.aicode.core.domain.model.StorageType;
import com.aicode.core.domain.model.TokenUsage;
import com.aicode.core.domain.model.ToolDefinition;
import com.aicode.core.domain.model.VectorSearchHit;
import com.aicode.core.domain.port.ChatModelPort;
import com.aicode.core.domain.port.DocumentOcrPort;
import com.aicode.core.domain.port.EmbeddingModelPort;
import com.aicode.core.domain.port.FileStoragePort;
import com.aicode.core.domain.port.PromptTemplatePort;
import com.aicode.core.domain.port.VectorStorePort;
import com.aicode.core.infrastructure.config.OcrProperties;
import com.aicode.enterprise.domain.model.DocumentMetadata;
import com.aicode.enterprise.domain.model.IngestFailureCode;
import com.aicode.enterprise.domain.model.IngestJob;
import com.aicode.enterprise.domain.model.IngestJobBatch;
import com.aicode.enterprise.domain.model.IngestJobStatus;
import com.aicode.enterprise.domain.model.IngestJobStep;
import com.aicode.enterprise.domain.model.IngestStepKey;
import com.aicode.enterprise.domain.model.IngestStepStatus;
import com.aicode.enterprise.domain.port.DocumentPort;
import com.aicode.enterprise.domain.port.IngestJobPort;
import com.aicode.enterprise.infrastructure.config.IngestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 入库流水线测试（全假实现，不连 DB/网络）。
 *
 * <p>Week 34 覆盖：额度分类与延迟重试排期、重试预算、人工重试清零、按批续跑。</p>
 */
class IngestPipelineTest {

    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");

    private FakeJobs jobs;
    private FakeOcr ocr;
    private FakeChat chat;
    private FakeDocuments documents;
    private FakeVectors vectors;
    private IngestProperties properties;
    private MutableClock clock;
    private SimpleMeterRegistry meterRegistry;
    private IngestPipeline pipeline;

    @BeforeEach
    void setUp() {
        jobs = new FakeJobs();
        ocr = new FakeOcr();
        chat = new FakeChat();
        documents = new FakeDocuments();
        vectors = new FakeVectors();
        properties = new IngestProperties();
        clock = new MutableClock(NOW);
        meterRegistry = new SimpleMeterRegistry();
        pipeline = pipelineWith(new FakeFiles());
    }

    private IngestPipeline pipelineWith(FakeFiles files) {
        return new IngestPipeline(
                jobs, files, ocr, new com.aicode.core.domain.OcrMarkdownImageProcessor(null, files, null),
                chat, new FakePrompts(), documents, text -> new float[]{0.1f, 0.2f}, vectors,
                new RagRuntimeConfig(4, 500, 50), new ChatRuntimeConfig("fake-model", 0.2, 256),
                properties, new com.aicode.enterprise.infrastructure.ocr.PdfPageSplitter(),
                meterRegistry, clock,
                new OcrProperties("qianfan", "http://localhost", "key", "paddleocr-vl-0.9b", 120));
    }

    @Test
    void retriesOcrBeforeFailing() {
        ocr.failuresRemaining = 2;
        jobs.create(IngestJob.pending("j8", 1L, 2L, "guide.pdf", "hash-8", NOW).withFile("f1"));

        pipeline.run("j8");

        assertThat(jobs.findById("j8").orElseThrow().status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(ocr.calls).isEqualTo(3);
    }

    @Test
    void usesConfiguredCleanModel() {
        properties.setCleanModel("deepseek-chat");
        jobs.create(IngestJob.pending("j7", 1L, 2L, "guide.pdf", "hash-7", NOW).withFile("f1"));

        pipeline.run("j7");

        assertThat(chat.lastModel).isEqualTo("deepseek-chat");
    }

    @Test
    void splitsTwentyPagePdfIntoBatchesOfEight() {
        pipeline = pipelineWith(new FakeFiles(20));
        jobs.create(IngestJob.pending("j6", 1L, 2L, "big.pdf", "hash-6", NOW).withFile("f1"));

        pipeline.run("j6");

        IngestJob job = jobs.findById("j6").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(job.pageCount()).isEqualTo(20);
        assertThat(ocr.calls).isEqualTo(3);
        assertThat(jobs.listSteps("j6"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::outputSummary).asString()
                .contains("分批=3");
    }

    @Test
    void runsAllStepsAndStoresPromptAndTokens() {
        jobs.create(IngestJob.pending("j1", 1L, 2L, "guide.pdf", "hash-1", NOW).withFile("f1"));

        pipeline.run("j1");

        IngestJob job = jobs.findById("j1").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(job.pageCount()).isEqualTo(2);
        assertThat(job.chunkCount()).isPositive();
        assertThat(job.documentId()).isEqualTo("ingest-j1");
        assertThat(documents.created).hasSize(1);
        assertThat(vectors.puts).isEqualTo(job.chunkCount());

        List<IngestJobStep> steps = jobs.listSteps("j1");
        assertThat(steps).hasSize(6);
        assertThat(steps).extracting(IngestJobStep::key).containsExactly(
                IngestStepKey.UPLOAD, IngestStepKey.OCR, IngestStepKey.CLEAN,
                IngestStepKey.CHUNK, IngestStepKey.EMBED, IngestStepKey.INDEX);
        assertThat(steps).allMatch(step -> step.status() == IngestStepStatus.SUCCEEDED);
        IngestJobStep clean = steps.get(2);
        assertThat(clean.promptText()).isEqualTo("CLEAN-PROMPT");
        assertThat(clean.promptVersion()).isEqualTo("v1");
        assertThat(clean.promptTokens()).isEqualTo(12);
        assertThat(clean.completionTokens()).isEqualTo(34);
    }

    @Test
    void skipsOcrOnRetryWhenMarkdownAlreadySaved() {
        jobs.create(IngestJob.pending("j2", 1L, 2L, "scan.pdf", "hash-2", NOW)
                .withFile("f1").withOcr(3, "# 已有 OCR 文本"));
        jobs.update(jobs.findById("j2").orElseThrow().failed("previous failure", NOW));

        assertThat(pipeline.retry("j2")).isTrue();
        pipeline.run("j2");

        assertThat(jobs.findById("j2").orElseThrow().status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(ocr.calls).isZero();
        assertThat(jobs.listSteps("j2"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::status).isEqualTo(IngestStepStatus.SKIPPED);
    }

    @Test
    void marksJobFailedWhenOcrFails() {
        ocr.failure = new IllegalStateException("OCR HTTP 500");
        jobs.create(IngestJob.pending("j3", 1L, 2L, "bad.pdf", "hash-3", NOW).withFile("f1"));

        pipeline.run("j3");

        IngestJob job = jobs.findById("j3").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.FAILED);
        assertThat(job.errorMessage()).contains("OCR HTTP 500");
        assertThat(job.failure().code()).isEqualTo(IngestFailureCode.INTERNAL);
        assertThat(job.failure().nextRetryAt()).isNull();
        assertThat(jobs.listSteps("j3"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::status).isEqualTo(IngestStepStatus.FAILED);
    }

    @Test
    void doesNothingWhenJobCancelledBeforeRun() {
        jobs.create(IngestJob.pending("j4", 1L, 2L, "c.pdf", "hash-4", NOW).withFile("f1"));

        assertThat(pipeline.cancel("j4")).isTrue();
        pipeline.run("j4");

        assertThat(jobs.findById("j4").orElseThrow().status()).isEqualTo(IngestJobStatus.CANCELLED);
        assertThat(jobs.listSteps("j4")).isEmpty();
        assertThat(ocr.calls).isZero();
    }

    @Test
    void reprocessSkipsOcrAndRebuildsChunks() {
        jobs.create(IngestJob.pending("j5", 1L, 2L, "guide.pdf", "hash-5", NOW)
                .withFile("f1").withOcr(2, "# 旧 OCR 文本"));
        jobs.update(jobs.findById("j5").orElseThrow().succeeded("ingest-j5", 1, NOW));
        documents.created.add(new DocumentMetadata("ingest-j5", 1L, "guide.pdf", 1, NOW));

        assertThat(pipeline.reprocess("j5")).isTrue();
        pipeline.run("j5");

        assertThat(ocr.calls).isZero();
        assertThat(jobs.findById("j5").orElseThrow().status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(jobs.listSteps("j5"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::status).isEqualTo(IngestStepStatus.SKIPPED);
        assertThat(documents.created).hasSize(1);
        assertThat(documents.created.get(0).documentId()).isEqualTo("ingest-j5");
    }

    // ---------- Week 34：额度耗尽与延迟重试 ----------

    @Test
    void classifiesQuotaFailureAndSchedulesRetry() {
        ocr.quotaFailuresRemaining = 10;
        ocr.retryAfterSeconds = 1200;
        jobs.create(IngestJob.pending("q1", 1L, 2L, "guide.pdf", "hash-q1", NOW).withFile("f1"));

        pipeline.run("q1");

        IngestJob job = jobs.findById("q1").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.FAILED);
        assertThat(job.failure().code()).isEqualTo(IngestFailureCode.QUOTA_EXHAUSTED);
        assertThat(job.failure().retryCount()).isEqualTo(1);
        assertThat(job.failure().retryAfterSeconds()).isEqualTo(1200);
        assertThat(job.failure().nextRetryAt()).isEqualTo(NOW.plusSeconds(1200));
        assertThat(ocr.calls).isEqualTo(1);
        assertThat(meterRegistry.find("ingest.quota.exhausted").tag("provider", "qianfan").counter().count())
                .isEqualTo(1.0);
        assertThat(meterRegistry.find("ingest.retry.scheduled").tag("attempt", "1").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void usesBackoffScheduleWhenVendorGivesNoRetryAfter() {
        ocr.quotaFailuresRemaining = 10;
        jobs.create(IngestJob.pending("q2", 1L, 2L, "guide.pdf", "hash-q2", NOW).withFile("f1"));

        pipeline.run("q2");

        IngestJob job = jobs.findById("q2").orElseThrow();
        assertThat(job.failure().retryAfterSeconds()).isZero();
        assertThat(job.failure().nextRetryAt()).isEqualTo(NOW.plusSeconds(5 * 60));
    }

    @Test
    void autoRetryRunsJobAgainWhenDueAndSucceeds() {
        ocr.quotaFailuresRemaining = 1;
        jobs.create(IngestJob.pending("q3", 1L, 2L, "guide.pdf", "hash-q3", NOW).withFile("f1"));

        pipeline.run("q3");
        assertThat(jobs.findById("q3").orElseThrow().status()).isEqualTo(IngestJobStatus.FAILED);

        RetryDueIngestJobsUseCase retryUseCase = new RetryDueIngestJobsUseCase(
                jobs, pipeline, jobId -> pipeline.run(jobId), properties, clock);
        clock.advance(Duration.ofMinutes(6));
        int launched = retryUseCase.runDue();

        IngestJob job = jobs.findById("q3").orElseThrow();
        assertThat(launched).isEqualTo(1);
        assertThat(job.status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(job.failure().code()).isEqualTo(IngestFailureCode.NONE);
        assertThat(job.failure().nextRetryAt()).isNull();
        assertThat(job.failure().retryCount()).isEqualTo(1);
        assertThat(ocr.calls).isEqualTo(2);
    }

    @Test
    void stopsAutoRetryWhenBudgetExhausted() {
        properties.setRetryMaxAttempts(1);
        ocr.quotaFailuresRemaining = 10;
        jobs.create(IngestJob.pending("q4", 1L, 2L, "guide.pdf", "hash-q4", NOW).withFile("f1"));

        pipeline.run("q4");
        IngestJob first = jobs.findById("q4").orElseThrow();
        assertThat(first.failure().retryCount()).isEqualTo(1);
        assertThat(first.failure().nextRetryAt()).isNotNull();

        RetryDueIngestJobsUseCase retryUseCase = new RetryDueIngestJobsUseCase(
                jobs, pipeline, jobId -> pipeline.run(jobId), properties, clock);
        clock.advance(Duration.ofMinutes(6));
        retryUseCase.runDue();

        IngestJob second = jobs.findById("q4").orElseThrow();
        assertThat(second.status()).isEqualTo(IngestJobStatus.FAILED);
        assertThat(second.failure().retryCount()).isEqualTo(1);
        assertThat(second.failure().nextRetryAt()).isNull();
    }

    @Test
    void manualRetryResetsRetryBudgetAndSchedule() {
        ocr.quotaFailuresRemaining = 10;
        jobs.create(IngestJob.pending("q5", 1L, 2L, "guide.pdf", "hash-q5", NOW).withFile("f1"));
        pipeline.run("q5");

        assertThat(pipeline.retry("q5")).isTrue();

        IngestJob job = jobs.findById("q5").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.PENDING);
        assertThat(job.failure().retryCount()).isZero();
        assertThat(job.failure().nextRetryAt()).isNull();
        assertThat(job.errorMessage()).isEmpty();
    }

    @Test
    void reusesSuccessfulOcrBatchesOnRetry() {
        // 第 3 批连续 3 次 500（批内重试耗尽）→ 整步失败，前 2 批已落断点
        ocr.failCalls.addAll(List.of(3, 4, 5));
        pipeline = pipelineWith(new FakeFiles(20));
        jobs.create(IngestJob.pending("q6", 1L, 2L, "big.pdf", "hash-q6", NOW).withFile("f1"));

        pipeline.run("q6");
        assertThat(jobs.findById("q6").orElseThrow().status()).isEqualTo(IngestJobStatus.FAILED);
        assertThat(jobs.listBatches("q6", IngestStepKey.OCR)).hasSize(2);
        assertThat(ocr.calls).isEqualTo(5);

        ocr.failCalls.clear();
        assertThat(pipeline.retry("q6")).isTrue();
        pipeline.run("q6");

        IngestJob job = jobs.findById("q6").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(job.pageCount()).isEqualTo(20);
        assertThat(ocr.calls).isEqualTo(6);
        assertThat(jobs.listSteps("q6"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::outputSummary).asString()
                .contains("复用批次=2");
        assertThat(jobs.listBatches("q6", IngestStepKey.OCR)).isEmpty();
    }

    @Test
    void ignoresStoredBatchesWhenPageRangeChanged() {
        ocr.failCalls.addAll(List.of(3, 4, 5));
        pipeline = pipelineWith(new FakeFiles(20));
        jobs.create(IngestJob.pending("q7", 1L, 2L, "big.pdf", "hash-q7", NOW).withFile("f1"));
        pipeline.run("q7");

        ocr.failCalls.clear();
        properties.setOcrBatchPages(5);
        assertThat(pipeline.retry("q7")).isTrue();
        pipeline.run("q7");

        IngestJob job = jobs.findById("q7").orElseThrow();
        assertThat(job.status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(job.pageCount()).isEqualTo(20);
        assertThat(jobs.listSteps("q7"))
                .filteredOn(step -> step.key() == IngestStepKey.OCR)
                .singleElement()
                .extracting(IngestJobStep::outputSummary).asString()
                .contains("复用批次=0");
    }

    @Test
    void persistsOcrMarkdownSoLaterFailuresSkipOcrOnRetry() {
        chat.failure = new IllegalStateException("模型不可用");
        jobs.create(IngestJob.pending("q8", 1L, 2L, "guide.pdf", "hash-q8", NOW).withFile("f1"));

        pipeline.run("q8");

        IngestJob failed = jobs.findById("q8").orElseThrow();
        assertThat(failed.status()).isEqualTo(IngestJobStatus.FAILED);
        assertThat(failed.failure().code()).isEqualTo(IngestFailureCode.LLM_FAILED);
        assertThat(failed.ocrMarkdown()).isNotBlank();
        assertThat(ocr.calls).isEqualTo(1);

        chat.failure = null;
        assertThat(pipeline.retry("q8")).isTrue();
        pipeline.run("q8");

        assertThat(jobs.findById("q8").orElseThrow().status()).isEqualTo(IngestJobStatus.SUCCEEDED);
        assertThat(ocr.calls).isEqualTo(1);
    }

    // ---------- 假实现 ----------

    /** 可拨动的时钟（模拟"到点"自动重试）。 */
    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private static final class FakeJobs implements IngestJobPort {
        private final Map<String, IngestJob> jobs = new LinkedHashMap<>();
        private final Map<String, Map<Integer, IngestJobStep>> steps = new LinkedHashMap<>();
        private final Map<String, Map<String, IngestJobBatch>> batches = new LinkedHashMap<>();

        @Override
        public void create(IngestJob job) {
            jobs.put(job.jobId(), job);
        }

        @Override
        public void update(IngestJob job) {
            jobs.put(job.jobId(), job);
        }

        @Override
        public Optional<IngestJob> findById(String jobId) {
            return Optional.ofNullable(jobs.get(jobId));
        }

        @Override
        public Optional<IngestJob> findByKbAndHash(long kbId, String contentHash) {
            return jobs.values().stream()
                    .filter(job -> job.kbId() == kbId && job.contentHash().equals(contentHash))
                    .findFirst();
        }

        @Override
        public List<IngestJob> listByKb(long kbId, int limit) {
            return jobs.values().stream().filter(job -> job.kbId() == kbId).limit(limit).toList();
        }

        @Override
        public List<IngestJob> findDueRetries(Instant now, int limit) {
            return jobs.values().stream()
                    .filter(job -> job.status() == IngestJobStatus.FAILED)
                    .filter(job -> job.failure().nextRetryAt() != null)
                    .filter(job -> !job.failure().nextRetryAt().isAfter(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean resetForRetry(String jobId) {
            IngestJob job = jobs.get(jobId);
            if (job == null || job.status() != IngestJobStatus.FAILED || job.failure().nextRetryAt() == null) {
                return false;
            }
            jobs.put(jobId, new IngestJob(job.jobId(), job.kbId(), job.userId(), job.fileName(), job.fileId(),
                    job.contentHash(), IngestJobStatus.PENDING, job.pageCount(), job.chunkCount(),
                    job.ocrMarkdown(), job.cleanMarkdown(), job.documentId(), "",
                    job.createdAt(), job.startedAt(), null, job.failure()));
            return true;
        }

        @Override
        public void saveStep(IngestJobStep step) {
            steps.computeIfAbsent(step.jobId(), key -> new LinkedHashMap<>()).put(step.stepNo(), step);
        }

        @Override
        public List<IngestJobStep> listSteps(String jobId) {
            return new ArrayList<>(steps.getOrDefault(jobId, Map.of()).values());
        }

        @Override
        public void saveBatch(IngestJobBatch batch) {
            batches.computeIfAbsent(batch.jobId(), key -> new LinkedHashMap<>())
                    .put(batch.key().apiKey() + "#" + batch.batchNo(), batch);
        }

        @Override
        public List<IngestJobBatch> listBatches(String jobId, IngestStepKey key) {
            return new ArrayList<>(batches.getOrDefault(jobId, Map.of()).values()).stream()
                    .filter(batch -> batch.key() == key)
                    .sorted((left, right) -> Integer.compare(left.batchNo(), right.batchNo()))
                    .toList();
        }

        @Override
        public int deleteBatches(String jobId) {
            Map<String, IngestJobBatch> removed = batches.remove(jobId);
            return removed == null ? 0 : removed.size();
        }

        @Override
        public int failUnfinished(String reason) {
            return 0;
        }

        @Override
        public int clearPrompt(String jobId) {
            return 0;
        }
    }

    private static final class FakeFiles implements FileStoragePort {
        private final int pages;

        FakeFiles() {
            this(2);
        }

        FakeFiles(int pages) {
            this.pages = pages;
        }

        @Override
        public FileReference store(Long userId, String originalName, String contentType, byte[] content) {
            return new FileReference("f1", originalName, contentType, content.length, StorageType.LOCAL, "/f1");
        }

        @Override
        public FileContent load(String fileId) {
            return new FileContent("application/pdf", pdfWithPages(pages));
        }
    }

    /** 生成一份指定页数的最小 PDF，供分批逻辑解析。 */
    private static byte[] pdfWithPages(int pages) {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 假 OCR：支持普通失败、额度失败（含 Retry-After）与"第 N 批失败"。 */
    private static final class FakeOcr implements DocumentOcrPort {
        private int calls;
        private RuntimeException failure;
        private int failuresRemaining;
        private int quotaFailuresRemaining;
        private long retryAfterSeconds;
        private final java.util.Set<Integer> failCalls = new java.util.HashSet<>();

        @Override
        public OcrResult recognize(String file, OcrFileType fileType) {
            calls++;
            if (failure != null) {
                throw failure;
            }
            if (quotaFailuresRemaining > 0) {
                quotaFailuresRemaining--;
                throw new OcrQuotaExceededException("OCR quota exhausted (HTTP 429)", retryAfterSeconds);
            }
            if (failuresRemaining > 0) {
                failuresRemaining--;
                throw new IllegalStateException("OCR HTTP 429");
            }
            if (failCalls.contains(calls)) {
                throw new IllegalStateException("OCR HTTP 500");
            }
            // PDF 批次返回 pageCount=0：让流水线用拆分时的页数，20 页 = 8+8+4
            int pages = fileType == OcrFileType.PDF ? 0 : 2;
            return new OcrResult("# 指南\n\n正文内容。", Map.of(), pages);
        }
    }

    private static final class FakeChat implements ChatModelPort {
        private int calls;
        private String lastModel;
        private RuntimeException failure;

        @Override
        public ChatResult chat(List<ChatMessage> messages, ChatOptions options, List<ToolDefinition> tools) {
            calls++;
            lastModel = options.model();
            if (failure != null) {
                throw failure;
            }
            return new ChatResult("清洗后的正文", List.of(), FinishReason.STOP,
                    new TokenUsage(12, 34, 46), "fake-model");
        }
    }

    private static final class FakePrompts implements PromptTemplatePort {
        @Override
        public PromptTemplate load(String name) {
            return new PromptTemplate("v1", "CLEAN-PROMPT");
        }

        @Override
        public List<PromptDescriptor> list() {
            return List.of(new PromptDescriptor("ingest-clean", "v1"));
        }

        @Override
        public PromptTemplate render(String name, Map<String, Object> variables) {
            return new PromptTemplate("v1", "CLEAN-PROMPT");
        }
    }

    private static final class FakeDocuments implements DocumentPort {
        private final List<DocumentMetadata> created = new ArrayList<>();

        @Override
        public void create(DocumentMetadata metadata) {
            created.add(metadata);
        }

        @Override
        public List<DocumentMetadata> listByKnowledgeBase(long knowledgeBaseId) {
            return created;
        }

        @Override
        public void deleteByDocumentId(String documentId) {
            created.removeIf(metadata -> metadata.documentId().equals(documentId));
        }
    }

    private static final class FakeVectors implements VectorStorePort {
        private int puts;

        @Override
        public void put(DocumentChunk chunk, float[] vector) {
            puts++;
        }

        @Override
        public List<VectorSearchHit> search(float[] query, int topK, long knowledgeBaseId) {
            return List.of();
        }

        @Override
        public void deleteByDocumentId(String documentId) {
            // no-op
        }
    }
}
