package com.onestep.ai.videoletter;

import com.onestep.ai.client.AiExecutionResult;
import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.safety.SafetyCheckResult;
import com.onestep.ai.safety.SafetyGuardService;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * 영상편지 통합 판정 서비스 (방식 ① + 0ms 캐시 음성 코칭 + 2계층 하이브리드 발화 판정 + 오답 이력 누적).
 */
@Service
public class VideoLetterService {

    private static final Logger log = LoggerFactory.getLogger(VideoLetterService.class);
    private static final Map<EmotionType, List<String>> EMPATHY_KEYWORDS = Map.of(
            EmotionType.HAPPY, List.of("축하", "기뻐", "기쁘", "좋겠", "잘됐", "멋지", "행복", "신나", "재밌", "즐거", "맛있", "반가", "다행"),
            EmotionType.SAD, List.of("속상", "힘내", "위로", "슬퍼", "슬프", "아쉽", "안아", "울지", "도와줄", "도와주", "걱정", "토닥", "괜찮아"),
            EmotionType.ANGRY, List.of("속상", "화났", "화나", "억울", "사과해", "사과하", "괜찮아", "힘내", "네편", "니편", "도와줄"),
            EmotionType.SURPRISED, List.of("놀랐", "놀라", "깜짝", "신기", "다쳤", "다치", "조심해", "조심하", "괜찮아"),
            EmotionType.NEUTRAL, List.of("천천히", "잠깐쉬", "쉬었다", "쉬자", "기다릴", "기다려", "다음에같이", "물마시")
    );
    private static final List<String> NEGATION_OR_REFUSAL_SPACED = List.of("안 ", "못 ");
    private static final List<String> NEGATION_OR_REFUSAL_COMPACT = List.of(
            "싫어", "싫다", "별로", "모르겠", "몰라", "안해", "안할", "안돼", "안되",
            "그만할", "재미없", "재밌지않", "기쁘지않", "좋지않"
    );
    /** 공감 낱말이 들어 있어도 무시하거나 탓하는 말. 낱말만 보고 통과시키지 않고 문맥 판정으로 넘긴다. */
    private static final Pattern DISMISSIVE_OR_BLAMING = Pattern.compile(
            "상관없|나는?괜찮|난괜찮|말든|어쩌라|관심없|신경안|신경쓰지|귀찮|바보|멍청|저리가|웃기|네잘못|니잘못|너잘못|너때문|니탓|네탓"
                    + "|(네가|니가|너가|너는|넌).{0,8}(했잖|새치기|잘못|때문|그랬|사과)"
    );
    private static final Set<String> GUIDED_STOP_WORDS = Set.of(
            "나도", "내가", "정말", "많이", "잠깐", "같이", "오늘", "우리", "진짜", "너무", "아주", "그냥", "여기", "저기"
    );

    /** 받아쓰기부터 음성까지 한 번의 판정에 쓰는 전체 시간. 테스트에서만 줄인다. */
    Duration responseBudget = Duration.ofSeconds(25);

    private final GmsAiProperties properties;
    private final ChatModel evalModel;
    private final AiResilientExecutor resilientExecutor;
    private final WhisperSttClient whisperSttClient;
    private final CoachingAudioCache coachingAudioCache;
    private final VideoLetterSessionTracker sessionTracker;
    private final SafetyGuardService safetyGuardService;
    private final VideoLetterPromptBuilder promptBuilder;
    private final VideoLetterResponseParser responseParser;
    private final Executor aiAsyncExecutor;

    public VideoLetterService(
            GmsAiProperties properties,
            @Qualifier("evalModel") ChatModel evalModel,
            AiResilientExecutor resilientExecutor,
            WhisperSttClient whisperSttClient,
            CoachingAudioCache coachingAudioCache,
            VideoLetterSessionTracker sessionTracker,
            SafetyGuardService safetyGuardService,
            VideoLetterPromptBuilder promptBuilder,
            VideoLetterResponseParser responseParser,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor
    ) {
        this.properties = properties;
        this.evalModel = evalModel;
        this.resilientExecutor = resilientExecutor;
        this.whisperSttClient = whisperSttClient;
        this.coachingAudioCache = coachingAudioCache;
        this.sessionTracker = sessionTracker;
        this.safetyGuardService = safetyGuardService;
        this.promptBuilder = promptBuilder;
        this.responseParser = responseParser;
        this.aiAsyncExecutor = aiAsyncExecutor;
    }

