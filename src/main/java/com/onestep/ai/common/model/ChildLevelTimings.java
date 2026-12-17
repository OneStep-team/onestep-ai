package com.onestep.ai.common.model;

/**
 * 한국어 발달·지적·경계선 지능 아동의 의사소통 수준(comm_level 1~3)별 차등 타이밍 권장치.
 * 한국어 언어치료의 '5초 기다려주기' 및 느린학습자 읽기 유창성(초당 음절) 기준을 반영한다.
 */
public record ChildLevelTimings(
        int commLevel,
        int dialogueTransitionDelayMs,
        int vadSilenceEndMs,
        int noResponseThresholdMs,
        int preSpeechBufferMs,
        int minSpeechMs
) {
    public static ChildLevelTimings forCommLevel(int commLevel) {
        int clamped = Math.clamp(commLevel, 1, 3);
        return switch (clamped) {
            case 1 -> new ChildLevelTimings(1, 6000, 4500, 15000, 2000, 200);
            case 3 -> new ChildLevelTimings(3, 3500, 3000, 10000, 2000, 200);
            default -> new ChildLevelTimings(2, 4500, 3500, 12000, 2000, 200);
        };
    }
}
