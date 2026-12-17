package com.onestep.ai.report;

import com.onestep.ai.common.model.ReportStatus;
import java.util.List;

/**
 * F1314 AI 성장 리포트 생성 응답 DTO.
 * summary / homeMission은 기존 ERD v5 guardian_reports 컬럼에 그대로 저장 가능한 완성형 한국어 보고서이고,
 * detail / metrics / updatedLearningProfile은 대시보드·상담사 UI·child_learning_profiles UPSERT용 구조화 데이터다.
 * 실서버 LLM 호출 실패 시에도 안전 템플릿으로 summary/homeMission을 채워 주며, retryRecommended=true(status=FAILED)로
 * BE의 [다시 생성] 정책과 호환된다.
 */
public record ReportGenerateResponse(
        Long sessionId,
        ReportStatus status,
        String summary,
        String homeMission,
        GrowthReportDetail detail,
        ClinicalMetricsSummary metrics,
        UpdatedLearningProfile updatedLearningProfile,
        int ragDocsUsed,
        List<String> ragSources,
        String modelUsed,
        boolean isFallback,
        boolean retryRecommended,
        long elapsedMs
) {
}
