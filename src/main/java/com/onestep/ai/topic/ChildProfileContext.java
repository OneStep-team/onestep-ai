package com.onestep.ai.topic;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.report.UpdatedLearningProfile;
import java.util.List;
import java.util.Map;

/**
 * 아동 개인화 컨텍스트 DTO (1군 필수 + 2군 child_learning_profiles 스냅샷 요약).
 * NF1305 준수를 위해 생년월일 원문·지역명·보호자 연락처 등 3군 개인정보는 포함하지 않는다.
 */
public record ChildProfileContext(
        Long childId,
        String nickname,
        Integer age,
        Integer commLevel,
        String interests,
        EmotionType weakestEmotion,
        String weakestTargetSkill,
        List<Long> recentTopicIds,
        List<String> recentSituations,
        String weatherType,
        Double temperature,
        Integer completedSessionCount,
        Map<EmotionType, EmotionType> confusedEmotionPairs,
        TurnRole weakTurnRole,
        List<ClosingChoice> recentClosingChoices,
        String lastHomeMission,
        Map<EmotionType, UpdatedLearningProfile.EmotionStat> emotionStats
) {
    public ChildProfileContext {
        if (nickname == null || nickname.isBlank()) {
            nickname = "친구";
        }
        if (age == null || age <= 0) {
            age = 8;
        }
        if (commLevel == null) {
            commLevel = 2;
        } else if (commLevel < 1) {
            commLevel = 1;
        } else if (commLevel > 3) {
            commLevel = 3;
        }
        if (recentTopicIds == null) {
            recentTopicIds = List.of();
        }
        if (recentSituations == null) {
            recentSituations = List.of();
        }
        if (weatherType == null || weatherType.isBlank()) {
            weatherType = "SUNNY";
        }
        if (confusedEmotionPairs == null) {
            confusedEmotionPairs = Map.of();
        }
        if (recentClosingChoices == null) {
            recentClosingChoices = List.of();
        }
        emotionStats = emotionStats == null ? Map.of() : Map.copyOf(emotionStats);
    }

    public ChildProfileContext(
            Long childId,
            String nickname,
            Integer age,
            Integer commLevel,
            String interests,
            EmotionType weakestEmotion,
            String weakestTargetSkill,
            List<Long> recentTopicIds,
            List<String> recentSituations,
            String weatherType,
            Double temperature
    ) {
        this(
                childId, nickname, age, commLevel, interests,
                weakestEmotion, weakestTargetSkill, recentTopicIds, recentSituations,
                weatherType, temperature, null, Map.of(), null, List.of(), null, Map.of()
        );
    }

    public ChildProfileContext(
            Long childId,
            String nickname,
            Integer age,
            Integer commLevel,
            String interests,
            EmotionType weakestEmotion,
            String weakestTargetSkill,
            List<Long> recentTopicIds,
            List<String> recentSituations,
            String weatherType,
            Double temperature,
            Integer completedSessionCount,
            Map<EmotionType, EmotionType> confusedEmotionPairs,
            TurnRole weakTurnRole,
            List<ClosingChoice> recentClosingChoices,
            String lastHomeMission
    ) {
        this(
                childId, nickname, age, commLevel, interests,
                weakestEmotion, weakestTargetSkill, recentTopicIds, recentSituations,
                weatherType, temperature, completedSessionCount, confusedEmotionPairs,
                weakTurnRole, recentClosingChoices, lastHomeMission, Map.of()
        );
    }

    /**
     * 명시적 weakestEmotion이 없으면 emotionStats 중 가장 성공률이 낮은 감정을 자동 산출한다.
     */
    public EmotionType resolveWeakestEmotion() {
        if (weakestEmotion != null) {
            return weakestEmotion;
        }
        EmotionType weakest = null;
        double lowestRate = Double.MAX_VALUE;
        int highestAttempts = -1;
        for (Map.Entry<EmotionType, UpdatedLearningProfile.EmotionStat> entry : emotionStats.entrySet()) {
            UpdatedLearningProfile.EmotionStat stat = entry.getValue();
            if (entry.getKey() == null || stat == null || stat.attempts() <= 0) {
                continue;
            }
            if (stat.successRate() < lowestRate
                    || (Double.compare(stat.successRate(), lowestRate) == 0 && stat.attempts() > highestAttempts)) {
                lowestRate = stat.successRate();
                highestAttempts = stat.attempts();
                weakest = entry.getKey();
            }
        }
        return weakest;
    }
}
