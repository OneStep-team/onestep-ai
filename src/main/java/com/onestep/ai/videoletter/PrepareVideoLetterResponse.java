package com.onestep.ai.videoletter;

import com.onestep.ai.common.model.ChildLevelTimings;

/**
 * 전환 예고 카드 사전 준비 응답 DTO.
 * 영상편지 진입 즉시 재생할 NPC 인사 음성(0ms)과 comm_level별 핸즈프리 VAD 타이밍을 함께 반환한다.
 */
public record PrepareVideoLetterResponse(
        Long sessionId,
        String greetingText,
        String greetingAudioBase64,
        String speechHintText,
        String successText,
        String audioMimeType,
        ChildLevelTimings timings,
        boolean preparedFromDialogueCache
) {
}
