package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReportResponseParserTest {

    private final ReportResponseParser parser = new ReportResponseParser(JsonMapper.builder().build());

    private static final String VALID_JSON = """
            ```json
            {
              "sessionOverview": "민수와 놀이터에서 슬픔 감정을 연습했습니다.",
              "parentStrengthSummary": "차분하게 이야기를 끝까지 들었습니다.",
              "receptiveCognitiveAnalysis": "1턴에서 힌트 후 감정을 이해했습니다.",
              "expressiveNonverbalAnalysis": "2차 시도에서 눈맞춤 75%로 성공했습니다.",
              "counselorClinicalImpression": "수용과 표현이 고르게 향상 중입니다.",
              "safetyObservation": "특이 안전 신호는 관찰되지 않았습니다.",
              "homeMissions": [
                {
                  "title": "인형과 마음 나누기",
                  "targetSkill": "위로하기",
                  "situationAndPrep": "인형 2개를 준비합니다.",
                  "parentScriptExample": "친구가 속상해 보이네. 뭐라고 말해줄까?",
                  "coachingTip": "5초 기다려 주세요.",
                  "durationMinutes": 10
                }
              ],
              "nextSessionPlan": {
                "recommendedEmotion": "UNKNOWN_ENUM_VALUE",
                "recommendedTargetSkill": "위로하기",
                "commLevelGuidance": "현재 수준을 유지합니다.",
                "therapistFocusPoints": "자발적 눈맞춤 유지를 관찰합니다."
              }
            }
            ```
            """;

    @Test
    void replacesInternalCodesWithReaderWords() {
        assertThat(ReportResponseParser.toReaderWords("현재 comm_level=2를 유지하고 comm_level 3은 나중에 봅니다."))
                .isEqualTo("현재 의사소통 수준 2단계를 유지하고 의사소통 수준 3단계는 나중에 봅니다.");
        assertThat(ReportResponseParser.toReaderWords("“슬픔 표정(SAD)이 보였고 무응답(NO_RESPONSE)은 1회였습니다.”"))
                .isEqualTo("슬픔 표정이 보였고 무응답은 1회였습니다.");
        assertThat(ReportResponseParser.toReaderWords("촉구는 음성 지도(VOICE_COACHED_2ND)였고 목표는 NEUTRAL(차분한) 감정입니다."))
                .isEqualTo("촉구는 음성 지도였고 목표는 평온(차분한) 감정입니다.");
    }

    @Test
    void keepsQuotesPairedInParentScript() {
        String json = VALID_JSON.replace("친구가 속상해 보이네. 뭐라고 말해줄까?", "“다녀왔어?” 또는 “어서 와!”라고 말해주세요.");

        assertThat(parser.parseAndValidate(json, EmotionType.SAD, "위로하기").orElseThrow().homeMissions().getFirst().parentScriptExample())
                .isEqualTo("'다녀왔어?' 또는 '어서 와!'라고 말해주세요.");
    }

    @Test
    void keepsRecommendedEmotionCode() {
        String json = VALID_JSON.replace("UNKNOWN_ENUM_VALUE", "NEUTRAL");

        assertThat(parser.parseAndValidate(json, EmotionType.SAD, "위로하기").orElseThrow().nextSessionPlan().recommendedEmotion())
                .isEqualTo(EmotionType.NEUTRAL);
    }

    @Test
    void parsesMarkdownFencedReportJsonAndFallsBackInvalidEmotionEnum() {
        Optional<GrowthReportDetail> parsed = parser.parseAndValidate(VALID_JSON, EmotionType.SAD, "위로하기");

        assertThat(parsed).isPresent();
        assertThat(parsed.get().homeMissions()).hasSize(1);
        assertThat(parsed.get().nextSessionPlan().recommendedEmotion()).isEqualTo(EmotionType.SAD);
    }

    @Test
    void rejectsForbiddenClinicalTermsAndEmptyHomeMissions() {
        String forbidden = VALID_JSON.replace("감정을 이해했습니다.", "아이 반응이 비정상이고 틀렸다.");
        assertThat(parser.parseAndValidate(forbidden, EmotionType.SAD, "위로하기")).isEmpty();

        String noMissions = VALID_JSON.replaceFirst("(?s)\"homeMissions\":\\s*\\[.*?\\]", "\"homeMissions\": []");
        assertThat(parser.parseAndValidate(noMissions, EmotionType.SAD, "위로하기")).isEmpty();
    }
}
