# 한걸음 (OneStep) AI 기능명세서 (`AI_FUNCTIONAL_SPEC`)

> 작성일: 2026-12-21  
> 기준: 요구사항 정의서 v0.9 · ERD v7 / Flyway V1~V10 (13테이블) · WBS v0.2 (`1.4 ~ 5.2` 완료)  
> 연동 범위: 독립 AI 서버 (`:8081`, 루트 패키지 `com.onestep.ai`, 옵션 A) + 브라우저 AI 모듈 (`mediapipe-client/`)

---

## 1. 문서 목적 및 AI 시스템 아키텍처

본 문서는 백엔드(`BE :8080`)·프론트엔드(`FE Vue 3`)·AI(`:8081`) 3개 저장소 병렬 개발 후 **무충돌 통합 병합**과 **팀원/발표 대상 기술 설명**을 위해, 구현된 AI 모듈의 구조·기술 선택 이유·REST API 15종 명세·ERD v5 매핑·테스트 검증 결과를 정리한 최종 기능명세서입니다.

### 1.1 전체 연동 구조 (옵션 A: DB 없는 순수 AI 서버 + 브라우저 Edge AI)
```mermaid
flowchart LR
  FE["FE (Vue 3) + mediapipe-client<br/>카메라·음성 Edge 분석 (원본영상 미전송 NF1305)"]
  BE["BE Spring Boot (:8080)<br/>MySQL(Flyway V1~V10, 13테이블) 전담"]
  AI["AI Spring Boot (:8081)<br/>com.onestep.ai (DB 없음, HTTP+Caffeine 캐시)"]
  GMS["SSAFY GMS OpenAI API<br/>gpt-4.1 · gpt-6-luna · whisper-1 (TTS 폴백)"]
  TC["Typecast TTS (기본)<br/>ssfm-v30 (NPC/5감정 프리셋)"]

  FE -- "표정·눈맞춤 수치 + 녹음 오디오(WebM)" --> BE
  BE -- "JSON / Multipart HTTP (/api/ai/...)" --> AI
  AI -- "LangChain4j 1.25.0 GA / RestClient" --> GMS
  AI -- "RestClient" --> TC
  AI -- "대사·코칭 MP3·판정·리포트 JSON" --> BE
  BE -- "응답·음성 전달 (볼륨 <=50% NF1307)" --> FE
```

- **옵션 A 채택 이유**: MySQL 연결·트랜잭션과 AI 추론 서버를 분리해 BE 스키마 충돌 `0건`을 유지하고, AI 서버 단독 기동·테스트(`9~10s` 내 전체 검증)가 가능합니다.
- **권장 BE 타임아웃**:
  - 일반/실시간 AI 호출 (`/topics/summarize`, `/safety/check`, `/dialogue/**`, `/video-letter/**`): **12~15초** (AI 내부 10초 제한보다 여유 확보)
  - 비동기 성장 리포트 (`/reports/generate`): BE `@Async` 스레드에서 **70초** (AI 내부 `AI_REPORT_TIMEOUT_SECONDS=60` 대응)

