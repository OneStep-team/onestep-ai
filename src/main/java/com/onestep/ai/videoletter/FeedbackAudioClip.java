package com.onestep.ai.videoletter;

/**
 * 캐싱된 음성 피드백 클립 DTO.
 * FE는 배열로 내려오는 클립을 볼륨 50% 이하(NF1307)로 순서대로 재생한다.
 */
public record FeedbackAudioClip(
        String kind,
        String text,
        String audioBase64,
        String mimeType
) {
}
