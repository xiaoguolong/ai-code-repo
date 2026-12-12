package com.aicode.enterprise.application;

import com.aicode.core.domain.exception.OcrException;
import com.aicode.core.domain.exception.OcrQuotaExceededException;
import com.aicode.enterprise.domain.model.IngestFailureCode;
import com.aicode.enterprise.domain.model.IngestStepKey;

/**
 * 入库失败分类器（Week 34）。
 *
 * <p>把"哪一步 + 什么异常"翻译成 {@link IngestFailureCode}：只有额度耗尽会进入延迟重试，
 * 其它失败保持"人工重试"语义。分类只看异常类型/摘要，不解析厂商报文正文。</p>
 */
public final class IngestFailureClassifier {

    private IngestFailureClassifier() {
    }

    /**
     * @param step 失败时正在执行的步骤（{@code null} 表示未知）
     * @param ex   抛出的异常
     * @return 失败分类
     */
    public static IngestFailureCode classify(IngestStepKey step, Throwable ex) {
        if (contains(ex, OcrQuotaExceededException.class)) {
            return IngestFailureCode.QUOTA_EXHAUSTED;
        }
        if (contains(ex, OcrException.class)) {
            return IngestFailureCode.OCR_FAILED;
        }
        String message = rootMessage(ex);
        if (message.contains("页数超限")) {
            return IngestFailureCode.PAGE_LIMIT;
        }
        if (step == IngestStepKey.CLEAN) {
            return IngestFailureCode.LLM_FAILED;
        }
        if (step == IngestStepKey.EMBED || step == IngestStepKey.INDEX) {
            return IngestFailureCode.EMBEDDING_FAILED;
        }
        return IngestFailureCode.INTERNAL;
    }

    private static boolean contains(Throwable ex, Class<? extends Throwable> type) {
        Throwable current = ex;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    private static String rootMessage(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? "" : root.getMessage();
    }
}
