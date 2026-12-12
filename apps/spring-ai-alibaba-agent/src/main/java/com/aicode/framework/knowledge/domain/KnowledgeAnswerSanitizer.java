package com.aicode.framework.knowledge.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 知识库答案清洗（Week 34 追加）。
 *
 * <p>推理型模型（如 deepseek-v4-pro）可能把思考过程写进正文，或者只返回 reasoning 内容。
 * 检索问答的答案是给人看的，不能把"我们需要回答用户问题…片段 1…"这类分析直接展示。
 * 本类做**确定性**清洗，不额外调用模型：</p>
 *
 * <ol>
 *   <li>正文里有明确的终答标记（行首「结论：」「最终答案：」「答案：」等）→ 取最后一个标记之后；</li>
 *   <li>否则按空行分段，丢掉开头的"思考段"（以「我们需要」「用户问题」「分析：」「好的，」等开头）；</li>
 *   <li>整篇都是思考 → 返回空串，由调用方降级为原文摘录（不把思考当答案）。</li>
 * </ol>
 *
 * <p>与 W33 的入库清洗（{@code IngestPipeline.sanitizeCleanOutput}）同思路：宁可降级，也不展示分析过程。</p>
 */
public final class KnowledgeAnswerSanitizer {

    /** 行首终答标记（最后一个生效）。 */
    private static final Pattern ANSWER_MARKER = Pattern.compile(
            "(?m)^\\s*(?:最终答案|最终回答|结论|答案|回答)\\s*[：:]\\s*");

    /** 强思考开头（只在段首判断，避免误伤正常行文）。 */
    private static final String[] REASONING_PREFIXES = {
            "我们需要", "我们只", "我们只能", "用户要求", "用户需要", "用户问题", "用户问",
            "分析：", "分析:", "思考：", "思考:", "思考过程", "好的，", "好的,",
            "根据用户问题", "首先，我需要", "首先我需要", "片段 "
    };

    private KnowledgeAnswerSanitizer() {
    }

    /**
     * @param raw 模型原始输出（可空）
     * @return 可直接展示的答案；整篇都是思考时返回空串
     */
    public static String sanitize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return "";
        }
        int markerStart = -1;
        int markerEnd = -1;
        Matcher matcher = ANSWER_MARKER.matcher(text);
        while (matcher.find()) {
            String rest = text.substring(matcher.end()).trim();
            if (!rest.isEmpty()) {
                markerStart = matcher.start();
                markerEnd = matcher.end();
            }
        }
        if (markerStart >= 0) {
            // 标记之前不能是同一段正常正文的中间（避免把"这个结论：…"当答案边界）
            boolean atParagraphStart = markerStart == 0
                    || text.substring(0, markerStart).matches("(?s).*\\n\\s*\\n\\s*$")
                    || text.substring(0, markerStart).endsWith("\n");
            if (atParagraphStart) {
                return text.substring(markerEnd).trim();
            }
        }
        List<String> paragraphs = splitParagraphs(text);
        int start = 0;
        while (start < paragraphs.size() && looksLikeReasoning(paragraphs.get(start))) {
            start++;
        }
        if (start >= paragraphs.size()) {
            return "";
        }
        return String.join("\n\n", paragraphs.subList(start, paragraphs.size())).trim();
    }

    private static boolean looksLikeReasoning(String paragraph) {
        String line = paragraph.trim();
        if (line.isEmpty()) {
            return false;
        }
        for (String prefix : REASONING_PREFIXES) {
            if (line.startsWith(prefix)) {
                return true;
            }
        }
        // 整段在讨论"用户问题/检索片段"而没有结论，也视为思考
        return line.contains("用户问题") && (line.contains("片段") || line.contains("我们需要"));
    }

    private static List<String> splitParagraphs(String text) {
        List<String> paragraphs = new ArrayList<>();
        for (String block : text.split("\\n\\s*\\n")) {
            String trimmed = block.trim();
            if (!trimmed.isEmpty()) {
                paragraphs.add(trimmed);
            }
        }
        return paragraphs;
    }
}
