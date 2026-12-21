package com.onestep.ai.topic;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.dialogue.CreateDraftRequest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * 2) 최근 10세션 기준 커스텀 주제 비중 최대 40% 상한 (연속 2회 커스텀 시 기본 풀/AI 새 주제 생성 선택)
 * 3) 최근 출제 빈도 감쇠 + 약한 감정/약한 목표 기술 가중치 보정
 */
@Component
public class TopicRecommendationEngine {

    public record GeneratedTopicSeed(
            EmotionType targetEmotion,
            String targetSkill,
            int difficulty
    ) {
    }

    public record TopicSelectionResult(
            boolean generateNewTopic,
            TopicCandidate selectedCandidate,
            GeneratedTopicSeed generationSeed
    ) {
    }

    private static final double CUSTOM_RATIO_CAP = 0.40;
    private static final int RECENT_WINDOW_SIZE = 10;

    private static final Map<EmotionType, List<String>> DEFAULT_SKILLS_BY_EMOTION = Map.of(
            EmotionType.HAPPY, List.of("감정 공감", "기쁨 나누기", "축하하기"),
            EmotionType.SAD, List.of("위로하기", "공감 표현하기", "도움 제안하기"),
            EmotionType.ANGRY, List.of("차례 지키기", "속상한 마음 표현하기", "감정 조절"),
            EmotionType.SURPRISED, List.of("상황 살피기", "안부 묻기", "감정 표현하기"),
            EmotionType.NEUTRAL, List.of("차분하게 인사하기", "기다리기", "부탁하기")
    );

    public TopicSelectionResult decideForDraft(
            TopicCandidate fixedTopic,
            boolean generateTopic,
            List<TopicCandidate> candidates,
            List<CreateDraftRequest.RecentTopicSummary> recentTopics,
            PlaceCode placeCode,
            ChildProfileContext profile
    ) {
        return decideForDraft(
                fixedTopic, generateTopic, candidates, recentTopics, placeCode, profile, ThreadLocalRandom.current()
        );
    }

    public TopicSelectionResult decideForDraft(
            TopicCandidate fixedTopic,
            boolean generateTopic,
            List<TopicCandidate> candidates,
            List<CreateDraftRequest.RecentTopicSummary> recentTopics,
            PlaceCode placeCode,
            ChildProfileContext profile,
            RandomGenerator rng
    ) {
        if (fixedTopic != null) {
            return new TopicSelectionResult(false, fixedTopic, null);
        }
        if (!generateTopic) {
            TopicCandidate picked = recommend(null, candidates, placeCode, profile, rng);
            return new TopicSelectionResult(false, picked, null);
        }

        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;
        List<TopicCandidate> placePool = filterByPlace(candidates, resolvedPlace);
        List<TopicCandidate> allCustomPool = placePool.stream()
                .filter(t -> !Boolean.TRUE.equals(t.isDefault()))
                .toList();

        List<CreateDraftRequest.RecentTopicSummary> safeRecentTopics = recentTopics == null
                ? List.of()
                : recentTopics.stream().filter(Objects::nonNull).limit(RECENT_WINDOW_SIZE).toList();
        List<Long> recentWindow = extractRecentWindow(profile);

        String lastTitle = safeRecentTopics.isEmpty() ? null : normalizeTitle(safeRecentTopics.get(0).title());
        Long lastTopicId = recentWindow.isEmpty() ? null : recentWindow.get(0);

        List<TopicCandidate> eligibleCustomPool = allCustomPool.stream()
                .filter(t -> lastTopicId == null || !Objects.equals(t.topicId(), lastTopicId))
                .filter(t -> lastTitle == null || !lastTitle.equals(normalizeTitle(t.title())))
                .toList();

        if (!eligibleCustomPool.isEmpty() && shouldPickCustomForGeneratedMode(allCustomPool, safeRecentTopics, recentWindow, rng)) {
            TopicCandidate pickedCustom = weightedPick(eligibleCustomPool, recentWindow, profile, rng);
            return new TopicSelectionResult(false, pickedCustom, null);
        }

        GeneratedTopicSeed seed = selectGenerationSeed(resolvedPlace, placePool, safeRecentTopics, profile, rng);
        return new TopicSelectionResult(true, null, seed);
    }

