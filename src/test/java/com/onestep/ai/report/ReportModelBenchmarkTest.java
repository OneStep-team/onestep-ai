package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.rag.DefaultRagCatalog;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.report.ReportGenerateRequest.PreviousBaselineMetric;
import com.onestep.ai.report.ReportGenerateRequest.VideoLetterAttemptMetric;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterFailureReason;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 7단계 AI 성장 리포트 생성 모델 후보 (gpt-4.1 vs gpt-6.1-sol vs gpt-6-astra)
 * 실제 SSAFY GMS 응답 시간·JSON 준수율·한국 임상 보고서 퀄리티 비교 벤치마크.
 * ./gradlew test --no-daemon -DrunLiveTests=true --tests "*ReportModelBenchmarkTest*" --info
 */
@SpringBootTest(properties = "ai.gms.mock-enabled=false")
@EnabledIfSystemProperty(named = "runLiveTests", matches = "true")
class ReportModelBenchmarkTest {

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private ClinicalMetricsAnalyzer metricsAnalyzer;

    @Autowired
    private LightweightRagSelector ragSelector;

    @Autowired
    private ReportPromptBuilder promptBuilder;

    @Autowired
    private ReportResponseParser responseParser;

    @Autowired
    private ReportMarkdownFormatter formatter;

    @Test
    void comparesGpt41Gpt61SolAndGpt6AstraOnKoreanPediatricClinicalReport() {
        assertThat(properties.isApiKeyConfigured())
                .as(".env에 GMS_API_KEY가 설정되어 있어야 합니다.")
                .isTrue();

        ReportGenerateRequest req = buildRealisticClinicalSession();
        ClinicalMetricsAnalyzer.AnalysisBundle bundle = metricsAnalyzer.analyze(req);
        List<RagDocumentInput> ragDocs = ragSelector.selectTopDocuments(
                List.of(), req.placeCode(), req.targetSkill(), req.targetEmotion(), 3
        );
        String ragContext = ragSelector.formatForPrompt(ragDocs);

        SystemMessage sys = SystemMessage.from(promptBuilder.buildSystemPrompt());
        UserMessage usr = UserMessage.from(promptBuilder.buildUserPrompt(
                req, bundle.metrics(), bundle.resolvedVideoAttempts(), ragContext
        ));

        runCandidate("gpt-4.1", 16, sys, usr, req, bundle.metrics());
        runCandidate("gpt-6.1-sol", 20, sys, usr, req, bundle.metrics());
        runCandidate("gpt-6-astra", 100, sys, usr, req, bundle.metrics());
    }

