package com.onestep.ai.rag;

import com.onestep.ai.common.model.PlaceCode;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * WBS 2.7 (docs/ai/learning-content-spec.md)에 정의된 기본 사회성 훈련 자료 12건 카탈로그.
 * BE가 rag_documents를 전달하지 않았거나 비었을 때 경량 RAG의 기본 풀로 사용한다.
 */
@Component
public class DefaultRagCatalog {

    private static final String DEFAULT_SOURCE = "한걸음 팀 사회성 훈련 가이드 초안";

    private static final List<RagDocumentInput> DOCUMENTS = List.of(
            new RagDocumentInput(
                    1L, null, "감정 공감",
                    "기쁨 감정 읽기와 축하 표현 가이드",
                    "[대화 지도 원칙] 웃는 입꼬리와 밝은 눈 등 시각적 표정 단서를 먼저 짚어주고, 상대의 기쁜 이유와 연결해 \"축하해\", \"좋겠다\" 같은 직접적인 공감 문장을 연습시킨다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    2L, null, "위로하기",
                    "슬픔 감정 이해와 안전한 위로 표현",
                    "[대화 지도 원칙] 처진 눈썹과 속상한 표정을 분명히 알려주고, \"괜찮아\", \"속상했겠다\"처럼 짧고 따뜻한 위로 말을 고르게 한다. 오답을 골라도 다그치지 않고 이유를 한 번 더 짚어준다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    3L, null, "함께 화내주기",
                    "화남 감정 인식과 안전한 편들어주기",
                    "[대화 지도 원칙] 찌푸린 눈썹과 굳은 입 등 화난 단서를 읽고, 부당한 상황에 공감하되 공격적 표현 대신 \"그건 속상할 만해\", \"기분이 안 좋았겠다\"처럼 안전하게 편드는 문장을 제시한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    4L, null, "놀람 반응하기",
                    "예상 밖 상황에서의 놀람 감정 파악",
                    "[대화 지도 원칙] 크게 뜬 눈과 벌어진 입 같은 놀란 표정 단서를 확인하고, 갑작스러운 사건을 \"깜짝 놀랐구나\", \"괜찮아?\"로 확인하고 안심하는 대화를 구성한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    5L, null, "정중한 거절",
                    "상대 감정을 배려한 거절 표현 연습",
                    "[대화 지도 원칙] 거절은 잘못이 아니며 자신의 상태를 알리는 자연스러운 의사소통임을 전달한다. \"싫어\" 대신 \"지금은 조금 쉬고 싶어\", \"다음에 같이 하자\"처럼 이유나 대안을 담은 거절 문장을 선택지로 둔다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    6L, null, "차례 기다리기",
                    "공공장소 규칙과 순서 기다리기",
                    "[대화 지도 원칙] 줄 서기·순서 기다리기 상황에서 상대와 자신의 차례를 명확히 구분해 설명하고, 조급할 때 할 수 있는 자기 조절 행동(\"잠깐 기다려야지\")을 직설적으로 제시한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    7L, PlaceCode.PLAYGROUND, "감정 공감",
                    "놀이터 성취 상황에서의 또래 공감",
                    "[대화 지도 원칙] 그네, 미끄럼틀, 철봉 등 놀이터 놀이에서 친구가 무언가를 해냈을 때 \"우와, 멋지다!\", \"나도 기뻐\" 같은 또래 눈높이 칭찬을 연습한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    8L, PlaceCode.PLAYGROUND, "함께 화내주기",
                    "놀이터 차례 갈등 시 안전한 감정 표현",
                    "[대화 지도 원칙] 미끄럼틀·그네 순서를 지키지 않는 갈등 상황에서 신체 충돌이나 욕설 없이 \"먼저 줄 서 있었는데 속상했겠다\", \"차례를 지켜야지\"처럼 규칙과 감정을 분리해 공감하도록 유도한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    9L, PlaceCode.PLAYGROUND, "정중한 거절",
                    "놀이터 놀이 제안 정중히 거절하기",
                    "[대화 지도 원칙] 친구가 술래잡기나 숨바꼭질을 제안할 때 쉬고 싶다면 \"나 잠깐 물 마시고 올게\", \"지금은 그네 타고 싶어\"처럼 친절하게 의사를 밝히는 선택지를 제공한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    10L, PlaceCode.BAKERY, "감정 공감",
                    "빵집 기념일·좋아하는 빵 고르기 공감",
                    "[대화 지도 원칙] 생일 케이크나 좋아하는 빵을 고르는 설레는 상황에서 기쁨의 이유를 찾고, \"생일 축하해\", \"맛있겠다\"처럼 상황에 맞는 짧은 축하 문장을 연결한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    11L, PlaceCode.BAKERY, "위로하기",
                    "원하는 물건이 없을 때의 실망·슬픔 위로",
                    "[대화 지도 원칙] 좋아하는 초코빵이 다 팔려 속상한 상황에서 실망감을 인정해 주고(\"많이 아쉬웠겠다\"), \"다른 맛있는 빵도 찾아볼까?\"처럼 대안을 제안하는 위로 흐름을 구성한다.",
                    DEFAULT_SOURCE
            ),
            new RagDocumentInput(
                    12L, PlaceCode.BAKERY, "차례 기다리기",
                    "빵집 계산대·진열대 질서 지키기",
                    "[대화 지도 원칙] 맛있는 빵이 보여도 줄을 서서 내 차례가 왔을 때 주문하고, \"이거 주세요\", \"감사합니다\"를 차분히 건네는 순서와 예절을 담는다.",
                    DEFAULT_SOURCE
            )
    );

    public List<RagDocumentInput> all() {
        return DOCUMENTS;
    }
}