    public VideoLetterEvaluateResponse evaluate(VideoLetterEvaluateRequest request, byte[] uploadedAudioBytes) {
        return evaluate(request, uploadedAudioBytes, null, null);
    }

    public VideoLetterEvaluateResponse evaluate(
            VideoLetterEvaluateRequest request,
            byte[] uploadedAudioBytes,
            String uploadedFilename,
            String uploadedMimeType
    ) {
        long startNanos = System.nanoTime();
        VideoLetterEvaluateRequest req = request != null
                ? request
                : new VideoLetterEvaluateRequest(
                null, 1, false, null, null, 2, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, true
        );

        CoachingAudioCache.ScenarioAudioBundle scenario =
                coachingAudioCache.getOrBuildFallbackBundle(req.sessionId(), req);
        String topicTitle = scenario.topicTitle();
        Double clampedConfidence = clampConfidence(req.confidence());
        Double clampedPeakConfidence = clampConfidence(req.peakConfidence() != null ? req.peakConfidence() : req.confidence());
        Double clampedTargetMatchRatio = clampPercent(req.targetMatchRatio());
        Double clampedEyeContact = clampPercent(req.eyeContactRatio());
        Double clampedFacePresence = clampPercent(req.facePresenceRatio());

        // 1) NO_FACE / NO_RESPONSE 예외 선처리 (F1329) — ERD v5 규약에 맞춰 미판정 항목은 null 유지
        if (req.exceptionType() == ExceptionType.NO_FACE) {
            return buildAndRecordExceptionResponse(
                    req, topicTitle, scenario.modelAnswerSpeech(),
                    clampedConfidence, clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, clampedFacePresence,
                    ExceptionType.NO_FACE, VideoLetterFailureReason.NO_FACE, null,
                    "얼굴이 화면에 잘 안 보여! 화면 가운데로 조금만 와서 다시 해 볼까?",
                    ExpressionCue.FACE_NOT_VISIBLE.koreanHint(),
                    "EXCEPTION_NO_FACE",
                    "EXCEPTION_NO_FACE",
                    startNanos
            );
        }
        if (req.exceptionType() == ExceptionType.NO_RESPONSE) {
            Boolean noRespExprOk = (req.detectedEmotion() != null || req.isExpressionOk() != null)
                    ? resolveExpressionOk(req)
                    : null;
            boolean lowVol = Boolean.TRUE.equals(req.lowVolumeDetected());
            String noRespMsg = lowVol
                    ? "목소리가 조금 작아서 잘 안 들렸어. 조금만 더 크게 말해 줄래?"
                    : "아직 목소리가 들리지 않았어. 편하게 한 문장만 말해 줄래?";
            return buildAndRecordExceptionResponse(
                    req, topicTitle, scenario.modelAnswerSpeech(),
                    clampedConfidence, clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, clampedFacePresence,
                    ExceptionType.NO_RESPONSE, VideoLetterFailureReason.NO_RESPONSE,
                    noRespExprOk,
                    noRespMsg,
                    null,
                    lowVol ? "EXCEPTION_NO_RESPONSE_LOW_VOLUME" : "EXCEPTION_NO_RESPONSE_SILENT",
                    "EXCEPTION_NO_RESPONSE",
                    startNanos
            );
        }

        // 2) 음성 텍스트 확보 (직접 텍스트 우선, 없으면 whisper-1 인메모리 STT)
        WhisperSttClient.SttResult sttResult = resolveSpeechText(
                req, uploadedAudioBytes, uploadedFilename, uploadedMimeType
        );
        if (sttResult.failed()) {
            throw new WhisperSttException("음성 인식(STT) 호출 실패: " + sttResult.errorReason());
        }
        String speechText = sttResult.text();
        if (speechText.isBlank()) {
            Boolean emptySpeechExprOk = (req.detectedEmotion() != null || req.isExpressionOk() != null)
                    ? resolveExpressionOk(req)
                    : null;
            boolean lowVol = Boolean.TRUE.equals(req.lowVolumeDetected());
            String emptyMsg = lowVol
                    ? "목소리가 조금 작아서 잘 안 들렸어. 조금만 더 크게 말해 줄래?"
                    : "목소리가 작아서 잘 안 들렸어. 조금 더 가까이에서 말해 줄래?";
            return buildAndRecordExceptionResponse(
                    req, topicTitle, scenario.modelAnswerSpeech(),
                    clampedConfidence, clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, clampedFacePresence,
                    ExceptionType.NO_RESPONSE, VideoLetterFailureReason.NO_RESPONSE,
                    emptySpeechExprOk,
                    emptyMsg,
                    null,
                    lowVol ? "EXCEPTION_NO_RESPONSE_LOW_VOLUME" : "EXCEPTION_NO_RESPONSE_STT_BLANK",
                    "EXCEPTION_NO_RESPONSE",
                    startNanos
            );
        }

        int wordCount = countWords(speechText);

        // 3) 위험 발화 사전 차단 (F1330) — 차단 시 LLM/TTS 미호출
        SafetyCheckResult safety = safetyGuardService.checkText(speechText);
        if (safety.blocked()) {
            boolean exprOk = resolveExpressionOk(req);
            VideoLetterAttemptRecord blockedRecord = new VideoLetterAttemptRecord(
                    req.attemptNo(), req.isGuided(), topicTitle, req.targetEmotion(), req.detectedEmotion(),
                    clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, speechText,
                    exprOk, false, false, VideoLetterFailureReason.SAFETY_BLOCKED, null, true,
                    exprOk ? ExpressionCue.NONE : req.expressionCue(),
                    req.speechStartLatencyMs(), req.speechDurationMs(), req.targetMatchedDurationMs(),
                    clampedFacePresence, req.lowVolumeDetected(), wordCount
            );
            VideoLetterSessionTracker.SessionAttemptSummary summary =
                    sessionTracker.recordAttempt(req.sessionId(), blockedRecord);

            return new VideoLetterEvaluateResponse(
                    req.attemptNo(), req.isGuided(), req.targetEmotion(), req.detectedEmotion(),
                    clampedConfidence, clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact,
                    speechText, exprOk, false, false,
                    VideoLetterFailureReason.SAFETY_BLOCKED, null, true, safety.category(),
                    safety.stabilizingMessage(), safety.stabilizingMessage(), null,
                    null, null, List.of(), false, false, null, null, "SAFETY",
                    summary.totalWrongCount(), summary.expressionWrongCount(), summary.speechWrongCount(),
                    summary.attemptLogs(), false, elapsedMs(startNanos)
            );
        }

        // 4) 표정 판정 + 2계층 하이브리드 공감 발화 판정
        boolean expressionOk = resolveExpressionOk(req);
        ExpressionCue cue = expressionOk
                ? ExpressionCue.NONE
                : (req.expressionCue() != null && req.expressionCue() != ExpressionCue.NONE
                ? req.expressionCue()
                : ExpressionCue.defaultForEmotion(req.targetEmotion()));

        Optional<Boolean> ruleSpeechOk = evaluateRuleBasedSpeech(
                req.targetEmotion(), speechText, scenario.modelAnswerSpeech(), req.isGuided()
        );

        boolean speechOk;
        String npcReaction;
        String evalTier;
        long evalElapsedMs = 0L;

        boolean revealModelAnswer = req.attemptNo() >= 2;
        if (ruleSpeechOk.isPresent()) {
            speechOk = ruleSpeechOk.get();
            evalTier = "RULE";
            npcReaction = buildReactionText(expressionOk, speechOk, scenario, cue, revealModelAnswer);
        } else if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            // Mock 모드에서는 명확한 공감 키워드가 없는 엉뚱한 발화를 false로 판별하여 표정O+음성X 테스트 가능
            speechOk = false;
            evalTier = "RULE";
            npcReaction = buildReactionText(expressionOk, false, scenario, cue, revealModelAnswer);
        } else {
            String systemPrompt = promptBuilder.buildSystemPrompt();
            String userPrompt = promptBuilder.buildUserPrompt(req, expressionOk, speechText);
            AiExecutionResult<VideoLetterResponseParser.ParsedEval> execResult = resilientExecutor.execute(
                    () -> callAndParse(systemPrompt, userPrompt),
                    Objects::nonNull,
                    () -> null
            );
            // 판정을 못 한 것이지 아이가 틀린 것이 아니므로, 시도로 기록하지 않고 다시 말하게 한다.
            if (execResult.fallback()) {
                throw new VideoLetterEvaluationException("영상편지 발화 판정 실패: " + execResult.fallbackReason());
            }
            speechOk = execResult.data().isSpeechOk();
            npcReaction = execResult.data().npcReaction();
            evalTier = "LLM";
            evalElapsedMs = execResult.elapsedMs();
        }

