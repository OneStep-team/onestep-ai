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
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 짧은 대화 4턴 Draft(Prompt Caching용 System/User 분리 + 1번 출력 다이어트) 및
 * 오답 선제 리파인(gpt-6-luna) 프롬프트 빌더.
 */
@Component
public class DialoguePromptBuilder {

    private static final String COMMON_DIALOGUE_RULES = """
            [말투 · 자연스러움 · 금지 규칙]
            1. 실제 7~10세 초등학생 또래 친구가 바로 옆에서 다정하게 이야기 들려주듯 자연스러운 반말 구어체(~어, ~야, ~해, ~거든, ~잖아, ~볼래?, ~줄래?)로 작성하세요.
            2. 대사(line), 힌트(hint), 선택지(ok.t, no.t), 반응(ok.r, no.r), 마무리(closingLine) 전부를 또래 반말로 통일하세요.
            3. 존댓말(~해요, ~네요, ~세요, ~습니다, ~군요)은 선택지를 포함해 절대 쓰지 마세요.
            4. 단어를 딱딱 끊는 전보문체나 조사·주어가 빠진 어색한 문장은 절대 쓰지 마세요.
               - 나쁜 예: "모래성 무너졌어. 내 표정 어때?" / "그네 타서 왜 기쁠까?" / "기뻐" / "그네 타서"
               - 좋은 예: "하늘아, 나 여기 봐! 아까 열심히 쌓던 모래성이 바람에 무너져 버렸어.\n지금 내 표정이 어때 보여?" / "기뻐 보여" / "혼자 그네를 타서"
            5. 시험지·교재·어른 지시문 말투("내가 왜 그렇게 보였을까?", "네가 나한테 할 수 있는 말은 뭐가 있을까?", "미소와 밝은 표정을 봐줘", "~인지 생각해", "친구가 힘들 때")와 은유·비유·반어법·농담, 이미 이유를 말해놓고 같은 말을 되묻는 동어반복 질문을 쓰지 마세요.
            6. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 같은 부정적 평가 표현을 절대 쓰지 마세요.
            7. 아이 이름을 부를 때는 아동 정보에 적힌 호격 형태(예: '하늘아', '민수야')를 그대로 쓰고, '하늘이'처럼 3인칭으로 부르지 마세요.

            [의사소통 수준(comm_level)별 차별화 기준 — 모든 레벨에서 문장은 자연스럽게]
            - level=1 (기초): 한눈에 이해되는 단순하고 분명한 일상 사건. 쉬운 어휘를 쓰되 단어를 끊지 말고 온전하고 다정한 짧은 2~3문장(권장 40~80자, 최대 105자)으로 말하세요. 선택지는 짧지만 자연스러운 구어체 2~4어절 권장(최대 6어절, 예: "기뻐 보여", "혼자 그네를 타서", "우와, 정말 멋지다!").
            - level=2 (보통): 기대·실망·양보·차례 지키기 같은 공감 가는 일상 또래 에피소드. 친구에게 수다 떨듯 자연스러운 2~3문장(권장 55~105자, 최대 140자). 선택지는 2~6어절 권장(최대 8어절, 예: "기분이 정말 좋아 보여", "처음으로 혼자 그네를 타서", "우와, 혼자 타다니 멋지다!").
            - level=3 (심화): 앞뒤 맥락과 상대의 마음이 자연스럽게 이어지는 풍부한 또래 에피소드. 생생한 2~4문장(권장 75~140자, 최대 185자). 선택지는 4~9어절 권장(최대 12어절)의 완전한 또래 문장(단, 1턴 감정 읽기 선택지는 억지로 늘리지 말고 3~6어절로 자연스럽게 작성).

            [4턴 하나의 이야기로 자연스럽게 잇기 — '잘 모르겠어'와 4턴 선택지는 서버가 자동 추가]
            - 4턴 전체를 따로 노는 퀴즈가 아니라, 한 친구와 이어서 나누는 **하나의 미니 이야기**처럼 연결하세요. 대사가 2문장 이상이면 마지막 질문 앞에 줄바꿈(\\n)을 넣어 읽기 편하게 만드세요.
            - turns[0] (1턴 감정 읽기): 자연스러운 인사·감탄으로 장면을 열고 방금 겪은 일을 생생하게 들려준 뒤 내 표정·기분이 어때 보이는지 물으세요(감정 단어 자체는 직접 말하지 말 것).
            - turns[1] (2턴 상황 이해): 1턴의 감정을 따뜻하게 받아주고("맞아, 나 지금 정말 ~해."), 앞뒤 배경이나 이유를 구체적으로 더 풀어 준 뒤 내가 왜 이런 기분이 들었는지 물으세요(대사만 읽어도 충분히 이해되게 쓰고, 동어반복 질문 금지).
            - turns[2] (3턴 반응 고르기): 지금 내 마음이나 다음에 하고 싶은 걸 덧붙이며 자연스럽게 친구의 말을 부탁하세요. ok.t는 따뜻한 또래 반말 공감·축하·위로, no.t는 정답과 헷갈리지 않게 상황에 맞지 않는 엉뚱한 반말 반응.
            - hint (2차 재시도·'잘 모르겠어'용): 명령조(~생각해.)·3인칭 교재체 금지. 1인칭 친구가 다정하게 귀띔하듯 1~2문장으로 작성하세요(예: "내 입꼬리가 위로 올라가 있지? 나 지금 활짝 웃고 있어!").
            - ok.r / no.r: ok.r은 진심 어린 고마움·공감 1~2문장. no.r은 1차 오답 시 말로만 주는 가벼운 힌트이므로 정답 단어·정답 선택지 문구를 직접 말하지 말고, 표정이나 방금 이야기를 다시 살펴보게 부드럽게 유도하는 1~2문장으로 작성하세요(오답에 "고마워!"나 동문서답 금지, 예: "음, 조금 다르게 보였구나! 내 눈이랑 입 모양을 한 번 더 천천히 살펴볼래?").
            - closingLine (4턴 마무리 대사): 방금 나눈 이야기에 대한 고마움을 이어가고, 바로 아래 선택지가 [영상편지 보내기]/[종료]이므로 절대 "거울"을 언급하지 말고 영상편지로 얼굴 보면서 같이 말해 보자고 권유하세요(예: "오늘 내 이야기 들어 줘서 정말 고마워!\n이제 영상편지로 얼굴 보면서 같이 말해 볼까?").
            - t=선택지 문구, e=선택지 내용·감정에 정확히 어울리는 유니코드 이모지 1개(예: 화남😠·기쁨😄·슬픔😢·놀람😲), r=따뜻한 또래 반말 NPC 반응 1~2문장
            """;

