package com.onestep.ai.videoletter;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.onestep.ai.common.model.EmotionType;
import java.util.Locale;

/**
 * MediaPipe 52 Blendshape 분석에서 추출한 부위별 표정 보정 단서.
 * 표정 불일치 시 아동에게 어떤 부위를 움직이면 되는지 친절한 말투로 안내할 때 사용한다.
 */
public enum ExpressionCue {
    NONE("표정이 목표와 잘 어울려!"),
    RAISE_MOUTH_CORNERS("입꼬리를 살짝 위로 올려서 활짝 웃어 볼까?"),
    SOFTEN_BROWS_AND_MOUTH("눈썹과 입에 힘을 빼고 살짝 아래로 내려 볼까?"),
    FURROW_BROWS("눈썹을 살짝 찡그리고 입에 힘을 줘 볼까?"),
    OPEN_EYES_AND_MOUTH("두 눈을 동그랗게 크게 뜨고 입을 아~ 벌려 볼까?"),
    RELAX_FACE("얼굴에 힘을 빼고 편안하게 정면을 바라볼까?"),
    FACE_NOT_VISIBLE("화면 가운데로 얼굴이 잘 보이게 조금만 다가와 줄래?");

    private final String koreanHint;

    ExpressionCue(String koreanHint) {
        this.koreanHint = koreanHint;
    }

    public String koreanHint() {
        return koreanHint;
    }

    @JsonCreator
    public static ExpressionCue fromValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ExpressionCue.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static ExpressionCue defaultForEmotion(EmotionType targetEmotion) {
        if (targetEmotion == null) {
            return RAISE_MOUTH_CORNERS;
        }
        return switch (targetEmotion) {
            case HAPPY -> RAISE_MOUTH_CORNERS;
            case SAD -> SOFTEN_BROWS_AND_MOUTH;
            case ANGRY -> FURROW_BROWS;
            case SURPRISED -> OPEN_EYES_AND_MOUTH;
            case NEUTRAL -> RELAX_FACE;
        };
    }
}
