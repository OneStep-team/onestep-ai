package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.KoreanParticles;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import com.onestep.ai.topic.TopicRecommendationEngine;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 짧은 대화 4턴 Draft(Prompt Caching용 System/User 분리 + 1번 출력 다이어트) 및
 * 오답 선제 리파인(gpt-6-luna) 프롬프트 빌더.
 */
@Component
public class DialoguePromptBuilder {

    /** 공통 규칙이 같은 앞부분으로 남아 프롬프트 캐시가 듣도록, 수준별 규칙은 이 자리에 끼운다. */
    private static final String LEVEL_SLOT = "{{LEVEL_RULES}}";

    private static final String COMMON_DIALOGUE_RULES = """
            [말투 · 금지 규칙]
            1. 실제 7~10세 초등학생 또래 친구가 바로 옆에서 다정하게 말 거는 자연스러운 반말(해체: ~어, ~야, ~해, ~거든, ~잖아, ~볼래?, ~줄래?)로 작성하세요.
            2. 대사(line), 힌트(hint), 선택지(ok.t, no.t), 반응(ok.r, no.r), 마무리(closingLine) 전부를 또래 반말로 통일하세요.
            3. 존댓말(~해요, ~네요, ~세요, ~습니다, ~군요)은 선택지를 포함해 절대 쓰지 마세요.
            4. 시험지·교재·어른 지시문 말투("내가 왜 그렇게 보였을까?", "네가 나한테 할 수 있는 말은 뭐가 있을까?", "미소와 밝은 표정을 봐줘", "~인지 생각해", "친구가 힘들 때")와 은유·비유·반어법·농담을 쓰지 마세요.
            5. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 같은 부정적 평가 표현을 절대 쓰지 마세요.
            6. 아이 이름을 부를 때는 아동 정보에 적힌 호격 형태(예: '하늘아', '민수야')를 그대로 쓰고, '하늘이'처럼 3인칭으로 부르지 마세요. 이름은 전체 대화에서 한두 번만 부르세요.
            7. '~니?', '~보이니?', '~지 않니?' 대신 '~어?', '~보여?', '~지?'를 쓰세요.

            [4턴 자연 전개 규칙 — '잘 모르겠어'와 4턴 선택지는 서버가 자동 추가]
            - line과 closingLine은 마침표·느낌표·물음표로 끊은 문장이 **절대 2개를 넘으면 안 됩니다**(상황 1문장 + 질문 1문장).
            - 아래 예시는 형식만 참고하고, 예시 문장을 그대로 옮기지 마세요. 소리 내어 읽었을 때 아이가 실제로 하지 않을 말(예: "빵집에서 일어나고 싶어", "엄청 놀랐어 보여")은 쓰지 마세요.
            - turns[0] (1턴 감정 읽기): 겪은 일을 말 걸듯 꺼내며 **내(NPC) 기분**을 물으세요. 아이의 기분이나 얼굴을 묻지 말고, 감정 단어를 직접 말하지 마세요.
              ok.t와 no.t는 **둘 다 '~해 보여'처럼 내 감정을 말하는 보기**여야 합니다(ok.t=목표 감정, no.t=분명히 다른 감정). 위로·제안·대답("괜찮아", "같이 하자")은 1턴 보기로 쓰지 마세요.
            - turns[1] (2턴 상황 이해): 무슨 일이 있었는지 대사 안에 들려주며 이유를 물으세요(앞서 말하지 않은 사실을 찍게 하지 말 것). ok.t는 대사에 나온 이유, no.t는 대사와 상관없는 이유.
            - turns[2] (3턴 반응 고르기): 나에게 어떤 말을 해 줄지 부탁하듯 물으세요. ok.t는 **나에게 직접 건네는 공감의 말**이며, 속상하거나 화난 나에게 규칙을 가르치는 말("차례를 지켜야지")은 쓰지 마세요.
              no.t는 내 이야기와 상관없는 엉뚱한 말. "집에 갈래", "가만히 있을래", "모르겠어"와 정중한 거절("다음에 하자", "쉬고 싶어")은 쓰지 마세요. 거절은 잘못된 답이 아닙니다.
            - hint (2차 재시도·'잘 모르겠어'용): 명령조(~생각해.)·3인칭 교재체 금지. 1인칭 친구가 다정하게 귀띔하듯 작성하세요(예: "내 입꼬리가 위로 올라가 있지?").
            - ok.r / no.r: ok.r은 아이가 방금 골라 준 말에 바로 답하는 고마움·공감 1문장("그렇게 말해 주면 좋을 것 같아"처럼 가정해서 말하지 말 것). no.r은 1차 오답 시 말로만 주는 가벼운 힌트이므로 정답 단어·정답 선택지 문구를 직접 말하지 말고, 표정이나 방금 이야기를 다시 살펴보게 부드럽게 유도하는 1문장으로 작성하세요(오답에 "고마워!"나 동문서답 금지).
            - closingLine (4턴 마무리 대사): 바로 아래 선택지가 [영상편지 보내기]/[종료]이므로 절대 "거울"을 언급하지 말고, 지금 바로 화면(영상편지)으로 얼굴 보면서 같이 말해 보자고 권유하세요.
            - t=선택지 문구, e=선택지 내용·감정에 정확히 어울리는 유니코드 이모지 1개(예: 화남😠·기쁨😄·슬픔😢·놀람😲), r=따뜻한 또래 반말 NPC 반응 1문장

            """;

