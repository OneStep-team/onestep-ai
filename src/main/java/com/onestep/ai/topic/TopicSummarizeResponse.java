package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import java.util.List;

/**
 * 보호자 연습 주제 초안 생성 응답 DTO (practice_topics INSERT/수정 폼 + 미리 보기용).
 */
public record TopicSummarizeResponse(
        String title,
        EmotionType npcEmotion,
        String situation,
        String targetSkill,
        int difficulty,
        boolean fallback,
        boolean blocked,
        String stabilizingMessage,
        long elapsedMs,
        FirstTurnPreview firstTurnPreview,
        String coachingTip
) {
    public record FirstTurnPreview(
            String npcLine,
            List<PreviewChoice> choices
    ) {
        public FirstTurnPreview {
            if (choices == null) {
                choices = List.of();
            }
        }
    }

    public record PreviewChoice(
            String text,
            boolean recommended
    ) {
    }

    public TopicSummarizeResponse(
            String title,
            EmotionType npcEmotion,
            String situation,
            String targetSkill,
            int difficulty,
            boolean fallback,
            boolean blocked,
            String stabilizingMessage,
            long elapsedMs
    ) {
        this(title, npcEmotion, situation, targetSkill, difficulty, fallback, blocked, stabilizingMessage, elapsedMs, null, null);
    }
}
