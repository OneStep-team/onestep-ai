package com.onestep.ai.report;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 리포트에 나오면 안 되는 내부 코드값을 보호자가 읽는 말로 바꾼다.
 * 모델에게 주는 자료와 모델이 쓴 글에 같은 말을 쓴다.
 */
final class ReportWords {

    private static final Map<String, String> WORDS = new LinkedHashMap<>();

    static {
        WORDS.put("HAPPY", "기쁨");
        WORDS.put("SAD", "슬픔");
        WORDS.put("ANGRY", "화남");
        WORDS.put("SURPRISED", "놀람");
        WORDS.put("NEUTRAL", "평온");
        WORDS.put("EMOTION", "감정 읽기");
        WORDS.put("SITUATION", "상황 이해");
        WORDS.put("REACTION", "반응 고르기");
        WORDS.put("CLOSING", "마무리");
        WORDS.put("INDEPENDENT", "도움 없이 스스로");
        WORDS.put("VERBAL_HINT", "말로 준 힌트");
        WORDS.put("VISUAL_HIGHLIGHT", "정답 강조");
        WORDS.put("UNKNOWN_ASSISTED", "'잘 모르겠어' 뒤 도움");
        WORDS.put("NOT_RECORDED", "기록 없음");
        WORDS.put("INDEPENDENT_1ST", "1차에 스스로 성공");
        WORDS.put("VOICE_COACHED_2ND", "음성 안내를 듣고 2차에 성공");
        WORDS.put("GUIDED_MODELING_3RD", "예시를 따라 하며 성공");
        WORDS.put("NOT_COMPLETED", "완성하지 못함");
        WORDS.put("SKIPPED_QUIT", "영상편지를 하지 않음");
        WORDS.put("RECEPTIVE_HIGHER_THAN_EXPRESSIVE", "이해가 표현보다 높음");
        WORDS.put("EXPRESSIVE_HIGHER_THAN_RECEPTIVE", "표현이 이해보다 높음");
        WORDS.put("BALANCED_HIGH", "이해와 표현이 고르게 높음");
        WORDS.put("BOTH_NEED_SUPPORT", "이해와 표현 모두 도움 필요");
        WORDS.put("CHAT_ONLY_SESSION", "짧은 대화만 진행");
        WORDS.put("EXPRESSION_MISMATCH", "표정이 목표와 다름");
        WORDS.put("SPEECH_MISMATCH", "말이 상황과 다름");
        WORDS.put("BOTH_MISMATCH", "표정과 말이 모두 다름");
        WORDS.put("SAFETY_BLOCKED", "위험 발화로 중단");
        WORDS.put("NO_FACE", "얼굴이 보이지 않음");
        WORDS.put("NO_RESPONSE", "무응답");
        WORDS.put("VIDEO_LETTER", "영상편지");
        WORDS.put("QUIT", "그만하기 선택");
        WORDS.put("SHORT_CHAT", "짧은 대화");
        WORDS.put("SELF_HARM", "자해");
        WORDS.put("VIOLENCE", "폭력");
        WORDS.put("ANXIETY", "불안");
        WORDS.put("SUNNY", "맑음");
        WORDS.put("CLOUDY", "흐림");
        WORDS.put("RAINY", "비");
        WORDS.put("SNOWY", "눈");
    }

    private static final String CODES = WORDS.keySet().stream().collect(Collectors.joining("|", "(?:", ")"));
    private static final Pattern CODE = Pattern.compile("(?<![A-Za-z0-9_])" + CODES + "(?![A-Za-z0-9_])");
    /** "슬픔 표정(SAD)"처럼 우리말 뒤에 덧붙인 코드 */
    private static final Pattern CODE_IN_PARENTHESES = Pattern.compile(
            "(?<=[가-힣]) ?\\((?:" + CODES + "|PLAYGROUND|BAKERY|(?i:verbal hint|visual highlight))\\)");

    private ReportWords() {
    }

    static String toKorean(String text) {
        String withoutNotes = CODE_IN_PARENTHESES.matcher(text).replaceAll("");
        return CODE.matcher(withoutNotes).replaceAll(match -> WORDS.get(match.group()));
    }
}
