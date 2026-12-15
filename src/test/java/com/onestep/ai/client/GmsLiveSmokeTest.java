package com.onestep.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.FallbackContentLoader;
import dev.langchain4j.model.chat.ChatModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 실제 SSAFY GMS 연동 확인용 스모크 테스트.
 * 평소 ./gradlew test에서는 스킵되며, -DrunLiveTests=true 지정 시에만 1회 실행된다.
 */
@SpringBootTest(properties = "ai.gms.mock-enabled=false")
@EnabledIfSystemProperty(named = "runLiveTests", matches = "true")
class GmsLiveSmokeTest {

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    @Qualifier("fastRefineModel")
    private ChatModel fastRefineModel;

    @Autowired
    private AiResilientExecutor resilientExecutor;

    @Autowired
    private ChildSafeJsonOutputGuardrail outputGuardrail;

    @Autowired
    private FallbackContentLoader fallbackContentLoader;

    @Test
    void callsRealSsafyGmsAndPassesGuardrailWithinTimeout() {
        assertThat(properties.isApiKeyConfigured())
                .as(".env 또는 환경변수 GMS_API_KEY가 설정되어 있어야 합니다.")
                .isTrue();

        String prompt = "마크다운 코드블록 없이 순수 JSON 객체만 출력하세요: "
                + "{\"status\":\"OK\",\"greeting\":\"안녕! 오늘도 같이 한걸음 연습하자!\"}";

        AiExecutionResult<Object> result = resilientExecutor.execute(
                () -> fastRefineModel.chat(prompt),
                raw -> outputGuardrail.validateRawText((String) raw).isSuccess(),
                () -> fallbackContentLoader.loadFromClasspath(PlaceCode.BAKERY)
        );

        System.out.println("[GmsLiveSmokeTest] fallback=" + result.fallback()
                + ", attempts=" + result.attempts()
                + ", elapsedMs=" + result.elapsedMs()
                + ", reason=" + result.fallbackReason());

        assertThat(result.fallback()).isFalse();
        assertThat(result.elapsedMs()).isLessThan(10_000L);
        assertThat(String.valueOf(result.data())).contains("OK");
    }
}
