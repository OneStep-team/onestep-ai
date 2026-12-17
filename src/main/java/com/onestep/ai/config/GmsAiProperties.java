package com.onestep.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SSAFY GMS 기반 AI 모델·타임아웃·Mock 동작 설정.
 * API 키 원문은 절대 로그나 응답으로 노출하지 않는다.
 */
@ConfigurationProperties(prefix = "ai.gms")
public record GmsAiProperties(
        String apiKey,
        String baseUrl,
        String chatModel,
        String fastModel,
        String evalModel,
        String reportModel,
        String sttModel,
        String ttsModel,
        int timeoutSeconds,
        int reportTimeoutSeconds,
        boolean mockEnabled,
        boolean logRequests
) {
    public GmsAiProperties {
        apiKey = stripQuotes(apiKey);
        baseUrl = stripQuotes(baseUrl);
        chatModel = stripQuotes(chatModel);
        fastModel = stripQuotes(fastModel);
        evalModel = stripQuotes(evalModel);
        reportModel = stripQuotes(reportModel);
        sttModel = stripQuotes(sttModel);
        ttsModel = stripQuotes(ttsModel);

        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://gms.ssafy.io/gmsapi/api.openai.com/v1";
        }
        if (chatModel == null || chatModel.isBlank()) {
            chatModel = "gpt-4.1";
        }
        if (fastModel == null || fastModel.isBlank()) {
            fastModel = "gpt-6-luna";
        }
        if (evalModel == null || evalModel.isBlank()) {
            evalModel = "gpt-4.1";
        }
        if (reportModel == null || reportModel.isBlank()) {
            reportModel = "gpt-6-astra";
        }
        if (sttModel == null || sttModel.isBlank()) {
            sttModel = "whisper-1";
        }
        if (ttsModel == null || ttsModel.isBlank()) {
            ttsModel = "gpt-4o-mini-tts";
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 10;
        }
        if (reportTimeoutSeconds <= 0) {
            reportTimeoutSeconds = 60;
        }
    }

    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        return "GmsAiProperties["
                + "apiKeyConfigured=" + isApiKeyConfigured()
                + ", baseUrl=" + baseUrl
                + ", chatModel=" + chatModel
                + ", fastModel=" + fastModel
                + ", evalModel=" + evalModel
                + ", reportModel=" + reportModel
                + ", sttModel=" + sttModel
                + ", ttsModel=" + ttsModel
                + ", timeoutSeconds=" + timeoutSeconds
                + ", reportTimeoutSeconds=" + reportTimeoutSeconds
                + ", mockEnabled=" + mockEnabled
                + ", logRequests=" + logRequests
                + "]";
    }

    private static String stripQuotes(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2) {
            if ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                    || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
                return trimmed.substring(1, trimmed.length() - 1).trim();
            }
        }
        return trimmed;
    }
}
