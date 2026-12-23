package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.EmotionType;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 생성된 대사가 "문법은 맞지만 정답이 이상한" 경우를 잡는 규칙.
 * 1턴 선택지는 감정이어야 하고, 3턴 정답은 훈계가 아니라 공감이어야 하며, 오답에 정중한 거절을 두지 않는다.
 */
final class TurnContentRules {

    /** 감정마다 선택지에서 그 감정으로 읽히는 말. SAD와 ANGRY는 '속상'을 함께 쓴다. */
    private static final Map<EmotionType, Pattern> EMOTION_WORDS = Map.of(
            EmotionType.HAPPY, Pattern.compile("기뻐|기쁘|기쁜|신나|신난|신났|즐거|행복|좋아 ?보|기분이? ?좋|기분 좋|뿌듯|설레|웃고"),
            EmotionType.SAD, Pattern.compile("슬퍼|슬프|슬픈|속상|서운|아쉬|아쉽|울고|울 것|울상|우울|실망|시무룩"),
            EmotionType.ANGRY, Pattern.compile("화나|화난|화났|화가|짜증|속상|억울"),
            EmotionType.SURPRISED, Pattern.compile("놀라|놀란|놀랐|깜짝|당황"),
            EmotionType.NEUTRAL, Pattern.compile("편안|편해|차분|평온|괜찮|조용|덤덤|담담|여유|느긋|보통")
    );
    private static final Pattern ASKS_FEELING = Pattern.compile("표정|기분|얼굴|마음|어때|어떤|어떻게 보");
    private static final Pattern UNKNOWN_LIKE = Pattern.compile("모르겠|몰라|모르는데");
    /** 속상한 친구에게 규칙을 가르치거나 참으라고 하는 말 */
    private static final Pattern LECTURE = Pattern.compile("지켜야|기다려야|양보해|참아|사과해|그러면 안 ?돼|하지 마|해야지");
    private static final Pattern POLITE_REFUSAL = Pattern.compile("다음에 (같이 )?하|나중에|쉬고 싶|쉴래|미안하지만|지금은 안");
    private static final Pattern EMPATHY = Pattern.compile("속상했겠|속상하겠|힘들었겠|아쉬웠겠|놀랐겠|화났겠|축하|힘내|잘됐|좋겠다|괜찮아\\?");

    private TurnContentRules() {
    }

    static boolean asksFeeling(String line) {
        return ASKS_FEELING.matcher(line).find();
    }

    static boolean looksLikeUnknown(String choiceText) {
        return UNKNOWN_LIKE.matcher(choiceText).find();
    }

    static boolean namesEmotion(String choiceText, EmotionType emotion) {
        return emotion != null && EMOTION_WORDS.get(emotion).matcher(choiceText).find();
    }

    /** 목표가 아닌 감정만 말하는 보기인지 */
    static boolean namesOnlyOtherEmotion(String choiceText, EmotionType target) {
        return !namesEmotion(choiceText, target)
                && Arrays.stream(EmotionType.values()).anyMatch(e -> e != target && namesEmotion(choiceText, e));
    }

    static boolean isGoodReactionPair(String okText, String noText) {
        return !LECTURE.matcher(okText).find()
                && !POLITE_REFUSAL.matcher(noText).find()
                && !EMPATHY.matcher(noText).find();
    }

    static String emotionChoice(EmotionType emotion, int commLevel) {
        String word = switch (emotion) {
            case HAPPY -> "기뻐 보여";
            case SAD -> "속상해 보여";
            case ANGRY -> "화나 보여";
            case SURPRISED -> "놀란 것 같아";
            case NEUTRAL -> "편안해 보여";
        };
        return commLevel == 3 ? "지금 아주 " + word : word;
    }

    static String emotionEmoji(EmotionType emotion) {
        return switch (emotion) {
            case HAPPY -> "😄";
            case SAD -> "😢";
            case ANGRY -> "😠";
            case SURPRISED -> "😲";
            case NEUTRAL -> "😌";
        };
    }

    static String emotionPraise(EmotionType emotion) {
        return switch (emotion) {
            case HAPPY -> "맞아, 나 지금 정말 기뻐!";
            case SAD -> "맞아, 나 지금 속상해. 알아줘서 고마워!";
            case ANGRY -> "맞아, 나 지금 화났어. 알아줘서 고마워!";
            case SURPRISED -> "맞아, 나 깜짝 놀랐어!";
            case NEUTRAL -> "맞아, 나 지금 마음이 편안해!";
        };
    }

    static final String LOOK_AGAIN = "음, 조금 다른 것 같아! 내 눈이랑 입을 한 번 더 볼래?";

    static EmotionType clearlyDifferent(EmotionType target) {
        return target == EmotionType.HAPPY || target == EmotionType.NEUTRAL ? EmotionType.ANGRY : EmotionType.HAPPY;
    }

    /**
     * 다시 다듬은 대사가 질문과 사실을 지켰는지 본다. 질문(마지막 문장)은 그대로여야 하고, 앞 문장들의 낱말이 절반 이상 남아 있어야 한다.
     */
    static boolean keepsMeaning(String original, String refined) {
        List<String> before = sentences(original);
        List<String> after = sentences(refined);
        if (before.isEmpty() || after.isEmpty() || !compact(before.getLast()).equals(compact(after.getLast()))) {
            return false;
        }
        if (before.size() == 1) {
            return true;
        }
        List<String> stems = Arrays.stream(String.join(" ", before.subList(0, before.size() - 1)).split("\\s+"))
                .map(TurnContentRules::compact)
                .filter(word -> word.length() >= 2)
                .map(word -> word.substring(0, 2))
                .distinct()
                .toList();
        String kept = compact(refined);
        long matched = stems.stream().filter(kept::contains).count();
        return matched * 2 >= stems.size();
    }

    private static List<String> sentences(String text) {
        return Arrays.stream(text.trim().split("(?<=[.!?~])\\s+")).filter(s -> !s.isBlank()).toList();
    }

    private static String compact(String text) {
        return text.replaceAll("[^\\p{IsHangul}\\p{IsAlphabetic}\\p{IsDigit}]", "");
    }
}