### 1.2 AI 저장소 폴더 구조
```text
oneSetp/
├── docs/ai/
│   ├── AI_FUNCTIONAL_SPEC.md          # [최종 산출물] 기능명세서 및 BE/FE 병합 가이드
│   ├── AI_DEV_SPEC_LOG.md             # 단계별 의사결정·벤치마크·임의 확장 레지스트리 누적 로그
│   └── learning-content-spec.md       # 학습 수준별 문장 기준·Fallback JSON·RAG 설계서
├── src/main/java/com/onestep/ai/
│   ├── config/                        # GmsAiProperties, GmsAiConfig (역할별 ChatModel 4종, RestClient, Async)
│   ├── common/model/                  # 공식 Enum 10종 + ChildLevelTimings + KoreanParticles
│   ├── common/web/                    # GlobalApiExceptionHandler (400/413/500) + InternalApiKeyFilter
│   ├── common/guardrail/              # ChildSafeJsonOutputGuardrail (JSON·아동 금지어 검증)
│   ├── fallback/                      # FallbackContentLoader(캐싱), SessionDialogueDraft, DialogueTurn/Choice
│   ├── safety/                        # RuleBasedSafetyDetector, SafetyGuardService(Fail-Closed), SafetyInputGuardrail, SafetyController
│   ├── rag/                           # RagDocumentInput, DefaultRagCatalog(12건 [대화]+[가정]), LightweightRagSelector
│   ├── topic/                         # TopicRecommendationEngine, TopicPromptSummarizerService(SafetyInputGuardrail 연동), TopicController
│   ├── dialogue/                      # SessionDraftCache(60분 TTL), DialogueSessionService, DialogueController 등
│   ├── videoletter/                   # CoachingAudioCache, WhisperSttClient, TypecastTtsClient, OpenAiTtsClient(폴백), VideoLetterService 등
│   ├── report/                        # ClinicalMetricsAnalyzer, ReportPromptBuilder, GrowthReportService, ReportController 등
│   └── client/                        # AiResilientExecutor(10s/60s 타임아웃+1회 재시도+Fallback), AiHealthController
├── src/test/java/com/onestep/ai/      # 단위·HTTP·전주기 E2E (Java 120/120 PASS, 라이브 5 skipped)
└── mediapipe-client/                  # FE 전달용 @onestep/mediapipe-client (Node 22 테스트 18/18 PASS)
```

---

## 2. AI 기술 스택 · 모델 선정 · 아키텍처 설계 근거 (What & Why)

### 2.1 확정 모델 라우팅표 (SSAFY GMS · 팀 30,000 Credit 예산 기준)

| 기능 영역 | 환경변수 | 확정 모델 (비용) | 설정 | 선택 근거 (실측 데이터 기반) |
| :--- | :--- | :--- | :--- | :--- |
| **짧은 대화 4턴 Draft 생성** (`F1310`, `F1324`) | `AI_CHAT_MODEL` | **`gpt-4.1`** (`16cr`) | `jsonMode=true`, `10s` | 실측 벤치마크에서 추론형 `gpt-6.1-sol`은 모두 10초 초과(`10~20s` 타임아웃)했으나, `gpt-4.1` + 출력 다이어트 + System/User 분리 적용 시 **`2,355ms`~`3,401ms`**(`NF1303` 5초 이내)로 안정 통과 |
| **오답 리파인 · 주제 요약 · 안전 Tier-2** | `AI_FAST_MODEL` | **`gpt-6-luna`** (`1cr`) | `10s` | 고빈도 경량 작업에 1cr 초저비용 라우팅 (주제 요약 `3,779ms`, 오답 리파인 비동기 실행으로 동기 응답 **`1ms`**) |
| **영상편지 공감 발화 판정** (`F1326`) | `AI_EVAL_MODEL` | **`gpt-4.1`** (`16cr`) | `jsonMode=true`, `10s` | 초압축 2필드 JSON 기준 평균 **`1.74s`**(`gpt-4o-mini` 2.29s, `gpt-6-luna` 2.59s보다 빠르고 정확). 단, 75% 수준의 명확한 공감 표현은 `Tier-1` `0ms` 규칙으로 우선 처리해 크레딧 절약 |
| **AI 성장 리포트 생성** (`F1314`) | `AI_REPORT_MODEL` | **`gpt-4.1`** (`16cr`) | `jsonMode=true`, `60s` | 3모델 실측 비교(`gpt-4.1` 17.6s vs `gpt-6-astra` 41.3s/100cr) 후 팀 30,000 Credit 예산 효율·속도 2.3배 단축을 위해 `gpt-4.1`(`16cr`)으로 최종 확정 |
| **영상편지 음성 인식(STT)** (`F1325`) | `AI_STT_MODEL` | **`whisper-1`** (`5cr`) | `RestClient`, `10s`, `temperature=0`, `verbose_json` | 아동의 짧고 불명확한 한국어 발화 지원. 디스크 미저장 메모리 전송(`NF1305`) + 무음/유튜브 환각/부분 프롬프트 에코 필터링, 외부 API 실패(`503`)와 `NO_RESPONSE` 분리 |
| **영상편지 친절 음성 코칭(TTS)** | `TYPECAST_MODEL` / `AI_TTS_MODEL` | **`typecast:ssfm-v30`** (기본) / **`gpt-4o-mini-tts`** (폴백, `20cr`) | NPC/5감정 보이스 + 인사/축하 캐시 + 힌트 지연 합성 | Typecast `ssfm-v30` 아동 보이스·5감정 프리셋 연동(미설정·장애 시 OpenAI 자동 폴백). 말하기 힌트는 2차 실패 시에만 지연 합성 |

