package com.onestep.ai.report;

import com.onestep.ai.report.ClinicalMetricsSummary.TurnAnalysis;
import com.onestep.ai.report.GrowthReportDetail.HomeMissionItem;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 한국 아동발달센터 SOAP 경과보고서 양식에 맞춰
 * guardian_reports.summary / home_mission TEXT 컬럼용 완성형 한국어 문단을 조립한다.
 */
@Component
public class ReportMarkdownFormatter {

    public String formatSummary(
            ReportGenerateRequest req,
            ClinicalMetricsSummary metrics,
            GrowthReportDetail detail
    ) {
        String quantitativeSnapshot = buildQuantitativeSnapshot(metrics);

        return """
                [1. 회기 개요 및 보호자 강점 요약]
                %s
                - 강점 및 격려: %s

                [2. 영역별 객관적 수행 분석 (수용·사회인지 / 표현·비언어)]
                %s
                - 수용·사회인지(짧은 대화 1~3턴): %s
                - 표현·화용·비언어(영상편지): %s

                [3. 상담사·언어재활사용 임상 종합 소견]
                %s

                [4. 안전 및 정서 관찰 보고]
                %s

                [5. 차기 회기 중재 방향]
                - 권장 연습 목표: %s (%s)
                - 의사소통 수준·속도 제언: %s
                - 치료사/보호자 중점 관찰: %s
                """.formatted(
                detail.sessionOverview(),
                detail.parentStrengthSummary(),
                quantitativeSnapshot,
                detail.receptiveCognitiveAnalysis(),
                detail.expressiveNonverbalAnalysis(),
                detail.counselorClinicalImpression(),
                detail.safetyObservation(),
                detail.nextSessionPlan().recommendedEmotion().koreanNoun(),
                detail.nextSessionPlan().recommendedTargetSkill(),
                detail.nextSessionPlan().commLevelGuidance(),
                detail.nextSessionPlan().therapistFocusPoints()
        ).trim();
    }

    public String formatHomeMission(GrowthReportDetail detail) {
        StringBuilder sb = new StringBuilder("[가정연계 사회성·의사소통 지도계획]\n");
        List<HomeMissionItem> items = detail.homeMissions();
        for (int i = 0; i < items.size(); i++) {
            HomeMissionItem m = items.get(i);
            sb.append("\n")
                    .append(i + 1)
                    .append(". ")
                    .append(m.title())
                    .append(" [목표 기술: ")
                    .append(m.targetSkill())
                    .append(" / 권장 ")
                    .append(m.durationMinutes())
                    .append("분]\n")
                    .append("   - 놀이 상황 및 준비: ")
                    .append(m.situationAndPrep())
                    .append("\n")
                    .append("   - 부모님 대화 예시: \"")
                    .append(m.parentScriptExample())
                    .append("\"\n")
                    .append("   - 지도 팁: ")
                    .append(m.coachingTip());
            if (i < items.size() - 1) {
                sb.append("\n");
            }
        }
        return sb.toString().trim();
    }

    private static String buildQuantitativeSnapshot(ClinicalMetricsSummary m) {
        String turnStats = m.turnSummaries().isEmpty()
                ? "대화 기록 없음"
                : m.turnSummaries().stream()
                .map(ReportMarkdownFormatter::formatTurnBadge)
                .collect(Collectors.joining(", "));
        String eyeText = m.avgEyeContactRatio() != null
                ? m.avgEyeContactRatio() + "%" + (m.eyeContactDeltaFromPrev() != null
                ? String.format(" (%+.1f%%p)", m.eyeContactDeltaFromPrev())
                : "")
                : "미측정";
        String speechSummary = m.actualSpeeches().isEmpty()
                ? "없음"
                : String.join(" / ", m.actualSpeeches());

        String firstTryText = m.turnSummaries().isEmpty()
                ? "미측정"
                : String.format("%.1f%%", m.overallFirstTryAccuracy());

        return "- 핵심 수치 요약: 짧은 대화 1차 독립정답률 %s (%s) | '잘 모르겠어' %d회 | 영상편지 %s (%d회 시도, 눈맞춤 %s, 촉구단계 %s, 아동 발화: \"%s\")"
                .formatted(
                        firstTryText,
                        turnStats,
                        m.totalUnknownCount(),
                        m.videoSucceeded() ? "성공" : (m.videoLetterPerformed() ? "도움 필요" : "미진행"),
                        m.videoAttemptCount(),
                        eyeText,
                        GrowthReportService.videoPromptKorean(m.videoPromptLevel()),
                        speechSummary
                );
    }

    private static String formatTurnBadge(TurnAnalysis t) {
        return t.turnNo() + "턴(" + GrowthReportService.promptLevelKorean(t.promptLevel()) + ")";
    }
}
