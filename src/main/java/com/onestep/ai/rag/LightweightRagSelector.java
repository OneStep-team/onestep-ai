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
 * 3순위: 감정에 맞는 기본 기술 자료 보충 → 최대 maxDocs(기본 3건) 선별
 * 목표 기술 이름이 자료의 기술 이름과 달라도 같은 뜻이면 연결하고(예: 축하하기 → 감정 공감),
 * 장소만 같고 기술·감정이 상관없는 자료는 넣지 않는다.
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
        String canonicalSkill = canonicalSkill(targetSkill, fallbackSkill);
        // 전달받은 자료에 이 기술이 없으면 내장 자료로 채운다.
        if (deduplicated.values().stream().noneMatch(doc -> matchesSkill(doc.targetSkill(), canonicalSkill))) {
            defaultRagCatalog.all().stream()
                    .filter(doc -> matchesSkill(doc.targetSkill(), canonicalSkill))
                    .forEach(doc -> deduplicated.putIfAbsent("ID:" + doc.docId(), doc));
        }

        // 평온은 거절과 뜻이 이어지지 않으므로, 인사·부탁 같은 연습에 거절 자료를 보태지 않는다.
        boolean supplementByEmotion = emotion != EmotionType.NEUTRAL;
        return deduplicated.values().stream()
                .filter(doc -> matchesSkill(doc.targetSkill(), canonicalSkill)
                        || supplementByEmotion && matchesSkill(doc.targetSkill(), fallbackSkill))
                .sorted(Comparator
                        .comparingInt((RagDocumentInput doc) -> score(doc, placeCode, canonicalSkill, fallbackSkill))
                        .reversed()
                        .thenComparing(doc -> doc.docId() != null ? doc.docId() : Long.MAX_VALUE))
                .limit(limit)
                .toList();
    }

    /** 감정을 보지 않고 이름만으로 자료를 고를 수 있는 기술인지 */
    public boolean knowsSkill(String targetSkill) {
        String skill = normalize(targetSkill);
        return !isEmotionDependent(skill) && SKILL_ALIASES.values().stream().flatMap(List::stream).anyMatch(skill::contains);
    }

    private static boolean isEmotionDependent(String normalizedSkill) {
        return normalizedSkill.isEmpty() || normalizedSkill.contains("감정공감")
                || normalizedSkill.contains("공감표현") || normalizedSkill.contains("감정표현");
    }

    public String formatForPrompt(List<RagDocumentInput> selected) {
        if (selected == null || selected.isEmpty()) {
            return "- (기본 사회성 훈련 원칙 적용)";
        }
        return selected.stream()
                .map(doc -> "- [" + safeText(doc.title()) + "] " + safeText(doc.content()))
                .collect(Collectors.joining("\n"));
    }

    /** 대화 생성에는 [대화 지도 원칙]만 쓴다. 가정 연계 활동은 리포트용이라 뺀다. */
    public String formatForDialogue(List<RagDocumentInput> selected) {
        if (selected == null || selected.isEmpty()) {
            return formatForPrompt(selected);
        }
        return formatForPrompt(selected.stream()
                .map(doc -> new RagDocumentInput(doc.docId(), doc.placeCode(), doc.targetSkill(), doc.title(),
                        dialoguePart(doc.content()), doc.source()))
                .toList());
    }

    private static String dialoguePart(String content) {
        int home = content.indexOf("[가정 연계 활동]");
        return home > 0 ? content.substring(0, home).trim() : content;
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
            score += 20;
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

    /** 뜻이 같은 기술 이름을 자료의 기술 이름으로 바꾼다. 감정에 따라 뜻이 갈리는 이름은 감정 기본 기술을 따른다. */
    private static String canonicalSkill(String targetSkill, String fallbackSkill) {
        String skill = normalize(targetSkill);
        if (isEmotionDependent(skill)) {
            return fallbackSkill;
        }
        for (Map.Entry<String, List<String>> alias : SKILL_ALIASES.entrySet()) {
            if (alias.getValue().stream().anyMatch(skill::contains)) {
                return alias.getKey();
            }
        }
        return fallbackSkill;
    }

    private static final Map<String, List<String>> SKILL_ALIASES = new LinkedHashMap<>();

    static {
        SKILL_ALIASES.put("정중한 거절", List.of("거절"));
        SKILL_ALIASES.put("부탁하기", List.of("부탁"));
        SKILL_ALIASES.put("인사하기", List.of("인사"));
        SKILL_ALIASES.put("차례 기다리기", List.of("차례", "순서", "기다리", "줄서", "양보", "규칙"));
        SKILL_ALIASES.put("함께 화내주기", List.of("화내", "속상한마음", "감정조절", "편들"));
        SKILL_ALIASES.put("위로하기", List.of("위로", "도움", "도와", "격려"));
        SKILL_ALIASES.put("놀람 반응하기", List.of("놀람", "놀란", "안부", "살피", "안전"));
        SKILL_ALIASES.put("감정 공감", List.of("기쁨", "축하", "칭찬"));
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
