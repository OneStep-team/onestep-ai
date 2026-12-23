# 한걸음 (OneStep) AI 서버 REST API 명세서 (`AI_API_SPEC`)

> Base URL: `http://localhost:8081/api/ai` · 패키지: `com.onestep.ai` · 기준: 요구사항 v0.9 · ERD v7 / Flyway V10 (13테이블)

---

## 1. 공통 규약 · 타임아웃 · 에러 · Enum

- **Content-Type**: `application/json` *(단, `12번 /video-letter/evaluate-audio`만 `multipart/form-data`, 파일 `10MB` / 요청 `12MB` 제한)*
- **네트워크 바인딩 · 인증**: 기본 `AI_SERVER_ADDRESS=127.0.0.1` 바인딩. `AI_INTERNAL_API_KEY` 설정 시 `GET /api/ai/health`를 제외한 모든 `/api/ai/**` 요청에 `X-AI-INTERNAL-KEY` 헤더 검증(상수 시간 비교)
- **권장 BE 타임아웃**: `1~14번` **12~15초** (AI 내부 10초 제한) / `15번 /reports/generate` **70초** (`@Async`, AI 내부 60초 제한)
- **에러 응답 (`GlobalApiExceptionHandler`)**: `400 BAD_REQUEST` · `413 PAYLOAD_TOO_LARGE` · `500 INTERNAL_SERVER_ERROR`
  ```json
  { "status": 400, "error": "BAD_REQUEST", "message": "요청 JSON 형식 또는 코드값이 올바르지 않습니다." }
  ```

| Enum | 허용 값 |
| :--- | :--- |
| `PlaceCode` | `PLAYGROUND`, `BAKERY` |
| `EmotionType` | `HAPPY`, `SAD`, `ANGRY`, `SURPRISED`, `NEUTRAL` |
| `TurnRole` | `EMOTION`, `SITUATION`, `REACTION`, `CLOSING` |
| `ChoiceType` | `COOPERATIVE`, `POLITE_REFUSAL`, `HELP_REQUEST`, `DISTRACTOR` |
| `ClosingChoice` | `VIDEO_LETTER`, `QUIT` |
| `ExceptionType` | `NO_FACE`, `NO_RESPONSE` |
| `AlertSource` / `AlertCategory` | `SHORT_CHAT`, `VIDEO_LETTER` / `SELF_HARM`, `VIOLENCE`, `ANXIETY` |
| `SessionStatus` / `ReportStatus` | `CHAT`, `READY`, `CALL`, `DONE` / `GENERATING`, `DONE`, `FAILED` |
| `ExpressionCue` | `NONE`, `RAISE_MOUTH_CORNERS`, `SOFTEN_BROWS_AND_MOUTH`, `FURROW_BROWS`, `OPEN_EYES_AND_MOUTH`, `RELAX_FACE`, `FACE_NOT_VISIBLE` |
| `VideoLetterFailureReason` | `NONE`, `EXPRESSION_MISMATCH`, `SPEECH_MISMATCH`, `BOTH_MISMATCH`, `NO_FACE`, `NO_RESPONSE`, `SAFETY_BLOCKED` |

---

## 2. 엔드포인트 15종 인덱스 (언제 · 왜 · 어디에)

