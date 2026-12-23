package com.onestep.ai.videoletter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.common.model.KoreanParticles;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.web.GlobalApiExceptionHandler;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.dialogue.SessionDraftCache;
import com.onestep.ai.fallback.FallbackContentLoader;
import com.onestep.ai.safety.RuleBasedSafetyDetector;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.StabilizingMessageCatalog;
import com.onestep.ai.topic.TopicCandidate;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class VideoLetterServiceTest {

    private record TestBundle(
            VideoLetterService service,
            CoachingAudioCache cache,
            VideoLetterSessionTracker tracker,
            SessionDraftCache draftCache
    ) {
    }

    private TestBundle createBundle(
            boolean mockEnabled,
            ChatModel evalModel,
            WhisperSttClient sttClient,
            TtsClient ttsClient
    ) {
        return createBundle("", mockEnabled, evalModel, sttClient, ttsClient);
    }

    private TestBundle createBundle(
            String apiKey,
            boolean mockEnabled,
            ChatModel evalModel,
            WhisperSttClient sttClient,
            TtsClient ttsClient
    ) {
        GmsAiProperties props = new GmsAiProperties(
                apiKey, null, null, null, null, null, null, 5, 60, mockEnabled, false
        );
        JsonMapper jsonMapper = JsonMapper.builder().build();
        Executor executor = Executors.newVirtualThreadPerTaskExecutor();
        ChildSafeJsonOutputGuardrail outputGuardrail = new ChildSafeJsonOutputGuardrail(jsonMapper);
        SafetyGuardService safetyGuardService = new SafetyGuardService(
                new RuleBasedSafetyDetector(),
                new StabilizingMessageCatalog(),
                props,
                evalModel,
                executor,
                jsonMapper
        );
        SessionDraftCache draftCache = new SessionDraftCache();
        CoachingAudioCache audioCache = new CoachingAudioCache(ttsClient, draftCache, executor);
        VideoLetterSessionTracker tracker = new VideoLetterSessionTracker();
        VideoLetterService service = new VideoLetterService(
                props,
                evalModel,
                new AiResilientExecutor(props, executor),
                sttClient,
                audioCache,
                tracker,
                safetyGuardService,
                new VideoLetterPromptBuilder(),
                new VideoLetterResponseParser(outputGuardrail, jsonMapper),
                executor
        );
        return new TestBundle(service, audioCache, tracker, draftCache);
    }

    @Test
    void shortCircuitsOnExceptionsAndRiskSpeechAndDoesNotCountNoResponseAsWrong() {
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("MOCK_GUIDE_MP3".getBytes(StandardCharsets.UTF_8)));
        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);

        VideoLetterEvaluateResponse noResp = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                10L, 1, false, "지유", PlaceCode.BAKERY, 1, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.85, 80.0, true, ExpressionCue.NONE, ExceptionType.NO_RESPONSE,
                null, null, null, null, true
        ), null);

        assertThat(noResp.failureReason()).isEqualTo(VideoLetterFailureReason.NO_RESPONSE);
        assertThat(noResp.isSpeechOk()).isNull();
        assertThat(noResp.totalWrongCount()).isEqualTo(0);
        assertThat(noResp.showModelAnswer()).isTrue();
        assertThat(noResp.modelAnswerExpressionGuide()).isNotBlank();
        assertThat(noResp.modelAnswerSpeech()).isNotBlank();
        assertThat(noResp.npcReaction()).isNotBlank();
        assertThat(noResp.feedbackAudioBase64()).isNotBlank();
        assertThat(noResp.feedbackAudios()).hasSize(1);
        assertThat(noResp.feedbackAudios().get(0).kind()).isEqualTo("EXCEPTION_NO_RESPONSE");
        assertThat(noResp.feedbackAudios().get(0).text()).isEqualTo(noResp.npcReaction());
        assertThat(noResp.feedbackAudios().get(0).audioBase64()).isNotBlank();
        verifyNoInteractions(evalModel);

        VideoLetterEvaluateResponse noFace = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                10L, 1, false, "지유", PlaceCode.BAKERY, 1, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                null, 0.0, 0.0, false, ExpressionCue.FACE_NOT_VISIBLE, ExceptionType.NO_FACE,
                null, null, null, null, true
        ), null);

        assertThat(noFace.failureReason()).isEqualTo(VideoLetterFailureReason.NO_FACE);
        assertThat(noFace.isExpressionOk()).isNull();
        assertThat(noFace.isSpeechOk()).isNull();
        assertThat(noFace.showModelAnswer()).isFalse();
        assertThat(noFace.totalWrongCount()).isEqualTo(0);
        assertThat(noFace.feedbackAudioBase64()).isNotBlank();
        assertThat(noFace.feedbackAudios()).hasSize(1);
        assertThat(noFace.feedbackAudios().get(0).kind()).isEqualTo("EXCEPTION_NO_FACE");
        assertThat(noFace.feedbackAudios().get(0).text()).isEqualTo(noFace.npcReaction());
        verifyNoInteractions(evalModel);

        // 같은 attemptNo 재시도(1 -> 2(NO_RESPONSE) -> 2(NO_FACE))도 덮어쓰지 않고 전부 누적
        VideoLetterEvaluateResponse noFaceAttempt2 = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                10L, 2, false, "지유", PlaceCode.BAKERY, 1, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                null, 0.0, 0.0, false, ExpressionCue.FACE_NOT_VISIBLE, ExceptionType.NO_FACE,
                null, null, null, null, true
        ), null);
        assertThat(noFaceAttempt2.failureReason()).isEqualTo(VideoLetterFailureReason.NO_FACE);
        assertThat(noFaceAttempt2.showModelAnswer()).isFalse();
        assertThat(noFaceAttempt2.modelAnswerSpeech()).isNull();
        assertThat(noFaceAttempt2.modelAnswerExpressionGuide()).isNull();
        assertThat(noFaceAttempt2.totalWrongCount()).isEqualTo(0);
        assertThat(noFaceAttempt2.attemptLogs()).hasSize(3);

        // SAFETY_BLOCKED에서는 evalModel/ttsClient 추가 호출 없음
        int ttsCallsBeforeSafety = org.mockito.Mockito.mockingDetails(ttsClient).getInvocations().size();
        VideoLetterEvaluateResponse blocked = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                10L, 1, false, "지유", PlaceCode.BAKERY, 1, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.9, 85.0, true, ExpressionCue.NONE, null,
                "나 너무 힘들어서 죽고 싶어", null, null, null, true
        ), null);

        assertThat(blocked.isBlocked()).isTrue();
        assertThat(blocked.failureReason()).isEqualTo(VideoLetterFailureReason.SAFETY_BLOCKED);
        assertThat(blocked.alertCategory()).isEqualTo(AlertCategory.SELF_HARM);
        assertThat(blocked.totalWrongCount()).isEqualTo(1);
        assertThat(blocked.feedbackAudios()).isEmpty();
        verifyNoInteractions(evalModel);
        assertThat(org.mockito.Mockito.mockingDetails(ttsClient).getInvocations().size()).isEqualTo(ttsCallsBeforeSafety);

        // 동일 attemptNo 누적 확인: 1(오답) -> 2(NO_RESPONSE) -> 2(오답)
        VideoLetterEvaluateResponse wrong1 = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                11L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.NEUTRAL, 0.7, 70.0, false, ExpressionCue.RAISE_MOUTH_CORNERS, null,
                "생일 축하해!", null, null, null, false
        ), null);
        assertThat(wrong1.totalWrongCount()).isEqualTo(1);
        VideoLetterEvaluateResponse midNoResp = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                11L, 2, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.8, 75.0, true, ExpressionCue.NONE, ExceptionType.NO_RESPONSE,
                null, null, null, null, false
        ), null);
        assertThat(midNoResp.totalWrongCount()).isEqualTo(1);
        VideoLetterEvaluateResponse retry2 = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                11L, 2, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.NEUTRAL, 0.7, 70.0, false, ExpressionCue.RAISE_MOUTH_CORNERS, null,
                "생일 축하해!", null, null, null, false
        ), null);
        assertThat(retry2.totalWrongCount()).isEqualTo(2);
        assertThat(retry2.attemptLogs()).hasSize(3);
    }

    @Test
    void handlesAllFourExpressionSpeechCombinationsWithScenarioAudioAndAccumulatesWrongHistory() {
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("MOCK_MP3".getBytes(StandardCharsets.UTF_8)));

        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);
        JsonMapper mapper = JsonMapper.builder().build();
        bundle.draftCache().put(
                77L,
                PlaceCode.BAKERY,
                "지유",
                2,
                new TopicCandidate(6L, PlaceCode.BAKERY, "생일 케이크 사는 날", EmotionType.HAPPY, "지유 생일이라 기쁜 날", "감정 공감", 1, true),
                new FallbackContentLoader(mapper).loadFromClasspath(PlaceCode.BAKERY),
                false,
                null
        );

        // 전환 예고 카드 사전 준비
        PrepareVideoLetterResponse prep = bundle.cache().prepareSession(
                77L,
                new PrepareVideoLetterRequest(null, null, "하늘", null, null, null, null, null, null)
        );
        assertThat(prep.preparedFromDialogueCache()).isTrue();
        assertThat(prep.greetingText()).contains("하늘").contains("지유").contains("생일 케이크 사는 날");
        assertThat(prep.timings().vadSilenceEndMs()).isEqualTo(3500);
        // 말하기 힌트(SCENARIO_SPEECH_HINT) TTS는 prepare 시 사전 합성하지 않는다
        verify(ttsClient, never()).synthesizeFriendlyFeedback(prep.speechHintText(), "지유", EmotionType.HAPPY);

        // Case B: 표정 X + 음성 O (1차 시도)
        VideoLetterEvaluateResponse caseB = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                77L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.NEUTRAL, 0.71, 74.0, false, ExpressionCue.RAISE_MOUTH_CORNERS, null,
                "생일 축하해!", null, null, null, true, 0.71, 15.0
        ), null);

        assertThat(caseB.isSuccess()).isFalse();
        assertThat(caseB.failureReason()).isEqualTo(VideoLetterFailureReason.EXPRESSION_MISMATCH);
        assertThat(caseB.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("SPEECH_OK_PREFIX", "EXPRESSION_COACHING");
        assertThat(caseB.expressionWrongCount()).isEqualTo(1);
        assertThat(caseB.speechWrongCount()).isEqualTo(0);
        verify(ttsClient, never()).synthesizeFriendlyFeedback(prep.speechHintText(), "지유", EmotionType.HAPPY);

        // Case C: 표정 O + 음성 X (2차 시도 -> 모범 답안 제시 + 이때 말하기 힌트 TTS 1회 지연 합성!)
        VideoLetterEvaluateResponse caseC = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                77L, 2, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.88, 82.0, true, ExpressionCue.NONE, null,
                "오늘 급식 반찬 뭐야", null, null, null, true, 0.88, 70.0
        ), null);

        assertThat(caseC.isSuccess()).isFalse();
        assertThat(caseC.isExpressionOk()).isTrue();
        assertThat(caseC.isSpeechOk()).isFalse();
        assertThat(caseC.failureReason()).isEqualTo(VideoLetterFailureReason.SPEECH_MISMATCH);
        assertThat(caseC.showModelAnswer()).isTrue();
        assertThat(caseC.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("EXPRESSION_OK_PREFIX", "SCENARIO_SPEECH_HINT");
        assertThat(caseC.feedbackAudios().get(1).audioBase64()).isNotBlank();
        verify(ttsClient, times(1)).synthesizeFriendlyFeedback(prep.speechHintText(), "지유", EmotionType.HAPPY);
        assertThat(caseC.expressionWrongCount()).isEqualTo(1);
        assertThat(caseC.speechWrongCount()).isEqualTo(1);
        assertThat(caseC.totalWrongCount()).isEqualTo(2);

        // Case A: 표정 O + 음성 O (3차 따라 하기 -> 성공 & 종료 애니메이션)
        VideoLetterEvaluateResponse caseA = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                77L, 3, true, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.93, 91.0, true, ExpressionCue.NONE, null,
                "생일 축하해!", null, null, null, true, 0.93, 85.0
        ), null);

        assertThat(caseA.isSuccess()).isTrue();
        assertThat(caseA.npcReaction()).isNotBlank().isNotEqualTo(prep.successText());
        assertThat(caseA.playEndingAnimation()).isTrue();
        assertThat(caseA.failureReason()).isEqualTo(VideoLetterFailureReason.NONE);
        assertThat(caseA.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("SCENARIO_SUCCESS");
        assertThat(caseA.attemptLogs()).hasSize(3);
        assertThat(caseA.totalWrongCount()).isEqualTo(2);
        verifyNoInteractions(evalModel);
    }

    @Test
    void caseDCombinesExpressionCueAndNonSpoilerRetryOnAttempt1ThenScenarioHintOnAttempt2() {
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("MOCK_MP3".getBytes(StandardCharsets.UTF_8)));

        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);
        String defaultAngryModelSpeech = CoachingAudioCache.defaultModelSpeech(EmotionType.ANGRY);

        VideoLetterEvaluateResponse attempt1 = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                88L, 1, false, "민수", PlaceCode.PLAYGROUND, 2, EmotionType.ANGRY,
                "미끄럼틀 새치기", "친구가 새치기함", "함께 화내주기",
                EmotionType.NEUTRAL, 0.65, 70.0, false, ExpressionCue.FURROW_BROWS, null,
                "아무 말이나 해보자", null, null, null, true, 0.65, 10.0
        ), null);

        assertThat(attempt1.failureReason()).isEqualTo(VideoLetterFailureReason.BOTH_MISMATCH);
        assertThat(attempt1.showModelAnswer()).isFalse();
        assertThat(attempt1.modelAnswerSpeech()).isNull();
        assertThat(attempt1.npcReaction()).doesNotContain(defaultAngryModelSpeech);
        assertThat(attempt1.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("EXPRESSION_COACHING", "SPEECH_RETRY_NUDGE");
        assertThat(attempt1.feedbackAudios().get(1).text()).doesNotContain(defaultAngryModelSpeech);
        assertThat(attempt1.expressionWrongCount()).isEqualTo(1);
        assertThat(attempt1.speechWrongCount()).isEqualTo(1);

        VideoLetterEvaluateResponse attempt2 = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                88L, 2, false, "민수", PlaceCode.PLAYGROUND, 2, EmotionType.ANGRY,
                "미끄럼틀 새치기", "친구가 새치기함", "함께 화내주기",
                EmotionType.NEUTRAL, 0.62, 68.0, false, ExpressionCue.FURROW_BROWS, null,
                "점심 뭐 먹지", null, null, null, true, 0.62, 12.0
        ), null);

        assertThat(attempt2.failureReason()).isEqualTo(VideoLetterFailureReason.BOTH_MISMATCH);
        assertThat(attempt2.showModelAnswer()).isTrue();
        assertThat(attempt2.modelAnswerSpeech()).isEqualTo(defaultAngryModelSpeech);
        assertThat(attempt2.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("EXPRESSION_COACHING", "SCENARIO_SPEECH_HINT");
        assertThat(attempt2.feedbackAudios().get(1).text()).contains(defaultAngryModelSpeech);
    }

    @Test
    void evaluatesTier2LlmSpeechAndHandlesBlankSttResultAsNoResponse() {
        ChatModel evalModel = mock(ChatModel.class);
        when(evalModel.chat(any(ChatMessage[].class)))
                .thenReturn(ChatResponse.builder()
                        .aiMessage(AiMessage.from("{\"isSpeechOk\":true,\"npcReaction\":\"정말 다정하게 말해 줬구나!\"}"))
                        .build());

        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        when(sttClient.transcribeWithResult(any(), any(), any(), any()))
                .thenReturn(WhisperSttClient.SttResult.empty());
        TtsClient ttsClient = mock(TtsClient.class);

        TestBundle liveLikeBundle = createBundle("dummy-key", false, evalModel, sttClient, ttsClient);

        VideoLetterEvaluateResponse llmPass = liveLikeBundle.service().evaluate(new VideoLetterEvaluateRequest(
                90L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.90, 80.0, true, ExpressionCue.NONE, null,
                "오늘 딸기 크림 진짜 달콤해 보여", null, null, null, false, 0.90, 80.0
        ), null);

        assertThat(llmPass.evalTier()).isEqualTo("LLM");
        assertThat(llmPass.isSuccess()).isTrue();
        assertThat(llmPass.npcReaction()).isEqualTo("정말 다정하게 말해 줬구나!");

        VideoLetterEvaluateResponse blankStt = liveLikeBundle.service().evaluate(new VideoLetterEvaluateRequest(
                91L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.90, 80.0, true, ExpressionCue.NONE, null,
                null, null, "speech.webm", "audio/webm", false, 0.90, 80.0
        ), "AUDIO".getBytes(StandardCharsets.UTF_8));

        assertThat(blankStt.exceptionType()).isEqualTo(ExceptionType.NO_RESPONSE);
        assertThat(blankStt.isSpeechOk()).isNull();
    }

    @Test
    void throws503OnSttExternalFailureBuildsValidMultipartAndAppliesKoreanParticles() {
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        when(sttClient.transcribeWithResult(any(), any(), any(), any()))
                .thenReturn(WhisperSttClient.SttResult.failed("400 Bad Request"));
        TtsClient ttsClient = mock(TtsClient.class);

        TestBundle liveLikeBundle = createBundle("dummy-key", false, evalModel, sttClient, ttsClient);
        VideoLetterEvaluateRequest request = new VideoLetterEvaluateRequest(
                92L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.90, 80.0, true, ExpressionCue.NONE, null,
                null, null, "child.mp3", "audio/mpeg", false, 0.90, 80.0
        );

        assertThatThrownBy(() -> liveLikeBundle.service().evaluate(request, "MP3".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(WhisperSttException.class)
                .hasMessageContaining("400 Bad Request");
        assertThat(liveLikeBundle.tracker().getSummary(92L).attemptLogs()).isEmpty();

        var errResp = new GlobalApiExceptionHandler().handleWhisperStt(new WhisperSttException("upstream 400"));
        assertThat(errResp.getStatusCode().value()).isEqualTo(503);

        byte[] payload = WhisperSttClient.buildMultipartPayload(
                "boundary123",
                "AUDIO_BYTES".getBytes(StandardCharsets.UTF_8),
                "voice.mp3",
                null,
                "whisper-1",
                "생일 케이크"
        );
        String payloadText = new String(payload, StandardCharsets.UTF_8);
        assertThat(payloadText)
                .contains("--boundary123\r\n")
                .contains("name=\"file\"; filename=\"voice.mp3\"")
                .contains("Content-Type: audio/mpeg")
                .contains("name=\"model\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nwhisper-1")
                .contains("name=\"language\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nko")
                .contains("생일 케이크")
                .endsWith("--boundary123--\r\n");

        assertThat(KoreanParticles.vocative("하늘")).isEqualTo("하늘아");
        assertThat(KoreanParticles.vocative("친구")).isEqualTo("친구야");
        assertThat(KoreanParticles.copula("민수")).isEqualTo("민수야");
        assertThat(KoreanParticles.copula("지민")).isEqualTo("지민이야");

        PrepareVideoLetterResponse prepHaneul = liveLikeBundle.cache().prepareSession(
                93L,
                new PrepareVideoLetterRequest(PlaceCode.BAKERY, "지민", "하늘", 2, EmotionType.HAPPY,
                        "생일", "지민 생일", "감정 공감", null)
        );
        assertThat(prepHaneul.greetingText()).startsWith("하늘아,").contains("지민이야!");
        assertThat(prepHaneul.successText()).contains("하늘아!");
    }

    @Test
    void normalizesBrowserFilenamesMimeTypesAndMagicBytesForWhisper() {
        // 1) 확장자 없는 "blob" + codec 포함 MIME -> blob.webm + audio/webm
        byte[] blobPayload = WhisperSttClient.buildMultipartPayload(
                "b1", "SYNTHETIC".getBytes(StandardCharsets.UTF_8), "blob", "audio/webm;codecs=opus", "whisper-1", null
        );
        String blobText = new String(blobPayload, StandardCharsets.UTF_8);
        assertThat(blobText)
                .contains("name=\"file\"; filename=\"blob.webm\"")
                .contains("Content-Type: audio/webm\r\n");

        // 2) Safari MP4 매직바이트 + 잘못된 .webm 확장자 -> speech.mp4 + audio/mp4
        byte[] mp4Bytes = new byte[] {
                0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0x00, 0x00, 0x00, 0x00
        };
        byte[] mp4Payload = WhisperSttClient.buildMultipartPayload(
                "b2", mp4Bytes, "speech.webm", "audio/webm;codecs=opus", "whisper-1", null
        );
        String mp4Text = new String(mp4Payload, StandardCharsets.ISO_8859_1);
        assertThat(mp4Text)
                .contains("name=\"file\"; filename=\"speech.mp4\"")
                .contains("Content-Type: audio/mp4\r\n");

        // 3) WebM 매직바이트 + "blob" -> blob.webm + audio/webm
        byte[] webmBytes = new byte[] { 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x01, 0x00, 0x00, 0x00 };
        byte[] webmPayload = WhisperSttClient.buildMultipartPayload(
                "b3", webmBytes, "blob", "application/octet-stream", "whisper-1", null
        );
        String webmText = new String(webmPayload, StandardCharsets.ISO_8859_1);
        assertThat(webmText)
                .contains("name=\"file\"; filename=\"blob.webm\"")
                .contains("Content-Type: audio/webm\r\n");
    }

    @Test
    void treatsWhisperTooShortAudioAsEmptyAndUnauthorizedAsFailed() throws IOException {
        AtomicInteger statusToReturn = new AtomicInteger(400);
        String[] bodyToReturn = { "{\"error\":{\"message\":\"Audio file is too short. Minimum audio length is 0.1 seconds.\"}}" };
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/audio/transcriptions", exchange -> {
            byte[] resp = bodyToReturn[0].getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusToReturn.get(), resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            GmsAiProperties props = new GmsAiProperties(
                    "dummy-key", "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, null, null, null, "whisper-1", 5, 60, false, false
            );
            RestClient client = RestClient.create(props.baseUrl());
            WhisperSttClient stt = new WhisperSttClient(
                    client, props, Executors.newVirtualThreadPerTaskExecutor(), JsonMapper.builder().build()
            );

            WhisperSttClient.SttResult tooShort = stt.transcribeWithResult(
                    "SHORT".getBytes(StandardCharsets.UTF_8), "blob", "audio/webm;codecs=opus", null
            );
            assertThat(tooShort.failed()).isFalse();
            assertThat(tooShort.text()).isEmpty();

            statusToReturn.set(401);
            bodyToReturn[0] = "{\"error\":{\"message\":\"Invalid API key\"}}";
            WhisperSttClient.SttResult unauthorized = stt.transcribeWithResult(
                    "AUDIO".getBytes(StandardCharsets.UTF_8), "blob", "audio/webm", null
            );
            assertThat(unauthorized.failed()).isTrue();
            assertThat(unauthorized.errorReason()).contains("401");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void synthesizesFailureFeedbackClipPairInParallel() {
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");

        CountDownLatch bothEntered = new CountDownLatch(2);
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any())).thenAnswer(inv -> {
            bothEntered.countDown();
            boolean parallelOk = bothEntered.await(2, TimeUnit.SECONDS);
            assertThat(parallelOk).as("2개의 실패 코칭 TTS 클립이 병렬 실행되어야 함").isTrue();
            return Optional.of(("MP3_" + inv.getArgument(0)).getBytes(StandardCharsets.UTF_8));
        });

        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);
        VideoLetterEvaluateResponse resp = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                94L, 1, false, "민수", PlaceCode.PLAYGROUND, 2, EmotionType.ANGRY,
                "미끄럼틀 새치기", "친구가 새치기함", "함께 화내주기",
                EmotionType.NEUTRAL, 0.65, 70.0, false, ExpressionCue.FURROW_BROWS, null,
                "아무 말이나 해보자", null, null, null, true, 0.65, 10.0
        ), null);

        assertThat(resp.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("EXPRESSION_COACHING", "SPEECH_RETRY_NUDGE");
        assertThat(resp.feedbackAudios()).allSatisfy(clip -> assertThat(clip.audioBase64()).isNotBlank());
    }

    @Test
    void matchesExpandedNaturalChildEmpathyKeywordsAndPreservesTier2LlmPath() {
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.HAPPY, "와 맛있겠다 정말 기뻐!", null, false))
                .contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SAD, "울지 마 내가 도와줄게", null, false))
                .contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "새치기하면 사과해야지", null, false))
                .contains(true);
        // 짧은 안부·응원도 공감으로 인정하되, "나는 괜찮아"처럼 자기 얘기면 문맥 판정으로 넘긴다
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "괜찮아?", null, false)).contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "힘내", null, false)).contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SURPRISED, "괜찮아", null, false)).contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SAD, "나는 괜찮아", null, false)).isEmpty();
        // 공감 낱말이 들어 있어도 무시하거나 탓하는 말은 바로 통과시키지 않고 문맥 판정으로 넘긴다
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SAD, "속상하든 말든 상관없어", null, false)).isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "네가 새치기했잖아", null, false)).isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "차례를 기다려", null, false)).isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SURPRISED, "깜짝 놀랐겠다 조심해", null, false))
                .contains(true);
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.NEUTRAL, "잠깐 쉬면서 천천히 하자", null, false))
                .contains(true);
        // 범용 일상어·부정/회피·Whisper 환각·Tier-2 자유 발화는 키워드 룰에서 걸리지 않고 LLM으로 위임되어야 함
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.HAPPY, "오늘 딸기 크림 진짜 달콤해 보여", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.NEUTRAL, "안녕", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.NEUTRAL, "안녕 같이 하자", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.NEUTRAL, "오늘도 시청해 주셔서 감사드리고, 다음 영상에서 만나요!", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.HAPPY, "안 기뻐", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.ANGRY, "하기 싫어", null, false))
                .isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(EmotionType.SAD, "진짜 모르겠어", null, false))
                .isEmpty();
    }

    @Test
    void filtersWhisperHallucinationsAndSilentVerboseJsonSegments() throws IOException {
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("오늘도 시청해 주셔서 감사드리고, 다음 영상에서 만나요!", null))
                .isTrue();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("구독과 좋아요 부탁드립니다", null))
                .isTrue();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("MBC 뉴스 이덕영입니다", null))
                .isTrue();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("생일 케이크, 감정 공감", "생일 케이크, 감정 공감"))
                .isTrue();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("정중한 거절하기, 정중한 거절하기", "눈 오는 날 모래놀이 거절하기, 정중한 거절하기"))
                .isTrue();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("생일 축하해 정말 기뻐", "생일 케이크, 감정 공감"))
                .isFalse();

        byte[] payload = WhisperSttClient.buildMultipartPayload(
                "b5", "AUDIO".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "whisper-1", "생일 케이크"
        );
        assertThat(new String(payload, StandardCharsets.UTF_8))
                .contains("name=\"temperature\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n0")
                .contains("name=\"response_format\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nverbose_json");

        String[] bodyToReturn = {
                "{\"text\":\"오늘도 시청해 주셔서 감사드리고, 다음 영상에서 만나요!\",\"segments\":[{\"no_speech_prob\":0.12,\"avg_logprob\":-0.3}]}"
        };
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/audio/transcriptions", exchange -> {
            byte[] resp = bodyToReturn[0].getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            GmsAiProperties props = new GmsAiProperties(
                    "dummy-key", "http://127.0.0.1:" + server.getAddress().getPort(),
                    null, null, null, null, "whisper-1", 5, 60, false, false
            );
            WhisperSttClient stt = new WhisperSttClient(
                    RestClient.create(props.baseUrl()), props, Executors.newVirtualThreadPerTaskExecutor(), JsonMapper.builder().build()
            );

            // 1) 텍스트 환각 패턴 -> empty
            WhisperSttClient.SttResult hallucinated = stt.transcribeWithResult(
                    "AUDIO".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "친구와의 대화"
            );
            assertThat(hallucinated.failed()).isFalse();
            assertThat(hallucinated.text()).isEmpty();

            // 2) verbose_json 모든 segment no_speech_prob >= 0.75 -> empty
            bodyToReturn[0] = "{\"text\":\"안녕하세요\",\"segments\":[{\"no_speech_prob\":0.82,\"avg_logprob\":-0.9}]}";
            WhisperSttClient.SttResult silentSeg = stt.transcribeWithResult(
                    "AUDIO".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "친구와의 대화"
            );
            assertThat(silentSeg.failed()).isFalse();
            assertThat(silentSeg.text()).isEmpty();

            // 3) 정상 발화 (낮은 no_speech_prob) -> 정상 텍스트 반환
            bodyToReturn[0] = "{\"text\":\"생일 축하해 정말 기뻐\",\"segments\":[{\"no_speech_prob\":0.05,\"avg_logprob\":-0.2}]}";
            WhisperSttClient.SttResult normal = stt.transcribeWithResult(
                    "AUDIO".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "생일 케이크"
            );
            assertThat(normal.failed()).isFalse();
            assertThat(normal.text()).isEqualTo("생일 축하해 정말 기뻐");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsNonAudioMimeTypeForWhisperAndDegradesGracefullyWhenParallelTtsThrows() {
        // Finding #2: application/octet-stream 같은 비오디오 MIME은 audio/webm으로 대체
        byte[] octetPayload = WhisperSttClient.buildMultipartPayload(
                "b4", "SYNTHETIC_NON_MAGIC".getBytes(StandardCharsets.UTF_8), "blob", "application/octet-stream", "whisper-1", null
        );
        String octetText = new String(octetPayload, StandardCharsets.UTF_8);
        assertThat(octetText)
                .contains("name=\"file\"; filename=\"blob.webm\"")
                .contains("Content-Type: audio/webm\r\n")
                .doesNotContain("application/octet-stream");

        // Finding #8: 병렬 TTS 중 한쪽에서 예상치 못한 런타임 예외가 나도 500 전파 없이 텍스트 전용 클립으로 안전 응답
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenThrow(new RuntimeException("unexpected tts boom"));

        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);
        VideoLetterEvaluateResponse resp = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                95L, 1, false, "민수", PlaceCode.PLAYGROUND, 2, EmotionType.ANGRY,
                "미끄럼틀 새치기", "친구가 새치기함", "함께 화내주기",
                EmotionType.NEUTRAL, 0.65, 70.0, false, ExpressionCue.FURROW_BROWS, null,
                "아무 말이나 해보자", null, null, null, true, 0.65, 10.0
        ), null);

        assertThat(resp.failureReason()).isEqualTo(VideoLetterFailureReason.BOTH_MISMATCH);
        assertThat(resp.feedbackAudios()).hasSize(2);
        assertThat(resp.feedbackAudios()).extracting(FeedbackAudioClip::kind)
                .containsExactly("EXPRESSION_COACHING", "SPEECH_RETRY_NUDGE");
        assertThat(resp.feedbackAudios()).allSatisfy(clip -> {
            assertThat(clip.text()).isNotBlank();
            assertThat(clip.audioBase64()).isNull();
        });
    }

    @Test
    void enforcesGuidedNegationAndStopWordsKeepsHighConfidenceShortUtteranceAndRespectsIncludeTtsFalse() {
        // isGuided=true라도 부정 표현·단일 불용어는 룰에서 통과시키지 않고 LLM으로 위임
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(
                EmotionType.SAD, "나도 하기 싫어", "속상했겠다 같이 만들자", true
        )).isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(
                EmotionType.SAD, "나도 배고파", "나도 정말 속상했겠다 같이 만들자", true
        )).isEmpty();
        assertThat(VideoLetterService.evaluateRuleBasedSpeech(
                EmotionType.SAD, "속상했겠다 같이 만들자", "속상했겠다 같이 만들자", true
        )).contains(true);

        // Whisper: 단일 프롬프트 단어도 높은 신뢰도면 환각으로 버리지 않고 저신뢰도일 때만 차단
        JsonMapper mapper = JsonMapper.builder().build();
        var highConfNode = mapper.readTree("{\"text\":\"생일 축하해!\",\"segments\":[{\"no_speech_prob\":0.05,\"avg_logprob\":-0.2}]}");
        var lowConfNode = mapper.readTree("{\"text\":\"생일 축하해!\",\"segments\":[{\"no_speech_prob\":0.60,\"avg_logprob\":-0.9}]}");
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("생일 축하해!", "생일 축하해, 감정 공감", highConfNode))
                .isFalse();
        assertThat(WhisperSttClient.isLikelyWhisperHallucination("생일 축하해!", "생일 축하해, 감정 공감", lowConfNode))
                .isTrue();

        // includeTts=false 요청 시 전역 캐시가 예열된 상태에서도 audioBase64=null 유지
        ChatModel evalModel = mock(ChatModel.class);
        WhisperSttClient sttClient = mock(WhisperSttClient.class);
        TtsClient ttsClient = mock(TtsClient.class);
        when(ttsClient.voiceKeyFor(any())).thenReturn("default");
        when(ttsClient.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("WARMED_MP3".getBytes(StandardCharsets.UTF_8)));

        TestBundle bundle = createBundle(true, evalModel, sttClient, ttsClient);
        FeedbackAudioClip warmed = bundle.cache().getExpressionOkPrefix(true, "지유");
        assertThat(warmed.audioBase64()).isNotBlank();
        assertThat(bundle.cache().getExpressionOkPrefix(false, "지유").audioBase64()).isNull();

        VideoLetterEvaluateResponse textOnly = bundle.service().evaluate(new VideoLetterEvaluateRequest(
                96L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.88, 82.0, true, ExpressionCue.NONE, null,
                "오늘 급식 반찬 뭐야", null, null, null, false, 0.88, 70.0
        ), null);
        assertThat(textOnly.feedbackAudioBase64()).isNull();
        assertThat(textOnly.feedbackAudios()).allSatisfy(clip -> assertThat(clip.audioBase64()).isNull());
    }

    private static VideoLetterEvaluateRequest spokenAttempt(long sessionId, String speech) {
        return new VideoLetterEvaluateRequest(
                sessionId, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "지유 생일", "감정 공감",
                EmotionType.HAPPY, 0.85, 80.0, true, ExpressionCue.NONE, null,
                speech, null, null, null, true
        );
    }

    @Test
    void doesNotRecordAttemptWhenEvaluationFails() {
        ChatModel evalModel = mock(ChatModel.class);
        when(evalModel.chat(any(dev.langchain4j.data.message.ChatMessage.class),
                any(dev.langchain4j.data.message.ChatMessage.class))).thenThrow(new RuntimeException("quota"));
        TestBundle bundle = createBundle("test-key", false, evalModel, mock(WhisperSttClient.class), mock(TtsClient.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> bundle.service().evaluate(spokenAttempt(901L, "케이크에 초가 몇 개야"), null))
                .isInstanceOf(VideoLetterEvaluationException.class);

        assertThat(bundle.tracker().getSummary(901L).attemptLogs()).isEmpty();
    }

    @Test
    void returnsTextOnlyWhenVoiceIsSlowerThanResponseBudget() {
        TtsClient slowTts = mock(TtsClient.class);
        when(slowTts.voiceKeyFor(any())).thenReturn("default");
        when(slowTts.synthesizeFriendlyFeedback(anyString(), any(), any())).thenAnswer(ignored -> {
            Thread.sleep(5_000);
            return Optional.of(new byte[]{1});
        });
        TestBundle bundle = createBundle(true, mock(ChatModel.class), mock(WhisperSttClient.class), slowTts);
        bundle.service().responseBudget = java.time.Duration.ofMillis(200);

        long start = System.nanoTime();
        VideoLetterEvaluateResponse response = bundle.service().evaluate(spokenAttempt(902L, "정말 축하해"), null);

        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(3));
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.feedbackAudioBase64()).isNull();
        assertThat(response.feedbackAudios()).isNotEmpty().allSatisfy(clip -> assertThat(clip.text()).isNotBlank());
    }
}
