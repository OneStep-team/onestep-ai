package com.onestep.ai.fallback;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;

/**
 * places.default_content 및 AI 4턴 Draft 통합 모델.
 */
public record SessionDialogueDraft(
        PlaceCode placeCode,
        EmotionType topicEmotion,
        List<DialogueTurn> turns,
        Boolean fallback
) {
    public SessionDialogueDraft {
        if (fallback == null) {
            fallback = Boolean.FALSE;
        }
    }

    public SessionDialogueDraft withFallback(boolean isFallback) {
        return new SessionDialogueDraft(placeCode, topicEmotion, turns, isFallback);
    }
}
