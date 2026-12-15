package com.onestep.ai.fallback;

import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;

/**
 * chat_turns.choices JSON 내부 선택지 항목 (AI Draft & 기본 콘텐츠 공용).
 */
public record DialogueChoice(
        int index,
        String text,
        String emoji,
        Boolean isCorrect,
        boolean isUnknown,
        ChoiceType choiceType,
        ClosingChoice closingChoice,
        String npcReaction
) {
}
