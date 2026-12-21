package com.onestep.ai.dialogue;

import com.onestep.ai.client.AiExecutionResult;
import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.ChildLevelTimings;
import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.KoreanParticles;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.DialogueChoice;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.fallback.FallbackContentLoader;
import com.onestep.ai.fallback.SessionDialogueDraft;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.safety.SafetyCheckResult;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import com.onestep.ai.topic.TopicRecommendationEngine;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방안 D(Draft-First + 오답 이벤트 선제 백그라운드 리파인) 짧은 대화 핵심 서비스.
 */
@Service
public class DialogueSessionService {

    private static final Logger log = LoggerFactory.getLogger(DialogueSessionService.class);
    private static final int REFINE_TIMEOUT_SECONDS = 6;

    private final AtomicLong syntheticSessionSeq = new AtomicLong(900_000_000L);

    private final GmsAiProperties properties;
    private final ChatModel chatDialogueModel;
    private final ChatModel fastRefineModel;
    private final Executor aiAsyncExecutor;
    private final AiResilientExecutor resilientExecutor;
    private final FallbackContentLoader fallbackContentLoader;
    private final LightweightRagSelector ragSelector;
    private final TopicRecommendationEngine recommendationEngine;
    private final DialoguePromptBuilder promptBuilder;
    private final DialogueDraftValidator draftValidator;
    private final SessionDraftCache sessionDraftCache;
    private final SafetyGuardService safetyGuardService;
    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public DialogueSessionService(
            GmsAiProperties properties,
            @Qualifier("chatDialogueModel") ChatModel chatDialogueModel,
            @Qualifier("fastRefineModel") ChatModel fastRefineModel,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor,
            AiResilientExecutor resilientExecutor,
            FallbackContentLoader fallbackContentLoader,
            LightweightRagSelector ragSelector,
            TopicRecommendationEngine recommendationEngine,
            DialoguePromptBuilder promptBuilder,
            DialogueDraftValidator draftValidator,
            SessionDraftCache sessionDraftCache,
            SafetyGuardService safetyGuardService,
            ChildSafeJsonOutputGuardrail outputGuardrail,
            JsonMapper jsonMapper
    ) {
        this.properties = properties;
        this.chatDialogueModel = chatDialogueModel;
        this.fastRefineModel = fastRefineModel;
        this.aiAsyncExecutor = aiAsyncExecutor;
        this.resilientExecutor = resilientExecutor;
        this.fallbackContentLoader = fallbackContentLoader;
        this.ragSelector = ragSelector;
        this.recommendationEngine = recommendationEngine;
        this.promptBuilder = promptBuilder;
        this.draftValidator = draftValidator;
        this.sessionDraftCache = sessionDraftCache;
        this.safetyGuardService = safetyGuardService;
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public CreateDraftResponse createDraft(CreateDraftRequest request) {
        CreateDraftRequest req = request != null
                ? request
                : new CreateDraftRequest(null, PlaceCode.PLAYGROUND, null, null, null, null, null, null, null);

        Long resolvedSessionId = req.sessionId() != null ? req.sessionId() : syntheticSessionSeq.incrementAndGet();
        PlaceCode placeCode = req.placeCode();
        String npcName = resolveNpcName(req.npcName(), placeCode);
        ChildProfileContext profile = req.childProfile();

        TopicRecommendationEngine.TopicSelectionResult selection = recommendationEngine.decideForDraft(
                req.topic(),
                req.shouldAttemptTopicGeneration(),
                req.candidateTopics(),
                req.recentTopics(),
                placeCode,
                profile
        );

        TopicCandidate selectedTopic;
        List<RagDocumentInput> ragDocs;
        SessionDialogueDraft draft;
        boolean isFallback;
        long elapsedMs;

        if (!selection.generateNewTopic()) {
            selectedTopic = selection.selectedCandidate();
            ragDocs = ragSelector.selectTopDocuments(
                    req.ragDocuments(),
                    placeCode,
                    selectedTopic.targetSkill(),
                    selectedTopic.npcEmotion(),
                    3
            );
            String ragContext = ragSelector.formatForPrompt(ragDocs);

            if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
                long start = System.nanoTime();
                draft = buildMockDraft(placeCode, npcName, selectedTopic, profile);
                isFallback = false;
                elapsedMs = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
            } else {
                String systemPrompt = promptBuilder.buildDraftSystemPrompt();
                String userPrompt = promptBuilder.buildDraftUserPrompt(
                        placeCode, npcName, req.npcPersonality(), selectedTopic, profile, ragContext
                );
                EmotionType expectedEmotion = selectedTopic.npcEmotion();
                AiExecutionResult<SessionDialogueDraft> execResult = resilientExecutor.execute(
                        () -> callAndValidateDraft(systemPrompt, userPrompt, placeCode, expectedEmotion, profile.commLevel()),
                        Objects::nonNull,
                        () -> fallbackContentLoader.load(placeCode, req.dbDefaultContentJson(), profile.commLevel())
                );
                draft = execResult.data();
                isFallback = execResult.fallback();
                elapsedMs = execResult.elapsedMs();
                if (isFallback) {
                    selectedTopic = resolveFallbackTopic(placeCode, selectedTopic, req.candidateTopics(), draft, profile.commLevel());
                }
            }
        } else {
            TopicRecommendationEngine.GeneratedTopicSeed seed = selection.generationSeed();
            ragDocs = ragSelector.selectTopDocuments(
                    req.ragDocuments(),
                    placeCode,
                    seed.targetSkill(),
                    seed.targetEmotion(),
                    3
            );
            String ragContext = ragSelector.formatForPrompt(ragDocs);

            if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
                long start = System.nanoTime();
                selectedTopic = buildMockGeneratedTopic(placeCode, profile, seed);
                draft = buildMockDraft(placeCode, npcName, selectedTopic, profile);
                isFallback = false;
                elapsedMs = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
            } else {
                String systemPrompt = promptBuilder.buildTopicAndDraftSystemPrompt();
                String userPrompt = promptBuilder.buildTopicAndDraftUserPrompt(
                        placeCode, npcName, req.npcPersonality(), seed, req.recentTopics(), profile, ragContext
                );
                AiExecutionResult<DialogueDraftValidator.GeneratedDraftPayload> execResult = resilientExecutor.execute(
                        () -> callAndValidateTopicAndDraft(systemPrompt, userPrompt, placeCode, seed, profile.commLevel()),
                        Objects::nonNull,
                        () -> buildGeneratedFallbackPayload(
                                placeCode, req.candidateTopics(), req.dbDefaultContentJson(), profile.commLevel()
                        )
                );
                selectedTopic = execResult.data().generatedTopic();
                draft = execResult.data().draft();
                isFallback = execResult.fallback();
                elapsedMs = execResult.elapsedMs();
            }
        }