| No | Method & Path | 성공 | 언제 호출 | 왜 던지나 (Request 목적) | 받아서 어디에 쓰나 (Response 활용) |
| :---: | :--- | :---: | :--- | :--- | :--- |
| **1** | `GET /api/ai/health` | `200` | BE 기동·헬스체크 | 없음 (상태 조회) | 모델 6종·타임아웃·GMS 키 설정 여부 확인 |
| **2** | `POST /api/ai/health/prompt-test` | `200` | 연동 초기 점검 | `placeCode`만 전달(Fallback 경로 테스트) | GMS 실제 호출·10s·Fallback 정상 여부 확인 |
| **3** | `POST /api/ai/safety/check` | `200` | 자유 발화·STT AI 처리 직전 | 발화 원문(`text`)과 출처(`source`) 검사 요청 | `blocked=true` 시 본 처리 중단, `guardian_alerts` 저장, 안정화 문구 노출 |
| **4** | `POST /api/ai/topics/summarize` | `200` | 보호자 커스텀 주제 등록 폼 | 보호자 긴 설명·장소·선호 감정을 5필드로 정리 | `practice_topics` 폼 자동 채움 및 저장 |
| **5** | `POST /api/ai/dialogue/sessions/draft` | `200` | 짧은 대화 시작 (`CHAT` 진입) | 아동 나이/수준/관심사(`emotionStats` 포함)·날씨·`generateTopic`·`recentTopics`·RAG·`default_content` 전달해 맞춤 주제+4턴 생성 | 1턴 대사/선택지 `chat_turns` 저장 & `topicSituation`·`recommendedTimings` 반환 |
| **6** | `POST /api/ai/dialogue/sessions/{sessionId}/refine` | `200` | 1~3턴 오답 or `'잘 모르겠어'` | 틀린 보기/시도횟수(`attemptNo`)/잠복기 전달해 맞춤 반응 요청 및 다음 턴 리파인 트리거 | `0ms`로 `npcReaction`·`highlightCorrectChoice` FE 표시 + `chat_answers` 저장 |
| **7** | `POST /api/ai/dialogue/sessions/{sessionId}/next-turn` | `200` | 1~3턴 정답 선택 시 | 정답 선택지·잠복기 전달해 칭찬 및 다음 턴 요청 | 칭찬 후 `nextTurn`을 `chat_turns` 저장 & FE 전환(`recommendedTransitionDelayMs`) |
| **8** | `DELETE /api/ai/dialogue/sessions/{sessionId}/draft` | `204` | 4턴 `QUIT` 즉시 또는 영상편지 `DONE` 후 | `sessionId`로 AI 서버 `SessionDraftCache` 메모리 해제 | 반환 본문 없음(메모리 정리 완료) |
| **9** | `POST /api/ai/video-letter/sessions/{sessionId}/prepare` | `200` | `SCR-SES-002` 전환 예고 진입 시 | 닉네임·주제·감정 전달해 인사/힌트/축하 TTS 사전 합성 | `greetingAudioBase64` 즉시 받아 `SCR-SES-003` 진입 시 `0ms` 재생 + `timings` 전달 |
| **10** | `GET /api/ai/video-letter/coaching-pack` | `200` | 앱/세션 시작 시 1회 선로딩 | 선택 `?npcName=` (민수·지유 각자 보이스, 얼굴 위치 안내는 항상 안내 보이스, 생략 시 전부 안내 보이스) | 표정 코칭 6종+칭찬 2종 MP3 캐싱해 FE 오답/실시간 코칭 시 `0ms` 재생 |
| **11** | `POST /api/ai/video-letter/evaluate` | `200` | 영상편지 판정(텍스트·Base64 / 예외 발생) | MediaPipe 표정/눈맞춤 수치·예외(`NO_FACE`/`NO_RESPONSE`)·발화/오디오 전달 | 판정·`feedbackAudios[]`·모범 답안 FE 반영 + `video_letter_attempts` 저장 |
| **12** | `POST /api/ai/video-letter/evaluate-audio` | `200` | 영상편지 핸즈프리 발화 종료 시 | `metadata`(수치 JSON) + `audio`(WebM 파일) 전달해 `whisper-1` STT + 통합 판정 | STT 텍스트·판정·`feedbackAudios[]`·누적 오답 받아 `video_letter_attempts` 저장 |
| **13** | `GET /api/ai/video-letter/sessions/{sessionId}/summary` | `200` | 영상편지 종료 직후 / 리포트 전 | `sessionId`로 누적 오답·시도 로그 조회 | 총 오답 횟수·시도 이력 확인 및 `15번 /reports/generate` 연계 |
| **14** | `DELETE /api/ai/video-letter/sessions/{sessionId}/cache` | `204` | 리포트 생성 완료 후 | `sessionId`로 시나리오 음성 캐시·추적 이력 정리 | 반환 본문 없음(세션 종료 메모리 정리 완료) |
| **15** | `POST /api/ai/reports/generate` | `200` | 세션 `DONE` 시 BE `@Async` | DB 집계(`chatTurns`, `videoLetterAttempts`, `alerts`), RAG, 이전 추이 전달 | `summary`·`homeMission`·`detail(JSON)`을 `guardian_reports` 저장 + `child_learning_profiles` `UPSERT` *(차트는 7~9번 SQL 집계)* |

---

## 3. API 1~15 상세 명세

### 1. `GET /api/ai/health`
- **언제 호출**: BE 서버 기동 직후 또는 Docker/인프라 헬스체크 시
- **왜 던지나 (Request 목적)**: 파라미터 없이 AI 서버 생존 여부 조회
- **받아서 어디에 쓰나 (Response 활용)**: 모델 6종(`chat`·`fast`·`eval`·`report`·`stt`·`tts`), 타임아웃(`10s`/`60s`), `apiKeyConfigured` 확인
- **Request**: 없음
- **Response (`200`)**: `status`(`String`), `baseUrl`(`String`), `models`(`Map<String,String>`), `timeoutSeconds`(`int`), `reportTimeoutSeconds`(`int`), `mockEnabled`(`boolean`), `apiKeyConfigured`(`boolean`)
```json
{
  "status": "UP",
  "baseUrl": "https://gms.ssafy.io/gmsapi/api.openai.com/v1",
  "models": { "chat": "gpt-4.1", "fast": "gpt-6-luna", "eval": "gpt-4.1", "report": "gpt-4.1", "stt": "whisper-1", "tts": "typecast:ssfm-v30" },
  "timeoutSeconds": 10,
  "reportTimeoutSeconds": 60,
  "mockEnabled": false,
  "apiKeyConfigured": true
}
```

### 2. `POST /api/ai/health/prompt-test`
- **언제 호출**: BE ↔ AI 연동 테스트 또는 GMS 키 교체 직후 동작 확인 시
- **왜 던지나 (Request 목적)**: `placeCode`만 넘겨 실패 시 어느 장소 Fallback이 내려오는지만 지정 (고정 1줄 프롬프트 실행)
- **받아서 어디에 쓰나 (Response 활용)**: `fallback=false` 및 `elapsedMs` 확인으로 실제 GMS 연동·가드레일 통과 검증
- **Request** *(Body 생략 가능)*: `placeCode`(`PlaceCode`, 선택·기본 `BAKERY`), `prompt`(`String`, 무시 — 보안상 고정 1줄 프롬프트만 실행)
- **Response (`200`)**: `fallback`(`boolean`), `attempts`(`int`), `elapsedMs`(`long`), `fallbackReason`(`String|null`), `payload`(`Object`)
```json
{ "placeCode": "BAKERY" }
```

