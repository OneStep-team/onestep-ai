package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import java.util.List;

/**
 * 영상편지 통합 판정 및 캐시 음성 코칭·오답 누적 이력 응답 DTO.
 */
public record VideoLetterEvaluateResponse(
        int attemptNo,
        boolean isGuided,
        EmotionType targetEmotion,
        EmotionType detectedEmotion,
        Double confidence,
        Double peakConfidence,
        Double targetMatchRatio,
        Double eyeContactRatio,
        String speechText,
        Boolean isExpressionOk,
        Boolean isSpeechOk,
        boolean isSuccess,
        VideoLetterFailureReason failureReason,
        ExceptionType exceptionType,
        boolean isBlocked,
        AlertCategory alertCategory,
        String stabilizingMessage,
        String npcReaction,
        String expressionCoachingText,
        String feedbackAudioBase64,
        String feedbackAudioMimeType,
        List<FeedbackAudioClip> feedbackAudios,
        boolean playEndingAnimation,
        boolean showModelAnswer,
        String modelAnswerExpressionGuide,
        String modelAnswerSpeech,
        String evalTier,
        int totalWrongCount,
        int expressionWrongCount,
        int speechWrongCount,
        List<VideoLetterAttemptRecord> attemptLogs,
        boolean isFallback,
        long elapsedMs
) {
}
