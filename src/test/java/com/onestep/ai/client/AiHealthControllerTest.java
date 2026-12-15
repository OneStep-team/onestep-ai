package com.onestep.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.config.GmsAiProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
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

    @Test
    void healthEndpointReturnsModelConfigWithoutExposingApiKey() {
        RestClient client = RestClient.create("http://localhost:" + port);

        String rawBody = client.get()
                .uri("/api/ai/health")
                .retrieve()
                .body(String.class);

        assertThat(rawBody).contains("\"status\":\"UP\"");
        assertThat(rawBody).contains(properties.chatModel());
        assertThat(rawBody).contains("whisper-1");
        assertThat(rawBody).contains("gpt-4o-mini-tts");
        assertThat(new GmsAiProperties("", null, null, null, null, null, null, null, 10, true, false).chatModel())
                .isEqualTo("gpt-4.1");
        if (properties.isApiKeyConfigured()) {
            assertThat(rawBody).doesNotContain(properties.apiKey());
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
}
