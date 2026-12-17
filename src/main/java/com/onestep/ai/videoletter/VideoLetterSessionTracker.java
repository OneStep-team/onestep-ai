package com.onestep.ai.videoletter;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.onestep.ai.common.model.ExceptionType;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * 세션별 영상편지 오답 횟수 및 상세 시도 이력 누적 추적기.
 * NO_RESPONSE(10~15초 무응답)는 발달장애 아동 배려 정책에 따라 오답 카운트에서 제외한다.
 */
@Component
public class VideoLetterSessionTracker {

    public record SessionAttemptSummary(
            int totalWrongCount,
            int expressionWrongCount,
            int speechWrongCount,
            List<VideoLetterAttemptRecord> attemptLogs
    ) {
        public static SessionAttemptSummary empty() {
            return new SessionAttemptSummary(0, 0, 0, List.of());
        }
    }

    private static final class MutableSessionStats {
        final AtomicInteger totalWrongCount = new AtomicInteger(0);
        final AtomicInteger expressionWrongCount = new AtomicInteger(0);
        final AtomicInteger speechWrongCount = new AtomicInteger(0);
        final CopyOnWriteArrayList<VideoLetterAttemptRecord> logs = new CopyOnWriteArrayList<>();

        SessionAttemptSummary snapshot() {
            return new SessionAttemptSummary(
                    totalWrongCount.get(),
                    expressionWrongCount.get(),
                    speechWrongCount.get(),
                    List.copyOf(logs)
            );
        }
    }

    // shortcut: MVP 단일 AI 서버(~30 동시 사용자) 기준 인메모리 추적기. 다중 인스턴스 확장 시 Redis/DB로 이관 필요.
    private final Cache<Long, MutableSessionStats> cache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterAccess(Duration.ofMinutes(60))
            .build();

    public SessionAttemptSummary recordAttempt(Long sessionId, VideoLetterAttemptRecord record) {
        if (sessionId == null || record == null) {
            return SessionAttemptSummary.empty();
        }
        MutableSessionStats stats = cache.get(sessionId, ignored -> new MutableSessionStats());
        stats.logs.add(record);

        boolean countsAsWrong = !record.isSuccess() && record.exceptionType() != ExceptionType.NO_RESPONSE;
        if (countsAsWrong) {
            stats.totalWrongCount.incrementAndGet();
            if (!record.isBlocked()) {
                if (Boolean.FALSE.equals(record.isExpressionOk())) {
                    stats.expressionWrongCount.incrementAndGet();
                }
                if (Boolean.FALSE.equals(record.isSpeechOk())) {
                    stats.speechWrongCount.incrementAndGet();
                }
            }
        }
        return stats.snapshot();
    }

    public SessionAttemptSummary getSummary(Long sessionId) {
        if (sessionId == null) {
            return SessionAttemptSummary.empty();
        }
        MutableSessionStats stats = cache.getIfPresent(sessionId);
        return stats != null ? stats.snapshot() : SessionAttemptSummary.empty();
    }

    public void clear(Long sessionId) {
        if (sessionId != null) {
            cache.invalidate(sessionId);
        }
    }
}
