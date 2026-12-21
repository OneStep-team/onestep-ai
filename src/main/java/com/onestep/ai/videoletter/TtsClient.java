package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import java.util.Optional;

/**
 * 영상편지 음성 코칭 TTS 클라이언트 공통 인터페이스.
 * Typecast(주) 및 OpenAI gpt-4o-mini-tts(폴백) 구현체가 공통으로 구현한다.
 */
public interface TtsClient {

    record TtsAudioResult(byte[] audio, boolean fallback) {
    }

    Optional<byte[]> synthesizeFriendlyFeedback(String text);

    default Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName) {
        return synthesizeFriendlyFeedback(text);
    }

    default Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName, EmotionType emotion) {
        return synthesizeFriendlyFeedback(text, npcName);
    }

    /**
     * 전역 코칭 클립 캐시 분리용 보이스 식별자.
     * NPC별 보이스가 다르면 서로 다른 키를 반환하고, 단일 보이스/폴백이면 "default"로 공유한다.
     */
    default String voiceKeyFor(String npcName) {
        return "default";
    }
}