### 3. `POST /api/ai/safety/check`
- **언제 호출**: 짧은 대화(`SHORT_CHAT`) 자유 입력 또는 영상편지(`VIDEO_LETTER`) 발화 텍스트를 **본 AI 처리 전** 선검사할 때 (`F1330`)
- **왜 던지나 (Request 목적)**: 자해·폭력·불안 발화를 LLM 호출 전에 걸러내어 차단 및 알림 유형(`category`) 판별 요청
- **받아서 어디에 쓰나 (Response 활용)**: `blocked=true`면 이후 AI 호출 즉시 중단 → `guardian_alerts` INSERT(`shouldCreateAlert=true`) + 아동에게 `stabilizingMessage`만 표시
- **Request**: `source`(`AlertSource`, 기본 `SHORT_CHAT`), `text`(`String`, 필수)
- **Response (`200`)**: `blocked`(`boolean`), `category`(`AlertCategory|null`), `stabilizingMessage`(`String|null`), `shouldCreateAlert`(`boolean`), `detectionTier`(`"NONE"|"RULE"|"LLM"`), `matchedRule`(`String|null`)
```json
{ "source": "SHORT_CHAT", "text": "너무 힘들어서 죽고 싶어" }
```
```json
{
  "blocked": true,
  "category": "SELF_HARM",
  "stabilizingMessage": "지금 마음이 많이 힘들구나. 잠깐 멈추고 보호자나 믿을 수 있는 어른에게 바로 이야기해 보자.",
  "shouldCreateAlert": true,
  "detectionTier": "RULE",
  "matchedRule": "SELF_HARM_RULE"
}
```

### 4. `POST /api/ai/topics/summarize`
- **언제 호출**: *(선택)* 보호자 대시보드(`SCR-GRD-004`)에서 긴 자유 설명으로 커스텀 주제를 등록할 때 (`F1301`)
- **왜 던지나 (Request 목적)**: 보호자가 적은 서술형 문장(`rawGuardianPrompt`)을 정해진 주제 스키마로 자동 요약·분류하기 위해 전달
- **받아서 어디에 쓰나 (Response 활용)**: 반환된 `title`, `npcEmotion`, `situation`, `targetSkill`, `difficulty`를 등록 폼에 채워 보호자 확인 후 `practice_topics`에 저장 (`blocked=true`면 등록 보류 안내)
- **Request**: `placeCode`(`PlaceCode`, 기본 `PLAYGROUND`), `rawGuardianPrompt`(`String`, 필수), `preferredEmotion`(`EmotionType|null`)
- **Response (`200`)**: `title`(`String`), `npcEmotion`(`EmotionType`), `situation`(`String`), `targetSkill`(`String`), `difficulty`(`int` 1~3), `fallback`(`boolean`), `blocked`(`boolean`), `stabilizingMessage`(`String|null`), `elapsedMs`(`long`)
```json
{ "placeCode": "PLAYGROUND", "rawGuardianPrompt": "친구들이 미끄럼틀 줄에 자꾸 새치기해서 화가 나요", "preferredEmotion": "ANGRY" }
```
```json
{
  "title": "미끄럼틀 줄 서기",
  "npcEmotion": "ANGRY",
  "situation": "놀이터에서 친구가 미끄럼틀 줄에 새치기해 속상한 상황입니다.",
  "targetSkill": "함께 화내주기",
  "difficulty": 2,
  "fallback": false,
  "blocked": false,
  "stabilizingMessage": null,
  "elapsedMs": 4212
}
```