    /** 수준마다 문장 길이뿐 아니라 묻는 내용의 깊이도 다르게 한다. */
    private static String levelRules(int commLevel) {
        return switch (Math.clamp(commLevel, 1, 3)) {
            case 1 -> """
                    [이 아이의 수준: 1 — 낱말과 그림으로 이해]
                    - line, closingLine: 띄어쓰기 포함 15~28자. 아주 쉬운 낱말만 쓰고 한 문장에 한 가지 사실만 말하세요. 이름은 부르지 마세요.
                    - 선택지(t): 1~2어절. 이모지만 봐도 뜻이 통해야 합니다(예: "슬퍼 보여", "빵이 없어서", "괜찮아?").
                    - hint, r: 6~18자의 한 문장.
                    - 2턴은 이유를 대사에 거의 그대로 들려주고 확인만 하게 하세요.
                    - 1턴 예: "블록이 무너졌어. 나 기분이 어때 보여?" / 2턴 예: "초코빵이 없대. 나 왜 슬플까?" / 3턴 예: "나 속상해. 뭐라고 해 줄래?"

                    """;
            case 3 -> """
                    [이 아이의 수준: 3 — 문장으로 대화하고 이유를 추측할 수 있음]
                    - line: 띄어쓰기 포함 45~75자(40자보다 짧으면 안 됨). 일이 일어난 과정이나 내 바람을 함께 말하세요. closingLine은 30~60자.
                    - 선택지(t): 4~7어절의 완전한 문장(예: "열심히 만든 게 무너져서 속상했겠다", "네 차례를 뺏겨서 화가 난 거야").
                    - hint, r: 25~50자. 상대 마음이나 이유를 한 번 더 짚어 주세요.
                    - 2턴은 대사 속 두 가지 사실을 이어서 이유를 추측하게 하고, 3턴 보기는 공감에 도움 제안이나 이유를 덧붙이세요.
                    - 1턴 예: "점심시간 내내 쌓은 블록 성이 완성되기 바로 전에 와르르 무너졌어. 지금 내 얼굴 보면 어떤 마음인 것 같아?"

                    """;
            default -> """
                    [이 아이의 수준: 2 — 짧은 문장으로 대화]
                    - line, closingLine: 띄어쓰기 포함 28~50자.
                    - 선택지(t): 2~4어절(예: "많이 속상해 보여", "블록이 무너져서 그래", "내가 도와줄까?").
                    - hint, r: 12~32자의 한 문장.
                    - 2턴은 대사에 나온 사실 한 가지로 이유를 찾게 하세요.
                    - 1턴 예: "열심히 쌓은 블록이 와르르 무너졌어. 나 지금 기분이 어때 보여?"

                    """;
        };
    }

