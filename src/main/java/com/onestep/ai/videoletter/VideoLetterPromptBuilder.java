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
               - 주제·상황·감정에 어울리는 인사, 축하, 위로, 편들기, 공감, 관련 대답(창의적 표현 포함)이면 true.
               - 주제와 전혀 무관한 엉뚱한 말(예: 급식 메뉴, TV 이야기, 아무 뜻 없는 단어)이면 false.
               - isGuided=true(모범 답안 따라 하기)이고 핵심 의미가 통하면 true.
            3. npcReaction: 35자 이내 짧은 친구 반응 1문장 (칭찬 또는 다정한 재도전 격려).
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
            ExpressionCue cue,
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