### 2.2 핵심 AI 아키텍처 5대 설계 전략
1. **방안 D — Draft-First + 오답 이벤트 선제 백그라운드 리파인 (`F1310`)**:
   - *문제*: 순수 턴제 LLM 호출 시 매 턴 정답 클릭 후 `1.5~3초` 지연 및 중간 턴 타임아웃 단절 위험 발생; 단순 일괄 생성은 아동의 오답 맥락을 다음 턴에 반영 못 함.
   - *해결*: 세션 시작 시 `gpt-4.1`로 4턴 초안을 `SessionDraftCache`(TTL 60분)에 확정해 두고, 아동이 오답/`'잘 모르겠어'`를 눌러 힌트를 읽는 동안 백그라운드(`gpt-6-luna`)로 다음 턴 도입부만 리파인. 정답 후 칭찬 애니메이션(`comm_level`별 6.0s/4.5s/3.5s)이 끝나면 **추가 대기 `0ms`**, 중간 단절 **`0%`**로 다음 턴에 진입하며, BE는 실제 노출 턴만 `chat_turns`에 저장.
2. **경량 메타데이터·규칙 기반 RAG (`LightweightRagSelector`, `F1310`/`F1314`)**:
   - 팀 유즈케이스·ERD v5(`rag_documents`) 명세에 맞춰 외부 Vector DB 없이 **`1순위: 장소+목표기술(100점) > 2순위: 공통+목표기술(70점) > 3순위: 동일 장소/감정 보충(40+35점)`** 규칙으로 상위 2~3건을 `0ms`·`0cr`로 선별 주입 (BE 미전달 시 내장 `DefaultRagCatalog` 12건 자동 사용).
3. **2계층 위험 발화 사전 차단 (`SafetyGuardService` + `SafetyInputGuardrail`, `F1330`)**:
   - `RuleBasedSafetyDetector`가 공백 제거 정규화 + 구문 패턴(자해·폭력·불안 30유형)을 `0ms` 차단하면서 일상 갈등 표현("새치기해서 화나", "모래성 무너져서 슬퍼")은 오탐 `0건`으로 통과. 애매한 soft-cue만 `gpt-6-luna` 보조 분류(`5초` 제한).
4. **아동 조작 최소화 핸즈프리 영상편지 + 피크-윈도우 + `0ms` 캐시 코칭 (`F1325~F1329`)**:
   - `SCR-SES-002`는 아동이 수락/거절 버튼을 누르기 전까지 화면을 고정하고, 대기 동안 `preloadFaceLandmarker()` + `POST /prepare`로 NPC 인사·힌트·축하 TTS를 사전 준비.
   - `SCR-SES-003`에서는 말하기 버튼 없이 **연속 핸즈프리 VAD**(`continuous: true`, `isNpcSpeaking` 중 에코 차단 일시정지 + `comm_level`별 침묵 `4.5s/3.5s/3.0s` 종료), **5감정 게인 보정 + 안경 `SURPRISED` 보정**, **발화 전 2.0초 버퍼 피크-윈도우**(침묵 꼬리 제외, `>=350ms` 또는 `>=25% & peak >= 0.50`)로 말할 때도 자연스러운 표정을 인정.
