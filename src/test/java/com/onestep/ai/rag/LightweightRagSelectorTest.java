package com.onestep.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.List;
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

        assertThat(selected).hasSize(3);
        // 1순위: 놀이터(PLAYGROUND) + 함께 화내주기 (docId=8)
        assertThat(selected.get(0).docId()).isEqualTo(8L);
        // 2순위: 공통(null) + 함께 화내주기 (docId=3)
        assertThat(selected.get(1).docId()).isEqualTo(3L);
        // 3순위: 동일 장소(PLAYGROUND) 보충 문서
        assertThat(selected.get(2).placeCode()).isEqualTo(PlaceCode.PLAYGROUND);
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
