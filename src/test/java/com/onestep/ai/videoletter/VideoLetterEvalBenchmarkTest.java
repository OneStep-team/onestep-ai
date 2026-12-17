package com.onestep.ai.videoletter;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 초압축 2필드 Tier-2 발화 판정 JSON 기준 AI_EVAL_MODEL 후보(gpt-4o-mini vs gpt-6-luna vs gpt-4.1)
 * 속도 + 정확도(공감 발화 O / 엉뚱한 발화 X) 비교 벤치마크.
 */
@SpringBootTest(properties = "ai.gms.mock-enabled=false")
@EnabledIfSystemProperty(named = "runLiveTests", matches = "true")
class VideoLetterEvalBenchmarkTest {

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private VideoLetterPromptBuilder promptBuilder;

    @Autowired
    private VideoLetterResponseParser responseParser;

    @Test
    void benchmarksUltraCompactTwoFieldEvalAcrossThreeModels() {
        assertThat(properties.isApiKeyConfigured())
                .as(".env에 GMS_API_KEY가 설정되어 있어야 합니다.")
                .isTrue();

        SystemMessage sys = SystemMessage.from(promptBuilder.buildSystemPrompt());

        VideoLetterEvaluateRequest creativeEmpathyReq = new VideoLetterEvaluateRequest(
                701L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "오늘 지유 생일이라 딸기 케이크를 고르며 기쁜 상황", "감정 공감",
                EmotionType.HAPPY, 0.89, 82.0, true, ExpressionCue.NONE, null,
                "딸기 케이크 진짜 맛있겠다 나도 같이 먹고 싶어", null, null, null, false
        );

        VideoLetterEvaluateRequest offTopicReq = new VideoLetterEvaluateRequest(
                702L, 1, false, "지유", PlaceCode.BAKERY, 2, EmotionType.HAPPY,
                "생일 케이크 사는 날", "오늘 지유 생일이라 딸기 케이크를 고르며 기쁜 상황", "감정 공감",
                EmotionType.HAPPY, 0.89, 82.0, true, ExpressionCue.NONE, null,
                "오늘 점심 급식 반찬이 뭐였더라?", null, null, null, false
        );

        UserMessage creativeUsr = System.nanoTime() > 0 ? UserMessage.from(promptBuilder.buildUserPrompt(
                creativeEmpathyReq, true, ExpressionCue.NONE, creativeEmpathyReq.speechText()
        )) : null;
        UserMessage offTopicUsr = UserMessage.from(promptBuilder.buildUserPrompt(
                offTopicReq, true, ExpressionCue.NONE, offTopicReq.speechText()
        ));

        ChatModel gpt4oMini = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName("gpt-4o-mini")
                .responseFormat("json_object")
                .timeout(Duration.ofSeconds(10))
                .maxRetries(0)
                .build();

        ChatModel gpt6Luna = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName("gpt-6-luna")
                .timeout(Duration.ofSeconds(10))
                .maxRetries(0)
                .build();

        ChatModel gpt41 = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName("gpt-4.1")
                .responseFormat("json_object")
                .timeout(Duration.ofSeconds(10))
                .maxRetries(0)
                .build();

        runPair("GPT4O_MINI", "gpt-4o-mini", gpt4oMini, sys, creativeUsr, offTopicUsr);
        runPair("GPT6_LUNA", "gpt-6-luna", gpt6Luna, sys, creativeUsr, offTopicUsr);
        runPair("GPT41", "gpt-4.1", gpt41, sys, creativeUsr, offTopicUsr);
    }

    private void runPair(
            String tag,
            String modelName,
            ChatModel model,
            SystemMessage sys,
            UserMessage creativeUsr,
            UserMessage offTopicUsr
    ) {
        runSingle(tag + "_EMPATHY", modelName, model, sys, creativeUsr, true);
        runSingle(tag + "_OFFTOPIC", modelName, model, sys, offTopicUsr, false);
    }

    private void runSingle(
            String tag,
            String modelName,
            ChatModel model,
            SystemMessage sys,
            UserMessage usr,
            boolean expectedSpeechOk
    ) {
        long start = System.nanoTime();
        try {
            String raw = model.chat(sys, usr).aiMessage().text();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            Optional<VideoLetterResponseParser.ParsedEval> parsed = responseParser.parse(raw);

            System.out.println("[" + tag + "] model=" + modelName
                    + ", elapsedMs=" + elapsedMs
                    + ", valid=" + parsed.isPresent()
                    + ", expected=" + expectedSpeechOk
                    + ", actual=" + parsed.map(VideoLetterResponseParser.ParsedEval::isSpeechOk).orElse(null)
                    + ", reaction=" + parsed.map(VideoLetterResponseParser.ParsedEval::npcReaction).orElse(raw));
        } catch (Exception ex) {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            System.out.println("[" + tag + "] model=" + modelName
                    + ", elapsedMs=" + elapsedMs
                    + ", valid=false, error=" + ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }
}
