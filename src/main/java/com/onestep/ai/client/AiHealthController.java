package com.onestep.ai.client;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.ElevenLabsProperties;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.FallbackContentLoader;
import dev.langchain4j.model.chat.ChatModel;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * WBS 3.5 AI 호출 기반 상태 확인 및 테스트 프롬프트 엔드포인트.
 */
@RestController
@RequestMapping("/api/ai")
public class AiHealthController {

    private final GmsAiProperties properties;
    private final ElevenLabsProperties elevenLabsProperties;
    private final ChatModel chatDialogueModel;
    private final AiResilientExecutor resilientExecutor;
    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final FallbackContentLoader fallbackContentLoader;

    public AiHealthController(
            GmsAiProperties properties,
            ElevenLabsProperties elevenLabsProperties,
            @Qualifier("chatDialogueModel") ChatModel chatDialogueModel,
            AiResilientExecutor resilientExecutor,
            ChildSafeJsonOutputGuardrail outputGuardrail,
            FallbackContentLoader fallbackContentLoader
    ) {
        this.properties = properties;
        this.elevenLabsProperties = elevenLabsProperties;
        this.chatDialogueModel = chatDialogueModel;
        this.resilientExecutor = resilientExecutor;
        this.outputGuardrail = outputGuardrail;
        this.fallbackContentLoader = fallbackContentLoader;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        String activeTtsModel = elevenLabsProperties.isConfigured()
                ? "elevenlabs:" + elevenLabsProperties.modelId()
                : properties.ttsModel();
        return new HealthResponse(
                "UP",
                properties.baseUrl(),
                Map.of(
                        "chat", properties.chatModel(),
                        "fast", properties.fastModel(),
                        "eval", properties.evalModel(),
                        "report", properties.reportModel(),
                        "stt", properties.sttModel(),
                        "tts", activeTtsModel
                ),
                properties.timeoutSeconds(),
                properties.reportTimeoutSeconds(),
                properties.mockEnabled(),
                properties.isApiKeyConfigured()
        );
    }

    @PostMapping("/health/prompt-test")
    public PromptTestResponse promptTest(@RequestBody(required = false) PromptTestRequest request) {
        // 외부 입력 임의 프롬프트 전달로 인한 크레딧 소진·안전 우회 방지를 위해 고정 1줄 헬스 프롬프트만 사용한다.
        String fixedPrompt = "JSON 객체 {\"status\":\"OK\",\"message\":\"안녕! 오늘도 같이 연습하자!\"} 만 출력하세요.";
        PlaceCode placeCode = (request != null && request.placeCode() != null)
                ? request.placeCode()
                : PlaceCode.BAKERY;

        AiExecutionResult<Object> result = resilientExecutor.execute(
                () -> chatDialogueModel.chat(fixedPrompt),
                raw -> outputGuardrail.validateRawText((String) raw).isSuccess(),
                () -> fallbackContentLoader.loadFromClasspath(placeCode)
        );

        return new PromptTestResponse(
                result.fallback(),
                result.attempts(),
                result.elapsedMs(),
                result.fallbackReason(),
                result.data()
        );
    }

    public record HealthResponse(
            String status,
            String baseUrl,
            Map<String, String> models,
            int timeoutSeconds,
            int reportTimeoutSeconds,
            boolean mockEnabled,
            boolean apiKeyConfigured
    ) {
    }

    public record PromptTestRequest(
            PlaceCode placeCode
    ) {
    }

    public record PromptTestResponse(
            boolean fallback,
            int attempts,
            long elapsedMs,
            String fallbackReason,
            Object payload
    ) {
    }
}
