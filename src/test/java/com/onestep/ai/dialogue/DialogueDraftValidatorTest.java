package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.fallback.DialogueChoice;
import com.onestep.ai.fallback.SessionDialogueDraft;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DialogueDraftValidatorTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final DialogueDraftValidator validator =
            new DialogueDraftValidator(new ChildSafeJsonOutputGuardrail(jsonMapper), jsonMapper);

    private static final String VALID_DRAFT_JSON = """
            {
              "placeCode": "PLAYGROUND",
              "topicEmotion": "HAPPY",
              "turns": [
                {
                  "turnNo": 1,
                  "turnRole": "EMOTION",
                  "npcLine": "나 오늘 그네 타고 진짜 신났는데 내 표정이 어때?",
                  "hint": "내 입이 활짝 웃고 있어!",
                  "choices": [
                    {"index": 1, "text": "기뻐 보여", "emoji": "😄", "isCorrect": true, "npcReaction": "맞아! 정말 기뻐!"},
                    {"index": 2, "text": "슬퍼 보여", "emoji": "😢", "isCorrect": false, "npcReaction": "나 웃고 있어~"},
                    {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "npcReaction": "천천히 봐도 돼!"}
                  ]
                },
                {
                  "turnNo": 2,
                  "turnRole": "SITUATION",
                  "npcLine": "그네를 높이 올라가서 신났어. 내가 왜 기쁠까?",
                  "hint": "그네를 높이 탔기 때문이야.",
                  "choices": [
                    {"index": 1, "text": "그네를 높이 타서", "emoji": "🌟", "isCorrect": true, "npcReaction": "응! 정말 신났어!"},
                    {"index": 2, "text": "비가 와서", "emoji": "🌧️", "isCorrect": false, "npcReaction": "오늘은 비가 안 왔어~"},
                    {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "npcReaction": "방금 그네 이야기를 했어!"}
                  ]
                },
                {
                  "turnNo": 3,
                  "turnRole": "REACTION",
                  "npcLine": "신난 나한테 어떤 말을 해줄래?",
                  "hint": "멋지다고 칭찬해 보자!",
                  "choices": [
                    {"index": 1, "text": "우와 멋지다!", "emoji": "👏", "isCorrect": true, "npcReaction": "고마워! 기분이 더 좋아졌어!"},
                    {"index": 2, "text": "집에 갈래", "emoji": "🏠", "isCorrect": false, "npcReaction": "조금만 더 이야기하자!"},
                    {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "npcReaction": "기쁜 친구에게 축하 말을 해줘 봐!"}
                  ]
                },
                {
                  "turnNo": 4,
                  "turnRole": "CLOSING",
                  "npcLine": "고마워! 이제 얼굴 보고 같이 연습해 볼까?",
                  "hint": null,
                  "choices": [
                    {"index": 1, "text": "영상편지 보내기", "emoji": "📹", "isCorrect": null, "closingChoice": "VIDEO_LETTER", "npcReaction": "좋아! 화면에서 만나자!"},
                    {"index": 2, "text": "종료", "emoji": "👋", "isCorrect": null, "closingChoice": "QUIT", "npcReaction": "오늘 정말 즐거웠어!"}
                  ]
                }
              ]
            }
            """;

    @Test
    void validatesClean4TurnJsonAndForcesClosingIsCorrectNull() {
        Optional<SessionDialogueDraft> parsed =
                validator.parseAndValidate(VALID_DRAFT_JSON, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2);

        assertThat(parsed).isPresent();
        assertThat(parsed.get().turns()).hasSize(4);
        assertThat(parsed.get().turns().get(3).choices())
                .allSatisfy(c -> assertThat(c.isCorrect()).isNull());
    }

    @Test
    void rejectsForbiddenPhraseOrMissingUnknownChoice() {
        String forbidden = VALID_DRAFT_JSON.replace("나 웃고 있어~", "틀렸어! 다시 해봐.");
        assertThat(validator.parseAndValidate(forbidden, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2)).isEmpty();

        String noUnknown = VALID_DRAFT_JSON.replace("잘 모르겠어", "화나 보여").replace("\"isUnknown\": true", "\"isUnknown\": false");
        assertThat(validator.parseAndValidate(noUnknown, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2)).isEmpty();
    }

    @Test
    void inflatesCompact3TurnJsonWithAutoUnknownAndClosingChoices() {
        String compactJson = """
                {
                  "turns": [
                    {
                      "line": "하늘아! 나 지금 얼굴이 왜 이럴까?",
                      "hint": "내 찌푸린 눈썹을 한번 봐줄래?",
                      "ok": {"t": "화나 보여", "e": "😠", "r": "맞아, 조금 속상해서 화가 났어."},
                      "no": {"t": "기뻐 보여", "e": "😄", "r": "지금은 웃고 있는 게 아니야~"}
                    },
                    {
                      "line": "친구가 미끄럼틀 새치기를 했어. 왜 화났을까?",
                      "hint": "차례를 지키지 않았기 때문이야.",
                      "ok": {"t": "새치기를 해서", "e": "🛝", "r": "응, 먼저 기다리고 있었거든."},
                      "no": {"t": "날씨가 흐려서", "e": "☁️", "r": "날씨 때문은 아니야~"}
                    },
                    {
                      "line": "화난 나한테 어떤 말을 해줄래?",
                      "hint": "차례를 지키자고 따뜻하게 말해 보자.",
                      "ok": {"t": "많이 속상했겠다", "e": "💛", "r": "고마워! 네가 알아줘서 기분이 풀려."},
                      "no": {"t": "집에 갈래", "e": "🏠", "r": "잠깐 이야기만 더 들어줄래?"}
                    }
                  ],
                  "closingLine": "이제 화면에서 같이 표정 연습해 볼까?"
                }
                """;

        Optional<SessionDialogueDraft> inflated =
                validator.parseAndValidate(compactJson, PlaceCode.PLAYGROUND, EmotionType.ANGRY, 2);

        assertThat(inflated).isPresent();
        assertThat(inflated.get().turns()).hasSize(4);
        assertThat(inflated.get().turns().get(0).choices()).hasSize(3);
        assertThat(inflated.get().turns().get(0).choices().get(2).text()).isEqualTo("잘 모르겠어");
        assertThat(inflated.get().turns().get(0).choices().get(2).isUnknown()).isTrue();
        assertThat(inflated.get().turns().get(0).choices().get(2).index()).isEqualTo(3);
        assertThat(inflated.get().turns().get(0).choices().stream().filter(c -> Boolean.TRUE.equals(c.isCorrect())).count())
                .isEqualTo(1);
        assertThat(inflated.get().turns().get(3).choices()).hasSize(2);
        assertThat(inflated.get().turns().get(3).choices()).allSatisfy(c -> assertThat(c.isCorrect()).isNull());

        String forbiddenCompact = compactJson.replace("지금은 웃고 있는 게 아니야~", "틀렸어! 다시 해봐.");
        assertThat(validator.parseAndValidate(forbiddenCompact, PlaceCode.PLAYGROUND, EmotionType.ANGRY, 2))
                .isEmpty();
    }

    @Test
    void shufflesRegularChoicesBetweenIndex1And2WhileKeepingUnknownAtIndex3() {
        List<DialogueChoice> base = List.of(
                new DialogueChoice(1, "기뻐 보여", "😄", true, false, null, null, "맞아!"),
                new DialogueChoice(2, "슬퍼 보여", "😢", false, false, null, null, "아니야~"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, null, null, "천천히 봐")
        );

        Set<Integer> correctIndices = new HashSet<>();
        Random seeded = new Random(123L);
        for (int i = 0; i < 30; i++) {
            List<DialogueChoice> shuffled = DialogueDraftValidator.shuffleStandardChoices(base, seeded);
            assertThat(shuffled).hasSize(3);
            assertThat(shuffled.get(0).index()).isEqualTo(1);
            assertThat(shuffled.get(1).index()).isEqualTo(2);
            assertThat(shuffled.get(2).index()).isEqualTo(3);
            assertThat(shuffled.get(2).isUnknown()).isTrue();
            int correctIdx = shuffled.stream()
                    .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                    .map(DialogueChoice::index)
                    .findFirst()
                    .orElseThrow();
            correctIndices.add(correctIdx);
        }
        assertThat(correctIndices).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void rejectsExcessiveSentencesAndOversizedChoicesForCommLevel() {
        String threeSentences = VALID_DRAFT_JSON.replace(
                "나 오늘 그네 타고 진짜 신났는데 내 표정이 어때?",
                "안녕! 나 오늘 그네 탔어. 기분이 어때?"
        );
        assertThat(validator.parseAndValidate(threeSentences, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2))
                .isPresent();

        String fourSentences = VALID_DRAFT_JSON.replace(
                "나 오늘 그네 타고 진짜 신났는데 내 표정이 어때?",
                "안녕! 나 오늘 그네 탔어. 진짜 높이 올라갔거든. 기분이 어때?"
        );
        assertThat(validator.parseAndValidate(fourSentences, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 1))
                .isEmpty();
        assertThat(validator.parseAndValidate(fourSentences, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2))
                .isPresent();

        String fiveSentences = VALID_DRAFT_JSON.replace(
                "나 오늘 그네 타고 진짜 신났는데 내 표정이 어때?",
                "안녕! 나 오늘 그네 탔어. 진짜 높이 올라갔거든. 바람도 시원했어. 기분이 어때?"
        );
        assertThat(validator.parseAndValidate(fiveSentences, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 2))
                .isEmpty();

        String longChoiceJson = VALID_DRAFT_JSON.replace(
                "기뻐 보여",
                "오늘 날씨가 정말 좋아서 그런지 기분이 아주 기뻐 보여"
        );
        assertThat(validator.parseAndValidate(longChoiceJson, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 1))
                .isEmpty();
        assertThat(validator.parseAndValidate(longChoiceJson, PlaceCode.PLAYGROUND, EmotionType.HAPPY, 3))
                .isPresent();
    }

    private static String opening(String line, String ok, String no) {
        return """
                {"topic":{"title":"무너진 모래성","situation":"모래성이 무너진 날","targetSkill":"위로하기"},
                 "turns":[{"line":"%s","hint":"내 눈썹을 봐 줄래?","ok":{"t":"%s","e":"💛","r":"고마워!"},"no":{"t":"%s","e":"🤔","r":"음, 다시 볼래?"}}]}
                """.formatted(line, ok, no);
    }

    private Optional<DialogueDraftValidator.OpeningPayload> parseSad(String json, int level) {
        return validator.parseOpening(json, PlaceCode.PLAYGROUND, null, EmotionType.SAD, "위로하기", level);
    }

    @Test
    void replacesNonEmotionChoicesInFirstTurn() {
        var parsed = parseSad(opening("모래성이 무너졌어. 내 기분이 어때 보여?", "괜찮아, 다시 만들자", "잘 모르겠어"), 2);

        assertThat(parsed).isPresent();
        List<DialogueChoice> choices = parsed.get().firstTurn().choices();
        assertThat(choices).filteredOn(c -> Boolean.TRUE.equals(c.isCorrect()))
                .singleElement().satisfies(c -> assertThat(c.text()).isEqualTo("속상해 보여"));
        assertThat(choices).extracting(DialogueChoice::text).containsExactlyInAnyOrder("속상해 보여", "기뻐 보여", "잘 모르겠어");
        assertThat(choices).filteredOn(DialogueChoice::isUnknown).hasSize(1);

        // 제대로 온 감정 보기는 그대로 둔다.
        assertThat(parseSad(opening("모래성이 무너졌어. 내 기분이 어때 보여?", "많이 슬퍼 보여", "신나 보여"), 2).orElseThrow()
                .firstTurn().choices()).extracting(DialogueChoice::text).contains("많이 슬퍼 보여", "신나 보여");
    }

    @Test
    void rejectsFirstTurnThatDoesNotAskFeelingAndTooShortLineForLevel3() {
        assertThat(parseSad(opening("같이 블록 할래?", "슬퍼 보여", "기뻐 보여"), 2)).isEmpty();
        assertThat(parseSad(opening("모래성이 무너졌어. 내 기분이 어때 보여?", "슬퍼 보여", "기뻐 보여"), 3)).isEmpty();
        assertThat(parseSad(opening("모래성이 무너졌어. 내 기분이 어때 보여?", "슬퍼 보여", "기뻐 보여"), 1)).isPresent();
        assertThat(parseSad(opening("점심시간 내내 친구랑 둘이서 물도 떠 오고 조개껍데기도 하나씩 붙여 가면서 정말 열심히 쌓은 커다란 모래성이 완성되기 바로 전에 갑자기 불어온 세찬 바람 때문에 한꺼번에 와르르 무너져 버리고 말았어. 내 기분이 어때 보여?", "슬퍼 보여", "기뻐 보여"), 1)).isEmpty();
    }

    @Test
    void rejectsLectureAsCorrectReactionAndPoliteRefusalAsDistractor() {
        assertThat(TurnContentRules.isGoodReactionPair("차례를 지켜야지!", "내 신발 볼래?")).isFalse();
        assertThat(TurnContentRules.isGoodReactionPair("정말 속상했겠다", "다음에 같이 하자")).isFalse();
        assertThat(TurnContentRules.isGoodReactionPair("정말 속상했겠다", "내 신발 볼래?")).isTrue();
    }

    @Test
    void validatesOpeningThenContinuationAndRejectsMissingFields() {
        String combinedJson = """
                {
                  "topic": {
                    "title": "비 오는 날 우산 나누기",
                    "situation": "갑자기 비가 내려서 우산이 없는 친구에게 같이 쓰자고 말한 따뜻한 날.",
                    "targetSkill": "도움 제안하기"
                  },
                  "turns": [
                    {
                      "line": "하늘아! 나 지금 얼굴이 어때 보여?",
                      "hint": "내 입꼬리를 잘 봐줘!",
                      "ok": {"t": "기뻐 보여", "e": "😄", "r": "맞아, 마음이 따뜻해져서 기뻐!"},
                      "no": {"t": "화나 보여", "e": "😠", "r": "지금은 화난 게 아니야~"}
                    },
                    {
                      "line": "비 오는 날 우산을 같이 썼어. 왜 기쁠까?",
                      "hint": "친구가 우산을 나눠 줬어.",
                      "ok": {"t": "우산을 나눠 써서", "e": "☂️", "r": "응! 친구 덕분에 비를 안 맞았어."},
                      "no": {"t": "배가 고파서", "e": "🍚", "r": "배고픈 건 아니야~"}
                    },
                    {
                      "line": "이런 친구에게 어떤 말을 해줄래?",
                      "hint": "고마운 마음을 말해 보자.",
                      "ok": {"t": "나눠 줘서 고마워", "e": "💛", "r": "고마워! 들으니까 정말 기분 좋다!"},
                      "no": {"t": "그냥 갈래", "e": "🏠", "r": "조금만 더 같이 이야기하자!"}
                    }
                  ],
                  "closingLine": "이제 화면에서 웃는 표정으로 인사해 볼까?"
                }
                """;

        Optional<DialogueDraftValidator.OpeningPayload> parsed = validator.parseOpening(
                combinedJson, PlaceCode.PLAYGROUND, null, EmotionType.HAPPY, "감정 공감", 2
        );
        assertThat(parsed).isPresent();
        assertThat(parsed.get().topic().topicId()).isNull();
        assertThat(parsed.get().topic().title()).isEqualTo("비 오는 날 우산 나누기");
        assertThat(parsed.get().topic().situation()).contains("우산");
        assertThat(parsed.get().topic().targetSkill()).isEqualTo("도움 제안하기");
        assertThat(parsed.get().topic().npcEmotion()).isEqualTo(EmotionType.HAPPY);
        assertThat(parsed.get().firstTurn().turnNo()).isEqualTo(1);

        String missingTitle = combinedJson.replace("비 오는 날 우산 나누기", "   ");
        assertThat(validator.parseOpening(
                missingTitle, PlaceCode.PLAYGROUND, null, EmotionType.HAPPY, "감정 공감", 2
        )).isEmpty();

        String missingSituation = combinedJson.replace(
                "갑자기 비가 내려서 우산이 없는 친구에게 같이 쓰자고 말한 따뜻한 날.", ""
        );
        assertThat(validator.parseOpening(
                missingSituation, PlaceCode.PLAYGROUND, null, EmotionType.HAPPY, "감정 공감", 2
        )).isEmpty();

        // 1턴까지 다시 쓴 3개 응답이면 뒤의 2개를 2~3턴으로 쓰고, 이미 보여준 1턴은 그대로 유지한다.
        Optional<SessionDialogueDraft> full = validator.parseContinuation(
                combinedJson, PlaceCode.PLAYGROUND, EmotionType.HAPPY, parsed.get().firstTurn(), 2
        );
        assertThat(full).isPresent();
        assertThat(full.get().turns()).hasSize(4);
        assertThat(full.get().turns().get(0)).isSameAs(parsed.get().firstTurn());
        assertThat(full.get().turns().get(1).npcLine()).contains("우산을 같이 썼어");
        assertThat(full.get().turns().get(1).turnNo()).isEqualTo(2);

        String missingClosing = combinedJson.replace("이제 화면에서 웃는 표정으로 인사해 볼까?", "");
        assertThat(validator.parseContinuation(
                missingClosing, PlaceCode.PLAYGROUND, EmotionType.HAPPY, parsed.get().firstTurn(), 2
        )).isEmpty();
    }
}
