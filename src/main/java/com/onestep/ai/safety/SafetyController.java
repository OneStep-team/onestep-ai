package com.onestep.ai.safety;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F1330 위험 발화 사전 검사 엔드포인트.
 * BE가 짧은 대화 선택 또는 영상편지 STT 직후 AI 본 처리 전 먼저 호출한다.
 */
@RestController
@RequestMapping("/api/ai/safety")
public class SafetyController {

    private final SafetyGuardService safetyGuardService;

    public SafetyController(SafetyGuardService safetyGuardService) {
        this.safetyGuardService = safetyGuardService;
    }

    @PostMapping("/check")
    public SafetyCheckResult check(@RequestBody(required = false) SafetyCheckRequest request) {
        return safetyGuardService.check(request);
    }
}
