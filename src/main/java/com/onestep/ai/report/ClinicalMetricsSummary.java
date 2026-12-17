package com.onestep.ai.report;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.videoletter.ExpressionCue;
import java.util.List;

/**
 * 7단계 AI 리포트 생성 전 Java에서 결정론적으로 산출하는 객관적·임상 지표 요약.
 * LLM이 수치 계산을 착각하지 않도록 모든 정량·촉구·수용/표현 격차 지표를 사전 계산해 전달한다.
 */
public record ClinicalMetricsSummary(
        List<TurnAnalysis> turnSummaries,
        double overallFirstTryAccuracy,
        int totalWrongCount,
        int totalUnknownCount,
        TurnRole weakTurnRole,
        Double avgDialogueLatencyMs,
        boolean videoLetterPerformed,
        int videoAttemptCount,
        boolean videoSucceeded,
        VideoPromptLevel videoPromptLevel,
        Double avgConfidence,
        Double maxPeakConfidence,
        Double avgTargetMatchRatio,
        Double avgEyeContactRatio,
        Double eyeContactDeltaFromPrev,
        List<String> confusedEmotions,
        ExpressionCue dominantExpressionCue,
        List<String> actualSpeeches,
        Double avgSpeechWordCount,
        Double avgSpeechStartLatencyMs,
        int noFaceCount,
        int noResponseCount,
        int lowVolumeCount,
        ReceptiveExpressiveGap receptiveExpressiveGap,
        int safetyAlertCount,
        List<ConsolidatedAlert> consolidatedAlerts
) {
    public enum PromptLevel {
        INDEPENDENT,
        VERBAL_HINT,
        VISUAL_HIGHLIGHT,
        UNKNOWN_ASSISTED,
        NOT_RECORDED
    }

    public enum VideoPromptLevel {
        INDEPENDENT_1ST,
        VOICE_COACHED_2ND,
        GUIDED_MODELING_3RD,
        NOT_COMPLETED,
        SKIPPED_QUIT
    }

    public enum ReceptiveExpressiveGap {
        RECEPTIVE_HIGHER_THAN_EXPRESSIVE,
        EXPRESSIVE_HIGHER_THAN_RECEPTIVE,
        BALANCED_HIGH,
        BOTH_NEED_SUPPORT,
        CHAT_ONLY_SESSION
    }

    public record TurnAnalysis(
            int turnNo,
            TurnRole turnRole,
            boolean firstTryCorrect,
            int totalAttempts,
            int wrongAttempts,
            int unknownCount,
            PromptLevel promptLevel,
            Double avgResponseLatencyMs,
            List<String> wrongChoiceTexts
    ) {
    }

    public record ConsolidatedAlert(
            AlertSource source,
            AlertCategory category,
            String detectedText
    ) {
    }
}
