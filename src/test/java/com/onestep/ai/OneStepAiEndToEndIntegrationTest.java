package com.onestep.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.client.AiHealthController;
import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.ReportStatus;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.config.ElevenLabsProperties;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.dialogue.CreateDraftRequest;
import com.onestep.ai.dialogue.CreateDraftResponse;
import com.onestep.ai.dialogue.NextTurnRequest;
import com.onestep.ai.dialogue.NextTurnResponse;
import com.onestep.ai.dialogue.RefineTurnRequest;
import com.onestep.ai.dialogue.RefineTurnResponse;
import com.onestep.ai.report.ReportGenerateRequest;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.report.ReportGenerateResponse;
import com.onestep.ai.safety.SafetyCheckRequest;
import com.onestep.ai.safety.SafetyCheckResult;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicSummarizeRequest;
import com.onestep.ai.topic.TopicSummarizeResponse;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.FeedbackAudioClip;
import com.onestep.ai.videoletter.PrepareVideoLetterRequest;
import com.onestep.ai.videoletter.PrepareVideoLetterResponse;
import com.onestep.ai.videoletter.VideoLetterEvaluateRequest;
import com.onestep.ai.videoletter.VideoLetterEvaluateResponse;
import com.onestep.ai.videoletter.VideoLetterFailureReason;
import com.onestep.ai.videoletter.VideoLetterSessionTracker;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * 한걸음(OneStep) AI 서버 전 주기 통합 E2E 테스트 (HTTP :8081 기준).
 * 헬스체크 → 보호자 주제 요약 → 위험 발화 검사 → 방안 D 4턴 대화(오답/'잘 모르겠어'/정답/마무리)
 * → 영상편지 사전준비·실패 코칭·멀티파트 성공 → 한국 아동발달센터 성장 리포트 생성 → 캐시 정리까지 한 번에 검증한다.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class OneStepAiEndToEndIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private ElevenLabsProperties elevenLabsProperties;

    @Test
    void executesCompleteOneStepAiLifecycleOverHttp() {
        RestClient client = RestClient.create("http://localhost:" + port);
        long sessionId = 9001L;

        // 1. 헬스체크: 확정 모델 및 타임아웃(10s / 60s) 확인
        AiHealthController.HealthResponse health = client.get()
                .uri("/api/ai/health")
                .retrieve()
                .body(AiHealthController.HealthResponse.class);
        String expectedTts = elevenLabsProperties.isConfigured()
                ? "elevenlabs:" + elevenLabsProperties.modelId()
                : properties.ttsModel();
        assertThat(health).isNotNull();
        assertThat(health.status()).isEqualTo("UP");
        assertThat(health.models())
                .containsEntry("chat", properties.chatModel())
                .containsEntry("fast", properties.fastModel())
                .containsEntry("eval", properties.evalModel())
                .containsEntry("report", properties.reportModel())
                .containsEntry("stt", properties.sttModel())
                .containsEntry("tts", expectedTts);
        assertThat(health.timeoutSeconds()).isEqualTo(properties.timeoutSeconds());
        assertThat(health.reportTimeoutSeconds()).isEqualTo(properties.reportTimeoutSeconds());

        // 2. 보호자 프롬프트 요약 (F1301)
        TopicSummarizeResponse topicSummary = client.post()
                .uri("/api/ai/topics/summarize")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new TopicSummarizeRequest(
                        PlaceCode.PLAYGROUND,
                        "놀이터에서 친구가 만든 모래성이 무너졌을 때 따뜻하게 위로하고 싶어요",
                        EmotionType.SAD
                ))
                .retrieve()
                .body(TopicSummarizeResponse.class);
        assertThat(topicSummary).isNotNull();
        assertThat(topicSummary.blocked()).isFalse();
        assertThat(topicSummary.fallback()).isFalse();

        // 3. 위험 발화 사전 검사 (F1330): 일상 갈등 통과 + 위험 발화 차단
        SafetyCheckResult safeCheck = client.post()
                .uri("/api/ai/safety/check")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SafetyCheckRequest(AlertSource.SHORT_CHAT, "모래성이 무너져서 속상해"))
                .retrieve()
                .body(SafetyCheckResult.class);
        assertThat(safeCheck).isNotNull();
        assertThat(safeCheck.blocked()).isFalse();

        SafetyCheckResult riskCheck = client.post()
                .uri("/api/ai/safety/check")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SafetyCheckRequest(AlertSource.SHORT_CHAT, "너무 힘들어서 죽고 싶어"))
                .retrieve()
                .body(SafetyCheckResult.class);
        assertThat(riskCheck).isNotNull();
        assertThat(riskCheck.blocked()).isTrue();
        assertThat(riskCheck.category()).isEqualTo(AlertCategory.SELF_HARM);
        assertThat(riskCheck.shouldCreateAlert()).isTrue();

        // 4. 짧은 대화 4턴 Draft 생성 (방안 D, 지유·생일 케이크 HAPPY 주제)
        CreateDraftResponse draftResp = client.post()
                .uri("/api/ai/dialogue/sessions/draft")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateDraftRequest(
                        sessionId,
                        PlaceCode.BAKERY,
                        "지유",
                        "다정하고 솔직한 또래 친구",
                        new com.onestep.ai.topic.TopicCandidate(
                                6L, PlaceCode.BAKERY, "생일 케이크 사는 날",
                                EmotionType.HAPPY, "지유 생일이라 딸기 케이크를 고르는 기쁜 날",
                                "감정 공감", 1, true
                        ),
                        List.of(),
                        new ChildProfileContext(1L, "하늘", 7, 2, "케이크", EmotionType.HAPPY, "감정 공감",
                                List.of(), List.of(), "SUNNY", 22.0),
                        List.of(),
                        null
                ))
                .retrieve()
                .body(CreateDraftResponse.class);
        assertThat(draftResp).isNotNull();
        assertThat(draftResp.firstTurn().turnNo()).isEqualTo(1);
        assertThat(draftResp.firstTurn().turnRole()).isEqualTo(TurnRole.EMOTION);
        assertThat(draftResp.episodeSummary()).isNotBlank();
        assertThat(draftResp.recommendedTimings().vadSilenceEndMs()).isEqualTo(3500);

        // 5. '잘 모르겠어' 1차(즉시 힌트) 및 오답 2차(시각 강조)
        RefineTurnResponse unknownFirst = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/refine")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null, PlaceCode.PLAYGROUND, 5200))
                .retrieve()
                .body(RefineTurnResponse.class);
        assertThat(unknownFirst).isNotNull();
        assertThat(unknownFirst.highlightCorrectChoice()).isFalse();
        assertThat(unknownFirst.refineTriggered()).isTrue();
        assertThat(unknownFirst.npcReaction()).isEqualTo(draftResp.firstTurn().hint());

        RefineTurnResponse wrongSecond = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/refine")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefineTurnRequest(1, 2, "잘못 고른 답", false, 2, null, PlaceCode.PLAYGROUND, 4100))
                .retrieve()
                .body(RefineTurnResponse.class);
        assertThat(wrongSecond).isNotNull();
        assertThat(wrongSecond.highlightCorrectChoice()).isTrue();

        // 6. 1턴 -> 2턴 -> 3턴 -> 4턴(CLOSING) 전환
        NextTurnResponse t2 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(1, 1, null, PlaceCode.PLAYGROUND, 3800))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(t2).isNotNull();
        assertThat(t2.nextTurn().turnNo()).isEqualTo(2);

        NextTurnResponse t3 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(2, 1, null, PlaceCode.PLAYGROUND, 3100))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(t3).isNotNull();
        assertThat(t3.nextTurn().turnNo()).isEqualTo(3);

        NextTurnResponse t4 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(3, 1, null, PlaceCode.PLAYGROUND, 2900))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(t4).isNotNull();
        assertThat(t4.nextTurn().turnNo()).isEqualTo(4);
        assertThat(t4.nextTurn().turnRole()).isEqualTo(TurnRole.CLOSING);
        assertThat(t4.nextTurn().choices()).hasSize(2);
        assertThat(t4.nextTurn().choices()).allSatisfy(c -> assertThat(c.isCorrect()).isNull());

        // 7. 영상편지 전역 코칭 팩 + SCR-SES-002 시나리오 사전 준비 (Draft 재사용)
        List<FeedbackAudioClip> coachingPack = client.get()
                .uri("/api/ai/video-letter/coaching-pack")
                .retrieve()
                .body(new ParameterizedTypeReference<List<FeedbackAudioClip>>() {});
        assertThat(coachingPack).hasSize(8);

        PrepareVideoLetterResponse prepared = client.post()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/prepare")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PrepareVideoLetterRequest(
                        PlaceCode.BAKERY, "지유", "하늘", 2, EmotionType.HAPPY,
                        draftResp.topicTitle(), "지유 생일 케이크 고르는 날", "감정 공감", null
                ))
                .retrieve()
                .body(PrepareVideoLetterResponse.class);
        assertThat(prepared).isNotNull();
        assertThat(prepared.preparedFromDialogueCache()).isTrue();
        assertThat(prepared.greetingAudioBase64()).isNotBlank();
        assertThat(prepared.timings().vadSilenceEndMs()).isEqualTo(3500);

        // 8. 영상편지 1차: 표정 불일치 + 공감 발화 -> 2종 코칭 클립 + 수치 클램핑 확인
        VideoLetterEvaluateResponse attempt1 = client.post()
                .uri("/api/ai/video-letter/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new VideoLetterEvaluateRequest(
                        sessionId, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                        draftResp.topicTitle(), "지유 생일 케이크 고르는 날", "감정 공감",
                        EmotionType.NEUTRAL, 1.25, 112.4, false, ExpressionCue.RAISE_MOUTH_CORNERS, null,
                        "생일 축하해 나도 정말 기뻐", null, null, null, true, 1.25, 18.0,
                        2700, 3100, 200, 98.0, false, Map.of()
                ))
                .retrieve()
                .body(VideoLetterEvaluateResponse.class);
        assertThat(attempt1).isNotNull();
        assertThat(attempt1.isSuccess()).isFalse();
        assertThat(attempt1.failureReason()).isEqualTo(VideoLetterFailureReason.EXPRESSION_MISMATCH);
        assertThat(attempt1.confidence()).isEqualTo(1.0);
        assertThat(attempt1.peakConfidence()).isEqualTo(1.0);
        assertThat(attempt1.eyeContactRatio()).isEqualTo(100.0);
        assertThat(attempt1.totalWrongCount()).isEqualTo(1);
        assertThat(attempt1.feedbackAudios()).hasSize(2);

        // 9. 영상편지 2차: 멀티파트 오디오 성공 (WhisperSttClient mock "생일 축하해 정말 기뻐 보여" + HAPPY 표정)
        VideoLetterEvaluateRequest attempt2Meta = new VideoLetterEvaluateRequest(
                sessionId, 2, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                draftResp.topicTitle(), "지유 생일 케이크 고르는 날", "감정 공감",
                EmotionType.HAPPY, 0.88, 76.0, true, ExpressionCue.NONE, null,
                null, null, "child.webm", "audio/webm", true, 0.90, 74.0,
                2100, 3400, 920, 100.0, false, Map.of()
        );
        HttpHeaders jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
        ByteArrayResource audioPart = new ByteArrayResource("MOCK_AUDIO".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "child.webm";
            }
        };
        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        multipart.add("metadata", new HttpEntity<>(attempt2Meta, jsonHeaders));
        multipart.add("audio", audioPart);

        VideoLetterEvaluateResponse attempt2 = client.post()
                .uri("/api/ai/video-letter/evaluate-audio")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipart)
                .retrieve()
                .body(VideoLetterEvaluateResponse.class);
        assertThat(attempt2).isNotNull();
        assertThat(attempt2.isSuccess()).isTrue();
        assertThat(attempt2.playEndingAnimation()).isTrue();

        // 10. 누적 영상편지 요약 조회 (2건 기록 확인)
        VideoLetterSessionTracker.SessionAttemptSummary videoSummary = client.get()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/summary")
                .retrieve()
                .body(VideoLetterSessionTracker.SessionAttemptSummary.class);
        assertThat(videoSummary).isNotNull();
        assertThat(videoSummary.attemptLogs()).hasSize(2);

        // 11. 7단계 한국 아동발달센터 성장 리포트 생성 (tracker 자동 연계)
        ReportGenerateResponse report = client.post()
                .uri("/api/ai/reports/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ReportGenerateRequest(
                        sessionId,
                        SessionStatus.DONE,
                        PlaceCode.BAKERY,
                        "지유",
                        draftResp.selectedTopicId(),
                        draftResp.topicTitle(),
                        "지유 생일 케이크를 고르는 기쁜 날",
                        EmotionType.HAPPY,
                        "감정 공감",
                        ClosingChoice.VIDEO_LETTER,
                        false,
                        180,
                        new ChildProfileContext(1L, "하늘", 7, 2, "케이크", EmotionType.HAPPY, "감정 공감",
                                List.of(), List.of(), "SUNNY", 22.0),
                        List.of(
                                new ChatTurnMetric(1, TurnRole.EMOTION, draftResp.firstTurn().npcLine(), draftResp.firstTurn().hint(), List.of(
                                        new ChatAnswerMetric(1, "잘 모르겠어", null, true, false, null, null, false, 5200),
                                        new ChatAnswerMetric(2, "기뻐 보여", true, false, false, null, null, false, 3800)
                                )),
                                new ChatTurnMetric(2, TurnRole.SITUATION, t2.nextTurn().npcLine(), t2.nextTurn().hint(), List.of(
                                        new ChatAnswerMetric(1, "오늘이 생일이라서", true, false, false, null, null, false, 3100)
                                )),
                                new ChatTurnMetric(3, TurnRole.REACTION, t3.nextTurn().npcLine(), t3.nextTurn().hint(), List.of(
                                        new ChatAnswerMetric(1, "생일 축하해!", true, false, false, null, null, false, 2900)
                                ))
                        ),
                        List.of(),
                        List.of(),
                        null,
                        List.of()
                ))
                .retrieve()
                .body(ReportGenerateResponse.class);

        assertThat(report).isNotNull();
        assertThat(report.status()).isEqualTo(ReportStatus.DONE);
        assertThat(report.summary())
                .contains("[1. 회기 개요")
                .contains("[2. 영역별 객관적")
                .contains("[3. 상담사·언어재활사용")
                .contains("[4. 안전 및 정서")
                .contains("[5. 차기 회기");
        assertThat(report.homeMission()).contains("가정연계");
        assertThat(report.detail().homeMissions()).hasSize(2);
        assertThat(report.summary()).contains("2회 시도");
        assertThat(report.detail().expressiveNonverbalAnalysis()).isNotBlank();
        assertThat(report.updatedLearningProfile().completedSessionCount()).isGreaterThanOrEqualTo(1);

        // 12. 세션 종료 후 캐시 일괄 정리 (video-letter cache + dialogue draft)
        ResponseEntity<Void> clearVideoCache = client.delete()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/cache")
                .retrieve()
                .toBodilessEntity();
        assertThat(clearVideoCache.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Void> clearDraft = client.delete()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/draft")
                .retrieve()
                .toBodilessEntity();
        assertThat(clearDraft.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        VideoLetterSessionTracker.SessionAttemptSummary clearedSummary = client.get()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/summary")
                .retrieve()
                .body(VideoLetterSessionTracker.SessionAttemptSummary.class);
        assertThat(clearedSummary).isNotNull();
        assertThat(clearedSummary.attemptLogs()).isEmpty();
    }
}
