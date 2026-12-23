package com.onestep.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typecast TTS(ssfm-v30) 설정.
 * API 키 원문은 절대 로그나 응답으로 노출하지 않으며, 오디오 포맷은 BE/FE 계약에 따라 MP3로 고정한다.
 */
@ConfigurationProperties(prefix = "ai.tts.typecast")
public record TypecastProperties(
        String apiKey,
        String baseUrl,
        String model,
        String language,
        String defaultVoiceId,
        String minsuVoiceId,
        String jiyuVoiceId,
        Integer volume,
        Integer audioPitch,
        Double audioTempo,
        int timeoutSeconds
) {
    public TypecastProperties {
        apiKey = GmsAiProperties.stripQuotes(apiKey);
        baseUrl = GmsAiProperties.stripQuotes(baseUrl);
        model = GmsAiProperties.stripQuotes(model);
        language = GmsAiProperties.stripQuotes(language);
        defaultVoiceId = GmsAiProperties.stripQuotes(defaultVoiceId);
        minsuVoiceId = GmsAiProperties.stripQuotes(minsuVoiceId);
        jiyuVoiceId = GmsAiProperties.stripQuotes(jiyuVoiceId);

        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.typecast.ai";
        }
        if (model == null || model.isBlank()) {
            model = "ssfm-v30";
        }
        if (language == null || language.isBlank()) {
            language = "kor";
        }
        volume = clampIntOrDefault(volume, 0, 200, 100);
        audioPitch = clampIntOrDefault(audioPitch, -12, 12, 0);
        audioTempo = clampDoubleOrDefault(audioTempo, 0.5, 2.0, 0.95);
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 6;
        }
    }

    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    /**
     * npcName이 없으면 영상통화 안내 음성(기본 보이스), 민수/지유면 각자의 보이스를 반환한다.
     * 해당 NPC 보이스가 비어 있거나 등록되지 않은 NPC면 기본 보이스를 쓰고, 기본 보이스도 없으면 null이다.
     */
    public String resolveVoiceId(String npcName) {
        if (npcName != null && npcName.contains("지유") && isNonBlank(jiyuVoiceId)) {
            return jiyuVoiceId;
        }
        if (npcName != null && npcName.contains("민수") && isNonBlank(minsuVoiceId)) {
            return minsuVoiceId;
        }
        return isNonBlank(defaultVoiceId) ? defaultVoiceId : null;
    }

    public boolean isConfigured() {
        return isApiKeyConfigured()
                && (isNonBlank(defaultVoiceId) || isNonBlank(minsuVoiceId) || isNonBlank(jiyuVoiceId));
    }

    /** 안내·민수·지유 보이스가 모두 지정됐는지 여부. 하나라도 비면 안내가 무음이거나 NPC가 안내 음성으로 말한다. */
    public boolean hasAllVoices() {
        return isNonBlank(defaultVoiceId) && isNonBlank(minsuVoiceId) && isNonBlank(jiyuVoiceId);
    }

    @Override
    public String toString() {
        return "TypecastProperties["
                + "apiKeyConfigured=" + isApiKeyConfigured()
                + ", baseUrl=" + baseUrl
                + ", model=" + model
                + ", language=" + language
                + ", defaultVoiceConfigured=" + isNonBlank(defaultVoiceId)
                + ", minsuVoiceConfigured=" + isNonBlank(minsuVoiceId)
                + ", jiyuVoiceConfigured=" + isNonBlank(jiyuVoiceId)
                + ", volume=" + volume
                + ", audioPitch=" + audioPitch
                + ", audioTempo=" + audioTempo
                + ", timeoutSeconds=" + timeoutSeconds
                + "]";
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static int clampIntOrDefault(Integer value, int min, int max, int fallback) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static double clampDoubleOrDefault(Double value, double min, double max, double fallback) {
        if (value == null || !Double.isFinite(value)) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
