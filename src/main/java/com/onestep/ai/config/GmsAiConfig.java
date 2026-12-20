package com.onestep.ai.config;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * SSAFY GMS OpenAI 호환 ChatModel(역할별 4종), Whisper용 RestClient, 비동기 실행기 빈 구성.
 */
@Configuration
public class GmsAiConfig {

    private static final Logger log = LoggerFactory.getLogger(GmsAiConfig.class);

    @Bean(name = "chatDialogueModel")
    public ChatModel chatDialogueModel(GmsAiProperties props) {
        return buildChatModel("chatDialogueModel", props.chatModel(), props, true, props.timeoutSeconds());
    }

    @Bean(name = "fastRefineModel")
    public ChatModel fastRefineModel(GmsAiProperties props) {
        return buildChatModel("fastRefineModel", props.fastModel(), props, false, props.timeoutSeconds());
    }

    @Bean(name = "evalModel")
    public ChatModel evalModel(GmsAiProperties props) {
        return buildChatModel("evalModel", props.evalModel(), props, true, props.timeoutSeconds());
    }

    @Bean(name = "reportModel")
    public ChatModel reportModel(GmsAiProperties props) {
        return buildChatModel("reportModel", props.reportModel(), props, true, props.reportTimeoutSeconds());
    }

    @Bean(name = "gmsOpenAiRestClient")
    public RestClient gmsOpenAiRestClient(RestClient.Builder builder, GmsAiProperties props) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(props.timeoutSeconds()));

        RestClient.Builder configured = builder
                .baseUrl(props.baseUrl())
                .requestFactory(requestFactory);
        if (props.isApiKeyConfigured()) {
            configured.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + props.apiKey());
        }
        return configured.build();
    }

    @Bean(name = "elevenLabsRestClient")
    public RestClient elevenLabsRestClient(RestClient.Builder builder, ElevenLabsProperties elevenLabsProps) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(elevenLabsProps.timeoutSeconds()));

        RestClient.Builder configured = builder
                .baseUrl(elevenLabsProps.baseUrl())
                .requestFactory(requestFactory);
        if (elevenLabsProps.isApiKeyConfigured()) {
            configured.defaultHeader("xi-api-key", elevenLabsProps.apiKey());
        }
        if (elevenLabsProps.isConfigured()) {
            log.info("[AI Init] elevenLabsRestClient -> 활성화 (model={}, defaultVoice={}, minsuVoice={}, jiyuVoice={})",
                    elevenLabsProps.modelId(),
                    elevenLabsProps.defaultVoiceId() != null && !elevenLabsProps.defaultVoiceId().isBlank(),
                    elevenLabsProps.minsuVoiceId() != null && !elevenLabsProps.minsuVoiceId().isBlank(),
                    elevenLabsProps.jiyuVoiceId() != null && !elevenLabsProps.jiyuVoiceId().isBlank());
        } else if (elevenLabsProps.isApiKeyConfigured()) {
            log.warn("[AI Init] elevenLabsRestClient -> ELEVENLABS_API_KEY는 설정되었으나 보이스 ID가 비어 있어 OpenAI TTS 폴백 사용. ELEVENLABS_VOICE_DEFAULT(또는 MINSU/JIYU)를 설정해 주세요.");
        } else {
            log.info("[AI Init] elevenLabsRestClient -> 미설정 (OpenAI TTS 폴백 사용)");
        }
        return configured.build();
    }

    @Bean(name = "aiAsyncExecutor")
    public Executor aiAsyncExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    private ChatModel buildChatModel(
            String beanName,
            String modelName,
            GmsAiProperties props,
            boolean jsonMode,
            int timeoutSeconds
    ) {
        if (props.mockEnabled() || !props.isApiKeyConfigured()) {
            log.info("[AI Init] {} -> MockChatModel 활성화 (mockEnabled={}, apiKeyConfigured={})",
                    beanName, props.mockEnabled(), props.isApiKeyConfigured());
            return new MockChatModel(modelName);
        }
        log.info("[AI Init] {} -> OpenAiChatModel(SSAFY GMS) 등록 (model={}, jsonMode={}, timeout={}s)",
                beanName, modelName, jsonMode, timeoutSeconds);
        OpenAiChatModel.OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
                .baseUrl(props.baseUrl())
                .apiKey(props.apiKey())
                .modelName(modelName)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                // NF1308 10초 제한 초과 방지를 위해 HTTP 클라이언트 자동 재시도는 0으로 두고 AiResilientExecutor가 제어한다.
                .maxRetries(0)
                .logRequests(props.logRequests())
                .logResponses(props.logRequests());
        if (jsonMode) {
            builder.responseFormat("json_object");
        }
        return builder.build();
    }

    /**
     * API 키 미설정 환경 또는 테스트에서 컨텍스트 기동과 Mock 응답 검증을 위한 안전 대체 모델.
     */
    static final class MockChatModel implements ChatModel {

        private final String modelName;

        MockChatModel(String modelName) {
            this.modelName = modelName;
        }

        @Override
        public ChatResponse doChat(ChatRequest chatRequest) {
            String mockJson = """
                    {"status":"MOCK_OK","model":"%s","message":"오늘 하루도 한걸음씩 천천히 함께 연습해요!"}
                    """.formatted(modelName).trim();
            return ChatResponse.builder()
                    .aiMessage(AiMessage.from(mockJson))
                    .build();
        }
    }
}
