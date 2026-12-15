package com.onestep.ai.fallback;

import com.onestep.ai.common.model.TurnRole;
import java.util.List;

/**
 * chat_turns 1개 턴(1~4턴) 구조 (AI Draft & 기본 콘텐츠 공용).
 */
public record DialogueTurn(
        int turnNo,
        TurnRole turnRole,
        String npcLine,
        String hint,
        List<DialogueChoice> choices
) {
}
