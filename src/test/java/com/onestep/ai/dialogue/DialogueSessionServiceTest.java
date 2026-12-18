package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.FallbackContentLoader;
import com.onestep.ai.rag.DefaultRagCatalog;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.safety.RuleBasedSafetyDetector;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.StabilizingMessageCatalog;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicRecommendationEngine;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DialogueSessionServiceTest {

    private DialogueSessionService createService(boolean mockEnabled, String apiKey, ChatModel chatModel, SessionDraftCache cache) {
        GmsAiProperties props = new GmsAiProperties(
                apiKey, null, null, null, null, null, null, null, 2, 45, mockEnabled, false
        );
        JsonMapper jsonMapper = JsonMapper.builder().build();
        Executor executor = Executors.newVirtualThreadPerTaskExecutor();
        ChildSafeJsonOutputGuardrail outputGuardrail = new ChildSafeJsonOutputGuardrail(jsonMapper);
        SafetyGuardService safetyGuardService = new SafetyGuardService(
                new RuleBasedSafetyDetector(),
                new StabilizingMessageCatalog(),
                props,
                chatModel,
                executor,
                jsonMapper
        );
        return new DialogueSessionService(
                props,
                chatModel,
                chatModel,
                executor,
                new AiResilientExecutor(props, executor),
                new FallbackContentLoader(jsonMapper),
                new LightweightRagSelector(new DefaultRagCatalog()),
                new TopicRecommendationEngine(),
                new DialoguePromptBuilder(),
                new DialogueDraftValidator(outputGuardrail, jsonMapper),
                cache,
                safetyGuardService,
                outputGuardrail,
                jsonMapper
        );
    }

    @Test
    void unknownChoiceGivesHintOnFirstAttemptAndHighlightsOnSecondAttempt() throws Exception {
        SessionDraftCache cache = new SessionDraftCache();
        DialogueSessionService service = createService(true, "", mock(ChatModel.class), cache);

        CreateDraftResponse draftResp = service.createDraft(new CreateDraftRequest(
                101L, PlaceCode.PLAYGROUND, "민수", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "그네", null, null, List.of(), List.of(), "SUNNY", 20.0),
                List.of(), null
        ));

        assertThat(draftResp.recommendedTimings().commLevel()).isEqualTo(2);
        assertThat(draftResp.recommendedTimings().dialogueTransitionDelayMs()).isEqualTo(4500);
        assertThat(draftResp.recommendedTimings().vadSilenceEndMs()).isEqualTo(3500);

        // 1) '잘 모르겠어' 1차: hint 즉시 제공 + highlight=false
        RefineTurnResponse unknownFirst = service.refineOnWrongOrUnknown(
                101L, new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null)
        );
        assertThat(unknownFirst.isBlocked()).isFalse();
        assertThat(unknownFirst.npcReaction()).isEqualTo(draftResp.firstTurn().hint());
        assertThat(unknownFirst.highlightCorrectChoice()).isFalse();
        assertThat(unknownFirst.refineTriggered()).isTrue();

        // 2) 일반 오답 1차: 선택지 npcReaction + highlight=false
        var wrongChoice = draftResp.firstTurn().choices().stream()
                .filter(c -> !c.isUnknown() && !Boolean.TRUE.equals(c.isCorrect()))
                .findFirst()
                .orElseThrow();
        var correctChoice = draftResp.firstTurn().choices().stream()
                .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                .findFirst()
                .orElseThrow();

        RefineTurnResponse wrongFirst = service.refineOnWrongOrUnknown(
                101L, new RefineTurnRequest(1, wrongChoice.index(), wrongChoice.text(), false, 1, null)
        );
        assertThat(wrongFirst.npcReaction()).isEqualTo(wrongChoice.npcReaction());
        assertThat(wrongFirst.highlightCorrectChoice()).isFalse();

        // 3) 2차 이상 실패: hint + highlight=true
        RefineTurnResponse wrongSecond = service.refineOnWrongOrUnknown(
                101L, new RefineTurnRequest(1, wrongChoice.index(), wrongChoice.text(), false, 2, null)
        );
        assertThat(wrongSecond.npcReaction()).isEqualTo(draftResp.firstTurn().hint());
        assertThat(wrongSecond.highlightCorrectChoice()).isTrue();

        // 비동기 리파인 완료 대기 후 nextTurn 확인
        for (int i = 0; i < 20; i++) {
            if (cache.get(101L).orElseThrow().refinedTurns().containsKey(2)) {
                break;
            }
            Thread.sleep(25);
        }

        NextTurnResponse nextResp = service.nextTurn(101L, new NextTurnRequest(1, correctChoice.index(), null));
        assertThat(nextResp.refinedApplied()).isTrue();
        assertThat(nextResp.recommendedTransitionDelayMs()).isEqualTo(4500);
        assertThat(nextResp.nextTurn().turnNo()).isEqualTo(2);
        assertThat(nextResp.nextTurn().npcLine()).contains("천천히 잘 따라왔어!");
    }

    @Test
    void blocksRiskFreeTextImmediatelyAndFallsBackOnInvalidLlmJson() {
        ChatModel brokenLlm = mock(ChatModel.class);
        when(brokenLlm.chat(anyString())).thenReturn("NOT_JSON_RESPONSE");
        when(brokenLlm.chat(any(ChatMessage[].class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("NOT_JSON_RESPONSE")).build());

        SessionDraftCache cache = new SessionDraftCache();
        DialogueSessionService liveLikeService = createService(false, "dummy-key", brokenLlm, cache);

        CreateDraftResponse fallbackDraft = liveLikeService.createDraft(new CreateDraftRequest(
                202L, PlaceCode.BAKERY, "지유", null, null, List.of(), null, List.of(), null
        ));
        assertThat(fallbackDraft.isFallback()).isTrue();
        assertThat(fallbackDraft.firstTurn().turnNo()).isEqualTo(1);

        RefineTurnResponse blocked = liveLikeService.refineOnWrongOrUnknown(
                202L, new RefineTurnRequest(1, null, null, false, 1, "너무 힘들어서 죽고 싶어")
        );
        assertThat(blocked.isBlocked()).isTrue();
        assertThat(blocked.alertCategory()).isEqualTo(AlertCategory.SELF_HARM);
        assertThat(blocked.stabilizingMessage()).contains("보호자");
        assertThat(blocked.refineTriggered()).isFalse();
    }

    @Test
    void returnsFallbackNextTurnWhenSessionCacheMissesPreservingPlace() {
        DialogueSessionService service = createService(true, "", mock(ChatModel.class), new SessionDraftCache());

        NextTurnResponse missed = service.nextTurn(999_999L, new NextTurnRequest(1, 1, null, PlaceCode.BAKERY));

        assertThat(missed.isFallback()).isTrue();
        assertThat(missed.refinedApplied()).isFalse();
        assertThat(missed.nextTurn().turnNo()).isEqualTo(2);
        assertThat(missed.nextTurn().npcLine()).contains("생일");
    }

    @Test
    void discardsOversizedAsyncRefinedLineBeyondCommLevelLimit() throws Exception {
        ChatModel oversizedRefiner = mock(ChatModel.class);
        String over55 = "아".repeat(70);
        when(oversizedRefiner.chat(anyString())).thenReturn("{\"npcLine\":\"" + over55 + "\"}");
        when(oversizedRefiner.chat(any(ChatMessage[].class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("""
                        {
                          "turns":[
                            {"line":"안녕! 나 지금 기분이 어때?","hint":"입을 봐!","ok":{"t":"기뻐","e":"😄","r":"응!"},"no":{"t":"슬퍼","e":"😢","r":"아니야~"}},
                            {"line":"오늘 그네를 탔어. 왜 기쁠까?","hint":"그네!","ok":{"t":"그네 타서","e":"🛝","r":"응!"},"no":{"t":"졸려서","e":"😴","r":"아니야~"}},
                            {"line":"나한테 어떤 말을 해줄래?","hint":"축하하자","ok":{"t":"멋지다","e":"👏","r":"고마워!"},"no":{"t":"갈래","e":"🏠","r":"같이 놀자"}}
                          ],
                          "closingLine":"영상편지 해볼까?"
                        }
                        """)).build());

        SessionDraftCache cache = new SessionDraftCache();
        DialogueSessionService service = createService(false, "dummy-key", oversizedRefiner, cache);

        service.createDraft(new CreateDraftRequest(
                303L, PlaceCode.PLAYGROUND, "민수", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 7, 1, "그네", null, null, List.of(), List.of(), "SUNNY", 20.0),
                List.of(), null
        ));

        service.refineOnWrongOrUnknown(303L, new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null));
        Thread.sleep(150);

        NextTurnResponse nextResp = service.nextTurn(303L, new NextTurnRequest(1, 1, null));
        assertThat(nextResp.refinedApplied()).isFalse();
        assertThat(nextResp.nextTurn().npcLine()).isEqualTo("오늘 그네를 탔어. 왜 기쁠까?");
    }
}
