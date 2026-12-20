package com.onestep.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ElevenLabs TTS(eleven_flash_v2_5) 설정.
 * API 키 원문은 절대 로그나 응답으로 노출하지 않는다.
 */
@ConfigurationProperties(prefix = "ai.tts.elevenlabs")
public record ElevenLabsProperties(
        String apiKey,
        String baseUrl,
        String modelId,
        String outputFormat,
        String defaultVoiceId,
        String minsuVoiceId,
        String jiyuVoiceId,
        Double stability,
        Double similarityBoost,
        Double style,
        Double speed,
        int timeoutSeconds
) {
    public ElevenLabsProperties {
        apiKey = stripQuotes(apiKey);
        baseUrl = stripQuotes(baseUrl);
        modelId = stripQuotes(modelId);
        outputFormat = stripQuotes(outputFormat);
        defaultVoiceId = stripQuotes(defaultVoiceId);
        minsuVoiceId = stripQuotes(minsuVoiceId);
        jiyuVoiceId = stripQuotes(jiyuVoiceId);

        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.elevenlabs.io/v1";
        }
        if (modelId == null || modelId.isBlank()) {
            modelId = "eleven_flash_v2_5";
        }
        if (outputFormat == null || outputFormat.isBlank()) {
            outputFormat = "mp3_44100_128";
        }
        stability = clampOrDefault(stability, 0.0, 1.0, 0.5);
        similarityBoost = clampOrDefault(similarityBoost, 0.0, 1.0, 0.75);
        style = clampOrDefault(style, 0.0, 1.0, 0.0);
        speed = clampOrDefault(speed, 0.7, 1.2, 0.95);
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 8;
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
        return "ElevenLabsProperties["
                + "apiKeyConfigured=" + isApiKeyConfigured()
                + ", baseUrl=" + baseUrl
                + ", modelId=" + modelId
                + ", outputFormat=" + outputFormat
                + ", defaultVoiceConfigured=" + isNonBlank(defaultVoiceId)
                + ", minsuVoiceConfigured=" + isNonBlank(minsuVoiceId)
                + ", jiyuVoiceConfigured=" + isNonBlank(jiyuVoiceId)
                + ", stability=" + stability
                + ", similarityBoost=" + similarityBoost
                + ", style=" + style
                + ", speed=" + speed
                + ", timeoutSeconds=" + timeoutSeconds
                + "]";
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static double clampOrDefault(Double value, double min, double max, double fallback) {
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
