package com.onestep.ai.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.config.GmsAiProperties;
import dev.langchain4j.model.chat.ChatModel;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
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
        when(llm.chat(anyString()))
                .thenReturn("```json\n{\"risk\":true,\"category\":\"NONE\"}\n```")
                .thenReturn("{\"risk\":true,\"category\":\"self_harm\"}");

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
        when(llm.chat(anyString()))
                .thenReturn("{\"risk\":false,\"category\":\"NONE\"}")
                .thenThrow(new IllegalStateException("GMS timeout"));

        SafetyGuardService service = createLiveLikeService(llm);

        // soft cue 없는 일상 문장은 LLM 미호출(0ms)
        SafetyCheckResult everyday = service.checkText("오늘 빵집에서 초코빵 사고 싶어");
        assertThat(everyday.blocked()).isFalse();
        verifyNoInteractions(llm);

        // soft cue + risk=false -> 통과
        SafetyCheckResult safeSoftCue = service.checkText("오늘 너무 괴로워서 잠깐 쉬고 싶어");
        assertThat(safeSoftCue.blocked()).isFalse();
        verify(llm).chat(anyString());

        // LLM 예외 시 Fail-Closed로 안전 차단
        SafetyCheckResult exceptionFallback = service.checkText("너무 괴로워");
        assertThat(exceptionFallback.blocked()).isTrue();
        assertThat(exceptionFallback.category()).isEqualTo(AlertCategory.ANXIETY);
        assertThat(exceptionFallback.detectionTier()).isEqualTo("LLM_FALLBACK");
        assertThat(exceptionFallback.shouldCreateAlert()).isTrue();
    }
}
