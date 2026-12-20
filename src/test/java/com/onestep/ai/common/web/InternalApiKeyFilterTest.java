package com.onestep.ai.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalApiKeyFilterTest {

    @Test
    void allowsAllRequestsWhenInternalKeyIsBlank() throws Exception {
        InternalApiKeyFilter filter = new InternalApiKeyFilter("  ");
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/ai/dialogue/sessions/draft");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, chain);

        verify(chain, times(1)).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void enforcesInternalKeyExceptHealthEndpointWhenConfigured() throws Exception {
        InternalApiKeyFilter filter = new InternalApiKeyFilter("'secret-internal-key'");

        // health는 키 없이 통과
        FilterChain healthChain = mock(FilterChain.class);
        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/api/ai/health");
        MockHttpServletResponse healthRes = new MockHttpServletResponse();
        filter.doFilter(healthReq, healthRes, healthChain);
        verify(healthChain, times(1)).doFilter(healthReq, healthRes);

        // 헤더 없음 -> 401 JSON
        FilterChain missingChain = mock(FilterChain.class);
        MockHttpServletRequest missingReq = new MockHttpServletRequest("POST", "/api/ai/reports/generate");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        filter.doFilter(missingReq, missingRes, missingChain);
        verify(missingChain, never()).doFilter(missingReq, missingRes);
        assertThat(missingRes.getStatus()).isEqualTo(401);
        assertThat(missingRes.getContentAsString()).contains("UNAUTHORIZED");

        // 오답 키 -> 401
        FilterChain wrongChain = mock(FilterChain.class);
        MockHttpServletRequest wrongReq = new MockHttpServletRequest("POST", "/api/ai/reports/generate");
        wrongReq.addHeader(InternalApiKeyFilter.HEADER_NAME, "wrong-key");
        MockHttpServletResponse wrongRes = new MockHttpServletResponse();
        filter.doFilter(wrongReq, wrongRes, wrongChain);
        verify(wrongChain, never()).doFilter(wrongReq, wrongRes);
        assertThat(wrongRes.getStatus()).isEqualTo(401);

        // 정답 키 -> 통과
        FilterChain okChain = mock(FilterChain.class);
        MockHttpServletRequest okReq = new MockHttpServletRequest("POST", "/api/ai/reports/generate");
        okReq.addHeader(InternalApiKeyFilter.HEADER_NAME, "secret-internal-key");
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        filter.doFilter(okReq, okRes, okChain);
        verify(okChain, times(1)).doFilter(okReq, okRes);
        assertThat(okRes.getStatus()).isEqualTo(200);
    }
}
