package com.onestep.ai.dialogue;

import static org.assertj.core.api.Assertions.assertThat;

import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.topic.ChildProfileContext;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ai.gms.mock-enabled=true"
)
class DialogueControllerTest {

    @LocalServerPort
    private int port;

    @Test
    void fullPlanDFlowWorksOverHttpFromDraftThroughClosingAndClear() {
        RestClient client = RestClient.create("http://localhost:" + port);
        long sessionId = 505L;

        // 1. Draft 생성 (1턴 수신)
        CreateDraftResponse draftResp = client.post()
                .uri("/api/ai/dialogue/sessions/draft")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateDraftRequest(
                        sessionId,
                        PlaceCode.BAKERY,
                        "지유",
                        null,
                        null,
                        List.of(),
                        new ChildProfileContext(1L, "하늘", 8, 2, "케이크", null, null, List.of(), List.of(), "RAINY", 15.0),
                        List.of(),
                        null
                ))
                .retrieve()
                .body(CreateDraftResponse.class);

        assertThat(draftResp).isNotNull();
        assertThat(draftResp.sessionId()).isEqualTo(sessionId);
        assertThat(draftResp.firstTurn().turnNo()).isEqualTo(1);
        assertThat(draftResp.firstTurn().turnRole()).isEqualTo(TurnRole.EMOTION);
        assertThat(draftResp.ragDocsUsed()).isBetween(2, 3);
        assertThat(draftResp.recommendedTimings().vadSilenceEndMs()).isEqualTo(3500);

        // 2. '잘 모르겠어' 1차 제출 -> 즉시 힌트 수신 + 비동기 리파인 트리거
        RefineTurnResponse refineResp = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/refine")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefineTurnRequest(1, 3, "잘 모르겠어", true, 1, null))
                .retrieve()
                .body(RefineTurnResponse.class);

        assertThat(refineResp).isNotNull();
        assertThat(refineResp.isBlocked()).isFalse();
        assertThat(refineResp.npcReaction()).isEqualTo(draftResp.firstTurn().hint());
        assertThat(refineResp.highlightCorrectChoice()).isFalse();
        assertThat(refineResp.refineTriggered()).isTrue();

        // 3. 1턴 정답 -> 2턴 수신 → 2턴 정답 -> 3턴 수신 → 3턴 정답 -> 4턴(CLOSING) 수신
        NextTurnResponse turn2 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(1, 1, null))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(turn2).isNotNull();
        assertThat(turn2.nextTurn().turnNo()).isEqualTo(2);

        NextTurnResponse turn3 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(2, 1, null))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(turn3).isNotNull();
        assertThat(turn3.nextTurn().turnNo()).isEqualTo(3);

        NextTurnResponse turn4 = client.post()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/next-turn")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new NextTurnRequest(3, 1, null))
                .retrieve()
                .body(NextTurnResponse.class);
        assertThat(turn4).isNotNull();
        assertThat(turn4.nextTurn().turnNo()).isEqualTo(4);
        assertThat(turn4.nextTurn().turnRole()).isEqualTo(TurnRole.CLOSING);
        assertThat(turn4.nextTurn().choices()).hasSize(2);
        assertThat(turn4.nextTurn().choices()).allSatisfy(c -> assertThat(c.isCorrect()).isNull());

        // 4. 마무리 후 캐시 정리 (204 No Content)
        ResponseEntity<Void> deleted = client.delete()
                .uri("/api/ai/dialogue/sessions/" + sessionId + "/draft")
                .retrieve()
                .toBodilessEntity();
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 5. generateTopic=true 요청 시 selectedTopicId=null, topicTitle/topicSituation 반환 확인
        CreateDraftResponse generatedResp = client.post()
                .uri("/api/ai/dialogue/sessions/draft")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateDraftRequest(
                        506L,
                        PlaceCode.PLAYGROUND,
                        "민수",
                        null,
                        null,
                        List.of(),
                        new ChildProfileContext(1L, "하늘", 8, 2, "공놀이", null, null, List.of(), List.of(), "SUNNY", 20.0),
                        List.of(),
                        null,
                        true,
                        List.of(new CreateDraftRequest.RecentTopicSummary(
                                "모래성이 무너진 날",
                                com.onestep.ai.common.model.EmotionType.SAD,
                                "위로하기"
                        ))
                ))
                .retrieve()
                .body(CreateDraftResponse.class);
        assertThat(generatedResp).isNotNull();
        assertThat(generatedResp.selectedTopicId()).isNull();
        assertThat(generatedResp.topicTitle()).isNotBlank();
        assertThat(generatedResp.topicSituation()).isNotBlank();
        client.delete().uri("/api/ai/dialogue/sessions/506/draft").retrieve().toBodilessEntity();
    }
}
