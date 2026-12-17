package com.onestep.ai.report;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F1314 AI 성장 리포트 생성 REST 컨트롤러.
 * BE(@Async 스레드)가 학습 세션 종료 시 호출하여 summary, homeMission, 상세 분석 및 2군 스냅샷을 반환받는다.
 */
@RestController
@RequestMapping("/api/ai/reports")
public class ReportController {

    private final GrowthReportService growthReportService;

    public ReportController(GrowthReportService growthReportService) {
        this.growthReportService = growthReportService;
    }

    @PostMapping("/generate")
    public ReportGenerateResponse generate(@RequestBody(required = false) ReportGenerateRequest request) {
        return growthReportService.generate(request);
    }
}
