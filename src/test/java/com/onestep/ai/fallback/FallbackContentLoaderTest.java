package com.onestep.ai.fallback;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.dialogue.DialogueDraftValidator;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FallbackContentLoaderTest {

    private static final List<String> FORBIDDEN_PHRASES = List.of("틀렸어", "틀렸다", "오답이야", "못 맞혔");

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final FallbackContentLoader loader = new FallbackContentLoader(jsonMapper);

    @Test
    void loadsPlaygroundAndBakeryDefaultsMatchingSpec() {
        assertValidDefaultDraft(loader.loadFromClasspath(PlaceCode.PLAYGROUND), PlaceCode.PLAYGROUND, 2);
        assertValidDefaultDraft(loader.loadFromClasspath(PlaceCode.BAKERY), PlaceCode.BAKERY, 2);
    }

    @Test
    void prefersValidDbDefaultContentJsonWhenProvided() {
        String customDbJson = """
                {
                  "placeCode": "PLAYGROUND",
                  "topicEmotion": "SAD",
                  "turns": [
                    {
                      "turnNo": 1,
                      "turnRole": "EMOTION",
                      "npcLine": "모래성이 무너져서 속상해.",
                      "hint": "내 슬픈 표정을 봐줄래?",
                      "choices": [
                        {"index": 1, "text": "슬퍼 보여", "emoji": "😢", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "맞아, 조금 슬퍼."},
                        {"index": 2, "text": "기뻐 보여", "emoji": "😄", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "웃고 있지 않아~"},
                        {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "천천히 봐도 괜찮아!"}
                      ]
                    },
                    {
                      "turnNo": 2,
                      "turnRole": "SITUATION",
                      "npcLine": "모래성이 무너져서 왜 속상할까?",
                      "hint": "열심히 쌓았기 때문이야.",
                      "choices": [
                        {"index": 1, "text": "모래성이 무너져서", "emoji": "🏖️", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "응, 열심히 만들었거든."},
                        {"index": 2, "text": "잠이 와서", "emoji": "😴", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "졸린 건 아니야~"},
                        {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "방금 모래성이 무너졌다고 했어."}
                      ]
                    },
                    {
                      "turnNo": 3,
                      "turnRole": "REACTION",
                      "npcLine": "속상한 나한테 무슨 말을 해줄래?",
                      "hint": "따뜻한 위로 말을 골라봐.",
                      "choices": [
                        {"index": 1, "text": "괜찮아, 다시 만들자", "emoji": "🤝", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "고마워! 같이 만들자."},
                        {"index": 2, "text": "모르겠네", "emoji": "🙃", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "다시 한 번 생각해 볼까?"},
                        {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아라고 말해주면 힘이 날 거야."}
                      ]
                    },
                    {
                      "turnNo": 4,
                      "turnRole": "CLOSING",
                      "npcLine": "이제 영상편지로 인사할까?",
                      "hint": null,
                      "choices": [
                        {"index": 1, "text": "영상편지 보내기", "emoji": "📹", "isCorrect": null, "isUnknown": false, "choiceType": "COOPERATIVE", "closingChoice": "VIDEO_LETTER", "npcReaction": "좋아!"},
                        {"index": 2, "text": "종료", "emoji": "👋", "isCorrect": null, "isUnknown": false, "choiceType": "POLITE_REFUSAL", "closingChoice": "QUIT", "npcReaction": "다음에 보자!"}
                      ]
                    }
                  ]
                }
                """;

        SessionDialogueDraft draft = loader.load(PlaceCode.PLAYGROUND, customDbJson);

        assertThat(draft.fallback()).isTrue();
        assertThat(draft.topicEmotion()).isEqualTo(EmotionType.SAD);
        assertThat(draft.turns().getFirst().npcLine()).contains("모래성");
    }

    @Test
    void fallsBackToClasspathWhenDbJsonIsBroken() {
        SessionDialogueDraft draft = loader.load(PlaceCode.BAKERY, "{broken-json");

        assertValidDefaultDraft(draft, PlaceCode.BAKERY, 2);
    }

    @Test
    void adaptsFallbackDraftToCommLevel1And3() {
        SessionDialogueDraft l1Playground = loader.load(PlaceCode.PLAYGROUND, null, 1);
        assertValidDefaultDraft(l1Playground, PlaceCode.PLAYGROUND, 1);
        for (int i = 0; i < 3; i++) {
            DialogueChoice correct = l1Playground.turns().get(i).choices().stream()
                    .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                    .findFirst()
                    .orElseThrow();
            assertThat(correct.text().split("\\s+").length)
                    .isLessThanOrEqualTo(DialogueDraftValidator.maxChoiceWordsForLevel(1));
        }

        SessionDialogueDraft l3Bakery = loader.load(PlaceCode.BAKERY, null, 3);
        assertValidDefaultDraft(l3Bakery, PlaceCode.BAKERY, 3);
        assertThat(l3Bakery.turns().get(1).npcLine()).contains("생일");
        DialogueChoice l3Correct = l3Bakery.turns().get(1).choices().stream()
                .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                .findFirst()
                .orElseThrow();
        assertThat(l3Correct.text().split("\\s+").length)
                .isBetween(4, 7);
    }

    private void assertValidDefaultDraft(SessionDialogueDraft draft, PlaceCode expectedPlace, int commLevel) {
        assertThat(draft.fallback()).isTrue();
        assertThat(draft.placeCode()).isEqualTo(expectedPlace);
        assertThat(draft.turns()).hasSize(4);

        assertThat(draft.turns().get(0).turnRole()).isEqualTo(TurnRole.EMOTION);
        assertThat(draft.turns().get(1).turnRole()).isEqualTo(TurnRole.SITUATION);
        assertThat(draft.turns().get(2).turnRole()).isEqualTo(TurnRole.REACTION);
        assertThat(draft.turns().get(3).turnRole()).isEqualTo(TurnRole.CLOSING);

        int maxSentences = DialogueDraftValidator.maxSentencesForLevel(commLevel);
        int maxLineLen = DialogueDraftValidator.maxLineLengthForLevel(commLevel);

        for (int i = 0; i < 3; i++) {
            DialogueTurn turn = draft.turns().get(i);
            assertThat(DialogueDraftValidator.countSentences(turn.npcLine())).isBetween(1, maxSentences);
            assertThat(turn.npcLine().length()).isLessThanOrEqualTo(maxLineLen);
            assertThat(turn.choices()).hasSize(3);
            assertThat(turn.choices().stream().filter(DialogueChoice::isUnknown).count()).isEqualTo(1);
            assertThat(turn.choices().stream().filter(c -> Boolean.TRUE.equals(c.isCorrect())).count()).isEqualTo(1);
            assertThat(turn.choices()).allSatisfy(choice -> {
                assertThat(choice.emoji()).isNotBlank();
                assertThat(choice.npcReaction()).isNotBlank();
                for (String forbidden : FORBIDDEN_PHRASES) {
                    assertThat(choice.npcReaction()).doesNotContain(forbidden);
                }
            });
        }

        DialogueTurn closing = draft.turns().get(3);
        assertThat(DialogueDraftValidator.countSentences(closing.npcLine())).isBetween(1, maxSentences);
        assertThat(closing.npcLine().length()).isLessThanOrEqualTo(maxLineLen);
        assertThat(closing.choices()).hasSize(2);
        assertThat(closing.choices()).allSatisfy(choice -> assertThat(choice.isCorrect()).isNull());
        assertThat(closing.choices().stream().map(DialogueChoice::closingChoice).toList())
                .containsExactly(ClosingChoice.VIDEO_LETTER, ClosingChoice.QUIT);
    }
}
