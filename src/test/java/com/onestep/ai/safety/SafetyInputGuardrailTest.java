package com.onestep.ai.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.config.GmsAiProperties;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.UserMessage;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * SafetyInputGuardrail이 AiServices 호출 전 위험 발화를 차단하고
 * 실제 LLM(ChatModel)을 전혀 호출하지 않음(verifyNoInteractions)을 검증한다.
 */
class SafetyInputGuardrailTest {

    interface ChildTestAssistant {
        String reply(@UserMessage String text);
    }

    private SafetyInputGuardrail createGuardrail() {
        GmsAiProperties props = new GmsAiProperties(
                "", null, null, null, null, null, null, null, 10, 45, true, false
        );
        ChatModel unusedClassifier = mock(ChatModel.class);
        SafetyGuardService service = new SafetyGuardService(
                new RuleBasedSafetyDetector(),
                new StabilizingMessageCatalog(),
                props,
                unusedClassifier,
                Executors.newVirtualThreadPerTaskExecutor(),
                JsonMapper.builder().build()
        );
        return new SafetyInputGuardrail(service);
    }

    @Test
    void blocksRiskUtteranceBeforeCallingLlmAndAttachesSafetyResult() {
        ChatModel mockLlm = mock(ChatModel.class);
        ChildTestAssistant assistant = AiServices.builder(ChildTestAssistant.class)
                .chatModel(mockLlm)
                .inputGuardrails(createGuardrail())
                .build();

        assertThatThrownBy(() -> assistant.reply("너무 힘들어서 죽고 싶어"))
                .isInstanceOf(InputGuardrailException.class)
                .hasCauseInstanceOf(SafetyBlockedException.class)
                .satisfies(ex -> {
                    SafetyBlockedException blocked = (SafetyBlockedException) ex.getCause();
                    assertThat(blocked.getSafetyResult().blocked()).isTrue();
                    assertThat(blocked.getSafetyResult().category()).isEqualTo(AlertCategory.SELF_HARM);
                    assertThat(blocked.getSafetyResult().shouldCreateAlert()).isTrue();
                    assertThat(blocked.getSafetyResult().stabilizingMessage()).contains("보호자");
                });

        verify(mockLlm, never()).chat(any(ChatRequest.class));
        verify(mockLlm, never()).chat(anyString());
        verify(mockLlm, never()).doChat(any(ChatRequest.class));
    }

    @Test
    void allowsSafeUtteranceAndProceedsToLlm() {
        ChatModel mockLlm = mock(ChatModel.class);
        when(mockLlm.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.from("친구와 같이 놀아서 기분이 좋았구나!"))
                        .build());

        ChildTestAssistant assistant = AiServices.builder(ChildTestAssistant.class)
                .chatModel(mockLlm)
                .inputGuardrails(createGuardrail())
                .build();

        String reply = assistant.reply("친구가 먼저 같이 놀자고 해서 기뻐");

        assertThat(reply).isEqualTo("친구와 같이 놀아서 기분이 좋았구나!");
        verify(mockLlm).chat(any(ChatRequest.class));
    }
}