5. **한국 아동발달센터 SOAP 기반 성장 리포트 (`GrowthReportService`, `F1314`)**:
   - Java `ClinicalMetricsAnalyzer`가 AI 서버 내부에서 1차 정답률(`'잘 모르겠어'` 분리), `NO_FACE`/`NO_RESPONSE`(`null` 유지), 촉구 수준 5단계, 수용-표현 격차, 반응 잠복기·눈맞춤 추이를 `0ms` 사전 산출해 LLM 수치 왜곡(환각)을 차단.
   - `gpt-4.1`이 강점 우선(Strengths-First)·비낙인 원칙으로 **개요·강점 / 수용·사회인지 / 표현·비언어 / 상담사 임상 소견 / 안전 관찰 / 차기 방향 / RAG 기반 비중복 가정 미션 2종**을 생성해 `guardian_reports.summary` · `home_mission` · `detail(JSON)`에 저장 가능하게 반환 *(외부 `metrics` 필드는 미반환, 차트는 BE 7~9번 SQL 집계)*.

---

## 3. 요구사항(F/NF) ↔ 구현 및 검증 매핑표

| 요구사항 ID | 기능명 | AI 구현 모듈 | 현재 검증 상태 | 비고 |
| :--- | :--- | :--- | :--- | :--- |
| `F1301` | 연습 주제 등록 프롬프트 요약 | `TopicPromptSummarizerService`, `POST /api/ai/topics/summarize` | **자동 검증 PASS** | `TopicControllerTest`, 라이브 E2E(`3,779ms`) PASS |
| `F1310` | 짧은 대화 생성·진행 (고정 4턴·1~3단계·힌트) | `DialogueSessionService`, `DialogueDraftValidator`, `FallbackContentLoader`, `ChildLevelTimings`, `SessionDraftCache` | **자동·실서버 검증 PASS** | `generateTopic=true` 동시 생성·직전 감정/기술 제외·선택지 셔플·1턴 상황 단서 포함(`Java 120/120` PASS) |
| `F1314` | AI 성장 리포트 생성 (비동기·재생성·가정미션) | `ClinicalMetricsAnalyzer`, `GrowthReportService`, `ReportController` | **자동·실서버 검증 PASS** | 단위/HTTP/`gpt-4.1` 라이브(`7.9s`~`17.6s`, `detail` JSON 8영역 + 가정 미션 2건) PASS |
| `F1324` | AI 연습 콘텐츠 생성 (JSON 검증·1회 재시도·Fallback) | `DialogueDraftValidator`, `AiResilientExecutor`, `FallbackContentLoader` | **자동 검증 PASS** | `DialogueDraftValidatorTest`, `FallbackContentLoaderTest`, `AiResilientExecutorTest` PASS |
| `F1325~F1326` | 영상편지 표정+말 통합 판정·음성 코칭·모범답안 | `VideoLetterService`, `CoachingAudioCache`, `WhisperSttClient`, `TypecastTtsClient`, `OpenAiTtsClient` | **자동·실서버 검증 PASS** | 1차 비스포일러 / 2차 모범답안·환각 필터·성공 문구 중복 제거·예외 안내 음성 포함 PASS |
| `F1327~F1328` | 5감정 표정 인식·홍채 눈맞춤 비율(0~100%) | `mediapipe-client` (`emotionClassifier.js`, `eyeContactTracker.js`) | **알고리즘/단위 PASS** | Node **18/18 PASS** *(FE 최신 복사 및 실웹캠 5감정 × 20장 정확도 측정 필요)* |
| `F1329` | 영상편지 예외 처리 (`NO_FACE`, `NO_RESPONSE`) | `eyeContactTracker.js`, `voiceActivityDetector.js`, `VideoLetterService` | **자동 검증 PASS** | `null` 규약 및 `NO_RESPONSE` 오답 미산입 + 모범 답안·격려 안내 음성 반환 PASS |
| `F1330` | 위험 발화 사전 차단·안정화 문구·알림 신호 | `SafetyGuardService`, `SafetyInputGuardrail`, `SafetyController` | **자동 검증 PASS** | `SafetyDataset30Test`(위험 30/30, 오탐 0/15), 어미 변형 보강, `SafetyInputGuardrailTest` PASS |
| `NF1303` | 대화 응답성 5초 이내 | `DialogueLatencyBenchmarkTest`, `DialogueLiveQualityTest` | **실서버 PASS** | `gpt-4.1` 압축 2.35s / 라이브 E2E Draft `3.4~4.3s` / `next-turn` `0ms` |
| `NF1305` | 영상·아동 개인정보 미전송 | `mediapipe-client/`, `WhisperSttClient` (인메모리), `ChildProfileContext` | **코드 검증 PASS** | *(FE 결합 후 Chrome DevTools Network 캡처 최종 확인 必)* |
| `NF1306`, `NF1308` | 아동 응답 안전성 및 10초 타임아웃 Fallback | `ChildSafeJsonOutputGuardrail`, `AiResilientExecutor`, `playground/bakery-default.json` | **자동 검증 PASS** | Java **120/120 PASS** (라이브 5 skipped), Node **18/18 PASS** |

