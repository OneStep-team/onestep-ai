package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;

/**
 * 전환 예고 카드(SCR-SES-002) 진입 시 시나리오 맞춤 음성 3종(인사·말하기 힌트·축하)을 사전 합성하기 위한 요청 DTO.
 */
public record PrepareVideoLetterRequest(
        PlaceCode placeCode,
        String npcName,
        String childNickname,
        Integer commLevel,
        EmotionType targetEmotion,
        String topicTitle,
        String topicSituation,
        String targetSkill,
        String modelAnswerSpeech
) {
}
