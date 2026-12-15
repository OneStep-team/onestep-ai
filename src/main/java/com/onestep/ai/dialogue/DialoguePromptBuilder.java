package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.fallback.DialogueTurn;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 짧은 대화 4턴 Draft(gpt-6.1-sol) 및 오답 선제 리파인(gpt-6-luna) 프롬프트 빌더.
 */
@Component
public class DialoguePromptBuilder {

    public String buildDraftPrompt(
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

        int level = profile.commLevel();
        String levelRule = switch (level) {
            case 1 -> "comm_level=1(단어·그림 중심): npcLine은 25자 이내 1문장, 선택지는 1~2어절 짧은 단어/구.";
            case 3 -> "comm_level=3(대화·이유 설명 가능): npcLine은 45자 이내 1문장, 선택지는 4~7어절 이유·제안 문장.";
            default -> "comm_level=2(짧은 문장 중심): npcLine은 35자 이내 1문장, 선택지는 2~4어절 짧은 문장.";
        };

        String recentBlock = (profile.recentSituations() == null || profile.recentSituations().isEmpty())
                ? "없음"
                : profile.recentSituations().stream().limit(3).collect(Collectors.joining(" / "));

        String weatherInfo = profile.temperature() != null
                ? profile.weatherType() + " (" + profile.temperature() + "도)"
                : profile.weatherType();

        return """
                당신은 자폐·발달장애 아동(만 %d세, 별명: %s)과 연습하는 또래 NPC '%s'입니다.
                성격: %s
                장소: %s(%s), 오늘 날씨: %s, 아동 관심사: %s
                목표 감정: %s, 연습 주제: %s (%s), 목표 기술: %s, 난이도: %d
                최근 대화(겹치지 않게 변주): %s

                [사회성 훈련 가이드]
                %s

                [필수 규칙]
                1. %s
                2. 은유·비유·반어법·농담 금지. 말 그대로 읽히는 직설 화법 1문장만 작성.
                3. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 같은 부정 평가 표현 절대 금지.
                4. 4턴 고정:
                   - 1턴(turnRole:"EMOTION"): NPC 표정·기분 묻기
                   - 2턴(turnRole:"SITUATION"): 그 감정이 생긴 이유 묻기
                   - 3턴(turnRole:"REACTION"): 아동이 해줄 말·반응 고르기
                   - 1~3턴은 반드시 choices 3개: 정답 1개(isCorrect:true), 오답 1개(isCorrect:false), 3번째는 반드시 "잘 모르겠어"(isCorrect:false, isUnknown:true, choiceType:"HELP_REQUEST")
                   - 1~3턴은 hint 필수, 모든 선택지에 유니코드 emoji와 따뜻한 npcReaction 작성.
                   - 4턴(turnRole:"CLOSING"): hint는 null, choices는 2개만:
                     1) {"index":1,"text":"영상편지 보내기","emoji":"📹","isCorrect":null,"isUnknown":false,"choiceType":"COOPERATIVE","closingChoice":"VIDEO_LETTER","npcReaction":"..."}
                     2) {"index":2,"text":"종료","emoji":"👋","isCorrect":null,"isUnknown":false,"choiceType":"POLITE_REFUSAL","closingChoice":"QUIT","npcReaction":"..."}
                5. 마크다운 코드블록 없이 아래 스키마의 순수 JSON 객체만 출력:
                {"placeCode":"%s","topicEmotion":"%s","turns":[{"turnNo":1,"turnRole":"EMOTION","npcLine":"...","hint":"...","choices":[{"index":1,"text":"...","emoji":"😄","isCorrect":true,"isUnknown":false,"choiceType":"COOPERATIVE","npcReaction":"..."},{"index":2,"text":"...","emoji":"😢","isCorrect":false,"isUnknown":false,"choiceType":"DISTRACTOR","npcReaction":"..."},{"index":3,"text":"잘 모르겠어","emoji":"🤔","isCorrect":false,"isUnknown":true,"choiceType":"HELP_REQUEST","npcReaction":"..."}]},{"turnNo":2,"turnRole":"SITUATION","npcLine":"...","hint":"...","choices":[...]},{"turnNo":3,"turnRole":"REACTION","npcLine":"...","hint":"...","choices":[...]},{"turnNo":4,"turnRole":"CLOSING","npcLine":"...","hint":null,"choices":[...]}]}
                """.formatted(
                profile.age(),
                profile.nickname(),
                resolvedNpc,
                personality,
                placeLabel,
                placeCode.name(),
                weatherInfo,
                profile.interests() != null && !profile.interests().isBlank() ? profile.interests() : "일반 놀이",
                topic.npcEmotion().name(),
                topic.title(),
                topic.situation(),
                topic.targetSkill() != null ? topic.targetSkill() : "감정 공감",
                topic.difficulty(),
                recentBlock,
                ragContext,
                levelRule,
                placeCode.name(),
                topic.npcEmotion().name()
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