        sessionDraftCache.put(
                resolvedSessionId,
                placeCode,
                npcName,
                profile.commLevel(),
                selectedTopic,
                draft,
                isFallback,
                req.dbDefaultContentJson()
        );

        return new CreateDraftResponse(
                resolvedSessionId,
                selectedTopic.topicId(),
                selectedTopic.title(),
                selectedTopic.situation(),
                selectedTopic.npcEmotion(),
                selectedTopic.targetSkill(),
                draft.turns().get(0),
                isFallback,
                elapsedMs,
                ragDocs.size(),
                ChildLevelTimings.forCommLevel(profile.commLevel()),
                buildEpisodeSummary(selectedTopic, draft)
        );
    }

    private static String buildEpisodeSummary(TopicCandidate topic, SessionDialogueDraft draft) {
        String title = topic.title() != null ? topic.title().trim() : "사회성 연습";
        String firstLine = (draft != null && draft.turns() != null && !draft.turns().isEmpty())
                ? draft.turns().get(0).npcLine()
                : "";
        if (firstLine == null || firstLine.isBlank()) {
            return title;
        }
        String compactLine = firstLine.length() > 40 ? firstLine.substring(0, 40) + "..." : firstLine;
        return title + " - " + compactLine;
    }

    public RefineTurnResponse refineOnWrongOrUnknown(Long sessionId, RefineTurnRequest request) {
        RefineTurnRequest req = request != null
                ? request
                : new RefineTurnRequest(1, null, null, false, 1, null, null);

        SafetyCheckResult safety = checkInputsSafety(req.freeText(), req.selectedChoiceText());
        if (safety.blocked()) {
            return new RefineTurnResponse(
                    req.currentTurnNo(),
                    true,
                    safety.category(),
                    safety.stabilizingMessage(),
                    null,
                    false,
                    false
            );
        }

        PlaceCode fallbackPlace = req.placeCode() != null ? req.placeCode() : PlaceCode.PLAYGROUND;
        Optional<SessionDraftCache.CachedSessionDraft> cachedOpt = sessionDraftCache.get(sessionId);
        SessionDialogueDraft draft = cachedOpt
                .map(SessionDraftCache.CachedSessionDraft::draft)
                .orElseGet(() -> fallbackContentLoader.loadFromClasspath(fallbackPlace));

        int turnNo = Math.clamp(req.currentTurnNo(), 1, 3);
        DialogueTurn currentTurn = draft.turns().get(turnNo - 1);

        boolean highlightCorrectChoice = req.attemptNo() >= 2;
        String npcReaction = resolveWrongOrUnknownReaction(currentTurn, req);

        boolean refineTriggered = false;
        if (cachedOpt.isPresent() && turnNo < 4) {
            triggerAsyncNextTurnRefine(cachedOpt.get(), turnNo + 1, req);
            refineTriggered = true;
        }

        return new RefineTurnResponse(
                turnNo,
                false,
                null,
                null,
                npcReaction,
                highlightCorrectChoice,
                refineTriggered
        );
    }

    public NextTurnResponse nextTurn(Long sessionId, NextTurnRequest request) {
        NextTurnRequest req = request != null ? request : new NextTurnRequest(1, null, null, null);
        Optional<SessionDraftCache.CachedSessionDraft> cachedOpt = sessionDraftCache.get(sessionId);

        SessionDialogueDraft draft;
        boolean isFallback;
        int commLevel;
        if (cachedOpt.isPresent()) {
            draft = cachedOpt.get().draft();
            isFallback = cachedOpt.get().fallback();
            commLevel = cachedOpt.get().commLevel();
        } else {
            PlaceCode fallbackPlace = req.placeCode() != null ? req.placeCode() : PlaceCode.PLAYGROUND;
            draft = fallbackContentLoader.loadFromClasspath(fallbackPlace);
            isFallback = true;
            commLevel = 2;
        }

        int currentTurnNo = Math.clamp(req.currentTurnNo(), 1, 3);
        DialogueTurn completedTurn = draft.turns().get(currentTurnNo - 1);
        String praiseReaction = resolvePraiseReaction(completedTurn, req);

        int nextTurnNo = Math.min(4, currentTurnNo + 1);
        DialogueTurn refined = cachedOpt
                .map(c -> c.refinedTurns().get(nextTurnNo))
                .orElse(null);

        boolean refinedApplied = refined != null;
        DialogueTurn nextTurn = refinedApplied ? refined : draft.turns().get(nextTurnNo - 1);

        return new NextTurnResponse(
                currentTurnNo,
                praiseReaction,
                nextTurn,
                refinedApplied,
                isFallback,
                ChildLevelTimings.forCommLevel(commLevel).dialogueTransitionDelayMs()
        );
    }

    public void clearDraft(Long sessionId) {
        sessionDraftCache.evict(sessionId);
    }

    private static TopicCandidate resolveFallbackTopic(
            PlaceCode placeCode,
            TopicCandidate originalTopic,
            List<TopicCandidate> candidates,
            SessionDialogueDraft fallbackDraft,
            int commLevel
    ) {
        EmotionType fallbackEmotion = fallbackDraft.topicEmotion();
        if (originalTopic != null
                && Boolean.TRUE.equals(originalTopic.isDefault())
                && originalTopic.npcEmotion() == fallbackEmotion) {
            return originalTopic;
        }
        if (candidates != null) {
            Optional<TopicCandidate> matchedDefault = candidates.stream()
                    .filter(Objects::nonNull)
                    .filter(t -> t.placeCode() == placeCode
                            && Boolean.TRUE.equals(t.isDefault())
                            && t.npcEmotion() == fallbackEmotion)
                    .findFirst();
            if (matchedDefault.isPresent()) {
                return matchedDefault.get();
            }
        }
        TopicCandidate builtin = TopicRecommendationEngine.builtinDefault(placeCode);
        if (builtin.npcEmotion() == fallbackEmotion) {
            return new TopicCandidate(
                    builtin.topicId(),
                    placeCode,
                    builtin.title(),
                    fallbackEmotion,
                    builtin.situation(),
                    builtin.targetSkill(),
                    Math.clamp(commLevel, 1, 3),
                    true
            );
        }
        String placeLabel = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String alignedTitle = placeLabel + "에서 " + fallbackEmotion.koreanModifier() + " 순간";
        String firstLine = (fallbackDraft.turns() != null && !fallbackDraft.turns().isEmpty()
                && fallbackDraft.turns().get(0).npcLine() != null
                && !fallbackDraft.turns().get(0).npcLine().isBlank())
                ? fallbackDraft.turns().get(0).npcLine().trim()
                : alignedTitle;
        return new TopicCandidate(
                null,
                placeCode,
                alignedTitle,
                fallbackEmotion,
                firstLine,
                builtin.targetSkill(),
                Math.clamp(commLevel, 1, 3),
                true
        );
    }

    private DialogueDraftValidator.GeneratedDraftPayload callAndValidateTopicAndDraft(
            String systemPrompt,
            String userPrompt,
            PlaceCode placeCode,
            TopicRecommendationEngine.GeneratedTopicSeed seed,
            int commLevel
    ) {
        String raw = chatDialogueModel
                .chat(SystemMessage.from(systemPrompt), UserMessage.from(userPrompt))
                .aiMessage()
                .text();
        return draftValidator.parseAndValidateWithGeneratedTopic(
                        raw, placeCode, seed.targetEmotion(), seed.targetSkill(), commLevel
                )
                .orElseThrow(() -> new IllegalStateException("AI 주제+4턴 Draft JSON 검증 실패"));
    }

    private DialogueDraftValidator.GeneratedDraftPayload buildGeneratedFallbackPayload(
            PlaceCode placeCode,
            List<TopicCandidate> candidateTopics,
            String dbDefaultContentJson,
            int commLevel
    ) {
        SessionDialogueDraft fallbackDraft = fallbackContentLoader.load(placeCode, dbDefaultContentJson, commLevel);
        TopicCandidate matched = resolveFallbackTopic(placeCode, null, candidateTopics, fallbackDraft, commLevel);
        TopicCandidate topicWithoutId = new TopicCandidate(
                null,
                placeCode,
                matched.title(),
                fallbackDraft.topicEmotion(),
                matched.situation(),
                matched.targetSkill(),
                Math.clamp(commLevel, 1, 3),
                true
        );
        return new DialogueDraftValidator.GeneratedDraftPayload(topicWithoutId, fallbackDraft);
    }

    private static TopicCandidate buildMockGeneratedTopic(
            PlaceCode placeCode,
            ChildProfileContext profile,
            TopicRecommendationEngine.GeneratedTopicSeed seed
    ) {
        String placeLabel = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String interest = (profile.interests() != null && !profile.interests().isBlank())
                ? profile.interests().trim()
                : "놀이";
        String weatherLabel = (profile.weatherType() != null && !profile.weatherType().isBlank())
                ? profile.weatherType().trim()
                : "맑은";
        EmotionType emotion = seed.targetEmotion();
        String title = placeLabel + "에서 " + interest + " " + emotion.koreanModifier() + " 날";
        if (title.length() > 100) {
            title = title.substring(0, 100);
        }
        String situation = weatherLabel + " 날 " + placeLabel + "에서 " + interest
                + " 이야기를 나누다가 " + emotion.koreanModifier() + " 기분이 들었던 상황";
        return new TopicCandidate(
                null,
                placeCode,
                title,
                emotion,
                situation,
                seed.targetSkill(),
                seed.difficulty(),
                false
        );
    }

    private SessionDialogueDraft callAndValidateDraft(
            String systemPrompt,
            String userPrompt,
            PlaceCode placeCode,
            EmotionType emotion,
            int commLevel
    ) {
        String raw = chatDialogueModel
                .chat(SystemMessage.from(systemPrompt), UserMessage.from(userPrompt))
                .aiMessage()
                .text();
        return draftValidator.parseAndValidate(raw, placeCode, emotion, commLevel)
                .orElseThrow(() -> new IllegalStateException("AI 4턴 Draft JSON 검증 실패"));
    }

    private SafetyCheckResult checkInputsSafety(String freeText, String selectedChoiceText) {
        if (freeText != null && !freeText.isBlank()) {
            SafetyCheckResult freeResult = safetyGuardService.checkText(freeText);
            if (freeResult.blocked()) {
                return freeResult;
            }
        }
        if (selectedChoiceText != null && !selectedChoiceText.isBlank()) {
            SafetyCheckResult choiceResult = safetyGuardService.checkText(selectedChoiceText);
            if (choiceResult.blocked()) {
                return choiceResult;
            }
        }
        return SafetyCheckResult.safe();
    }

    private String resolveWrongOrUnknownReaction(DialogueTurn currentTurn, RefineTurnRequest req) {
        // 사용자 확정 규칙: '잘 모르겠어'는 1차부터 바로 힌트 제공
        if (req.isUnknown()) {
            return safeHint(currentTurn);
        }
        // 일반 오답: 1차는 선택한 오답의 npcReaction, 2차 이상은 hint
        if (req.attemptNo() <= 1) {
            Optional<DialogueChoice> matched = findMatchingChoice(
                    currentTurn, req.selectedChoiceIndex(), req.selectedChoiceText()
            );
            if (matched.isPresent() && matched.get().npcReaction() != null && !matched.get().npcReaction().isBlank()) {
                return matched.get().npcReaction();
            }
        }
        return safeHint(currentTurn);
    }

    private String resolvePraiseReaction(DialogueTurn completedTurn, NextTurnRequest req) {
        Optional<DialogueChoice> matched = findMatchingChoice(
                completedTurn, req.selectedChoiceIndex(), req.selectedChoiceText()
        );
        if (matched.isPresent() && Boolean.TRUE.equals(matched.get().isCorrect())) {
            return matched.get().npcReaction();
        }
        return completedTurn.choices().stream()
                .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                .map(DialogueChoice::npcReaction)
                .findFirst()
                .orElse("맞아! 정말 잘 찾았어!");
    }

    private static Optional<DialogueChoice> findMatchingChoice(
            DialogueTurn turn,
            Integer selectedIndex,
            String selectedText
    ) {
        if (turn == null || turn.choices() == null) {
            return Optional.empty();
        }
        if (selectedIndex != null) {
            Optional<DialogueChoice> byIndex = turn.choices().stream()
                    .filter(c -> c.index() == selectedIndex)
                    .findFirst();
            if (byIndex.isPresent()) {
                return byIndex;
            }
        }
        if (selectedText != null && !selectedText.isBlank()) {
            String normalized = selectedText.trim();
            return turn.choices().stream()
                    .filter(c -> c.text() != null && c.text().trim().equals(normalized))
                    .findFirst();
        }
        return Optional.empty();
    }

    private void triggerAsyncNextTurnRefine(
            SessionDraftCache.CachedSessionDraft cached,
            int nextTurnNo,
            RefineTurnRequest req
    ) {
        DialogueTurn baseNextTurn = cached.draft().turns().get(nextTurnNo - 1);
        CompletableFuture.runAsync(() -> {
            try {
                String refinedLine;
                if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
                    refinedLine = "천천히 잘 따라왔어! " + baseNextTurn.npcLine();
                } else {
                    String refinePrompt = promptBuilder.buildRefinePrompt(
                            cached.npcName(),
                            cached.commLevel(),
                            baseNextTurn,
                            req.selectedChoiceText() != null ? req.selectedChoiceText() : "",
                            req.isUnknown()
                    );
                    Future<String> future = AiResilientExecutor.submit(
                            aiAsyncExecutor, () -> fastRefineModel.chat(refinePrompt)
                    );
                    String raw;
                    try {
                        raw = future.get(REFINE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        future.cancel(true);
                        Thread.currentThread().interrupt();
                        return;
                    } catch (Exception ex) {
                        future.cancel(true);
                        throw ex;
                    }

                    if (!outputGuardrail.validateRawText(raw).isSuccess()) {
                        return;
                    }
                    String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(raw);
                    JsonNode node = jsonMapper.readTree(cleaned);
                    refinedLine = node.path("npcLine").asString("").trim();
                }

                int maxLineLength = DialogueDraftValidator.maxLineLengthForLevel(cached.commLevel());
                if (!refinedLine.isEmpty()
                        && refinedLine.length() <= maxLineLength
                        && DialogueDraftValidator.countSentences(refinedLine) <= DialogueDraftValidator.MAX_NPC_SENTENCES) {
                    DialogueTurn updatedTurn = new DialogueTurn(
                            baseNextTurn.turnNo(),
                            baseNextTurn.turnRole(),
                            refinedLine,
                            baseNextTurn.hint(),
                            baseNextTurn.choices()
                    );
                    sessionDraftCache.putRefinedTurn(cached.sessionId(), nextTurnNo, updatedTurn);
                }
            } catch (Exception ex) {
                log.debug("[DialogueRefine] 비동기 리파인 생략(원본 Draft 유지): sessionId={}, nextTurnNo={}, reason={}",
                        cached.sessionId(), nextTurnNo, ex.getClass().getSimpleName());
            }
        }, aiAsyncExecutor);
    }

    private static String safeHint(DialogueTurn turn) {
        return (turn.hint() != null && !turn.hint().isBlank())
                ? turn.hint()
                : "천천히 내 표정과 이야기를 다시 생각해 보자!";
    }

    private static String resolveNpcName(String npcName, PlaceCode placeCode) {
        if (npcName != null && !npcName.isBlank()) {
            return npcName.trim();
        }
        return placeCode == PlaceCode.BAKERY ? "지유" : "민수";
    }

    private SessionDialogueDraft buildMockDraft(
            PlaceCode placeCode,
            String npcName,
            TopicCandidate topic,
            ChildProfileContext profile
    ) {
        EmotionType emotion = topic.npcEmotion();
        String emotionWord = emotion.koreanAdjective();
        String emotionModifier = emotion.koreanModifier();
        String emotionState = switch (emotion) {
            case HAPPY -> "기뻐";
            case SAD -> "속상하고 슬퍼";
            case ANGRY -> "화가 났어";
            case SURPRISED -> "깜짝 놀랐어";
            case NEUTRAL -> "차분해";
        };
        String oppositeWord = emotion == EmotionType.HAPPY ? "슬퍼 보여" : "기뻐 보여";
        String oppositeEmoji = emotion == EmotionType.HAPPY ? "😢" : "😄";
        String correctEmoji = emotionEmoji(emotion);

        String turn1Line = profile.commLevel() == 1
                ? "나 지금 얼굴이 어때 보여?"
                : KoreanParticles.vocative(profile.nickname()) + ", 나 지금 기분이 어때 보여?";
        String turn1ChoiceCorrect = profile.commLevel() == 1 ? emotionWord : emotionWord + " 보여";
        String turn1Hint = "내 표정을 잘 봐! 나 지금 " + emotionState + "!";

        DialogueTurn turn1 = new DialogueTurn(1, TurnRole.EMOTION, turn1Line, turn1Hint, List.of(
                new DialogueChoice(1, turn1ChoiceCorrect, correctEmoji, true, false, ChoiceType.COOPERATIVE, null,
                        "맞아! 나 지금 정말 " + emotionState + "!"),
                new DialogueChoice(2, oppositeWord, oppositeEmoji, false, false, ChoiceType.DISTRACTOR, null,
                        "조금 다르게 보였구나! 내 표정을 한 번 더 봐줄래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        turn1Hint)
        ));

        DialogueTurn turn2 = new DialogueTurn(2, TurnRole.SITUATION,
                topic.title() + " 일로 이런 기분이 들었는데 왜 그럴까?",
                "'" + topic.title() + "' 이야기를 떠올려 봐!",
                List.of(
                        new DialogueChoice(1, topic.title() + " 때문이야", "✨", true, false, ChoiceType.COOPERATIVE, null,
                                "응! 그래서 이런 기분이 들었어."),
                        new DialogueChoice(2, "잠이 와서 그래", "😴", false, false, ChoiceType.DISTRACTOR, null,
                                "졸린 건 아니야~ 방금 내가 한 말을 떠올려 볼까?"),
                        new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                                "'" + topic.title() + "' 이야기를 떠올려 봐!")
                )
        );

        String reactionText = switch (emotion) {
            case HAPPY -> "정말 좋겠다, 축하해!";
            case SAD -> "많이 속상했겠다, 괜찮아.";
            case ANGRY -> "먼저 그래서 속상했겠다.";
            case SURPRISED -> "깜짝 놀랐구나, 괜찮아?";
            case NEUTRAL -> "잠깐 쉬면서 천천히 하자.";
        };
        DialogueTurn turn3 = new DialogueTurn(3, TurnRole.REACTION,
                "이럴 때 친구인 " + npcName + "에게 어떤 말을 해줄래?",
                "따뜻한 공감 말을 골라 보면 좋아!",
                List.of(
                        new DialogueChoice(1, reactionText, "💛", true, false, ChoiceType.COOPERATIVE, null,
                                "고마워! 네 말을 들으니 마음이 따뜻해졌어!"),
                        new DialogueChoice(2, "아무 말도 안 할래", "😶", false, false, ChoiceType.DISTRACTOR, null,
                                "조금 어색했구나. 친구 마음을 헤아리는 말을 골라보자!"),
                        new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                                "따뜻한 공감 말을 골라 보면 좋아!")
                )
        );

        DialogueTurn turn4 = new DialogueTurn(4, TurnRole.CLOSING,
                "이제 화면에서 얼굴을 보면서 같이 연습해 볼까?",
                null,
                List.of(
                        new DialogueChoice(1, "영상편지 보내기", "📹", null, false, ChoiceType.COOPERATIVE,
                                ClosingChoice.VIDEO_LETTER, "좋아! 화면에서 " + emotionModifier + " 표정으로 인사해 줘!"),
                        new DialogueChoice(2, "종료", "👋", null, false, ChoiceType.POLITE_REFUSAL,
                                ClosingChoice.QUIT, "오늘 함께 이야기해서 즐거웠어! 또 만나자!")
                )
        );

        return DialogueDraftValidator.shuffleDraftStandardChoices(
                new SessionDialogueDraft(placeCode, emotion, List.of(turn1, turn2, turn3, turn4), false)
        );
    }

    private static String emotionEmoji(EmotionType emotion) {
        return switch (emotion) {
            case HAPPY -> "😄";
            case SAD -> "😢";
            case ANGRY -> "😠";
            case SURPRISED -> "😲";
            case NEUTRAL -> "😌";
        };
    }
}
