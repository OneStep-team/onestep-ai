package com.onestep.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.config.ElevenLabsProperties;
import com.onestep.ai.config.GmsAiProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class AiHealthControllerTest {

    @LocalServerPort
    private int port;

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private ElevenLabsProperties elevenLabsProperties;

    @Test
    void healthEndpointReturnsModelConfigWithoutExposingApiKey() {
        RestClient client = RestClient.create("http://localhost:" + port);

        String rawBody = client.get()
                .uri("/api/ai/health")
                .retrieve()
                .body(String.class);

        String expectedTts = elevenLabsProperties.isConfigured()
                ? "elevenlabs:" + elevenLabsProperties.modelId()
                : properties.ttsModel();

        assertThat(rawBody).contains("\"status\":\"UP\"");
        assertThat(rawBody).contains(properties.chatModel());
        assertThat(rawBody).contains("whisper-1");
        assertThat(rawBody).contains(expectedTts);
        assertThat(new GmsAiProperties("", null, null, null, null, null, null, null, 10, 0, true, false).chatModel())
                .isEqualTo("gpt-4.1");
        assertThat(new GmsAiProperties("", null, null, null, null, null, null, null, 10, 0, true, false).evalModel())
                .isEqualTo("gpt-4.1");
        assertThat(new GmsAiProperties("", null, null, null, null, null, null, null, 10, 0, true, false).reportModel())
                .isEqualTo("gpt-4.1");
        assertThat(new GmsAiProperties("", null, null, null, null, null, null, null, 10, 0, true, false).reportTimeoutSeconds())
                .isEqualTo(60);
        if (properties.isApiKeyConfigured()) {
            assertThat(rawBody).doesNotContain(properties.apiKey());
        }
        if (elevenLabsProperties.isApiKeyConfigured()) {
            assertThat(rawBody).doesNotContain(elevenLabsProperties.apiKey());
        }
    }

    @Test
    void promptTestEndpointReturnsValidatedResponseInMockMode() {
        RestClient client = RestClient.create("http://localhost:" + port);

        AiHealthController.PromptTestResponse response = client.post()
                .uri("/api/ai/health/prompt-test")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("prompt", "테스트", "placeCode", "BAKERY"))
                .retrieve()
                .body(AiHealthController.PromptTestResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.fallback()).isFalse();
        assertThat(response.attempts()).isEqualTo(1);
        assertThat(String.valueOf(response.payload())).contains("MOCK_OK");
    }

    @Test
    void returnsUniform400JsonErrorForMalformedEnumInput() {
        RestClient client = RestClient.create("http://localhost:" + port);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.post()
                        .uri("/api/ai/safety/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"source\":\"INVALID_SOURCE\",\"text\":\"안녕\"}")
                        .retrieve()
                        .body(String.class))
                .isInstanceOf(HttpClientErrorException.BadRequest.class)
                .satisfies(ex -> assertThat(ex.getMessage()).contains("\"status\":400").contains("BAD_REQUEST"));
    }
}
