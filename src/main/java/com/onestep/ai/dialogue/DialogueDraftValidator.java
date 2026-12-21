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
import com.onestep.ai.topic.TopicCandidate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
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
    public static final int MAX_NPC_SENTENCES = 4;

    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public DialogueDraftValidator(ChildSafeJsonOutputGuardrail outputGuardrail, JsonMapper jsonMapper) {
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public record GeneratedDraftPayload(
            TopicCandidate generatedTopic,
            SessionDialogueDraft draft
    ) {
    }

    public Optional<GeneratedDraftPayload> parseAndValidateWithGeneratedTopic(
            String rawJson,
            PlaceCode expectedPlace,
            EmotionType expectedEmotion,
            String fallbackSkill,
            int commLevel
    ) {
        if (!outputGuardrail.validateRawText(rawJson).isSuccess()) {
            return Optional.empty();
        }
        try {
            String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawJson);
            JsonNode root = jsonMapper.readTree(cleaned);
            Optional<SessionDialogueDraft> draftOpt = validateDraftRoot(root, expectedPlace, expectedEmotion, commLevel);
            if (draftOpt.isEmpty()) {
                return Optional.empty();
            }
            JsonNode topicNode = root.path("topic");
            String title = topicNode.path("title").asString("").trim();
            String situation = topicNode.path("situation").asString("").trim();
            String targetSkill = topicNode.path("targetSkill").asString("").trim();

            if (title.isEmpty() || title.length() > 100 || situation.isEmpty()) {
                log.warn("[DialogueValidator] 생성 topic 필드 위반(titleLen={}, situationEmpty={})",
                        title.length(), situation.isEmpty());
                return Optional.empty();
            }
            if (targetSkill.isEmpty()) {
                targetSkill = (fallbackSkill != null && !fallbackSkill.isBlank()) ? fallbackSkill.trim() : "감정 공감";
            }
            if (targetSkill.length() > 100) {
                targetSkill = targetSkill.substring(0, 100);
            }
            TopicCandidate generated = new TopicCandidate(
                    null,
                    expectedPlace,
                    title,
                    draftOpt.get().topicEmotion(),
                    situation,
                    targetSkill,
                    Math.clamp(commLevel, 1, 3),
                    false
            );
            return Optional.of(new GeneratedDraftPayload(generated, draftOpt.get()));
        } catch (Exception ex) {
            log.warn("[DialogueValidator] 생성 topic 역직렬화 실패: {}", ex.getMessage());
            return Optional.empty();
        }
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
            String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawJson);
            JsonNode root = jsonMapper.readTree(cleaned);
            return validateDraftRoot(root, expectedPlace, expectedEmotion, commLevel);
        } catch (Exception ex) {
            log.warn("[DialogueValidator] JSON 역직렬화/검증 실패: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SessionDialogueDraft> validateDraftRoot(
            JsonNode root,
            PlaceCode expectedPlace,
            EmotionType expectedEmotion,
            int commLevel
    ) {
        JsonNode turnsNode = root.path("turns");
        if (!turnsNode.isArray()) {
            return Optional.empty();
        }

        PlaceCode placeCode = parseEnum(root.path("placeCode").asString(null), PlaceCode.class, expectedPlace);
        EmotionType emotion = parseEnum(root.path("topicEmotion").asString(null), EmotionType.class, expectedEmotion);
        int maxLineLen = maxLineLengthForLevel(commLevel);

        if (turnsNode.size() == 3) {
            return parseCompactDraft(root, turnsNode, placeCode, emotion, commLevel, maxLineLen);
        }
        if (turnsNode.size() != 4) {
            log.warn("[DialogueValidator] turns 배열 크기가 3 또는 4가 아닙니다. size={}", turnsNode.size());
            return Optional.empty();
        }

        List<DialogueTurn> turns = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            JsonNode turnNode = turnsNode.get(i);
            int expectedTurnNo = i + 1;
            TurnRole expectedRole = TurnRole.values()[i];

            String npcLine = turnNode.path("npcLine").asString("").trim();
            int maxSentences = maxSentencesForLevel(commLevel);
            if (npcLine.isEmpty() || npcLine.length() > maxLineLen || countSentences(npcLine) > maxSentences) {
                log.warn("[DialogueValidator] turn {} npcLine 길이/문장수 위반(len={}, max={}, sentences={}, maxSentences={})",
                        expectedTurnNo, npcLine.length(), maxLineLen, countSentences(npcLine), maxSentences);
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

                List<DialogueChoice> choices = parseStandardChoices(choicesNode, commLevel);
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
    }

    private Optional<SessionDialogueDraft> parseCompactDraft(
            JsonNode root,
            JsonNode turnsNode,
            PlaceCode placeCode,
            EmotionType emotion,
            int commLevel,
            int maxLineLen
    ) {
        int maxSentences = maxSentencesForLevel(commLevel);
        String closingLine = root.path("closingLine").asString("").trim();
        if (closingLine.isEmpty()
                || closingLine.length() > maxLineLen
                || countSentences(closingLine) > maxSentences) {
            log.warn("[DialogueValidator] compact closingLine 길이/문장수 위반(len={}, max={}, sentences={}, maxSentences={})",
                    closingLine.length(), maxLineLen, countSentences(closingLine), maxSentences);
            return Optional.empty();
        }

        int maxChoiceWords = maxChoiceWordsForLevel(commLevel);
        List<DialogueTurn> turns = new ArrayList<>(4);
        for (int i = 0; i < 3; i++) {
            JsonNode t = turnsNode.get(i);
            int turnNo = i + 1;
            TurnRole role = TurnRole.values()[i];

            String line = t.path("line").asString("").trim();
            if (line.isEmpty()) {
                line = t.path("npcLine").asString("").trim();
            }
            String hint = t.path("hint").asString("").trim();
            if (line.isEmpty()
                    || line.length() > maxLineLen
                    || countSentences(line) > maxSentences
                    || hint.isEmpty()) {
                log.warn("[DialogueValidator] compact turn {} line/hint 위반(len={}, max={}, sentences={}, maxSentences={})",
                        turnNo, line.length(), maxLineLen, countSentences(line), maxSentences);
                return Optional.empty();
            }

            JsonNode ok = t.path("ok");
            JsonNode no = t.path("no");
            String okText = ok.path("t").asString("").trim();
            String okReaction = ok.path("r").asString("").trim();
            String okEmoji = ok.path("e").asString("").trim();
            String noText = no.path("t").asString("").trim();
            String noReaction = no.path("r").asString("").trim();
            String noEmoji = no.path("e").asString("").trim();

            if (okText.isEmpty() || okReaction.isEmpty() || noText.isEmpty() || noReaction.isEmpty()
                    || countWords(okText) > maxChoiceWords || countWords(noText) > maxChoiceWords) {
                log.warn("[DialogueValidator] compact turn {} 선택지 필수 필드 또는 어절 수 위반(okWords={}, noWords={}, maxWords={})",
                        turnNo, countWords(okText), countWords(noText), maxChoiceWords);
                return Optional.empty();
            }
            if (okEmoji.isEmpty()) {
                okEmoji = "😊";
            }
            if (noEmoji.isEmpty()) {
                noEmoji = "💬";
            }

            List<DialogueChoice> choices = shuffleStandardChoices(List.of(
                    new DialogueChoice(1, okText, okEmoji, true, false, ChoiceType.COOPERATIVE, null, okReaction),
                    new DialogueChoice(2, noText, noEmoji, false, false, ChoiceType.DISTRACTOR, null, noReaction),
                    new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, hint)
            ));
            turns.add(new DialogueTurn(turnNo, role, line, hint, choices));
        }

        List<DialogueChoice> closingChoices = List.of(
                new DialogueChoice(
                        1, "영상편지 보내기", "📹", null, false,
                        ChoiceType.COOPERATIVE, ClosingChoice.VIDEO_LETTER,
                        "좋아! 화면에서 같이 표정으로 인사해 보자!"
                ),
                new DialogueChoice(
                        2, "종료", "👋", null, false,
                        ChoiceType.POLITE_REFUSAL, ClosingChoice.QUIT,
                        "오늘 함께 이야기해서 정말 즐거웠어! 또 놀러 와!"
                )
        );
        turns.add(new DialogueTurn(4, TurnRole.CLOSING, closingLine, null, closingChoices));

        return Optional.of(new SessionDialogueDraft(placeCode, emotion, List.copyOf(turns), false));
    }

    private List<DialogueChoice> parseStandardChoices(JsonNode choicesNode, int commLevel) {
        List<DialogueChoice> choices = new ArrayList<>(choicesNode.size());
        int correctCount = 0;
        boolean hasUnknown = false;
        int maxChoiceWords = maxChoiceWordsForLevel(commLevel);

        for (int j = 0; j < choicesNode.size(); j++) {
            JsonNode c = choicesNode.get(j);
            int index = c.path("index").asInt(j + 1);
            String text = c.path("text").asString("").trim();
            if (text.isEmpty()) {
                return null;
            }
            boolean isUnknown = c.path("isUnknown").asBoolean(false) || text.contains("모르겠");
            if (!isUnknown && countWords(text) > maxChoiceWords) {
                log.warn("[DialogueValidator] 선택지 어절 수 위반(text='{}', words={}, max={})",
                        text, countWords(text), maxChoiceWords);
                return null;
            }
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
        return shuffleStandardChoices(choices);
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

    public static int maxSentencesForLevel(int commLevel) {
        return commLevel == 1 ? 3 : 4;
    }

    public static int maxLineLengthForLevel(int commLevel) {
        return switch (commLevel) {
            case 1 -> 110;
            case 3 -> 190;
            default -> 145;
        };
    }

    public static int maxChoiceWordsForLevel(int commLevel) {
        return switch (commLevel) {
            case 1 -> 6;
            case 3 -> 12;
            default -> 8;
        };
    }

    public static int countSentences(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        String[] segments = text.trim().split("[.!?…]+");
        int count = 0;
        for (String segment : segments) {
            if (!segment.isBlank()) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    private static int countWords(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return text.trim().split("\\s+").length;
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

    /**
     * 1~3턴 선택지 중 정답·오답 순서를 셔플하고 '잘 모르겠어'는 항상 마지막(3번)에 고정한 뒤 index를 1..N으로 재부여한다.
     */
    public static List<DialogueChoice> shuffleStandardChoices(List<DialogueChoice> choices) {
        return shuffleStandardChoices(choices, ThreadLocalRandom.current());
    }

    public static List<DialogueChoice> shuffleStandardChoices(List<DialogueChoice> choices, RandomGenerator rng) {
        if (choices == null || choices.size() <= 1) {
            return choices;
        }
        List<DialogueChoice> regular = new ArrayList<>(choices.size());
        List<DialogueChoice> unknown = new ArrayList<>(1);
        for (DialogueChoice c : choices) {
            if (c.isUnknown()) {
                unknown.add(c);
            } else {
                regular.add(c);
            }
        }
        for (int i = regular.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            DialogueChoice tmp = regular.get(i);
            regular.set(i, regular.get(j));
            regular.set(j, tmp);
        }
        List<DialogueChoice> reindexed = new ArrayList<>(regular.size() + unknown.size());
        int idx = 1;
        for (DialogueChoice c : regular) {
            reindexed.add(withIndex(c, idx++));
        }
        for (DialogueChoice c : unknown) {
            reindexed.add(withIndex(c, idx++));
        }
        return List.copyOf(reindexed);
    }

    public static SessionDialogueDraft shuffleDraftStandardChoices(SessionDialogueDraft draft) {
        return shuffleDraftStandardChoices(draft, ThreadLocalRandom.current());
    }

    public static SessionDialogueDraft shuffleDraftStandardChoices(SessionDialogueDraft draft, RandomGenerator rng) {
        if (draft == null || draft.turns() == null || draft.turns().isEmpty()) {
            return draft;
        }
        List<DialogueTurn> shuffledTurns = new ArrayList<>(draft.turns().size());
        for (DialogueTurn turn : draft.turns()) {
            if (turn.turnRole() == TurnRole.CLOSING) {
                shuffledTurns.add(turn);
            } else {
                shuffledTurns.add(new DialogueTurn(
                        turn.turnNo(),
                        turn.turnRole(),
                        turn.npcLine(),
                        turn.hint(),
                        shuffleStandardChoices(turn.choices(), rng)
                ));
            }
        }
        return new SessionDialogueDraft(draft.placeCode(), draft.topicEmotion(), List.copyOf(shuffledTurns), draft.fallback());
    }

    private static DialogueChoice withIndex(DialogueChoice c, int index) {
        return new DialogueChoice(
                index,
                c.text(),
                c.emoji(),
                c.isCorrect(),
                c.isUnknown(),
                c.choiceType(),
                c.closingChoice(),
                c.npcReaction()
        );
    }
}
