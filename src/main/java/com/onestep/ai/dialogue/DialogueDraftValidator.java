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

    /** 먼저 생성하는 주제 + 1턴. */
    public record OpeningPayload(TopicCandidate topic, DialogueTurn firstTurn) {
    }

    /**
     * 1턴만 담긴 응답을 검증한다. givenTopic이 있으면 그대로 쓰고, 없으면 응답의 topic을 검증해 만든다.
     */
    public Optional<OpeningPayload> parseOpening(
            String rawJson,
            PlaceCode placeCode,
            TopicCandidate givenTopic,
            EmotionType targetEmotion,
            String fallbackSkill,
            int commLevel
    ) {
        if (!outputGuardrail.validateRawText(rawJson).isSuccess()) {
            return Optional.empty();
        }
        try {
            JsonNode root = jsonMapper.readTree(ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawJson));
            TopicCandidate topic = givenTopic != null
                    ? givenTopic
                    : parseGeneratedTopic(root.path("topic"), placeCode, targetEmotion, fallbackSkill, commLevel);
            DialogueTurn firstTurn = parseCompactTurn(root.path("turns").path(0), 1, commLevel, targetEmotion);
            if (topic == null || firstTurn == null) {
                return Optional.empty();
            }
            return Optional.of(new OpeningPayload(topic, firstTurn));
        } catch (Exception ex) {
            log.warn("[DialogueValidator] 주제/1턴 역직렬화 실패: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 이미 보여준 1턴에 이어질 2~3턴과 마무리 대사를 검증해 4턴 초안으로 합친다.
     */
    public Optional<SessionDialogueDraft> parseContinuation(
            String rawJson,
            PlaceCode placeCode,
            EmotionType emotion,
            DialogueTurn firstTurn,
            int commLevel
    ) {
        if (!outputGuardrail.validateRawText(rawJson).isSuccess()) {
            return Optional.empty();
        }
        try {
            JsonNode root = jsonMapper.readTree(ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawJson));
            JsonNode turnsNode = root.path("turns");
            // 모델이 1턴까지 다시 써서 3개를 준 경우 뒤의 2개만 쓴다.
            int offset = turnsNode.size() - 2;
            if (!turnsNode.isArray() || offset < 0 || offset > 1) {
                log.warn("[DialogueValidator] 2~3턴 배열 크기 위반(size={})", turnsNode.size());
                return Optional.empty();
            }
            DialogueTurn second = parseCompactTurn(turnsNode.get(offset), 2, commLevel, emotion);
            DialogueTurn third = parseCompactTurn(turnsNode.get(offset + 1), 3, commLevel, emotion);
            DialogueTurn closing = parseCompactClosing(root, maxLineLengthForLevel(commLevel));
            if (second == null || third == null || closing == null) {
                return Optional.empty();
            }
            return Optional.of(new SessionDialogueDraft(
                    placeCode, emotion, List.of(firstTurn, second, third, closing), false));
        } catch (Exception ex) {
            log.warn("[DialogueValidator] 2~4턴 역직렬화 실패: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private static TopicCandidate parseGeneratedTopic(
            JsonNode topicNode,
            PlaceCode placeCode,
            EmotionType targetEmotion,
            String fallbackSkill,
            int commLevel
    ) {
        String title = topicNode.path("title").asString("").trim();
        String situation = topicNode.path("situation").asString("").trim();
        String targetSkill = topicNode.path("targetSkill").asString("").trim();

        if (title.isEmpty() || title.length() > 100 || situation.isEmpty()) {
            log.warn("[DialogueValidator] 생성 topic 필드 위반(titleLen={}, situationEmpty={})",
                    title.length(), situation.isEmpty());
            return null;
        }
        if (targetSkill.isEmpty()) {
            targetSkill = (fallbackSkill != null && !fallbackSkill.isBlank()) ? fallbackSkill.trim() : "감정 공감";
        }
        if (targetSkill.length() > 100) {
            targetSkill = targetSkill.substring(0, 100);
        }
        return new TopicCandidate(
                null,
                placeCode,
                title,
                targetEmotion,
                situation,
                targetSkill,
                Math.clamp(commLevel, 1, 3),
                false
        );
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
        List<DialogueTurn> turns = new ArrayList<>(4);
        for (int i = 0; i < 3; i++) {
            DialogueTurn turn = parseCompactTurn(turnsNode.get(i), i + 1, commLevel, emotion);
            if (turn == null) {
                return Optional.empty();
            }
            turns.add(turn);
        }
        DialogueTurn closing = parseCompactClosing(root, commLevel);
        if (closing == null) {
            return Optional.empty();
        }
        turns.add(closing);
        return Optional.of(new SessionDialogueDraft(placeCode, emotion, List.copyOf(turns), false));
    }

    private static DialogueTurn parseCompactTurn(JsonNode t, int turnNo, int commLevel, EmotionType emotion) {
        int maxLineLen = maxLineLengthForLevel(commLevel);
        int maxSentences = maxSentencesForLevel(commLevel);
        int maxChoiceWords = maxChoiceWordsForLevel(commLevel);

        String line = t.path("line").asString("").trim();
        if (line.isEmpty()) {
            line = t.path("npcLine").asString("").trim();
        }
        String hint = t.path("hint").asString("").trim();
        if (line.isEmpty()
                || line.length() < minLineLengthForLevel(commLevel)
                || line.length() > maxLineLen
                || countSentences(line) > maxSentences
                || hint.isEmpty()) {
            log.warn("[DialogueValidator] compact turn {} line/hint 위반(len={}, max={}, sentences={}, maxSentences={})",
                    turnNo, line.length(), maxLineLen, countSentences(line), maxSentences);
            return null;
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
            return null;
        }
        if (okEmoji.isEmpty()) {
            okEmoji = "😊";
        }
        if (noEmoji.isEmpty()) {
            noEmoji = "💬";
        }

        if (turnNo == 1) {
            if (!TurnContentRules.asksFeeling(line)) {
                log.warn("[DialogueValidator] 1턴 대사가 표정·기분을 묻지 않음");
                return null;
            }
            // 1턴 보기는 감정이어야 한다. 위로·제안 같은 말이 섞여 오면 다시 만들지 않고 감정 보기로 바꾼다.
            if (emotion != null && !TurnContentRules.namesEmotion(okText, emotion)) {
                log.info("[DialogueValidator] 1턴 정답 보기를 감정 보기로 교체: '{}'", okText);
                okText = TurnContentRules.emotionChoice(emotion, commLevel);
                okEmoji = TurnContentRules.emotionEmoji(emotion);
                okReaction = TurnContentRules.emotionPraise(emotion);
            }
            if (emotion != null && !TurnContentRules.namesOnlyOtherEmotion(noText, emotion)) {
                log.info("[DialogueValidator] 1턴 오답 보기를 감정 보기로 교체: '{}'", noText);
                EmotionType other = TurnContentRules.clearlyDifferent(emotion);
                noText = TurnContentRules.emotionChoice(other, commLevel);
                noEmoji = TurnContentRules.emotionEmoji(other);
                noReaction = TurnContentRules.LOOK_AGAIN;
            }
        } else if (countWords(okText) < minChoiceWordsForLevel(commLevel)
                || okText.equals(noText)
                || TurnContentRules.looksLikeUnknown(okText)
                || TurnContentRules.looksLikeUnknown(noText)
                || (turnNo == 3 && !TurnContentRules.isGoodReactionPair(okText, noText))) {
            log.warn("[DialogueValidator] turn {} 선택지 내용 위반(ok='{}', no='{}')", turnNo, okText, noText);
            return null;
        }

        List<DialogueChoice> choices = shuffleStandardChoices(List.of(
                new DialogueChoice(1, okText, okEmoji, true, false, ChoiceType.COOPERATIVE, null, okReaction),
                new DialogueChoice(2, noText, noEmoji, false, false, ChoiceType.DISTRACTOR, null, noReaction),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, hint)
        ));
        return new DialogueTurn(turnNo, TurnRole.values()[turnNo - 1], line, hint, choices);
    }

    private static DialogueTurn parseCompactClosing(JsonNode root, int commLevel) {
        int maxLineLen = maxLineLengthForLevel(commLevel);
        int maxSentences = maxSentencesForLevel(commLevel);
        String closingLine = root.path("closingLine").asString("").trim();
        if (closingLine.isEmpty()
                || closingLine.length() > maxLineLen
                || countSentences(closingLine) > maxSentences) {
            log.warn("[DialogueValidator] compact closingLine 길이/문장수 위반(len={}, max={}, sentences={}, maxSentences={})",
                    closingLine.length(), maxLineLen, countSentences(closingLine), maxSentences);
            return null;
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
        return new DialogueTurn(4, TurnRole.CLOSING, closingLine, null, closingChoices);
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

    /** 수준 3 아이에게 수준 1처럼 짧은 대사가 나가지 않게 하는 하한. */
    public static int minLineLengthForLevel(int commLevel) {
        return commLevel == 3 ? 30 : 1;
    }

    public static int maxChoiceWordsForLevel(int commLevel) {
        return switch (commLevel) {
            case 1 -> 6;
            case 3 -> 12;
            default -> 8;
        };
    }

    public static int minChoiceWordsForLevel(int commLevel) {
        return commLevel == 3 ? 3 : 1;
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
