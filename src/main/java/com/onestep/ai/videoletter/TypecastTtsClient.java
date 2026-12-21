package com.onestep.ai.videoletter;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.config.TypecastProperties;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Typecast(ssfm-v30) 기반 자연스러운 한국어 어린이 또래 친구 음성 합성 클라이언트.
 * NPC별(지유/민수/기본) 보이스 ID와 5감정 프리셋을 지원하며,
 * 프리셋 미지원(4xx) 시 동일 보이스 normal 프리셋 1회 재시도 후 실패/미설정 시 OpenAiTtsClient로 자동 폴백한다.
 */
@Component
@Primary
public class TypecastTtsClient implements TtsClient {

    private static final Logger log = LoggerFactory.getLogger(TypecastTtsClient.class);
    private static final int MAX_CONCURRENT_REQUESTS = 2;

    private final RestClient typecastRestClient;
    private final TypecastProperties typecastProperties;
    private final GmsAiProperties gmsProperties;
    private final OpenAiTtsClient openAiTtsClient;
    private final Executor aiAsyncExecutor;
    private final Semaphore concurrencyLimiter = new Semaphore(MAX_CONCURRENT_REQUESTS);

    public TypecastTtsClient(
            @Qualifier("typecastRestClient") RestClient typecastRestClient,
            TypecastProperties typecastProperties,
            GmsAiProperties gmsProperties,
            OpenAiTtsClient openAiTtsClient,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.typecastRestClient = typecastRestClient;
        this.typecastProperties = typecastProperties;
        this.gmsProperties = gmsProperties;
        this.openAiTtsClient = openAiTtsClient;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    @Override
    public String voiceKeyFor(String npcName) {
        if (!typecastProperties.isConfigured()) {
            return "default";
        }
        return Objects.requireNonNullElse(typecastProperties.resolveVoiceId(npcName), "default");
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
        return synthesizeWithMeta(text, npcName, emotion).map(TtsAudioResult::audio);
    }

    public Optional<TtsAudioResult> synthesizeWithMeta(String text, String npcName, EmotionType emotion) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        if (gmsProperties.mockEnabled()) {
            return Optional.of(new TtsAudioResult("MOCK_MP3_FEEDBACK".getBytes(StandardCharsets.UTF_8), false));
        }
        if (!typecastProperties.isConfigured()) {
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion)
                    .map(bytes -> new TtsAudioResult(bytes, false));
        }

        String voiceId = typecastProperties.resolveVoiceId(npcName);
        if (voiceId == null) {
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion)
                    .map(bytes -> new TtsAudioResult(bytes, false));
        }

        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(typecastProperties.timeoutSeconds());
        Future<byte[]> future = AiResilientExecutor.submit(
                aiAsyncExecutor,
                () -> requestAudioWithLimit(voiceId, text, emotion, deadlineNanos)
        );
        try {
            byte[] audio = future.get(typecastProperties.timeoutSeconds(), TimeUnit.SECONDS);
            if (audio == null || audio.length == 0) {
                log.warn("[TypecastTts] 빈 오디오 응답 -> OpenAI TTS 폴백 (voiceId={}, model={}, emotion={})",
                        voiceId, typecastProperties.model(), emotion);
                return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion)
                        .map(bytes -> new TtsAudioResult(bytes, true));
            }
            return Optional.of(new TtsAudioResult(audio, false));
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("[TypecastTts] TTS 호출 실패 -> OpenAI TTS 폴백 (voiceId={}, model={}, emotion={}, reason={})",
                    voiceId, typecastProperties.model(), emotion, ex.getMessage());
            return openAiTtsClient.synthesizeFriendlyFeedback(text, npcName, emotion)
                    .map(bytes -> new TtsAudioResult(bytes, true));
        }
    }

    private byte[] requestAudioWithLimit(String voiceId, String text, EmotionType emotion, long deadlineNanos) {
        long waitMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
        boolean acquired;
        try {
            acquired = concurrencyLimiter.tryAcquire(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Typecast concurrency slot wait interrupted", ex);
        }
        if (!acquired) {
            throw new IllegalStateException("Typecast concurrency slot wait timeout");
        }
        try {
            return requestAudioWithPresetFallback(voiceId, text, emotion);
        } finally {
            concurrencyLimiter.release();
        }
    }

    private byte[] requestAudioWithPresetFallback(String voiceId, String text, EmotionType emotion) {
        Map<String, Object> primaryPayload = buildRequestBody(text, voiceId, typecastProperties, emotion, false);
        try {
            return postSpeech(primaryPayload);
        } catch (HttpClientErrorException ex) {
            int status = ex.getStatusCode().value();
            String preset = extractEmotionPreset(primaryPayload);
            if ((status == 400 || status == 422) && !"normal".equals(preset)) {
                log.warn("[TypecastTts] 감정 프리셋 미지원({}) -> normal 프리셋 1회 재시도 (voiceId={}, preset={})",
                        status, voiceId, preset);
                Map<String, Object> normalPayload = buildRequestBody(text, voiceId, typecastProperties, emotion, true);
                return postSpeech(normalPayload);
            }
            throw ex;
        }
    }

    private byte[] postSpeech(Map<String, Object> payload) {
        return typecastRestClient.post()
                .uri("/v1/text-to-speech")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(byte[].class);
    }

    @SuppressWarnings("unchecked")
    private static String extractEmotionPreset(Map<String, Object> payload) {
        Object prompt = payload.get("prompt");
        if (prompt instanceof Map<?, ?> map) {
            Object preset = ((Map<String, Object>) map).get("emotion_preset");
            return preset != null ? preset.toString() : "normal";
        }
        return "normal";
    }

    static Map<String, Object> buildRequestBody(
            String text,
            String voiceId,
            TypecastProperties props,
            EmotionType emotion,
            boolean forceNormalPreset
    ) {
        boolean supportsV3Prompt = !props.model().equalsIgnoreCase("ssfm-v21");
        String preset = "normal";
        double intensity = 1.0;
        double tempo = props.audioTempo();

        if (!forceNormalPreset && emotion != null) {
            switch (emotion) {
                case HAPPY -> {
                    preset = "happy";
                    intensity = 1.0;
                    tempo = 0.98;
                }
                case SAD -> {
                    preset = "sad";
                    intensity = 1.0;
                    tempo = 0.90;
                }
                case ANGRY -> {
                    preset = "angry";
                    intensity = 0.8;
                    tempo = 0.95;
                }
                case SURPRISED -> {
                    preset = supportsV3Prompt ? "toneup" : "happy";
                    intensity = 1.0;
                    tempo = 0.98;
                }
                case NEUTRAL -> {
                    preset = "normal";
                    intensity = 1.0;
                    tempo = props.audioTempo();
                }
            }
        }

        Map<String, Object> prompt = new LinkedHashMap<>();
        if (supportsV3Prompt) {
            prompt.put("emotion_type", "preset");
        }
        prompt.put("emotion_preset", preset);
        prompt.put("emotion_intensity", intensity);

        Map<String, Object> output = Map.of(
                "volume", props.volume(),
                "audio_pitch", props.audioPitch(),
                "audio_tempo", tempo,
                "audio_format", "mp3"
        );

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("voice_id", voiceId);
        body.put("text", text.trim());
        body.put("model", props.model());
        body.put("language", props.language());
        body.put("prompt", prompt);
        body.put("output", output);
        return body;
    }
}
