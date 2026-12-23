package com.onestep.ai.videoletter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.config.TypecastProperties;
import com.onestep.ai.dialogue.SessionDraftCache;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

class TypecastTtsClientTest {

    private final Executor executor = Executors.newVirtualThreadPerTaskExecutor();

    @Test
    void routesVoiceByNpcMasksApiKeyClampsOutputAndBuildsV3AndV21Payloads() {
        TypecastProperties props = new TypecastProperties(
                "  'tc-secret-123'  ",
                null,
                null,
                null,
                "tc_default",
                "tc_minsu",
                "tc_jiyu",
                250,   // -> 200 클램핑
                -20,   // -> -12 클램핑
                0.3,   // -> 0.5 클램핑
                0      // -> 6 기본값
        );

        assertThat(props.isConfigured()).isTrue();
        assertThat(props.baseUrl()).isEqualTo("https://api.typecast.ai");
        assertThat(props.model()).isEqualTo("ssfm-v30");
        assertThat(props.language()).isEqualTo("kor");
        assertThat(props.resolveVoiceId("지유")).isEqualTo("tc_jiyu");
        assertThat(props.resolveVoiceId("민수")).isEqualTo("tc_minsu");
        assertThat(props.resolveVoiceId(null)).isEqualTo("tc_default");
        assertThat(props.resolveVoiceId("하늘")).isEqualTo("tc_default");
        assertThat(props.hasAllVoices()).isTrue();
        assertThat(props.volume()).isEqualTo(200);
        assertThat(props.audioPitch()).isEqualTo(-12);
        assertThat(props.audioTempo()).isEqualTo(0.5);
        assertThat(props.timeoutSeconds()).isEqualTo(6);
        assertThat(props.toString())
                .contains("apiKeyConfigured=true")
                .doesNotContain("tc-secret-123");

        TypecastProperties unconfigured = new TypecastProperties(
                "   ", null, null, null, "tc_default", null, null, null, null, null, 10
        );
        assertThat(unconfigured.isConfigured()).isFalse();

        // 안내 보이스가 비어도 안내를 민수·지유 목소리로 대신하지 않는다
        TypecastProperties noGuideVoice = new TypecastProperties(
                "tc-key", null, null, null, "", "tc_minsu", "tc_jiyu", null, null, null, 6
        );
        assertThat(noGuideVoice.resolveVoiceId(null)).isNull();
        assertThat(noGuideVoice.resolveVoiceId("민수")).isEqualTo("tc_minsu");
        assertThat(noGuideVoice.hasAllVoices()).isFalse();

        // ssfm-v30 5감정 + output 스키마 검증
        Map<EmotionType, Object[]> expectedV3 = Map.of(
                EmotionType.HAPPY, new Object[]{"happy", 1.0, 0.98},
                EmotionType.SAD, new Object[]{"sad", 1.0, 0.90},
                EmotionType.ANGRY, new Object[]{"angry", 0.8, 0.95},
                EmotionType.SURPRISED, new Object[]{"toneup", 1.0, 0.98},
                EmotionType.NEUTRAL, new Object[]{"normal", 1.0, 0.5}
        );
        for (Map.Entry<EmotionType, Object[]> entry : expectedV3.entrySet()) {
            Map<String, Object> body = TypecastTtsClient.buildRequestBody(
                    "  안녕 친구야!  ", "tc_jiyu", props, entry.getKey(), false
            );
            assertThat(body)
                    .containsEntry("voice_id", "tc_jiyu")
                    .containsEntry("text", "안녕 친구야!")
                    .containsEntry("model", "ssfm-v30")
                    .containsEntry("language", "kor");
            @SuppressWarnings("unchecked")
            Map<String, Object> prompt = (Map<String, Object>) body.get("prompt");
            assertThat(prompt)
                    .containsEntry("emotion_type", "preset")
                    .containsEntry("emotion_preset", entry.getValue()[0])
                    .containsEntry("emotion_intensity", entry.getValue()[1]);
            @SuppressWarnings("unchecked")
            Map<String, Object> output = (Map<String, Object>) body.get("output");
            assertThat(output)
                    .containsEntry("volume", 200)
                    .containsEntry("audio_pitch", -12)
                    .containsEntry("audio_tempo", entry.getValue()[2])
                    .containsEntry("audio_format", "mp3");
        }

        // ssfm-v21: SURPRISED -> happy, emotion_type 미포함
        TypecastProperties v21Props = new TypecastProperties(
                "tc-key", null, "ssfm-v21", "kor", "tc_default", null, null, 100, 0, 0.95, 10
        );
        Map<String, Object> v21Body = TypecastTtsClient.buildRequestBody(
                "우와!", "tc_default", v21Props, EmotionType.SURPRISED, false
        );
        @SuppressWarnings("unchecked")
        Map<String, Object> v21Prompt = (Map<String, Object>) v21Body.get("prompt");
        assertThat(v21Prompt)
                .doesNotContainKey("emotion_type")
                .containsEntry("emotion_preset", "happy")
                .containsEntry("emotion_intensity", 1.0);
    }

