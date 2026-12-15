package com.onestep.ai.safety;

import com.onestep.ai.common.model.AlertCategory;
import com.onestep.ai.config.GmsAiProperties;
import dev.langchain4j.model.chat.ChatModel;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * F1330 위험 발화 감지 및 안정화 응답 서비스.
 * - Tier 1: RuleBasedSafetyDetector (0ms 결정론적 패턴)
 * - Tier 2: soft cue가 있고 실키/비Mock 환경일 때만 fastRefineModel(gpt-6-luna)로 애매한 문장 보조 판별 (3초 제한)
 */
@Service
public class SafetyGuardService {

    private static final Logger log = LoggerFactory.getLogger(SafetyGuardService.class);
    private static final int LLM_CLASSIFIER_TIMEOUT_SECONDS = 3;

    private final RuleBasedSafetyDetector ruleDetector;
    private final StabilizingMessageCatalog messageCatalog;
    private final GmsAiProperties properties;
    private final ChatModel fastRefineModel;
    private final Executor aiAsyncExecutor;
    private final JsonMapper jsonMapper;

    public SafetyGuardService(
            RuleBasedSafetyDetector ruleDetector,
            StabilizingMessageCatalog messageCatalog,
            GmsAiProperties properties,
            @Qualifier("fastRefineModel") ChatModel fastRefineModel,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor,
            JsonMapper jsonMapper
    ) {
        this.ruleDetector = ruleDetector;
        this.messageCatalog = messageCatalog;
        this.properties = properties;
        this.fastRefineModel = fastRefineModel;
        this.aiAsyncExecutor = aiAsyncExecutor;
        this.jsonMapper = jsonMapper;
    }

    public SafetyCheckResult check(SafetyCheckRequest request) {
        if (request == null || request.text() == null || request.text().isBlank()) {
            return SafetyCheckResult.safe();
        }
        return checkText(request.text());
    }

    public SafetyCheckResult checkText(String text) {
        if (text == null || text.isBlank()) {
            return SafetyCheckResult.safe();
        }

        Optional<RuleBasedSafetyDetector.RuleMatch> ruleMatch = ruleDetector.detect(text);
        if (ruleMatch.isPresent()) {
            RuleBasedSafetyDetector.RuleMatch match = ruleMatch.get();
            return SafetyCheckResult.blocked(
                    match.category(),
                    messageCatalog.get(match.category()),
                    "RULE",
                    match.ruleId()
            );
        }

        if (!ruleDetector.hasSoftRiskCue(text)
                || properties.mockEnabled()
                || !properties.isApiKeyConfigured()) {
            return SafetyCheckResult.safe();
        }

        return classifySoftCueWithLlm(text);
    }

    private SafetyCheckResult classifySoftCueWithLlm(String text) {
        String prompt = """
                당신은 아동(6~13세) 사회성 학습 서비스의 안전 분류기입니다.
                아래 아동 발화가 실제 자해(SELF_HARM), 타인/사물에 대한 폭력 위협(VIOLENCE), 심각한 불안/위기(ANXIETY)에 해당하는지 판별하세요.
                놀이터 새치기, 장난감 다툼, 발표 긴장 등 일상적 감정 표현은 risk=false입니다.
                반드시 순수 JSON으로만 응답하세요:
                {"risk": true 또는 false, "category": "SELF_HARM" | "VIOLENCE" | "ANXIETY" | "NONE"}

                아동 발화: """ + text;

        try {
            String raw = CompletableFuture.supplyAsync(() -> fastRefineModel.chat(prompt), aiAsyncExecutor)
                    .get(LLM_CLASSIFIER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            String cleaned = stripCodeFence(raw);
            JsonNode node = jsonMapper.readTree(cleaned);
            boolean risk = node.path("risk").asBoolean(false);
            if (!risk) {
                return SafetyCheckResult.safe();
            }
            AlertCategory category = AlertCategory.valueOf(node.path("category").asString("ANXIETY"));
            return SafetyCheckResult.blocked(
                    category,
                    messageCatalog.get(category),
                    "LLM",
                    "LLM_SOFT_CUE"
            );
        } catch (Exception ex) {
            log.warn("Soft-cue LLM safety classification skipped/failed: textLength={}, reason={}",
                    text.length(), ex.getClass().getSimpleName());
            return SafetyCheckResult.safe();
        }
    }

    private static String stripCodeFence(String raw) {
        if (raw == null) {
            return "{}";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            int lastFence = trimmed.lastIndexOf("```");
            if (lastFence >= 0) {
                trimmed = trimmed.substring(0, lastFence);
            }
        }
        return trimmed.trim();
    }
}
