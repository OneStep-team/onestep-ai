package com.onestep.ai.topic;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class TopicControllerTest {

    @LocalServerPort
    private int port;

    @Test
    void summarizeEndpointReturnsStructuredTopicInMockMode() {
        RestClient client = RestClient.create("http://localhost:" + port);

        TopicSummarizeResponse response = client.post()
                .uri("/api/ai/topics/summarize")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new TopicSummarizeRequest(
                        PlaceCode.BAKERY,
                        "우리 아이가 빵집에서 계산대 줄 설 때 순서를 차분히 기다리는 연습을 했으면 좋겠어요",
                        EmotionType.NEUTRAL
                ))
                .retrieve()
                .body(TopicSummarizeResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.blocked()).isFalse();
        assertThat(response.fallback()).isFalse();
        assertThat(response.npcEmotion()).isEqualTo(EmotionType.NEUTRAL);
        assertThat(response.targetSkill()).isEqualTo("차례 기다리기");
        assertThat(response.situation()).isNotBlank();
    }

    @Test
    void summarizeEndpointBlocksRiskGuardianPrompt() {
        RestClient client = RestClient.create("http://localhost:" + port);

        TopicSummarizeResponse response = client.post()
                .uri("/api/ai/topics/summarize")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new TopicSummarizeRequest(
                        PlaceCode.PLAYGROUND,
                        "아이가 친구를 때리고 싶어 해요",
                        null
                ))
                .retrieve()
                .body(TopicSummarizeResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.blocked()).isTrue();
        assertThat(response.stabilizingMessage()).isNotBlank();
    }

    @Test
    void summarizeEndpointAllowsEmptyMemoWithExcludeTitlesInMockMode() {
        RestClient client = RestClient.create("http://localhost:" + port);

        TopicSummarizeResponse first = client.post()
                .uri("/api/ai/topics/summarize")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new TopicSummarizeRequest(
                        PlaceCode.BAKERY, "", EmotionType.SAD, "", "위로하기", 2,
                        null, java.util.List.of(), java.util.List.of()
                ))
                .retrieve()
                .body(TopicSummarizeResponse.class);

        assertThat(first).isNotNull();
        assertThat(first.blocked()).isFalse();
        assertThat(first.targetSkill()).isEqualTo("위로하기");
        assertThat(first.difficulty()).isEqualTo(2);
        assertThat(first.firstTurnPreview()).isNotNull();
        assertThat(first.firstTurnPreview().choices()).hasSize(3);
        assertThat(first.coachingTip()).isNotBlank();

        TopicSummarizeResponse second = client.post()
                .uri("/api/ai/topics/summarize")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new TopicSummarizeRequest(
                        PlaceCode.BAKERY, "", EmotionType.SAD, "", "위로하기", 2,
                        null, java.util.List.of(), java.util.List.of(first.title())
                ))
                .retrieve()
                .body(TopicSummarizeResponse.class);

        assertThat(second).isNotNull();
        assertThat(second.title()).isNotEqualTo(first.title());
    }
}
