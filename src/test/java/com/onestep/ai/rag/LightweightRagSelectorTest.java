package com.onestep.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LightweightRagSelectorTest {

    private final LightweightRagSelector selector = new LightweightRagSelector(new DefaultRagCatalog());

    @Test
    void ranksPlaceAndSkillMatchFirstThenCommonSkillThenPlaceSupplement() {
        List<RagDocumentInput> selected = selector.selectTopDocuments(
                List.of(),
                PlaceCode.PLAYGROUND,
                "함께 화내주기",
                EmotionType.ANGRY,
                3
        );

        // 놀이터라도 화난 상황과 상관없는 자료(거절하기 등)로 3건을 억지로 채우지 않는다.
        assertThat(selected).hasSize(2);
        // 1순위: 놀이터(PLAYGROUND) + 함께 화내주기 (docId=8)
        assertThat(selected.get(0).docId()).isEqualTo(8L);
        // 2순위: 공통(null) + 함께 화내주기 (docId=3)
        assertThat(selected.get(1).docId()).isEqualTo(3L);
    }

    /** 추천 엔진이 고를 수 있는 모든 기술 × 장소에서 기술에 맞는 자료가 첫 번째로 온다. */
    @Test
    void everyRecommendedSkillFindsItsDocument() {
        Map<String, String> expected = Map.ofEntries(
                Map.entry("HAPPY/감정 공감", "감정 공감"), Map.entry("HAPPY/기쁨 나누기", "감정 공감"), Map.entry("HAPPY/축하하기", "감정 공감"),
                Map.entry("SAD/위로하기", "위로하기"), Map.entry("SAD/공감 표현하기", "위로하기"), Map.entry("SAD/도움 제안하기", "위로하기"),
                Map.entry("ANGRY/차례 지키기", "차례 기다리기"), Map.entry("ANGRY/속상한 마음 표현하기", "함께 화내주기"), Map.entry("ANGRY/감정 조절", "함께 화내주기"),
                Map.entry("SURPRISED/상황 살피기", "놀람 반응하기"), Map.entry("SURPRISED/안부 묻기", "놀람 반응하기"), Map.entry("SURPRISED/감정 표현하기", "놀람 반응하기"),
                Map.entry("NEUTRAL/차분하게 인사하기", "인사하기"), Map.entry("NEUTRAL/기다리기", "차례 기다리기"), Map.entry("NEUTRAL/부탁하기", "부탁하기"));
        // BE가 보내는 DB 자료는 12건이라 인사·부탁은 내장 자료로 채워야 한다.
        List<RagDocumentInput> fromDb = new DefaultRagCatalog().all().subList(0, 12);
        expected.forEach((key, documentSkill) -> {
            String[] parts = key.split("/");
            for (PlaceCode place : PlaceCode.values()) {
                assertThat(selector.selectTopDocuments(fromDb, place, parts[1], EmotionType.valueOf(parts[0]), 3))
                        .as(place + " " + key).isNotEmpty()
                        .first().extracting(RagDocumentInput::targetSkill).isEqualTo(documentSkill);
            }
        });
    }

    @Test
    void greetingPracticeDoesNotBringRefusalDocuments() {
        assertThat(selector.selectTopDocuments(null, PlaceCode.PLAYGROUND, "차분하게 인사하기", EmotionType.NEUTRAL, 3))
                .isNotEmpty().extracting(RagDocumentInput::targetSkill).containsOnly("인사하기");
    }

    @Test
    void dialoguePromptLeavesOutHomeActivities() {
        List<RagDocumentInput> selected = selector.selectTopDocuments(null, PlaceCode.BAKERY, "위로하기", EmotionType.SAD, 3);
        assertThat(selector.formatForDialogue(selected)).contains("[대화 지도 원칙]").doesNotContain("가정 연계");
        assertThat(selector.formatForPrompt(selected)).contains("가정 연계");
    }

    @Test
    void formatsSelectedDocumentsCompactlyForPrompt() {
        List<RagDocumentInput> selected = selector.selectTopDocuments(
                null,
                PlaceCode.BAKERY,
                "위로하기",
                EmotionType.SAD,
                2
        );

        String formatted = selector.formatForPrompt(selected);
        assertThat(selected).hasSize(2);
        assertThat(selected.get(0).docId()).isEqualTo(11L);
        assertThat(selected.get(1).docId()).isEqualTo(2L);
        assertThat(formatted).contains("[원하는 물건이 없을 때의 실망·슬픔 위로]");
    }
}
