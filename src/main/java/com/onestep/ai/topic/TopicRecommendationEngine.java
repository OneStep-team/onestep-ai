package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 보호자 커스텀 주제 우선 학습 + 5감정 편향 방지를 위한 3중 스케줄러.
 * 1) 연속 동일 주제 출제 방지
 * 2) 최근 10세션 기준 커스텀 주제 비중 최대 40% 상한 (연속 2회 커스텀 시 기본 풀 선택)
 * 3) 최근 출제 빈도 감쇠 + 약한 감정/약한 목표 기술 가중치 보정
 */
@Component
public class TopicRecommendationEngine {

    private static final double CUSTOM_RATIO_CAP = 0.40;
    private static final int RECENT_WINDOW_SIZE = 10;

    public TopicCandidate recommend(
            TopicCandidate fixedTopic,
            List<TopicCandidate> candidates,
            PlaceCode placeCode,
            ChildProfileContext profile
    ) {
        return recommend(fixedTopic, candidates, placeCode, profile, ThreadLocalRandom.current());
    }

    public TopicCandidate recommend(
            TopicCandidate fixedTopic,
            List<TopicCandidate> candidates,
            PlaceCode placeCode,
            ChildProfileContext profile,
            RandomGenerator rng
    ) {
        if (fixedTopic != null) {
            return fixedTopic;
        }

        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;
        List<TopicCandidate> placePool = filterByPlace(candidates, resolvedPlace);
        if (placePool.isEmpty()) {
            return builtinDefault(resolvedPlace);
        }
        if (placePool.size() == 1) {
            return placePool.get(0);
        }

        List<Long> recentWindow = extractRecentWindow(profile);
        Long lastTopicId = recentWindow.isEmpty() ? null : recentWindow.get(0);

        // Layer 1: 직전 세션과 동일한 주제 연속 출제 방지 (후보가 2개 이상일 때)
        List<TopicCandidate> nonRepeatPool = lastTopicId == null
                ? placePool
                : placePool.stream()
                .filter(t -> !Objects.equals(t.topicId(), lastTopicId))
                .toList();
        if (nonRepeatPool.isEmpty()) {
            nonRepeatPool = placePool;
        }

        // Layer 2: 커스텀 주제 최대 40% 상한 적용
        List<TopicCandidate> customPool = nonRepeatPool.stream()
                .filter(t -> !Boolean.TRUE.equals(t.isDefault()))
                .toList();
        List<TopicCandidate> defaultPool = nonRepeatPool.stream()
                .filter(t -> Boolean.TRUE.equals(t.isDefault()))
                .toList();

        List<TopicCandidate> selectedPool = choosePool(
                placePool, nonRepeatPool, customPool, defaultPool, recentWindow, rng
        );

        // Layer 3: 최근 빈도 감쇠 + 약한 감정/약한 목표 기술 가중치 기반 추첨
        return weightedPick(selectedPool, recentWindow, profile, rng);
    }

    private List<TopicCandidate> choosePool(
            List<TopicCandidate> allPlacePool,
            List<TopicCandidate> nonRepeatPool,
            List<TopicCandidate> customPool,
            List<TopicCandidate> defaultPool,
            List<Long> recentWindow,
            RandomGenerator rng
    ) {
        if (customPool.isEmpty()) {
            return defaultPool.isEmpty() ? nonRepeatPool : defaultPool;
        }
        if (defaultPool.isEmpty()) {
            return customPool;
        }

        Set<Long> customIds = allPlacePool.stream()
                .filter(t -> !Boolean.TRUE.equals(t.isDefault()))
                .map(TopicCandidate::topicId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (recentWindow.isEmpty()) {
            return rng.nextDouble() < CUSTOM_RATIO_CAP ? customPool : defaultPool;
        }

        long customCount = recentWindow.stream().filter(customIds::contains).count();
        double recentCustomRatio = (double) customCount / recentWindow.size();

        boolean consecutiveTwoCustom = recentWindow.size() >= 2
                && customIds.contains(recentWindow.get(0))
                && customIds.contains(recentWindow.get(1));

        if (consecutiveTwoCustom || recentCustomRatio >= CUSTOM_RATIO_CAP) {
            return defaultPool;
        }

        double customProbability = Math.min(CUSTOM_RATIO_CAP, Math.max(0.10, CUSTOM_RATIO_CAP - recentCustomRatio * 0.5));
        return rng.nextDouble() < customProbability ? customPool : defaultPool;
    }

    private TopicCandidate weightedPick(
            List<TopicCandidate> pool,
            List<Long> recentWindow,
            ChildProfileContext profile,
            RandomGenerator rng
    ) {
        Map<Long, Long> frequencyMap = recentWindow.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(id -> id, Collectors.counting()));

        EmotionType weakestEmotion = profile != null ? profile.resolveWeakestEmotion() : null;
        String weakestSkill = profile != null ? profile.weakestTargetSkill() : null;

        double[] weights = new double[pool.size()];
        double totalWeight = 0.0;
        for (int i = 0; i < pool.size(); i++) {
            TopicCandidate candidate = pool.get(i);
            long recentCount = candidate.topicId() == null
                    ? 0L
                    : frequencyMap.getOrDefault(candidate.topicId(), 0L);

            double weight = 1.0 / (1.0 + recentCount * 1.5);
            if (weakestEmotion != null && candidate.npcEmotion() == weakestEmotion) {
                weight *= 1.5;
            }
            if (weakestSkill != null && !weakestSkill.isBlank()
                    && candidate.targetSkill() != null
                    && candidate.targetSkill().contains(weakestSkill.trim())) {
                weight *= 1.3;
            }
            weights[i] = weight;
            totalWeight += weight;
        }

        double roll = rng.nextDouble() * totalWeight;
        double cumulative = 0.0;
        for (int i = 0; i < pool.size(); i++) {
            cumulative += weights[i];
            if (roll <= cumulative) {
                return pool.get(i);
            }
        }
        return pool.get(pool.size() - 1);
    }

    private static List<TopicCandidate> filterByPlace(List<TopicCandidate> candidates, PlaceCode placeCode) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<TopicCandidate> matched = candidates.stream()
                .filter(Objects::nonNull)
                .filter(t -> t.placeCode() == placeCode)
                .toList();
        return matched.isEmpty()
                ? candidates.stream().filter(Objects::nonNull).toList()
                : matched;
    }

    private static List<Long> extractRecentWindow(ChildProfileContext profile) {
        if (profile == null || profile.recentTopicIds() == null || profile.recentTopicIds().isEmpty()) {
            return List.of();
        }
        return profile.recentTopicIds().stream()
                .filter(Objects::nonNull)
                .limit(RECENT_WINDOW_SIZE)
                .toList();
    }

    public static TopicCandidate builtinDefault(PlaceCode placeCode) {
        if (placeCode == PlaceCode.BAKERY) {
            return new TopicCandidate(
                    6L,
                    PlaceCode.BAKERY,
                    "생일 케이크 사는 날",
                    EmotionType.HAPPY,
                    "오늘 생일을 맞아 가족과 함께 먹을 딸기 케이크를 사러 빵집에 와서 설레고 기쁜 상황",
                    "감정 공감",
                    1,
                    true
            );
        }
        return new TopicCandidate(
                1L,
                PlaceCode.PLAYGROUND,
                "그네를 높이 탄 날",
                EmotionType.HAPPY,
                "그네를 친구와 번갈아 타며 혼자서도 높이 올라가서 아주 기분이 좋은 상황",
                "감정 공감",
                1,
                true
        );
    }
}
