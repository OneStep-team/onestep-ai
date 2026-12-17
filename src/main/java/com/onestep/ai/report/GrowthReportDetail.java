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
        NextSessionPlan nextSessionPlan
) {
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

    public GrowthReportDetail {
        if (homeMissions == null) {
            homeMissions = List.of();
        }
    }
}
