package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.ChildLevelTimings;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.fallback.DialogueTurn;
import java.util.List;

/**
 * 짧은 대화 시작 응답 DTO.
 * 1턴이 준비되는 즉시 comm_level별 권장 타이밍·에피소드 요약과 함께 반환하고, 2~4턴은 SessionDraftCache에 백그라운드로 채운다.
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
        String episodeSummary,
        /** 2~4턴 예비 대사. AI 서버에 닿지 않을 때 백엔드가 같은 주제로 이어 가는 데 쓴다. */
        List<DialogueTurn> backupTurns
) {
}
