package com.aicode.core.infrastructure.ocr;

import com.aicode.core.domain.exception.OcrException;
import com.aicode.core.domain.exception.OcrQuotaExceededException;
import com.aicode.core.domain.model.OcrFileType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 千帆 OCR 适配器单元测试：请求体组装 + 失败分类（Week 34 配额）。
 */
class PaddleOcrVlAdapterTest {

    @Test
    void includesQianfanSpecificParams() {
        Map<String, Object> payload = PaddleOcrVlAdapter.buildPayload("paddleocr-vl-0.9b", "file", OcrFileType.PDF);

        assertThat(payload)
                .containsEntry("model", "paddleocr-vl-0.9b")
                .containsEntry("file", "file")
                .containsEntry("fileType", 0)
                .containsEntry("visualize", true)
                .containsEntry("useLayoutDetection", true)
                .containsEntry("useChartRecognition", true);
    }

    @Test
    void omitsFileTypeWhenNull() {
        Map<String, Object> payload = PaddleOcrVlAdapter.buildPayload("m", "f", null);

        assertThat(payload).doesNotContainKey("fileType");
    }

    @Test
    void maps429ToQuotaExceptionWithRetryAfter() throws Exception {
        MockClientHttpResponse response = new MockClientHttpResponse(
                "{\"error\":\"rate limited\"}".getBytes(StandardCharsets.UTF_8), HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().set("Retry-After", "120");

        OcrException error = PaddleOcrVlAdapter.mapError(response);

        assertThat(error).isInstanceOf(OcrQuotaExceededException.class);
        assertThat(((OcrQuotaExceededException) error).retryAfterSeconds()).isEqualTo(120);
    }

    @Test
    void maps403WithQuotaBodyToQuotaException() throws Exception {
        MockClientHttpResponse response = new MockClientHttpResponse(
                "{\"error\":\"quota exhausted for today\"}".getBytes(StandardCharsets.UTF_8), HttpStatus.FORBIDDEN);

        assertThat(PaddleOcrVlAdapter.mapError(response)).isInstanceOf(OcrQuotaExceededException.class);
    }

    @Test
    void maps500ToPlainOcrFailure() throws Exception {
        MockClientHttpResponse response = new MockClientHttpResponse(
                "boom".getBytes(StandardCharsets.UTF_8), HttpStatus.INTERNAL_SERVER_ERROR);

        OcrException error = PaddleOcrVlAdapter.mapError(response);

        assertThat(error).isInstanceOf(OcrException.class);
        assertThat(error).isNotInstanceOf(OcrQuotaExceededException.class);
        assertThat(error.getMessage()).isEqualTo("OCR HTTP 500");
    }

    @Test
    void parsesRetryAfterAsSecondsOrHttpDate() {
        assertThat(PaddleOcrVlAdapter.parseRetryAfterSeconds("90")).isEqualTo(90);
        assertThat(PaddleOcrVlAdapter.parseRetryAfterSeconds(" 1200 ")).isEqualTo(1200);
        assertThat(PaddleOcrVlAdapter.parseRetryAfterSeconds(null)).isZero();
        assertThat(PaddleOcrVlAdapter.parseRetryAfterSeconds("not-a-date")).isZero();

        String httpDate = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(300));
        assertThat(PaddleOcrVlAdapter.parseRetryAfterSeconds(httpDate)).isBetween(280L, 300L);
    }

    @Test
    void treatsOnlyQuotaWordingOn403AsQuota() {
        assertThat(PaddleOcrVlAdapter.isQuotaResponse(429, "")).isTrue();
        assertThat(PaddleOcrVlAdapter.isQuotaResponse(403, "quota exceeded")).isTrue();
        assertThat(PaddleOcrVlAdapter.isQuotaResponse(403, "配额不足")).isTrue();
        assertThat(PaddleOcrVlAdapter.isQuotaResponse(403, "invalid api key")).isFalse();
        assertThat(PaddleOcrVlAdapter.isQuotaResponse(401, "quota")).isFalse();
    }
}
