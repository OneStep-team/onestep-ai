package com.onestep.ai.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.safety.RuleBasedSafetyDetector;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.SafetyInputGuardrail;
import com.onestep.ai.safety.StabilizingMessageCatalog;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TopicPromptSummarizerServiceTest {

    @Test
    void runsAiServicesThroughSafetyInputGuardrailAndParsesStructuredSummary() {
        GmsAiProperties props = new GmsAiProperties(
                "dummy-key", null, null, null, null, null, null, null, 10, 60, false, false
        );
        ChatModel fastModel = mock(ChatModel.class);
        when(fastModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.from("""
                                {"title":"미끄럼틀 차례 연습","npcEmotion":"ANGRY","situation":"친구가 먼저 들어가서 속상한 상황을 다뤄요.","targetSkill":"함께 화내주기","difficulty":2}
                                """))
                        .build());

        Executor executor = Executors.newVirtualThreadPerTaskExecutor();
        JsonMapper mapper = JsonMapper.builder().build();
        SafetyGuardService safetyGuardService = spy(new SafetyGuardService(
                new RuleBasedSafetyDetector(),
                new StabilizingMessageCatalog(),
                props,
                fastModel,
                executor,
                mapper
        ));

        TopicPromptSummarizerService service = new TopicPromptSummarizerService(
                props,
                fastModel,
                new AiResilientExecutor(props, executor),
                safetyGuardService,
                new SafetyInputGuardrail(safetyGuardService),
                new ChildSafeJsonOutputGuardrail(mapper),
                mapper
        );

        TopicSummarizeResponse ok = service.summarize(new TopicSummarizeRequest(
                PlaceCode.PLAYGROUND,
                "친구가 새치기했을 때 말로 속상함을 표현하고 싶어요",
                EmotionType.ANGRY
        ));
        assertThat(ok.blocked()).isFalse();
        assertThat(ok.fallback()).isFalse();
        assertThat(ok.title()).isEqualTo("미끄럼틀 차례 연습");
        assertThat(ok.targetSkill()).isEqualTo("함께 화내주기");
        verify(safetyGuardService, times(1)).checkText(anyString());

        ChatModel unusedModel = mock(ChatModel.class);
        SafetyGuardService unusedSafety = spy(new SafetyGuardService(
                new RuleBasedSafetyDetector(), new StabilizingMessageCatalog(), props, unusedModel, executor, mapper
        ));
        TopicPromptSummarizerService blockedService = new TopicPromptSummarizerService(
                props, unusedModel, new AiResilientExecutor(props, executor),
                unusedSafety, new SafetyInputGuardrail(unusedSafety), new ChildSafeJsonOutputGuardrail(mapper), mapper
        );
        TopicSummarizeResponse blocked = blockedService.summarize(new TopicSummarizeRequest(
                PlaceCode.PLAYGROUND, "친구를 칼로 찌르고 싶어", null
        ));
        assertThat(blocked.blocked()).isTrue();
        assertThat(blocked.stabilizingMessage()).contains("어른");
        verify(unusedSafety, times(1)).checkText(anyString());
        verify(unusedModel, never()).chat(any(ChatRequest.class));
        verify(unusedModel, never()).chat(anyString());
        verify(unusedModel, never()).doChat(any(ChatRequest.class));
    }

    @Test
    void generatesPreviewAndCoachingTipWithoutMemoAndBlocksRiskTitleHint() {
        GmsAiProperties props = new GmsAiProperties(
                "dummy-key", null, null, null, null, null, null, null, 10, 60, false, false
        );
        ChatModel topicModel = mock(ChatModel.class);
        when(topicModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.from("""
                                {"title":"지유가 기다리던 케이크가 품절됐어요","npcEmotion":"SAD","situation":"빵집에서 지유가 기다리던 케이크가 다 팔려 속상해합니다.","targetSkill":"위로하기","difficulty":2,"firstTurnPreview":{"npcLine":"다 팔렸대… 너무 속상해.","choices":[{"text":"아쉽겠다, 다른 빵 골라볼까?","recommended":true},{"text":"그냥 집에 가자","recommended":false},{"text":"잘 모르겠어","recommended":false}]},"coachingTip":"표정 단서를 하나만 짚고 5초 기다려 주세요."}
                                """))
                        .build());

        Executor executor = Executors.newVirtualThreadPerTaskExecutor();
        JsonMapper mapper = JsonMapper.builder().build();
        SafetyGuardService safetyGuardService = spy(new SafetyGuardService(
                new RuleBasedSafetyDetector(), new StabilizingMessageCatalog(), props, topicModel, executor, mapper
        ));

        TopicPromptSummarizerService service = new TopicPromptSummarizerService(
                props, topicModel, new AiResilientExecutor(props, executor),
                safetyGuardService, new SafetyInputGuardrail(safetyGuardService),
                new ChildSafeJsonOutputGuardrail(mapper), mapper
        );

        TopicSummarizeResponse ok = service.summarize(new TopicSummarizeRequest(
                PlaceCode.BAKERY, "", EmotionType.SAD, "", "위로하기", 2,
                null, java.util.List.of(), java.util.List.of("지유가 아끼던 간식을 떨어뜨렸어요")
        ));
        assertThat(ok.blocked()).isFalse();
        assertThat(ok.title()).isEqualTo("지유가 기다리던 케이크가 품절됐어요");
        assertThat(ok.targetSkill()).isEqualTo("위로하기");
        assertThat(ok.difficulty()).isEqualTo(2);
        assertThat(ok.firstTurnPreview()).isNotNull();
        assertThat(ok.firstTurnPreview().choices()).hasSize(3);
        assertThat(ok.coachingTip()).contains("5초");

        ChatModel unusedModel = mock(ChatModel.class);
        SafetyGuardService unusedSafety = spy(new SafetyGuardService(
                new RuleBasedSafetyDetector(), new StabilizingMessageCatalog(), props, unusedModel, executor, mapper
        ));
        TopicPromptSummarizerService blockedService = new TopicPromptSummarizerService(
                props, unusedModel, new AiResilientExecutor(props, executor),
                unusedSafety, new SafetyInputGuardrail(unusedSafety),
                new ChildSafeJsonOutputGuardrail(mapper), mapper
        );
        TopicSummarizeResponse blocked = blockedService.summarize(new TopicSummarizeRequest(
                PlaceCode.PLAYGROUND, "", EmotionType.ANGRY, "다 때려 부수고 싶어", null, null,
                null, java.util.List.of(), java.util.List.of()
        ));
        assertThat(blocked.blocked()).isTrue();
        verify(unusedModel, never()).doChat(any(ChatRequest.class));
    }
}
