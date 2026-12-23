package com.onestep.ai.dialogue;

import com.onestep.ai.fallback.DialogueTurn;

/**
 * 정답 제출 응답 DTO.
 * FE가 comm_level별 recommendedTransitionDelayMs(L1 3.5s / L2 2.5s / L3 2.0s) 동안 칭찬 반응을 보여준 뒤
 * 추가 대기 0ms로 전환할 nextTurn을 함께 반환한다.
 */
public record NextTurnResponse(
        int completedTurnNo,
        String praiseReaction,
        DialogueTurn nextTurn,
        boolean refinedApplied,
        boolean isFallback,
        int recommendedTransitionDelayMs
) {
}