    private static final List<String> OPENING_QUESTIONS = List.of(
            "내 기분이 어때 보이는지", "내 마음이 어떤 것 같은지", "내가 지금 어떤 기분일지", "내 표정이 어떤 기분으로 보이는지"
    );
    private static final List<String> REACTION_QUESTIONS = List.of(
            "나한테 뭐라고 말해 줄지", "나에게 해 주고 싶은 말이 무엇인지", "네가 옆에 있었다면 어떤 말을 해 줬을지", "나한테 한마디만 해 줄 수 있는지"
    );
    private static final List<String> DISTRACTOR_SUBJECTS = List.of(
            "방금 본 구름이나 강아지 이야기", "먹고 싶은 간식 이야기", "자기 신발이나 옷 자랑", "어제 본 만화 이야기",
            "지금 몇 시인지 묻기", "좋아하는 색깔이나 숫자 이야기"
    );

    private static String pick(List<String> options) {
        return options.get(ThreadLocalRandom.current().nextInt(options.size()));
    }

    private static String emotionGuide(EmotionType emotion) {
        return switch (emotion) {
            case HAPPY -> "나에게 좋은 일이 생긴 상황. 3턴 정답은 축하·칭찬·함께 기뻐하기";
            case SAD -> "나에게 아쉽거나 서운한 일이 생긴 상황. 3턴 정답은 위로나 도와주겠다는 말";
            case ANGRY -> "내가 부당한 일을 당한 상황(내가 잘못한 상황 금지). 3턴 정답은 내 마음을 알아주고 편들어 주는 말";
            case SURPRISED -> "예상 못 한 일이 갑자기 생긴 상황. 3턴 정답은 놀란 마음을 알아주거나 괜찮은지 묻는 말";
            case NEUTRAL -> "큰일 없이 편안하고 차분한 상황(인사, 기다리기, 부탁하기 등. 무섭거나 힘들거나 속상한 일은 넣지 말 것). 1턴 정답은 '편안해 보여', '차분해 보여' 같은 말, "
                    + "3턴 정답은 내 인사나 부탁에 알맞게 대답하는 말";
        };
    }

    private static final String DRAFT_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            항상 아래 규칙을 지키고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.

