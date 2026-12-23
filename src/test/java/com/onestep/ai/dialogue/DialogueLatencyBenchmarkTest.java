package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.fallback.SessionDialogueDraft;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 1번(출력 50% 다이어트) + 3번(System/User 분리 + reasoning_effort none/minimal + json_object)
 * 적용 시 gpt-6.1-sol vs gpt-4.1 실제 SSAFY GMS 응답 시간·퀄리티 비교.
 */
@SpringBootTest(properties = "ai.gms.mock-enabled=false")
@EnabledIfSystemProperty(named = "runLiveTests", matches = "true")
class DialogueLatencyBenchmarkTest {

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private DialoguePromptBuilder promptBuilder;

    @Autowired
    private DialogueDraftValidator draftValidator;

    @Autowired
    private LightweightRagSelector ragSelector;

    @Test
    void comparesOnePlusThreeBetweenGpt61SolAndGpt41() {
        assertThat(properties.isApiKeyConfigured())
                .as(".env에 GMS_API_KEY가 설정되어 있어야 합니다.")
                .isTrue();

        PlaceCode placeCode = PlaceCode.PLAYGROUND;
        String npcName = "민수";
        String npcPersonality = "놀이터에서 노는 걸 좋아하는 다정한 또래 친구";
        TopicCandidate topic = new TopicCandidate(
                3L,
                placeCode,
                "미끄럼틀 차례 지키기",
                EmotionType.ANGRY,
                "놀이터에서 미끄럼틀을 기다리는데 친구가 줄 앞으로 옵니다. 속상한 마음을 차분히 말하고 차례를 함께 확인해 봅니다.",
                "차례 기다리기",
                2,
                false
        );
        ChildProfileContext profile = new ChildProfileContext(
                1L, "하늘", 8, 2, "공룡, 그네",
                EmotionType.ANGRY, "함께 화내주기",
                List.of(1L), List.of("모래성 무너진 날"),
                "CLOUDY", 19.5
        );

        List<RagDocumentInput> ragDocs = ragSelector.selectTopDocuments(
                List.of(), placeCode, topic.targetSkill(), topic.npcEmotion(), 3
        );
        String ragContext = ragSelector.formatForPrompt(ragDocs);

        SystemMessage sys = SystemMessage.from(promptBuilder.buildDraftSystemPrompt(2));
        UserMessage usr = UserMessage.from(promptBuilder.buildDraftUserPrompt(
                placeCode, npcName, npcPersonality, topic, profile, ragContext
        ));

        System.out.println("============================================================");
        System.out.println("[PREVIOUS] gpt-6.1-sol(default)=10034ms TIMEOUT | gpt-6.1-sol(diet)=20125ms TIMEOUT | gpt-4.1(diet)=3744ms");
        System.out.println("============================================================");

        // 1) gpt-6.1-sol + 1+3 (reasoningEffort="none", json_object, System/User 분리)
        ChatModel gpt61None = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName("gpt-6.1-sol")
                .reasoningEffort("none")
                .responseFormat("json_object")
                .timeout(Duration.ofSeconds(15))
                .maxRetries(0)
                .build();
        boolean rejectedNone = runSplitBenchmark("BENCH_1_3_GPT61_NONE", "gpt-6.1-sol(none)", gpt61None, sys, usr, placeCode, topic.npcEmotion(), profile.commLevel());

        // "none" 미지원 시 "minimal"도 자동 검증
        if (rejectedNone) {
            ChatModel gpt61Minimal = OpenAiChatModel.builder()
                    .baseUrl(properties.baseUrl())
                    .apiKey(properties.apiKey())
                    .modelName("gpt-6.1-sol")
                    .reasoningEffort("minimal")
                    .responseFormat("json_object")
                    .timeout(Duration.ofSeconds(15))
                    .maxRetries(0)
                    .build();
            runSplitBenchmark("BENCH_1_3_GPT61_MINIMAL", "gpt-6.1-sol(minimal)", gpt61Minimal, sys, usr, placeCode, topic.npcEmotion(), profile.commLevel());
        }

        // 2) gpt-4.1 + 1+3 (json_object, System/User 분리)
        ChatModel gpt41 = OpenAiChatModel.builder()
                .baseUrl(properties.baseUrl())
                .apiKey(properties.apiKey())
                .modelName("gpt-4.1")
                .responseFormat("json_object")
                .timeout(Duration.ofSeconds(15))
                .maxRetries(0)
                .build();
        runSplitBenchmark("BENCH_1_3_GPT41", "gpt-4.1(system+json)", gpt41, sys, usr, placeCode, topic.npcEmotion(), profile.commLevel());
    }

    /**
     * @return non-timeout 에러로 거부되었으면 true (예: reasoningEffort 파라미터 미지원 시 minimal 폴백 테스트)
     */
    private boolean runSplitBenchmark(
            String tag,
            String modelLabel,
            ChatModel model,
            SystemMessage sys,
            UserMessage usr,
            PlaceCode placeCode,
            EmotionType emotion,
            int commLevel
    ) {
        long start = System.nanoTime();
        try {
            String raw = model.chat(sys, usr).aiMessage().text();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            Optional<SessionDialogueDraft> parsed = draftValidator.parseAndValidate(raw, placeCode, emotion, commLevel);

            System.out.println("[" + tag + "] model=" + modelLabel
                    + ", elapsedMs=" + elapsedMs
                    + ", rawChars=" + (raw != null ? raw.length() : 0)
                    + ", valid=" + parsed.isPresent()
                    + ", error=NONE");
            if (parsed.isPresent()) {
                for (DialogueTurn t : parsed.get().turns()) {
                    String choices = t.choices().stream()
                            .map(c -> c.text() + "(" + c.emoji() + ")")
                            .collect(Collectors.joining(" / "));
                    System.out.println("  T" + t.turnNo() + " (" + t.turnRole() + "): "
                            + t.npcLine() + " | [" + choices + "] | hint=" + t.hint());
                }
            } else {
                System.out.println("  rawSnippet=" + truncate(raw, 300));
            }
            return false;
        } catch (Exception ex) {
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            System.out.println("[" + tag + "] model=" + modelLabel
                    + ", elapsedMs=" + elapsedMs
                    + ", rawChars=0, valid=false"
                    + ", error=" + ex.getClass().getSimpleName() + ": " + truncate(msg, 200));
            boolean isTimeout = msg.toLowerCase().contains("timed out") || ex.getClass().getSimpleName().contains("Timeout");
            return !isTimeout;
        }
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "null";
        }
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= maxLen ? singleLine : singleLine.substring(0, maxLen) + "...";
    }
}
