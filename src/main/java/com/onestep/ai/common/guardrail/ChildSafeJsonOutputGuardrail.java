package com.onestep.ai.common.guardrail;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 아동 응답 안전성(NF1306) 및 JSON 형식 검증용 LangChain4j OutputGuardrail.
 * 1) 유효한 JSON 객체인지 검증하고, 2) "틀렸다"/"틀렸어" 등 부정 평가 표현을 차단하며,
 * 위반 시 reprompt를 반환해 LLM 1회 자동 재시도를 유도한다.
 */
@Component
public class ChildSafeJsonOutputGuardrail implements OutputGuardrail {

    private static final List<String> FORBIDDEN_EVAL_PHRASES = List.of(
            "틀렸어",
            "틀렸다",
            "틀렸습니다",
            "오답이야",
            "오답입니다",
            "못 맞혔"
    );

    private final JsonMapper jsonMapper;

    public ChildSafeJsonOutputGuardrail(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Override
    public OutputGuardrailResult validate(AiMessage responseFromLLM) {
        if (responseFromLLM == null) {
            return reprompt("Empty LLM response", "응답이 비어 있습니다. 요청한 JSON 형식 객체로만 다시 답하세요.");
        }
        return validateRawText(responseFromLLM.text());
    }

    public OutputGuardrailResult validateRawText(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return reprompt("Blank LLM response", "빈 응답입니다. 마크다운 코드블록 없이 순수 JSON 객체만 반환하세요.");
        }

        String normalized = stripMarkdownFence(rawText);
        if (!normalized.startsWith("{") || !normalized.endsWith("}")) {
            return reprompt(
                    "Invalid JSON envelope",
                    "응답은 반드시 '{'로 시작해 '}'로 끝나는 유효한 단일 JSON 객체여야 합니다."
            );
        }

        try {
            JsonNode tree = jsonMapper.readTree(normalized);
            if (tree == null || !tree.isObject()) {
                return reprompt("JSON root is not object", "JSON 루트는 반드시 객체({...})여야 합니다.");
            }
        } catch (Exception e) {
            return reprompt(
                    "Malformed JSON: " + e.getMessage(),
                    "JSON 파싱에 실패했습니다. 문법 오류가 없는 순수 JSON만 반환하세요."
            );
        }

        for (String phrase : FORBIDDEN_EVAL_PHRASES) {
            if (normalized.contains(phrase)) {
                return reprompt(
                        "Forbidden negative phrase detected: " + phrase,
                        "아동에게 '" + phrase + "' 같은 부정적 평가 표현을 쓰지 말고 따뜻한 격려와 힌트로 다시 작성하세요."
                );
            }
        }

        return success();
    }

    public static String stripMarkdownFence(String rawText) {
        if (rawText == null) {
            return "";
        }
        String trimmed = rawText.trim();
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
