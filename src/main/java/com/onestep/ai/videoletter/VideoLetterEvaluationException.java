package com.onestep.ai.videoletter;

/** AI 가 발화를 판정하지 못함. 아이의 시도로 세지 않도록 503 으로 알린다. */
public class VideoLetterEvaluationException extends RuntimeException {

    public VideoLetterEvaluationException(String message) {
        super(message);
    }
}