    private boolean shouldPickCustomForGeneratedMode(
            List<TopicCandidate> allCustomPool,
            List<CreateDraftRequest.RecentTopicSummary> recentTopics,
            List<Long> recentWindow,
            RandomGenerator rng
    ) {
        Set<String> customTitles = allCustomPool.stream()
                .map(t -> normalizeTitle(t.title()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Long> customIds = allCustomPool.stream()
                .map(TopicCandidate::topicId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (!recentTopics.isEmpty()) {
            long customCount = recentTopics.stream()
                    .map(r -> normalizeTitle(r.title()))
                    .filter(title -> title != null && customTitles.contains(title))
                    .count();
            double recentCustomRatio = (double) customCount / recentTopics.size();
            boolean consecutiveTwoCustom = recentTopics.size() >= 2
                    && isCustomTitle(recentTopics.get(0).title(), customTitles)
                    && isCustomTitle(recentTopics.get(1).title(), customTitles);
            return shouldSelectCustomPool(recentCustomRatio, consecutiveTwoCustom, rng);
        }

        if (recentWindow.isEmpty()) {
            return rng.nextDouble() < CUSTOM_RATIO_CAP;
        }
        long customCount = recentWindow.stream().filter(customIds::contains).count();
        double recentCustomRatio = (double) customCount / recentWindow.size();
        boolean consecutiveTwoCustom = recentWindow.size() >= 2
                && customIds.contains(recentWindow.get(0))
                && customIds.contains(recentWindow.get(1));
        return shouldSelectCustomPool(recentCustomRatio, consecutiveTwoCustom, rng);
    }

    public GeneratedTopicSeed selectGenerationSeed(
            PlaceCode placeCode,
            List<TopicCandidate> candidates,
            List<CreateDraftRequest.RecentTopicSummary> recentTopics,
            ChildProfileContext profile,
            RandomGenerator rng
    ) {
        List<CreateDraftRequest.RecentTopicSummary> window = recentTopics == null
                ? List.of()
                : recentTopics.stream().filter(Objects::nonNull).limit(RECENT_WINDOW_SIZE).toList();

        // 1) 감정 가중치: 최근 빈도 감쇠 + 직전 감정 반복 억제 + 약한 감정 1.5x
        Map<EmotionType, Long> emotionCounts = new EnumMap<>(EmotionType.class);
        for (CreateDraftRequest.RecentTopicSummary recent : window) {
            if (recent.npcEmotion() != null) {
                emotionCounts.merge(recent.npcEmotion(), 1L, Long::sum);
            }
        }
        EmotionType lastEmotion = window.isEmpty() ? null : window.get(0).npcEmotion();
        EmotionType weakestEmotion = profile != null ? profile.resolveWeakestEmotion() : null;

        EmotionType[] emotions = EmotionType.values();
        double[] emotionWeights = new double[emotions.length];
        double emotionTotal = 0.0;
        for (int i = 0; i < emotions.length; i++) {
            EmotionType emotion = emotions[i];
            long count = emotionCounts.getOrDefault(emotion, 0L);
            double weight = 1.0 / (1.0 + count * 1.5);
            if (lastEmotion == emotion) {
                weight = 0.0;
            }
            if (weakestEmotion == emotion && weight > 0.0) {
                weight *= 1.5;
            }
            emotionWeights[i] = weight;
            emotionTotal += weight;
        }
        EmotionType pickedEmotion = emotions[pickWeightedIndex(emotionWeights, emotionTotal, rng)];

        // 2) 목표 기술 가중치: 후보 + 내장 풀 결합, 최근 빈도 감쇠 + 취약 기술 1.5x
        LinkedHashSet<String> skillSet = new LinkedHashSet<>();
        if (candidates != null) {
            for (TopicCandidate c : candidates) {
                if (c != null && c.npcEmotion() == pickedEmotion && c.targetSkill() != null && !c.targetSkill().isBlank()) {
                    skillSet.add(c.targetSkill().trim());
                }
            }
        }
        skillSet.addAll(DEFAULT_SKILLS_BY_EMOTION.getOrDefault(pickedEmotion, List.of("감정 공감")));
        List<String> skillPool = new ArrayList<>(skillSet);

        Map<String, Long> skillCounts = new LinkedHashMap<>();
        for (CreateDraftRequest.RecentTopicSummary recent : window) {
            if (recent.targetSkill() != null && !recent.targetSkill().isBlank()) {
                skillCounts.merge(recent.targetSkill().trim(), 1L, Long::sum);
            }
        }
        String weakestSkill = (profile != null && profile.weakestTargetSkill() != null && !profile.weakestTargetSkill().isBlank())
                ? profile.weakestTargetSkill().trim()
                : null;

        String lastSkill = (window.isEmpty() || window.get(0).targetSkill() == null || window.get(0).targetSkill().isBlank())
                ? null
                : window.get(0).targetSkill().trim();

        double[] skillWeights = new double[skillPool.size()];
        double skillTotal = 0.0;
        for (int i = 0; i < skillPool.size(); i++) {
            String skill = skillPool.get(i);
            long count = skillCounts.getOrDefault(skill, 0L);
            double weight = 1.0 / (1.0 + count * 1.5);
            if (skillPool.size() > 1 && lastSkill != null && lastSkill.equals(skill)) {
                weight = 0.0;
            }
            if (weakestSkill != null && skill.contains(weakestSkill) && weight > 0.0) {
                weight *= 1.5;
            }
            skillWeights[i] = weight;
            skillTotal += weight;
        }
        if (skillTotal <= 0.0) {
            skillTotal = 0.0;
            for (int i = 0; i < skillPool.size(); i++) {
                String skill = skillPool.get(i);
                long count = skillCounts.getOrDefault(skill, 0L);
                double weight = 1.0 / (1.0 + count * 1.5);
                if (weakestSkill != null && skill.contains(weakestSkill)) {
                    weight *= 1.5;
                }
                skillWeights[i] = weight;
                skillTotal += weight;
            }
        }
        String pickedSkill = skillPool.get(pickWeightedIndex(skillWeights, skillTotal, rng));
        int difficulty = profile != null ? Math.clamp(profile.commLevel(), 1, 3) : 2;
        return new GeneratedTopicSeed(pickedEmotion, pickedSkill, difficulty);
    }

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

        return shouldSelectCustomPool(recentCustomRatio, consecutiveTwoCustom, rng) ? customPool : defaultPool;
    }

    private static boolean shouldSelectCustomPool(
            double recentCustomRatio,
            boolean consecutiveTwoCustom,
            RandomGenerator rng
    ) {
        if (consecutiveTwoCustom || recentCustomRatio >= CUSTOM_RATIO_CAP) {
            return false;
        }
        double customProbability = Math.min(CUSTOM_RATIO_CAP, Math.max(0.10, CUSTOM_RATIO_CAP - recentCustomRatio * 0.5));
        return rng.nextDouble() < customProbability;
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

        return pool.get(pickWeightedIndex(weights, totalWeight, rng));
    }

    private static int pickWeightedIndex(double[] weights, double totalWeight, RandomGenerator rng) {
        double roll = rng.nextDouble() * totalWeight;
        double cumulative = 0.0;
        int lastPositive = 0;
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] <= 0.0) {
                continue;
            }
            lastPositive = i;
            cumulative += weights[i];
            if (roll < cumulative) {
                return i;
            }
        }
        return lastPositive;
    }

    private static boolean isCustomTitle(String rawTitle, Set<String> customTitles) {
        String normalized = normalizeTitle(rawTitle);
        return normalized != null && customTitles.contains(normalized);
    }

    private static String normalizeTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        return title.trim();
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
