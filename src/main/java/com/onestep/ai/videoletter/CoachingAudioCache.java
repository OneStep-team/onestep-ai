package com.onestep.ai.videoletter;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.onestep.ai.common.model.ChildLevelTimings;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.KoreanParticles;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.dialogue.SessionDraftCache;
import com.onestep.ai.fallback.DialogueChoice;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.topic.TopicCandidate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 영상편지 0ms 음성 코칭 캐시.
 * 1) 전역 고정 캐시: 부위별 표정 보정 6종 + 칭찬 브릿지 2종 (서버 최초 1회 합성 후 영구 재사용)
 * 2) 세션 시나리오 캐시: SCR-SES-002 전환 예고 진입 시 앞선 대화 맥락에 맞춘 NPC 시작 인사·성공 축하 사전 합성 (말하기 힌트는 실제 2차 실패 시에만 지연 합성)
 */
@Component
public class CoachingAudioCache {

    public record ScenarioAudioBundle(
            String greetingText,
            FeedbackAudioClip greetingClip,
            String speechHintText,
            FeedbackAudioClip speechHintClip,
            String successText,
            FeedbackAudioClip successClip,
            String modelAnswerSpeech,
            String topicTitle,
            EmotionType targetEmotion,
            int commLevel,
            String npcName
    ) {
    }

    private static final Logger log = LoggerFactory.getLogger(CoachingAudioCache.class);
    private static final String EXPRESSION_OK_TEXT = "우와, 표정은 정말 멋지게 잘 지었어!";
    private static final String SPEECH_OK_TEXT = "말은 정말 다정하게 잘해 줬어!";

    private final TtsClient ttsClient;
    private final SessionDraftCache sessionDraftCache;
    private final Executor aiAsyncExecutor;

    // shortcut: MVP 단일 AI 서버(~30 동시 사용자) 기준 인메모리 TTS 캐시. 다중 인스턴스 확장 시 공유 스토리지(S3/Redis) 이관 필요.
    private final ConcurrentHashMap<String, CompletableFuture<FeedbackAudioClip>> globalInFlightCache =
            new ConcurrentHashMap<>();
    private final Cache<Long, ScenarioAudioBundle> scenarioCache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterAccess(Duration.ofMinutes(60))
            .build();

