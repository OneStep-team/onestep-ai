package com.onestep.ai.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.report.GrowthReportDetail.NextSessionPlan;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportClaimFilterTest {

    private static final String KEEP = "눈맞춤은 72.0%였습니다.";

    @Test
    void dropsClaimsTheRecordDoesNotSupport() {
        assertThat(filter(KEEP + " 꾸준한 시도에서 하늘이의 성장이 확연히 나타났습니다.", false, false)).isEqualTo(KEEP);
        assertThat(filter("위로 표현까지 모든 과정을 독립 완료하였습니다. " + KEEP, false, false)).isEqualTo(KEEP);
        assertThat(filter(KEEP + " 지난 회기보다 감정을 잘 읽었습니다.", false, false)).isEqualTo(KEEP);
    }

    @Test
    void keepsSupportedAndOrdinarySentences() {
        String growth = KEEP + " 이전보다 성장이 나타났습니다.";
        String alone = KEEP + " 모든 과정을 스스로 완료했습니다.";
        assertThat(filter(growth, true, false)).isEqualTo(growth);
        assertThat(filter(alone, false, true)).isEqualTo(alone);
        for (String sentence : List.of(
                "모든 턴에서 1차 독립 수행에 이르지 못했습니다.",
                "앞으로 성장할 수 있도록 격려해 주세요.",
                "2턴과 3턴은 도움 없이 수행하였습니다.")) {
            assertThat(filter(KEEP + " " + sentence, false, false)).isEqualTo(KEEP + " " + sentence);
        }
    }

    @Test
    void neverLeavesAFieldEmpty() {
        assertThat(filter("성장이 확연히 나타났습니다.", false, false)).isNotBlank();
    }

    private static String filter(String text, boolean hasPreviousRecord, boolean allAlone) {
        GrowthReportDetail detail = new GrowthReportDetail(KEEP, text, KEEP, KEEP, KEEP, KEEP, List.of(),
                new NextSessionPlan(EmotionType.SAD, "위로하기", KEEP, KEEP));
        return ReportClaimFilter.apply(detail, hasPreviousRecord, allAlone).parentStrengthSummary();
    }
}
