package com.onestep.ai.dialogue;

/**
 * 오답 또는 '잘 모르겠어' 선택 시 즉시 반응 반환 + 다음 턴 비동기 리파인 트리거 요청 DTO.
 */
public record RefineTurnRequest(
        int currentTurnNo,
        Integer selectedChoiceIndex,
        String selectedChoiceText,
        boolean isUnknown,
        int attemptNo,
        String freeText
) {
    public RefineTurnRequest {
        if (attemptNo <= 0) {
            attemptNo = 1;
        }
    }
}
