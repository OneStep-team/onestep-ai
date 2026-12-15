package com.onestep.ai.dialogue;

import com.onestep.ai.fallback.DialogueTurn;

/**
 * 정답 제출 응답 DTO.
 * FE가 약 1.5초 칭찬 연출(praiseReaction)을 보여준 뒤 추가 대기 0ms로 전환할 nextTurn을 함께 반환한다.
 */
public record NextTurnResponse(
        int completedTurnNo,
        String praiseReaction,
        DialogueTurn nextTurn,
        boolean refinedApplied,
        boolean isFallback
) {
}
