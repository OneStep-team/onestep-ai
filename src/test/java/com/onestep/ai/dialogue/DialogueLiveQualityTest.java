package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import com.onestep.ai.topic.TopicPromptSummarizerService;
import com.onestep.ai.topic.TopicSummarizeRequest;
import com.onestep.ai.topic.TopicSummarizeResponse;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 실제 SSAFY GMS 5단계 퀄리티 및 응답 시간(NF1303/NF1308) 확인용 옵트인 테스트 (~18 Credit).
 * ./gradlew test --no-daemon -DrunLiveTests=true --tests "*DialogueLiveQualityTest*"
 */
@SpringBootTest(properties = {"ai.gms.mock-enabled=false", "ai.gms.chat-model=gpt-4.1"})
@EnabledIfSystemProperty(named = "runLiveTests", matches = "true")
class DialogueLiveQualityTest {

    @Autowired
    private GmsAiProperties properties;

    @Autowired
    private DialogueSessionService dialogueSessionService;

    @Autowired
    private TopicPromptSummarizerService topicPromptSummarizerService;

    @Autowired
    private SessionDraftCache sessionDraftCache;

    @Test
    void verifiesLiveDraftGenerationTopicSummaryAndAsyncRefineLatencyAndQuality() throws Exception {
        assertThat(properties.isApiKeyConfigured())
                .as(".env에 GMS_API_KEY가 설정되어 있어야 합니다.")
                .isTrue();

        // 1. 보호자 프롬프트 요약 (gpt-6-luna, 1 Credit)
        TopicSummarizeResponse summary = topicPromptSummarizerService.summarize(new TopicSummarizeRequest(
                PlaceCode.PLAYGROUND,
                "아이가 놀이터에서 미끄럼틀 줄을 서다가 친구가 새치기했을 때 화가 나도 때리지 않고 말로 속상함을 표현하고 싶어요",
                EmotionType.ANGRY
        ));
        System.out.println("[LIVE_TOPIC_SUMMARY] elapsedMs=" + summary.elapsedMs()
                + ", fallback=" + summary.fallback()
                + ", title=" + summary.title()
                + ", emotion=" + summary.npcEmotion()
                + ", skill=" + summary.targetSkill()
                + ", situation=" + summary.situation());
        assertThat(summary.fallback()).isFalse();
        assertThat(summary.blocked()).isFalse();

        // 2. 4턴 Draft 생성 (gpt-6.1-sol, 20 Credit)
        long sessionId = 880_001L;
        CreateDraftResponse draftResp = dialogueSessionService.createDraft(new CreateDraftRequest(
                sessionId,
                PlaceCode.PLAYGROUND,
                "민수",
                "놀이터에서 노는 걸 좋아하는 다정한 또래 친구",
                new TopicCandidate(
                        3L,
                        PlaceCode.PLAYGROUND,
                        summary.title(),
                        summary.npcEmotion(),
                        summary.situation(),
                        summary.targetSkill(),
                        summary.difficulty(),
                        false
                ),
                List.of(),
                new ChildProfileContext(
                        1L, "하늘", 8, 2, "공룡, 그네",
                        EmotionType.ANGRY, "함께 화내주기",
                        List.of(1L), List.of("모래성 무너진 날"),
                        "CLOUDY", 19.5
                ),
                List.of(),
                null
        ));

        SessionDraftCache.CachedSessionDraft cached = sessionDraftCache.get(sessionId).orElseThrow();
        cached.awaitDraft(java.time.Duration.ofSeconds(15));
        System.out.println("[LIVE_DIALOGUE_DRAFT] model=gpt-4.1, elapsedMs=" + draftResp.elapsedMs()
                + ", within5s=" + (draftResp.elapsedMs() <= 5_000L)
                + ", fallback=" + draftResp.isFallback()
                + ", ragDocsUsed=" + draftResp.ragDocsUsed());
        cached.draft().turns().forEach(t -> {
            String choices = t.choices().stream()
                    .map(c -> c.text() + "(" + c.emoji() + ")")
                    .collect(Collectors.joining(" / "));
            System.out.println("  Turn " + t.turnNo() + " (" + t.turnRole() + "): "
                    + t.npcLine() + " | [" + choices + "] | hint=" + t.hint());
        });

        assertThat(draftResp.isFallback()).isFalse();
        assertThat(draftResp.elapsedMs()).isLessThan(10_000L);
        assertThat(cached.draft().turns()).hasSize(4);

        // 3. 오답 이벤트 선제 백그라운드 리파인 (gpt-6-luna, 1 Credit)
        long refineStart = System.nanoTime();
        RefineTurnResponse refineResp = dialogueSessionService.refineOnWrongOrUnknown(
                sessionId, new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null)
        );
        long syncRefineMs = (System.nanoTime() - refineStart) / 1_000_000L;
        assertThat(refineResp.refineTriggered()).isTrue();

        for (int i = 0; i < 45; i++) {
            if (cached.refinedTurns().containsKey(2)) {
                break;
            }
            Thread.sleep(100);
        }
        NextTurnResponse nextResp = dialogueSessionService.nextTurn(sessionId, new NextTurnRequest(1, 1, null));
        System.out.println("[LIVE_ASYNC_REFINE] syncReturnMs=" + syncRefineMs
                + ", refinedApplied=" + nextResp.refinedApplied()
                + ", refinedTurn2Line=" + nextResp.nextTurn().npcLine());
    }
}
