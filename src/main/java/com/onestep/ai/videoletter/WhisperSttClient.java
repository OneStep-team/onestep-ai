package com.onestep.ai.videoletter;

import com.onestep.ai.config.GmsAiProperties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SSAFY GMS OpenAI whisper-1 인메모리 STT 클라이언트.
 * 디스크 임시 파일을 생성하지 않고 ByteArrayResource로 전송 후 메모리에서 즉시 폐기한다(NF1305).
 */
@Component
public class WhisperSttClient {

    private static final Logger log = LoggerFactory.getLogger(WhisperSttClient.class);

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
        if (audioBytes == null || audioBytes.length == 0) {
            return "";
        }
        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            return "생일 축하해 정말 기뻐 보여";
        }

        String safeName = (filename == null || filename.isBlank()) ? "speech.webm" : filename.trim();
        ByteArrayResource audioResource = new ByteArrayResource(audioBytes) {
            @Override
            public String getFilename() {
                return safeName;
            }
        };

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", audioResource);
        body.add("model", properties.sttModel());
        body.add("language", "ko");
        if (promptHint != null && !promptHint.isBlank()) {
            body.add("prompt", promptHint.trim());
        }

        Future<String> future = (aiAsyncExecutor instanceof ExecutorService es)
                ? es.submit(() -> gmsRestClient.post()
                        .uri("/audio/transcriptions")
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .body(body)
                        .retrieve()
                        .body(String.class))
                : CompletableFuture.supplyAsync(() ->
                        gmsRestClient.post()
                                .uri("/audio/transcriptions")
                                .contentType(MediaType.MULTIPART_FORM_DATA)
                                .body(body)
                                .retrieve()
                                .body(String.class),
                        aiAsyncExecutor
                );
        try {
            String rawResponse = future.get(properties.timeoutSeconds(), TimeUnit.SECONDS);

            if (rawResponse == null || rawResponse.isBlank()) {
                return "";
            }
            JsonNode node = jsonMapper.readTree(rawResponse);
            return node.path("text").asString("").trim();
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("[WhisperStt] STT 변환 실패: bytes={}, reason={}", audioBytes.length, ex.getMessage());
            return "";
        }
    }
}
