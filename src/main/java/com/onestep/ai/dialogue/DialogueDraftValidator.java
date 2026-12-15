package com.onestep.ai.dialogue;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.fallback.DialogueChoice;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.fallback.SessionDialogueDraft;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 생성된 4턴 대화 JSON을 ChildSafeJsonOutputGuardrail + 도메인 불변 규칙으로 검증하고
 * 안전하게 SessionDialogueDraft로 역직렬화한다.
 */
@Component
public class DialogueDraftValidator {

    private static final Logger log = LoggerFactory.getLogger(DialogueDraftValidator.class);

    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public DialogueDraftValidator(ChildSafeJsonOutputGuardrail outputGuardrail, JsonMapper jsonMapper) {
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public Optional<SessionDialogueDraft> parseAndValidate(
            String rawJson,
            PlaceCode expectedPlace,
            EmotionType expectedEmotion,
            int commLevel
    ) {
        if (!outputGuardrail.validateRawText(rawJson).isSuccess()) {
            return Optional.empty();
        }

        try {
            String cleaned = outputGuardrail.stripMarkdownFence(rawJson);
            JsonNode root = jsonMapper.readTree(cleaned);
            JsonNode turnsNode = root.path("turns");
            if (!turnsNode.isArray() || turnsNode.size() != 4) {
                log.warn("[DialogueValidator] turns 배열 크기가 4가 아닙니다. size={}", turnsNode.size());
                return Optional.empty();
            }

            PlaceCode placeCode = parseEnum(root.path("placeCode").asString(null), PlaceCode.class, expectedPlace);
            EmotionType emotion = parseEnum(root.path("topicEmotion").asString(null), EmotionType.class, expectedEmotion);
            int maxLineLen = maxLineLengthForLevel(commLevel);

            List<DialogueTurn> turns = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                JsonNode turnNode = turnsNode.get(i);
                int expectedTurnNo = i + 1;
                TurnRole expectedRole = TurnRole.values()[i];

                String npcLine = turnNode.path("npcLine").asString("").trim();
                if (npcLine.isEmpty() || npcLine.length() > maxLineLen) {
                    log.warn("[DialogueValidator] turn {} npcLine 길이 위반(len={}, max={})",
                            expectedTurnNo, npcLine.length(), maxLineLen);
                    return Optional.empty();
                }

                JsonNode choicesNode = turnNode.path("choices");
                if (!choicesNode.isArray()) {
                    return Optional.empty();
                }

                if (expectedRole != TurnRole.CLOSING) {
                    String hint = turnNode.path("hint").asString("").trim();
                    if (hint.isEmpty() || choicesNode.size() < 2 || choicesNode.size() > 4) {
                        log.warn("[DialogueValidator] turn {} hint/choices 규칙 위반", expectedTurnNo);
                        return Optional.empty();
                    }

                    List<DialogueChoice> choices = parseStandardChoices(choicesNode);
                    if (choices == null) {
                        return Optional.empty();
                    }
                    turns.add(new DialogueTurn(expectedTurnNo, expectedRole, npcLine, hint, choices));
                } else {
                    if (choicesNode.size() != 2) {
                        log.warn("[DialogueValidator] 4턴(CLOSING) 선택지는 2개여야 합니다.");
                        return Optional.empty();
                    }
                    List<DialogueChoice> closingChoices = parseClosingChoices(choicesNode);
                    if (closingChoices == null) {
                        return Optional.empty();
                    }
                    turns.add(new DialogueTurn(expectedTurnNo, TurnRole.CLOSING, npcLine, null, closingChoices));
                }
            }

            return Optional.of(new SessionDialogueDraft(placeCode, emotion, List.copyOf(turns), false));
        } catch (Exception ex) {
            log.warn("[DialogueValidator] JSON 역직렬화/검증 실패: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private List<DialogueChoice> parseStandardChoices(JsonNode choicesNode) {
        List<DialogueChoice> choices = new ArrayList<>(choicesNode.size());
        int correctCount = 0;
        boolean hasUnknown = false;

        for (int j = 0; j < choicesNode.size(); j++) {
            JsonNode c = choicesNode.get(j);
            int index = c.path("index").asInt(j + 1);
            String text = c.path("text").asString("").trim();
            if (text.isEmpty()) {
                return null;
            }
            boolean isUnknown = c.path("isUnknown").asBoolean(false) || text.contains("모르겠");
            boolean isCorrect = !isUnknown && c.path("isCorrect").asBoolean(false);
            if (isCorrect) {
                correctCount++;
            }
            if (isUnknown) {
                hasUnknown = true;
            }

            String emoji = c.path("emoji").asString("").trim();
            if (emoji.isEmpty()) {
                emoji = isUnknown ? "🤔" : "💬";
            }
            String npcReaction = c.path("npcReaction").asString("").trim();
            if (npcReaction.isEmpty()) {
                return null;
            }

            ChoiceType defaultChoiceType = isUnknown
                    ? ChoiceType.HELP_REQUEST
                    : (isCorrect ? ChoiceType.COOPERATIVE : ChoiceType.DISTRACTOR);
            ChoiceType choiceType = parseEnum(c.path("choiceType").asString(null), ChoiceType.class, defaultChoiceType);

            choices.add(new DialogueChoice(
                    index,
                    text,
                    emoji,
                    isCorrect,
                    isUnknown,
                    choiceType,
                    null,
                    npcReaction
            ));
        }

        if (correctCount != 1 || !hasUnknown) {
            log.warn("[DialogueValidator] 표준 턴은 정답 1개와 '잘 모르겠어'가 필수입니다. correctCount={}, hasUnknown={}",
                    correctCount, hasUnknown);
            return null;
        }
        return List.copyOf(choices);
    }

    private List<DialogueChoice> parseClosingChoices(JsonNode choicesNode) {
        List<DialogueChoice> choices = new ArrayList<>(2);
        boolean hasVideoLetter = false;
        boolean hasQuit = false;

        for (int j = 0; j < choicesNode.size(); j++) {
            JsonNode c = choicesNode.get(j);
            int index = c.path("index").asInt(j + 1);
            String text = c.path("text").asString("").trim();
            if (text.isEmpty()) {
                return null;
            }
            ClosingChoice closingChoice = parseEnum(c.path("closingChoice").asString(null), ClosingChoice.class, null);
            if (closingChoice == null) {
                closingChoice = text.contains("영상") ? ClosingChoice.VIDEO_LETTER : ClosingChoice.QUIT;
            }
            if (closingChoice == ClosingChoice.VIDEO_LETTER) {
                hasVideoLetter = true;
            } else if (closingChoice == ClosingChoice.QUIT) {
                hasQuit = true;
            }

            String emoji = c.path("emoji").asString("").trim();
            if (emoji.isEmpty()) {
                emoji = closingChoice == ClosingChoice.VIDEO_LETTER ? "📹" : "👋";
            }
            String npcReaction = c.path("npcReaction").asString("").trim();
            if (npcReaction.isEmpty()) {
                npcReaction = closingChoice == ClosingChoice.VIDEO_LETTER
                        ? "좋아! 화면에서 같이 인사해 보자!"
                        : "오늘 함께 이야기해서 정말 즐거웠어! 또 놀러 와!";
            }
            ChoiceType defaultType = closingChoice == ClosingChoice.VIDEO_LETTER
                    ? ChoiceType.COOPERATIVE
                    : ChoiceType.POLITE_REFUSAL;
            ChoiceType choiceType = parseEnum(c.path("choiceType").asString(null), ChoiceType.class, defaultType);

            // ERD v5 규칙: 4턴 isCorrect는 항상 null
            choices.add(new DialogueChoice(
                    index,
                    text,
                    emoji,
                    null,
                    false,
                    choiceType,
                    closingChoice,
                    npcReaction
            ));
        }

        if (!hasVideoLetter || !hasQuit) {
            log.warn("[DialogueValidator] 4턴에 VIDEO_LETTER와 QUIT 선택지가 모두 필요합니다.");
            return null;
        }
        return List.copyOf(choices);
    }

    private static int maxLineLengthForLevel(int commLevel) {
        return switch (commLevel) {
            case 1 -> 55;
            case 3 -> 100;
            default -> 75;
        };
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumType, E defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return defaultValue;
        }
    }
}
