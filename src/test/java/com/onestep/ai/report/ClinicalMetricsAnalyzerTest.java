package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.report.ClinicalMetricsSummary.PromptLevel;
import com.onestep.ai.report.ClinicalMetricsSummary.ReceptiveExpressiveGap;
import com.onestep.ai.report.ClinicalMetricsSummary.VideoPromptLevel;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.report.ReportGenerateRequest.PreviousBaselineMetric;
import com.onestep.ai.report.ReportGenerateRequest.SafetyAlertMetric;
import com.onestep.ai.report.ReportGenerateRequest.VideoLetterAttemptMetric;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterFailureReason;
import com.onestep.ai.videoletter.VideoLetterSessionTracker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClinicalMetricsAnalyzerTest {

    @Test
    void separatesUnknownFromWrongCalculatesPromptsNullExceptionsAndTrends() {
        ClinicalMetricsAnalyzer analyzer = new ClinicalMetricsAnalyzer(new VideoLetterSessionTracker());

        ReportGenerateRequest req = new ReportGenerateRequest(
                901L,
                SessionStatus.DONE,
                PlaceCode.PLAYGROUND,
                "민수",
                2L,
                "무너진 모래성",
                "민수가 열심히 만든 모래성이 무너져 속상한 상황",
                EmotionType.SAD,
                "위로하기",
                ClosingChoice.VIDEO_LETTER,
                false,
                210,
                new ChildProfileContext(1L, "하늘", 7, 2, "모래놀이", EmotionType.SAD, "위로하기",
                        List.of(), List.of(), "SUNNY", 22.0),
                List.of(
                        new ChatTurnMetric(1, TurnRole.EMOTION, "내 기분이 어때 보여?", "눈썹을 봐!", List.of(
                                new ChatAnswerMetric(1, "잘 모르겠어", null, true, false, null, ChoiceType.HELP_REQUEST, false, 6200),
                                new ChatAnswerMetric(2, "슬퍼 보여", true, false, false, null, ChoiceType.COOPERATIVE, false, 4100)
                        )),
                        new ChatTurnMetric(2, TurnRole.SITUATION, "왜 슬플까?", "모래를 봐!", List.of(
                                new ChatAnswerMetric(1, "모래성이 무너졌어", true, false, false, null, ChoiceType.COOPERATIVE, false, 3500)
                        )),
                        new ChatTurnMetric(3, TurnRole.REACTION, "뭐라고 말해 줄까?", "힘내라고 하자", List.of(
                                new ChatAnswerMetric(1, "모르겠어 그냥 갈래", false, false, false, null, ChoiceType.DISTRACTOR, false, 4000),
                                new ChatAnswerMetric(2, "괜찮아, 같이 만들자", true, false, false, null, ChoiceType.COOPERATIVE, true, 3200)
                        ))
                ),
                List.of(
                        new VideoLetterAttemptMetric(
                                1, false, EmotionType.SAD, EmotionType.NEUTRAL,
                                0.62, 0.62, 18.0, 200,
                                68.0, 96.0, 0,
                                "많이 속상했겠다 내가 도와줄게", false, true, false,
                                VideoLetterFailureReason.EXPRESSION_MISMATCH, null, false, null,
                                ExpressionCue.SOFTEN_BROWS_AND_MOUTH, 2800, 3100, false, 4, Map.of()
                        ),
                        new VideoLetterAttemptMetric(
                                2, false, EmotionType.SAD, null,
                                0.0, 0.0, 0.0, 0,
                                0.0, 0.0, 3000,
                                null, null, null, false,
                                VideoLetterFailureReason.NO_FACE, ExceptionType.NO_FACE, false, null,
                                ExpressionCue.FACE_NOT_VISIBLE, null, null, false, 0, Map.of()
                        ),
                        new VideoLetterAttemptMetric(
                                3, true, EmotionType.SAD, EmotionType.SAD,
                                0.84, 0.88, 72.0, 900,
                                76.0, 100.0, 0,
                                "많이 속상했겠다 내가 같이 만들어 줄게", true, true, true,
                                VideoLetterFailureReason.NONE, null, false, null,
                                ExpressionCue.NONE, 2100, 3400, false, 5, Map.of()
                        )
                ),
                List.of(new SafetyAlertMetric(AlertSource.SHORT_CHAT, AlertCategory.ANXIETY, "아무도 날 싫어해")),
                new PreviousBaselineMetric(
                        2, 50.0, 20.0, 50.0, 58.0,
                        Map.of(EmotionType.HAPPY, new UpdatedLearningProfile.EmotionStat(2, 2, 100.0)),
                        Map.of(),
                        List.of(1L, 3L),
                        List.of("생일 케이크(HAPPY)"),
                        List.of(ClosingChoice.QUIT),
                        "지난번 미션"
                ),
                List.of()
        );

        ClinicalMetricsAnalyzer.AnalysisBundle bundle = analyzer.analyze(req);
        ClinicalMetricsSummary m = bundle.metrics();

        // 1~3턴 중 2턴만 1차 독립 정답 -> 33.3%, '잘 모르겠어'는 오답에서 제외됨!
        assertThat(m.overallFirstTryAccuracy()).isEqualTo(33.3);
        assertThat(m.totalUnknownCount()).isEqualTo(1);
        assertThat(m.totalWrongCount()).isEqualTo(1);
        assertThat(m.turnSummaries().get(0).promptLevel()).isEqualTo(PromptLevel.UNKNOWN_ASSISTED);
        assertThat(m.turnSummaries().get(1).promptLevel()).isEqualTo(PromptLevel.INDEPENDENT);
        assertThat(m.turnSummaries().get(2).promptLevel()).isEqualTo(PromptLevel.VISUAL_HIGHLIGHT);

        // NO_FACE 시도는 평균 신뢰도·눈맞춤에서 제외 -> (68.0 + 76.0) / 2 = 72.0
        assertThat(m.noFaceCount()).isEqualTo(1);
        assertThat(m.avgEyeContactRatio()).isEqualTo(72.0);
        assertThat(m.eyeContactDeltaFromPrev()).isEqualTo(14.0);
        assertThat(m.videoPromptLevel()).isEqualTo(VideoPromptLevel.GUIDED_MODELING_3RD);
        assertThat(m.confusedEmotions()).containsExactly("SAD->NEUTRAL");
        assertThat(m.dominantExpressionCue()).isEqualTo(ExpressionCue.SOFTEN_BROWS_AND_MOUTH);
        assertThat(m.receptiveExpressiveGap()).isEqualTo(ReceptiveExpressiveGap.BOTH_NEED_SUPPORT);
        assertThat(m.safetyAlertCount()).isEqualTo(1);

        UpdatedLearningProfile profile = bundle.initialProfileSnapshot();
        assertThat(profile.completedSessionCount()).isEqualTo(3);
        assertThat(profile.recentTopicIds()).containsExactly(2L, 1L, 3L);
        assertThat(profile.confusedEmotionPairs()).containsEntry(EmotionType.SAD, EmotionType.NEUTRAL);
        assertThat(profile.emotionStats().get(EmotionType.SAD).successes()).isEqualTo(1);
    }

    @Test
    void handlesAllNullVideoMetricsWithoutNpeAndAccumulatesChildProfileEmotionStats() {
        ClinicalMetricsAnalyzer analyzer = new ClinicalMetricsAnalyzer(new VideoLetterSessionTracker());

        ReportGenerateRequest req = new ReportGenerateRequest(
                902L,
                SessionStatus.DONE,
                PlaceCode.BAKERY,
                "지유",
                6L,
                "생일 케이크 사는 날",
                "지유 생일",
                EmotionType.HAPPY,
                "감정 공감",
                ClosingChoice.VIDEO_LETTER,
                false,
                120,
                new ChildProfileContext(
                        1L, "하늘", 7, 2, "케이크", null, "감정 공감",
                        List.of(1L), List.of("그네(HAPPY)"), "SUNNY", 20.0,
                        2, Map.of(), null, List.of(), "직전 미션",
                        Map.of(
                                EmotionType.HAPPY, new UpdatedLearningProfile.EmotionStat(2, 1, 50.0),
                                EmotionType.SAD, new UpdatedLearningProfile.EmotionStat(1, 0, 0.0)
                        )
                ),
                List.of(new ChatTurnMetric(1, TurnRole.EMOTION, "내 기분 어때?", "웃는 얼굴", List.of(
                        new ChatAnswerMetric(1, "기뻐 보여", true, false, false, null, ChoiceType.COOPERATIVE, false, 2000)
                ))),
                List.of(new VideoLetterAttemptMetric(
                        1, false, EmotionType.HAPPY, EmotionType.HAPPY,
                        null, null, null, null,
                        null, null, null,
                        "생일 축하해", true, true, true,
                        VideoLetterFailureReason.NONE, null, false, null,
                        ExpressionCue.NONE, 1800, 2600, false, 2, Map.of()
                )),
                List.of(),
                null,
                List.of()
        );

        ClinicalMetricsAnalyzer.AnalysisBundle bundle = analyzer.analyze(req);
        ClinicalMetricsSummary m = bundle.metrics();

        assertThat(m.avgConfidence()).isNull();
        assertThat(m.maxPeakConfidence()).isNull();
        assertThat(m.avgTargetMatchRatio()).isNull();
        assertThat(m.avgEyeContactRatio()).isNull();
        assertThat(req.childProfile().resolveWeakestEmotion()).isEqualTo(EmotionType.SAD);

        UpdatedLearningProfile profile = bundle.initialProfileSnapshot();
        assertThat(profile.emotionStats().get(EmotionType.HAPPY).attempts()).isEqualTo(3);
        assertThat(profile.emotionStats().get(EmotionType.HAPPY).successes()).isEqualTo(2);
        assertThat(profile.emotionStats().get(EmotionType.HAPPY).successRate()).isEqualTo(66.7);
        assertThat(profile.emotionStats().get(EmotionType.SAD).attempts()).isEqualTo(1);
    }

    @Test
    void countsOnlyValidAttemptsForVideoPromptLevelAndDoesNotDefaultEmptyChatTurnsTo100() {
        ClinicalMetricsAnalyzer analyzer = new ClinicalMetricsAnalyzer(new VideoLetterSessionTracker());

        ReportGenerateRequest req = new ReportGenerateRequest(
                903L,
                SessionStatus.DONE,
                PlaceCode.PLAYGROUND,
                "민수",
                2L,
                "무너진 모래성",
                "슬픈 상황",
                EmotionType.SAD,
                "위로하기",
                ClosingChoice.QUIT,
                false,
                60,
                new ChildProfileContext(1L, "하늘", 7, 2, "모래", EmotionType.SAD, "위로하기",
                        List.of(), List.of(), "SUNNY", 20.0),
                List.of(),
                List.of(
                        new VideoLetterAttemptMetric(
                                1, false, EmotionType.SAD, null,
                                0.0, 0.0, 0.0, 0,
                                0.0, 0.0, 3000,
                                null, null, null, false,
                                VideoLetterFailureReason.NO_FACE, ExceptionType.NO_FACE, false, null,
                                ExpressionCue.FACE_NOT_VISIBLE, null, null, false, 0, Map.of()
                        ),
                        new VideoLetterAttemptMetric(
                                2, false, EmotionType.SAD, EmotionType.SAD,
                                0.85, 0.85, 75.0, 900,
                                78.0, 100.0, 0,
                                "속상했겠다 같이 만들자", true, true, true,
                                VideoLetterFailureReason.NONE, null, false, null,
                                ExpressionCue.NONE, 1800, 2900, false, 3, Map.of()
                        )
                ),
                List.of(),
                null,
                List.of()
        );

        ClinicalMetricsAnalyzer.AnalysisBundle bundle = analyzer.analyze(req);
        assertThat(bundle.metrics().overallFirstTryAccuracy()).isEqualTo(0.0);
        assertThat(bundle.metrics().videoPromptLevel()).isEqualTo(VideoPromptLevel.INDEPENDENT_1ST);

        // 빈 대화 턴 + 영상편지 미실시 시 세션 성공으로 집계하지 않는다
        ReportGenerateRequest emptyChatOnly = new ReportGenerateRequest(
                904L, SessionStatus.DONE, PlaceCode.PLAYGROUND, "민수", 2L,
                "무너진 모래성", "슬픈 상황", EmotionType.SAD, "위로하기",
                ClosingChoice.QUIT, false, 30,
                new ChildProfileContext(1L, "하늘", 7, 2, "모래", EmotionType.SAD, "위로하기",
                        List.of(), List.of(), "SUNNY", 20.0),
                List.of(), List.of(), List.of(), null, List.of()
        );
        ClinicalMetricsAnalyzer.AnalysisBundle emptyBundle = analyzer.analyze(emptyChatOnly);
        assertThat(emptyBundle.metrics().overallFirstTryAccuracy()).isEqualTo(0.0);
        assertThat(emptyBundle.initialProfileSnapshot().emotionStats().get(EmotionType.SAD).successes()).isZero();
    }
}