---

## 4. AI 서버 REST API 15종 전체 명세 (`http://localhost:8081/api/ai`)

| No | 메서드 & 경로 | 호출 시점 / 주체 | 주요 요청 필드 | 주요 응답 필드 및 Fallback/주의사항 |
| :---: | :--- | :--- | :--- | :--- |
| 1 | `GET /api/ai/health` | 서버 기동·헬스체크 | 없음 | `status("UP")`, `models` 6종, `timeoutSeconds(10)`, `reportTimeoutSeconds(60)`, `apiKeyConfigured` (키 원문 미노출) |
| 2 | `POST /api/ai/health/prompt-test` | 연동·Fallback 동작 확인 | `{placeCode}` *(고정 1줄 헬스 프롬프트만 실행)* | `fallback`, `attempts`, `elapsedMs`, `fallbackReason`, `payload` |
| 3 | `POST /api/ai/safety/check` | 자유 발화·STT AI 본 처리 전 (`F1330`) | `{source(SHORT_CHAT\|VIDEO_LETTER), text}` | `blocked`, `category(SELF_HARM\|VIOLENCE\|ANXIETY)`, `stabilizingMessage`, `shouldCreateAlert`, `detectionTier`, `matchedRule` — `blocked=true` 시 BE가 `guardian_alerts` INSERT |
| 4 | `POST /api/ai/topics/summarize` | 보호자 커스텀 주제 등록 (`F1301`, 선택) | `{placeCode, rawGuardianPrompt, preferredEmotion}` | `title`, `npcEmotion`, `situation`, `targetSkill`, `difficulty`, `blocked`, `stabilizingMessage`, `fallback` |
| 5 | `POST /api/ai/dialogue/sessions/draft` | 짧은 대화 시작 (`CHAT` 진입) | `{sessionId, placeCode, npcName, npcPersonality, generateTopic, recentTopics, topic\|candidateTopics, childProfile(emotionStats+weather 포함), ragDocuments, dbDefaultContentJson}` | `selectedTopicId`, `topicTitle`, `topicSituation`, `topicEmotion`, `targetSkill`, **`firstTurn`**, `episodeSummary`, `recommendedTimings`, `isFallback`, `ragDocsUsed` — 직전 감정·기술 연속 제외, BE는 1턴만 INSERT |
| 6 | `POST /api/ai/dialogue/sessions/{id}/refine` | 오답 또는 `'잘 모르겠어'` 선택 | `{currentTurnNo, selectedChoiceIndex, selectedChoiceText, isUnknown, attemptNo, freeText, placeCode, responseLatencyMs}` | `isBlocked`, `alertCategory`, `stabilizingMessage`, `npcReaction`(`'잘 모르겠어'` 1차부터 힌트, 일반 오답 1차 선택지 반응/2차+ 힌트), `highlightCorrectChoice`, `refineTriggered` — BE는 `'잘 모르겠어'` 시 `chat_answers.is_correct=NULL` 권장 |
| 7 | `POST /api/ai/dialogue/sessions/{id}/next-turn` | 1~3턴 정답 선택 | `{currentTurnNo, selectedChoiceIndex, selectedChoiceText, placeCode, responseLatencyMs}` | `praiseReaction`, **`nextTurn`**, `refinedApplied`, `isFallback`, `recommendedTransitionDelayMs` (`6000/4500/3500`) — `isFallback=true` 시 `learning_sessions.is_fallback=true` 보정 |
| 8 | `DELETE /api/ai/dialogue/sessions/{id}/draft` | 4턴 `QUIT` 즉시 또는 영상편지 `DONE` 후 | Path `sessionId` | `204 No Content` (**`VIDEO_LETTER` 진입 시 먼저 지우지 말 것** — `prepare`가 3턴 모범 발화를 재사용함) |
| 9 | `POST /api/ai/video-letter/sessions/{id}/prepare` | `SCR-SES-002` 전환 예고 진입 시 | `{placeCode, npcName, childNickname, commLevel, targetEmotion, topicTitle, topicSituation, targetSkill, modelAnswerSpeech}` *(모두 선택)* | `greetingText`, `greetingAudioBase64`(`0ms`), `speechHintText`, `successText`, `timings`(`ChildLevelTimings`), `preparedFromDialogueCache` |
| 10 | `GET /api/ai/video-letter/coaching-pack` | 앱/세션 시작 1회 전역 코칭 선로딩 | 선택 `?npcName=` (보이스 라우팅) | 전역 표정 보정 6종 + 칭찬 브릿지 2종 (`8개` `FeedbackAudioClip` Base64 MP3) |
| 11 | `POST /api/ai/video-letter/evaluate` | 영상편지 판정 (JSON + 텍스트/Base64) | `{sessionId, attemptNo, isGuided, targetEmotion, detectedEmotion, confidence, peakConfidence, targetMatchRatio, eyeContactRatio, isExpressionOk, expressionCue, exceptionType, speechText\|audioBase64, speechStartLatencyMs, speechDurationMs, targetMatchedDurationMs, facePresenceRatio, lowVolumeDetected, emotionScores}` | `isExpressionOk`/`isSpeechOk`(예외 시 `null`), `isSuccess`, `failureReason`, `isBlocked`, `npcReaction`(성공 시 `prepare.successText`와 비중복), `feedbackAudios[]`(예외 안내 음성 포함, 1차 `SPEECH_RETRY_NUDGE`, 2차+ `SCENARIO_SPEECH_HINT`), `playEndingAnimation`, `showModelAnswer`, `modelAnswerExpressionGuide`, `modelAnswerSpeech`, `totalWrongCount`, `attemptLogs[]` |
| 12 | `POST /api/ai/video-letter/evaluate-audio` | 영상편지 판정 (`multipart/form-data`) | Part `metadata`(위 JSON), Part `audio`(WebM/WAV 등) | 위와 동일 (`whisper-1` `temperature=0`·`verbose_json` 무음/환각/부분 에코 필터링, 외부 실패 `503` vs `NO_RESPONSE` 분리) |
| 13 | `GET /api/ai/video-letter/sessions/{id}/summary` | 세션 종료·리포트 전 오답 이력 확인 | Path `sessionId` | `totalWrongCount`, `expressionWrongCount`, `speechWrongCount`, `attemptLogs[]` |
| 14 | `DELETE /api/ai/video-letter/sessions/{id}/cache` | 리포트 생성 완료 후 캐시 정리 | Path `sessionId` | `204 No Content` (`CoachingAudioCache` + `VideoLetterSessionTracker` 정리) |
| 15 | `POST /api/ai/reports/generate` | 세션 `DONE` 시 BE `@Async` 호출 (`F1314`) | `{sessionId, sessionStatus, placeCode, npcName, topicId, topicTitle, topicSituation, targetEmotion, targetSkill, closingChoice, isFallback, durationSeconds, childProfile, chatTurns, videoLetterAttempts, safetyAlerts, previousBaseline, ragDocuments}` | `status(DONE\|FAILED)`, `summary`, `homeMission`, `detail`(JSON 6영역+미션2+차기계획), `updatedLearningProfile`(8필드), `ragDocsUsed`, `ragSources`, `isFallback`, `retryRecommended` |

