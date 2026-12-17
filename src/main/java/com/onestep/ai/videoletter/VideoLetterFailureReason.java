package com.onestep.ai.videoletter;

/**
 * 영상편지 실패·예외 원인 분류 (7단계 성장 리포트 오답 원인 집계용).
 */
public enum VideoLetterFailureReason {
    NONE,
    EXPRESSION_MISMATCH,
    SPEECH_MISMATCH,
    BOTH_MISMATCH,
    NO_FACE,
    NO_RESPONSE,
    SAFETY_BLOCKED
}
