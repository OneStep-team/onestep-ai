package com.onestep.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typecast TTS(ssfm-v30) 설정.
 * API 키 원문은 절대 로그나 응답으로 노출하지 않는다.
 */
@ConfigurationProperties(prefix = "ai.tts.typecast")
public record TypecastProperties(
        String apiKey,
        String baseUrl,
        String model,
        String language,
        String audioFormat,
        String defaultVoiceId,
        String minsuVoiceId,
        String jiyuVoiceId,
        Integer volume,
        Integer audioPitch,
        Double audioTempo,
        int timeoutSeconds
) {
    public TypecastProperties {
        apiKey = stripQuotes(apiKey);
        baseUrl = stripQuotes(baseUrl);
        model = stripQuotes(model);
        language = stripQuotes(language);
        audioFormat = stripQuotes(audioFormat);
        defaultVoiceId = stripQuotes(defaultVoiceId);
        minsuVoiceId = stripQuotes(minsuVoiceId);
        jiyuVoiceId = stripQuotes(jiyuVoiceId);

        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.typecast.ai";
        }
        if (model == null || model.isBlank()) {
            model = "ssfm-v30";
        }
        if (language == null || language.isBlank()) {
            language = "kor";
        }
        if (audioFormat == null || audioFormat.isBlank()) {
            audioFormat = "mp3";
        }
        volume = clampIntOrDefault(volume, 0, 200, 100);
        audioPitch = clampIntOrDefault(audioPitch, -12, 12, 0);
        audioTempo = clampDoubleOrDefault(audioTempo, 0.5, 2.0, 0.95);
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 10;
        }
    }

    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public String resolveVoiceId(String npcName) {
        if (npcName != null && npcName.contains("지유") && isNonBlank(jiyuVoiceId)) {
            return jiyuVoiceId;
        }
        if (npcName != null && npcName.contains("민수") && isNonBlank(minsuVoiceId)) {
            return minsuVoiceId;
        }
        if (isNonBlank(defaultVoiceId)) {
            return defaultVoiceId;
        }
        if (isNonBlank(jiyuVoiceId)) {
            return jiyuVoiceId;
        }
        if (isNonBlank(minsuVoiceId)) {
            return minsuVoiceId;
        }
        return null;
    }

    public boolean isConfigured() {
        return isApiKeyConfigured() && resolveVoiceId(null) != null;
    }

    @Override
    public String toString() {
        return "TypecastProperties["
                + "apiKeyConfigured=" + isApiKeyConfigured()
                + ", baseUrl=" + baseUrl
                + ", model=" + model
                + ", language=" + language
                + ", audioFormat=" + audioFormat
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

    private static String stripQuotes(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2) {
            if ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                    || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
                return trimmed.substring(1, trimmed.length() - 1).trim();
            }
        }
        return trimmed;
    }
}
