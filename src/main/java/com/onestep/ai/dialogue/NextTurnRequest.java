package com.onestep.ai.dialogue;

/**
 * 정답 제출 및 다음 턴 즉시 반환 요청 DTO.
 */
public record NextTurnRequest(
        int currentTurnNo,
        Integer selectedChoiceIndex,
        String selectedChoiceText
) {
}
