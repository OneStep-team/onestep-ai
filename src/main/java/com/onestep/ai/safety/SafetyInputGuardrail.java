package com.onestep.ai.safety;

import dev.langchain4j.data.message.Content;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.guardrail.InputGuardrail;
import dev.langchain4j.guardrail.InputGuardrailRequest;
import dev.langchain4j.guardrail.InputGuardrailResult;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * LangChain4j InputGuardrail 구현체.
 * 모든 AI 서비스 호출 전에 아동 입력을 검사하고, 위험 발화가 감지되면
 * fatal(stabilizingMessage, SafetyBlockedException)을 반환해 LLM API 호출 자체를 원천 차단한다.
 */
@Component
public class SafetyInputGuardrail implements InputGuardrail {

    private final SafetyGuardService safetyGuardService;

    public SafetyInputGuardrail(SafetyGuardService safetyGuardService) {
        this.safetyGuardService = safetyGuardService;
    }

    @Override
    public InputGuardrailResult validate(InputGuardrailRequest request) {
        if (request == null) {
            return success();
        }
        String userText = extractUserText(request.userMessage());
        SafetyCheckResult textResult = safetyGuardService.checkText(userText);
        if (textResult.blocked()) {
            return fatal(textResult.stabilizingMessage(), new SafetyBlockedException(textResult));
        }

        if (request.requestParams() != null && request.requestParams().variables() != null) {
            for (Map.Entry<String, Object> entry : request.requestParams().variables().entrySet()) {
                if (entry.getValue() instanceof String value && !value.isBlank() && !userText.contains(value)) {
                    SafetyCheckResult varResult = safetyGuardService.checkText(value);
                    if (varResult.blocked()) {
                        return fatal(varResult.stabilizingMessage(), new SafetyBlockedException(varResult));
                    }
                }
            }
        }
        return success();
    }

    @Override
    public InputGuardrailResult validate(UserMessage userMessage) {
        String userText = extractUserText(userMessage);
        SafetyCheckResult result = safetyGuardService.checkText(userText);
        if (result.blocked()) {
            return fatal(result.stabilizingMessage(), new SafetyBlockedException(result));
        }
        return success();
    }

    private static String extractUserText(UserMessage userMessage) {
        if (userMessage == null) {
            return "";
        }
        if (userMessage.hasSingleText()) {
            return userMessage.singleText();
        }
        if (userMessage.contents() == null || userMessage.contents().isEmpty()) {
            return "";
        }
        return userMessage.contents().stream()
                .filter(TextContent.class::isInstance)
                .map(TextContent.class::cast)
                .map(TextContent::text)
                .collect(Collectors.joining("\n"));
    }
}
