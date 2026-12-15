package com.onestep.ai.client;

/**
 * AI 호출 결과 + Fallback 여부 + 시도 횟수 + 소요 시간 메타데이터 래퍼.
 */
public record AiExecutionResult<T>(
        T data,
        boolean fallback,
        int attempts,
        long elapsedMs,
        String fallbackReason
) {
    public static <T> AiExecutionResult<T> success(T data, int attempts, long elapsedMs) {
        return new AiExecutionResult<>(data, false, attempts, elapsedMs, null);
    }

    public static <T> AiExecutionResult<T> fallback(T data, int attempts, long elapsedMs, String reason) {
        return new AiExecutionResult<>(data, true, attempts, elapsedMs, reason);
    }
}
