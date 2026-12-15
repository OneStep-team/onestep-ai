package com.onestep.ai.rag;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 3단계 우선순위 경량 RAG 선택기 (F1310, F1314 공용).
 * 1순위: 장소 + 목표 기술 정확 일치
 * 2순위: 전 장소 공통(placeCode=null) + 목표 기술 일치
 * 3순위: 동일 장소 또는 감정 매핑 기본 기술 보충 → 총 maxDocs(기본 3건) 선별
 */
@Component
public class LightweightRagSelector {

    private final DefaultRagCatalog defaultRagCatalog;

    public LightweightRagSelector(DefaultRagCatalog defaultRagCatalog) {
        this.defaultRagCatalog = defaultRagCatalog;
    }

    public List<RagDocumentInput> selectTopDocuments(
            List<RagDocumentInput> candidates,
            PlaceCode placeCode,
            String targetSkill,
            EmotionType emotion,
            int maxDocs
    ) {
        int limit = maxDocs <= 0 ? 3 : maxDocs;
        List<RagDocumentInput> pool = (candidates == null || candidates.isEmpty())
                ? defaultRagCatalog.all()
                : candidates;

        Map<String, RagDocumentInput> deduplicated = new LinkedHashMap<>();
        for (RagDocumentInput doc : pool) {
            if (doc == null || doc.content() == null || doc.content().isBlank()) {
                continue;
            }
            String key = doc.docId() != null
                    ? "ID:" + doc.docId()
                    : "TITLE:" + safeLower(doc.title());
            deduplicated.putIfAbsent(key, doc);
        }

        String fallbackSkill = fallbackSkillForEmotion(emotion);

        return deduplicated.values().stream()
                .sorted(Comparator
                        .comparingInt((RagDocumentInput doc) -> score(doc, placeCode, targetSkill, fallbackSkill))
                        .reversed()
                        .thenComparing(doc -> doc.docId() != null ? doc.docId() : Long.MAX_VALUE))
                .limit(limit)
                .toList();
    }

    public String formatForPrompt(List<RagDocumentInput> selected) {
        if (selected == null || selected.isEmpty()) {
            return "- (기본 사회성 훈련 원칙 적용)";
        }
        return selected.stream()
                .map(doc -> "- [" + safeText(doc.title()) + "] " + safeText(doc.content()))
                .collect(Collectors.joining("\n"));
    }

    private int score(
            RagDocumentInput doc,
            PlaceCode placeCode,
            String targetSkill,
            String fallbackSkill
    ) {
        boolean samePlace = placeCode != null && doc.placeCode() == placeCode;
        boolean isCommon = doc.placeCode() == null;
        boolean matchesSkill = matchesSkill(doc.targetSkill(), targetSkill);

        if (samePlace && matchesSkill) {
            return 100;
        }
        if (isCommon && matchesSkill) {
            return 70;
        }

        int score = 0;
        if (samePlace) {
            score += 40;
        }
        if (matchesSkill(doc.targetSkill(), fallbackSkill)) {
            score += 35;
        }
        if (isCommon) {
            score += 10;
        }
        return score;
    }

    private static boolean matchesSkill(String docSkill, String querySkill) {
        String a = normalize(docSkill);
        String b = normalize(querySkill);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return a.equals(b) || a.contains(b) || b.contains(a);
    }

    private static String fallbackSkillForEmotion(EmotionType emotion) {
        if (emotion == null) {
            return "감정 공감";
        }
        return switch (emotion) {
            case HAPPY -> "감정 공감";
            case SAD -> "위로하기";
            case ANGRY -> "함께 화내주기";
            case SURPRISED -> "놀람 반응하기";
            case NEUTRAL -> "정중한 거절";
        };
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
    }

    private static String safeText(String value) {
        return value == null ? "" : value.trim();
    }
}
