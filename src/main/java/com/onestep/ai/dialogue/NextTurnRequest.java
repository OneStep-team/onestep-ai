package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.PlaceCode;

/**
 * 정답 제출 및 다음 턴 즉시 반환 요청 DTO.
 * responseLatencyMs(선택)는 NPC 대사 표시 후 아동이 정답을 고르기까지의 반응 잠복기(ms)다.
 */
public record NextTurnRequest(
        int currentTurnNo,
        Integer selectedChoiceIndex,
        String selectedChoiceText,
        PlaceCode placeCode,
        Integer responseLatencyMs
) {
    public NextTurnRequest(int currentTurnNo, Integer selectedChoiceIndex, String selectedChoiceText) {
        this(currentTurnNo, selectedChoiceIndex, selectedChoiceText, null, null);
    }

    public NextTurnRequest(int currentTurnNo, Integer selectedChoiceIndex, String selectedChoiceText, PlaceCode placeCode) {
        this(currentTurnNo, selectedChoiceIndex, selectedChoiceText, placeCode, null);
    }
}
