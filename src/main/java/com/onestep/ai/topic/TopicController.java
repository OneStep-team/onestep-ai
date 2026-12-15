package com.onestep.ai.topic;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * F1301 보호자 커스텀 연습 주제 프롬프트 요약 API.
 */
@RestController
@RequestMapping("/api/ai/topics")
public class TopicController {

    private final TopicPromptSummarizerService summarizerService;

    public TopicController(TopicPromptSummarizerService summarizerService) {
        this.summarizerService = summarizerService;
    }

    @PostMapping("/summarize")
    public TopicSummarizeResponse summarize(@RequestBody(required = false) TopicSummarizeRequest request) {
        return summarizerService.summarize(request);
    }
}
