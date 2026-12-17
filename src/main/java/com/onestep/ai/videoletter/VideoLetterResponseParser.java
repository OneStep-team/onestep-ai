package com.onestep.ai.videoletter;

import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 초압축 2필드 영상편지 LLM 응답({"isSpeechOk":..., "npcReaction":...})을 검증·파싱한다.
 */
@Component
public class VideoLetterResponseParser {

    public record ParsedEval(
            boolean isSpeechOk,
            String npcReaction
    ) {
    }

    private static final Logger log = LoggerFactory.getLogger(VideoLetterResponseParser.class);

    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public VideoLetterResponseParser(ChildSafeJsonOutputGuardrail outputGuardrail, JsonMapper jsonMapper) {
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public Optional<ParsedEval> parse(String rawJson) {
        if (!outputGuardrail.validateRawText(rawJson).isSuccess()) {
            return Optional.empty();
        }
        try {
            String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(rawJson);
            JsonNode node = jsonMapper.readTree(cleaned);

            if (!node.has("isSpeechOk")) {
                log.warn("[VideoLetterParser] isSpeechOk 필드가 누락되었습니다.");
                return Optional.empty();
            }
            boolean isSpeechOk = node.path("isSpeechOk").asBoolean(false);
            String npcReaction = node.path("npcReaction").asString("").trim();
            if (npcReaction.isEmpty()) {
                log.warn("[VideoLetterParser] npcReaction이 비어 있습니다.");
                return Optional.empty();
            }
            return Optional.of(new ParsedEval(isSpeechOk, npcReaction));
        } catch (Exception ex) {
            log.warn("[VideoLetterParser] JSON 파싱 실패: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