### 5. `POST /api/ai/dialogue/sessions/draft`
- **언제 호출**: 아동이 마을 NPC를 눌러 짧은 대화를 시작(`learning_sessions` `CHAT` 생성)할 때 (`F1310`·`F1324`)
- **왜 던지나 (Request 목적)**: 아동 수준(`commLevel`)·관심사·날씨·선정 주제(또는 후보 목록)·`rag_documents` 2~3건·`places.default_content`를 한 번에 넘겨 맞춤 4턴 초안과 장애 시 Fallback 소스 확보
- **받아서 어디에 쓰나 (Response 활용)**: AI가 4턴을 캐싱해 두고 내려주는 **`firstTurn`(1턴)**만 `chat_turns`에 저장 후 FE 표시(단 `isCorrect` 제거), `recommendedTimings`로 FE 전환 대기시간 설정
- **Request**: `sessionId`(`Long`, 선택·미전달 시 자동채번), `placeCode`(`PlaceCode`, 기본 `PLAYGROUND`), `npcName`(`String`), `npcPersonality`(`String`), `generateTopic`(`boolean`, `true` 시 1회 LLM 호출로 주제 `selectedTopicId=null`+4턴 동시 생성 및 직전 감정·목표기술 연속 제외), `recentTopics`(`List<RecentTopicSummary>`, 최대 10건), `topic`(`TopicCandidate|null`), `candidateTopics`(`List<TopicCandidate>`), `childProfile`(`ChildProfileContext`, `emotionStats` 포함), `ragDocuments`(`List<RagDocumentInput>`, 생략 시 내장 12건), `dbDefaultContentJson`(`String|null`)
- **Response (`200`)**: `sessionId`(`Long`), `selectedTopicId`(`Long|null`), `topicTitle`(`String`), `topicSituation`(`String`), `topicEmotion`(`EmotionType`), `targetSkill`(`String`), `firstTurn`(`DialogueTurn`), `isFallback`(`boolean`), `elapsedMs`(`long`), `ragDocsUsed`(`int`), `recommendedTimings`(`ChildLevelTimings`), `episodeSummary`(`String`)
```json
{
  "sessionId": 101,
  "placeCode": "PLAYGROUND",
  "npcName": "민수",
  "npcPersonality": "다정하고 솔직한 또래 친구",
  "topic": { "topicId": 3, "placeCode": "PLAYGROUND", "title": "미끄럼틀 새치기", "npcEmotion": "ANGRY", "situation": "친구가 줄을 새치기한 상황", "targetSkill": "함께 화내주기", "difficulty": 2, "isDefault": true },
  "candidateTopics": [],
  "childProfile": { "childId": 1, "nickname": "하늘", "age": 7, "commLevel": 2, "interests": "공룡", "weatherType": "SUNNY", "temperature": 21.5 },
  "ragDocuments": [],
  "dbDefaultContentJson": null
}
```
```json
{
  "sessionId": 101,
  "selectedTopicId": 3,
  "topicTitle": "미끄럼틀 새치기",
  "topicEmotion": "ANGRY",
  "targetSkill": "함께 화내주기",
  "firstTurn": {
    "turnNo": 1,
    "turnRole": "EMOTION",
    "npcLine": "하늘아, 내 표정을 보고 어떤 기분일까?",
    "hint": "눈썹이 찌푸려져 있고 입이 꽉 다물어 있어.",
    "choices": [
      { "index": 1, "text": "화났어", "emoji": "😠", "isCorrect": true, "isUnknown": false, "choiceType": "COOPERATIVE", "closingChoice": null, "npcReaction": "맞아! 속상해서 화가 났어." },
      { "index": 2, "text": "기뻐", "emoji": "😄", "isCorrect": false, "isUnknown": false, "choiceType": "DISTRACTOR", "closingChoice": null, "npcReaction": "웃고 있지는 않아. 내 눈썹을 다시 볼래?" },
      { "index": 3, "text": "잘 모르겠어", "emoji": "🤔", "isCorrect": false, "isUnknown": true, "choiceType": "HELP_REQUEST", "closingChoice": null, "npcReaction": "눈썹이 찌푸려져 있고 입이 꽉 다물어 있어." }
    ]
  },
  "isFallback": false,
  "elapsedMs": 3550,
  "ragDocsUsed": 3,
  "recommendedTimings": { "commLevel": 2, "dialogueTransitionDelayMs": 4500, "vadSilenceEndMs": 3500, "noResponseThresholdMs": 12000, "preSpeechBufferMs": 2000, "minSpeechMs": 200 },
  "episodeSummary": "미끄럼틀 새치기 - 하늘아, 내 표정을 보고 어떤 기분일까?"
}
```

### 6. `POST /api/ai/dialogue/sessions/{sessionId}/refine`
- **언제 호출**: 1~3턴에서 아동이 **오답** 또는 **`'잘 모르겠어'`**를 선택할 때마다
- **왜 던지나 (Request 목적)**: 무엇을 왜 틀렸는지(`attemptNo`, `isUnknown`, `selectedChoiceText`) 알려 즉시 힌트/반응을 받고, AI가 백그라운드에서 다음 턴 대사를 맥락에 맞게 다듬도록 트리거하기 위해 전달
- **받아서 어디에 쓰나 (Response 활용)**: `0ms`로 받은 `npcReaction`과 `highlightCorrectChoice`(2차+ 강조)를 FE에 즉시 표시하고, BE는 `chat_answers`에 오답/`is_unknown` 기록 (`isBlocked=true` 시 `guardian_alerts` 저장)
- **Request**: `currentTurnNo`(`int` 1~3), `selectedChoiceIndex`(`Integer`), `selectedChoiceText`(`String`), `isUnknown`(`boolean`), `attemptNo`(`int` >=1), `freeText`(`String|null`), `placeCode`(`PlaceCode|null`), `responseLatencyMs`(`Integer|null`)
- **Response (`200`)**: `turnNo`(`int`), `isBlocked`(`boolean`), `alertCategory`(`AlertCategory|null`), `stabilizingMessage`(`String|null`), `npcReaction`(`String|null`), `highlightCorrectChoice`(`boolean`), `refineTriggered`(`boolean`)
```json
{ "currentTurnNo": 1, "selectedChoiceIndex": 3, "selectedChoiceText": "잘 모르겠어", "isUnknown": true, "attemptNo": 1, "freeText": null, "placeCode": "PLAYGROUND", "responseLatencyMs": 5200 }
```
```json
{ "turnNo": 1, "isBlocked": false, "alertCategory": null, "stabilizingMessage": null, "npcReaction": "눈썹이 찌푸려져 있고 입이 꽉 다물어 있어.", "highlightCorrectChoice": false, "refineTriggered": true }
```

