package com.onestep.ai.report;

import com.onestep.ai.common.model.EmotionType;
import java.util.List;

/**
 * 한국 아동발달센터 SOAP·영역별 경과보고서 양식을 반영한 구조화 리포트 상세 DTO.
 */
public record GrowthReportDetail(
        String sessionOverview,
        String parentStrengthSummary,
        String receptiveCognitiveAnalysis,
        String expressiveNonverbalAnalysis,
        String counselorClinicalImpression,
        String safetyObservation,
        List<HomeMissionItem> homeMissions,
        NextSessionPlan nextSessionPlan,
        SessionClinicalSnapshot clinicalSnapshot
) {
    public GrowthReportDetail(
            String sessionOverview,
            String parentStrengthSummary,
            String receptiveCognitiveAnalysis,
            String expressiveNonverbalAnalysis,
            String counselorClinicalImpression,
            String safetyObservation,
            List<HomeMissionItem> homeMissions,
            NextSessionPlan nextSessionPlan
    ) {
        this(
                sessionOverview,
                parentStrengthSummary,
                receptiveCognitiveAnalysis,
                expressiveNonverbalAnalysis,
                counselorClinicalImpression,
                safetyObservation,
                homeMissions,
                nextSessionPlan,
                null
        );
    }

    public GrowthReportDetail withClinicalSnapshot(SessionClinicalSnapshot snapshot) {
        return new GrowthReportDetail(
                sessionOverview,
                parentStrengthSummary,
                receptiveCognitiveAnalysis,
                expressiveNonverbalAnalysis,
                counselorClinicalImpression,
                safetyObservation,
                homeMissions,
                nextSessionPlan,
                snapshot
        );
    }

    public record HomeMissionItem(
            String title,
            String targetSkill,
            String situationAndPrep,
            String parentScriptExample,
            String coachingTip,
            int durationMinutes
    ) {
    }

    public record NextSessionPlan(
            EmotionType recommendedEmotion,
            String recommendedTargetSkill,
            String commLevelGuidance,
            String therapistFocusPoints
    ) {
    }

    public record SessionClinicalSnapshot(
            String placeName,
            String npcName,
            String targetEmotion,
            String targetSkill,
            Integer durationSeconds,
            String closingChoice,
            Double firstTryAccuracy,
            Double avgEyeContactRatio,
            Double eyeContactDeltaFromPrev,
            Double avgSpeechWordCount,
            String receptiveExpressiveGap,
            String goalStatus,
            String goalDetail,
            List<String> observedCommFunctions,
            List<String> confusedEmotions,
            int safetyAlertCount,
            List<TurnSnapshot> turns,
            List<AttemptSnapshot> videoAttempts,
            List<AlertSnapshot> alerts
    ) {
        public SessionClinicalSnapshot {
            if (observedCommFunctions == null) {
                observedCommFunctions = List.of();
            }
            if (confusedEmotions == null) {
                confusedEmotions = List.of();
            }
            if (turns == null) {
                turns = List.of();
            }
            if (videoAttempts == null) {
                videoAttempts = List.of();
            }
            if (alerts == null) {
                alerts = List.of();
            }
        }
    }

    public record TurnSnapshot(
            int turnNo,
            String turnRole,
            boolean firstTryCorrect,
            int totalAttempts,
            String promptCode,
            Double avgResponseLatencyMs,
            String note
    ) {
    }

    public record AttemptSnapshot(
            int attemptNo,
            boolean isGuided,
            String targetEmotion,
            String detectedEmotion,
            Double confidence,
            Double eyeContactRatio,
            Integer speechWordCount,
            String speechText,
            boolean isSuccess,
            boolean isBlocked,
            String exceptionType
    ) {
    }

    public record AlertSnapshot(
            String source,
            String category,
            String detectedText
    ) {
    }

    public GrowthReportDetail {
        if (homeMissions == null) {
            homeMissions = List.of();
        }
    }
}
