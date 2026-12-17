package com.onestep.ai.report;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.TurnRole;
import java.util.List;
import java.util.Map;

/**
 * child_learning_profiles(2군 스냅샷) 1:1 갱신 출력 DTO.
 * BE는 리포트 완료(DONE) 후 이 객체를 child_learning_profiles에 그대로 UPSERT한다.
 */
public record UpdatedLearningProfile(
        int completedSessionCount,
        List<Long> recentTopicIds,
        List<String> recentEpisodeSummaries,
        Map<EmotionType, EmotionStat> emotionStats,
        Map<EmotionType, EmotionType> confusedEmotionPairs,
        TurnRole weakTurnRole,
        List<ClosingChoice> recentClosingChoices,
        String lastHomeMission
) {
    public record EmotionStat(
            int attempts,
            int successes,
            double successRate
    ) {
    }

    public UpdatedLearningProfile {
        if (recentTopicIds == null) {
            recentTopicIds = List.of();
        }
        if (recentEpisodeSummaries == null) {
            recentEpisodeSummaries = List.of();
        }
        if (emotionStats == null) {
            emotionStats = Map.of();
        }
        if (confusedEmotionPairs == null) {
            confusedEmotionPairs = Map.of();
        }
        if (recentClosingChoices == null) {
            recentClosingChoices = List.of();
        }
    }
}
