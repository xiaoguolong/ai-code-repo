package com.aicode.core.infrastructure.ocr;

import com.aicode.core.domain.exception.OcrException;
import com.aicode.core.domain.exception.OcrQuotaExceededException;
import com.aicode.core.domain.model.OcrFileType;
import com.aicode.core.domain.model.OcrResult;
import com.aicode.core.domain.port.DocumentOcrPort;
import com.aicode.core.infrastructure.config.OcrProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 千帆 PaddleOCR-VL 适配器。换供应商只改 ocr.provider 与 base-url，不改端口。
 *
 * <p>Week 34：429（含响应体含配额措辞的 403）映射为
 * {@link OcrQuotaExceededException}，并带上厂商 {@code Retry-After}，供上层安排延迟重试。</p>
 */
@Component
@ConditionalOnProperty(name = "ocr.provider", havingValue = "qianfan", matchIfMissing = true)
public class PaddleOcrVlAdapter implements DocumentOcrPort {

    private final RestClient restClient;
    private final PaddleOcrResponseMapper mapper;
    private final OcrProperties properties;

    public PaddleOcrVlAdapter(
            RestClient ocrRestClient,
            PaddleOcrResponseMapper mapper,
            OcrProperties properties
    ) {
        this.restClient = ocrRestClient;
        this.mapper = mapper;
        this.properties = properties;
    }

    /**
     * 调用 {baseUrl}/v2/ocr/paddleocr。密钥只放请求头，禁止写入日志。
     */
    @Override
    public OcrResult recognize(String file, OcrFileType fileType) {
        String apiKey = properties.apiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new OcrException("OCR_API_KEY is not configured");
        }
        try {
            String body = restClient.post()
                    .uri("/v2/ocr/paddleocr")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(buildPayload(properties.model(), file, fileType))
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, response) -> {
                        throw mapError(response);
                    })
                    .body(String.class);
            return mapper.map(body);
        } catch (OcrException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new OcrException("OCR call failed: " + rootMessage(ex), ex);
        }
    }

    /** 千帆 PaddleOCR 特有：返回版面检测/阅读顺序/预处理可视化图。 */
    private static final boolean VISUALIZE = true;

    /** 千帆 PaddleOCR 特有：启用版面检测。 */
    private static final boolean USE_LAYOUT_DETECTION = true;

    /** 千帆 PaddleOCR 特有：启用图表识别。 */
    private static final boolean USE_CHART_RECOGNITION = true;

    /**
     * 组装请求体。fileType 仅在非空时下发（URL 由服务端推断类型）；
     * visualize / useLayoutDetection / useChartRecognition 为千帆适配器特有参数，固定下发。
     */
    static Map<String, Object> buildPayload(String model, String file, OcrFileType fileType) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("file", file);
        if (fileType != null) {
            payload.put("fileType", fileType.apiValue());
        }
        payload.put("visualize", VISUALIZE);
        payload.put("useLayoutDetection", USE_LAYOUT_DETECTION);
        payload.put("useChartRecognition", USE_CHART_RECOGNITION);
        return payload;
    }

    /**
     * 把厂商非 2xx 响应映射为领域异常（Week 34）。
     *
     * <p>429 一律视为配额/限流耗尽；403 只在响应体出现配额相关措辞时才算
     * （403 也可能是密钥失配，不能一律当额度问题）。响应体只用于判断关键词，
     * 不写入异常消息，避免把厂商报文透出去。</p>
     *
     * @param response 厂商响应
     * @return 领域异常（配额异常带 {@code Retry-After}）
     * @throws IOException 读取响应失败（由 RestClient 统一转 IO 异常）
     */
    static OcrException mapError(ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String body = readBody(response);
        if (isQuotaResponse(status, body)) {
            long retryAfter = parseRetryAfterSeconds(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
            return new OcrQuotaExceededException("OCR quota exhausted (HTTP " + status + ")", retryAfter);
        }
        return new OcrException("OCR HTTP " + status);
    }

    /**
     * 判断是否配额/限流类失败。
     *
     * @param status HTTP 状态码
     * @param body   响应体（可空）
     * @return true = 额度耗尽
     */
    static boolean isQuotaResponse(int status, String body) {
        if (status == 429) {
            return true;
        }
        if (status != 403) {
            return false;
        }
        String text = body == null ? "" : body.toLowerCase(Locale.ROOT);
        return text.contains("quota") || text.contains("rate limit") || text.contains("exceed")
                || text.contains("insufficient") || text.contains("额度") || text.contains("配额")
                || text.contains("余额");
    }

    /**
     * 解析 {@code Retry-After}：支持整数秒与 HTTP 日期两种写法。
     *
     * @param value 响应头原始值
     * @return 等待秒数；无法解析返回 0（调用方按退避计划）
     */
    static long parseRetryAfterSeconds(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        String text = value.trim();
        try {
            return Math.max(Long.parseLong(text), 0);
        } catch (NumberFormatException ignored) {
            // 继续尝试 HTTP 日期
        }
        try {
            ZonedDateTime at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME);
            long seconds = at.toEpochSecond() - ZonedDateTime.now().toEpochSecond();
            return Math.max(seconds, 0);
        } catch (DateTimeParseException ex) {
            return 0;
        }
    }

    /** 读取响应体用于关键词判断；读失败不影响错误类型。 */
    private static String readBody(ClientHttpResponse response) {
        try {
            byte[] bytes = response.getBody().readAllBytes();
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private String rootMessage(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }
}
