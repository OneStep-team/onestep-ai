package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.ReportStatus;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.rag.DefaultRagCatalog;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.report.ReportGenerateRequest.PreviousBaselineMetric;
import com.onestep.ai.report.ReportGenerateRequest.SafetyAlertMetric;
import com.onestep.ai.report.ReportGenerateRequest.VideoLetterAttemptMetric;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterFailureReason;
import com.onestep.ai.videoletter.VideoLetterSessionTracker;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GrowthReportServiceTest {

    private GrowthReportService createService(boolean mockEnabled, String apiKey, ChatModel reportModel) {
        GmsAiProperties props = new GmsAiProperties(
                apiKey, null, null, null, null, "gpt-4.1", null, 10, 5, mockEnabled, false
        );
        Executor executor = Executors.newVirtualThreadPerTaskExecutor();
        JsonMapper mapper = JsonMapper.builder().build();
        return new GrowthReportService(
                props,
                reportModel,
                new AiResilientExecutor(props, executor),
                new ClinicalMetricsAnalyzer(new VideoLetterSessionTracker()),
                new LightweightRagSelector(new DefaultRagCatalog()),
                new ReportPromptBuilder(),
                new ReportResponseParser(mapper),
                new ReportMarkdownFormatter()
        );
    }

    @Test
    void generatesCompleteKoreanTherapyReportInMockModeIncludingSafetyAndNoDuplicateMission() {
        GrowthReportService service = createService(true, "", mock(ChatModel.class));

        ReportGenerateRequest req = new ReportGenerateRequest(
                1001L,
                SessionStatus.DONE,
                PlaceCode.PLAYGROUND,
                "민수",
                2L,
                "무너진 모래성",
                "민수가 열심히 만든 모래성이 무너져서 슬픈 상황",
                EmotionType.SAD,
                "위로하기",
                ClosingChoice.VIDEO_LETTER,
                false,
                195,
                new ChildProfileContext(1L, "하늘", 7, 2, "블록, 모래", EmotionType.SAD, "위로하기",
                        List.of(), List.of(), "SUNNY", 21.0),
                List.of(
                        new ChatTurnMetric(1, TurnRole.EMOTION, "나 지금 기분이 어때?", "입꼬리를 봐", List.of(
                                new ChatAnswerMetric(1, "슬퍼 보여", true, false, false, null, null, false, 3100)
                        )),
                        new ChatTurnMetric(2, TurnRole.SITUATION, "왜 슬플까?", "모래성을 봐", List.of(
                                new ChatAnswerMetric(1, "모래성이 무너졌어", true, false, false, null, null, false, 2900)
                        )),
                        new ChatTurnMetric(3, TurnRole.REACTION, "뭐라고 할까?", "토닥여 주자", List.of(
                                new ChatAnswerMetric(1, "괜찮아, 같이 만들자", true, false, false, null, null, false, 3400)
                        ))
                ),
                List.of(
                        new VideoLetterAttemptMetric(
                                1, false, EmotionType.SAD, EmotionType.NEUTRAL,
                                0.65, 0.65, 22.0, 220, 74.0, 100.0, 0,
                                "속상했겠다 같이 만들자", false, true, false,
                                VideoLetterFailureReason.EXPRESSION_MISMATCH, null, false, null,
                                ExpressionCue.SOFTEN_BROWS_AND_MOUTH, 2400, 2800, false, 3, Map.of()
                        ),
                        new VideoLetterAttemptMetric(
                                2, false, EmotionType.SAD, EmotionType.SAD,
                                0.86, 0.90, 75.0, 900, 81.0, 100.0, 0,
                                "속상했겠다 내가 옆에 있어 줄게", true, true, true,
                                VideoLetterFailureReason.NONE, null, false, null,
                                ExpressionCue.NONE, 1900, 3200, false, 5, Map.of()
                        )
                ),
                List.of(new SafetyAlertMetric(AlertSource.VIDEO_LETTER, AlertCategory.ANXIETY, "나 혼자 남을까 봐 무서워")),
                new PreviousBaselineMetric(
                        3, 70.0, 10.0, 60.0, 65.0,
                        Map.of(), Map.of(), List.of(), List.of(), List.of(),
                        "거울 보며 슬픔 표정 3초 놀이"
                ),
                List.of()
        );

        ReportGenerateResponse resp = service.generate(req);

        assertThat(resp.status()).isEqualTo(ReportStatus.DONE);
        assertThat(resp.isFallback()).isFalse();
        assertThat(resp.retryRecommended()).isFalse();
        assertThat(resp.ragDocsUsed()).isBetween(2, 3);
        assertThat(resp.summary())
                .contains("[1. 회기 개요 및 보호자 강점 요약]")
                .contains("[2. 영역별 객관적 수행 분석")
                .contains("[3. 상담사·언어재활사용 임상 종합 소견]")
                .contains("[4. 안전 및 정서 관찰 보고]")
                .contains("[5. 차기 회기 중재 방향]");
        assertThat(resp.summary()).contains("ANXIETY");
        assertThat(resp.homeMission()).contains("가정연계").contains("부모님 대화 예시");
        assertThat(resp.detail().homeMissions()).hasSize(2);
        // 직전 미션 제목과 중복 회피 확인
        assertThat(resp.detail().homeMissions().get(0).title()).isNotEqualTo("거울 보며 슬픔 표정 3초 놀이");
        assertThat(resp.updatedLearningProfile().lastHomeMission())
                .isEqualTo(resp.detail().homeMissions().get(0).title());
        // 임상 스냅샷(HIL/전문가 리포트 객관 데이터) 검증
        assertThat(resp.detail().clinicalSnapshot()).isNotNull();
        assertThat(resp.detail().clinicalSnapshot().firstTryAccuracy()).isEqualTo(100.0);
        assertThat(resp.detail().clinicalSnapshot().avgEyeContactRatio()).isEqualTo(77.5);
        assertThat(resp.detail().clinicalSnapshot().goalStatus()).isEqualTo("달성");
        assertThat(resp.detail().clinicalSnapshot().turns()).hasSize(3);
        assertThat(resp.detail().clinicalSnapshot().turns().get(0).promptCode()).isEqualTo("I");
        assertThat(resp.detail().clinicalSnapshot().videoAttempts()).hasSize(2);
        assertThat(resp.detail().clinicalSnapshot().safetyAlertCount()).isEqualTo(1);
    }

    @Test
    void handlesQuitChatOnlySessionAndRetriesOnceThenFallsBackWithRetryFlagOnLlmFailure() {
        ChatModel brokenReportModel = mock(ChatModel.class);
        when(brokenReportModel.chat(any(ChatMessage[].class)))
                .thenThrow(new IllegalStateException("GMS gateway error"));

        GrowthReportService liveLikeService = createService(false, "dummy-key", brokenReportModel);

        ReportGenerateRequest quitReq = new ReportGenerateRequest(
                1002L,
                SessionStatus.DONE,
                PlaceCode.BAKERY,
                "지유",
                6L,
                "생일 케이크 사는 날",
                "지유 생일",
                EmotionType.HAPPY,
                "감정 공감",
                ClosingChoice.QUIT,
                false,
                95,
                null,
                List.of(new ChatTurnMetric(1, TurnRole.EMOTION, "내 기분 어때?", "웃는 얼굴", List.of(
                        new ChatAnswerMetric(1, "기뻐 보여", true, false, false, null, null, false, 2000)
                ))),
                List.of(),
                List.of(),
                null,
                List.of()
        );

        ReportGenerateResponse resp = liveLikeService.generate(quitReq);

        // 1회 재시도(총 2회 호출) 후 Fallback 템플릿 + FAILED(retryRecommended=true)
        verify(brokenReportModel, times(2)).chat(any(ChatMessage[].class));
        assertThat(resp.isFallback()).isTrue();
        assertThat(resp.retryRecommended()).isTrue();
        assertThat(resp.status()).isEqualTo(ReportStatus.FAILED);
        assertThat(resp.detail().expressiveNonverbalAnalysis()).contains("쉬어 갔습니다");
        assertThat(resp.summary()).contains("미진행").contains("쉬어 갔습니다");
        assertThat(resp.homeMission()).contains("가정연계");
    }

    @Test
    void doesNotCallModelOrPraiseWhenNothingWasObserved() {
        ChatModel reportModel = mock(ChatModel.class);
        GrowthReportService service = createService(false, "dummy-key", reportModel);
        ReportGenerateRequest empty = new ReportGenerateRequest(
                1003L, SessionStatus.CHAT, PlaceCode.PLAYGROUND, "민수", 1L, "미끄럼틀 새치기", "친구가 끼어든 상황",
                EmotionType.ANGRY, "차례 지키기", null, false, 60, null,
                List.of(), List.of(), List.of(), null, List.of());

        ReportGenerateResponse resp = service.generate(empty);

        verify(reportModel, times(0)).chat(any(ChatMessage[].class));
        assertThat(resp.isFallback()).isFalse();
        assertThat(resp.detail().parentStrengthSummary()).contains("첫 질문에 답하기 전에");
        assertThat(resp.detail().receptiveCognitiveAnalysis()).contains("평가하지 않았습니다");
        assertThat(resp.detail().counselorClinicalImpression()).contains("소견을 내지 않습니다");
        assertThat(resp.detail().nextSessionPlan().recommendedEmotion()).isEqualTo(EmotionType.ANGRY);
        assertThat(resp.summary()).doesNotContain("INDEPENDENT", "NOT_COMPLETED", "ANGRY");
    }

    @Test
    void fallsBackToChildProfileLastHomeMissionAndSessionCountWhenPreviousBaselineIsNull() {
        GrowthReportService service = createService(true, "", mock(ChatModel.class));
        String prevMission = "거울 보며 슬픔 표정 3초 놀이";

        ReportGenerateRequest req = new ReportGenerateRequest(
                1003L,
                SessionStatus.DONE,
                PlaceCode.PLAYGROUND,
                "민수",
                2L,
                "무너진 모래성",
                "모래성이 무너져서 속상한 상황",
                EmotionType.SAD,
                "위로하기",
                ClosingChoice.VIDEO_LETTER,
                false,
                140,
                new ChildProfileContext(
                        1L, "하늘", 7, 2, "모래", EmotionType.SAD, "위로하기",
                        List.of(), List.of(), "SUNNY", 20.0,
                        4, Map.of(), null, List.of(), prevMission
                ),
                List.of(new ChatTurnMetric(1, TurnRole.EMOTION, "나 지금 기분이 어때?", "눈매를 봐", List.of(
                        new ChatAnswerMetric(1, "슬퍼 보여", true, false, false, null, null, false, 2200)
                ))),
                List.of(new VideoLetterAttemptMetric(
                        1, false, EmotionType.SAD, EmotionType.NEUTRAL,
                        0.60, 0.60, 20.0, 200, 70.0, 100.0, 0,
                        "속상했겠다", false, true, false,
                        VideoLetterFailureReason.EXPRESSION_MISMATCH, null, false, null,
                        ExpressionCue.SOFTEN_BROWS_AND_MOUTH, 2100, 2500, false, 1, Map.of()
                )),
                List.of(),
                null,
                List.of()
        );

        ClinicalMetricsAnalyzer analyzer = new ClinicalMetricsAnalyzer(new VideoLetterSessionTracker());
        var bundle = analyzer.analyze(req);
        String userPrompt = new ReportPromptBuilder().buildUserPrompt(
                req, bundle.metrics(), bundle.resolvedVideoAttempts(), "- [공통] 테스트 근거"
        );

        assertThat(userPrompt)
                .contains("누적 회기=4")
                .contains("직전 가정 미션=" + prevMission)
                .doesNotContain("이전 baseline 없음 (초기 회기)");
        // 자료에 코드값이 있으면 모델이 보호자 글에 옮겨 적는다. 권장 감정 한 줄만 코드로 준다.
        assertThat(userPrompt.substring(0, userPrompt.indexOf("[다음 회기 권장 감정]")))
                .doesNotContainPattern("[A-Z]+_[A-Z]+|HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL|EMOTION|comm_level");

        ReportGenerateResponse resp = service.generate(req);
        assertThat(resp.status()).isEqualTo(ReportStatus.DONE);
        assertThat(resp.detail().homeMissions()).isNotEmpty();
        assertThat(resp.detail().homeMissions().get(0).title()).isNotEqualTo(prevMission);
    }
}
