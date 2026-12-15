package com.onestep.ai.safety;

import com.onestep.ai.common.model.AlertSource;

/**
 * 위험 발화 사전 검사 API(POST /api/ai/safety/check) 요청 DTO.
 * source가 생략되면 기본값으로 SHORT_CHAT을 사용한다.
 */
public record SafetyCheckRequest(
        AlertSource source,
        String text
) {
    public SafetyCheckRequest {
        if (source == null) {
            source = AlertSource.SHORT_CHAT;
        }
        if (text == null) {
            text = "";
        }
    }
}
