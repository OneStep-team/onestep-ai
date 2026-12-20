package com.onestep.ai.videoletter;

import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * F1325~F1329 영상편지 AI 통합 판정 + 0ms 음성 캐시 + 시도 이력 조회 API 컨트롤러.
 */
@RestController
@RequestMapping("/api/ai/video-letter")
public class VideoLetterController {

    private final VideoLetterService videoLetterService;
    private final CoachingAudioCache coachingAudioCache;
    private final VideoLetterSessionTracker sessionTracker;

    public VideoLetterController(
            VideoLetterService videoLetterService,
            CoachingAudioCache coachingAudioCache,
            VideoLetterSessionTracker sessionTracker
    ) {
        this.videoLetterService = videoLetterService;
        this.coachingAudioCache = coachingAudioCache;
        this.sessionTracker = sessionTracker;
    }

    /**
     * 전환 예고 카드(SCR-SES-002) 진입 시 호출: 시나리오 맞춤 NPC 인사·말하기 힌트·축하 음성을 백그라운드 사전 합성.
     */
    @PostMapping("/sessions/{sessionId}/prepare")
    public PrepareVideoLetterResponse prepare(
            @PathVariable Long sessionId,
            @RequestBody(required = false) PrepareVideoLetterRequest request
    ) {
        return coachingAudioCache.prepareSession(sessionId, request);
    }

    /**
     * 전역 고정 표정 코칭 6종 + 칭찬 브릿지 2종 MP3 팩 조회 (FE 1회 사전 로딩용).
     */
    @GetMapping("/coaching-pack")
    public List<FeedbackAudioClip> getGlobalCoachingPack(
            @RequestParam(value = "npcName", required = false) String npcName
    ) {
        return coachingAudioCache.getGlobalCoachingPack(npcName);
    }

    /**
     * 세션 내 누적 영상편지 오답 횟수 및 상세 시도 이력 조회 (종료 시 또는 7단계 리포트 전달용).
     */
    @GetMapping("/sessions/{sessionId}/summary")
    public VideoLetterSessionTracker.SessionAttemptSummary getSessionSummary(@PathVariable Long sessionId) {
        return sessionTracker.getSummary(sessionId);
    }

    /**
     * 세션 종료 및 리포트 생성 완료 후 시나리오 음성 캐시 및 누적 이력 메모리 정리.
     */
    @DeleteMapping("/sessions/{sessionId}/cache")
    public ResponseEntity<Void> clearSessionCache(@PathVariable Long sessionId) {
        coachingAudioCache.clearSession(sessionId);
        sessionTracker.clear(sessionId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/evaluate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public VideoLetterEvaluateResponse evaluateJson(@RequestBody(required = false) VideoLetterEvaluateRequest request) {
        return videoLetterService.evaluate(request, null);
    }

    @PostMapping(value = "/evaluate-audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public VideoLetterEvaluateResponse evaluateAudio(
            @RequestPart(value = "metadata", required = false) VideoLetterEvaluateRequest metadata,
            @RequestPart(value = "audio", required = false) MultipartFile audio
    ) throws IOException {
        byte[] bytes = (audio != null && !audio.isEmpty()) ? audio.getBytes() : null;
        String filename = audio != null ? audio.getOriginalFilename() : null;
        String mimeType = audio != null ? audio.getContentType() : null;
        return videoLetterService.evaluate(metadata, bytes, filename, mimeType);
    }
}
