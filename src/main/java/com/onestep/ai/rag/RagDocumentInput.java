package com.onestep.ai.rag;

import com.onestep.ai.common.model.PlaceCode;

/**
 * 경량 RAG 입력 문서 DTO (ERD v5 rag_documents 매핑).
 * placeCode가 null이면 모든 장소 공통 자료를 의미한다.
 */
public record RagDocumentInput(
        Long docId,
        PlaceCode placeCode,
        String targetSkill,
        String title,
        String content,
        String source
) {
}