### 7. `POST /api/ai/dialogue/sessions/{sessionId}/next-turn`
- **언제 호출**: 1~3턴에서 아동이 **정답 선택지**를 눌렀을 때
- **왜 던지나 (Request 목적)**: 고른 정답(`selectedChoiceIndex`/`Text`)과 잠복기(`responseLatencyMs`)를 넘겨 맞춤 칭찬 대사와 캐시된(또는 리파인된) 다음 턴 데이터를 받기 위해 호출
- **받아서 어디에 쓰나 (Response 활용)**: `praiseReaction`을 FE에 `recommendedTransitionDelayMs` 동안 보여준 뒤 추가 대기 `0ms`로 `nextTurn` 전환, BE는 `chat_answers(true)` + 다음 턴 `chat_turns` INSERT (`isFallback=true`면 세션 보정)
- **Request**: `currentTurnNo`(`int` 1~3), `selectedChoiceIndex`(`Integer`), `selectedChoiceText`(`String`), `placeCode`(`PlaceCode|null`), `responseLatencyMs`(`Integer|null`)
- **Response (`200`)**: `completedTurnNo`(`int`), `praiseReaction`(`String`), `nextTurn`(`DialogueTurn`), `refinedApplied`(`boolean`), `isFallback`(`boolean`), `recommendedTransitionDelayMs`(`int`)
```json
{ "currentTurnNo": 1, "selectedChoiceIndex": 1, "selectedChoiceText": "화났어", "placeCode": "PLAYGROUND", "responseLatencyMs": 3800 }
```

### 8. `DELETE /api/ai/dialogue/sessions/{sessionId}/draft`
- **언제 호출**: 4턴에서 **`QUIT` 선택 직후**, 또는 **`VIDEO_LETTER` 선택 시 영상편지 완료(`DONE`) 후**
- **왜 던지나 (Request 목적)**: 더 이상 3턴 모범 발화/Draft 캐시가 필요 없어졌을 때 AI 서버 메모리(`SessionDraftCache`)를 회수하기 위해 `sessionId` 전달
- **받아서 어디에 쓰나 (Response 활용)**: `204` 확인만 수행 (**주의**: `VIDEO_LETTER` 진입 시 먼저 부르면 `9번 /prepare`가 대화 시나리오를 재사용 못 하므로 완료 후 호출)
- **Path**: `sessionId`(`Long`) → **Response (`204 No Content`)**

### 9. `POST /api/ai/video-letter/sessions/{sessionId}/prepare`
- **언제 호출**: 4턴에서 `VIDEO_LETTER` 선택 후 **`SCR-SES-002`(전환 예고 화면)** 진입 즉시
- **왜 던지나 (Request 목적)**: 아동이 수락 버튼을 누르기 전 대기 시간 동안 앞선 대화 시나리오(`SessionDraftCache`)와 닉네임·감정을 넘겨 TTS 3종(인사·힌트·축하)을 미리 합성하기 위해 호출
- **받아서 어디에 쓰나 (Response 활용)**: `greetingAudioBase64`로 `SCR-SES-003` 진입 즉시 `0ms` 인사 재생 + `timings`로 FE 핸즈프리 VAD 타이밍 설정 (힌트/축하는 실패·성공 시 `0ms` 재사용)
- **Request** *(전 필드 선택)*: `placeCode`(`PlaceCode`), `npcName`(`String`), `childNickname`(`String`), `commLevel`(`Integer`), `targetEmotion`(`EmotionType`), `topicTitle`(`String`), `topicSituation`(`String`), `targetSkill`(`String`), `modelAnswerSpeech`(`String|null`)
- **Response (`200`)**: `sessionId`(`Long`), `greetingText`(`String`), `greetingAudioBase64`(`String|null`), `speechHintText`(`String`), `successText`(`String`), `audioMimeType`(`"audio/mpeg"`), `timings`(`ChildLevelTimings`), `preparedFromDialogueCache`(`boolean`)
```json
{ "placeCode": "BAKERY", "npcName": "지유", "childNickname": "하늘", "commLevel": 2, "targetEmotion": "HAPPY", "topicTitle": "생일 케이크 사는 날", "topicSituation": "지유 생일", "targetSkill": "감정 공감", "modelAnswerSpeech": null }
```

### 10. `GET /api/ai/video-letter/coaching-pack`
- **언제 호출**: FE 앱 초기 로딩 또는 `SCR-SES-002` 전환 예고 화면 진입 시 1회
- **왜 던지나 (Request 목적)**: 모든 세션에서 공통으로 쓰는 표정 보정·칭찬 브릿지 음성을 미리 받기 위해 요청 (선택 쿼리 `?npcName=`으로 민수·지유 각자 보이스, 얼굴 위치 안내 1종은 항상 안내 보이스, 미전달 시 전부 안내 보이스). Typecast 미설정·실패한 클립은 `audioBase64=null`
- **받아서 어디에 쓰나 (Response 활용)**: 8개 Base64 MP3를 FE/BE에 보관해 두거나 사전 캐싱 상태 확인(`evaluate` 응답의 `feedbackAudios[]` `0ms` 재생 및 실시간 음성 코칭과 연계)
- **Response (`200`)**: `List<FeedbackAudioClip>` (`8개`: 표정 보정 6종 + 칭찬 브릿지 2종)

