package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.config.ElevenLabsProperties;
import com.onestep.ai.config.GmsAiProperties;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * ElevenLabs(eleven_flash_v2_5) 기반 자연스러운 또래 친구 음성 코칭 합성 클라이언트.
 * NPC별(지유/민수/기본) 보이스 ID를 지원하며, 미설정 또는 호출 실패 시 OpenAiTtsClient로 자동 폴백한다.
 */
@Component
@Primary
public class ElevenLabsTtsClient implements TtsClient {

    private static final Logger log = LoggerFactory.getLogger(ElevenLabsTtsClient.class);
    private static final MediaType AUDIO_MPEG = MediaType.valueOf("audio/mpeg");

    private final RestClient elevenLabsRestClient;
    private final ElevenLabsProperties elevenLabsProperties;
    private final GmsAiProperties gmsProperties;
    private final OpenAiTtsClient openAiTtsClient;
    private final Executor aiAsyncExecutor;

    public ElevenLabsTtsClient(
            @Qualifier("elevenLabsRestClient") RestClient elevenLabsRestClient,
            ElevenLabsProperties elevenLabsProperties,
            GmsAiProperties gmsProperties,
            OpenAiTtsClient openAiTtsClient,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.elevenLabsRestClient = elevenLabsRestClient;
        this.elevenLabsProperties = elevenLabsProperties;
        this.gmsProperties = gmsProperties;
        this.openAiTtsClient = openAiTtsClient;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    @Override
    public String voiceKeyFor(String npcName) {
        if (!elevenLabsProperties.isConfigured()) {
            return "default";
        }
        return Objects.requireNonNullElse(elevenLabsProperties.resolveVoiceId(npcName), "default");
    }

    @Override
    public Optional<byte[]> synthesizeFriendlyFeedback(String text) {
        return synthesizeFriendlyFeedback(text, null, null);
    }

    @Override
    public Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName) {
        return synthesizeFriendlyFeedback(text, npcName, null);
    }

    @Override
    public Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName, EmotionType emotion) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        if (gmsProperties.mockEnabled()) {
            return Optional.of("MOCK_MP3_FEEDBACK".getBytes(StandardCharsets.UTF_8));
        }
        if (!elevenLabsProperties.isConfigured()) {
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion);
        }

        String voiceId = elevenLabsProperties.resolveVoiceId(npcName);
        if (voiceId == null) {
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion);
        }

        Map<String, Object> payload = buildRequestBody(text, elevenLabsProperties, emotion);
        String outputFormat = elevenLabsProperties.outputFormat();

        Future<byte[]> future = (aiAsyncExecutor instanceof ExecutorService es)
                ? es.submit(() -> requestAudio(voiceId, outputFormat, payload))
                : CompletableFuture.supplyAsync(() -> requestAudio(voiceId, outputFormat, payload), aiAsyncExecutor);
        try {
            byte[] audio = future.get(elevenLabsProperties.timeoutSeconds(), TimeUnit.SECONDS);
            if (audio == null || audio.length == 0) {
                log.warn("[ElevenLabsTts] 빈 오디오 응답 -> OpenAI TTS 폴백 (voiceId={}, model={}, emotion={})",
                        voiceId, elevenLabsProperties.modelId(), emotion);
                return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion);
            }
            return Optional.of(audio);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("[ElevenLabsTts] TTS 호출 실패 -> OpenAI TTS 폴백 (voiceId={}, model={}, emotion={}, reason={})",
                    voiceId, elevenLabsProperties.modelId(), emotion, ex.getMessage());
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion);
        }
    }

    private byte[] requestAudio(String voiceId, String outputFormat, Map<String, Object> payload) {
        return elevenLabsRestClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/text-to-speech/{voiceId}")
                        .queryParam("output_format", outputFormat)
                        .build(voiceId))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(AUDIO_MPEG)
                .body(payload)
                .retrieve()
                .body(byte[].class);
    }

    static Map<String, Object> buildRequestBody(String text, ElevenLabsProperties props) {
        return buildRequestBody(text, props, null);
    }

    static Map<String, Object> buildRequestBody(String text, ElevenLabsProperties props, EmotionType emotion) {
        double stability = props.stability();
        double speed = props.speed();
        if (emotion != null) {
            switch (emotion) {
                case HAPPY -> {
                    stability = 0.40;
                    speed = 0.98;
                }
                case SAD -> {
                    stability = 0.60;
                    speed = 0.88;
                }
                case ANGRY -> {
                    stability = 0.42;
                    speed = 0.94;
                }
                case SURPRISED -> {
                    stability = 0.38;
                    speed = 0.98;
                }
                case NEUTRAL -> {
                    stability = 0.55;
                    speed = 0.93;
                }
            }
        }
        return Map.of(
                "text", text.trim(),
                "model_id", props.modelId(),
                "language_code", "ko",
                "voice_settings", Map.of(
                        "stability", stability,
                        "similarity_boost", props.similarityBoost(),
                        "style", props.style(),
                        "speed", speed
                )
        );
    }
}
