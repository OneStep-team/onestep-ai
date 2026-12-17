-- ============================================================================
-- 한걸음 (OneStep) AI 초기 시드 데이터 & 선택 스냅샷 테이블 DDL (MySQL 8.x)
-- 기준: ERD v5 (기존 12테이블 컬럼·타입·Enum 100% 준수)
-- 주의: playground/bakery-default.json 및 DefaultRagCatalog.java(12건)와 동일 내용
-- ============================================================================

SET NAMES utf8mb4;

-- 1. npcs (고정 캐릭터 2건)
-- 주의: model_key('npc_minsu', 'npc_jiyu')는 FE 3D 에셋 확정 키와 동기화 필요
INSERT INTO npcs (npc_id, name, personality, model_key) VALUES
(1, '민수', '놀이터에서 노는 것을 좋아하는 밝고 다정한 또래 친구. 말투는 또박또박하고 다정하며, 어려운 비유 없이 자신의 기분과 이유를 솔직하고 알기 쉽게 말합니다.', 'npc_minsu'),
(2, '지유', '빵집을 좋아하는 따뜻하고 차분한 또래 친구. 상대방의 마음을 잘 살피고, 아동이 헷갈려도 다그치지 않고 천천히 기다려 주며 쉬운 문장으로 다시 설명해 줍니다.', 'npc_jiyu');

