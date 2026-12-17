package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;

/**
 * 세션 내 개별 영상편지 시도(1~3차) 상세 수행 기록 (리포트 연계용).
 * 어느 시나리오에서 어떤 감정을 목표로 했고, 실제 표정/발화/오답 원인과
 * 반응 잠복기·발화 시간·얼굴 유지율·음량 저하 여부가 무엇이었는지 남긴다.
 * NO_FACE/NO_RESPONSE 예외 시 isExpressionOk/isSpeechOk는 ERD v5 BOOLEAN NULL 규약에 맞춰 null을 유지한다.
 */
public record VideoLetterAttemptRecord(
        int attemptNo,
        boolean isGuided,
        String topicTitle,
        EmotionType targetEmotion,
        EmotionType detectedEmotion,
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
        ExpressionCue dominantExpressionCue,
        Integer speechStartLatencyMs,
        Integer speechDurationMs,
        Integer targetMatchedDurationMs,
        Double facePresenceRatio,
        Boolean lowVolumeDetected,
        Integer speechWordCount
) {
    public VideoLetterAttemptRecord(
            int attemptNo,
            boolean isGuided,
            String topicTitle,
            EmotionType targetEmotion,
            EmotionType detectedEmotion,
            Double peakConfidence,
            Double targetMatchRatio,
            Double eyeContactRatio,
            String speechText,
            Boolean isExpressionOk,
            Boolean isSpeechOk,
            boolean isSuccess,
            VideoLetterFailureReason failureReason,
            ExceptionType exceptionType,
            boolean isBlocked
    ) {
        this(
                attemptNo, isGuided, topicTitle, targetEmotion, detectedEmotion,
                peakConfidence, targetMatchRatio, eyeContactRatio, speechText,
                isExpressionOk, isSpeechOk, isSuccess, failureReason, exceptionType, isBlocked,
                null, null, null, null, null, null, null
        );
    }
}
