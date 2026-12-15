package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;

/**
 * 연습 주제 후보 DTO (ERD v5 practice_topics 매핑).
 * isDefault가 false이면 보호자가 등록한 커스텀 주제를 의미한다.
 */
public record TopicCandidate(
        Long topicId,
        PlaceCode placeCode,
        String title,
        EmotionType npcEmotion,
        String situation,
        String targetSkill,
        Integer difficulty,
        Boolean isDefault
) {
    public TopicCandidate {
        if (isDefault == null) {
            isDefault = Boolean.TRUE;
        }
        if (difficulty == null || difficulty < 1 || difficulty > 3) {
            difficulty = 1;
        }
        if (npcEmotion == null) {
            npcEmotion = EmotionType.HAPPY;
        }
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
    }
}
