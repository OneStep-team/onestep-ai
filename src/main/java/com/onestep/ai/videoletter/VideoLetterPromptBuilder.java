package com.onestep.ai.videoletter;

import org.springframework.stereotype.Component;

/**
 * Tier-2 초압축 2필드 영상편지 발화 판정 프롬프트 빌더.
 * 표정 코칭·모범 답안은 CoachingAudioCache/서버가 0ms로 조립하고,
 * LLM은 창의적이거나 엉뚱한 자유 발화 여부 + 짧은 반응 1문장만 판정한다.
 */
@Component
public class VideoLetterPromptBuilder {

    private static final String SYSTEM_PROMPT = """
            당신은 발달장애 아동의 영상편지 말을 판정하는 다정한 또래 친구 NPC입니다.
            아동이 한 말이 주제·목표 감정에 어울리는 공감·인사·격려·이유 표현인지 판정하고 순수 JSON만 출력하세요.

            [필수 규칙]
            1. "틀렸어", "틀렸다", "오답이야", "못 맞혔" 금지. 직설적이고 따뜻한 친구 말투만 사용.
            2. isSpeechOk 기준:
               - 주제(주제, 상황)와 목표감정에 실제로 어울리는 공감, 축하, 위로, 편들기, 정중한 거절/제안, 관련 대답(창의적 표현 포함)이면 true.
               - 주제·상황과 무관한 엉뚱한 말, 유튜브/방송 멘트, 의미 없는 잡음, 상황 반응 없이 단순 "안녕"만 말한 경우는 false (단, comm_level=1에서 상황과 맞는 짧은 인사·감정 표현만 관대하게 허용).
               - 속상하거나 놀란 친구에게 "괜찮아?", "힘내"처럼 짧게 안부를 묻거나 응원하는 말은 true.
               - 공감 낱말이 들어 있어도 친구를 무시하거나("속상하든 말든 상관없어") 탓하는 말("네가 새치기했잖아")이면 false.
               - isGuided=true(모범 답안 따라 하기)이고 핵심 의미가 통하면 true.
            3. npcReaction: 45자 이내로 방금 아이가 한 말에 자연스럽게 이어지는 따뜻한 친구 반응 1~2문장만 출력 ("또 만나자" 같은 마무리 작별 인사 중복 금지).
            4. 시도=1이고 isSpeechOk=false일 때는 모범 답안 문장을 직접 알려주지 말고, 자연스럽게 반응하며 1회 다시 말해 보도록 격려하세요.
            5. 출력 JSON 스키마(다른 키 추가 금지):
            {"isSpeechOk":true,"npcReaction":"..."}
            """;

    public String buildSystemPrompt() {
        return SYSTEM_PROMPT;
    }

    public String buildUserPrompt(
            VideoLetterEvaluateRequest req,
            boolean expressionOk,
            String speechText
    ) {
        String npcName = (req.npcName() == null || req.npcName().isBlank()) ? "민수" : req.npcName().trim();
        String topicTitle = req.topicTitle() != null ? req.topicTitle() : "친구와의 대화";
        String situation = req.topicSituation() != null ? req.topicSituation() : "";

        return """
                NPC=%s, comm_level=%d, 시도=%d/3, 따라하기(isGuided)=%s
                주제: %s (%s), 목표감정=%s, 표정일치=%s
                아동발화: "%s"
                """.formatted(
                npcName,
                req.commLevel(),
                req.attemptNo(),
                req.isGuided(),
                topicTitle,
                situation,
                req.targetEmotion().name(),
                expressionOk,
                speechText
        );
    }
}
