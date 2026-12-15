package com.onestep.ai.common.guardrail;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChildSafeJsonOutputGuardrailTest {

    private final ChildSafeJsonOutputGuardrail guardrail =
            new ChildSafeJsonOutputGuardrail(JsonMapper.builder().build());

    @Test
    void passesValidJsonWithoutForbiddenPhrases() {
        OutputGuardrailResult result = guardrail.validate(
                AiMessage.from("{\"npcLine\":\"오늘 정말 기뻐 보여!\",\"hint\":\"웃는 얼굴을 봐봐!\"}")
        );

        assertThat(result.isSuccess()).isTrue();
    }

    @Test
    void passesValidJsonWrappedInMarkdownFence() {
        OutputGuardrailResult result = guardrail.validateRawText("""
                ```json
                {"status":"OK","message":"천천히 다시 생각해 보자!"}
                ```
                """);

        assertThat(result.isSuccess()).isTrue();
    }

    @Test
    void requestsRepromptWhenOutputIsNotJson() {
        OutputGuardrailResult result = guardrail.validateRawText("안녕! 나는 민수야.");

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.isReprompt()).isTrue();
    }

    @Test
    void requestsRepromptWhenForbiddenNegativePhraseAppears() {
        OutputGuardrailResult result = guardrail.validateRawText(
                "{\"npcReaction\":\"틀렸어! 다시 골라봐.\"}"
        );

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.isReprompt()).isTrue();
    }
}