    @Test
    void retriesOnceWithNormalPresetOn4xxAndReturnsTextOnlyOnUnconfiguredOr5xx() {
        RestClient unusedClient = RestClient.create("https://api.typecast.ai");
        TypecastProperties configuredProps = new TypecastProperties(
                "tc-key", null, "ssfm-v30", "kor", "tc_default", "tc_minsu", "tc_jiyu", 100, 0, 0.95, 5
        );
        GmsAiProperties mockGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, 5, 60, true, false
        );
        GmsAiProperties liveGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, 5, 60, false, false
        );

        // Mock 모드
        TypecastTtsClient mockModeClient = new TypecastTtsClient(
                unusedClient, configuredProps, mockGms, executor
        );
        assertThat(mockModeClient.synthesizeFriendlyFeedback("안녕", "지유", EmotionType.HAPPY))
                .contains("MOCK_MP3_FEEDBACK".getBytes(StandardCharsets.UTF_8));

        // 미설정 시 다른 TTS로 바꾸지 않고 텍스트만 반환
        TypecastProperties unconfiguredProps = new TypecastProperties(
                "", null, null, null, "", "", "", null, null, null, 5
        );
        TypecastTtsClient unconfiguredClient = new TypecastTtsClient(
                unusedClient, unconfiguredProps, liveGms, executor
        );
        assertThat(unconfiguredClient.voiceKeyFor("지유")).isEqualTo("default");
        assertThat(unconfiguredClient.synthesizeFriendlyFeedback("안녕", "지유", EmotionType.HAPPY))
                .isEmpty();

        // 4xx 프리셋 미지원(toneup) -> 동일 보이스 normal 프리셋 1회 자동 재시도 성공
        AtomicInteger callCount = new AtomicInteger(0);
        List<String> capturedBodies = new ArrayList<>();
        RestClient presetRetryClient = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        capturedBodies.add(getBodyAsString());
                        int attempt = callCount.incrementAndGet();
                        if (attempt == 1) {
                            var resp = new MockClientHttpResponse(
                                    "{\"detail\":\"unsupported preset\"}".getBytes(StandardCharsets.UTF_8),
                                    HttpStatus.UNPROCESSABLE_CONTENT
                            );
                            resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                            return resp;
                        }
                        var resp = new MockClientHttpResponse(
                                "TYPECAST_NORMAL_OK".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.OK
                        );
                        resp.getHeaders().setContentType(MediaType.valueOf("audio/mp3"));
                        return resp;
                    }
                })
                .build();
        TypecastTtsClient retryTts = new TypecastTtsClient(
                presetRetryClient, configuredProps, liveGms, executor
        );
        assertThat(retryTts.synthesizeFriendlyFeedback("깜짝 놀랐지?", "지유", EmotionType.SURPRISED))
                .contains("TYPECAST_NORMAL_OK".getBytes(StandardCharsets.UTF_8));
        assertThat(callCount.get()).isEqualTo(2);
        assertThat(capturedBodies.get(0)).contains("\"emotion_preset\":\"toneup\"");
        assertThat(capturedBodies.get(1)).contains("\"emotion_preset\":\"normal\"");

        // 401 인증 오류 시 normal 프리셋 재시도 없이 즉시 텍스트만 반환 (Typecast 1회만 호출)
        AtomicInteger unauthorizedCalls = new AtomicInteger(0);
        RestClient unauthorizedClient = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        unauthorizedCalls.incrementAndGet();
                        var resp = new MockClientHttpResponse(
                                "{\"detail\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.UNAUTHORIZED
                        );
                        resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                        return resp;
                    }
                })
                .build();
        TypecastTtsClient unauthorizedTts = new TypecastTtsClient(
                unauthorizedClient, configuredProps, liveGms, executor
        );
        assertThat(unauthorizedTts.synthesizeFriendlyFeedback("반가워!", "지유", EmotionType.HAPPY))
                .isEmpty();
        assertThat(unauthorizedCalls.get()).isEqualTo(1);

        // 500 장애 시 텍스트만 반환
        RestClient failingClient = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        var resp = new MockClientHttpResponse(
                                "{\"error\":\"upstream\"}".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.INTERNAL_SERVER_ERROR
                        );
                        resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                        return resp;
                    }
                })
                .build();
        TypecastTtsClient failingTts = new TypecastTtsClient(
                failingClient, configuredProps, liveGms, executor
        );
        assertThat(failingTts.voiceKeyFor("민수")).isEqualTo("tc_minsu");
        assertThat(failingTts.synthesizeFriendlyFeedback("힘내!", "민수", EmotionType.SAD))
                .isEmpty();
    }

    @Test
    void speaksCallGuideWithDefaultVoiceAndFeedbackWithEachNpcVoice() {
        TypecastProperties props = new TypecastProperties(
                "tc-key", null, "ssfm-v30", "kor", "tc_default", "tc_minsu", "tc_jiyu", 100, 0, 0.95, 6
        );
        GmsAiProperties liveGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, 5, 60, false, false
        );
        // 요청에 담긴 보이스 ID를 그대로 오디오로 돌려준다
        List<String> bodies = java.util.Collections.synchronizedList(new ArrayList<>());
        RestClient echoVoiceClient = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        String body = getBodyAsString();
                        bodies.add(body);
                        String voice = body.replaceAll("(?s).*\"voice_id\":\"([^\"]+)\".*", "$1");
                        var resp = new MockClientHttpResponse(voice.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
                        resp.getHeaders().setContentType(MediaType.valueOf("audio/mp3"));
                        return resp;
                    }
                })
                .build();
        CoachingAudioCache cache = new CoachingAudioCache(
                new TypecastTtsClient(echoVoiceClient, props, liveGms, executor), new SessionDraftCache(), executor
        );

        for (Map.Entry<String, String> npc : Map.of("민수", "tc_minsu", "지유", "tc_jiyu").entrySet()) {
            String name = npc.getKey();
            assertThat(voiceOf(cache.getExpressionOkPrefix(true, name))).isEqualTo(npc.getValue());
            assertThat(voiceOf(cache.getSpeechOkPrefix(true, name))).isEqualTo(npc.getValue());
            assertThat(voiceOf(cache.getSpeechRetryNudgeClip(EmotionType.SAD, true, name))).isEqualTo(npc.getValue());
            assertThat(voiceOf(cache.getExpressionCoachingClip(ExpressionCue.RAISE_MOUTH_CORNERS, true, name)))
                    .isEqualTo(npc.getValue());
            assertThat(voiceOf(cache.getExpressionCoachingClip(ExpressionCue.FACE_NOT_VISIBLE, true, name)))
                    .isEqualTo("tc_default");

            List<FeedbackAudioClip> pack = cache.getGlobalCoachingPack(name);
            assertThat(pack).hasSize(8).allSatisfy(clip -> assertThat(voiceOf(clip)).isEqualTo(
                    clip.text().equals(ExpressionCue.FACE_NOT_VISIBLE.koreanHint()) ? "tc_default" : npc.getValue()
            ));
        }
        assertThat(voiceOf(cache.getExceptionGuideClip("EXCEPTION_NO_FACE", "EXCEPTION_NO_FACE", "얼굴이 안 보여!", true)))
                .isEqualTo("tc_default");

        // 안내 음성은 NPC끼리 공유하므로 FACE_NOT_VISIBLE 문구는 한 번만 합성한다
        assertThat(bodies).filteredOn(body -> body.contains(ExpressionCue.FACE_NOT_VISIBLE.koreanHint())).hasSize(1);
    }

    private static String voiceOf(FeedbackAudioClip clip) {
        return new String(java.util.Base64.getDecoder().decode(clip.audioBase64()), StandardCharsets.UTF_8);
    }

    @Test
    void separatesGlobalCachePerNpcVoiceKeyAndSharesWhenDefault() {
        TtsClient distinctVoiceTts = mock(TtsClient.class);
        when(distinctVoiceTts.voiceKeyFor("지유")).thenReturn("tc_jiyu");
        when(distinctVoiceTts.voiceKeyFor("민수")).thenReturn("tc_minsu");
        when(distinctVoiceTts.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("AUDIO".getBytes(StandardCharsets.UTF_8)));

        CoachingAudioCache splitCache = new CoachingAudioCache(distinctVoiceTts, new SessionDraftCache(), executor);
        splitCache.getExpressionOkPrefix(true, "지유");
        splitCache.getExpressionOkPrefix(true, "지유");
        splitCache.getExpressionOkPrefix(true, "민수");

        verify(distinctVoiceTts, times(1)).synthesizeFriendlyFeedback(
                anyString(), org.mockito.ArgumentMatchers.eq("지유"), org.mockito.ArgumentMatchers.isNull()
        );
        verify(distinctVoiceTts, times(1)).synthesizeFriendlyFeedback(
                anyString(), org.mockito.ArgumentMatchers.eq("민수"), org.mockito.ArgumentMatchers.isNull()
        );

        TtsClient sharedVoiceTts = mock(TtsClient.class);
        when(sharedVoiceTts.voiceKeyFor(any())).thenReturn("default");
        when(sharedVoiceTts.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("AUDIO".getBytes(StandardCharsets.UTF_8)));

        CoachingAudioCache sharedCache = new CoachingAudioCache(sharedVoiceTts, new SessionDraftCache(), executor);
        sharedCache.getExpressionOkPrefix(true, "지유");
        sharedCache.getExpressionOkPrefix(true, "민수");

        verify(sharedVoiceTts, times(1)).synthesizeFriendlyFeedback(anyString(), any(), any());
    }

    @Test
    void evictsFailedFutureFromGlobalCacheSoNextRequestRecovers() {
        TtsClient flakyTts = mock(TtsClient.class);
        when(flakyTts.voiceKeyFor(any())).thenReturn("default");
        when(flakyTts.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenThrow(new IllegalStateException("temporary boom"))
                .thenReturn(Optional.of("RECOVERED".getBytes(StandardCharsets.UTF_8)));

        CoachingAudioCache cache = new CoachingAudioCache(flakyTts, new SessionDraftCache(), executor);
        FeedbackAudioClip first = cache.getExpressionOkPrefix(true, "지유");
        assertThat(first.audioBase64()).isNull();
        assertThat(first.text()).isNotBlank();

        FeedbackAudioClip second = cache.getExpressionOkPrefix(true, "지유");
        assertThat(second.audioBase64()).isNotBlank();
    }

    @Test
    void capsTypecastConcurrencyAtTwoAndDoesNotCacheFailedSynthesis() throws Exception {
        TypecastProperties configuredProps = new TypecastProperties(
                "tc-key", null, "ssfm-v30", "kor", "tc_default", "tc_minsu", "tc_jiyu", 100, 0, 0.95, 6
        );
        GmsAiProperties liveGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, 5, 60, false, false
        );

        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxInFlight = new AtomicInteger(0);
        RestClient slowClient = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        int cur = inFlight.incrementAndGet();
                        maxInFlight.accumulateAndGet(cur, Math::max);
                        try {
                            Thread.sleep(60);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        } finally {
                            inFlight.decrementAndGet();
                        }
                        var resp = new MockClientHttpResponse(
                                "TYPECAST_OK".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.OK
                        );
                        resp.getHeaders().setContentType(MediaType.valueOf("audio/mp3"));
                        return resp;
                    }
                })
                .build();
        TypecastTtsClient limitedClient = new TypecastTtsClient(
                slowClient, configuredProps, liveGms, executor
        );
        List<java.util.concurrent.CompletableFuture<Optional<byte[]>>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int idx = i;
            tasks.add(java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> limitedClient.synthesizeFriendlyFeedback("안녕 " + idx, "지유", EmotionType.HAPPY),
                    executor
            ));
        }
        for (var task : tasks) {
            assertThat(task.join()).contains("TYPECAST_OK".getBytes(StandardCharsets.UTF_8));
        }
        assertThat(maxInFlight.get()).isBetween(1, 2);

        // Typecast 500 -> 음성 없이 반환하고 캐시하지 않아, 복구 후 Typecast 음성이 캐시됨
        AtomicInteger calls = new AtomicInteger(0);
        RestClient flakyTypecastRest = RestClient.builder()
                .baseUrl("https://api.typecast.ai")
                .requestFactory((uri, method) -> new MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        if (calls.incrementAndGet() == 1) {
                            var resp = new MockClientHttpResponse(
                                    "{\"error\":\"upstream\"}".getBytes(StandardCharsets.UTF_8),
                                    HttpStatus.INTERNAL_SERVER_ERROR
                            );
                            resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                            return resp;
                        }
                        var resp = new MockClientHttpResponse(
                                "TYPECAST_RECOVERED".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.OK
                        );
                        resp.getHeaders().setContentType(MediaType.valueOf("audio/mp3"));
                        return resp;
                    }
                })
                .build();
        TypecastTtsClient flakyTypecastClient = new TypecastTtsClient(
                flakyTypecastRest, configuredProps, liveGms, executor
        );
        CoachingAudioCache cache = new CoachingAudioCache(flakyTypecastClient, new SessionDraftCache(), executor);

        String recoveredB64 = java.util.Base64.getEncoder().encodeToString("TYPECAST_RECOVERED".getBytes(StandardCharsets.UTF_8));

        FeedbackAudioClip first = cache.getExpressionOkPrefix(true, "지유");
        FeedbackAudioClip second = cache.getExpressionOkPrefix(true, "지유");
        FeedbackAudioClip third = cache.getExpressionOkPrefix(true, "지유");

        assertThat(first.audioBase64()).isNull();
        assertThat(second.audioBase64()).isEqualTo(recoveredB64);
        assertThat(third.audioBase64()).isEqualTo(recoveredB64);
        assertThat(calls.get()).isEqualTo(2);
    }
}
