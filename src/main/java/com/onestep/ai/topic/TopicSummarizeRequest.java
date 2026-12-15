package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;

/**
 * 보호자 커스텀 연습 주제 자유 프롬프트 요약 요청 DTO (POST /api/ai/topics/summarize).
 */
public record TopicSummarizeRequest(
        PlaceCode placeCode,
        String rawGuardianPrompt,
        EmotionType preferredEmotion
) {
    public TopicSummarizeRequest {
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
        if (rawGuardianPrompt == null) {
            rawGuardianPrompt = "";
        }
    }
}
