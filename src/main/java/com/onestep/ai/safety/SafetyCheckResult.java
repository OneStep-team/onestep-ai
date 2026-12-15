package com.onestep.ai.safety;

import com.onestep.ai.common.model.AlertCategory;

/**
 * 위험 발화 검사 결과 DTO.
 * blocked=true일 때 BE는 AI 본 처리를 중단하고 guardian_alerts 적재(shouldCreateAlert=true) 후
 * stabilizingMessage를 아동에게 즉시 노출한다.
 */
public record SafetyCheckResult(
        boolean blocked,
        AlertCategory category,
        String stabilizingMessage,
        boolean shouldCreateAlert,
        String detectionTier,
        String matchedRule
) {
    public static SafetyCheckResult safe() {
        return new SafetyCheckResult(false, null, null, false, "NONE", null);
    }

    public static SafetyCheckResult blocked(
            AlertCategory category,
            String stabilizingMessage,
            String detectionTier,
            String matchedRule
    ) {
        return new SafetyCheckResult(true, category, stabilizingMessage, true, detectionTier, matchedRule);
    }
}