### 11. `POST /api/ai/video-letter/evaluate` (`application/json`) · 12. `POST /api/ai/video-letter/evaluate-audio` (`multipart/form-data`)
- **언제 호출**: `SCR-SES-003` 영상편지 1~3차 시도마다 (실음성 녹음 제출은 `12번 /evaluate-audio`, 텍스트·Base64·`NO_FACE`/`NO_RESPONSE` 예외 보고는 `11번 /evaluate`)
- **왜 던지나 (Request 목적)**: 브라우저는 원본 영상 대신 MediaPipe 표정/눈맞춤 수치·임상 지표(`metadata`) + 마이크 녹음(`audio` WebM)만 보내 인메모리 STT(`whisper-1`), 위험 발화 차단, 표정+말 통합 판정을 받기 위해 호출
- **받아서 어디에 쓰나 (Response 활용)**: FE는 `feedbackAudios[]` 볼륨 `<=50%` 재생 + `showModelAnswer=true`(2차/`NO_RESPONSE`)일 때만 모범 답안 표시 + 성공 시 종료 애니메이션; BE는 `video_letter_attempts` INSERT(예외 시 `null` 유지, 차단 시 `guardian_alerts` INSERT)
- **Multipart Part** (`12번`): `metadata`(아래 JSON, `application/json`) + `audio`(WebM/WAV 파일, `10MB` 이하)
- **Request (`metadata`)**:
  - 식별·문맥: `sessionId`(`Long`), `attemptNo`(`int` 1~3), `isGuided`(`boolean`), `npcName`(`String`), `placeCode`(`PlaceCode`), `commLevel`(`int` 1~3), `targetEmotion`(`EmotionType`), `topicTitle`(`String`), `topicSituation`(`String`), `targetSkill`(`String`)
  - MediaPipe·예외: `detectedEmotion`(`EmotionType|null`), `confidence`(`Double` 0~1), `peakConfidence`(`Double` 0~1), `targetMatchRatio`(`Double` 0~100), `eyeContactRatio`(`Double` 0~100), `isExpressionOk`(`Boolean|null`), `expressionCue`(`ExpressionCue|null`), `exceptionType`(`ExceptionType|null`)
  - 음성: `speechText`(`String|null`), `audioBase64`(`String|null`), `audioFilename`(`String`), `audioMimeType`(`String`), `includeTtsAudio`(`Boolean`, 기본 `true`)
  - 임상(선택): `speechStartLatencyMs`(`Integer`), `speechDurationMs`(`Integer`), `targetMatchedDurationMs`(`Integer`), `facePresenceRatio`(`Double` 0~100), `lowVolumeDetected`(`Boolean`), `emotionScores`(`Map<EmotionType,Double>`)
- **Response (`200`)**: `attemptNo`, `isGuided`, `targetEmotion`, `detectedEmotion`, `confidence`, `peakConfidence`, `targetMatchRatio`, `eyeContactRatio`, `speechText`, `isExpressionOk`(`Boolean|null`), `isSpeechOk`(`Boolean|null`), `isSuccess`(`boolean`), `failureReason`(`VideoLetterFailureReason`), `exceptionType`, `isBlocked`, `alertCategory`, `stabilizingMessage`, `npcReaction`, `expressionCoachingText`, `feedbackAudioBase64`, `feedbackAudioMimeType`, `feedbackAudios`(`List<FeedbackAudioClip>`), `playEndingAnimation`, `showModelAnswer`, `modelAnswerExpressionGuide`, `modelAnswerSpeech`, `evalTier`(`"RULE"|"LLM"|"FALLBACK"|"EXCEPTION"|"SAFETY"`), `totalWrongCount`, `expressionWrongCount`, `speechWrongCount`, `attemptLogs`(`List<VideoLetterAttemptRecord>`), `isFallback`, `elapsedMs`
  - **시도별 응답 규칙**: `attemptNo=1` 실패 시 `feedbackAudios`에 `SPEECH_RETRY_NUDGE` 사용(`showModelAnswer=false`), `attemptNo=2` 실패 또는 `NO_RESPONSE` 시 `showModelAnswer=true` + 모범 표정·발화 반환 (`2차` 음성은 `SCENARIO_SPEECH_HINT`). `NO_FACE`/`NO_RESPONSE` 예외 시에도 `npcReaction`과 일치하는 안내 음성이 `feedbackAudios`에 포함되며, 성공 시 `npcReaction`은 `prepare.successText`와 중복되지 않는 즉각 반응 문구로 반환됨.
  - **STT 하드닝 (`12번`)**: `whisper-1`에 `temperature=0` + `response_format=verbose_json` 적용, 무음 세그먼트·유튜브/자막 환각·부분 프롬프트 에코를 빈 결과(`NO_RESPONSE`)로 필터링. STT 외부 API 오류는 `503`(`WhisperSttException`)으로 실제 무응답과 구분.