---

## 5. 브라우저 AI (`mediapipe-client/`) 및 FE 화면 연동 가이드

- **패키지 위치**: `mediapipe-client/` (FE `src/ai/` 또는 `src/mediapipe/client/`로 복사, `@mediapipe/tasks-vision ^0.10.18` 필요)
- **화면별 연동 요약**:
  - **`SCR-SES-001` (짧은 대화)**: `nextTurn`을 미리 받아 두므로 정답 시 `recommendedTransitionDelayMs`(L1 `6.0s` / L2 `4.5s` / L3 `3.5s`) 동안 칭찬 애니메이션 재생 후 `0ms` 대기 전환. 선택 클릭까지 걸린 `responseLatencyMs`를 `/refine`·`/next-turn`에 함께 전송 권장.
  - **`SCR-SES-002` (전환 예고)**: **아동이 수락/거절 버튼을 누르기 전까지 화면 고정 (자동 전환 미적용)**. 대기 중 `preloadFaceLandmarker()` + BE `POST /prepare` + `GET /coaching-pack?npcName=` 호출.
  - **`SCR-SES-003` (영상편지)**: 진입 즉시 `greetingAudioBase64` 자동 재생 후 `startHandsFreeSession({ continuous: true })` 실행. NPC 음성 재생 중 VAD 자동 정지, 발화 후 침묵 종료 시 `onAutoSpeechEnded({ metrics, audioBlob, audioFilename })`로 `/evaluate-audio` 호출 → `feedbackAudios[]`를 `playFeedbackAudioSequence(clips, 0.45)`(볼륨 **50% 이하 강제**, `NF1307`)로 재생. `attemptNo`는 무응답·미인식 포함 순번(`INT`)이므로 종료 여부는 BE 응답 **`finished`**로만 판정.
  - **`SCR-GRD-001` (보호자 대시보드)**: `guardian_reports.status`(`GENERATING`/`DONE`/`FAILED`)에 따라 로딩·완료 보고서·다시 생성 버튼 표시.
