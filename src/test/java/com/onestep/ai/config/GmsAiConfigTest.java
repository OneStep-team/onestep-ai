package com.onestep.ai.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class GmsAiConfigTest {

    private static GmsAiProperties props(boolean mockEnabled) {
        return new GmsAiProperties("", null, null, null, null, null, null, 5, 60, mockEnabled, false);
    }

    @Test
    void refusesToStartWithoutKeyUnlessMockIsChosen() {
        GmsAiConfig config = new GmsAiConfig();

        assertThatThrownBy(() -> config.chatDialogueModel(props(false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("AI_MOCK_ENABLED");
        assertThatCode(() -> config.chatDialogueModel(props(true))).doesNotThrowAnyException();
    }
}
