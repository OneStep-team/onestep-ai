package com.onestep.ai.client;

import com.onestep.ai.config.GmsAiProperties;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * AI 호출 공통 회복탄력성(Resilience) 실행기.
 * - NF1308: 총 허용 시간(기본 10초) 초과 시 즉시 Fallback 대체
 * - F1324 / NF1306: 검증 실패 또는 예외 시 최대 1회 재시도 후 재실패 시 Fallback 대체
 */
@Component
public class AiResilientExecutor {

    private static final Logger log = LoggerFactory.getLogger(AiResilientExecutor.class);
    private static final int DEFAULT_MAX_RETRIES = 1;

    private final GmsAiProperties properties;
    private final Executor aiAsyncExecutor;

    public AiResilientExecutor(
            GmsAiProperties properties,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.properties = properties;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    public static <T> Future<T> submit(Executor executor, Supplier<T> task) {
        return (executor instanceof ExecutorService es)
                ? es.submit(task::get)
                : CompletableFuture.supplyAsync(task, executor);
    }

    public <T> AiExecutionResult<T> execute(
            Supplier<T> aiCall,
            Predicate<T> validator,
            Supplier<T> fallbackSupplier
    ) {
        return execute(
                aiCall,
                validator,
                fallbackSupplier,
                Duration.ofSeconds(properties.timeoutSeconds()),
                DEFAULT_MAX_RETRIES
        );
    }

    public <T> AiExecutionResult<T> execute(
            Supplier<T> aiCall,
            Predicate<T> validator,
            Supplier<T> fallbackSupplier,
            Duration totalTimeout,
            int maxRetries
    ) {
        long startNanos = System.nanoTime();
        long deadlineNanos = startNanos + totalTimeout.toNanos();
        int maxAttempts = Math.max(1, 1 + maxRetries);
        String lastFailureReason = "UNKNOWN";

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMs <= 0) {
                lastFailureReason = "TIMEOUT";
                log.warn("[AI Executor] 제한 시간({}ms) 소진으로 Fallback으로 전환합니다.", totalTimeout.toMillis());
                return AiExecutionResult.fallback(
                        fallbackSupplier.get(),
                        attempt - 1,
                        elapsedMs(startNanos),
                        lastFailureReason
                );
            }

            Future<T> future = submit(aiAsyncExecutor, aiCall);
            try {
                T result = future.get(remainingMs, TimeUnit.MILLISECONDS);

                if (result != null && validator.test(result)) {
                    return AiExecutionResult.success(result, attempt, elapsedMs(startNanos));
                }

                lastFailureReason = "VALIDATION_FAILED";
                log.warn("[AI Executor] 응답 검증 실패 (attempt={}/{}).", attempt, maxAttempts);
            } catch (InterruptedException ex) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                lastFailureReason = "INTERRUPTED";
                log.warn("[AI Executor] AI 호출 인터럽트 (attempt={}/{})", attempt, maxAttempts);
                return AiExecutionResult.fallback(
                        fallbackSupplier.get(),
                        attempt,
                        elapsedMs(startNanos),
                        lastFailureReason
                );
            } catch (Exception ex) {
                future.cancel(true);
                if (isTimeout(ex)) {
                    lastFailureReason = "TIMEOUT";
                    log.warn("[AI Executor] AI 호출 타임아웃 ({}ms 초과, attempt={}/{}) -> 즉시 Fallback 전환.",
                            totalTimeout.toMillis(), attempt, maxAttempts);
                    return AiExecutionResult.fallback(
                            fallbackSupplier.get(),
                            attempt,
                            elapsedMs(startNanos),
                            lastFailureReason
                    );
                }
                lastFailureReason = "ERROR";
                log.warn("[AI Executor] AI 호출 예외 발생 (attempt={}/{}): {}",
                        attempt, maxAttempts, rootMessage(ex));
            }
        }

        return AiExecutionResult.fallback(
                fallbackSupplier.get(),
                maxAttempts,
                elapsedMs(startNanos),
                lastFailureReason
        );
    }

    private boolean isTimeout(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof TimeoutException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private String rootMessage(Throwable ex) {
        Throwable cursor = ex;
        while (cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        return cursor.getMessage() != null ? cursor.getMessage() : cursor.getClass().getSimpleName();
    }

    private long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
