package com.onestep.ai.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 선택적 내부 공유 API 키 검증 필터.
 * AI_INTERNAL_API_KEY가 설정된 경우에만 GET /api/ai/health를 제외한 /api/ai/** 요청의 X-AI-INTERNAL-KEY 헤더를 상수 시간 비교로 검증한다.
 */
@Component
public class InternalApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-AI-INTERNAL-KEY";
    private static final String UNAUTHORIZED_JSON =
            "{\"status\":401,\"error\":\"UNAUTHORIZED\",\"message\":\"유효한 내부 API 키가 필요합니다.\"}";

    private final byte[] expectedKeyBytes;

    public InternalApiKeyFilter(@Value("${ai.security.internal-api-key:}") String internalApiKey) {
        String normalized = stripQuotes(internalApiKey);
        this.expectedKeyBytes = (normalized == null || normalized.isBlank())
                ? null
                : normalized.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (expectedKeyBytes == null) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        if (path == null || !path.startsWith("/api/ai/")) {
            filterChain.doFilter(request, response);
            return;
        }
        if ("GET".equalsIgnoreCase(request.getMethod()) && "/api/ai/health".equals(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        String provided = request.getHeader(HEADER_NAME);
        if (provided == null || !MessageDigest.isEqual(
                expectedKeyBytes,
                provided.trim().getBytes(StandardCharsets.UTF_8)
        )) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(UNAUTHORIZED_JSON);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String stripQuotes(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2
                && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }
}
