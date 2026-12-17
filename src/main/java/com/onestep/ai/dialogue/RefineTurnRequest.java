package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.PlaceCode;

/**
 * 오답 또는 '잘 모르겠어' 선택 시 즉시 반응 반환 + 다음 턴 비동기 리파인 트리거 요청 DTO.
 * placeCode를 함께 보내면 서버 재시작 등으로 캐시가 비었을 때도 원래 장소의 기본 콘텐츠로 안전 대체한다.
 * responseLatencyMs(선택)는 NPC 대사 표시 후 아동이 선택지를 고르기까지의 반응 잠복기(ms)다.
 */
public record RefineTurnRequest(
        int currentTurnNo,
        Integer selectedChoiceIndex,
        String selectedChoiceText,
        boolean isUnknown,
        int attemptNo,
        String freeText,
        PlaceCode placeCode,
        Integer responseLatencyMs
) {
    public RefineTurnRequest {
        if (attemptNo <= 0) {
            attemptNo = 1;
        }
    }

    public RefineTurnRequest(
            int currentTurnNo,
            Integer selectedChoiceIndex,
            String selectedChoiceText,
            boolean isUnknown,
            int attemptNo,
            String freeText
    ) {
        this(currentTurnNo, selectedChoiceIndex, selectedChoiceText, isUnknown, attemptNo, freeText, null, null);
    }

    public RefineTurnRequest(
            int currentTurnNo,
            Integer selectedChoiceIndex,
            String selectedChoiceText,
            boolean isUnknown,
            int attemptNo,
            String freeText,
            PlaceCode placeCode
    ) {
        this(currentTurnNo, selectedChoiceIndex, selectedChoiceText, isUnknown, attemptNo, freeText, placeCode, null);
    }
}
