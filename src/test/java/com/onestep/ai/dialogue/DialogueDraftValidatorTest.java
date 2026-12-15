package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.fallback.SessionDialogueDraft;
import java.util.Optional;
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
                  "npcLine": "안녕! 나 오늘 그네 타고 신났어. 내 표정이 어때?",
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
}
