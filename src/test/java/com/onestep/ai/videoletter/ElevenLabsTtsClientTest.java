package com.onestep.ai.videoletter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.config.ElevenLabsProperties;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.dialogue.SessionDraftCache;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;

class ElevenLabsTtsClientTest {

    private final Executor executor = Executors.newVirtualThreadPerTaskExecutor();

    @Test
    void routesVoiceByNpcMasksApiKeyAndBuildsFlashRequestPayload() {
        ElevenLabsProperties props = new ElevenLabsProperties(
                "  'xi-secret-123'  ",
                null,
                null,
                null,
                "voice-default",
                "voice-minsu",
                "voice-jiyu",
                0.0,
                0.8,
                null,
                0.5, // 범위 하한(0.7)으로 클램핑
                0
        );

        assertThat(props.isConfigured()).isTrue();
        assertThat(props.modelId()).isEqualTo("eleven_flash_v2_5");
        assertThat(props.outputFormat()).isEqualTo("mp3_44100_128");
        assertThat(props.resolveVoiceId("지유")).isEqualTo("voice-jiyu");
        assertThat(props.resolveVoiceId("민수")).isEqualTo("voice-minsu");
        assertThat(props.resolveVoiceId("하늘")).isEqualTo("voice-default");
        assertThat(props.stability()).isEqualTo(0.0);
        assertThat(props.similarityBoost()).isEqualTo(0.8);
        assertThat(props.style()).isEqualTo(0.0);
        assertThat(props.speed()).isEqualTo(0.7);
        assertThat(props.timeoutSeconds()).isEqualTo(8);
        assertThat(props.toString())
                .contains("apiKeyConfigured=true")
                .doesNotContain("xi-secret-123");

        ElevenLabsProperties unconfigured = new ElevenLabsProperties(
                "   ", null, null, null, "voice-default", null, null, null, null, null, null, 8
        );
        assertThat(unconfigured.isConfigured()).isFalse();

        Map<String, Object> body = ElevenLabsTtsClient.buildRequestBody("  안녕 친구야!  ", props);
        assertThat(body)
                .containsEntry("text", "안녕 친구야!")
                .containsEntry("model_id", "eleven_flash_v2_5")
                .containsEntry("language_code", "ko");
        @SuppressWarnings("unchecked")
        Map<String, Object> settings = (Map<String, Object>) body.get("voice_settings");
        assertThat(settings)
                .containsEntry("stability", 0.0)
                .containsEntry("similarity_boost", 0.8)
                .containsEntry("style", 0.0)
                .containsEntry("speed", 0.7);

        Map<EmotionType, double[]> expected = Map.of(
                EmotionType.HAPPY, new double[]{0.40, 0.98},
                EmotionType.SAD, new double[]{0.60, 0.88},
                EmotionType.ANGRY, new double[]{0.42, 0.94},
                EmotionType.SURPRISED, new double[]{0.38, 0.98},
                EmotionType.NEUTRAL, new double[]{0.55, 0.93}
        );
        for (Map.Entry<EmotionType, double[]> entry : expected.entrySet()) {
            Map<String, Object> emotionBody = ElevenLabsTtsClient.buildRequestBody("테스트", props, entry.getKey());
            @SuppressWarnings("unchecked")
            Map<String, Object> emotionSettings = (Map<String, Object>) emotionBody.get("voice_settings");
            assertThat(emotionSettings)
                    .containsEntry("stability", entry.getValue()[0])
                    .containsEntry("speed", entry.getValue()[1])
                    .containsEntry("similarity_boost", 0.8)
                    .containsEntry("style", 0.0);
        }
    }

    @Test
    void returnsMockInMockModeAndFallsBackToOpenAiWhenUnconfiguredOrFailing() {
        OpenAiTtsClient openAiFallback = mock(OpenAiTtsClient.class);
        when(openAiFallback.synthesizeFriendlyFeedback(anyString(), any(), any()))
                .thenReturn(Optional.of("OPENAI_FALLBACK".getBytes(StandardCharsets.UTF_8)));

        RestClient unusedClient = RestClient.create("https://api.elevenlabs.io/v1");
        ElevenLabsProperties configuredProps = new ElevenLabsProperties(
                "xi-key", null, null, null, "voice-default", "voice-minsu", "voice-jiyu", 0.5, 0.75, 0.0, 0.95, 5
        );
        GmsAiProperties mockGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, null, 5, 60, true, false
        );

        ElevenLabsTtsClient mockModeClient = new ElevenLabsTtsClient(
                unusedClient, configuredProps, mockGms, openAiFallback, executor
        );
        assertThat(mockModeClient.synthesizeFriendlyFeedback("안녕", "지유", EmotionType.HAPPY))
                .contains("MOCK_MP3_FEEDBACK".getBytes(StandardCharsets.UTF_8));
        verify(openAiFallback, never()).synthesizeFriendlyFeedback(anyString(), any(), any());

        // 미설정 시 OpenAI TTS 자동 폴백
        ElevenLabsProperties unconfiguredProps = new ElevenLabsProperties(
                "", null, null, null, "", "", "", null, null, null, null, 5
        );
        GmsAiProperties liveGms = new GmsAiProperties(
                "gms-key", null, null, null, null, null, null, null, 5, 60, false, false
        );
        ElevenLabsTtsClient unconfiguredClient = new ElevenLabsTtsClient(
                unusedClient, unconfiguredProps, liveGms, openAiFallback, executor
        );
        assertThat(unconfiguredClient.voiceKeyFor("지유")).isEqualTo("default");
        assertThat(unconfiguredClient.synthesizeFriendlyFeedback("안녕", "지유", EmotionType.HAPPY))
                .contains("OPENAI_FALLBACK".getBytes(StandardCharsets.UTF_8));
        verify(openAiFallback, times(1)).synthesizeFriendlyFeedback("안녕", "지유", EmotionType.HAPPY);

        // 호출 실패 시 OpenAI TTS 자동 폴백
        RestClient failingClient = RestClient.builder()
                .baseUrl("https://api.elevenlabs.io/v1")
                .requestFactory((uri, method) -> new org.springframework.mock.http.client.MockClientHttpRequest(method, uri) {
                    @Override
                    protected ClientHttpResponse executeInternal() {
                        var resp = new org.springframework.mock.http.client.MockClientHttpResponse(
                                "{\"error\":\"upstream\"}".getBytes(StandardCharsets.UTF_8),
                                HttpStatus.INTERNAL_SERVER_ERROR
                        );
                        resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                        return resp;
                    }
                })
                .build();
        ElevenLabsTtsClient failingTts = new ElevenLabsTtsClient(
                failingClient, configuredProps, liveGms, openAiFallback, executor
        );
        assertThat(failingTts.voiceKeyFor("민수")).isEqualTo("voice-minsu");
        assertThat(failingTts.synthesizeFriendlyFeedback("힘내!", "민수", EmotionType.SAD))
                .contains("OPENAI_FALLBACK".getBytes(StandardCharsets.UTF_8));
        verify(openAiFallback, times(1)).synthesizeFriendlyFeedback("힘내!", "민수", EmotionType.SAD);
    }

    @Test
    void separatesGlobalCachePerNpcVoiceKeyAndSharesWhenDefault() {
        TtsClient distinctVoiceTts = mock(TtsClient.class);
        when(distinctVoiceTts.voiceKeyFor("지유")).thenReturn("voice-jiyu");
        when(distinctVoiceTts.voiceKeyFor("민수")).thenReturn("voice-minsu");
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
}
