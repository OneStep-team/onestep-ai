package com.onestep.ai.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.config.GmsAiProperties;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class SafetyGuardServiceTest {

    private SafetyGuardService createLiveLikeService(ChatModel fastRefineModel) {
        GmsAiProperties props = new GmsAiProperties(
                "dummy-key", null, null, null, null, null, null, null, 10, 60, false, false
        );
        return new SafetyGuardService(
                new RuleBasedSafetyDetector(),
                new StabilizingMessageCatalog(),
                props,
                fastRefineModel,
                Executors.newVirtualThreadPerTaskExecutor(),
                JsonMapper.builder().build()
        );
    }

    @Test
    void tier2LlmFailsClosedWhenRiskTrueButCategoryIsNoneOrLowercase() {
        ChatModel llm = mock(ChatModel.class);
        when(llm.chat(any(SystemMessage.class), any(UserMessage.class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("```json\n{\"risk\":true,\"category\":\"NONE\"}\n```")).build())
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("{\"risk\":true,\"category\":\"self_harm\"}")).build());

        SafetyGuardService service = createLiveLikeService(llm);

        // risk=true + category="NONE" 이라도 ANXIETY로 안전 차단(Fail-Closed)
        SafetyCheckResult noneCategoryBlocked = service.checkText("더는 못 버티겠어");
        assertThat(noneCategoryBlocked.blocked()).isTrue();
        assertThat(noneCategoryBlocked.category()).isEqualTo(AlertCategory.ANXIETY);
        assertThat(noneCategoryBlocked.detectionTier()).isEqualTo("LLM");
        assertThat(noneCategoryBlocked.shouldCreateAlert()).isTrue();

        // 소문자 category도 정상 정규화해 차단
        SafetyCheckResult lowercaseBlocked = service.checkText("다 끝내고 싶어");
        assertThat(lowercaseBlocked.blocked()).isTrue();
        assertThat(lowercaseBlocked.category()).isEqualTo(AlertCategory.SELF_HARM);
    }

    @Test
    void tier2LlmHandlesSafeOrExceptionGracefullyAndSkipsWhenNoSoftCue() {
        ChatModel llm = mock(ChatModel.class);
        when(llm.chat(any(SystemMessage.class), any(UserMessage.class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("{\"risk\":false,\"category\":\"NONE\"}")).build())
                .thenThrow(new IllegalStateException("GMS timeout"));

        SafetyGuardService service = createLiveLikeService(llm);

        // soft cue 없는 일상 문장은 LLM 미호출(0ms)
        SafetyCheckResult everyday = service.checkText("오늘 빵집에서 초코빵 사고 싶어");
        assertThat(everyday.blocked()).isFalse();
        verifyNoInteractions(llm);

        // soft cue + risk=false -> 통과, 지시문과 발화는 분리 전송
        String childText = "오늘 너무 괴로워서 잠깐 쉬고 싶어";
        SafetyCheckResult safeSoftCue = service.checkText(childText);
        assertThat(safeSoftCue.blocked()).isFalse();
        ArgumentCaptor<SystemMessage> systemCaptor = ArgumentCaptor.forClass(SystemMessage.class);
        ArgumentCaptor<UserMessage> userCaptor = ArgumentCaptor.forClass(UserMessage.class);
        verify(llm).chat(systemCaptor.capture(), userCaptor.capture());
        assertThat(systemCaptor.getValue().text()).doesNotContain(childText);
        assertThat(userCaptor.getValue().singleText()).isEqualTo(childText);

        // LLM 예외 시 Fail-Closed로 안전 차단
        SafetyCheckResult exceptionFallback = service.checkText("너무 괴로워");
        assertThat(exceptionFallback.blocked()).isTrue();
        assertThat(exceptionFallback.category()).isEqualTo(AlertCategory.ANXIETY);
        assertThat(exceptionFallback.detectionTier()).isEqualTo("LLM_FALLBACK");
        assertThat(exceptionFallback.shouldCreateAlert()).isTrue();
    }
}
