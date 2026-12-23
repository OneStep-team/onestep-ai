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
import java.time.Duration;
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
    /** 2~4턴 백그라운드 생성 제한(재시도 포함). 아이가 1턴을 읽고 고르는 동안 진행된다. */
    private static final Duration CONTINUATION_TIMEOUT = Duration.ofSeconds(12);
    private static final int CONTINUATION_MAX_RETRIES = 2;
    /** 답이 너무 빨라 2턴이 아직 없을 때 기다리는 최대 시간(BE 읽기 제한 15초보다 짧게). */
    private static final Duration CONTINUATION_MAX_WAIT = Duration.ofSeconds(8);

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
        CompletableFuture<SessionDialogueDraft> fullDraft = null;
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
            String ragContext = ragSelector.formatForDialogue(ragDocs);

            if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
                long start = System.nanoTime();
                draft = buildMockDraft(placeCode, npcName, selectedTopic, profile);
                isFallback = false;
                elapsedMs = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
            } else {
                TopicCandidate givenTopic = selectedTopic;
                String systemPrompt = promptBuilder.buildOpeningSystemPrompt(profile.commLevel());
                String userPrompt = promptBuilder.buildOpeningUserPrompt(
                        placeCode, npcName, req.npcPersonality(), givenTopic, profile, ragContext
                );
                AiExecutionResult<DialogueDraftValidator.OpeningPayload> execResult = resilientExecutor.execute(
                        () -> callAndValidateOpening(systemPrompt, userPrompt, placeCode, givenTopic,
                                givenTopic.npcEmotion(), givenTopic.targetSkill(), profile.commLevel()),
                        Objects::nonNull,
                        () -> null
                );
                isFallback = execResult.fallback();
                elapsedMs = execResult.elapsedMs();
                if (isFallback) {
                    draft = fallbackContentLoader.load(placeCode, req.dbDefaultContentJson(), profile.commLevel());
                    selectedTopic = resolveFallbackTopic(placeCode, givenTopic, req.candidateTopics(), draft, profile.commLevel());
                } else {
                    draft = withTemplateContinuation(placeCode, npcName, execResult.data(), profile);
                    fullDraft = generateContinuationAsync(
                            placeCode, npcName, req.npcPersonality(), execResult.data(), profile, ragContext, draft);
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
            String ragContext = ragSelector.formatForDialogue(ragDocs);

            if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
                long start = System.nanoTime();
                selectedTopic = buildMockGeneratedTopic(placeCode, profile, seed);
                draft = buildMockDraft(placeCode, npcName, selectedTopic, profile);
                isFallback = false;
                elapsedMs = Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
            } else {
                String systemPrompt = promptBuilder.buildTopicAndOpeningSystemPrompt(profile.commLevel());
                String userPrompt = promptBuilder.buildTopicAndOpeningUserPrompt(
                        placeCode, npcName, req.npcPersonality(), seed, req.recentTopics(), profile, ragContext
                );
                AiExecutionResult<DialogueDraftValidator.OpeningPayload> execResult = resilientExecutor.execute(
                        () -> callAndValidateOpening(systemPrompt, userPrompt, placeCode, null,
                                seed.targetEmotion(), seed.targetSkill(), profile.commLevel()),
                        Objects::nonNull,
                        () -> null
                );
                isFallback = execResult.fallback();
                elapsedMs = execResult.elapsedMs();
                if (isFallback) {
                    draft = fallbackContentLoader.load(placeCode, req.dbDefaultContentJson(), profile.commLevel());
                    selectedTopic = withoutTopicId(
                            resolveFallbackTopic(placeCode, null, req.candidateTopics(), draft, profile.commLevel()),
                            placeCode, draft.topicEmotion(), profile.commLevel());
                } else {
                    selectedTopic = execResult.data().topic();
                    draft = withTemplateContinuation(placeCode, npcName, execResult.data(), profile);
                    fullDraft = generateContinuationAsync(
                            placeCode, npcName, req.npcPersonality(), execResult.data(), profile, ragContext, draft);
                }
            }
        }

        sessionDraftCache.put(
                resolvedSessionId,
                placeCode,
                npcName,
                profile.commLevel(),
                selectedTopic,
                draft,
                fullDraft != null ? fullDraft : CompletableFuture.completedFuture(draft),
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
                buildEpisodeSummary(selectedTopic, draft),
                List.copyOf(draft.turns().subList(1, draft.turns().size()))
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
        String singleLine = firstLine.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        String compactLine = singleLine.length() > 40 ? singleLine.substring(0, 40) + "..." : singleLine;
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
            draft = cachedOpt.get().awaitDraft(CONTINUATION_MAX_WAIT);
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

    private DialogueDraftValidator.OpeningPayload callAndValidateOpening(
            String systemPrompt,
            String userPrompt,
            PlaceCode placeCode,
            TopicCandidate givenTopic,
            EmotionType targetEmotion,
            String targetSkill,
            int commLevel
    ) {
        return draftValidator.parseOpening(
                        callDialogueModel(systemPrompt, userPrompt), placeCode, givenTopic, targetEmotion, targetSkill, commLevel
                )
                .orElseThrow(() -> new IllegalStateException("AI 1턴 JSON 검증 실패"));
    }

    /**
     * 1턴을 돌려준 뒤 2~4턴을 이어서 만든다. 끝내 실패하면 같은 주제의 예비 2~4턴(template)을 쓴다.
     */
    private CompletableFuture<SessionDialogueDraft> generateContinuationAsync(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            DialogueDraftValidator.OpeningPayload opening,
            ChildProfileContext profile,
            String ragContext,
            SessionDialogueDraft template
    ) {
        String systemPrompt = promptBuilder.buildContinuationSystemPrompt(profile.commLevel());
        String userPrompt = promptBuilder.buildContinuationUserPrompt(
                placeCode, npcName, npcPersonality, opening.topic(), opening.firstTurn(), profile, ragContext
        );
        return CompletableFuture.supplyAsync(() -> {
            AiExecutionResult<SessionDialogueDraft> result = resilientExecutor.execute(
                    () -> draftValidator.parseContinuation(
                                    callDialogueModel(systemPrompt, userPrompt),
                                    placeCode, opening.topic().npcEmotion(), opening.firstTurn(), profile.commLevel()
                            )
                            .orElseThrow(() -> new IllegalStateException("AI 2~4턴 JSON 검증 실패")),
                    Objects::nonNull,
                    () -> template,
                    CONTINUATION_TIMEOUT,
                    CONTINUATION_MAX_RETRIES
            );
            if (result.fallback()) {
                log.warn("[Dialogue] 2~4턴 생성 실패 -> 같은 주제의 예비 대사로 진행 (elapsedMs={})", result.elapsedMs());
            } else {
                log.info("[Dialogue] 2~4턴 생성 완료 (attempts={}, elapsedMs={})", result.attempts(), result.elapsedMs());
            }
            return result.data();
        }, aiAsyncExecutor);
    }

    private SessionDialogueDraft withTemplateContinuation(
            PlaceCode placeCode,
            String npcName,
            DialogueDraftValidator.OpeningPayload opening,
            ChildProfileContext profile
    ) {
        List<DialogueTurn> template = buildMockDraft(placeCode, npcName, opening.topic(), profile).turns();
        return new SessionDialogueDraft(
                placeCode,
                opening.topic().npcEmotion(),
                List.of(opening.firstTurn(), template.get(1), template.get(2), template.get(3)),
                false
        );
    }

    private String callDialogueModel(String systemPrompt, String userPrompt) {
        return chatDialogueModel
                .chat(SystemMessage.from(systemPrompt), UserMessage.from(userPrompt))
                .aiMessage()
                .text();
    }

    private static TopicCandidate withoutTopicId(
            TopicCandidate topic,
            PlaceCode placeCode,
            EmotionType emotion,
            int commLevel
    ) {
        return new TopicCandidate(
                null,
                placeCode,
                topic.title(),
                emotion,
                topic.situation(),
                topic.targetSkill(),
                Math.clamp(commLevel, 1, 3),
                true
        );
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
        CompletableFuture.runAsync(() -> {
            try {
                DialogueTurn baseNextTurn = cached.awaitDraft(CONTINUATION_MAX_WAIT).turns().get(nextTurnNo - 1);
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
                    if (!refinedLine.isEmpty() && !TurnContentRules.keepsMeaning(baseNextTurn.npcLine(), refinedLine)) {
                        log.debug("[DialogueRefine] 질문이나 사실이 달라져 원본 대사를 유지");
                        return;
                    }
                }

                int maxLineLength = DialogueDraftValidator.maxLineLengthForLevel(cached.commLevel());
                int maxSentences = DialogueDraftValidator.maxSentencesForLevel(cached.commLevel());
                if (!refinedLine.isEmpty()
                        && refinedLine.length() <= maxLineLength
                        && DialogueDraftValidator.countSentences(refinedLine) <= maxSentences) {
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
        int level = Math.clamp(profile.commLevel(), 1, 3);
        String vocative = KoreanParticles.vocative(profile.nickname());
        String emotionWord = emotion.koreanAdjective();
        String emotionModifier = emotion.koreanModifier();
        String emotionState = switch (emotion) {
            case HAPPY -> "정말 기쁘고 신나";
            case SAD -> "조금 속상하고 슬퍼";
            case ANGRY -> "속상해서 화가 났어";
            case SURPRISED -> "깜짝 놀랐어";
            case NEUTRAL -> "차분하고 편안해";
        };
        String oppositeWord = emotion == EmotionType.HAPPY ? "슬퍼 보여" : "기뻐 보여";
        String oppositeEmoji = emotion == EmotionType.HAPPY ? "😢" : "😄";
        String correctEmoji = emotionEmoji(emotion);

        String turn1Line = switch (level) {
            case 1 -> vocative + ", 나 여기 봐!\n지금 내 얼굴이 어때 보여?";
            case 3 -> vocative + ", 마침 잘 왔어! 아까 있었던 일 때문에 지금 기분이 확 바뀌었거든.\n내 표정이랑 눈빛을 보고 지금 내 기분이 어떨지 맞혀 볼래?";
            default -> vocative + ", 마침 잘 왔어! 아까 조금 특별한 일이 있었거든.\n지금 내 얼굴이 어때 보여?";
        };
        String turn1ChoiceCorrect = switch (level) {
            case 1 -> emotionWord + " 보여";
            case 3 -> "지금 정말 " + emotionWord + " 보여";
            default -> emotionWord + " 보여";
        };
        String turn1ChoiceWrong = level == 3
                ? (emotion == EmotionType.HAPPY ? "뭔가 많이 슬퍼 보여" : "지금 기분이 아주 좋아 보여")
                : oppositeWord;
        String turn1Hint = "내 눈이랑 입 모양을 천천히 봐 줘! 나 지금 " + emotionState + "!";

        DialogueTurn turn1 = new DialogueTurn(1, TurnRole.EMOTION, turn1Line, turn1Hint, List.of(
                new DialogueChoice(1, turn1ChoiceCorrect, correctEmoji, true, false, ChoiceType.COOPERATIVE, null,
                        "맞아! 내 표정을 잘 봐 줬구나. 나 지금 " + emotionState + "!"),
                new DialogueChoice(2, turn1ChoiceWrong, oppositeEmoji, false, false, ChoiceType.DISTRACTOR, null,
                        "조금 다르게 보였구나! 내 눈이랑 입 모양을 한 번 더 천천히 살펴볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        turn1Hint)
        ));

        String turn2Line = switch (level) {
            case 1 -> "맞아, 나 지금 " + emotionState + ".\n'" + topic.title() + "' 일이 있었거든. 내가 왜 이런 기분일까?";
            case 3 -> "맞아, 정말 잘 알아봐 줬어! 사실 오늘 '" + topic.title() + "' 일이 있어서 마음이 그랬거든.\n네가 생각하기에 내가 왜 이런 기분이 들었을 것 같아?";
            default -> "맞아, 잘 봐 줬네! 오늘 '" + topic.title() + "' 일이 있었거든.\n내가 왜 이런 기분이 들었을까?";
        };
        String turn2Ok = switch (level) {
            case 1 -> topic.title() + " 일 때문이야";
            case 3 -> "오늘 " + topic.title() + " 일이 있었기 때문이야";
            default -> topic.title() + " 일이 있어서";
        };
        String turn2No = level == 3 ? "아침에 늦게 일어나서 잠이 오기 때문이야" : "잠이 와서 그래";
        String turn2Hint = "방금 내가 들려준 '" + topic.title() + "' 이야기를 한 번 더 떠올려 볼까?";

        DialogueTurn turn2 = new DialogueTurn(2, TurnRole.SITUATION, turn2Line, turn2Hint, List.of(
                new DialogueChoice(1, turn2Ok, "✨", true, false, ChoiceType.COOPERATIVE, null,
                        "응, 맞아! 그래서 오늘 이런 기분이 들었어."),
                new DialogueChoice(2, turn2No, "😴", false, false, ChoiceType.DISTRACTOR, null,
                        "졸려서 그런 건 아니야! 방금 내가 어떤 일이 있었다고 했는지 다시 떠올려 볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        turn2Hint)
        ));

        String reactionText = switch (emotion) {
            case HAPPY -> level == 3 ? "정말 잘됐다, 나까지 기분이 좋아지는 걸!" : "정말 좋겠다, 축하해!";
            case SAD -> level == 3 ? "많이 속상했겠다, 내가 옆에 있어 줄게." : "많이 속상했겠다, 괜찮아.";
            case ANGRY -> level == 3 ? "그런 일이 있었다니 진짜 속상할 만해." : "그런 일이면 속상했겠다.";
            case SURPRISED -> level == 3 ? "우와, 정말 깜짝 놀랐겠다! 지금은 괜찮아?" : "깜짝 놀랐구나, 괜찮아?";
            case NEUTRAL -> level == 3 ? "그럼 잠깐 쉬면서 천천히 같이 해 보자." : "잠깐 쉬면서 천천히 하자.";
        };
        String turn3Line = switch (level) {
            case 1 -> "내 이야기를 잘 들어 줘서 고마워!\n이런 나한테 어떤 말을 해 줄래?";
            case 3 -> "내 마음을 이해해 줘서 고마워. 이럴 때 친구인 " + npcName + "에게 네가 건네고 싶은 말을 골라 줄래?";
            default -> "그래서 지금 기분이 이래. 친구인 " + npcName + "에게 뭐라고 말해 줄래?";
        };
        String turn3No = level == 3 ? "나는 관심이 없어서 그냥 집에 가 볼래" : "아무 말도 안 할래";
        String turn3Hint = "친구의 마음을 따뜻하게 안아 주는 공감 말을 골라 보면 좋아!";

        DialogueTurn turn3 = new DialogueTurn(3, TurnRole.REACTION, turn3Line, turn3Hint, List.of(
                new DialogueChoice(1, reactionText, "💛", true, false, ChoiceType.COOPERATIVE, null,
                        "고마워! 네가 그렇게 말해 주니까 마음이 훨씬 따뜻해졌어!"),
                new DialogueChoice(2, turn3No, "😶", false, false, ChoiceType.DISTRACTOR, null,
                        "그럼 조금 서운할 것 같아. 친구의 기분에 어울리는 말을 다시 골라 볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        turn3Hint)
        ));

        String closingLine = switch (level) {
            case 1 -> "같이 이야기해 줘서 고마워!\n이제 영상편지로 인사해 볼까?";
            case 3 -> "오늘 내 이야기를 끝까지 들어 주고 따뜻하게 말해 줘서 고마워!\n이제 영상편지로 얼굴을 보면서 방금 연습한 말을 같이 전해 볼까?";
            default -> "이야기 들어 줘서 정말 고마워!\n이제 영상편지로 얼굴 보면서 같이 말해 볼까?";
        };
        DialogueTurn turn4 = new DialogueTurn(4, TurnRole.CLOSING,
                closingLine,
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
