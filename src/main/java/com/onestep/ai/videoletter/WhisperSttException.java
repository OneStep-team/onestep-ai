package com.onestep.ai.videoletter;

/**
 * Whisper STT 외부 호출(네트워크·타임아웃·4xx/5xx) 자체 실패 시 발생하는 예외.
 * 아동의 실제 무응답(NO_RESPONSE)과 구분해 HTTP 503으로 반환하여 시도 횟수 차감을 방지한다.
 */
public class WhisperSttException extends RuntimeException {

    public WhisperSttException(String message) {
        super(message);
    }
}
