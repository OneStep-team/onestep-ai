package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.ChildLevelTimings;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.fallback.DialogueTurn;

/**
 * 짧은 대화 시작 응답 DTO.
 * 4턴 초안을 AI 서버 SessionDraftCache에 저장한 뒤 1턴과 comm_level별 권장 타이밍·에피소드 요약을 즉시 반환한다.
 * AI가 새 주제를 생성한 경우 selectedTopicId는 null이며 topicSituation에 1~2문장 상황 설명이 담긴다.
 */
public record CreateDraftResponse(
        Long sessionId,
        Long selectedTopicId,
        String topicTitle,
        String topicSituation,
        EmotionType topicEmotion,
        String targetSkill,
        DialogueTurn firstTurn,
        boolean isFallback,
        long elapsedMs,
        int ragDocsUsed,
        ChildLevelTimings recommendedTimings,
        String episodeSummary
) {
    public CreateDraftResponse(
            Long sessionId,
            Long selectedTopicId,
            String topicTitle,
            EmotionType topicEmotion,
            String targetSkill,
            DialogueTurn firstTurn,
            boolean isFallback,
            long elapsedMs,
            int ragDocsUsed,
            ChildLevelTimings recommendedTimings,
            String episodeSummary
    ) {
        this(
                sessionId,
                selectedTopicId,
                topicTitle,
                null,
                topicEmotion,
                targetSkill,
                firstTurn,
                isFallback,
                elapsedMs,
                ragDocsUsed,
                recommendedTimings,
                episodeSummary
        );
    }
}
