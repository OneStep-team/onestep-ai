package com.onestep.ai.common.model;

import java.util.Locale;

/**
 * ERD v5 5감정 공식 Enum (practice_topics.npc_emotion, video_letter_attempts).
 */
public enum EmotionType {
    HAPPY("기쁨", "기뻐"),
    SAD("슬픔", "슬퍼"),
    ANGRY("화남", "화나"),
    SURPRISED("놀람", "놀라"),
    NEUTRAL("평온", "차분해");

    private final String koreanNoun;
    private final String koreanAdjective;

    EmotionType(String koreanNoun, String koreanAdjective) {
        this.koreanNoun = koreanNoun;
        this.koreanAdjective = koreanAdjective;
    }

    public String koreanNoun() {
        return koreanNoun;
    }

    public String koreanAdjective() {
        return koreanAdjective;
    }

    public static EmotionType parseOrDefault(String raw, EmotionType fallback) {
        EmotionType safeFallback = fallback != null ? fallback : HAPPY;
        if (raw == null || raw.isBlank()) {
            return safeFallback;
        }
        try {
            return EmotionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return safeFallback;
        }
    }
}