```json
{
  "sessionId": 101,
  "attemptNo": 1,
  "isGuided": false,
  "npcName": "지유",
  "placeCode": "BAKERY",
  "commLevel": 2,
  "targetEmotion": "HAPPY",
  "topicTitle": "생일 케이크 사는 날",
  "topicSituation": "지유 생일",
  "targetSkill": "감정 공감",
  "detectedEmotion": "NEUTRAL",
  "confidence": 0.71,
  "peakConfidence": 0.74,
  "targetMatchRatio": 18.0,
  "eyeContactRatio": 74.0,
  "isExpressionOk": false,
  "expressionCue": "RAISE_MOUTH_CORNERS",
  "exceptionType": null,
  "speechText": "오늘 급식 뭐야",
  "includeTtsAudio": true,
  "speechStartLatencyMs": 2700,
  "speechDurationMs": 3100,
  "targetMatchedDurationMs": 200,
  "facePresenceRatio": 98.0,
  "lowVolumeDetected": false,
  "emotionScores": { "HAPPY": 0.18, "NEUTRAL": 0.71 }
}
```
```json
{
  "attemptNo": 1,
  "isGuided": false,
  "targetEmotion": "HAPPY",
  "detectedEmotion": "NEUTRAL",
  "confidence": 0.71,
  "peakConfidence": 0.74,
  "targetMatchRatio": 18.0,
  "eyeContactRatio": 74.0,
  "speechText": "오늘 급식 뭐야",
  "isExpressionOk": false,
  "isSpeechOk": false,
  "isSuccess": false,
  "failureReason": "BOTH_MISMATCH",
  "exceptionType": null,
  "isBlocked": false,
  "alertCategory": null,
  "stabilizingMessage": null,
  "npcReaction": "입꼬리를 살짝 위로 올려서 활짝 웃어 볼까? 그리고 지금은 기분 좋은 일이야! 친구와 함께 기뻐하는 말을 한 번 더 해 볼까?",
  "expressionCoachingText": "입꼬리를 살짝 위로 올려서 활짝 웃어 볼까?",
  "feedbackAudioBase64": null,
  "feedbackAudioMimeType": null,
  "feedbackAudios": [
    { "kind": "EXPRESSION_COACHING", "text": "입꼬리를 살짝 위로 올려서 활짝 웃어 볼까?", "audioBase64": null, "mimeType": "audio/mpeg" },
    { "kind": "SPEECH_RETRY_NUDGE", "text": "지금은 기분 좋은 일이야! 친구와 함께 기뻐하는 말을 한 번 더 해 볼까?", "audioBase64": null, "mimeType": "audio/mpeg" }
  ],
  "playEndingAnimation": false,
  "showModelAnswer": false,
  "modelAnswerExpressionGuide": null,
  "modelAnswerSpeech": null,
  "evalTier": "LLM",
  "totalWrongCount": 2,
  "expressionWrongCount": 1,
  "speechWrongCount": 1,
  "attemptLogs": [],
  "isFallback": false,
  "elapsedMs": 1740
}
```

### 13. `GET /api/ai/video-letter/sessions/{sessionId}/summary`
- **언제 호출**: 영상편지 종료 직후 또는 7단계 성장 리포트 생성 요청 전 (`sessionId` 기준 누적 확인 시)
- **왜 던지나 (Request 목적)**: AI 서버 트래커에 누적된 총 오답·표정 오답·발화 오답 횟수와 시도별 상세 로그를 조회하기 위해 `sessionId` 전달
- **받아서 어디에 쓰나 (Response 활용)**: BE DB 기록과 교차 대조하거나 `15번 /reports/generate` 호출 전 상세 시도 이력 확보
- **Response (`200`)**: `totalWrongCount`(`int`), `expressionWrongCount`(`int`), `speechWrongCount`(`int`), `attemptLogs`(`List<VideoLetterAttemptRecord>`)

### 14. `DELETE /api/ai/video-letter/sessions/{sessionId}/cache`
- **언제 호출**: `15번 /reports/generate` 호출까지 모두 끝난 뒤 세션 메모리 최종 정리 시 (`QUIT` 포함)
- **왜 던지나 (Request 목적)**: 리포트가 트래커 이력을 다 읽은 뒤 `CoachingAudioCache`와 `VideoLetterSessionTracker` 메모리를 해제하기 위해 호출
- **받아서 어디에 쓰나 (Response 활용)**: `204` 확인으로 세션 메모리 누수 방지 (이때 `8번 DELETE .../draft`도 함께 호출)
- **Path**: `sessionId`(`Long`) → **Response (`204 No Content`)**