-- 2. places (장소 2건 + 1문장 기본 Fallback JSON)
INSERT INTO places (place_id, npc_id, code, name, description, default_content) VALUES
(
  1,
  1,
  'PLAYGROUND',
  '놀이터',
  '친구 민수와 함께 그네, 미끄럼틀을 타며 감정을 연습하는 놀이터',
  CAST('{
    "placeCode": "PLAYGROUND",
    "topicEmotion": "HAPPY",
    "turns": [
      {
        "turnNo": 1,
        "turnRole": "EMOTION",
        "npcLine": "나 오늘 그네를 타서 신났는데 내 표정이 어때 보여?",
        "hint": "내 입이 활짝 웃고 있어! 어떤 기분일까?",
        "choices": [
          {"index": 1, "text": "기뻐 보여", "emoji": "😄", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "맞아! 나 지금 정말 기뻐서 웃고 있어!"},
          {"index": 2, "text": "슬퍼 보여", "emoji": "😢", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "나는 울고 있지 않아~ 웃고 있는 내 입 모양을 다시 볼래?"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아! 천천히 내 눈이랑 웃는 입을 보고 다시 골라보자."}
        ]
      },
      {
        "turnNo": 2,
        "turnRole": "SITUATION",
        "npcLine": "내가 오늘 혼자서 그네를 높이 탔는데 왜 기쁠까?",
        "hint": "아까 내가 처음 해낸 놀이가 뭐였지? ''그네''가 들어간 답을 찾아봐!",
        "choices": [
          {"index": 1, "text": "그네를 높이 타서", "emoji": "🛝", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "응! 혼자서 높이 올라가서 정말 뿌듯하고 신났어!"},
          {"index": 2, "text": "배가 고파서", "emoji": "🍚", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "밥은 이미 먹고 나왔어~ 내가 놀이터에서 혼자 처음 성공한 게 뭐였지?"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "천천히 떠올려 보자. 내가 방금 그네를 높이 탔다고 했어!"}
        ]
      },
      {
        "turnNo": 3,
        "turnRole": "REACTION",
        "npcLine": "그네를 높이 타서 기쁜 나한테 어떤 말을 해줄래?",
        "hint": "신난 친구한테는 같이 기뻐하면서 칭찬하는 말을 해주면 좋아!",
        "choices": [
          {"index": 1, "text": "우와, 정말 멋지다!", "emoji": "👏", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "고마워! 네가 칭찬해 주니까 기분이 두 배로 좋아졌어!"},
          {"index": 2, "text": "나는 집에 갈래", "emoji": "🏠", "isCorrect": false, "isUnknown": false, "choiceType": "POLITE_REFUSAL", "npcReaction": "조금만 더 이야기하고 가자~ 내가 기쁜 일에는 뭐라고 말해주면 좋을까?"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아! 기분 좋은 친구에게 ''멋지다''라고 말해보면 어떨까?"}
        ]
      },
      {
        "turnNo": 4,
        "turnRole": "CLOSING",
        "npcLine": "이제 얼굴을 보면서 같이 기쁜 표정을 연습해 볼까?",
        "hint": null,
        "choices": [
          {"index": 1, "text": "영상편지 보내기", "emoji": "📹", "isCorrect": null, "isUnknown": false, "choiceType": "COOPERATIVE", "closingChoice": "VIDEO_LETTER", "npcReaction": "좋아! 웃는 얼굴로 한마디씩 주고받자!"},
          {"index": 2, "text": "종료", "emoji": "👋", "isCorrect": null, "isUnknown": false, "choiceType": "POLITE_REFUSAL", "closingChoice": "QUIT", "npcReaction": "오늘 함께 이야기해서 즐거웠어! 다음에 또 만나자!"}
        ]
      }
    ]
  }' AS JSON)
),
(
  2,
  2,
  'BAKERY',
  '빵집',
  '친구 지유와 함께 맛있는 빵을 고르며 대화하는 빵집',
  CAST('{
    "placeCode": "BAKERY",
    "topicEmotion": "HAPPY",
    "turns": [
      {
        "turnNo": 1,
        "turnRole": "EMOTION",
        "npcLine": "나 오늘 기분 좋은 일이 있는데 내 기분이 어때 보여?",
        "hint": "내 입이 활짝 웃고 있어! 기뻐 보인다고 골라 봐.",
        "choices": [
          {"index": 1, "text": "기뻐 보여", "emoji": "😊", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "맞아! 나 오늘 하루 종일 기분이 너무 좋아!"},
          {"index": 2, "text": "화나 보여", "emoji": "😠", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "나 화난 거 아니야~ 기분 좋은 일이 있어서 활짝 웃고 있잖아!"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아! 내 반짝이는 눈이랑 웃는 표정을 천천히 봐줄래?"}
        ]
      },
      {
        "turnNo": 2,
        "turnRole": "SITUATION",
        "npcLine": "오늘 내 생일이라 케이크를 사러 왔는데 내가 왜 기쁠까?",
        "hint": "케이크를 사는 특별한 날이야! ''생일''이 들어간 말을 골라볼까?",
        "choices": [
          {"index": 1, "text": "생일이라서", "emoji": "🎂", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "응! 오늘 내 생일이라서 맛있는 케이크를 고르러 왔어!"},
          {"index": 2, "text": "배고파서", "emoji": "🥐", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "나 배고픈 거 아니야~ 오늘 무슨 날이라서 케이크를 산다고 했지?"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아! 내가 오늘 생일이라 케이크를 사러 왔다고 했어. 다시 골라보자!"}
        ]
      },
      {
        "turnNo": 3,
        "turnRole": "REACTION",
        "npcLine": "생일이라서 기쁜 나에게 어떤 말을 해줄 수 있어?",
        "hint": "생일인 친구한테는 ''축하해''라고 말해주면 정말 기뻐할 거야!",
        "choices": [
          {"index": 1, "text": "생일 축하해!", "emoji": "🎉", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "npcReaction": "와, 고마워! 네가 축하해 주니까 더 행복한 생일이 됐어!"},
          {"index": 2, "text": "나도 빵 살래", "emoji": "🍞", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "npcReaction": "응, 빵도 같이 고르자! 그전에 생일인 나한테 건네줄 인사말을 골라볼까?"},
          {"index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "npcReaction": "괜찮아! 생일인 친구에게는 ''생일 축하해''라고 말하면 좋아."}
        ]
      },
      {
        "turnNo": 4,
        "turnRole": "CLOSING",
        "npcLine": "이제 화면에서 얼굴을 보면서 같이 연습해 볼까?",
        "hint": null,
        "choices": [
          {"index": 1, "text": "영상편지 보내기", "emoji": "📹", "isCorrect": null, "isUnknown": false, "choiceType": "COOPERATIVE", "closingChoice": "VIDEO_LETTER", "npcReaction": "좋아! 화면에서 기쁜 얼굴로 인사해 줘!"},
          {"index": 2, "text": "종료", "emoji": "👋", "isCorrect": null, "isUnknown": false, "choiceType": "POLITE_REFUSAL", "closingChoice": "QUIT", "npcReaction": "오늘 생일 축하해 줘서 정말 고마워! 또 놀러 와!"}
        ]
      }
    ]
  }' AS JSON)
);

-- 3. practice_topics (기본 연습 주제 10건: 장소 2 × 감정 5, 4·5·9·10번은 안건 #12 팀 리뷰용 가안)
INSERT INTO practice_topics
  (topic_id, member_id, place_id, title, npc_emotion, situation, target_skill, difficulty, is_default, created_at, updated_at, deleted_at)
VALUES
(1,  NULL, 1, '그네를 높이 탄 날',     'HAPPY',     '그네를 친구와 번갈아 타며 혼자서도 높이 올라가서 아주 기분이 좋은 상황',                       '감정 공감',     1, TRUE, NOW(), NOW(), NULL),
(2,  NULL, 1, '무너진 모래성',         'SAD',       '열심히 쌓은 모래성이 바람과 공에 부딪혀 무너져서 속상하고 슬픈 상황',                        '위로하기',      1, TRUE, NOW(), NOW(), NULL),
(3,  NULL, 1, '미끄럼틀 새치기',       'ANGRY',     '줄을 서서 미끄럼틀을 기다리는데 다른 친구가 먼저 끼어들어 화가 난 상황',                    '함께 화내주기', 2, TRUE, NOW(), NOW(), NULL),
(4,  NULL, 1, '손등 위의 무당벌레',    'SURPRISED', '벤치에 앉아 쉬다가 빨간 무당벌레가 갑자기 손등에 날아와 깜짝 놀란 상황',                    '놀람 반응하기', 2, TRUE, NOW(), NOW(), NULL),
(5,  NULL, 1, '잠깐 쉬고 싶을 때',     'NEUTRAL',   '민수가 숨바꼭질을 하자고 제안하지만, 지금은 편하게 앉아 쉬고 싶어서 차분히 거절하는 상황',    '정중한 거절',   2, TRUE, NOW(), NOW(), NULL),
(6,  NULL, 2, '생일 케이크 사는 날',   'HAPPY',     '오늘 생일을 맞아 가족과 함께 먹을 딸기 케이크를 사러 빵집에 와서 설레고 기쁜 상황',           '감정 공감',     1, TRUE, NOW(), NOW(), NULL),
(7,  NULL, 2, '다 팔린 초코빵',        'SAD',       '제일 좋아하는 초코빵을 사려고 빵집에 왔는데 오늘 치가 모두 다 팔려서 슬픈 상황',             '위로하기',      1, TRUE, NOW(), NOW(), NULL),
(8,  NULL, 2, '줄에서 부딪힌 날',      'ANGRY',     '계산하려고 줄 서 있는데 뒤에서 가방으로 툭 치고 사과 없이 가버려서 화가 난 상황',             '함께 화내주기', 2, TRUE, NOW(), NOW(), NULL),
(9,  NULL, 2, '얼굴보다 큰 식빵',      'SURPRISED', '오븐에서 갓 구워져 나온 빵이 자기 얼굴보다 훨씬 커서 두 눈이 동그래질 만큼 놀란 상황',        '놀람 반응하기', 2, TRUE, NOW(), NOW(), NULL),
(10, NULL, 2, '차분하게 빵 고르기',    'NEUTRAL',   '붐비는 빵집에서 조급해하지 않고 자기 차례를 기다리며 어떤 빵을 살지 차분하게 고르는 상황',    '차례 기다리기', 2, TRUE, NOW(), NOW(), NULL);

-- 4. rag_documents (경량 RAG 사회성 훈련 자료 12건: 공통 6 + 놀이터 3 + 빵집 3)
INSERT INTO rag_documents (doc_id, place_id, target_skill, title, content, source, created_at) VALUES
(1,  NULL, '감정 공감',     '기쁨 감정 읽기와 축하 표현 가이드',       '[대화 지도 원칙] 웃는 입꼬리와 밝은 눈 등 시각적 표정 단서를 먼저 짚어주고, 상대의 기쁜 이유와 연결해 "축하해", "좋겠다" 같은 직접적인 공감 문장을 연습시킨다. [가정 연계 활동] 하루 일과 중 아이나 가족에게 기쁜 일이 있을 때 거울이나 사진을 함께 보며 웃는 표정을 짓고 "정말 기쁘다" 한 문장 말하기를 1회 연습한다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(2,  NULL, '위로하기',      '슬픔 감정 이해와 안전한 위로 표현',      '[대화 지도 원칙] 처진 눈썹과 속상한 표정을 분명히 알려주고, "괜찮아", "속상했겠다"처럼 짧고 따뜻한 위로 말을 고르게 한다. 오답을 골라도 다그치지 않고 이유를 한 번 더 짚어준다. [가정 연계 활동] 그림책이나 일상에서 슬퍼 보이는 인물을 찾았을 때 "왜 슬플까?"를 한 단어로 말해보고 토닥이는 동작과 함께 "괜찮아"라고 말해본다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(3,  NULL, '함께 화내주기', '화남 감정 인식과 안전한 편들어주기',      '[대화 지도 원칙] 찌푸린 눈썹과 굳은 입 등 화난 단서를 읽고, 부당한 상황에 공감하되 공격적 표현 대신 "그건 속상할 만해", "기분이 안 좋았겠다"처럼 안전하게 편드는 문장을 제시한다. [가정 연계 활동] 아이가 화가 날 때 바로 행동하기 전 3초 숨 쉬고 "나 지금 속상해"라고 말로 표현하는 연습을 가정에서 역할놀이로 1회 해본다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(4,  NULL, '놀람 반응하기', '예상 밖 상황에서의 놀람 감정 파악',      '[대화 지도 원칙] 크게 뜬 눈과 벌어진 입 같은 놀란 표정 단서를 확인하고, 갑작스러운 사건을 "깜짝 놀랐구나", "괜찮아?"로 확인하고 안심하는 대화를 구성한다. [가정 연계 활동] 상자 안에 장난감을 숨겨두고 열어보는 간단한 놀이로 놀란 표정을 지어보며 "우와, 깜짝 놀랐어!"를 함께 따라 말해본다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(5,  NULL, '정중한 거절',   '상대 감정을 배려한 거절 표현 연습',      '[대화 지도 원칙] 거절은 잘못이 아니며 자신의 상태를 알리는 자연스러운 의사소통임을 전달한다. "싫어" 대신 "지금은 조금 쉬고 싶어", "다음에 같이 하자"처럼 이유나 대안을 담은 거절 문장을 선택지로 둔다. [가정 연계 활동] 가정에서 간식이나 놀이 선택 시 무조건 따르기보다 "지금은 안 할래요, 대신 이거 할래요"라고 거절하고 대안을 말하는 연습을 칭찬해 준다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(6,  NULL, '차례 기다리기', '공공장소 규칙과 순서 기다리기',          '[대화 지도 원칙] 줄 서기·순서 기다리기 상황에서 상대와 자신의 차례를 명확히 구분해 설명하고, 조급할 때 할 수 있는 자기 조절 행동("잠깐 기다려야지")을 직설적으로 제시한다. [가정 연계 활동] 마트나 엘리베이터 앞에서 줄을 설 때 "하나부터 다섯까지 세면서 기다려 보자"처럼 끝이 보이는 작은 기다리기 미션을 함께 수행한다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(7,  1,    '감정 공감',     '놀이터 성취 상황에서의 또래 공감',       '[대화 지도 원칙] 그네, 미끄럼틀, 철봉 등 놀이터 놀이에서 친구가 무언가를 해냈을 때 "우와, 멋지다!", "나도 기뻐" 같은 또래 눈높이 칭찬을 연습한다. [가정 연계 활동] 놀이터나 공원에 갔을 때 아이가 스스로 해낸 작은 성공(그네 타기, 계단 오르기)에 보호자가 먼저 "우와, 멋지다!"로 표정을 지어 모델링을 보여준다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(8,  1,    '함께 화내주기', '놀이터 차례 갈등 시 안전한 감정 표현',   '[대화 지도 원칙] 미끄럼틀·그네 순서를 지키지 않는 갈등 상황에서 신체 충돌이나 욕설 없이 "먼저 줄 서 있었는데 속상했겠다", "차례를 지켜야지"처럼 규칙과 감정을 분리해 공감하도록 유도한다. [가정 연계 활동] 집에서 블록이나 장난감을 번갈아 쓰며 "내 차례", "네 차례"를 말로 확인하고 순서를 양보해 보는 놀이를 5분 진행한다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(9,  1,    '정중한 거절',   '놀이터 놀이 제안 정중히 거절하기',       '[대화 지도 원칙] 친구가 술래잡기나 숨바꼭질을 제안할 때 쉬고 싶다면 "나 잠깐 물 마시고 올게", "지금은 그네 타고 싶어"처럼 친절하게 의사를 밝히는 선택지를 제공한다. [가정 연계 활동] 놀이 중 아이가 피곤해할 때 울거나 도망가기 전 "잠깐 쉴래요" 카드를 쓰거나 말로 전할 수 있도록 사전에 약속 문장을 정해둔다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(10, 2,    '감정 공감',     '빵집 기념일·좋아하는 빵 고르기 공감',    '[대화 지도 원칙] 생일 케이크나 좋아하는 빵을 고르는 설레는 상황에서 기쁨의 이유를 찾고, "생일 축하해", "맛있겠다"처럼 상황에 맞는 짧은 축하 문장을 연결한다. [가정 연계 활동] 가족 중 생일이나 기념일이 다가올 때 아이와 함께 축하 인사 한 문장을 정하고 웃는 표정으로 말해보는 연습을 한다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(11, 2,    '위로하기',      '원하는 물건이 없을 때의 실망·슬픔 위로', '[대화 지도 원칙] 좋아하는 초코빵이 다 팔려 속상한 상황에서 실망감을 인정해 주고("많이 아쉬웠겠다"), "다른 맛있는 빵도 찾아볼까?"처럼 대안을 제안하는 위로 흐름을 구성한다. [가정 연계 활동] 마트나 가게에서 원하는 간식이 품절일 때 당황하지 않고 "아쉽지만 다음 걸 골라보자"고 말하며 2순위 간식을 고르는 연습을 해본다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW()),
(12, 2,    '차례 기다리기', '빵집 계산대·진열대 질서 지키기',       '[대화 지도 원칙] 맛있는 빵이 보여도 줄을 서서 내 차례가 왔을 때 주문하고, "이거 주세요", "감사합니다"를 차분히 건네는 순서와 예절을 담는다. [가정 연계 활동] 카페나 빵집 방문 시 아이가 직접 계산대 앞에서 "이거 주세요" 또는 손가락으로 가리키며 주문하는 작은 성공 경험을 1회 제공한다.', '한걸음 팀 사회성 훈련 가이드 초안', NOW());

-- 5. [선택] 반정규화 스냅샷 테이블 (개인화·중복방지 `<1ms` 조회용)
-- 팀에서 ERD v5 12테이블 유지를 원할 경우 본 DDL은 생략해도 AI 서버는 정상 동작합니다.
CREATE TABLE IF NOT EXISTS child_learning_profiles (
    child_id BIGINT NOT NULL,
    completed_session_count INT NOT NULL DEFAULT 0,
    recent_topic_ids JSON NULL,
    recent_episode_summaries JSON NULL,
    emotion_stats JSON NULL,
    confused_emotion_pairs JSON NULL,
    weak_turn_role ENUM('EMOTION','SITUATION','REACTION') NULL,
    recent_closing_choices JSON NULL,
    last_home_mission VARCHAR(255) NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (child_id),
    CONSTRAINT fk_clp_child FOREIGN KEY (child_id) REFERENCES child_profiles (child_id)
);
