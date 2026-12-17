package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.Map;

/**
 * 영상편지 통합 판정 요청 DTO (방식 ①: MediaPipe 피크 표정·눈맞춤 수치 + 임상 지표 + 음성/텍스트 통합 전달).
 * 카메라 원본 영상은 절대 전송하지 않는다(NF1305).
 */
public record VideoLetterEvaluateRequest(
        Long sessionId,
        int attemptNo,
        boolean isGuided,
        String npcName,
        PlaceCode placeCode,
        int commLevel,
        EmotionType targetEmotion,
        String topicTitle,
        String topicSituation,
        String targetSkill,
        EmotionType detectedEmotion,
        Double confidence,
        Double eyeContactRatio,
        Boolean isExpressionOk,
        ExpressionCue expressionCue,
        ExceptionType exceptionType,
        String speechText,
        String audioBase64,
        String audioFilename,
        String audioMimeType,
        Boolean includeTtsAudio,
        Double peakConfidence,
        Double targetMatchRatio,
        Integer speechStartLatencyMs,
        Integer speechDurationMs,
        Integer targetMatchedDurationMs,
        Double facePresenceRatio,
        Boolean lowVolumeDetected,
        Map<EmotionType, Double> emotionScores
) {
    public VideoLetterEvaluateRequest {
        if (attemptNo < 1) {
            attemptNo = 1;
        } else if (attemptNo > 3) {
            attemptNo = 3;
        }
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
        if (commLevel < 1) {
            commLevel = 2;
        } else if (commLevel > 3) {
            commLevel = 3;
        }
        if (targetEmotion == null) {
            targetEmotion = EmotionType.HAPPY;
        }
        if (includeTtsAudio == null) {
            includeTtsAudio = Boolean.TRUE;
        }
        if (emotionScores == null) {
            emotionScores = Map.of();
        }
    }

    public VideoLetterEvaluateRequest(
            Long sessionId,
            int attemptNo,
            boolean isGuided,
            String npcName,
            PlaceCode placeCode,
            int commLevel,
            EmotionType targetEmotion,
            String topicTitle,
            String topicSituation,
            String targetSkill,
            EmotionType detectedEmotion,
            Double confidence,
            Double eyeContactRatio,
            Boolean isExpressionOk,
            ExpressionCue expressionCue,
            ExceptionType exceptionType,
            String speechText,
            String audioBase64,
            String audioFilename,
            String audioMimeType,
            Boolean includeTtsAudio
    ) {
        this(
                sessionId, attemptNo, isGuided, npcName, placeCode, commLevel, targetEmotion,
                topicTitle, topicSituation, targetSkill, detectedEmotion, confidence, eyeContactRatio,
                isExpressionOk, expressionCue, exceptionType, speechText, audioBase64,
                audioFilename, audioMimeType, includeTtsAudio, confidence, null,
                null, null, null, null, null, Map.of()
        );
    }

    public VideoLetterEvaluateRequest(
            Long sessionId,
            int attemptNo,
            boolean isGuided,
            String npcName,
            PlaceCode placeCode,
            int commLevel,
            EmotionType targetEmotion,
            String topicTitle,
            String topicSituation,
            String targetSkill,
            EmotionType detectedEmotion,
            Double confidence,
            Double eyeContactRatio,
            Boolean isExpressionOk,
            ExpressionCue expressionCue,
            ExceptionType exceptionType,
            String speechText,
            String audioBase64,
            String audioFilename,
            String audioMimeType,
            Boolean includeTtsAudio,
            Double peakConfidence,
            Double targetMatchRatio
    ) {
        this(
                sessionId, attemptNo, isGuided, npcName, placeCode, commLevel, targetEmotion,
                topicTitle, topicSituation, targetSkill, detectedEmotion, confidence, eyeContactRatio,
                isExpressionOk, expressionCue, exceptionType, speechText, audioBase64,
                audioFilename, audioMimeType, includeTtsAudio, peakConfidence, targetMatchRatio,
                null, null, null, null, null, Map.of()
        );
    }
}