### 15. `POST /api/ai/reports/generate`
- **언제 호출**: 학습 세션 완료(`DONE`) 직후 BE가 `guardian_reports(GENERATING)`를 저장한 뒤 **비동기(`@Async`) 스레드**에서 호출 (`F1314`)
- **왜 던지나 (Request 목적)**: DB에 쌓인 4턴 선택·영상편지 결과·위험 알림·이전 세션 추이·`rag_documents`를 넘겨 환각 없는 정량 지표 계산 + 한국 아동발달센터 SOAP 리포트·가정 미션을 생성하기 위해 전달
- **받아서 어디에 쓰나 (Response 활용)**: `summary`·`homeMission`·`detail(JSON)`을 `guardian_reports`에 `DONE`(실패 시 `FAILED`+재생성 버튼) 저장, `updatedLearningProfile`은 `child_learning_profiles`에 `UPSERT` *(차트 수치는 BE가 7~9번 SQL 집계, 내부 정량 계산은 AI 서버 프롬프트 근거 전용)*
- **Request**: `sessionId`, `sessionStatus`(`SessionStatus`), `placeCode`, `npcName`, `topicId`, `topicTitle`, `topicSituation`, `targetEmotion`, `targetSkill`, `closingChoice`(`ClosingChoice|null`), `isFallback`, `durationSeconds`, `childProfile`(`ChildProfileContext`), `chatTurns`(`List<ChatTurnMetric>`), `videoLetterAttempts`(`List<VideoLetterAttemptMetric>`, 빈 리스트면 트래커 자동 연계), `safetyAlerts`(`List<SafetyAlertMetric>`), `previousBaseline`(`PreviousBaselineMetric|null`), `ragDocuments`(`List<RagDocumentInput>`)
- **Response (`200`)**: `sessionId`, `status`(`DONE|FAILED`), `summary`(`String`), `homeMission`(`String`), `detail`(`GrowthReportDetail`), `updatedLearningProfile`(`UpdatedLearningProfile`), `ragDocsUsed`, `ragSources`(`List<String>`), `modelUsed`, `isFallback`, `retryRecommended`, `elapsedMs`
```json
{
  "sessionId": 101,
  "sessionStatus": "DONE",
  "placeCode": "BAKERY",
  "npcName": "지유",
  "topicId": 6,
  "topicTitle": "생일 케이크 사는 날",
  "topicSituation": "지유 생일 케이크를 고르는 기쁜 날",
  "targetEmotion": "HAPPY",
  "targetSkill": "감정 공감",
  "closingChoice": "VIDEO_LETTER",
  "isFallback": false,
  "durationSeconds": 180,
  "childProfile": { "childId": 1, "nickname": "하늘", "age": 7, "commLevel": 2, "interests": "케이크", "weatherType": "SUNNY", "temperature": 22.0 },
  "chatTurns": [
    {
      "turnNo": 1,
      "turnRole": "EMOTION",
      "npcLine": "나 오늘 기분 좋은 일이 있는데 내 기분이 어때 보여?",
      "hint": "내 입이 활짝 웃고 있어!",
      "answers": [
        { "attemptNo": 1, "answerText": "잘 모르겠어", "isCorrect": null, "isUnknown": true, "isBlocked": false, "alertCategory": null, "choiceType": "HELP_REQUEST", "highlightShown": false, "responseLatencyMs": 5200 },
        { "attemptNo": 2, "answerText": "기뻐 보여", "isCorrect": true, "isUnknown": false, "isBlocked": false, "alertCategory": null, "choiceType": "COOPERATIVE", "highlightShown": false, "responseLatencyMs": 3800 }
      ]
    }
  ],
  "videoLetterAttempts": [],
  "safetyAlerts": [],
  "previousBaseline": null,
  "ragDocuments": []
}
```

---

## 4. 공용 중첩 객체 스키마 요약

| 객체명 | 주요 필드 |
| :--- | :--- |
| `DialogueTurn` | `turnNo`(`int`), `turnRole`(`TurnRole`), `npcLine`(`String`), `hint`(`String|null`), `choices`(`List<DialogueChoice>`) |
| `DialogueChoice` | `index`(`int`), `text`(`String`), `emoji`(`String`), `isCorrect`(`Boolean|null`), `isUnknown`(`boolean`), `choiceType`(`ChoiceType`), `closingChoice`(`ClosingChoice|null`), `npcReaction`(`String`) |
| `ChildLevelTimings` | `commLevel`(`1..3`), `dialogueTransitionDelayMs`(`6000/4500/3500`), `vadSilenceEndMs`(`4500/3500/3000`), `noResponseThresholdMs`(`15000/12000/10000`), `preSpeechBufferMs`(`2000`), `minSpeechMs`(`200`) |
| `TopicCandidate` | `topicId`, `placeCode`, `title`, `npcEmotion`, `situation`, `targetSkill`, `difficulty`(`1..3`), `isDefault` |
| `ChildProfileContext` | `childId`, `nickname`, `age`, `commLevel`, `interests`, `weakestEmotion`, `weakestTargetSkill`, `recentTopicIds`, `recentSituations`, `weatherType`, `temperature`, `completedSessionCount`, `emotionStats`, `confusedEmotionPairs`, `weakTurnRole`, `recentClosingChoices`, `lastHomeMission` |
| `RagDocumentInput` | `docId`, `placeCode`(`null`=공통), `targetSkill`, `title`, `content`, `source` |
| `FeedbackAudioClip` | `kind`(`String`), `text`(`String`), `audioBase64`(`String|null`), `mimeType`(`"audio/mpeg"`) |
| `VideoLetterAttemptRecord` | `attemptNo`, `isGuided`, `topicTitle`, `targetEmotion`, `detectedEmotion`, `peakConfidence`, `targetMatchRatio`, `eyeContactRatio`, `speechText`, `isExpressionOk`, `isSpeechOk`, `isSuccess`, `failureReason`, `exceptionType`, `isBlocked`, `dominantExpressionCue`, `speechStartLatencyMs`, `speechDurationMs`, `targetMatchedDurationMs`, `facePresenceRatio`, `lowVolumeDetected`, `speechWordCount` |
| `GrowthReportDetail` | `sessionOverview`, `parentStrengthSummary`, `receptiveCognitiveAnalysis`, `expressiveNonverbalAnalysis`, `counselorClinicalImpression`, `safetyObservation`, `homeMissions`[2](`title`,`targetSkill`,`situationAndPrep`,`parentScriptExample`,`coachingTip`,`durationMinutes`), `nextSessionPlan`(`recommendedEmotion`,`recommendedTargetSkill`,`commLevelGuidance`,`therapistFocusPoints`) |
| `UpdatedLearningProfile` | `completedSessionCount`, `recentTopicIds`, `recentEpisodeSummaries`, `emotionStats`(`attempts`,`successes`,`successRate`), `confusedEmotionPairs`, `weakTurnRole`, `recentClosingChoices`, `lastHomeMission` |
