package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;

/**
 * 보호자 프롬프트 핵심 요약 응답 DTO (practice_topics INSERT/수정 폼 채움용).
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
        long elapsedMs
) {
}
