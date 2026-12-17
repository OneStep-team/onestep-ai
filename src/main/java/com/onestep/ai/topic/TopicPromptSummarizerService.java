package com.onestep.ai.topic;

import com.onestep.ai.client.AiExecutionResult;
import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.safety.SafetyBlockedException;
import com.onestep.ai.safety.SafetyCheckResult;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.SafetyInputGuardrail;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.UserMessage;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보호자가 입력한 긴 연습 요청 프롬프트를 ERD v5 practice_topics 컬럼 형식으로 구조화하는 서비스.
 * gpt-6-luna(1 Credit)를 사용하며, Mock/오류/타임아웃 시에도 규칙 기반 요약을 안전 반환한다.
 */
@Service
public class TopicPromptSummarizerService {

    private static final List<String> STANDARD_SKILLS = List.of(
            "감정 공감", "위로하기", "함께 화내주기", "놀람 반응하기", "정중한 거절", "차례 기다리기"
    );

    interface TopicSummarizerAi {
        String summarize(@UserMessage String prompt);
    }

    private final GmsAiProperties properties;
    private final TopicSummarizerAi summarizerAi;
    private final AiResilientExecutor resilientExecutor;
    private final SafetyGuardService safetyGuardService;
    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public TopicPromptSummarizerService(
            GmsAiProperties properties,
            @Qualifier("fastRefineModel") ChatModel fastRefineModel,
            AiResilientExecutor resilientExecutor,
            SafetyGuardService safetyGuardService,
            SafetyInputGuardrail safetyInputGuardrail,
            ChildSafeJsonOutputGuardrail outputGuardrail,
            JsonMapper jsonMapper
    ) {
        this.properties = properties;
        this.summarizerAi = AiServices.builder(TopicSummarizerAi.class)
                .chatModel(fastRefineModel)
                .inputGuardrails(safetyInputGuardrail)
                .build();
        this.resilientExecutor = resilientExecutor;
        this.safetyGuardService = safetyGuardService;
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public TopicSummarizeResponse summarize(TopicSummarizeRequest request) {
        long startNanos = System.nanoTime();
        TopicSummarizeRequest req = request != null
                ? request
                : new TopicSummarizeRequest(PlaceCode.PLAYGROUND, "", null);

        SafetyCheckResult safety = safetyGuardService.checkText(req.rawGuardianPrompt());
        if (safety.blocked()) {
            return new TopicSummarizeResponse(
                    null,
                    req.preferredEmotion() != null ? req.preferredEmotion() : EmotionType.NEUTRAL,
                    null,
                    "감정 공감",
                    1,
                    false,
                    true,
                    safety.stabilizingMessage(),
                    elapsedMs(startNanos)
            );
        }

        if (req.rawGuardianPrompt().isBlank()) {
            return deterministicSummary(req, false, elapsedMs(startNanos));
        }

        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            return deterministicSummary(req, false, elapsedMs(startNanos));
        }

        String prompt = buildPrompt(req);
        AiExecutionResult<TopicSummarizeResponse> result = resilientExecutor.execute(
                () -> callAndParse(prompt, req),
                res -> res != null && (res.blocked() || (res.title() != null && !res.title().isBlank()
                        && res.situation() != null && !res.situation().isBlank())),
                () -> deterministicSummary(req, true, 0L)
        );

        TopicSummarizeResponse data = result.data();
        if (data.blocked()) {
            return new TopicSummarizeResponse(
                    null, data.npcEmotion(), null, data.targetSkill(), data.difficulty(),
                    false, true, data.stabilizingMessage(), result.elapsedMs()
            );
        }
        return new TopicSummarizeResponse(
                data.title(),
                data.npcEmotion(),
                data.situation(),
                data.targetSkill(),
                data.difficulty(),
                result.fallback(),
                false,
                null,
                result.elapsedMs()
        );
    }

    private TopicSummarizeResponse callAndParse(String prompt, TopicSummarizeRequest req) {
        String raw;
        try {
            raw = summarizerAi.summarize(prompt);
        } catch (InputGuardrailException ex) {
            if (ex.getCause() instanceof SafetyBlockedException blockedEx) {
                return new TopicSummarizeResponse(
                        null,
                        req.preferredEmotion() != null ? req.preferredEmotion() : EmotionType.NEUTRAL,
                        null,
                        "감정 공감",
                        1,
                        false,
                        true,
                        blockedEx.getSafetyResult().stabilizingMessage(),
                        0L
                );
            }
            throw ex;
        }
        if (!outputGuardrail.validateRawText(raw).isSuccess()) {
            throw new IllegalArgumentException("OutputGuardrail 검증 실패");
        }
        String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(raw);
        JsonNode root = jsonMapper.readTree(cleaned);

        String title = clampText(root.path("title").asString(""), 100);
        String situation = clampText(root.path("situation").asString(""), 220);
        EmotionType emotion = EmotionType.parseOrDefault(
                root.path("npcEmotion").asString(null),
                req.preferredEmotion() != null ? req.preferredEmotion() : inferEmotion(req.rawGuardianPrompt())
        );
        String targetSkill = normalizeSkill(
                root.path("targetSkill").asString(null),
                inferSkill(emotion, req.rawGuardianPrompt())
        );
        int difficulty = Math.clamp(root.path("difficulty").asInt(inferDifficulty(req.rawGuardianPrompt())), 1, 3);

        return new TopicSummarizeResponse(title, emotion, situation, targetSkill, difficulty, false, false, null, 0L);
    }