    public CoachingAudioCache(
            TtsClient ttsClient,
            SessionDraftCache sessionDraftCache,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.ttsClient = ttsClient;
        this.sessionDraftCache = sessionDraftCache;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    public FeedbackAudioClip getExpressionCoachingClip(ExpressionCue cue, boolean includeTts) {
        return getExpressionCoachingClip(cue, includeTts, null);
    }

    public FeedbackAudioClip getExpressionCoachingClip(ExpressionCue cue, boolean includeTts, String npcName) {
        ExpressionCue resolved = cue != null ? cue : ExpressionCue.RAISE_MOUTH_CORNERS;
        return getOrSynthesizeGlobal(
                "EXPRESSION_COACHING", "CUE_" + resolved.name(), resolved.koreanHint(), includeTts, npcName
        );
    }

    public FeedbackAudioClip getExpressionOkPrefix(boolean includeTts) {
        return getExpressionOkPrefix(includeTts, null);
    }

    public FeedbackAudioClip getExpressionOkPrefix(boolean includeTts, String npcName) {
        return getOrSynthesizeGlobal(
                "EXPRESSION_OK_PREFIX", "BRIDGE_EXPRESSION_OK", EXPRESSION_OK_TEXT, includeTts, npcName
        );
    }

    public FeedbackAudioClip getSpeechOkPrefix(boolean includeTts) {
        return getSpeechOkPrefix(includeTts, null);
    }

    public FeedbackAudioClip getSpeechOkPrefix(boolean includeTts, String npcName) {
        return getOrSynthesizeGlobal(
                "SPEECH_OK_PREFIX", "BRIDGE_SPEECH_OK", SPEECH_OK_TEXT, includeTts, npcName
        );
    }

    /**
     * F1326: 1차 실패(attemptNo=1) 시 모범 답안 원문을 직접 들려주지 않고 다시 시도하도록 돕는 전역 음성 코칭.
     */
    public FeedbackAudioClip getSpeechRetryNudgeClip(EmotionType emotion, boolean includeTts) {
        return getSpeechRetryNudgeClip(emotion, includeTts, null);
    }

    public FeedbackAudioClip getSpeechRetryNudgeClip(EmotionType emotion, boolean includeTts, String npcName) {
        EmotionType resolved = emotion != null ? emotion : EmotionType.HAPPY;
        return getOrSynthesizeGlobal(
                "SPEECH_RETRY_NUDGE",
                "RETRY_SPEECH_" + resolved.name(),
                speechRetryNudgeText(resolved),
                includeTts,
                npcName,
                resolved
        );
    }

    /**
     * F1329: NO_FACE / NO_RESPONSE 예외 안내 문구를 NPC 보이스별 전역 캐시로 합성해 반환한다.
     */
    public FeedbackAudioClip getExceptionGuideClip(
            String cacheKey,
            String kind,
            String text,
            boolean includeTts,
            String npcName
    ) {
        return getOrSynthesizeGlobal(kind, cacheKey, text, includeTts, npcName, EmotionType.NEUTRAL);
    }

    public static String speechRetryNudgeText(EmotionType emotion) {
        if (emotion == null) {
            return "지금은 차분하게 이야기하는 상황이야! 네 마음을 천천히 말해 볼까?";
        }
        return switch (emotion) {
            case HAPPY -> "지금은 기분 좋은 일이야! 친구와 함께 기뻐하는 말을 한 번 더 해 볼까?";
            case SAD -> "지금은 친구가 속상한 상황이야! 마음을 따뜻하게 다독이는 말을 해 볼까?";
            case ANGRY -> "지금은 친구가 속상하고 화가 난 상황이야! 친구 편이 되어 주는 말을 해 볼까?";
            case SURPRISED -> "지금은 깜짝 놀란 상황이야! 친구에게 놀랐겠다며 다정하게 말을 걸어 볼까?";
            case NEUTRAL -> "지금은 차분하게 이야기하는 상황이야! 네 마음을 천천히 말해 볼까?";
        };
    }

    public List<FeedbackAudioClip> getGlobalCoachingPack() {
        return getGlobalCoachingPack(null);
    }

    public List<FeedbackAudioClip> getGlobalCoachingPack(String npcName) {
        List<String> keys = new ArrayList<>(8);
        List<String> kinds = new ArrayList<>(8);
        List<String> texts = new ArrayList<>(8);
        List<CompletableFuture<FeedbackAudioClip>> futures = new ArrayList<>(8);
        for (ExpressionCue cue : ExpressionCue.values()) {
            if (cue == ExpressionCue.NONE) {
                continue;
            }
            String key = globalCacheKey("CUE_" + cue.name(), npcName);
            keys.add(key);
            kinds.add("EXPRESSION_COACHING");
            texts.add(cue.koreanHint());
            futures.add(startGlobalSynthesis("EXPRESSION_COACHING", key, cue.koreanHint(), npcName));
        }
        String exprOkKey = globalCacheKey("BRIDGE_EXPRESSION_OK", npcName);
        keys.add(exprOkKey);
        kinds.add("EXPRESSION_OK_PREFIX");
        texts.add(EXPRESSION_OK_TEXT);
        futures.add(startGlobalSynthesis("EXPRESSION_OK_PREFIX", exprOkKey, EXPRESSION_OK_TEXT, npcName));
        String speechOkKey = globalCacheKey("BRIDGE_SPEECH_OK", npcName);
        keys.add(speechOkKey);
        kinds.add("SPEECH_OK_PREFIX");
        texts.add(SPEECH_OK_TEXT);
        futures.add(startGlobalSynthesis("SPEECH_OK_PREFIX", speechOkKey, SPEECH_OK_TEXT, npcName));

        List<FeedbackAudioClip> clips = new ArrayList<>(futures.size());
        for (int i = 0; i < futures.size(); i++) {
            clips.add(awaitGlobalSynthesis(keys.get(i), kinds.get(i), texts.get(i), futures.get(i)));
        }
        return List.copyOf(clips);
    }

    public PrepareVideoLetterResponse prepareSession(Long sessionId, PrepareVideoLetterRequest req) {
        Optional<SessionDraftCache.CachedSessionDraft> draftOpt =
                sessionId != null ? sessionDraftCache.get(sessionId) : Optional.empty();
        boolean fromCache = draftOpt.isPresent();

        PlaceCode place = draftOpt.map(SessionDraftCache.CachedSessionDraft::placeCode)
                .orElse(req != null && req.placeCode() != null ? req.placeCode() : PlaceCode.PLAYGROUND);
        String npcName = (req != null && req.npcName() != null && !req.npcName().isBlank())
                ? req.npcName().trim()
                : draftOpt.map(SessionDraftCache.CachedSessionDraft::npcName)
                .orElse(place == PlaceCode.BAKERY ? "지유" : "민수");
        String childName = (req != null && req.childNickname() != null && !req.childNickname().isBlank())
                ? req.childNickname().trim()
                : "친구";
        int commLevel = draftOpt.map(SessionDraftCache.CachedSessionDraft::commLevel)
                .orElse(req != null && req.commLevel() != null ? Math.clamp(req.commLevel(), 1, 3) : 2);

        TopicCandidate topic = draftOpt.map(SessionDraftCache.CachedSessionDraft::selectedTopic).orElse(null);
        EmotionType emotion = topic != null
                ? topic.npcEmotion()
                : (req != null && req.targetEmotion() != null ? req.targetEmotion() : EmotionType.HAPPY);
        String topicTitle = topic != null && topic.title() != null
                ? topic.title()
                : (req != null && req.topicTitle() != null && !req.topicTitle().isBlank()
                ? req.topicTitle()
                : defaultTopicTitle(place, emotion));
        String topicSituation = topic != null && topic.situation() != null
                ? topic.situation()
                : (req != null && req.topicSituation() != null ? req.topicSituation() : topicTitle);

        String modelSpeech = resolveModelSpeech(draftOpt.orElse(null), req, emotion);

        String greetingText = buildGreetingText(childName, npcName, commLevel, emotion, topicTitle);
        String speechHintText = buildSpeechHintText(topicTitle, topicSituation, modelSpeech);
        String successText = buildSuccessText(childName, npcName, emotion, topicTitle);

        CompletableFuture<FeedbackAudioClip> greetingFuture = CompletableFuture.supplyAsync(
                () -> synthesizeClip("NPC_GREETING", greetingText, true, npcName, emotion), aiAsyncExecutor
        );
        CompletableFuture<FeedbackAudioClip> successFuture = CompletableFuture.supplyAsync(
                () -> synthesizeClip("SCENARIO_SUCCESS", successText, true, npcName, emotion), aiAsyncExecutor
        );

        // 인사·축하 음성만 준비하고(말하기 힌트는 실제 2차 실패 시에만 지연 합성), 축하 음성은 백그라운드 완료 시 캐시에 반영
        FeedbackAudioClip greetingClip = greetingFuture.join();
        FeedbackAudioClip pendingHint = new FeedbackAudioClip("SCENARIO_SPEECH_HINT", speechHintText, null, "audio/mpeg");
        FeedbackAudioClip pendingSuccess = new FeedbackAudioClip("SCENARIO_SUCCESS", successText, null, "audio/mpeg");

        ScenarioAudioBundle initialBundle = new ScenarioAudioBundle(
                greetingText,
                greetingClip,
                speechHintText,
                pendingHint,
                successText,
                pendingSuccess,
                modelSpeech,
                topicTitle,
                emotion,
                commLevel,
                npcName
        );
        if (sessionId != null) {
            scenarioCache.put(sessionId, initialBundle);
            successFuture.thenAccept(resolvedSuccess ->
                    scenarioCache.asMap().computeIfPresent(sessionId, (id, existing) ->
                            existing.successText().equals(successText)
                                    && (existing.successClip() == null || existing.successClip().audioBase64() == null)
                                    ? new ScenarioAudioBundle(
                                    existing.greetingText(),
                                    existing.greetingClip(),
                                    existing.speechHintText(),
                                    existing.speechHintClip(),
                                    existing.successText(),
                                    resolvedSuccess,
                                    existing.modelAnswerSpeech(),
                                    existing.topicTitle(),
                                    existing.targetEmotion(),
                                    existing.commLevel(),
                                    existing.npcName()
                            )
                                    : existing)
            );
        }

        return new PrepareVideoLetterResponse(
                sessionId,
                greetingText,
                greetingClip.audioBase64(),
                speechHintText,
                successText,
                "audio/mpeg",
                ChildLevelTimings.forCommLevel(commLevel),
                fromCache
        );
    }

    public Optional<ScenarioAudioBundle> getScenarioBundle(Long sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(scenarioCache.getIfPresent(sessionId));
    }

    public void clearSession(Long sessionId) {
        if (sessionId != null) {
            scenarioCache.invalidate(sessionId);
        }
    }

    public ScenarioAudioBundle getOrBuildFallbackBundle(Long sessionId, VideoLetterEvaluateRequest req) {
        Optional<ScenarioAudioBundle> existing = getScenarioBundle(sessionId);
        if (existing.isPresent()) {
            return existing.get();
        }

        EmotionType emotion = req.targetEmotion();
        String npcName = (req.npcName() == null || req.npcName().isBlank())
                ? (req.placeCode() == PlaceCode.BAKERY ? "지유" : "민수")
                : req.npcName().trim();
        String topicTitle = (req.topicTitle() != null && !req.topicTitle().isBlank())
                ? req.topicTitle()
                : defaultTopicTitle(req.placeCode(), emotion);
        String situation = req.topicSituation() != null ? req.topicSituation() : topicTitle;
        String modelSpeech = defaultModelSpeech(emotion);

        String greetingText = buildGreetingText("친구", npcName, req.commLevel(), emotion, topicTitle);
        String speechHintText = buildSpeechHintText(topicTitle, situation, modelSpeech);
        String successText = buildSuccessText("친구", npcName, emotion, topicTitle);

        return new ScenarioAudioBundle(
                greetingText,
                new FeedbackAudioClip("NPC_GREETING", greetingText, null, "audio/mpeg"),
                speechHintText,
                new FeedbackAudioClip("SCENARIO_SPEECH_HINT", speechHintText, null, "audio/mpeg"),
                successText,
                new FeedbackAudioClip("SCENARIO_SUCCESS", successText, null, "audio/mpeg"),
                modelSpeech,
                topicTitle,
                emotion,
                req.commLevel(),
                npcName
        );
    }

    public FeedbackAudioClip getOrSynthesizeSpeechHint(
            Long sessionId,
            ScenarioAudioBundle scenario,
            boolean includeTts
    ) {
        FeedbackAudioClip current = scenario.speechHintClip();
        if (!includeTts || (current != null && current.audioBase64() != null)) {
            return current;
        }
        FeedbackAudioClip synthesized;
        try {
            synthesized = synthesizeClip(
                    "SCENARIO_SPEECH_HINT", scenario.speechHintText(), true, scenario.npcName(), scenario.targetEmotion()
            );
        } catch (RuntimeException ex) {
            log.warn("[CoachingAudioCache] 말하기 힌트 TTS 합성 실패 -> 텍스트 전용 반환 (sessionId={}, reason={})",
                    sessionId, ex.getMessage());
            return new FeedbackAudioClip("SCENARIO_SPEECH_HINT", scenario.speechHintText(), null, "audio/mpeg");
        }
        if (sessionId != null && synthesized.audioBase64() != null) {
            scenarioCache.asMap().computeIfPresent(sessionId, (id, existing) -> new ScenarioAudioBundle(
                    existing.greetingText(),
                    existing.greetingClip(),
                    existing.speechHintText(),
                    synthesized,
                    existing.successText(),
                    existing.successClip(),
                    existing.modelAnswerSpeech(),
                    existing.topicTitle(),
                    existing.targetEmotion(),
                    existing.commLevel(),
                    existing.npcName()
            ));
        }
        return synthesized;
    }

    public FeedbackAudioClip synthesizeClip(String kind, String text, boolean includeTts) {
        return synthesizeClip(kind, text, includeTts, null);
    }

    public FeedbackAudioClip synthesizeClip(String kind, String text, boolean includeTts, String npcName) {
        return synthesizeClip(kind, text, includeTts, npcName, null);
    }

    public FeedbackAudioClip synthesizeClip(
            String kind, String text, boolean includeTts, String npcName, EmotionType emotion
    ) {
        if (!includeTts) {
            return new FeedbackAudioClip(kind, text, null, "audio/mpeg");
        }
        String base64 = ttsClient.synthesizeFriendlyFeedback(text, npcName, emotion)
                .map(bytes -> Base64.getEncoder().encodeToString(bytes))
                .orElse(null);
        return new FeedbackAudioClip(kind, text, base64, "audio/mpeg");
    }

    private String globalCacheKey(String key, String npcName) {
        return ttsClient.voiceKeyFor(npcName) + ":" + key;
    }

    private FeedbackAudioClip getOrSynthesizeGlobal(
            String kind, String rawKey, String text, boolean includeTts, String npcName
    ) {
        return getOrSynthesizeGlobal(kind, rawKey, text, includeTts, npcName, null);
    }

    private FeedbackAudioClip getOrSynthesizeGlobal(
            String kind, String rawKey, String text, boolean includeTts, String npcName, EmotionType emotion
    ) {
        String key = globalCacheKey(rawKey, npcName);
        if (!includeTts) {
            CompletableFuture<FeedbackAudioClip> existing = globalInFlightCache.get(key);
            if (existing != null && existing.isDone() && !existing.isCompletedExceptionally()) {
                FeedbackAudioClip done = existing.join();
                if (done != null) {
                    return done;
                }
            }
            return new FeedbackAudioClip(kind, text, null, "audio/mpeg");
        }
        CompletableFuture<FeedbackAudioClip> future = startGlobalSynthesis(kind, key, text, npcName, emotion);
        return awaitGlobalSynthesis(key, kind, text, future);
    }

    private CompletableFuture<FeedbackAudioClip> startGlobalSynthesis(
            String kind, String cacheKey, String text, String npcName
    ) {
        return startGlobalSynthesis(kind, cacheKey, text, npcName, null);
    }

    private CompletableFuture<FeedbackAudioClip> startGlobalSynthesis(
            String kind, String cacheKey, String text, String npcName, EmotionType emotion
    ) {
        return globalInFlightCache.computeIfAbsent(cacheKey, ignored ->
                CompletableFuture.supplyAsync(() -> synthesizeClip(kind, text, true, npcName, emotion), aiAsyncExecutor)
        );
    }

    private FeedbackAudioClip awaitGlobalSynthesis(
            String key,
            String kind,
            String text,
            CompletableFuture<FeedbackAudioClip> future
    ) {
        try {
            FeedbackAudioClip clip = future.join();
            if (clip.audioBase64() == null) {
                globalInFlightCache.remove(key, future);
            }
            return clip;
        } catch (RuntimeException ex) {
            globalInFlightCache.remove(key, future);
            log.warn("[CoachingAudioCache] 전역 TTS 합성 실패 -> 캐시 해제 및 텍스트 전용 반환 (key={}, reason={})",
                    key, ex.getMessage());
            return new FeedbackAudioClip(kind, text, null, "audio/mpeg");
        }
    }

    private static String resolveModelSpeech(
            SessionDraftCache.CachedSessionDraft cached,
            PrepareVideoLetterRequest req,
            EmotionType emotion
    ) {
        if (req != null && req.modelAnswerSpeech() != null && !req.modelAnswerSpeech().isBlank()) {
            return req.modelAnswerSpeech().trim();
        }
        if (cached != null && cached.draft() != null && cached.draft().turns().size() >= 3) {
            DialogueTurn turn3 = cached.draft().turns().get(2);
            Optional<String> turn3Answer = turn3.choices().stream()
                    .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                    .map(DialogueChoice::text)
                    .findFirst();
            if (turn3Answer.isPresent()) {
                return turn3Answer.get();
            }
        }
        return defaultModelSpeech(emotion);
    }

    private static String buildGreetingText(
            String childName,
            String npcName,
            int commLevel,
            EmotionType emotion,
            String topicTitle
    ) {
        String emotionAction = switch (emotion) {
            case HAPPY -> "웃으면서";
            case SAD -> "따뜻한 표정으로";
            case ANGRY -> "속상한 마음을 담아서";
            case SURPRISED -> "깜짝 놀란 표정으로";
            case NEUTRAL -> "편안한 표정으로";
        };
        String childVocative = KoreanParticles.vocative(childName);
        String npcCopula = KoreanParticles.copula(npcName);
        if (commLevel == 1) {
            return childVocative + ", 안녕! 나는 " + npcCopula + ". " + emotionAction + " 한 마디 말해 줘!";
        }
        if (commLevel == 3) {
            return childVocative + ", 나 " + npcCopula + "! 아까 '" + topicTitle + "' 이야기 기억나지? 내 표정을 보고 "
                    + emotionAction + " 네 생각을 말해 줄래?";
        }
        return childVocative + ", 나 " + npcCopula + "! 아까 '" + topicTitle + "' 이야기처럼 나처럼 "
                + emotionAction + " 한 마디 해 줄래?";
    }

    private static String buildSpeechHintText(String topicTitle, String situation, String modelSpeech) {
        String context = (situation != null && !situation.isBlank() && situation.length() <= 35)
                ? situation
                : "'" + topicTitle + "' 상황";
        return context + "이니까, '" + modelSpeech + "'처럼 다정하게 말해 볼까?";
    }

    private static String buildSuccessText(String childName, String npcName, EmotionType emotion, String topicTitle) {
        String childVocative = KoreanParticles.vocative(childName);
        return switch (emotion) {
            case HAPPY -> "와, " + childVocative + "! 활짝 웃으면서 기쁜 마음 전해 줘서 " + npcName + "도 정말 행복해!";
            case SAD -> childVocative + ", 따뜻한 표정으로 '" + topicTitle + "' 위로해 줘서 정말 고마워!";
            case ANGRY -> childVocative + ", 내 속상한 마음을 꼭 짚어서 편들어 주니까 마음이 풀렸어! 고마워!";
            case SURPRISED -> "우와, " + childVocative + "! 놀란 표정도 말도 진짜 딱 맞았어! 고마워!";
            case NEUTRAL -> childVocative + ", 차분하고 친절하게 말해 줘서 정말 고마워! 또 만나자!";
        };
    }

    private static String defaultTopicTitle(PlaceCode place, EmotionType emotion) {
        if (place == PlaceCode.BAKERY && emotion == EmotionType.HAPPY) {
            return "생일 케이크 사는 날";
        }
        return switch (emotion) {
            case HAPPY -> "기쁜 마음 나누기";
            case SAD -> "속상한 친구 위로하기";
            case ANGRY -> "차례 지키고 마음 말하기";
            case SURPRISED -> "깜짝 놀란 친구 살피기";
            case NEUTRAL -> "차분하게 인사하고 기다리기";
        };
    }

    public static String defaultModelSpeech(EmotionType emotion) {
        if (emotion == null) {
            return "네 마음 잘 알겠어, 같이 이야기하자!";
        }
        return switch (emotion) {
            case HAPPY -> "생일 축하해! 나도 정말 기뻐!";
            case SAD -> "많이 속상했겠다. 내가 옆에 있어 줄게.";
            case ANGRY -> "먼저 줄 서 있었는데 정말 속상했겠다.";
            case SURPRISED -> "우와, 정말 깜짝 놀랐겠다! 괜찮아?";
            case NEUTRAL -> "잠깐 쉬면서 천천히 같이 하자.";
        };
    }
}
