package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.fallback.DialogueTurn;

/**
 * 짧은 대화 시작 응답 DTO.
 * 4턴 초안을 AI 서버 SessionDraftCache에 저장한 뒤 1턴만 확정해 즉시 반환한다.
 */
public record CreateDraftResponse(
        Long sessionId,
        Long selectedTopicId,
        String topicTitle,
        EmotionType topicEmotion,
        String targetSkill,
        DialogueTurn firstTurn,
        boolean isFallback,
        long elapsedMs,
        int ragDocsUsed
) {
}
