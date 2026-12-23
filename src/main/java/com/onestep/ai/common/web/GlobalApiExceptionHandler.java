package com.onestep.ai.common.web;

import com.onestep.ai.videoletter.VideoLetterEvaluationException;
import com.onestep.ai.videoletter.WhisperSttException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 잘못된 JSON/Enum 입력(400), 오디오 용량 초과(413), 내부 예외(500)에 대해
 * BE 연동용 일관된 JSON 에러 포맷을 반환하는 전역 예외 처리기.
 */
@RestControllerAdvice
public class GlobalApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalApiExceptionHandler.class);

    public record ApiErrorResponse(
            int status,
            String error,
            String message
    ) {
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleNotReadable(HttpMessageNotReadableException ex) {
        log.warn("[AI Server] 요청 JSON 파싱 실패(400): {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse(400, "BAD_REQUEST", "요청 JSON 형식 또는 코드값이 올바르지 않습니다."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse(400, "BAD_REQUEST", ex.getMessage()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleMaxUpload(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(413)
                .body(new ApiErrorResponse(413, "PAYLOAD_TOO_LARGE", "업로드 가능한 오디오 크기(10MB)를 초과했습니다."));
    }

    @ExceptionHandler(VideoLetterEvaluationException.class)
    public ResponseEntity<ApiErrorResponse> handleEvaluation(VideoLetterEvaluationException ex) {
        log.warn("[AI Server] 영상편지 판정 실패(503): {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiErrorResponse(503, "SERVICE_UNAVAILABLE", "발화를 판정하지 못했습니다. 잠시 후 다시 시도해 주세요."));
    }

    @ExceptionHandler(WhisperSttException.class)
    public ResponseEntity<ApiErrorResponse> handleWhisperStt(WhisperSttException ex) {
        log.warn("[AI Server] STT 외부 호출 실패(503): {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiErrorResponse(503, "SERVICE_UNAVAILABLE", "음성 인식 서버 호출에 실패했습니다. 잠시 후 다시 시도해 주세요."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex) {
        log.error("[AI Server] 처리되지 않은 예외 발생: {}", ex.getMessage(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiErrorResponse(500, "INTERNAL_SERVER_ERROR", "AI 서버 처리 중 오류가 발생했습니다."));
    }
}
