package com.onestep.ai.dialogue;

import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.topic.ChildProfileContext;
import com.onestep.ai.topic.TopicCandidate;
import java.util.List;

/**
 * 짧은 대화 시작(방안 D 4턴 Draft 선확정 + 선택적 AI 주제 동시 생성) 요청 DTO.
 */
public record CreateDraftRequest(
        Long sessionId,
        PlaceCode placeCode,
        String npcName,
        String npcPersonality,
        TopicCandidate topic,
        List<TopicCandidate> candidateTopics,
        ChildProfileContext childProfile,
        List<RagDocumentInput> ragDocuments,
        String dbDefaultContentJson,
        Boolean generateTopic,
        List<RecentTopicSummary> recentTopics
) {
    public record RecentTopicSummary(
            String title,
            EmotionType npcEmotion,
            String targetSkill
    ) {
    }

    public CreateDraftRequest(
            Long sessionId,
            PlaceCode placeCode,
            String npcName,
            String npcPersonality,
            TopicCandidate topic,
            List<TopicCandidate> candidateTopics,
            ChildProfileContext childProfile,
            List<RagDocumentInput> ragDocuments,
            String dbDefaultContentJson
    ) {
        this(
                sessionId,
                placeCode,
                npcName,
                npcPersonality,
                topic,
                candidateTopics,
                childProfile,
                ragDocuments,
                dbDefaultContentJson,
                false,
                List.of()
        );
    }

    public CreateDraftRequest {
        if (placeCode == null) {
            placeCode = PlaceCode.PLAYGROUND;
        }
        if (candidateTopics == null) {
            candidateTopics = List.of();
        }
        if (childProfile == null) {
            childProfile = new ChildProfileContext(null, null, null, null, null, null, null, null, null, null, null);
        }
        if (ragDocuments == null) {
            ragDocuments = List.of();
        }
        if (recentTopics == null) {
            recentTopics = List.of();
        }
    }

    public boolean shouldAttemptTopicGeneration() {
        return topic == null && Boolean.TRUE.equals(generateTopic);
    }
}
