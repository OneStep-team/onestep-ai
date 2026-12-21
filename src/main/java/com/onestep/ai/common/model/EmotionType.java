package com.onestep.ai.common.model;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * ERD v5 5감정 공식 Enum (practice_topics.npc_emotion, video_letter_attempts).
 */
public enum EmotionType {
    HAPPY("기쁨", "기뻐", "기쁜"),
    SAD("슬픔", "슬퍼", "슬픈"),
    ANGRY("화남", "화나", "화난"),
    SURPRISED("놀람", "놀라", "깜짝 놀란"),
    NEUTRAL("평온", "차분해", "차분한");

    private final String koreanNoun;
    private final String koreanAdjective;
    private final String koreanModifier;

    EmotionType(String koreanNoun, String koreanAdjective, String koreanModifier) {
        this.koreanNoun = koreanNoun;
        this.koreanAdjective = koreanAdjective;
        this.koreanModifier = koreanModifier;
    }

    public String koreanNoun() {
        return koreanNoun;
    }

    public String koreanAdjective() {
        return koreanAdjective;
    }

    public String koreanModifier() {
        return koreanModifier;
    }

    public static EmotionType parseOrDefault(String raw, EmotionType fallback) {
        EmotionType safeFallback = fallback != null ? fallback : HAPPY;
        EmotionType parsed = parseOrNull(raw);
        return parsed != null ? parsed : safeFallback;
    }

    public static EmotionType parseOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EmotionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static Map<String, Double> normalizeEmotionScores(Map<String, Double> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : raw.entrySet()) {
            EmotionType parsed = parseOrNull(entry.getKey());
            Double value = entry.getValue();
            if (parsed == null || value == null || !Double.isFinite(value)) {
                continue;
            }
            double clamped = Math.max(0.0, Math.min(1.0, value));
            double rounded = Math.round(clamped * 1000.0) / 1000.0;
            normalized.merge(parsed.name(), rounded, Math::max);
        }
        return normalized.isEmpty() ? Map.of() : Map.copyOf(normalized);
    }
}
