package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.config.GmsAiProperties;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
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

/**
 * SSAFY GMS OpenAI gpt-4o-mini-tts (20 Credit) 기반 친절한 또래 친구 음성 코칭 합성 클라이언트.
 * 영상편지 표정/발화 불일치 시 텍스트 피드백과 함께 MP3 바이트를 생성해 FE가 50% 이하 볼륨으로 재생한다.
 */
@Component
public class OpenAiTtsClient implements TtsClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiTtsClient.class);
    private static final int TTS_TIMEOUT_SECONDS = 8;

    private final RestClient gmsRestClient;
    private final GmsAiProperties properties;
    private final Executor aiAsyncExecutor;

    public OpenAiTtsClient(
            @Qualifier("gmsOpenAiRestClient") RestClient gmsRestClient,
            GmsAiProperties properties,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.gmsRestClient = gmsRestClient;
        this.properties = properties;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    @Override
    public Optional<byte[]> synthesizeFriendlyFeedback(String text) {
        return synthesizeFriendlyFeedback(text, null, null);
    }

    @Override
    public Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName, EmotionType emotion) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            return Optional.of("MOCK_MP3_FEEDBACK".getBytes(StandardCharsets.UTF_8));
        }

        Map<String, Object> payload = Map.of(
                "model", properties.ttsModel(),
                "voice", "nova",
                "input", text.trim(),
                "instructions", resolveInstructions(emotion),
                "response_format", "mp3"
        );

        Future<byte[]> future = (aiAsyncExecutor instanceof ExecutorService es)
                ? es.submit(() -> gmsRestClient.post()
                        .uri("/audio/speech")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve()
                        .body(byte[].class))
                : CompletableFuture.supplyAsync(() ->
                        gmsRestClient.post()
                                .uri("/audio/speech")
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(payload)
                                .retrieve()
                                .body(byte[].class),
                        aiAsyncExecutor
                );
        try {
            byte[] audio = future.get(TTS_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            if (audio == null || audio.length == 0) {
                return Optional.empty();
            }
            return Optional.of(audio);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("[OpenAiTts] TTS 음성 생성 실패(텍스트 코칭만 반환): model={}, reason={}",
                    properties.ttsModel(), ex.getMessage());
            return Optional.empty();
        }
    }

    private static String resolveInstructions(EmotionType emotion) {
        if (emotion == null) {
            return "초등학생 또래 친구처럼 다정하고 부드럽고 천천히 격려하듯이 말해 주세요.";
        }
        return switch (emotion) {
            case HAPPY -> "초등학생 또래 친구처럼 밝고 경쾌하고 신난 목소리로, 또렷하고 천천히 격려하듯이 말해 주세요.";
            case SAD -> "초등학생 또래 친구처럼 차분하고 따뜻하며 아주 천천히 위로하는 목소리로 말해 주세요.";
            case ANGRY -> "초등학생 또래 친구처럼 속상한 마음에 진심으로 공감하고 편들어 주듯 힘 있지만 부드럽게 말해 주세요.";
            case SURPRISED -> "초등학생 또래 친구처럼 깜짝 놀란 생동감과 다정한 호기심을 담아 또렷하게 말해 주세요.";
            case NEUTRAL -> "초등학생 또래 친구처럼 편안하고 안정적이며 천천히 또렷하게 말해 주세요.";
        };
    }
}
