package com.onestep.ai.videoletter;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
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

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class VideoLetterControllerTest {

    @LocalServerPort
    private int port;

    @Test
    void prepareCoachingPackEvaluateAndSummaryFlowWorksOverHttp() {
        RestClient client = RestClient.create("http://localhost:" + port);
        long sessionId = 111L;

        // 1. 전역 코칭 팩 조회 (6종 표정 + 2종 칭찬 브릿지 = 8개)
        var pack = client.get()
                .uri("/api/ai/video-letter/coaching-pack")
                .retrieve()
                .body(new ParameterizedTypeReference<java.util.List<FeedbackAudioClip>>() {});
        assertThat(pack).hasSize(8);

        // 2. 전환 예고 카드 사전 준비 (NPC 인사 + 시나리오 힌트 + comm_level 타이밍)
        PrepareVideoLetterResponse prep = client.post()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/prepare")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new PrepareVideoLetterRequest(
                        PlaceCode.BAKERY, "지유", "하늘", 1, EmotionType.HAPPY,
                        "생일 케이크 사는 날", "지유 생일이라 기쁜 날", "감정 공감", "생일 축하해!"
                ))
                .retrieve()
                .body(PrepareVideoLetterResponse.class);
        assertThat(prep).isNotNull();
        assertThat(prep.greetingAudioBase64()).isNotBlank();
        assertThat(prep.timings().vadSilenceEndMs()).isEqualTo(4500);

        // 3. 표정 O + 음성 X 실패 시도 제출
        VideoLetterEvaluateResponse response = client.post()
                .uri("/api/ai/video-letter/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new VideoLetterEvaluateRequest(
                        sessionId, 1, false, "지유", PlaceCode.BAKERY, 1, EmotionType.HAPPY,
                        "생일 케이크 사는 날", "지유 생일이라 기쁜 날", "감정 공감",
                        EmotionType.HAPPY, 0.89, 78.0, true, ExpressionCue.NONE, null,
                        "오늘 점심 뭐 먹었어", null, null, null, true, 0.89, 72.0
                ))
                .retrieve()
                .body(VideoLetterEvaluateResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.failureReason()).isEqualTo(VideoLetterFailureReason.SPEECH_MISMATCH);
        assertThat(response.feedbackAudios()).hasSize(2);
        assertThat(response.totalWrongCount()).isEqualTo(1);
        assertThat(response.speechWrongCount()).isEqualTo(1);

        // 4. 누적 시도 이력 요약 조회
        VideoLetterSessionTracker.SessionAttemptSummary summary = client.get()
                .uri("/api/ai/video-letter/sessions/" + sessionId + "/summary")
                .retrieve()
                .body(VideoLetterSessionTracker.SessionAttemptSummary.class);
        assertThat(summary).isNotNull();
        assertThat(summary.attemptLogs()).hasSize(1);
        assertThat(summary.speechWrongCount()).isEqualTo(1);
    }

    @Test
    void evaluateAudioMultipartEndpointTranscribesAndEvaluatesInMemory() {
        RestClient client = RestClient.create("http://localhost:" + port);

        VideoLetterEvaluateRequest metadata = new VideoLetterEvaluateRequest(
                12L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일이라 기쁜 날", "감정 공감",
                EmotionType.HAPPY, 0.92, 85.0, true, ExpressionCue.NONE, null,
                null, null, "child.webm", "audio/webm", true, 0.92, 80.0
        );

        HttpHeaders jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);

        ByteArrayResource audioPart = new ByteArrayResource("MOCK_WEBM_BYTES".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "child.webm";
            }
        };

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("metadata", new HttpEntity<>(metadata, jsonHeaders));
        body.add("audio", audioPart);

        VideoLetterEvaluateResponse response = client.post()
                .uri("/api/ai/video-letter/evaluate-audio")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(VideoLetterEvaluateResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.playEndingAnimation()).isTrue();
        assertThat(response.speechText()).isNotBlank();
    }

    @Test
    void acceptsLowercaseAndUnknownEmotionScoresKeysWithout400Error() {
        Map<String, Double> raw = new HashMap<>();
        raw.put("happy", 0.85);
        raw.put(" neutral ", 0.15);
        raw.put("HAPPY", 0.70);
        raw.put("unknown_key", 0.99);
        raw.put("sad", 1.5);
        raw.put("angry", Double.NaN);
        raw.put("surprised", null);
        raw.put(null, 0.5);

        Map<String, Double> normalized = EmotionType.normalizeEmotionScores(raw);
        assertThat(normalized)
                .containsEntry("HAPPY", 0.85)
                .containsEntry("NEUTRAL", 0.15)
                .containsEntry("SAD", 1.0)
                .doesNotContainKeys("happy", "unknown_key", "ANGRY", "SURPRISED");

        RestClient client = RestClient.create("http://localhost:" + port);
        String rawJson = """
                {
                  "sessionId": 112,
                  "attemptNo": 1,
                  "isGuided": false,
                  "npcName": "지유",
                  "placeCode": "BAKERY",
                  "commLevel": 2,
                  "targetEmotion": "HAPPY",
                  "topicTitle": "생일 케이크 사는 날",
                  "topicSituation": "지유 생일이라 기쁜 날",
                  "targetSkill": "감정 공감",
                  "detectedEmotion": "HAPPY",
                  "confidence": 0.88,
                  "eyeContactRatio": 82.0,
                  "isExpressionOk": true,
                  "expressionCue": "NONE",
                  "speechText": "생일 축하해 나도 기뻐",
                  "includeTtsAudio": false,
                  "peakConfidence": 0.90,
                  "targetMatchRatio": 79.0,
                  "emotionScores": {
                    "happy": 0.85,
                    " neutral ": 0.15,
                    "unknown_key": 0.99
                  }
                }
                """;

        ResponseEntity<VideoLetterEvaluateResponse> entity = client.post()
                .uri("/api/ai/video-letter/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(rawJson)
                .retrieve()
                .toEntity(VideoLetterEvaluateResponse.class);

        assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(entity.getBody()).isNotNull();
        assertThat(entity.getBody().isSuccess()).isTrue();
    }

    @Test
    void acceptsBlankAndUnknownExpressionCueWithout400Error() {
        RestClient client = RestClient.create("http://localhost:" + port);
        for (String cueJson : new String[] { "\"\"", "\"UNKNOWN_VALUE\"" }) {
            String rawJson = """
                    {
                      "sessionId": 113,
                      "attemptNo": 1,
                      "isGuided": false,
                      "npcName": "지유",
                      "placeCode": "BAKERY",
                      "commLevel": 2,
                      "targetEmotion": "HAPPY",
                      "topicTitle": "생일 케이크 사는 날",
                      "topicSituation": "지유 생일이라 기쁜 날",
                      "targetSkill": "감정 공감",
                      "detectedEmotion": "NEUTRAL",
                      "confidence": 0.70,
                      "eyeContactRatio": 70.0,
                      "isExpressionOk": false,
                      "expressionCue": %s,
                      "speechText": "생일 축하해",
                      "includeTtsAudio": false
                    }
                    """.formatted(cueJson);

            ResponseEntity<VideoLetterEvaluateResponse> entity = client.post()
                    .uri("/api/ai/video-letter/evaluate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(rawJson)
                    .retrieve()
                    .toEntity(VideoLetterEvaluateResponse.class);

            assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(entity.getBody()).isNotNull();
            assertThat(entity.getBody().failureReason()).isEqualTo(VideoLetterFailureReason.EXPRESSION_MISMATCH);
        }
    }
}