        boolean isSuccess = expressionOk && speechOk;
        VideoLetterFailureReason failureReason = resolveFailureReason(expressionOk, speechOk);
        boolean showModelAnswer = !isSuccess && req.attemptNo() == 2;
        String coachingText = expressionOk ? null : cue.koreanHint();
        String modelExprGuide = showModelAnswer
                ? ExpressionCue.defaultForEmotion(req.targetEmotion()).koreanHint()
                : null;
        String modelSpeech = showModelAnswer ? scenario.modelAnswerSpeech() : null;

        // 5) 표정 x 음성 4가지 결과별 0ms 캐시 음성 코칭 조립
        List<FeedbackAudioClip> feedbackAudios = withinResponseBudget(startNanos, includeTts -> buildFeedbackAudios(
                req.sessionId(), isSuccess, expressionOk, speechOk, cue, scenario, includeTts, revealModelAnswer
        ), Boolean.TRUE.equals(req.includeTtsAudio()));
        String primaryAudioBase64 = feedbackAudios.stream()
                .map(FeedbackAudioClip::audioBase64)
                .filter(b -> b != null && !b.isBlank())
                .findFirst()
                .orElse(null);

        // 6) 상세 오답·수행 이력 누적 기록
        VideoLetterAttemptRecord attemptRecord = new VideoLetterAttemptRecord(
                req.attemptNo(), req.isGuided(), topicTitle, req.targetEmotion(), req.detectedEmotion(),
                clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, speechText,
                expressionOk, speechOk, isSuccess, failureReason, null, false,
                cue, req.speechStartLatencyMs(), req.speechDurationMs(), req.targetMatchedDurationMs(),
                clampedFacePresence, req.lowVolumeDetected(), wordCount
        );
        VideoLetterSessionTracker.SessionAttemptSummary summary =
                sessionTracker.recordAttempt(req.sessionId(), attemptRecord);

