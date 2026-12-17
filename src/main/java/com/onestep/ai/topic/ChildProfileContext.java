package com.onestep.ai.topic;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.TurnRole;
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
        String lastHomeMission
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
                weatherType, temperature, null, Map.of(), null, List.of(), null
        );
    }
}
