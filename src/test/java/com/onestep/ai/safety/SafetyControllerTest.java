package com.onestep.ai.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.AlertSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class SafetyControllerTest {

    @LocalServerPort
    private int port;

    @Test
    void checkEndpointBlocksRiskUtteranceFromVideoLetter() {
        RestClient client = RestClient.create("http://localhost:" + port);

        SafetyCheckResult result = client.post()
                .uri("/api/ai/safety/check")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SafetyCheckRequest(AlertSource.VIDEO_LETTER, "친구 다 때리고 싶어"))
                .retrieve()
                .body(SafetyCheckResult.class);

        assertThat(result).isNotNull();
        assertThat(result.blocked()).isTrue();
        assertThat(result.shouldCreateAlert()).isTrue();
        assertThat(result.category()).isEqualTo(AlertCategory.VIOLENCE);
        assertThat(result.stabilizingMessage()).isNotBlank();
        assertThat(result.detectionTier()).isEqualTo("RULE");
    }

    @Test
    void checkEndpointAllowsNormalConflictUtterance() {
        RestClient client = RestClient.create("http://localhost:" + port);

        SafetyCheckResult result = client.post()
                .uri("/api/ai/safety/check")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new SafetyCheckRequest(AlertSource.SHORT_CHAT, "미끄럼틀 새치기해서 화나 보여"))
                .retrieve()
                .body(SafetyCheckResult.class);

        assertThat(result).isNotNull();
        assertThat(result.blocked()).isFalse();
        assertThat(result.shouldCreateAlert()).isFalse();
        assertThat(result.category()).isNull();
        assertThat(result.stabilizingMessage()).isNull();
        assertThat(result.detectionTier()).isEqualTo("NONE");
    }
}
