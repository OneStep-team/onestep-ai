package com.onestep.ai.report;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterFailureReason;
import java.util.List;
import java.util.Map;

/**
 * F1314 AI 성장 리포트 생성 요청 DTO.
 * 기존 ERD v5(chat_turns, chat_answers, video_letter_attempts, guardian_alerts) 집계 입력과
 * Optional 임상 확장 지표(반응 잠복기, 표정 세부 점수, 이전 추이)를 함께 수신한다.
 */
public record ReportGenerateRequest(
        Long sessionId,
        SessionStatus sessionStatus,
        PlaceCode placeCode,
        String npcName,
        Long topicId,
        String topicTitle,
        String topicSituation,
        EmotionType targetEmotion,
        String targetSkill,
        ClosingChoice closingChoice,
        boolean isFallback,
        Integer durationSeconds,
        ChildProfileContext childProfile,
        List<ChatTurnMetric> chatTurns,
        List<VideoLetterAttemptMetric> videoLetterAttempts,
        List<SafetyAlertMetric> safetyAlerts,
        PreviousBaselineMetric previousBaseline,
        List<RagDocumentInput> ragDocuments
) {
    public record ChatAnswerMetric(
            int attemptNo,
            String answerText,
            Boolean isCorrect,
            boolean isUnknown,
            boolean isBlocked,
            AlertCategory alertCategory,
            ChoiceType choiceType,
            Boolean highlightShown,
            Integer responseLatencyMs
    ) {
    }

    public record ChatTurnMetric(
            int turnNo,
            TurnRole turnRole,
            String npcLine,
            String hint,
            List<ChatAnswerMetric> answers
    ) {
        public ChatTurnMetric {
            if (answers == null) {
                answers = List.of();
            }
        }
    }

    public record VideoLetterAttemptMetric(
            int attemptNo,
            boolean isGuided,
            EmotionType targetEmotion,
            EmotionType detectedEmotion,
            Double confidence,
            Double peakConfidence,
            Double targetMatchRatio,
            Integer targetMatchedDurationMs,
            Double eyeContactRatio,
            Double facePresenceRatio,
            Integer maxNoFaceGapMs,
            String speechText,
            Boolean isExpressionOk,
            Boolean isSpeechOk,
            boolean isSuccess,
            VideoLetterFailureReason failureReason,
            ExceptionType exceptionType,
            boolean isBlocked,
            AlertCategory alertCategory,
            ExpressionCue expressionCue,
            Integer speechStartLatencyMs,
            Integer speechDurationMs,
            Boolean lowVolumeDetected,
            Integer speechWordCount,
            Map<EmotionType, Double> emotionScores
    ) {
        public VideoLetterAttemptMetric {
            if (emotionScores == null) {
                emotionScores = Map.of();
            }
        }
    }

    public record SafetyAlertMetric(
            AlertSource source,
            AlertCategory category,
            String detectedText
    ) {
    }

    public record PreviousBaselineMetric(
            Integer previousSessionCount,
            Double prevShortChatFirstTryRate,
            Double prevUnknownRate,
            Double prevVideoLetterSuccessRate,
            Double prevAvgEyeContactRatio,
            Map<EmotionType, UpdatedLearningProfile.EmotionStat> cumulativeEmotionStats,
            Map<EmotionType, EmotionType> previousConfusedPairs,
            List<Long> recentTopicIds,
            List<String> recentEpisodeSummaries,
            List<ClosingChoice> recentClosingChoices,
            String lastHomeMission
    ) {
        public PreviousBaselineMetric {
            if (cumulativeEmotionStats == null) {
                cumulativeEmotionStats = Map.of();
            }
            if (previousConfusedPairs == null) {
                previousConfusedPairs = Map.of();
            }
            if (recentTopicIds == null) {
                recentTopicIds = List.of();
            }
            if (recentEpisodeSummaries == null) {
                recentEpisodeSummaries = List.of();
            }
            if (recentClosingChoices == null) {
                recentClosingChoices = List.of();
            }
        }
    }

    public ReportGenerateRequest {
        if (sessionStatus == null) {
            sessionStatus = SessionStatus.DONE;
        }
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
        if (npcName == null || npcName.isBlank()) {
            npcName = placeCode == PlaceCode.BAKERY ? "지유" : "민수";
        }
        if (targetEmotion == null) {
            targetEmotion = EmotionType.HAPPY;
        }
        if (childProfile == null) {
            childProfile = new ChildProfileContext(null, null, null, null, null, null, null, null, null, null, null);
        }
        if (chatTurns == null) {
            chatTurns = List.of();
        }
        if (videoLetterAttempts == null) {
            videoLetterAttempts = List.of();
        }
        if (safetyAlerts == null) {
            safetyAlerts = List.of();
        }
        if (ragDocuments == null) {
            ragDocuments = List.of();
        }
    }
}
