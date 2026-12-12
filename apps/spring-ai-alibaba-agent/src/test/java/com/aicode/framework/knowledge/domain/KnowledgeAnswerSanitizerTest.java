package com.aicode.framework.knowledge.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 知识库答案清洗（Week 34）：推理型模型的思考过程不得作为答案展示。
 */
class KnowledgeAnswerSanitizerTest {

    @Test
    void keepsNormalAnswerUnchanged() {
        String answer = "HbA1c 应每 3 个月复查一次 [糖尿病指南.pdf 第3片段]。\n\n另外血压目标为 <140/90。";

        assertThat(KnowledgeAnswerSanitizer.sanitize(answer)).isEqualTo(answer);
    }

    @Test
    void stripsReasoningParagraphsBeforeFinalAnswer() {
        String raw = """
                我们需要回答用户问题。我们需要仅用检索片段内容。问题：分为几个阶段？片段 1 和片段 4 提供了一些内容。

                片段 1 有一句话概括：预检 → 执行编排 → 运行时 → 输出治理 → 落库。

                结论：Agent 运行分为五个阶段：①预检 → ②执行编排 → ③运行时 → ④输出治理 → ⑤落库 [项目总览.md 第2片段]。
                """;

        String sanitized = KnowledgeAnswerSanitizer.sanitize(raw);

        assertThat(sanitized).startsWith("Agent 运行分为五个阶段");
        assertThat(sanitized).doesNotContain("我们需要");
        assertThat(sanitized).doesNotContain("片段 1 有一句话概括");
    }

    @Test
    void extractsAfterLastAnswerMarker() {
        String raw = """
                先想想。用户问题问的是随访频率。

                答案：每 3 个月复查一次 [随访规范.pdf 第1片段]。

                补充说明：具体以医嘱为准。
                """;

        String sanitized = KnowledgeAnswerSanitizer.sanitize(raw);

        assertThat(sanitized).startsWith("每 3 个月复查一次");
        assertThat(sanitized).contains("补充说明");
    }

    @Test
    void returnsEmptyWhenOnlyReasoning() {
        String raw = """
                我们需要回答用户问题。片段 15 有表格但截断。
                片段 1 有一句话概括，但缺少每个阶段的细节。
                用户问题要求列出阶段，我们只能依据片段回答。
                """;

        assertThat(KnowledgeAnswerSanitizer.sanitize(raw)).isEmpty();
    }

    @Test
    void doesNotTreatMidSentenceMarkerAsBoundary() {
        String answer = "这个结论：需要结合临床判断，不能只看单项指标。";

        assertThat(KnowledgeAnswerSanitizer.sanitize(answer)).isEqualTo(answer);
    }

    @Test
    void handlesNullAndBlank() {
        assertThat(KnowledgeAnswerSanitizer.sanitize(null)).isEmpty();
        assertThat(KnowledgeAnswerSanitizer.sanitize("   ")).isEmpty();
    }
}
