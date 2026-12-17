package com.onestep.ai.report;

import com.onestep.ai.common.model.ReportStatus;
import java.util.List;

/**
 * F1314 AI 성장 리포트 생성 응답 DTO.
 * summary / homeMission은 기존 ERD guardian_reports 컬럼에, detail은 guardian_reports.detail(JSON) 컬럼에
 * 그대로 저장 가능한 보고서이며 updatedLearningProfile은 child_learning_profiles UPSERT용 스냅샷이다.
 * (ClinicalMetricsSummary는 AI 서버 내부 LLM 환각 방지 계산 전용으로만 사용하고, 대시보드 차트는 BE가 7~9번 SQL로 집계한다.)
 * 실서버 LLM 호출 실패 시에도 안전 템플릿으로 summary/homeMission/detail을 채워 주며, retryRecommended=true(status=FAILED)로
 * BE의 [다시 생성] 정책과 호환된다.
 */
public record ReportGenerateResponse(
        Long sessionId,
        ReportStatus status,
        String summary,
        String homeMission,
        GrowthReportDetail detail,
        UpdatedLearningProfile updatedLearningProfile,
        int ragDocsUsed,
        List<String> ragSources,
        String modelUsed,
        boolean isFallback,
        boolean retryRecommended,
        long elapsedMs
) {
}
