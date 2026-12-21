package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;

/**
 * 보호자 커스텀 연습 주제 생성·요약 요청 DTO (POST /api/ai/topics/summarize).
 */
public record TopicSummarizeRequest(
        PlaceCode placeCode,
        String rawGuardianPrompt,
        EmotionType preferredEmotion,
        String titleHint,
        String preferredSkill,
        Integer preferredDifficulty,
        ChildProfileContext childProfile,
        List<String> recentTopicTitles,
        List<String> excludeTitles
) {
    public TopicSummarizeRequest {
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
        if (rawGuardianPrompt == null) {
            rawGuardianPrompt = "";
        }
        if (titleHint == null) {
            titleHint = "";
        }
        if (preferredSkill == null) {
            preferredSkill = "";
        }
        if (recentTopicTitles == null) {
            recentTopicTitles = List.of();
        }
        if (excludeTitles == null) {
            excludeTitles = List.of();
        }
    }

    public TopicSummarizeRequest(
            PlaceCode placeCode,
            String rawGuardianPrompt,
            EmotionType preferredEmotion
    ) {
        this(placeCode, rawGuardianPrompt, preferredEmotion, "", "", null, null, List.of(), List.of());
    }
}
