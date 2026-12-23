package com.onestep.ai.report;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.report.GrowthReportDetail.HomeMissionItem;
import com.onestep.ai.report.GrowthReportDetail.NextSessionPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 7단계 AI 성장 리포트 JSON 응답 파서 및 비낙인·금지어 검증기.
 */
@Component
public class ReportResponseParser {

    private static final List<String> FORBIDDEN_CLINICAL_TERMS = List.of(
            "틀렸어", "틀렸다", "오답이다", "장애가 심하", "자폐가 심하", "비정상", "결함"
    );

    private final JsonMapper jsonMapper;

    public ReportResponseParser(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public Optional<GrowthReportDetail> parseAndValidate(String rawText, EmotionType fallbackEmotion, String fallbackSkill) {
        if (rawText == null || rawText.isBlank()) {
            return Optional.empty();
        }
        String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawText);
        if (containsForbiddenTerm(cleaned)) {
            return Optional.empty();
        }
        try {
            JsonNode root = jsonMapper.readTree(cleaned);
            if (!root.isObject()) {
                return Optional.empty();
            }
            String overview = text(root, "sessionOverview");
            String parentStrength = text(root, "parentStrengthSummary");
            String receptive = text(root, "receptiveCognitiveAnalysis");
            String expressive = text(root, "expressiveNonverbalAnalysis");
            String counselor = text(root, "counselorClinicalImpression");
            String safety = text(root, "safetyObservation");

            if (isAnyBlank(overview, parentStrength, receptive, expressive, counselor, safety)) {
                return Optional.empty();
            }

            List<HomeMissionItem> missions = new ArrayList<>();
            JsonNode missionsNode = root.path("homeMissions");
            if (missionsNode.isArray()) {
                for (JsonNode m : missionsNode) {
                    String title = text(m, "title");
                    String skill = text(m, "targetSkill");
                    String prep = text(m, "situationAndPrep");
                    // 화면이 예시 전체를 큰따옴표로 감싸므로 안쪽 인용은 작은따옴표로 쓴다.
                    String script = text(m, "parentScriptExample").replaceAll("[\"“”]", "'");
                    String tip = text(m, "coachingTip");
                    int minutes = m.path("durationMinutes").asInt(10);
                    if (!isAnyBlank(title, prep, script)) {
                        missions.add(new HomeMissionItem(
                                title,
                                !skill.isBlank() ? skill : fallbackSkill,
                                prep,
                                script,
                                tip.isBlank() ? "아이가 답할 때까지 5초 이상 여유 있게 기다려 주세요." : tip,
                                Math.clamp(minutes, 3, 30)
                        ));
                    }
                }
            }
            if (missions.isEmpty()) {
                return Optional.empty();
            }

            JsonNode planNode = root.path("nextSessionPlan");
            EmotionType recEmotion = EmotionType.parseOrDefault(planNode.path("recommendedEmotion").asString(""), fallbackEmotion);
            String recSkill = text(planNode, "recommendedTargetSkill");
            if (recSkill.isBlank()) {
                recSkill = fallbackSkill;
            }
            String levelGuide = text(planNode, "commLevelGuidance");
            String focus = text(planNode, "therapistFocusPoints");
            if (isAnyBlank(levelGuide, focus)) {
                return Optional.empty();
            }

            return Optional.of(new GrowthReportDetail(
                    overview,
                    parentStrength,
                    receptive,
                    expressive,
                    counselor,
                    safety,
                    List.copyOf(missions),
                    new NextSessionPlan(recEmotion, recSkill, levelGuide, focus)
            ));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private static boolean containsForbiddenTerm(String text) {
        for (String term : FORBIDDEN_CLINICAL_TERMS) {
            if (text.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.isMissingNode()) {
            return "";
        }
        String val = node.path(field).asString("");
        return val != null ? toReaderWords(val.trim()) : "";
    }

    /** 보호자가 읽는 글이므로 모델이 옮겨 적은 내부 코드값을 우리말로 바꾸거나 지운다. */
    static String toReaderWords(String text) {
        String words = ReportWords.toKorean(text)
                .replaceAll("comm_level\\s*=?\\s*([123])(?!\\d)[을를](?=\\s)", "의사소통 수준 $1단계를")
                .replaceAll("comm_level\\s*=?\\s*([123])(?!\\d)[은는](?=\\s)", "의사소통 수준 $1단계는")
                .replaceAll("comm_level\\s*=?\\s*([123])(?!\\d)", "의사소통 수준 $1단계");
        // 글 전체를 감싼 따옴표만 벗긴다. 안에 따옴표가 더 있으면 짝이 깨지므로 그대로 둔다.
        return words.replaceAll("^[\"“”]([^\"“”]*)[\"“”]$", "$1");
    }

    private static boolean isAnyBlank(String... values) {
        for (String v : values) {
            if (v == null || v.isBlank()) {
                return true;
            }
        }
        return false;
    }
}
