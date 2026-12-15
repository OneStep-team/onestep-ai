package com.onestep.ai.topic;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TopicRecommendationEngineTest {

    private final TopicRecommendationEngine engine = new TopicRecommendationEngine();

    private static List<TopicCandidate> sampleCandidates() {
        return List.of(
                new TopicCandidate(1L, PlaceCode.PLAYGROUND, "그네", EmotionType.HAPPY, "그네 상황", "감정 공감", 1, true),
                new TopicCandidate(2L, PlaceCode.PLAYGROUND, "모래성", EmotionType.SAD, "모래성 상황", "위로하기", 1, true),
                new TopicCandidate(3L, PlaceCode.PLAYGROUND, "미끄럼틀", EmotionType.ANGRY, "새치기 상황", "함께 화내주기", 2, true),
                new TopicCandidate(101L, PlaceCode.PLAYGROUND, "커스텀 공놀이", EmotionType.HAPPY, "공놀이 상황", "차례 기다리기", 1, false)
        );
    }

    @Test
    void returnsFixedTopicDirectlyWhenProvided() {
        TopicCandidate fixed = new TopicCandidate(
                99L, PlaceCode.BAKERY, "지정 주제", EmotionType.SURPRISED, "식빵 놀람", "놀람 반응하기", 2, false
        );

        TopicCandidate result = engine.recommend(fixed, sampleCandidates(), PlaceCode.PLAYGROUND, null);

        assertThat(result).isEqualTo(fixed);
    }

    @Test
    void avoidsConsecutiveRepeatAndEnforcesCustom40PercentCap() {
        // 최근 10세션 중 커스텀(101)이 이미 4회(40%) 출제된 상태 + 직전 세션은 3번(미끄럼틀)
        ChildProfileContext profile = new ChildProfileContext(
                1L, "민준", 8, 2, "공룡", EmotionType.SAD, "위로하기",
                List.of(3L, 101L, 1L, 101L, 2L, 101L, 1L, 101L, 2L, 3L),
                List.of(), "SUNNY", 22.0
        );

        Random seeded = new Random(42L);
        for (int i = 0; i < 30; i++) {
            TopicCandidate picked = engine.recommend(null, sampleCandidates(), PlaceCode.PLAYGROUND, profile, seeded);
            // 직전 주제(3L) 연속 출제 금지
            assertThat(picked.topicId()).isNotEqualTo(3L);
            // 최근 40% 상한 도달 시 기본 풀에서만 선택
            assertThat(picked.isDefault()).isTrue();
        }
    }

    @Test
    void staysBelowCustomCapOverManyDrawsWhenEligible() {
        ChildProfileContext profile = new ChildProfileContext(
                1L, "민준", 8, 2, "공룡", EmotionType.SAD, "위로하기",
                List.of(1L, 2L, 3L),
                List.of(), "SUNNY", 22.0
        );

        int customPicked = 0;
        int totalDraws = 200;
        Random seeded = new Random(7L);
        for (int i = 0; i < totalDraws; i++) {
            TopicCandidate picked = engine.recommend(null, sampleCandidates(), PlaceCode.PLAYGROUND, profile, seeded);
            if (!Boolean.TRUE.equals(picked.isDefault())) {
                customPicked++;
            }
        }

        double ratio = (double) customPicked / totalDraws;
        assertThat(ratio).isGreaterThan(0.10).isLessThanOrEqualTo(0.45);
    }
}
