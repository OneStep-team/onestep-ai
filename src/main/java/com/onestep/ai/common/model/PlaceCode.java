package com.onestep.ai.common.model;

/**
 * ERD v5 마을 장소 공식 코드 (places.code).
 */
public enum PlaceCode {
    PLAYGROUND("ai/fallback/playground-default.json"),
    BAKERY("ai/fallback/bakery-default.json");

    private final String fallbackResourcePath;

    PlaceCode(String fallbackResourcePath) {
        this.fallbackResourcePath = fallbackResourcePath;
    }

    public String getFallbackResourcePath() {
        return fallbackResourcePath;
    }
}
