package com.onestep.ai.dialogue;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.fallback.SessionDialogueDraft;
import com.onestep.ai.topic.TopicCandidate;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * 방안 D(Draft-First + 오답 선제 리파인)용 세션 4턴 초안 메모리 캐시.
 * ERD v5 테이블에 컬럼을 추가하지 않고 세션 중 0ms 턴 전환과 비동기 리파인 교체를 지원한다.
 */
@Component
public class SessionDraftCache {

    public record CachedSessionDraft(
            Long sessionId,
            PlaceCode placeCode,
            String npcName,
            int commLevel,
            TopicCandidate selectedTopic,
            SessionDialogueDraft initialDraft,
            CompletableFuture<SessionDialogueDraft> fullDraft,
            ConcurrentMap<Integer, DialogueTurn> refinedTurns,
            AtomicInteger revision,
            boolean fallback,
            String dbDefaultContentJson
    ) {
        /** 백그라운드 생성이 끝났으면 전체 초안, 아직이면 1턴 + 주제 기반 예비 2~4턴. */
        public SessionDialogueDraft draft() {
            return fullDraft.isCompletedExceptionally() ? initialDraft : fullDraft.getNow(initialDraft);
        }

        /** 백그라운드 생성 완료를 최대 maxWait까지 기다린다. 넘기면 예비 초안을 돌려준다. */
        public SessionDialogueDraft awaitDraft(Duration maxWait) {
            try {
                return fullDraft.get(maxWait.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException ex) {
                // 예비 초안으로 진행
            }
            return draft();
        }
    }

    // shortcut: MVP 단일 AI 서버(~30 동시 사용자) 기준 인메모리 캐시. 다중 인스턴스 수평 확장 시 Redis로 교체 필요.
    private final Cache<Long, CachedSessionDraft> cache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterAccess(Duration.ofMinutes(60))
            .build();

    public void put(
            Long sessionId,
            PlaceCode placeCode,
            String npcName,
            int commLevel,
            TopicCandidate selectedTopic,
            SessionDialogueDraft draft,
            boolean fallback,
            String dbDefaultContentJson
    ) {
        put(sessionId, placeCode, npcName, commLevel, selectedTopic, draft,
                CompletableFuture.completedFuture(draft), fallback, dbDefaultContentJson);
    }

    public void put(
            Long sessionId,
            PlaceCode placeCode,
            String npcName,
            int commLevel,
            TopicCandidate selectedTopic,
            SessionDialogueDraft draft,
            CompletableFuture<SessionDialogueDraft> fullDraft,
            boolean fallback,
            String dbDefaultContentJson
    ) {
        if (sessionId == null || draft == null) {
            return;
        }
        cache.put(sessionId, new CachedSessionDraft(
                sessionId,
                placeCode,
                npcName,
                commLevel,
                selectedTopic,
                draft,
                fullDraft,
                new ConcurrentHashMap<>(),
                new AtomicInteger(0),
                fallback,
                dbDefaultContentJson
        ));
    }

    public Optional<CachedSessionDraft> get(Long sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(cache.getIfPresent(sessionId));
    }

    public void putRefinedTurn(Long sessionId, int turnNo, DialogueTurn refinedTurn) {
        if (sessionId == null || refinedTurn == null) {
            return;
        }
        CachedSessionDraft entry = cache.getIfPresent(sessionId);
        if (entry != null) {
            entry.refinedTurns().put(turnNo, refinedTurn);
            entry.revision().incrementAndGet();
        }
    }

    public void evict(Long sessionId) {
        if (sessionId != null) {
            cache.invalidate(sessionId);
        }
    }
}
