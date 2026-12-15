package com.onestep.ai.safety;

/**
 * SafetyInputGuardrail에서 위험 발화가 감지되어 LLM 호출을 즉시 차단할 때 던지는 예외.
 * cause 또는 exception 자체에서 SafetyCheckResult(안정화 문구, AlertCategory)를 꺼낼 수 있다.
 */
public class SafetyBlockedException extends RuntimeException {

    private final SafetyCheckResult safetyResult;

    public SafetyBlockedException(SafetyCheckResult safetyResult) {
        super(safetyResult != null && safetyResult.stabilizingMessage() != null
                ? safetyResult.stabilizingMessage()
                : "위험 발화가 감지되어 AI 호출이 차단되었습니다.");
        this.safetyResult = safetyResult;
    }

    public SafetyCheckResult getSafetyResult() {
        return safetyResult;
    }
}