    private void runCandidate(
            String modelName,
            int credits,
            SystemMessage sys,
            UserMessage usr,
            ReportGenerateRequest req,
            ClinicalMetricsSummary metrics
    ) {
        long start = System.nanoTime();
        boolean usedJsonMode = true;
        String raw = null;
        String error = null;

        try {
            raw = buildClient(modelName, true).chat(sys, usr).aiMessage().text();
        } catch (Exception ex) {
            // 일부 모델이 json_object 파라미터를 거부할 경우 일반 텍스트 모드로 1회 재시도
            try {
                usedJsonMode = false;
                start = System.nanoTime();
                raw = buildClient(modelName, false).chat(sys, usr).aiMessage().text();
            } catch (Exception ex2) {
                error = ex2.getClass().getSimpleName() + ": " + ex2.getMessage();
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        System.out.println("====================================================================");
        System.out.println("[REPORT_BENCH] model=" + modelName + " (" + credits + "cr), jsonMode=" + usedJsonMode
                + ", elapsedMs=" + elapsedMs);
        if (error != null) {
            System.out.println("[REPORT_BENCH_ERROR] " + error);
            return;
        }

        Optional<GrowthReportDetail> parsed = responseParser.parseAndValidate(raw, req.targetEmotion(), req.targetSkill());
        System.out.println("[REPORT_BENCH_VALID] parsed=" + parsed.isPresent() + ", rawChars=" + (raw != null ? raw.length() : 0));
        if (parsed.isPresent()) {
            GrowthReportDetail detail = parsed.get();
            String summary = formatter.formatSummary(req, metrics, detail);
            String homeMission = formatter.formatHomeMission(detail);
            System.out.println("--- SUMMARY (" + summary.length() + " chars) ---\n" + summary);
            System.out.println("--- HOME_MISSION (" + homeMission.length() + " chars) ---\n" + homeMission);
        } else {
            System.out.println("--- RAW_INVALID ---\n" + raw);
        }
    }

    private ChatModel buildClient(String modelName, boolean jsonMode) {
        OpenAiChatModel.OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName(modelName)
                .timeout(Duration.ofSeconds(60))
                .maxRetries(0);
        if (jsonMode) {
            builder.responseFormat("json_object");
        }
        return builder.build();
    }

    private static ReportGenerateRequest buildRealisticClinicalSession() {
        return new ReportGenerateRequest(
                901L,
                SessionStatus.DONE,
                PlaceCode.PLAYGROUND,
                "민수",
                2L,
                "모래성 무너진 날",
                "민수가 열심히 쌓은 모래성이 파도에 무너져서 속상하고 슬픈 상황",
                EmotionType.SAD,
                "위로하기",
                ClosingChoice.VIDEO_LETTER,
                false,
                195,
                new ChildProfileContext(1L, "하늘", 7, 2, "블록, 모래", EmotionType.SAD, "위로하기",
                        List.of(1L), List.of("그네 타기"), "SUNNY", 21.0),
                List.of(
                        new ChatTurnMetric(1, TurnRole.EMOTION, "지금 민수 기분이 어때 보여?", "처진 눈썹을 봐!", List.of(
                                new ChatAnswerMetric(1, "잘 모르겠어", null, true, false, null, ChoiceType.HELP_REQUEST, false, 6200),
                                new ChatAnswerMetric(2, "슬퍼 보여", true, false, false, null, ChoiceType.COOPERATIVE, false, 4100)
                        )),
                        new ChatTurnMetric(2, TurnRole.SITUATION, "민수가 왜 속상할까?", "무너진 모래를 봐!", List.of(
                                new ChatAnswerMetric(1, "모래성이 무너졌어", true, false, false, null, ChoiceType.COOPERATIVE, false, 3400)
                        )),
                        new ChatTurnMetric(3, TurnRole.REACTION, "민수에게 뭐라고 말해 줄까?", "힘내라고 말해 주자!", List.of(
                                new ChatAnswerMetric(1, "괜찮아, 나랑 다시 만들자", true, false, false, null, ChoiceType.COOPERATIVE, false, 3100)
                        ))
                ),
                List.of(
                        new VideoLetterAttemptMetric(
                                1, false, EmotionType.SAD, EmotionType.NEUTRAL,
                                0.64, 0.64, 18.0, 180, 62.0, 96.0, 0,
                                "괜찮아 나랑 다시 쌓자", false, true, false,
                                VideoLetterFailureReason.EXPRESSION_MISMATCH, null, false, null,
                                ExpressionCue.SOFTEN_BROWS_AND_MOUTH, 2900, 3100, false, 4, Map.of()
                        ),
                        new VideoLetterAttemptMetric(
                                2, false, EmotionType.SAD, EmotionType.SAD,
                                0.86, 0.89, 74.0, 920, 71.0, 100.0, 0,
                                "많이 속상했겠다, 나랑 같이 다시 만들자", true, true, true,
                                VideoLetterFailureReason.NONE, null, false, null,
                                ExpressionCue.NONE, 2100, 3600, false, 6, Map.of()
                        )
                ),
                List.of(),
                new PreviousBaselineMetric(
                        3, 60.0, 15.0, 50.0, 58.0,
                        Map.of(EmotionType.HAPPY, new UpdatedLearningProfile.EmotionStat(2, 2, 100.0)),
                        Map.of(), List.of(1L), List.of("그네 타기(HAPPY)"), List.of(ClosingChoice.VIDEO_LETTER),
                        "웃는 표정 카드놀이"
                ),
                List.of()
        );
    }
}
