package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import java.util.Optional;

/**
 * 영상편지 음성 코칭 TTS 클라이언트 공통 인터페이스.
 * npcName이 없으면(null) 영상통화 안내 음성, 있으면 해당 NPC(민수/지유)의 피드백 음성으로 합성한다.
 */
public interface TtsClient {

    Optional<byte[]> synthesizeFriendlyFeedback(String text);

    default Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName) {
        return synthesizeFriendlyFeedback(text);
    }

    default Optional<byte[]> synthesizeFriendlyFeedback(String text, String npcName, EmotionType emotion) {
        return synthesizeFriendlyFeedback(text, npcName);
    }

    /**
     * 전역 코칭 클립 캐시 분리용 보이스 식별자.
     * 보이스가 다르면 서로 다른 키를 반환하고, 보이스가 정해지지 않으면 "default"를 반환한다.
     */
    default String voiceKeyFor(String npcName) {
        return "default";
    }
}
