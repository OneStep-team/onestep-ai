package com.onestep.ai.report;

import java.util.Arrays;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 모델이 쓴 글에서 기록이 뒷받침하지 않는 문장을 뺀다. */
final class ReportClaimFilter {

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[가-힣][.!?])\\s+");
    /** 이전 연습과 비교해야 할 수 있는 말. "성장할 수 있도록" 같은 바람은 빼지 않는다. */
    private static final Pattern GROWTH = Pattern.compile(
            "(성장|향상|발전|진전)[^.]{0,20}(나타났|나타나고|보였|보여|보이|확인|관찰|이루어졌|이루어지고|되었|되고|했습니다|하였|하고 있)"
                    + "|좋아졌|나아졌|(이전|지난) (회기|연습)(보다|에 비해)");
    private static final Pattern ALL_ALONE = Pattern.compile(
            "(모든|전) (과정|활동|단계|과제|문항|턴)[^.]*(독립|스스로|도움 없이)[^.]*(완료|수행|완성|마쳤|마무리|해냈)");
    private static final Pattern NEGATIVE = Pattern.compile("못|않|어려|아니|없었");

    private ReportClaimFilter() {
    }

    static GrowthReportDetail apply(GrowthReportDetail d, boolean hasPreviousRecord, boolean allAlone) {
        Predicate<String> unsupported = sentence -> !NEGATIVE.matcher(sentence).find()
                && (!hasPreviousRecord && GROWTH.matcher(sentence).find()
                || !allAlone && ALL_ALONE.matcher(sentence).find());
        return new GrowthReportDetail(
                clean(d.sessionOverview(), unsupported),
                clean(d.parentStrengthSummary(), unsupported),
                clean(d.receptiveCognitiveAnalysis(), unsupported),
                clean(d.expressiveNonverbalAnalysis(), unsupported),
                clean(d.counselorClinicalImpression(), unsupported),
                d.safetyObservation(),
                d.homeMissions(),
                d.nextSessionPlan());
    }

    /** 남는 문장이 없으면 빈 칸이 되므로 원문을 둔다. */
    private static String clean(String text, Predicate<String> unsupported) {
        String kept = Arrays.stream(SENTENCE_END.split(text))
                .filter(unsupported.negate())
                .collect(Collectors.joining(" "));
        return kept.isBlank() ? text : kept;
    }
}
