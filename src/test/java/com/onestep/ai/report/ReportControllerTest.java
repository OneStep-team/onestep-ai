package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.ReportStatus;
import com.onestep.ai.common.model.SessionStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterEvaluateRequest;
import com.onestep.ai.videoletter.VideoLetterEvaluateResponse;
import com.onestep.ai.videoletter.VideoLetterSessionTracker;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class ReportControllerTest {

    @LocalServerPort
    private int port;

    @Test
    void generateReportEndpointIntegratesTrackedVideoAttemptsAndCleansCache() {
        RestClient client = RestClient.create("http://localhost:" + port);
        long sessionId = 777L;

        // 1. 영상편지 시도 먼저 기록 (tracker 캐시에 누적)
        VideoLetterEvaluateResponse evalResp = client.post()
                .uri("/api/ai/video-letter/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new VideoLetterEvaluateRequest(
                        sessionId, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                        "생일 케이크 사는 날", "지유 생일", "감정 공감",
                        EmotionType.HAPPY, 0.91, 83.5, true, ExpressionCue.NONE, null,
                        "생일 축하해 나도 정말 기뻐", null, null, null, false, 0.91, 78.0,
                        1800, 2900, 950, 100.0, false, java.util.Map.of()
                ))
                .retrieve()
                .body(VideoLetterEvaluateResponse.class);
        assertThat(evalResp).isNotNull();
        assertThat(evalResp.isSuccess()).isTrue();
        assertThat(evalResp.peakConfidence()).isEqualTo(0.91);

        // 2. 리포트 생성 요청 (videoLetterAttempts 비워 보내도 sessionId tracker에서 자동 보충!)
        ReportGenerateResponse reportResp = client.post()
                .uri("/api/ai/reports/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ReportGenerateRequest(
                        sessionId,
                        SessionStatus.DONE,
                        PlaceCode.BAKERY,
                        "지유",
                        6L,
                        "생일 케이크 사는 날",
                        "지유 생일이라 딸기 케이크를 고르며 기쁜 날",
                        EmotionType.HAPPY,
                        "감정 공감",
                        ClosingChoice.VIDEO_LETTER,
                        false,
                        160,
                        new ChildProfileContext(1L, "하늘", 8, 2, "딸기", null, null, List.of(), List.of(), "SUNNY", 22.0),
                        List.of(
                                new ChatTurnMetric(1, TurnRole.EMOTION, "나 기분 어때?", "입꼬리 봐", List.of(
                                        new ChatAnswerMetric(1, "기뻐 보여", true, false, false, null, null, false, 2400)
                                )),
                                new ChatTurnMetric(2, TurnRole.SITUATION, "왜 기쁠까?", "케이크 봐", List.of(
                                        new ChatAnswerMetric(1, "생일 케이크라서", true, false, false, null, null, false, 2600)
                                )),
                                new ChatTurnMetric(3, TurnRole.REACTION, "뭐라고 말할까?", "축하해 주자", List.of(
                                        new ChatAnswerMetric(1, "생일 축하해!", true, false, false, null, null, false, 2100)
                                ))
                        ),
                        List.of(),
                        List.of(),
                        null,
                        List.of()
                ))
                .retrieve()
                .body(ReportGenerateResponse.class);

        assertThat(reportResp).isNotNull();
        assertThat(reportResp.status()).isEqualTo(ReportStatus.DONE);
        assertThat(reportResp.detail().expressiveNonverbalAnalysis()).isNotBlank();
        assertThat(reportResp.detail().homeMissions()).hasSize(2);
        assertThat(reportResp.summary())
                .contains("하늘")
                .contains("83.5%")
                .contains("1회 시도")
                .contains("생일 축하해 나도 정말 기뻐");
        assertThat(reportResp.homeMission()).contains("가정연계");

        // 3. 종료 후 영상편지 캐시 정리 확인
        ResponseEntity<Void> cleared = client.delete()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/cache")
                .retrieve()
                .toBodilessEntity();
        assertThat(cleared.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        VideoLetterSessionTracker.SessionAttemptSummary emptyAfter = client.get()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/summary")
                .retrieve()
                .body(VideoLetterSessionTracker.SessionAttemptSummary.class);
        assertThat(emptyAfter).isNotNull();
        assertThat(emptyAfter.attemptLogs()).isEmpty();
    }

    @Test
    void acceptsLowercaseAndUnknownEmotionScoresInReportGenerateRequest() {
        RestClient client = RestClient.create("http://localhost:" + port);
        String rawJson = """
                {
                  "sessionId": 778,
                  "sessionStatus": "DONE",
                  "placeCode": "BAKERY",
                  "npcName": "지유",
                  "topicId": 6,
                  "topicTitle": "생일 케이크 사는 날",
                  "topicSituation": "지유 생일이라 기쁜 날",
                  "targetEmotion": "HAPPY",
                  "targetSkill": "감정 공감",
                  "closingChoice": "VIDEO_LETTER",
                  "isFallback": false,
                  "durationSeconds": 150,
                  "childProfile": {
                    "childId": 1,
                    "nickname": "하늘",
                    "age": 8,
                    "commLevel": 2,
                    "completedSessionCount": 3,
                    "lastHomeMission": "거울 보며 기쁨 표정 놀이"
                  },
                  "chatTurns": [
                    {
                      "turnNo": 1,
                      "turnRole": "EMOTION",
                      "npcLine": "나 기분 어때?",
                      "hint": "입꼬리 봐",
                      "answers": [
                        {
                          "attemptNo": 1,
                          "answerText": "기뻐 보여",
                          "isCorrect": true,
                          "isUnknown": false,
                          "isBlocked": false,
                          "responseLatencyMs": 2200
                        }
                      ]
                    }
                  ],
                  "videoLetterAttempts": [
                    {
                      "attemptNo": 1,
                      "isGuided": false,
                      "targetEmotion": "HAPPY",
                      "detectedEmotion": "HAPPY",
                      "confidence": 0.91,
                      "peakConfidence": 0.93,
                      "targetMatchRatio": 80.0,
                      "eyeContactRatio": 84.0,
                      "speechText": "생일 축하해 정말 기뻐",
                      "isExpressionOk": true,
                      "isSpeechOk": true,
                      "isSuccess": true,
                      "failureReason": "NONE",
                      "isBlocked": false,
                      "expressionCue": "NONE",
                      "emotionScores": {
                        "happy": 0.91,
                        "unknown_emotion": 0.5
                      }
                    }
                  ],
                  "safetyAlerts": [],
                  "previousBaseline": null,
                  "ragDocuments": []
                }
                """;

        ResponseEntity<ReportGenerateResponse> entity = client.post()
                .uri("/api/ai/reports/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(rawJson)
                .retrieve()
                .toEntity(ReportGenerateResponse.class);

        assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(entity.getBody()).isNotNull();
        assertThat(entity.getBody().status()).isEqualTo(ReportStatus.DONE);
        assertThat(entity.getBody().updatedLearningProfile().completedSessionCount()).isEqualTo(4);
    }
}
