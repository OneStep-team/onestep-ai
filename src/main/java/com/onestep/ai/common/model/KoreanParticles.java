package com.onestep.ai.common.model;

/**
 * 한국어 이름/단어의 마지막 글자 받침(종성) 유무에 따른 조사 결합 헬퍼.
 */
public final class KoreanParticles {

    private KoreanParticles() {
    }

    /**
     * 마지막 글자가 한글 음절이고 종성(받침)이 있는지 판별한다.
     * 비한글 문자(영문/숫자/빈 문자열)는 기본값 false(받침 없음)를 반환한다.
     */
    public static boolean hasBatchim(String word) {
        if (word == null || word.isBlank()) {
            return false;
        }
        String trimmed = word.trim();
        char lastChar = trimmed.charAt(trimmed.length() - 1);
        if (lastChar < 0xAC00 || lastChar > 0xD7A3) {
            return false;
        }
        return ((lastChar - 0xAC00) % 28) != 0;
    }

    /**
     * 호격 조사: 받침 O -> "아" (예: 하늘아), 받침 X -> "야" (예: 친구야, 민수야).
     */
    public static String vocative(String name) {
        String safe = (name == null || name.isBlank()) ? "친구" : name.trim();
        return safe + (hasBatchim(safe) ? "아" : "야");
    }

    /**
     * 서술격 조사: 받침 O -> "이야" (예: 지민이야), 받침 X -> "야" (예: 민수야, 지유야).
     */
    public static String copula(String name) {
        String safe = (name == null || name.isBlank()) ? "친구" : name.trim();
        return safe + (hasBatchim(safe) ? "이야" : "야");
    }
}