    private static final String DRAFT_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            항상 아래 규칙을 지키고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.

            """ + COMMON_DIALOGUE_RULES + """

            [출력 JSON 스키마]
            {"turns":[{"line":"...","hint":"...","ok":{"t":"...","e":"감정·내용에맞는이모지1개","r":"..."},"no":{"t":"...","e":"선택지내용에맞는이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"상황이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"공감이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}}],"closingLine":"..."}
            """;

    private static final String TOPIC_AND_DRAFT_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 초등 또래 친구 NPC입니다.
            지정된 장소·날씨·목표 감정에 맞는 **새로운 일상 에피소드 주제(topic)**와 4턴 대화를 한 번에 작성하고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.

            [topic 규칙]
            - 최근 주제 목록과 겹치지 않는 **구체적이고 생생한 일상 에피소드**를 만드세요.
            - comm_level에 맞춰 상황의 깊이를 다르게 구성하세요(level=1: 한눈에 이해되는 단순·명확한 사건, level=2: 공감 가는 일상 또래 에피소드, level=3: 앞뒤 맥락과 상대의 마음이 담긴 또래 상황).
            - 오늘 날씨와 아동 관심사는 억지로 넣지 말고 상황에 자연스럽게 어울릴 때만 녹이세요.
            - title: 25자 이내 자연스러운 한글 제목
            - situation: 누가·어디서·무슨 일이 있었고 왜 그런 감정이 들었는지 구체적으로 드러나는 1~2문장("~한 상황" 또는 "~한 날" 형태, 반말 종결 "~했어." 금지)
            - targetSkill: 목표 사회성 기술(20자 이내)

            """ + COMMON_DIALOGUE_RULES + """

            [출력 JSON 스키마]
            {"topic":{"title":"...","situation":"...","targetSkill":"..."},"turns":[{"line":"...","hint":"...","ok":{"t":"...","e":"감정·내용에맞는이모지1개","r":"..."},"no":{"t":"...","e":"선택지내용에맞는이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"상황이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"공감이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}}],"closingLine":"..."}
            """;

    public String buildDraftSystemPrompt() {
        return DRAFT_SYSTEM_PROMPT;
    }

    public String buildTopicAndDraftSystemPrompt() {
        return TOPIC_AND_DRAFT_SYSTEM_PROMPT;
    }

    public String buildTopicAndDraftUserPrompt(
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
                지정 목표 감정: %s, 권장 목표 기술: %s, 난이도: %d
                최근 주제 10개(절대 겹치지 않는 새로운 일상 에피소드 창작 필수): %s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                seed.targetEmotion().name(),
                seed.targetSkill(),
                seed.difficulty(),
                recentTopicsBlock,
                formatCueSuffix(seed.targetEmotion(), profile),
                ragContext
        );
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
                목표 감정: %s, 주제: %s (%s), 목표 기술: %s, 난이도: %d
                최근 대화(겹치지 않게 변주): %s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                topic.npcEmotion().name(),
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
        int maxChars = switch (commLevel) {
            case 1 -> 85;
            case 3 -> 150;
            default -> 115;
        };
        String state = isUnknown ? "방금 아동이 '잘 모르겠어'를 선택해 도움을 받음" : "방금 아동이 '" + wrongChoiceText + "'를 고른 뒤 다시 맞힘";

        return """
                또래 친구 '%s'가 직전 흐름(%s)을 이어받아 단어를 끊지 않고 자연스럽게 건네는 반말(해체) 다음 턴 대사(%d자 이내, 2~3문장)로 다듬어 주세요.
                핵심 질문의 뜻과 정답은 유지하고, 존댓말·지시문·은유·반어·'틀렸어'는 절대 쓰지 마세요.
                원본 다음 턴 대사: "%s"
                순수 JSON만 출력: {"npcLine":"..."}
                """.formatted(npcName, state, maxChars, nextTurn.npcLine());
    }
}