    private String buildPrompt(TopicSummarizeRequest req) {
        String placeLabel = req.placeCode() == PlaceCode.BAKERY ? "빵집(지유)" : "놀이터(민수)";
        String preferredHint = req.preferredEmotion() != null
                ? "우선 감정 힌트: " + req.preferredEmotion().name()
                : "감정 자동 선택(HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL)";

        return """
                당신은 발달장애 아동 사회성 연습 주제 구조화 도우미입니다.
                보호자가 입력한 요청을 장소(%s)에 맞는 연습 주제 JSON으로 핵심만 요약하세요.
                %s
                targetSkill은 반드시 다음 6개 중 하나만 선택하세요: 감정 공감, 위로하기, 함께 화내주기, 놀람 반응하기, 정중한 거절, 차례 기다리기.
                difficulty는 1~3 정수입니다.
                비난 표현("틀렸어" 등)과 폭력 묘사는 절대 쓰지 말고, 순수 JSON만 반환하세요:
                {"title":"20자 이내 제목","npcEmotion":"HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL","situation":"핵심 상황 1~2문장","targetSkill":"표준6종중1개","difficulty":1}

                보호자 입력: %s
                """.formatted(placeLabel, preferredHint, req.rawGuardianPrompt());
    }

    private TopicSummarizeResponse deterministicSummary(TopicSummarizeRequest req, boolean fallback, long elapsedMs) {
        String text = req.rawGuardianPrompt().trim();
        EmotionType emotion = req.preferredEmotion() != null
                ? req.preferredEmotion()
                : inferEmotion(text);
        String skill = inferSkill(emotion, text);
        int difficulty = inferDifficulty(text);

        if (text.isEmpty()) {
            TopicCandidate fallbackTopic = TopicRecommendationEngine.builtinDefault(req.placeCode());
            return new TopicSummarizeResponse(
                    fallbackTopic.title(),
                    fallbackTopic.npcEmotion(),
                    fallbackTopic.situation(),
                    fallbackTopic.targetSkill(),
                    fallbackTopic.difficulty(),
                    fallback,
                    false,
                    null,
                    elapsedMs
            );
        }

        String title = buildCompactTitle(text, emotion);
        String situation = text.length() <= 120 ? text : text.substring(0, 117) + "...";
        return new TopicSummarizeResponse(
                title,
                emotion,
                situation,
                skill,
                difficulty,
                fallback,
                false,
                null,
                elapsedMs
        );
    }

    private static String normalizeSkill(String raw, String fallback) {
        if (raw != null && !raw.isBlank()) {
            String trimmed = raw.trim();
            for (String skill : STANDARD_SKILLS) {
                if (skill.equals(trimmed) || trimmed.contains(skill)) {
                    return skill;
                }
            }
        }
        return fallback;
    }

    private static EmotionType inferEmotion(String text) {
        if (text.contains("슬프") || text.contains("속상") || text.contains("울")) {
            return EmotionType.SAD;
        }
        if (text.contains("화") || text.contains("새치기") || text.contains("짜증")) {
            return EmotionType.ANGRY;
        }
        if (text.contains("놀라") || text.contains("깜짝")) {
            return EmotionType.SURPRISED;
        }
        if (text.contains("거절") || text.contains("기다리") || text.contains("차례") || text.contains("쉬고")) {
            return EmotionType.NEUTRAL;
        }
        return EmotionType.HAPPY;
    }

    private static String inferSkill(EmotionType emotion, String text) {
        if (text.contains("거절") || text.contains("싫다") || text.contains("쉬고")) {
            return "정중한 거절";
        }
        if (text.contains("줄") || text.contains("순서") || text.contains("차례") || text.contains("기다리")) {
            return "차례 기다리기";
        }
        return switch (emotion) {
            case HAPPY -> "감정 공감";
            case SAD -> "위로하기";
            case ANGRY -> "함께 화내주기";
            case SURPRISED -> "놀람 반응하기";
            case NEUTRAL -> "정중한 거절";
        };
    }

    private static int inferDifficulty(String text) {
        if (text.contains("거절") || text.contains("이유") || text.contains("설명") || text.contains("양보")) {
            return 2;
        }
        return 1;
    }

    private static String buildCompactTitle(String text, EmotionType emotion) {
        String cleaned = text.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= 20) {
            return cleaned;
        }
        return switch (emotion) {
            case HAPPY -> "기쁜 마음 나누기 연습";
            case SAD -> "속상한 친구 위로 연습";
            case ANGRY -> "차례·규칙 속상함 나누기";
            case SURPRISED -> "깜짝 놀란 마음 살피기";
            case NEUTRAL -> "차분한 거절·기다리기 연습";
        };
    }

    private static String clampText(String value, int maxLen) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