            """ + COMMON_DIALOGUE_RULES + LEVEL_SLOT + """
            [출력 JSON 스키마]
            {"turns":[{"line":"...","hint":"...","ok":{"t":"...","e":"감정·내용에맞는이모지1개","r":"..."},"no":{"t":"...","e":"선택지내용에맞는이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"상황이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"공감이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}}],"closingLine":"..."}
            """;

    private static final String FIRST_TURN_SCHEMA =
            "\"turns\":[{\"line\":\"...\",\"hint\":\"...\",\"ok\":{\"t\":\"...\",\"e\":\"감정이모지1개\",\"r\":\"...\"},"
                    + "\"no\":{\"t\":\"...\",\"e\":\"감정이모지1개\",\"r\":\"...\"}}]}";

    private static final String OPENING_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            주어진 주제로 대화의 **1턴(turns[0])만** 작성하고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.
            2턴 이후와 closingLine은 따로 만드니 절대 출력하지 마세요.

            """ + COMMON_DIALOGUE_RULES + LEVEL_SLOT + """
            [출력 JSON 스키마]
            {""" + FIRST_TURN_SCHEMA + "\n";

    private static final String TOPIC_AND_OPENING_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            지정된 장소·날씨·목표 감정에 맞는 **새로운 일상 에피소드 주제(topic)**와 대화의 **1턴(turns[0])만** 작성하고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.
            2턴 이후와 closingLine은 따로 만드니 절대 출력하지 마세요.

            [topic 규칙]
            - 최근 주제 목록과 겹치지 않는 새로운 일상 상황을 만드세요.
            - title: 20자 이내 자연스러운 한글 제목
            - situation: 감정의 이유가 드러나는 간결한 서술 1문장("~한 상황" 또는 "~한 날" 형태, 반말 종결 "~했어." 금지)
            - targetSkill: 목표 사회성 기술(20자 이내)

            """ + COMMON_DIALOGUE_RULES + LEVEL_SLOT + """
            [출력 JSON 스키마]
            {"topic":{"title":"...","situation":"...","targetSkill":"..."},""" + FIRST_TURN_SCHEMA + "\n";

    private static final String CONTINUATION_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            1턴은 이미 아이에게 보여 줬습니다. 같은 주제로 이어지는 **2턴·3턴(turns 배열에 정확히 2개)과 closingLine만** 작성하고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.
            1턴에서 말한 사실과 어긋나거나 1턴 질문을 되풀이하지 마세요.

            """ + COMMON_DIALOGUE_RULES + LEVEL_SLOT + """
            [출력 JSON 스키마 — 첫 번째가 2턴, 두 번째가 3턴]
            {"turns":[{"line":"...","hint":"...","ok":{"t":"...","e":"상황이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"공감이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}}],"closingLine":"..."}
            """;

    public String buildDraftSystemPrompt(int commLevel) {
        return DRAFT_SYSTEM_PROMPT.replace(LEVEL_SLOT, levelRules(commLevel));
    }

    public String buildOpeningSystemPrompt(int commLevel) {
        return OPENING_SYSTEM_PROMPT.replace(LEVEL_SLOT, levelRules(commLevel));
    }

    public String buildTopicAndOpeningSystemPrompt(int commLevel) {
        return TOPIC_AND_OPENING_SYSTEM_PROMPT.replace(LEVEL_SLOT, levelRules(commLevel));
    }

    public String buildContinuationSystemPrompt(int commLevel) {
        return CONTINUATION_SYSTEM_PROMPT.replace(LEVEL_SLOT, levelRules(commLevel));
    }

    /** 1턴을 만들 때 쓴 사용자 프롬프트 정보에 확정된 주제와 1턴을 덧붙인다. */
    public String buildContinuationUserPrompt(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            TopicCandidate topic,
            DialogueTurn firstTurn,
            ChildProfileContext profile,
            String ragContext
    ) {
        String answer = firstTurn.choices().stream()
                .filter(c -> Boolean.TRUE.equals(c.isCorrect()))
                .map(c -> c.text())
                .findFirst()
                .orElse("");
        return buildDraftUserPrompt(placeCode, npcName, npcPersonality, topic, profile, ragContext) + """
                [이미 보여준 1턴] 대사: "%s" / 정답: "%s"
                3턴 질문은 '%s'를 묻고, 3턴 no.t는 '%s'로 만드세요.
                """.formatted(firstTurn.npcLine(), answer, pick(REACTION_QUESTIONS), pick(DISTRACTOR_SUBJECTS));
    }

    /** 주제가 정해진 상태에서 1턴만 만들 때 쓴다. */
    public String buildOpeningUserPrompt(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            TopicCandidate topic,
            ChildProfileContext profile,
            String ragContext
    ) {
        return buildDraftUserPrompt(placeCode, npcName, npcPersonality, topic, profile, ragContext) + openingQuestionGuide();
    }

    private static String openingQuestionGuide() {
        return "1턴 질문은 '" + pick(OPENING_QUESTIONS) + "'를 자연스럽게 묻는 말로 끝내세요.\n";
    }

    public String buildTopicAndOpeningUserPrompt(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            TopicRecommendationEngine.GeneratedTopicSeed seed,
            List<CreateDraftRequest.RecentTopicSummary> recentTopics,
            ChildProfileContext profile,
            String ragContext
    ) {
        String recentTopicsBlock = (recentTopics == null || recentTopics.isEmpty())
                ? "없음"
                : recentTopics.stream()
                        .limit(10)
                        .map(r -> {
                            String title = r.title() != null ? r.title().trim() : "제목없음";
                            String emo = r.npcEmotion() != null ? r.npcEmotion().name() : "UNKNOWN";
                            return title + "(" + emo + ")";
                        })
                        .collect(Collectors.joining(" / "));

        return formatCommonContextHeader(placeCode, npcName, npcPersonality, profile) + """
                지정 목표 감정: %s (%s), 권장 목표 기술: %s, 난이도: %d
                최근 주제 10개(절대 겹치지 않는 새로운 일상 에피소드 창작 필수): %s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                seed.targetEmotion().name(),
                emotionGuide(seed.targetEmotion()),
                seed.targetSkill(),
                seed.difficulty(),
                recentTopicsBlock,
                formatCueSuffix(seed.targetEmotion(), profile),
                ragContext
        ) + openingQuestionGuide();
    }

    public String buildDraftUserPrompt(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            TopicCandidate topic,
            ChildProfileContext profile,
            String ragContext
    ) {
        String recentBlock = (profile.recentSituations() == null || profile.recentSituations().isEmpty())
                ? "없음"
                : profile.recentSituations().stream().limit(3).collect(Collectors.joining(" / "));

        return formatCommonContextHeader(placeCode, npcName, npcPersonality, profile) + """
                목표 감정: %s (%s), 주제: %s (%s), 목표 기술: %s, 난이도: %d
                최근 대화(겹치지 않게 변주): %s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                topic.npcEmotion().name(),
                emotionGuide(topic.npcEmotion()),
                topic.title(),
                topic.situation(),
                topic.targetSkill() != null ? topic.targetSkill() : "감정 공감",
                topic.difficulty(),
                recentBlock,
                formatCueSuffix(topic.npcEmotion(), profile),
                ragContext
        );
    }

    private static String formatCommonContextHeader(
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            ChildProfileContext profile
    ) {
        String placeLabel = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String resolvedNpc = (npcName == null || npcName.isBlank())
                ? (placeCode == PlaceCode.BAKERY ? "지유" : "민수")
                : npcName.trim();
        String personality = (npcPersonality == null || npcPersonality.isBlank())
                ? "친절하고 또박또박 말하는 또래 친구. 쉬운 말과 직설 화법만 사용한다."
                : npcPersonality.trim();
        String weatherInfo = profile.temperature() != null
                ? profile.weatherType() + " (" + profile.temperature() + "도)"
                : profile.weatherType();
        String familiarity = (profile.completedSessionCount() != null && profile.completedSessionCount() > 0)
                ? "재회(" + profile.completedSessionCount() + "회 완료)"
                : "첫 만남";
        return """
                아동 정보: 만 %d세, 별명 '%s'(부를 때: '%s'), 의사소통 수준 comm_level=%d, 관심사=%s, 관계=%s
                NPC 정보: 이름='%s', 성격=%s
                장소: %s(%s), 오늘 날씨: %s
                """.formatted(
                profile.age(),
                profile.nickname(),
                KoreanParticles.vocative(profile.nickname()),
                profile.commLevel(),
                profile.interests() != null && !profile.interests().isBlank() ? profile.interests() : "일반 놀이",
                familiarity,
                resolvedNpc,
                personality,
                placeLabel,
                placeCode.name(),
                weatherInfo
        );
    }

    private static String formatCueSuffix(EmotionType targetEmotion, ChildProfileContext profile) {
        EmotionType confusedTarget = targetEmotion != null
                ? profile.confusedEmotionPairs().get(targetEmotion)
                : null;
        String confusedCue = confusedTarget != null
                ? ", 1턴 오답 보기에 혼동 감정(" + confusedTarget.name() + ") 배치 권장"
                : "";
        String weakTurnCue = profile.weakTurnRole() != null
                ? ", 취약 턴(" + profile.weakTurnRole().name() + ") 힌트를 더 구체적으로 작성"
                : "";
        long recentQuits = profile.recentClosingChoices().stream()
                .filter(c -> c == ClosingChoice.QUIT)
                .count();
        String closingCue = recentQuits >= 2
                ? ", 4턴 마무리는 부담 없이 따뜻하게 권유"
                : "";
        return confusedCue + weakTurnCue + closingCue;
    }

    public String buildRefinePrompt(
            String npcName,
            int commLevel,
            DialogueTurn nextTurn,
            String wrongChoiceText,
            boolean isUnknown
    ) {
        int maxChars = DialogueDraftValidator.maxLineLengthForLevel(commLevel);
        String state = isUnknown ? "방금 아동이 '잘 모르겠어'를 선택해 도움을 받음" : "방금 아동이 '" + wrongChoiceText + "'를 고른 뒤 다시 맞힘";

        return """
                또래 친구 '%s'가 직전 흐름(%s)을 이어받아 다음 턴 대사를 자연스러운 반말(해체)로 다듬어 주세요(띄어쓰기 포함 %d자 이내, 최대 2문장).
                - 마지막 질문 문장은 **한 글자도 바꾸지 말고 그대로** 두세요.
                - 앞 문장이 있으면 그 사실(누가, 무엇을, 왜)을 모두 남기고 말투만 더 쉽고 다정하게 바꾸세요. 새로운 사실을 만들지 마세요.
                - 앞 문장이 없으면 짧은 격려 한마디만 앞에 붙이세요.
                - 존댓말·지시문·은유·반어·'틀렸어'는 절대 쓰지 마세요.
                원본 다음 턴 대사: "%s"
                순수 JSON만 출력: {"npcLine":"..."}
                """.formatted(npcName, state, maxChars, nextTurn.npcLine());
    }
}
