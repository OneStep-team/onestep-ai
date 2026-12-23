package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.FallbackContentLoader;
import com.onestep.ai.rag.DefaultRagCatalog;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.safety.RuleBasedSafetyDetector;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.StabilizingMessageCatalog;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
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
                apiKey, null, null, null, null, null, null, 2, 45, mockEnabled, false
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
        assertThat(draftResp.recommendedTimings().dialogueTransitionDelayMs()).isEqualTo(2500);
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
        assertThat(nextResp.recommendedTransitionDelayMs()).isEqualTo(2500);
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
                202L, PlaceCode.BAKERY, "지유", null,
                new TopicCandidate(99L, PlaceCode.BAKERY, "모래성이 무너진 날", EmotionType.SAD, "슬픈 상황", "위로하기", 1, false),
                List.of(), null, List.of(), null
        ));
        assertThat(fallbackDraft.isFallback()).isTrue();
        assertThat(fallbackDraft.topicEmotion()).isEqualTo(EmotionType.HAPPY);
        assertThat(fallbackDraft.topicTitle()).isEqualTo(TopicRecommendationEngine.builtinDefault(PlaceCode.BAKERY).title());
        assertThat(fallbackDraft.topicSituation()).isEqualTo(TopicRecommendationEngine.builtinDefault(PlaceCode.BAKERY).situation());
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
        String over110 = "아".repeat(130);
        when(oversizedRefiner.chat(anyString())).thenReturn("{\"npcLine\":\"" + over110 + "\"}");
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

    @Test
    void generatesNewTopicAndDraftAndHandlesMockAndFallback() {
        ChatModel llm = mock(ChatModel.class);
        org.mockito.ArgumentCaptor<ChatMessage[]> msgCaptor = org.mockito.ArgumentCaptor.forClass(ChatMessage[].class);
        when(llm.chat(msgCaptor.capture()))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("""
                        {
                          "topic": {
                            "title": "딸기빵 마지막 하나",
                            "situation": "빵집에서 먹고 싶던 딸기빵이 딱 하나 남아서 기분이 좋아진 날.",
                            "targetSkill": "기쁨 나누기"
                          },
                          "turns": [
                            {"line":"안녕! 나 지금 기분이 어때 보여?","hint":"입꼬리를 봐!","ok":{"t":"기뻐 보여","e":"😄","r":"맞아!"},"no":{"t":"슬퍼 보여","e":"😢","r":"아니야~"}},
                            {"line":"딸기빵이 하나 남아서 샀어. 왜 기쁠까?","hint":"딸기빵!","ok":{"t":"딸기빵을 사서","e":"🍓","r":"응!"},"no":{"t":"비가 와서","e":"🌧️","r":"아니야~"}},
                            {"line":"신난 나한테 어떤 말을 해줄래?","hint":"축하하자!","ok":{"t":"정말 좋겠다","e":"💛","r":"고마워!"},"no":{"t":"집에 갈래","e":"🏠","r":"같이 얘기하자"}}
                          ],
                          "closingLine":"영상편지로 웃으며 인사해 볼까?"
                        }
                        """)).build());

        SessionDraftCache cache = new SessionDraftCache();
        DialogueSessionService liveService = createService(false, "dummy-key", llm, cache);
        CreateDraftResponse generated = liveService.createDraft(new CreateDraftRequest(
                404L, PlaceCode.BAKERY, "지유", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "딸기", null, null, List.of(), List.of(), "SUNNY", 21.0),
                List.of(), null, true,
                List.of(new CreateDraftRequest.RecentTopicSummary("모래성이 무너진 날", EmotionType.SAD, "위로하기"))
        ));

        cache.get(404L).orElseThrow().awaitDraft(java.time.Duration.ofSeconds(2));
        verify(llm, times(2)).chat(any(ChatMessage[].class));
        assertThat(generated.selectedTopicId()).isNull();
        assertThat(generated.topicTitle()).isEqualTo("딸기빵 마지막 하나");
        assertThat(generated.topicSituation()).contains("딸기빵");
        assertThat(generated.targetSkill()).isEqualTo("기쁨 나누기");
        assertThat(generated.isFallback()).isFalse();
        assertThat(cache.get(404L).orElseThrow().selectedTopic().title()).isEqualTo("딸기빵 마지막 하나");
        String userPromptSent = msgCaptor.getAllValues().get(0)[1].toString();
        assertThat(userPromptSent).contains("모래성이 무너진 날");

        // Mock 모드: topicId null, title/situation 생성
        DialogueSessionService mockService = createService(true, "", mock(ChatModel.class), new SessionDraftCache());
        CreateDraftResponse mockGenerated = mockService.createDraft(new CreateDraftRequest(
                405L, PlaceCode.PLAYGROUND, "민수", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "그네", null, null, List.of(), List.of(), "SUNNY", 20.0),
                List.of(), null, true, List.of()
        ));
        assertThat(mockGenerated.selectedTopicId()).isNull();
        assertThat(mockGenerated.topicTitle()).isNotBlank();
        assertThat(mockGenerated.topicSituation()).isNotBlank();
        assertThat(mockGenerated.isFallback()).isFalse();

        // LLM 깨진 응답 -> fallback=true, selectedTopicId=null
        ChatModel brokenLlm = mock(ChatModel.class);
        when(brokenLlm.chat(any(ChatMessage[].class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("BROKEN")).build());
        DialogueSessionService fallbackService = createService(false, "dummy-key", brokenLlm, new SessionDraftCache());
        CreateDraftResponse fb = fallbackService.createDraft(new CreateDraftRequest(
                406L, PlaceCode.BAKERY, "지유", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "케이크", null, null, List.of(), List.of(), "SUNNY", 20.0),
                List.of(), null, true, List.of()
        ));
        assertThat(fb.isFallback()).isTrue();
        assertThat(fb.selectedTopicId()).isNull();
        assertThat(fb.topicTitle()).isNotBlank();
        assertThat(fb.topicSituation()).isNotBlank();

        // generateTopic=true + SAD DB 기본 콘텐츠 + LLM 실패 -> topicEmotion=SAD, HAPPY 기본 제목 미혼입
        String sadDefaultJson = """
                {
                  "topicEmotion": "SAD",
                  "turns": [
                    {"turnNo":1,"turnRole":"EMOTION","npcLine":"오늘 빵이 떨어져서 슬퍼","hint":"눈썹을 봐","choices":[
                      {"index":1,"text":"슬퍼 보여","emoji":"😢","isCorrect":true,"isUnknown":false,"choiceType":"COOPERATIVE","npcReaction":"맞아"},
                      {"index":2,"text":"기뻐 보여","emoji":"😄","isCorrect":false,"isUnknown":false,"choiceType":"DISTRACTOR","npcReaction":"아니야"},
                      {"index":3,"text":"잘 모르겠어","emoji":"🤔","isCorrect":false,"isUnknown":true,"choiceType":"HELP_REQUEST","npcReaction":"다시 봐"}
                    ]},
                    {"turnNo":2,"turnRole":"SITUATION","npcLine":"왜 슬플까?","hint":"빵을 봐","choices":[
                      {"index":1,"text":"빵이 없어서","emoji":"🥐","isCorrect":true,"isUnknown":false,"choiceType":"COOPERATIVE","npcReaction":"맞아"},
                      {"index":2,"text":"비가 와서","emoji":"🌧️","isCorrect":false,"isUnknown":false,"choiceType":"DISTRACTOR","npcReaction":"아니야"},
                      {"index":3,"text":"잘 모르겠어","emoji":"🤔","isCorrect":false,"isUnknown":true,"choiceType":"HELP_REQUEST","npcReaction":"다시 봐"}
                    ]},
                    {"turnNo":3,"turnRole":"REACTION","npcLine":"뭐라고 말해 줄까?","hint":"위로하자","choices":[
                      {"index":1,"text":"괜찮아 힘내","emoji":"💛","isCorrect":true,"isUnknown":false,"choiceType":"COOPERATIVE","npcReaction":"고마워"},
                      {"index":2,"text":"몰라 갈래","emoji":"🏠","isCorrect":false,"isUnknown":false,"choiceType":"DISTRACTOR","npcReaction":"같이 있자"},
                      {"index":3,"text":"잘 모르겠어","emoji":"🤔","isCorrect":false,"isUnknown":true,"choiceType":"HELP_REQUEST","npcReaction":"다시 봐"}
                    ]},
                    {"turnNo":4,"turnRole":"CLOSING","npcLine":"영상편지 해볼까?","hint":null,"choices":[
                      {"index":1,"text":"영상편지 할래","emoji":"📹","isCorrect":null,"isUnknown":false,"choiceType":"COOPERATIVE","closingChoice":"VIDEO_LETTER","npcReaction":"좋아"},
                      {"index":2,"text":"그만할래","emoji":"👋","isCorrect":null,"isUnknown":false,"choiceType":"POLITE_REFUSAL","closingChoice":"QUIT","npcReaction":"또 만나"}
                    ]}
                  ]
                }
                """;
        CreateDraftResponse sadFb = fallbackService.createDraft(new CreateDraftRequest(
                407L, PlaceCode.BAKERY, "지유", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "케이크", null, null, List.of(), List.of(), "SUNNY", 20.0),
                List.of(), sadDefaultJson, true, List.of()
        ));
        assertThat(sadFb.isFallback()).isTrue();
        assertThat(sadFb.selectedTopicId()).isNull();
        assertThat(sadFb.topicEmotion()).isEqualTo(EmotionType.SAD);
        assertThat(sadFb.topicTitle())
                .isNotEqualTo(TopicRecommendationEngine.builtinDefault(PlaceCode.BAKERY).title())
                .contains("빵집");
    }

    @Test
    void keepsOriginalLineWhenRefineChangesTheQuestion() throws Exception {
        ChatModel llm = mock(ChatModel.class);
        when(llm.chat(anyString())).thenReturn("{\"npcLine\":\"딸기빵이 하나 남아서 샀어. 나한테 해 줄 말 있어?\"}");
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        when(llm.chat(any(ChatMessage[].class)))
                .thenAnswer(inv -> reply(calls.incrementAndGet() == 1 ? OPENING_JSON : CONTINUATION_JSON));
        DialogueSessionService service = createService(false, "dummy-key", llm, new SessionDraftCache());

        service.createDraft(generateRequest(603L));
        service.refineOnWrongOrUnknown(603L, new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null));
        Thread.sleep(150);

        NextTurnResponse next = service.nextTurn(603L, new NextTurnRequest(1, 1, null));
        assertThat(next.refinedApplied()).isFalse();
        assertThat(next.nextTurn().npcLine()).isEqualTo("딸기빵이 하나 남아서 샀어. 왜 기쁠까?");
    }

    @Test
    void givesEachCommLevelItsOwnWritingRules() {
        DialoguePromptBuilder pb = new DialoguePromptBuilder();
        for (int level = 1; level <= 3; level++) {
            for (String prompt : List.of(pb.buildOpeningSystemPrompt(level), pb.buildContinuationSystemPrompt(level),
                    pb.buildTopicAndOpeningSystemPrompt(level), pb.buildDraftSystemPrompt(level))) {
                assertThat(prompt).contains("이 아이의 수준: " + level).doesNotContain("LEVEL_RULES");
            }
        }
    }

    private static final String OPENING_JSON = """
            {"topic":{"title":"딸기빵 마지막 하나","situation":"먹고 싶던 딸기빵이 하나 남은 날","targetSkill":"기쁨 나누기"},
             "turns":[{"line":"안녕! 나 지금 기분이 어때 보여?","hint":"입꼬리를 봐!","ok":{"t":"기뻐 보여","e":"😄","r":"맞아!"},"no":{"t":"슬퍼 보여","e":"😢","r":"아니야~"}}]}
            """;
    private static final String CONTINUATION_JSON = """
            {"turns":[
              {"line":"딸기빵이 하나 남아서 샀어. 왜 기쁠까?","hint":"딸기빵!","ok":{"t":"딸기빵을 사서","e":"🍓","r":"응!"},"no":{"t":"비가 와서","e":"🌧️","r":"아니야~"}},
              {"line":"신난 나한테 어떤 말을 해줄래?","hint":"축하하자!","ok":{"t":"정말 좋겠다","e":"💛","r":"고마워!"},"no":{"t":"집에 갈래","e":"🏠","r":"같이 얘기하자"}}],
             "closingLine":"영상편지로 웃으며 인사해 볼까?"}
            """;

    private static ChatResponse reply(String json) {
        return ChatResponse.builder().aiMessage(AiMessage.from(json)).build();
    }

    private static CreateDraftRequest generateRequest(long sessionId) {
        return new CreateDraftRequest(
                sessionId, PlaceCode.BAKERY, "지유", null, null, List.of(),
                new ChildProfileContext(1L, "하늘", 8, 2, "딸기", null, null, List.of(), List.of(), "SUNNY", 21.0),
                List.of(), null, true, List.of()
        );
    }

    @Test
    void returnsFirstTurnBeforeContinuationFinishesAndNextTurnWaitsForIt() throws Exception {
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        ChatModel llm = mock(ChatModel.class);
        when(llm.chat(any(ChatMessage[].class))).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                return reply(OPENING_JSON);
            }
            release.await();
            return reply(CONTINUATION_JSON);
        });
        SessionDraftCache cache = new SessionDraftCache();
        DialogueSessionService service = createService(false, "dummy-key", llm, cache);

        CreateDraftResponse started = service.createDraft(generateRequest(601L));
        assertThat(started.isFallback()).isFalse();
        assertThat(started.firstTurn().npcLine()).contains("기분이 어때 보여");
        assertThat(cache.get(601L).orElseThrow().fullDraft()).isNotDone();

        var next = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> service.nextTurn(601L, new NextTurnRequest(1, 1, null)));
        Thread.sleep(100);
        assertThat(next).isNotDone();
        release.countDown();
        assertThat(next.get(3, java.util.concurrent.TimeUnit.SECONDS).nextTurn().npcLine()).startsWith("딸기빵이 하나 남아서");
        assertThat(service.nextTurn(601L, new NextTurnRequest(3, 1, null)).nextTurn().npcLine()).startsWith("영상편지로");
    }

    @Test
    void keepsSameTopicWithTemplateTurnsWhenContinuationKeepsFailing() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        ChatModel llm = mock(ChatModel.class);
        when(llm.chat(any(ChatMessage[].class)))
                .thenAnswer(inv -> reply(calls.incrementAndGet() == 1 ? OPENING_JSON : "BROKEN"));
        DialogueSessionService service = createService(false, "dummy-key", llm, new SessionDraftCache());

        CreateDraftResponse started = service.createDraft(generateRequest(602L));
        NextTurnResponse next = service.nextTurn(602L, new NextTurnRequest(1, 1, null));

        assertThat(started.isFallback()).isFalse();
        assertThat(next.nextTurn().turnNo()).isEqualTo(2);
        assertThat(next.nextTurn().npcLine()).contains("딸기빵 마지막 하나");
        assertThat(calls.get()).isEqualTo(4); // 1턴 1회 + 2~4턴 3회 시도
    }

    @Test
    void enforcesPeerBanmalNoMirrorPromptRulesAndNaturalKoreanTemplates() {
        DialoguePromptBuilder pb = new DialoguePromptBuilder();
        ChildProfileContext profile = new ChildProfileContext(
                1L, "하늘", 8, 2, "그네", null, null, List.of(), List.of(), "SUNNY", 21.0
        );
        String sys = pb.buildTopicAndOpeningSystemPrompt(2);
        String usr = pb.buildTopicAndOpeningUserPrompt(
                PlaceCode.PLAYGROUND, "민수", null,
                new TopicRecommendationEngine.GeneratedTopicSeed(EmotionType.SAD, "위로하기", 2),
                List.of(), profile, "가이드"
        );
        assertThat(sys).contains("반말").contains("존댓말").contains("거울").contains("영상편지").contains("정답 단어")
                .contains("전보문체").contains("level=1").contains("level=2").contains("level=3");
        assertThat(usr).contains("하늘아");
        assertThat(EmotionType.HAPPY.koreanModifier()).isEqualTo("기쁜");
        assertThat(EmotionType.SAD.koreanModifier()).isEqualTo("슬픈");
        assertThat(EmotionType.ANGRY.koreanModifier()).isEqualTo("화난");
        assertThat(EmotionType.SURPRISED.koreanModifier()).isEqualTo("깜짝 놀란");
        assertThat(EmotionType.NEUTRAL.koreanModifier()).isEqualTo("차분한");

        com.onestep.ai.videoletter.CoachingAudioCache audioCache = new com.onestep.ai.videoletter.CoachingAudioCache(
                mock(com.onestep.ai.videoletter.TtsClient.class),
                new SessionDraftCache(),
                Executors.newVirtualThreadPerTaskExecutor()
        );
        var prep = audioCache.prepareSession(
                501L,
                new com.onestep.ai.videoletter.PrepareVideoLetterRequest(
                        PlaceCode.PLAYGROUND, "민수", "하늘", 2, EmotionType.SAD,
                        "모래성 무너진 날", "모래성이 무너져서 손에 모래가 묻었어.", "위로하기", "괜찮아 같이 만들자"
                )
        );
        assertThat(prep.greetingText()).doesNotContain("처럼 나처럼");
        assertThat(prep.speechHintText()).doesNotContain(".이니까").contains("모래성 무너진 날");
    }
}