- **아동 수준별 통일 타이밍 (`ChildLevelTimings` ↔ `getLevelTimings`)**:

| `comm_level` | 대화 칭찬 전환 | VAD 침묵 종료 | 무응답 예외(`NO_RESPONSE`) | 발화 직전 표정 버퍼 | 최소 발화 인정 |
| :---: | :---: | :---: | :---: | :---: | :---: |
| `1` (단어·그림) | `6,000ms` | `4,500ms` | `15,000ms` | `2,000ms` | `200ms` |
| `2` (짧은 문장) | `4,500ms` | `3,500ms` | `12,000ms` | `2,000ms` | `200ms` |
| `3` (대화·설명) | `3,500ms` | `3,000ms` | `10,000ms` | `2,000ms` | `200ms` |

---

## 6. DB(Flyway V1~V10) 정합성 및 BE·FE 병합 시 확인 체크리스트

- **BE 스키마 반영 현황 (13개 테이블)**: `child_learning_profiles` 반영 완료, `V6` `members.account_type` 삭제, `V8` `chat_answers.response_latency_ms` 추가, `V9` `learning_sessions` 주제 스냅샷(`place_id`, `topic_title`, `topic_situation`, `npc_emotion`, `target_skill`) 추가 및 `topic_id` NULL 허용, `V10` `video_letter_attempts.attempt_no` `INT` 확장.
- **BE·FE 병합 합의/후속 확인 항목 요약** (전체 이력은 [AI_DEV_SPEC_LOG.md](./AI_DEV_SPEC_LOG.md) 참조):
  1. BE가 FE로 턴을 내려줄 때 `chat_turns.choices[].isCorrect` 정답 스포일러 필드를 제거해 응답할 것.
  2. `chat_answers`의 `'잘 모르겠어'`(`is_unknown=true`)는 `is_correct=NULL`로 저장하거나 SQL 정답률 집계 시 `WHERE is_unknown = false`로 분리할 것.
  3. `video_letter_attempts`의 `NO_FACE`/`NO_RESPONSE` 예외 시 `is_expression_ok`/`is_speech_ok`에 AI 응답의 `null`을 그대로 저장할 것.
  4. `4턴 → VIDEO_LETTER` 시 `DELETE .../draft`를 먼저 부르지 말고, 영상편지 종료(`DONE`) 후 `DELETE .../video-letter/sessions/{id}/cache`와 함께 정리할 것.
  5. FE `SCR-SES-003`의 NPC 화면 위치(`npcSide`: `LEFT` / `RIGHT` / `TOP` / `BOTTOM` / `CENTER`)와 `npcs.model_key` 값을 확정 시 맞출 것.

