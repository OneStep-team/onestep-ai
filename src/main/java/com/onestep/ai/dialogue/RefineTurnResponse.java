package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.AlertCategory;

/**
 * 오답/'잘 모르겠어' 처리 응답 DTO.
 * - '잘 모르겠어': 1차부터 hint 즉시 제공
 * - 일반 오답: 1차 선택지 npcReaction, 2차 이상 hint + highlightCorrectChoice=true
 * - 위험 발화 시: isBlocked=true, stabilizingMessage 반환 및 리파인 중단
 */
public record RefineTurnResponse(
        int turnNo,
        boolean isBlocked,
        AlertCategory alertCategory,
        String stabilizingMessage,
        String npcReaction,
        boolean highlightCorrectChoice,
        boolean refineTriggered
) {
}
