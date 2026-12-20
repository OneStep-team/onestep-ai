package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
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

    private static final String DRAFT_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 또래 친구 NPC입니다.
            항상 아래 규칙을 지키고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.

            [절대 규칙]
            1. 은유·비유·반어법·농담 금지. 말 그대로 읽히는 직설 화법 1문장만 작성합니다.
            2. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 같은 부정적 평가 표현을 절대 쓰지 마세요.
            3. 의사소통 수준(comm_level) 기준:
               - level=1: npcLine 25자 이내 1문장, 선택지 1~2어절
               - level=2: npcLine 35자 이내 1문장, 선택지 2~4어절
               - level=3: npcLine 45자 이내 1문장, 선택지 4~7어절
            4. 3개 학습 턴 + 마무리 대사 1줄만 압축 JSON으로 작성하세요 ('잘 모르겠어'와 4턴 선택지는 서버가 자동 추가):
               - turns[0] (1턴 감정 읽기): NPC 표정·기분을 묻는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - turns[1] (2턴 상황 이해): 감정의 이유를 묻는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - turns[2] (3턴 반응 고르기): 아동이 해줄 공감 말을 고르게 하는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - closingLine (4턴 마무리 대사): 영상편지로 표정 연습을 권유하는 1문장
               - t=선택지 문구, e=선택지 내용·감정에 정확히 어울리는 유니코드 이모지 1개(예: 화남😠·기쁨😄·슬픔😢·놀람😲), r=따뜻한 NPC 반응 1문장
            5. 출력 JSON 스키마:
            {"turns":[{"line":"...","hint":"...","ok":{"t":"...","e":"감정·내용에맞는이모지1개","r":"..."},"no":{"t":"...","e":"선택지내용에맞는이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"상황이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}},{"line":"...","hint":"...","ok":{"t":"...","e":"공감이모지1개","r":"..."},"no":{"t":"...","e":"상황이모지1개","r":"..."}}],"closingLine":"..."}
            """;

    private static final String TOPIC_AND_DRAFT_SYSTEM_PROMPT = """
            당신은 자폐·발달장애 아동과 사회성을 연습하는 다정한 또래 친구 NPC입니다.
            지정된 장소·날씨·목표 감정에 맞는 **새로운 일상 에피소드 주제(topic)**와 4턴 대화를 한 번에 작성하고, 마크다운 코드블록 없이 순수 JSON 객체만 출력하세요.

            [절대 규칙]
            1. 은유·비유·반어법·농담 금지. 말 그대로 읽히는 직설 화법 1문장만 작성합니다.
            2. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 같은 부정적 평가 표현을 절대 쓰지 마세요.
            3. topic 규칙:
               - 최근 주제 목록과 겹치지 않는 새로운 일상 상황을 만드세요.
               - title: 20자 이내 짧은 한글 제목
               - situation: 감정의 이유가 드러나는 구체적인 상황 1~2문장
               - targetSkill: 목표 사회성 기술(20자 이내)
            4. 의사소통 수준(comm_level) 기준:
               - level=1: npcLine 25자 이내 1문장, 선택지 1~2어절
               - level=2: npcLine 35자 이내 1문장, 선택지 2~4어절
               - level=3: npcLine 45자 이내 1문장, 선택지 4~7어절
            5. 3개 학습 턴 + 마무리 대사 1줄만 압축 JSON으로 작성하세요 ('잘 모르겠어'와 4턴 선택지는 서버가 자동 추가):
               - turns[0] (1턴 감정 읽기): NPC 표정·기분을 묻는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - turns[1] (2턴 상황 이해): 감정의 이유를 묻는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - turns[2] (3턴 반응 고르기): 아동이 해줄 공감 말을 고르게 하는 line, 힌트 hint, 정답 ok(t,e,r), 오답 no(t,e,r)
               - closingLine (4턴 마무리 대사): 영상편지로 표정 연습을 권유하는 1문장
               - t=선택지 문구, e=선택지 내용·감정에 정확히 어울리는 유니코드 이모지 1개(예: 화남😠·기쁨😄·슬픔😢·놀람😲), r=따뜻한 NPC 반응 1문장
            6. 출력 JSON 스키마:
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
        String placeLabel = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String resolvedNpc = (npcName == null || npcName.isBlank())
                ? (placeCode == PlaceCode.BAKERY ? "지유" : "민수")
                : npcName.trim();
        String personality = (npcPersonality == null || npcPersonality.isBlank())
                ? "친절하고 또박또박 말하는 또래 친구. 쉬운 말과 직설 화법만 사용한다."
                : npcPersonality.trim();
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
        String weatherInfo = profile.temperature() != null
                ? profile.weatherType() + " (" + profile.temperature() + "도)"
                : profile.weatherType();
        String familiarity = (profile.completedSessionCount() != null && profile.completedSessionCount() > 0)
                ? "재회(" + profile.completedSessionCount() + "회 완료)"
                : "첫 만남";
        EmotionType confusedTarget = seed.targetEmotion() != null
                ? profile.confusedEmotionPairs().get(seed.targetEmotion())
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

        return """
                아동 정보: 만 %d세, 별명 '%s', 의사소통 수준 comm_level=%d, 관심사=%s, 관계=%s
                NPC 정보: 이름='%s', 성격=%s
                장소: %s(%s), 오늘 날씨: %s
                지정 목표 감정: %s, 권장 목표 기술: %s, 난이도: %d
                최근 주제 10개(절대 겹치지 않는 새로운 일상 에피소드 창작 필수): %s%s%s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                profile.age(),
                profile.nickname(),
                profile.commLevel(),
                profile.interests() != null && !profile.interests().isBlank() ? profile.interests() : "일반 놀이",
                familiarity,
                resolvedNpc,
                personality,
                placeLabel,
                placeCode.name(),
                weatherInfo,
                seed.targetEmotion().name(),
                seed.targetSkill(),
                seed.difficulty(),
                recentTopicsBlock,
                confusedCue,
                weakTurnCue,
                closingCue,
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
        String placeLabel = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String resolvedNpc = (npcName == null || npcName.isBlank())
                ? (placeCode == PlaceCode.BAKERY ? "지유" : "민수")
                : npcName.trim();
        String personality = (npcPersonality == null || npcPersonality.isBlank())
                ? "친절하고 또박또박 말하는 또래 친구. 쉬운 말과 직설 화법만 사용한다."
                : npcPersonality.trim();
        String recentBlock = (profile.recentSituations() == null || profile.recentSituations().isEmpty())
                ? "없음"
                : profile.recentSituations().stream().limit(3).collect(Collectors.joining(" / "));
        String weatherInfo = profile.temperature() != null
                ? profile.weatherType() + " (" + profile.temperature() + "도)"
                : profile.weatherType();
        String familiarity = (profile.completedSessionCount() != null && profile.completedSessionCount() > 0)
                ? "재회(" + profile.completedSessionCount() + "회 완료)"
                : "첫 만남";
        EmotionType confusedTarget = topic.npcEmotion() != null
                ? profile.confusedEmotionPairs().get(topic.npcEmotion())
                : null;
        String confusedCue = confusedTarget != null
                ? ", 1턴 오답 보기에 혼동 감정(" + confusedTarget.name() + ") 배치 권장"
                : "";
        String weakTurnCue = profile.weakTurnRole() != null
                ? ", 취약 턴(" + profile.weakTurnRole().name() + ") 힌트를 더 구체적으로 작성"
                : "";
        long recentQuits = profile.recentClosingChoices().stream()
                .filter(c -> c == com.onestep.ai.common.model.ClosingChoice.QUIT)
                .count();
        String closingCue = recentQuits >= 2
                ? ", 4턴 마무리는 부담 없이 따뜻하게 권유"
                : "";

        return """
                아동 정보: 만 %d세, 별명 '%s', 의사소통 수준 comm_level=%d, 관심사=%s, 관계=%s
                NPC 정보: 이름='%s', 성격=%s
                장소: %s(%s), 오늘 날씨: %s
                목표 감정: %s, 주제: %s (%s), 목표 기술: %s, 난이도: %d
                최근 대화(겹치지 않게 변주): %s%s%s%s

                [사회성 훈련 가이드]
                %s
                """.formatted(
                profile.age(),
                profile.nickname(),
                profile.commLevel(),
                profile.interests() != null && !profile.interests().isBlank() ? profile.interests() : "일반 놀이",
                familiarity,
                resolvedNpc,
                personality,
                placeLabel,
                placeCode.name(),
                weatherInfo,
                topic.npcEmotion().name(),
                topic.title(),
                topic.situation(),
                topic.targetSkill() != null ? topic.targetSkill() : "감정 공감",
                topic.difficulty(),
                recentBlock,
                confusedCue,
                weakTurnCue,
                closingCue,
                ragContext
        );
    }

    public String buildRefinePrompt(
            String npcName,
            int commLevel,
            DialogueTurn nextTurn,
            String wrongChoiceText,
            boolean isUnknown
    ) {
        int maxChars = switch (commLevel) {
            case 1 -> 28;
            case 3 -> 48;
            default -> 38;
        };
        String state = isUnknown ? "방금 아동이 '잘 모르겠어'를 선택해 도움을 받음" : "방금 아동이 '" + wrongChoiceText + "'를 고른 뒤 다시 맞힘";

        return """
                또래 NPC '%s'의 다음 턴 대사를 직전 흐름(%s)에 맞게 더 다정하게 한 문장(%d자 이내)으로 다듬어 주세요.
                핵심 질문의 뜻과 정답은 절대 바꾸지 마세요. 은유·반어·"틀렸어" 금지.
                원본 다음 턴 대사: "%s"
                순수 JSON만 출력: {"npcLine":"..."}
                """.formatted(npcName, state, maxChars, nextTurn.npcLine());
    }
}
