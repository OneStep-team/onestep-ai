package com.onestep.ai.videoletter;

import com.onestep.ai.config.GmsAiProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SSAFY GMS OpenAI whisper-1 인메모리 STT 클라이언트.
 * 디스크 임시 파일을 생성하지 않고 RFC 7578 multipart byte[]를 버퍼링하여 Content-Length를 명시 전송한다(Cloudflare chunked 400 방지, NF1305).
 */
@Component
public class WhisperSttClient {

    private static final Logger log = LoggerFactory.getLogger(WhisperSttClient.class);

    public record SttResult(String text, boolean failed, String errorReason) {
        public static SttResult ok(String text) {
            return new SttResult(text != null ? text.trim() : "", false, null);
        }

        public static SttResult empty() {
            return new SttResult("", false, null);
        }

        public static SttResult failed(String reason) {
            return new SttResult("", true, reason);
        }
    }

    private final RestClient gmsRestClient;
    private final GmsAiProperties properties;
    private final Executor aiAsyncExecutor;
    private final JsonMapper jsonMapper;

    public WhisperSttClient(
            @Qualifier("gmsOpenAiRestClient") RestClient gmsRestClient,
            GmsAiProperties properties,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor,
            JsonMapper jsonMapper
    ) {
        this.gmsRestClient = gmsRestClient;
        this.properties = properties;
        this.aiAsyncExecutor = aiAsyncExecutor;
        this.jsonMapper = jsonMapper;
    }

    public String transcribe(byte[] audioBytes, String filename, String mimeType, String promptHint) {
        return transcribeWithResult(audioBytes, filename, mimeType, promptHint).text();
    }

    public SttResult transcribeWithResult(byte[] audioBytes, String filename, String mimeType, String promptHint) {
        if (audioBytes == null || audioBytes.length == 0) {
            return SttResult.empty();
        }
        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            return SttResult.ok("생일 축하해 정말 기뻐 보여");
        }

        String boundary = "----OneStepSttBoundary" + UUID.randomUUID().toString().replace("-", "");
        byte[] payload = buildMultipartPayload(
                boundary, audioBytes, filename, mimeType, properties.sttModel(), promptHint
        );
        MediaType multipartType = MediaType.parseMediaType("multipart/form-data; boundary=" + boundary);

        Future<String> future = (aiAsyncExecutor instanceof ExecutorService es)
                ? es.submit(() -> gmsRestClient.post()
                        .uri("/audio/transcriptions")
                        .contentType(multipartType)
                        .contentLength(payload.length)
                        .body(payload)
                        .retrieve()
                        .body(String.class))
                : CompletableFuture.supplyAsync(() ->
                        gmsRestClient.post()
                                .uri("/audio/transcriptions")
                                .contentType(multipartType)
                                .contentLength(payload.length)
                                .body(payload)
                                .retrieve()
                                .body(String.class),
                        aiAsyncExecutor
                );
        try {
            String rawResponse = future.get(properties.timeoutSeconds(), TimeUnit.SECONDS);

            if (rawResponse == null || rawResponse.isBlank()) {
                return SttResult.empty();
            }
            JsonNode node = jsonMapper.readTree(rawResponse);
            String text = node.path("text").asString("").trim();
            return text.isEmpty() ? SttResult.empty() : SttResult.ok(text);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("[WhisperStt] STT 변환 인터럽트: bytes={}", audioBytes.length);
            return SttResult.failed("interrupted");
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("[WhisperStt] STT 변환 실패: bytes={}, reason={}", audioBytes.length, ex.getMessage());
            return SttResult.failed(ex.getMessage());
        }
    }

    static byte[] buildMultipartPayload(
            String boundary,
            byte[] audioBytes,
            String filename,
            String mimeType,
            String model,
            String promptHint
    ) {
        String safeName = sanitizeFilename(filename);
        String resolvedMime = resolveAudioMimeType(mimeType, safeName);
        String resolvedModel = (model == null || model.isBlank()) ? "whisper-1" : model.trim();

        ByteArrayOutputStream out = new ByteArrayOutputStream(audioBytes.length + 512);
        try {
            writeAscii(out, "--" + boundary + "\r\n");
            writeAscii(out, "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n");
            writeAscii(out, "Content-Type: " + resolvedMime + "\r\n\r\n");
            out.write(audioBytes);
            writeAscii(out, "\r\n");

            writeFormField(out, boundary, "model", resolvedModel);
            writeFormField(out, boundary, "language", "ko");
            if (promptHint != null && !promptHint.isBlank()) {
                writeFormField(out, boundary, "prompt", promptHint.trim());
            }

            writeAscii(out, "--" + boundary + "--\r\n");
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("multipart 본문 조립 실패", e);
        }
    }

    private static void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        writeAscii(out, "--" + boundary + "\r\n");
        writeAscii(out, "Content-Disposition: form-data; name=\"" + name + "\"\r\n");
        writeAscii(out, "Content-Type: text/plain; charset=UTF-8\r\n\r\n");
        out.write(value.getBytes(StandardCharsets.UTF_8));
        writeAscii(out, "\r\n");
    }

    private static void writeAscii(ByteArrayOutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "speech.webm";
        }
        return filename.trim().replaceAll("[\r\n\"\\\\/]", "_");
    }

    static String resolveAudioMimeType(String mimeType, String safeName) {
        if (mimeType != null && !mimeType.isBlank()) {
            return mimeType.trim().replaceAll("[\r\n]", "");
        }
        String lower = safeName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".ogg")) {
            return "audio/ogg";
        }
        return "audio/webm";
    }
}
