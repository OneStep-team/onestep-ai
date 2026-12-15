package com.onestep.ai.fallback;

import com.onestep.ai.common.model.PlaceCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 장애·10초 타임아웃(NF1308) 또는 검증 재실패(NF1306) 시 장소별 기본 콘텐츠를 로드한다.
 * BE가 전달한 places.default_content JSON이 유효하면 우선 사용하고,
 * 비었거나 손상된 경우 resources/ai/fallback/*.json 백업을 로드해 무중단 응답을 보장한다.
 */
@Component
public class FallbackContentLoader {

    private static final Logger log = LoggerFactory.getLogger(FallbackContentLoader.class);

    private final JsonMapper jsonMapper;

    public FallbackContentLoader(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public SessionDialogueDraft load(PlaceCode placeCode, String dbDefaultContentJson) {
        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;

        if (dbDefaultContentJson != null && !dbDefaultContentJson.isBlank()) {
            try {
                SessionDialogueDraft parsed = jsonMapper.readValue(dbDefaultContentJson, SessionDialogueDraft.class);
                if (isValidDraft(parsed)) {
                    return parsed.withFallback(true);
                }
                log.warn("[Fallback] DB default_content 구조가 불완전하여 classpath 백업으로 대체합니다. place={}", resolvedPlace);
            } catch (Exception e) {
                log.warn("[Fallback] DB default_content 파싱 실패로 classpath 백업으로 대체합니다. place={}, reason={}",
                        resolvedPlace, e.getMessage());
            }
        }

        return loadFromClasspath(resolvedPlace);
    }

    public SessionDialogueDraft loadFromClasspath(PlaceCode placeCode) {
        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;
        ClassPathResource resource = new ClassPathResource(resolvedPlace.getFallbackResourcePath());
        try (InputStream is = resource.getInputStream()) {
            String json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            SessionDialogueDraft draft = jsonMapper.readValue(json, SessionDialogueDraft.class);
            if (!isValidDraft(draft)) {
                throw new IllegalStateException("기본 콘텐츠 JSON 구조가 유효하지 않습니다: " + resolvedPlace);
            }
            return draft.withFallback(true);
        } catch (IOException e) {
            throw new IllegalStateException("기본 콘텐츠 리소스를 읽을 수 없습니다: " + resolvedPlace.getFallbackResourcePath(), e);
        }
    }

    private boolean isValidDraft(SessionDialogueDraft draft) {
        return draft != null
                && draft.turns() != null
                && draft.turns().size() == 4
                && draft.turns().stream().noneMatch(t -> t.choices() == null || t.choices().isEmpty());
    }
}