        log.info("[VideoLetter] 판정 완료: sessionId={}, attemptNo={}, target={}, detected={}, peakConf={}, exprOk={}, speechOk={}, success={}, reason={}, tier={}",
                req.sessionId(), req.attemptNo(), req.targetEmotion(), req.detectedEmotion(),
                clampedPeakConfidence, expressionOk, speechOk, isSuccess, failureReason, evalTier);

        return new VideoLetterEvaluateResponse(
                req.attemptNo(),
                req.isGuided(),
                req.targetEmotion(),
                req.detectedEmotion(),
                clampedConfidence,
                clampedPeakConfidence,
                clampedTargetMatchRatio,
                clampedEyeContact,
                speechText,
                expressionOk,
                speechOk,
                isSuccess,
                failureReason,
                null,
                false,
                null,
                null,
                npcReaction,
                coachingText,
                primaryAudioBase64,
                primaryAudioBase64 != null ? "audio/mpeg" : null,
                feedbackAudios,
                isSuccess,
                showModelAnswer,
                modelExprGuide,
                modelSpeech,
                evalTier,
                summary.totalWrongCount(),
                summary.expressionWrongCount(),
                summary.speechWrongCount(),
                summary.attemptLogs(),
                false,
                Math.max(evalElapsedMs, elapsedMs(startNanos))
        );
    }

    /** 백엔드 대기 시간(30초) 안에 답하도록, 남은 시간 안에 음성을 못 만들면 글만 보낸다. */
    private List<FeedbackAudioClip> withinResponseBudget(
            long startNanos,
            Function<Boolean, List<FeedbackAudioClip>> build,
            boolean includeTts
    ) {
        if (!includeTts) {
            return build.apply(false);
        }
        long remainingMs = Math.max(0L, responseBudget.toMillis() - elapsedMs(startNanos));
        CompletableFuture<List<FeedbackAudioClip>> audios =
                CompletableFuture.supplyAsync(() -> build.apply(true), aiAsyncExecutor);
        try {
            return audios.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ex) {
            log.warn("[VideoLetter] 음성 준비가 늦거나 실패해 글만 보냄: {}", ex.getClass().getSimpleName());
        }
        return build.apply(false);
    }

    private List<FeedbackAudioClip> buildFeedbackAudios(
            Long sessionId,
            boolean isSuccess,
            boolean expressionOk,
            boolean speechOk,
            ExpressionCue cue,
            CoachingAudioCache.ScenarioAudioBundle scenario,
            Boolean includeTts,
            boolean revealModelAnswer
    ) {
        boolean synthesize = Boolean.TRUE.equals(includeTts);
        String npcName = scenario.npcName();
        if (isSuccess) {
            FeedbackAudioClip successClip = ensureClipAudio(
                    scenario.successClip(), synthesize, npcName, scenario.targetEmotion()
            );
            return List.of(successClip);
        }

        if (!expressionOk && speechOk) {
            // ② 표정 X + 음성 O: [말 칭찬] + [부위별 표정 보정 캐시]
            return synthesizePair(
                    synthesize,
                    () -> coachingAudioCache.getSpeechOkPrefix(synthesize, npcName),
                    "SPEECH_OK_PREFIX", "말은 정말 다정하게 잘해 줬어!",
                    () -> coachingAudioCache.getExpressionCoachingClip(cue, synthesize, npcName),
                    "EXPRESSION_COACHING", cue.koreanHint()
            );
        } else if (expressionOk) {
            // ③ 표정 O + 음성 X: 1차 비스포일러 재도전 힌트 / 2차+ 모범 발화 힌트
            String speechKind = revealModelAnswer ? "SCENARIO_SPEECH_HINT" : "SPEECH_RETRY_NUDGE";
            String speechFallbackText = revealModelAnswer
                    ? scenario.speechHintText()
                    : CoachingAudioCache.speechRetryNudgeText(scenario.targetEmotion());
            return synthesizePair(
                    synthesize,
                    () -> coachingAudioCache.getExpressionOkPrefix(synthesize, npcName),
                    "EXPRESSION_OK_PREFIX", "우와, 표정은 정말 멋지게 잘 지었어!",
                    () -> resolveSpeechFeedbackClip(sessionId, scenario, synthesize, revealModelAnswer),
                    speechKind, speechFallbackText
            );
        } else {
            // ④ 표정 X + 음성 X: [부위별 표정 보정] + [1차 비스포일러 또는 2차+ 모범 발화 힌트]
            String speechKind = revealModelAnswer ? "SCENARIO_SPEECH_HINT" : "SPEECH_RETRY_NUDGE";
            String speechFallbackText = revealModelAnswer
                    ? scenario.speechHintText()
                    : CoachingAudioCache.speechRetryNudgeText(scenario.targetEmotion());
            return synthesizePair(
                    synthesize,
                    () -> coachingAudioCache.getExpressionCoachingClip(cue, synthesize, npcName),
                    "EXPRESSION_COACHING", cue.koreanHint(),
                    () -> resolveSpeechFeedbackClip(sessionId, scenario, synthesize, revealModelAnswer),
                    speechKind, speechFallbackText
            );
        }
    }

    private List<FeedbackAudioClip> synthesizePair(
            boolean synthesize,
            Supplier<FeedbackAudioClip> first,
            String firstKind,
            String firstFallbackText,
            Supplier<FeedbackAudioClip> second,
            String secondKind,
            String secondFallbackText
    ) {
        if (!synthesize) {
            return List.of(
                    safeClip(first, firstKind, firstFallbackText),
                    safeClip(second, secondKind, secondFallbackText)
            );
        }
        CompletableFuture<FeedbackAudioClip> f1 = CompletableFuture.supplyAsync(
                () -> safeClip(first, firstKind, firstFallbackText), aiAsyncExecutor
        );
        CompletableFuture<FeedbackAudioClip> f2 = CompletableFuture.supplyAsync(
                () -> safeClip(second, secondKind, secondFallbackText), aiAsyncExecutor
        );
        return List.of(
                awaitSafeClip(f1, f2, firstKind, firstFallbackText),
                awaitSafeClip(f2, f1, secondKind, secondFallbackText)
        );
    }

    private static FeedbackAudioClip safeClip(Supplier<FeedbackAudioClip> supplier, String kind, String fallbackText) {
        try {
            FeedbackAudioClip clip = supplier.get();
            return clip != null ? clip : new FeedbackAudioClip(kind, fallbackText, null, "audio/mpeg");
        } catch (RuntimeException ex) {
            log.warn("[VideoLetter] TTS 클립 생성 실패 -> 텍스트 전용 반환 (kind={}, reason={})", kind, ex.getMessage());
            return new FeedbackAudioClip(kind, fallbackText, null, "audio/mpeg");
        }
    }

    private static FeedbackAudioClip awaitSafeClip(
            CompletableFuture<FeedbackAudioClip> target,
            CompletableFuture<FeedbackAudioClip> sibling,
            String kind,
            String fallbackText
    ) {
        try {
            FeedbackAudioClip clip = target.join();
            return clip != null ? clip : new FeedbackAudioClip(kind, fallbackText, null, "audio/mpeg");
        } catch (RuntimeException ex) {
            sibling.cancel(true);
            log.warn("[VideoLetter] 병렬 TTS 대기 실패 -> 텍스트 전용 반환 (kind={}, reason={})", kind, ex.getMessage());
            return new FeedbackAudioClip(kind, fallbackText, null, "audio/mpeg");
        }
    }

    private FeedbackAudioClip resolveSpeechFeedbackClip(
            Long sessionId,
            CoachingAudioCache.ScenarioAudioBundle scenario,
            boolean synthesize,
            boolean revealModelAnswer
    ) {
        if (revealModelAnswer) {
            return coachingAudioCache.getOrSynthesizeSpeechHint(sessionId, scenario, synthesize);
        }
        return coachingAudioCache.getSpeechRetryNudgeClip(scenario.targetEmotion(), synthesize, scenario.npcName());
    }

    private FeedbackAudioClip ensureClipAudio(
            FeedbackAudioClip clip, boolean synthesize, String npcName, EmotionType emotion
    ) {
        if (!synthesize) {
            return new FeedbackAudioClip(clip.kind(), clip.text(), null, "audio/mpeg");
        }
        if (clip.audioBase64() != null) {
            return clip;
        }
        return coachingAudioCache.synthesizeClip(clip.kind(), clip.text(), true, npcName, emotion);
    }

    private VideoLetterEvaluateResponse buildAndRecordExceptionResponse(
            VideoLetterEvaluateRequest req,
            String topicTitle,
            String modelSpeech,
            Double clampedConfidence,
            Double clampedPeakConfidence,
            Double clampedTargetMatchRatio,
            Double clampedEyeContact,
            Double clampedFacePresence,
            ExceptionType exceptionType,
            VideoLetterFailureReason failureReason,
            Boolean expressionOk,
            String npcReaction,
            String coachingText,
            String exceptionAudioKey,
            String exceptionAudioKind,
            long startNanos
    ) {
        VideoLetterAttemptRecord record = new VideoLetterAttemptRecord(
                req.attemptNo(), req.isGuided(), topicTitle, req.targetEmotion(), req.detectedEmotion(),
                clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact, req.speechText(),
                expressionOk, null, false, failureReason, exceptionType, false,
                exceptionType == ExceptionType.NO_FACE ? ExpressionCue.FACE_NOT_VISIBLE : req.expressionCue(),
                req.speechStartLatencyMs(), req.speechDurationMs(), req.targetMatchedDurationMs(),
                clampedFacePresence, req.lowVolumeDetected(), countWords(req.speechText())
        );
        VideoLetterSessionTracker.SessionAttemptSummary summary =
                sessionTracker.recordAttempt(req.sessionId(), record);

        FeedbackAudioClip guideClip = coachingAudioCache.getExceptionGuideClip(
                exceptionAudioKey,
                exceptionAudioKind,
                npcReaction,
                Boolean.TRUE.equals(req.includeTtsAudio())
        );
        String primaryAudioBase64 = (guideClip.audioBase64() != null && !guideClip.audioBase64().isBlank())
                ? guideClip.audioBase64()
                : null;

        boolean showModel = (exceptionType == ExceptionType.NO_RESPONSE);
        return new VideoLetterEvaluateResponse(
                req.attemptNo(), req.isGuided(), req.targetEmotion(), req.detectedEmotion(),
                clampedConfidence, clampedPeakConfidence, clampedTargetMatchRatio, clampedEyeContact,
                req.speechText(), expressionOk, null, false,
                failureReason, exceptionType, false, null, null, npcReaction, coachingText,
                primaryAudioBase64,
                primaryAudioBase64 != null ? "audio/mpeg" : null,
                List.of(guideClip),
                false, showModel,
                showModel ? ExpressionCue.defaultForEmotion(req.targetEmotion()).koreanHint() : null,
                showModel ? modelSpeech : null,
                "EXCEPTION",
                summary.totalWrongCount(), summary.expressionWrongCount(), summary.speechWrongCount(),
                summary.attemptLogs(), false, elapsedMs(startNanos)
        );
    }

    private VideoLetterResponseParser.ParsedEval callAndParse(String systemPrompt, String userPrompt) {
        String raw = evalModel
                .chat(SystemMessage.from(systemPrompt), UserMessage.from(userPrompt))
                .aiMessage()
                .text();
        return responseParser.parse(raw)
                .orElseThrow(() -> new IllegalStateException("영상편지 판정 JSON 검증 실패"));
    }

    private WhisperSttClient.SttResult resolveSpeechText(
            VideoLetterEvaluateRequest req,
            byte[] uploadedAudioBytes,
            String uploadedFilename,
            String uploadedMimeType
    ) {
        if (req.speechText() != null && !req.speechText().isBlank()) {
            return WhisperSttClient.SttResult.ok(req.speechText().trim());
        }
        byte[] bytes = uploadedAudioBytes;
        if ((bytes == null || bytes.length == 0) && req.audioBase64() != null && !req.audioBase64().isBlank()) {
            try {
                bytes = Base64.getDecoder().decode(req.audioBase64().trim());
            } catch (IllegalArgumentException ignored) {
                bytes = null;
            }
        }
        if (bytes == null || bytes.length == 0) {
            return WhisperSttClient.SttResult.empty();
        }
        String resolvedFilename = (req.audioFilename() != null && !req.audioFilename().isBlank())
                ? req.audioFilename()
                : uploadedFilename;
        String resolvedMimeType = (req.audioMimeType() != null && !req.audioMimeType().isBlank())
                ? req.audioMimeType()
                : uploadedMimeType;
        String hint = (req.topicTitle() != null ? req.topicTitle() : "")
                + (req.targetSkill() != null ? ", " + req.targetSkill() : "");
        return whisperSttClient.transcribeWithResult(bytes, resolvedFilename, resolvedMimeType, hint);
    }

    static Optional<Boolean> evaluateRuleBasedSpeech(
            EmotionType targetEmotion,
            String speechText,
            String modelSpeech,
            boolean isGuided
    ) {
        if (speechText == null || speechText.isBlank()) {
            return Optional.of(false);
        }
        String normalizedSpaced = speechText.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        String compact = normalizedSpaced.replaceAll("[^\\p{IsHangul}\\p{IsAlphabetic}\\p{IsDigit}]", "");
        if (compact.length() < 2) {
            return Optional.of(false);
        }

        boolean hasNegationOrRefusal = NEGATION_OR_REFUSAL_SPACED.stream().anyMatch(normalizedSpaced::contains)
                || NEGATION_OR_REFUSAL_COMPACT.stream().anyMatch(compact::contains)
                || DISMISSIVE_OR_BLAMING.matcher(compact).find();

        if (!hasNegationOrRefusal) {
            List<String> keywords = EMPATHY_KEYWORDS.getOrDefault(targetEmotion, List.of());
            for (String kw : keywords) {
                if (compact.contains(kw)) {
                    return Optional.of(true);
                }
            }
            if (isGuided && modelSpeech != null && !modelSpeech.isBlank()) {
                List<String> contentTokens = java.util.Arrays.stream(modelSpeech.split("\\s+"))
                        .map(token -> token.replaceAll("[^\\p{IsHangul}]", ""))
                        .filter(token -> token.length() >= 2 && !GUIDED_STOP_WORDS.contains(token))
                        .distinct()
                        .toList();
                if (!contentTokens.isEmpty()) {
                    long matchedCount = contentTokens.stream().filter(compact::contains).count();
                    int requiredMatches = contentTokens.size() >= 2 ? 2 : 1;
                    if (matchedCount >= requiredMatches) {
                        return Optional.of(true);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean resolveExpressionOk(VideoLetterEvaluateRequest req) {
        if (req.isExpressionOk() != null) {
            return req.isExpressionOk();
        }
        Double conf = req.peakConfidence() != null ? req.peakConfidence() : req.confidence();
        if (req.detectedEmotion() != null && req.detectedEmotion() == req.targetEmotion()) {
            return conf == null || conf >= 0.50;
        }
        return false;
    }

    private static VideoLetterFailureReason resolveFailureReason(boolean expressionOk, boolean speechOk) {
        if (expressionOk && speechOk) {
            return VideoLetterFailureReason.NONE;
        }
        if (!expressionOk && speechOk) {
            return VideoLetterFailureReason.EXPRESSION_MISMATCH;
        }
        if (expressionOk) {
            return VideoLetterFailureReason.SPEECH_MISMATCH;
        }
        return VideoLetterFailureReason.BOTH_MISMATCH;
    }

    private static String buildReactionText(
            boolean expressionOk,
            boolean speechOk,
            CoachingAudioCache.ScenarioAudioBundle scenario,
            ExpressionCue cue,
            boolean revealModelAnswer
    ) {
        if (expressionOk && speechOk) {
            return buildImmediateSuccessReaction(scenario.targetEmotion());
        }
        if (!expressionOk && speechOk) {
            return "말은 정말 다정하게 잘해 줬어! " + cue.koreanHint();
        }
        String speechGuide = revealModelAnswer
                ? scenario.speechHintText()
                : CoachingAudioCache.speechRetryNudgeText(scenario.targetEmotion());
        if (expressionOk) {
            return "표정은 정말 멋지게 잘 지었어! " + speechGuide;
        }
        return cue.koreanHint() + " 그리고 " + speechGuide;
    }

    private static String buildImmediateSuccessReaction(EmotionType emotion) {
        if (emotion == null) {
            return "네 마음이 잘 전해졌어!";
        }
        return switch (emotion) {
            case HAPPY -> "환한 미소로 기쁜 마음을 정말 잘 전해 줬어!";
            case SAD -> "따뜻한 표정과 다정한 말에 큰 힘이 났어!";
            case ANGRY -> "내 속상한 마음을 꼭 짚어 줘서 속이 후련해졌어!";
            case SURPRISED -> "깜짝 놀란 표정도 다정한 말도 정말 딱 맞았어!";
            case NEUTRAL -> "차분한 표정으로 내 이야기를 잘 받아 줬어!";
        };
    }

    private static Double clampConfidence(Double value) {
        if (value == null || !Double.isFinite(value)) {
            return null;
        }
        double clamped = Math.max(0.0, Math.min(1.0, value));
        return Math.round(clamped * 1000.0) / 1000.0;
    }

    private static Double clampPercent(Double value) {
        if (value == null || !Double.isFinite(value)) {
            return null;
        }
        double clamped = Math.max(0.0, Math.min(100.0, value));
        return Math.round(clamped * 100.0) / 100.0;
    }

    private static int countWords(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return text.trim().split("\\s+").length;
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
