package com.onestep.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.config.GmsAiProperties;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AiResilientExecutorTest {

    private final AiResilientExecutor executor = new AiResilientExecutor(
            new GmsAiProperties("", null, null, null, null, null, null, null, 10, 45, true, false),
            Executors.newVirtualThreadPerTaskExecutor()
    );

    @Test
    void returnsFirstAttemptSuccessWithoutFallback() {
        AiExecutionResult<String> result = executor.execute(
                () -> "{\"ok\":true}",
                val -> val.contains("ok"),
                () -> "FALLBACK",
                Duration.ofSeconds(2),
                1
        );

        assertThat(result.fallback()).isFalse();
        assertThat(result.attempts()).isEqualTo(1);
        assertThat(result.data()).isEqualTo("{\"ok\":true}");
    }

    @Test
    void retriesOnceOnValidationFailureAndSucceeds() {
        AtomicInteger counter = new AtomicInteger();

        AiExecutionResult<String> result = executor.execute(
                () -> counter.incrementAndGet() == 1 ? "INVALID" : "{\"ok\":true}",
                val -> val.startsWith("{"),
                () -> "FALLBACK",
                Duration.ofSeconds(2),
                1
        );

        assertThat(result.fallback()).isFalse();
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.data()).isEqualTo("{\"ok\":true}");
    }

    @Test
    void fallsBackAfterRetryExhaustion() {
        AiExecutionResult<String> result = executor.execute(
                () -> {
                    throw new IllegalStateException("GMS temporary error");
                },
                val -> true,
                () -> "FALLBACK_CONTENT",
                Duration.ofSeconds(2),
                1
        );

        assertThat(result.fallback()).isTrue();
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.fallbackReason()).isEqualTo("ERROR");
        assertThat(result.data()).isEqualTo("FALLBACK_CONTENT");
    }

    @Test
    void fallsBackImmediatelyWhenTimeoutExceeded() {
        AiExecutionResult<String> result = executor.execute(
                () -> {
                    try {
                        Thread.sleep(600);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return "{\"late\":true}";
                },
                val -> true,
                () -> "FALLBACK_ON_TIMEOUT",
                Duration.ofMillis(150),
                1
        );

        assertThat(result.fallback()).isTrue();
        assertThat(result.fallbackReason()).isEqualTo("TIMEOUT");
        assertThat(result.data()).isEqualTo("FALLBACK_ON_TIMEOUT");
        assertThat(result.elapsedMs()).isLessThan(550);
    }
}