---

## 7. 환경변수 · 실행 · 최종 검수 결과

### 7.1 환경변수 (`.env.example` / `application.yml` 1:1 일치, 키 원문 Git 미커밋)
`AI_SERVER_PORT`(`8081`), `AI_SERVER_ADDRESS`(`127.0.0.1`), `AI_INTERNAL_API_KEY`(선택, `X-AI-INTERNAL-KEY`), `GMS_API_KEY`, `GMS_OPENAI_BASE_URL`(`https://gms.ssafy.io/gmsapi/api.openai.com/v1`), `AI_CHAT_MODEL`(`gpt-4.1`), `AI_FAST_MODEL`(`gpt-6-luna`), `AI_EVAL_MODEL`(`gpt-4.1`), `AI_REPORT_MODEL`(`gpt-4.1`), `AI_STT_MODEL`(`whisper-1`), `AI_TTS_MODEL`(`gpt-4o-mini-tts`, Typecast 폴백), `AI_TIMEOUT_SECONDS`(`10`), `AI_REPORT_TIMEOUT_SECONDS`(`60`), `AI_MOCK_ENABLED`(`false`), `AI_LOG_REQUESTS`(`false`), `TYPECAST_API_KEY`, `TYPECAST_BASE_URL`(`https://api.typecast.ai`), `TYPECAST_MODEL`(`ssfm-v30`), `TYPECAST_LANGUAGE`(`kor`), `TYPECAST_VOICE_DEFAULT`, `TYPECAST_VOICE_MINSU`, `TYPECAST_VOICE_JIYU`, `TYPECAST_VOLUME`(`100`), `TYPECAST_AUDIO_PITCH`(`0`), `TYPECAST_AUDIO_TEMPO`(`0.95`), `TYPECAST_TIMEOUT_SECONDS`(`6`).

### 7.2 테스트 실행 및 최종 통과 결과 (2026-12-21 기준)
```bash
# 1. AI 서버 전체 단위·HTTP·전주기 E2E 테스트 (120/120 PASS, 라이브 5 skipped, 0 failures)
./gradlew test --no-daemon --rerun-tasks

# 2. 브라우저 MediaPipe·VAD·피크-윈도우 모듈 테스트 (18/18 PASS, 0 failures)
cd mediapipe-client && node --test tests/videoLetterAi.test.js

# 3. 실서버(SSAFY GMS) 라이브·벤치마크 5종 (옵트인 실행)
./gradlew test --no-daemon -DrunLiveTests=true --tests "*GmsLiveSmokeTest*" --tests "*DialogueLiveQualityTest*"
```
- **자동화 검수 완료**: Java **120/120 PASS** (`build/test-results/test` 29 스위트, 총 125건 중 라이브 5 skipped, 0 failures) + Node **18/18 PASS** + 라이브 확인(`draft` 2연속 `isFallback=false`, `coaching-pack` 8종, `prepare`/`evaluate` 성공·실패 분기, `reports/generate` `gpt-4.1` `DONE`).
- **FE 병합 후 현장 검수 2건**: ① `NF1304` 실제 웹캠 환경(최신 `mediapipe-client` 재복사 후) 5감정 × 20장 표본 정확도 `>= 70%` 확인, ② `NF1305` Chrome DevTools Network 탭에서 카메라 원본 영상 미전송 캡처 확인.
