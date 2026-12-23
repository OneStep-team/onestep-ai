# 한걸음(OneStep) AI 파트 개발·의사결정·명세 누적 기록 (`AI_DEV_SPEC_LOG`)

> 최종 업데이트: 2026-12-17  
> 상태: 0~8단계 완료 + `ponytail-audit` 3차례·BE/FE 실연동 검수·Typecast/연속 통화/실시간 주제 생성·5감정 보정 완료 ([AI_FUNCTIONAL_SPEC.md](AI_FUNCTIONAL_SPEC.md) · [AI_API_SPEC.md](../share/for-be/AI_API_SPEC.md), `Java 120/120` & `Node 18/18` PASS — 최신 `mediapipe-client` FE 재복사 및 현장 웹캠/Network 최종 확인 대기)

---

## 1. 문서 개요 및 운영 규칙

- **프로젝트명**: 한걸음 (OneStep) — 자폐·발달장애 아동이 3D 마을에서 친구(NPC)와 대화하고 표정·눈맞춤을 연습하는 사회 적응 학습 웹 서비스
- **담당 파트**: AI 구현 파트 (BE · FE · AI 병렬 개발 후 통합 병합)
- **기준 문서**:
  - 요구사항 정의서 v0.8 (2026-12-14)
  - WBS v0.2 (2026-12-14)
  - ERD v5 (2026-12-15 반영 완료, 팀 확인 전 초안)
  - 유즈케이스 다이어그램 (2026-12-15 반영 완료 — 6절 AI 기술 매핑 및 `F1314` RAG 포함)
  - REST API 명세서 *(AI 내부 API 명세 작성 완료: [AI_API_SPEC.md](file:///Users/ryuheebaek/projects/oneSetp/docs/share/for-be/AI_API_SPEC.md) — 팀 최종 병합 시 동기화)*

### 운영 규칙
1. **사전 승인 원칙**: 모든 단계(문서 설계, 코드 작성, 설정 변경, 테스트)는 실행 전에 작업 내용을 설명하고 사용자의 허락을 받은 뒤 진행한다.
2. **실시간 누적 기록**: 매 단계에서 어느 부분에 무엇을 어떻게 썼고, 대안 대비 왜 그 방식을 선택했는지 본 문서에 즉시 누적 기록한다.
3. **식별자·임의 정의 일치 원칙**:
   - 명세서(요구사항 정의서·WBS·ERD·API 명세)에 존재하는 테이블명, 컬럼명, 상태 코드, 변수명은 100% 동일하게 사용한다.
   - 명세서에 명시되지 않아 AI 파트에서 임의로 생성·명명한 모든 항목(테이블, 컬럼, 변수, DTO, Enum, API, 환경변수, 상수, 파일)은 반드시 **섹션 6. 임의 생성·확장 항목 레지스트리**에 이름·타입·정의 위치·사용처·기능·생성 이유·병합 시 확인 사항을 상세히 기록한다.
4. **최종 산출물 전환**: 모든 AI 기능 구현 및 테스트 체크리스트 통과가 확인되면, 본 문서의 내용을 토대로 팀원 공유·발표 설명용 최종 기능명세서(`docs/ai/AI_FUNCTIONAL_SPEC.md`)를 작성한다.

---

## 2. 프로젝트 폴더 구조 및 독립 AI 서버(`:8081`) 연동 전략

팀 저장소가 **FE · BE · AI 3개 레포**로 분리되었으며, AI 파트는 **옵션 A (DB 없는 순수 독립 Spring Boot AI 서버, 포트 `:8081`, 내부 API `/api/ai/...`)**로 구축합니다.

```text
oneSetp/ (AI 레포 루트 — Java 21 · Spring Boot 4.1.3 · Gradle 9.9.4)
├── .gitignore / .env.example          # API 키(.env) Git 미커밋 원칙
├── build.gradle / settings.gradle / gradlew
├── docs/
│   └── ai/
│       ├── AI_DEV_SPEC_LOG.md         # [누적 명세] 작업·의사결정·임의정의·BE/FE 연동 가이드
│       ├── learning-content-spec.md   # [2단계 산출물] 학습 수준·기본 주제·Fallback JSON·RAG 설계
│       └── AI_FUNCTIONAL_SPEC.md      # [최종 산출물] 전체 테스트 통과 후 작성할 AI 기능명세서
├── src/main/
│   ├── java/com/onestep/ai/
│   │   ├── OneStepAiApplication.java
│   │   ├── config/                    # GmsAiProperties, GmsAiConfig (역할별 ChatModel, RestClient, Async)
│   │   ├── common/
│   │   │   ├── model/                 # ERD v5 공식 Enum 10종(SessionStatus·ReportStatus 포함) + ChildLevelTimings
│   │   │   └── guardrail/             # ChildSafeJsonOutputGuardrail (JSON/금지어 검증 + reprompt)
│   │   ├── fallback/                  # SessionDialogueDraft, FallbackContentLoader
│   │   ├── safety/                    # RuleBasedSafetyDetector, SafetyGuardService, SafetyInputGuardrail, SafetyController
│   │   ├── rag/                       # RagDocumentInput, DefaultRagCatalog, LightweightRagSelector
│   │   ├── topic/                     # TopicCandidate, ChildProfileContext, TopicRecommendationEngine, TopicPromptSummarizerService, TopicController
│   │   ├── dialogue/                  # SessionDraftCache(TTL 60분), DialoguePromptBuilder, DialogueDraftValidator, DialogueSessionService, DialogueController
│   │   ├── videoletter/               # CoachingAudioCache(0ms 음성 캐시), WhisperSttClient, TypecastTtsClient, VideoLetterService, VideoLetterSessionTracker, VideoLetterController
│   │   ├── report/                    # ClinicalMetricsAnalyzer, ReportPromptBuilder, ReportResponseParser, ReportMarkdownFormatter, GrowthReportService, ReportController
│   │   └── client/                    # AiResilientExecutor (10초/60초 타임아웃+재시도+Fallback), AiHealthController
│   └── resources/
│       ├── application.yml            # :8081, optional:file:.env[.properties], ai.gms.*
│       └── ai/fallback/               # playground-default.json, bakery-default.json
├── src/test/java/com/onestep/ai/      # 단위·HTTP·E2E 22종(95건 PASS) + GMS 옵트인 라이브 테스트 5종
└── mediapipe-client/                  # 브라우저 MediaPipe 5감정·홍채 눈맞춤·핸즈프리 VAD·피크-윈도우·임상 지표 모듈 (Node 7/7 PASS, FE 전달용)
```

### BE·FE 연동 원칙 (옵션 A: DB 없는 순수 AI 서버)
- **BE (`:8080`) ↔ AI (`:8081`) HTTP 연동**:
  - MySQL DB 조회·저장은 **BE가 100% 전담**합니다. BE가 필요한 데이터(프로필·주제·RAG·집계 통계 등)를 요청 JSON으로 전달하면, AI 서버(`/api/ai/...`)는 AI 추론·가드레일·STT·방안 D 캐시 처리 후 결과 JSON만 반환합니다.
  - 성장 리포트(`F1314`)는 BE가 `guardian_reports`에 `GENERATING` INSERT 후 비동기(`@Async`) 스레드에서 `POST :8081/api/ai/reports/generate`를 호출하고, 반환된 `summary`·`homeMission`·`detail(JSON)`을 BE가 `DONE`/`FAILED`로 `UPDATE`합니다.
  - BE → AI HTTP 호출 타임아웃은 AI 내부 10초 제한보다 여유 있는 **12~15초**를 권장합니다.
- **FE ↔ AI (`mediapipe-client/`) 병합**:
  - 브라우저 MediaPipe 표정 인식·눈맞춤 측정 모듈은 `mediapipe-client/`에 Vue Composable 형태로 독립 작성해 FE 레포의 `src/ai/`로 전달합니다.

---

## 3. WBS AI 파트 진행 현황 대시보드

| 단계 | WBS | 작업명 | 관련 요구사항 | 상태 | 테스트 통과 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 0단계 | 준비 | 누적 명세 파일 생성 및 기준 문서 정렬 | 공통 | 완료 | - |
| 1단계 | 1.4 | AI 기술 선택 확정 (LLM·라이브러리·LangGraph4j·대화 생성 방식·STT·MediaPipe) | F1310, F1314, F1324, F1325 | **완료** (SSAFY GMS OpenAI + LangChain4j 1.x + 방안 D + whisper-1 + MediaPipe) | - |
| 2단계 | 2.7 | 학습 콘텐츠 작성 (기본 연습 주제·장소별 기본 콘텐츠 4턴·`rag_documents`) | F1310, F1322, NF1304, NF1308 | **완료** (`docs/ai/learning-content-spec.md`) | - |
| 3단계 | 3.5 | AI 호출 기반 (라이브러리·키 관리·10초 타임아웃·JSON 검증·재시도·Fallback) | NF1303, NF1306, NF1308 | **완료** (Spring Boot 4.1.3 + LangChain4j 1.25.0 + `:8081`) | PASS (단위 13/13 + GMS 라이브 1/1) |
| 4단계 | 4.6.1 | 위험 발화 감지·안정화 응답 (AI 전처리, 테스트 30건 100%) | F1330, NF1306 | **완료** (Tier-1 규칙 + Tier-2 soft-cue LLM + `SafetyInputGuardrail` + `POST /api/ai/safety/check`) | PASS (위험 30/30, 오탐 0/15, 가드레일 2/2, HTTP 2/2) |
| 5단계 | 4.4.3, 4.4.2, 4.4.7 | 경량 RAG + 짧은 대화 생성 (고정 4턴·의사소통 1~3단계·힌트) | F1310, F1324, NF1304, NF1306 | **완료** (경량 RAG + 3중 스케줄러 + 주제 요약 + 방안 D + `gpt-4.1` 1+3번 최적화 + `ChildLevelTimings` 6.0/4.5/3.5초·60분 TTL 반영) | PASS (단위·HTTP 82/82 포함, 라이브 E2E 3,401ms `fallback=false`) |
| 6단계 | 4.5.1, 4.5.2, 4.5.4, 4.5.5 | 영상편지 AI (5감정 표정 인식·눈맞춤·STT·공감 발화 판정 및 반응) | F1325~F1328, NF1304, NF1305 | **완료** (`videoletter/*` 15파일 + `mediapipe-client` 8파일 + 핸즈프리 VAD + 피크-윈도우 + `0ms` 음성 캐시 + `gpt-4.1` 확정) | PASS (Java 82/82, Node 6/6, 라이브 `gpt-4.1` 평균 1.74s) |
| 7단계 | 4.7.1 | AI 성장 리포트 생성 (세션 종료 후 비동기, SQL 집계 + 분석 + 가정 미션) | F1314 | **완료** (`report/*` 11파일 — 한국 아동발달센터 SOAP·촉구·수용/표현 격차 리포트 + **`gpt-4.1`**(`16cr`, `60s`) 확정) | PASS (실서버 3모델 비교 후 `gpt-4.1` 전환, `detail` JSON 단일화) |
| 8단계 | 5.1, 5.2 | AI 통합 테스트·비기능 검증 및 최종 기능명세서 작성 | MVP AI 전체, NF1303~NF1308 | **완료** (`OneStepAiEndToEndIntegrationTest` + `mediapipe-client/README.md` + `AI_FUNCTIONAL_SPEC.md` + 3차례 `ponytail-audit` 반영) | PASS (Java 120/120, Node 18/18, 라이브 5종 옵트인) |

---

## 4. 공식 명세 기준 식별자 매핑표 (Spec Alignment)

### 4.1 ERD v5 공통 규칙 및 학습 설계 원칙
- **ERD v5 명명 규칙**:
  - 테이블명: 소문자 `snake_case`, 복수형 (총 12개)
  - PK: `단수형_id` `BIGINT AUTO_INCREMENT`
  - FK 컬럼명: 참조하는 PK 이름 그대로 (`member_id`, `child_id`, `npc_id`, `place_id`, `topic_id`, `session_id`, `turn_id`)
  - 삭제: `deleted_at` (`DATETIME NULL`)으로 논리 삭제
- **학습 설계 기준 (요구사항 정의서 v0.8)**:
  - 학습 세션 상태(`learning_sessions.status`): `CHAT` → `READY` → `CALL` → `DONE`
  - 5감정 코드: `HAPPY` (기쁨), `SAD` (슬픔), `ANGRY` (화남), `SURPRISED` (놀람), `NEUTRAL` (평온)
  - 의사소통 수준(`child_profiles.comm_level`): `1` (단어·그림 중심), `2` (짧은 문장 중심), `3` (대화·이유 설명 가능)
  - 장소(`places.code`) 및 NPC(`npcs.name`): `PLAYGROUND` (놀이터 / 민수), `BAKERY` (빵집 / 지유)
  - 짧은 대화 고정 4턴(`chat_turns.turn_no` / `turn_role`): `1: EMOTION`(감정 읽기) / `2: SITUATION`(상황 이해) / `3: REACTION`(반응 고르기) / `4: CLOSING`(마무리 — `VIDEO_LETTER` / `QUIT`)
  - 선택지 원칙: 2~3개 + 그림(이모지/아이콘) + `'잘 모르겠어'` 항상 포함(`is_unknown`, 오답 처리 안 함), 은유·농담·반어 금지, 한 번에 한 문장, 오답 시 `"틀렸다"` 금지 및 `hint`로 자연스러운 유도
  - 영상편지 판정 규칙: 목표 표정 = NPC 감정, 표정 + 공감 말 함께 판정, 1회 재시도 후 2차 실패(`attempt_no = 3`, `is_guided = true`) 시 모범 답안 따라 하기, 예외(`NO_FACE`, `NO_RESPONSE`) 기록

### 4.2 ERD v5 공식 테이블·컬럼·Enum 전체 기준표 (12개)

| No | 테이블명 | PK | AI 파트 핵심 컬럼 · 타입 · 제약 · Enum | 비고 |
| :--- | :--- | :--- | :--- | :--- |
| 1 | `members` | `member_id` | `email`(UQ,NN), `password`(NN), `name`(NN), `phone`(NULL), `pin`(NN), `pin_fail_count`(TINYINT,NN), `pin_locked_until`(DATETIME,NULL), `region_name`(NULL), `region_lat`/`region_lon`(DECIMAL(9,6),NULL), `provider`/`provider_id`(NULL), `role`(`ENUM('GUARDIAN','ADMIN')`,NN), `agreed_at`, `created_at`, `updated_at`, `deleted_at` | 보호자 계정 (날씨 API는 저장 안 함) |
| 2 | `child_profiles` | `child_id` | `member_id`(FK,NN), `nickname`(NN), `birth_date`(DATE,NN), `comm_level`(TINYINT,NN, 1~3), `interests`(VARCHAR(255),NULL), `created_at`, `updated_at`, `deleted_at` | **AI 입력**: `comm_level`, `interests`, `birth_date`(나이 계산) |
| 3 | `npcs` | `npc_id` | `name`(VARCHAR(50),NN), `personality`(TEXT,NN), `model_key`(VARCHAR(100),NN) | **AI 입력**: `personality` 프롬프트 주입 |
| 4 | `places` | `place_id` | `npc_id`(FK,NULL), `code`(VARCHAR(30),UQ,NN: `PLAYGROUND`, `BAKERY`), `name`(NN), `description`(NULL), `default_content`(JSON,NULL) | **AI Fallback**: `default_content` (저장 위치 결정 #7) |
| 5 | `practice_topics` | `topic_id` | `member_id`(FK,NULL=기본), `place_id`(FK,NN), `title`(NN), `npc_emotion`(`ENUM('HAPPY','SAD','ANGRY','SURPRISED','NEUTRAL')`,NN), `situation`(TEXT,NULL), `target_skill`(VARCHAR(100),NN), `difficulty`(TINYINT,NULL), `is_default`(BOOLEAN,NN), `created_at`, `updated_at`, `deleted_at` | 기존 초안의 `scenarios` 대체 공식 테이블명 |
| 6 | `learning_sessions` | `session_id` | `child_id`(FK,NN), `topic_id`(FK,NN), `status`(`ENUM('CHAT','READY','CALL','DONE')`,NN), `closing_choice`(`ENUM('VIDEO_LETTER','QUIT')`,NULL), `is_fallback`(BOOLEAN,NN), `started_at`(NN), `ended_at`(NULL) | **AI 기록**: `is_fallback` (방안 D 확정 — ERD 컬럼 추가 없음) |
| 7 | `chat_turns` | `turn_id` | `session_id`(FK,NN, `(session_id, turn_no)` UQ), `turn_no`(TINYINT,NN: 1~4), `turn_role`(`ENUM('EMOTION','SITUATION','REACTION','CLOSING')`,NN), `npc_line`(TEXT,NN), `choices`(JSON,NN), `hint`(TEXT,NULL), `created_at`(NN) | **AI 생성·저장**: 턴 1개 = 1행 (최대 4행) |
| 8 | `chat_answers` | `answer_id` | `turn_id`(FK,NN), `attempt_no`(TINYINT,NN), `answer_text`(VARCHAR(255),NN), `is_correct`(BOOLEAN,NULL: 4턴 NULL), `is_unknown`(BOOLEAN,NN), `is_blocked`(BOOLEAN,NN), `created_at`(NN) | **AI 참조·검사**: 이전 턴 오답/힌트 맥락, `is_blocked`(F1330) |
| 9 | `video_letter_attempts` | `attempt_id` | `session_id`(FK,NN), `attempt_no`(TINYINT,NN: 1~3), `is_guided`(BOOLEAN,NN), `target_emotion`(5감정,NN), `detected_emotion`(5감정,NULL), `confidence`(DECIMAL(4,3),NULL), `eye_contact_ratio`(DECIMAL(5,2),NULL: 0~100), `speech_text`(TEXT,NULL), `is_expression_ok`(BOOLEAN,NULL), `is_speech_ok`(BOOLEAN,NULL), `is_success`(BOOLEAN,NN), `exception_type`(`ENUM('NO_FACE','NO_RESPONSE')`,NULL), `is_blocked`(BOOLEAN,NN), `created_at`(NN) | **FE AI 산출**: `detected_emotion`, `confidence`, `eye_contact_ratio`, `speech_text`, `exception_type`<br>**BE AI 판정**: `is_speech_ok`, `is_success`, `is_blocked` |
| 10 | `guardian_reports` | `report_id` | `session_id`(FK,UQ,NN), `status`(`ENUM('GENERATING','DONE','FAILED')`,NN), `summary`(TEXT,NULL), `home_mission`(TEXT,NULL), `detail`(JSON,NULL), `created_at`, `updated_at` | **AI 비동기 생성**: `summary`, `home_mission`, `detail`(JSON) 저장 *(차트는 7~9번 SQL 집계)* |
| 11 | `guardian_alerts` | `alert_id` | `session_id`(FK,NN), `source`(`ENUM('SHORT_CHAT','VIDEO_LETTER')`,NN), `category`(`ENUM('SELF_HARM','VIOLENCE','ANXIETY')`,NN), `is_checked`(BOOLEAN,NN), `checked_at`(NULL), `created_at`(NN) | **AI 위험 발화 트리거**: F1330 감지 시 생성 → F1316 알림 |
| 12 | `rag_documents` | `doc_id` | `place_id`(FK,NULL=공통), `target_skill`(VARCHAR(100),NULL), `title`(VARCHAR(200),NN), `content`(TEXT,NN), `source`(VARCHAR(255),NULL), `created_at`(NN) | **AI 경량 RAG**: `place_id` + `target_skill`로 2~3건 필터링 (짧은 대화 `F1310` + 성장 리포트 가정 미션 `F1314` 양쪽 적용) |

#### 테이블 관계 요약 (ERD v5)
- `members` 1 : N `child_profiles` (`member_id`, MVP 1명)
- `members` 1 : 0..N `practice_topics` (`member_id`, NULL이면 기본 연습 주제)
- `npcs` 1 : 0..N `places` (`npc_id`)
- `places` 1 : N `practice_topics` (`place_id`) / `places` 1 : 0..N `rag_documents` (`place_id`)
- `child_profiles` 1 : N `learning_sessions` (`child_id`) / `practice_topics` 1 : N `learning_sessions` (`topic_id`)
- `learning_sessions` 1 : 0..4 `chat_turns` (`session_id`) / `chat_turns` 1 : N `chat_answers` (`turn_id`)
- `learning_sessions` 1 : 0..3 `video_letter_attempts` (`session_id`, `[종료]` 선택 시 0건)
- `learning_sessions` 1 : 0..1 `guardian_reports` (`session_id` UQ) / `learning_sessions` 1 : 0..N `guardian_alerts` (`session_id`)

### 4.2.1 AI 전용 반정규화 제안 테이블: `child_learning_profiles` (`child_profiles`와 `1:1`)

> **무충돌 · 하위 호환 원칙**: 기존 ERD v5 12개 테이블·FE 화면·BE 기존 파이프라인 변경 **0건**입니다. 회원가입(`F1305`) 시 빈 행을 미리 생성할 필요도 없으며(행이 없으면 "첫 만남 + 5감정 균등 랜덤" 동작), 첫 세션 `DONE` 시 AI 비동기 리포트 파이프라인 내부에서 `UPSERT`로 자동 생성·갱신합니다. 또한 **`ChildLearningProfilePort` 인터페이스**로 추상화하여, 팀에서 테이블 1개 추가가 어려울 경우 AI 핵심 로직 수정 0줄로 실시간 집계 어댑터(`LiveQueryAdapter`)로 전환할 수 있습니다.

| 컬럼 | 타입 | 제약 | 시나리오 생성·리포트 활용 용도 | 갱신 시점 |
| :--- | :--- | :--- | :--- | :--- |
| `child_id` | `BIGINT` | PK, FK → `child_profiles`, NN | 아동 1:1 식별자 (`WHERE child_id = ?` `<1ms` 조회) | 첫 세션 `DONE` 시 `UPSERT` |
| `completed_session_count` | `INT` | NN, DEFAULT `0` | 첫 만남(`0`) vs 친숙한 재회(`1+`) 인사 분기 | 세션 `DONE` 시 `+1` |
| `recent_topic_ids` | `JSON` | NULL | 최근 10세션 `topic_id` 배열 → 3중 편향 방지 쿨다운·빈도 감쇠 | 세션 `DONE` 시 갱신 (최대 10개) |
| `recent_episode_summaries` | `JSON` | NULL | 최근 5세션 1줄 에피소드 요약 → 대화 중복 방지 | 세션 `DONE` 시 갱신 (최대 5개) |
| `emotion_stats` | `JSON` | NULL | 5감정별 시도 수·성공률 → 약한 감정 가중치(`weaknessBoost`) | 세션 `DONE` 시 재집계 |
| `confused_emotion_pairs` | `JSON` | NULL | 혼동 감정 TOP 쌍(예: `{"SAD":"ANGRY"}`) → 1턴 오답 선택지 맞춤 배치 | 세션 `DONE` 시 재집계 |
| `weak_turn_role` | `ENUM('EMOTION','SITUATION','REACTION')` | NULL | 정답률 최저 / `'잘 모르겠어'` 최다 취약 턴 → 힌트 강화 | 세션 `DONE` 시 재집계 |
| `recent_closing_choices` | `JSON` | NULL | 최근 3회 마무리 선택 → 연속 `QUIT` 시 4턴 부드러운 권유 | 세션 `DONE` 시 갱신 |
| `last_home_mission` | `VARCHAR(255)` | NULL | 직전 리포트 가정 미션 요약 → `F1314` 중복 미션 방지 | 리포트 `DONE` 시 갱신 |
| `updated_at` | `DATETIME` | NN | 마지막 스냅샷 갱신 시각 | 갱신 시마다 |

```sql
CREATE TABLE child_learning_profiles (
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
```

### 4.3 AI 연관 팀 결정 사항 현황
| 안건 | 관련 요구사항 / ERD 영향 | 내용 | 현재 상태 | AI 파트 반영 기준 |
| :--- | :--- | :--- | :--- | :--- |
| `#3` | F1309, F1340 / `members` | 소셜 로그인 (채택 시 `password NULL`, `provider`/`provider_id` 사용) | **미결정** | AI 파트 직접 영향 없음 |
| `#7` | F1324, NF1308 / `places.default_content` | 기본 콘텐츠(장소별 정적 Fallback) 저장 위치 (`places.default_content` JSON vs 서버 `resources` 파일 vs 별도 테이블) | **미결정** | `places.default_content` JSON 스키마 + 서버 `resources/ai/` 모두 호환되게 설계 |
| `#10` | F1324 / `learning_sessions` | AI 연습 콘텐츠 생성 범위 및 방식 | **확정** (방안 D: Draft-First + 오답 이벤트 선제 리파인, 2026-12-15) | 세션 시작 시 `gpt-4.1`로 4턴 초안 생성 후 AI 캐시 보관, 실제 노출되는 턴만 `chat_turns`에 1행씩 INSERT. `learning_sessions`·`chat_turns` 컬럼 추가 불필요 |
| `#11` | F1325, NF1305 / `video_letter_attempts` | 영상편지 영상 저장 여부 (저장 시 `video_url` 추가) | **미결정** | `NF1305` 기본(원본 영상 미전송, 감정·신뢰도·눈맞춤·발화 텍스트만 전송) 준수 |
| `#12` | F1301, F1322 / `practice_topics` | 놀람(`SURPRISED`)·평온(`NEUTRAL`) NPC 상황 예시 | **가안 작성 완료** (팀 확인 대기) | 놀이터 `SURPRISED`(손등 위 무당벌레)·`NEUTRAL`(정중한 거절-쉬고 싶을 때), 빵집 `SURPRISED`(얼굴보다 큰 식빵)·`NEUTRAL`(차례 기다리기) 가안 도출 |

### 4.4 수령 대기 중인 팀 기준 정보
| 구분 | 필요한 정보 | 현재 상태 | 수령 시 반영 위치 |
| :--- | :--- | :--- | :--- |
| DB 스키마 | ERD v5 (테이블 12개 테이블명·컬럼명·타입·Enum) | **수령 완료** (팀 확인 전 초안, 확정 DDL 시 대조) | 섹션 4.2 반영 완료 |
| API 계약 | REST API 명세서 (URL, HTTP 메서드, 요청/응답 JSON 필드명, 공통 응답/에러 포맷) | AI 내부 명세 작성 완료 ([AI_API_SPEC.md](file:///Users/ryuheebaek/projects/oneSetp/docs/share/for-be/AI_API_SPEC.md)) — 팀 최종 병합 시 동기화 | 섹션 4 보완 및 AI DTO 계약 동기화 |
| BE 환경 | Java 버전, Spring Boot 버전, 빌드 도구(Gradle vs Maven), 루트 패키지명 | **확정 완료** (`Java 21 · Spring Boot 4.1.3 · Gradle 9.9.4 · com.onestep.ai · 독립 AI 서버 :8081 옵션 A`) | 3단계 프로젝트 반영 완료 |
| FE 환경 | Vue 3 언어(TypeScript vs JavaScript), 패키지 매니저(npm vs pnpm) | 대기 중 | `ai-frontend/` 초기 세팅 시 반영 |

---

## 5. BE·FE 협업 커뮤니케이션 체크리스트

> 병렬 개발 후 병합 시 변수명·컬럼명·API 계약 불일치를 막기 위해 **BE/FE 팀원에게 확인해야 할 항목(Ask)**과 **AI 파트에서 확정해 공유할 항목(Share)**을 정리합니다.

### 5.1 AI → BE에게 물어봐야 할 것 (개발·병합에 필요한 정보)
1. **프로젝트 기본 환경·규칙** *(섹션 5.2에서 확정 완료 — BE 병합 시 잔여 확인은 3번 중심)*
   - Java 버전(17/21/25), Spring Boot 버전(3.x), 빌드 도구(Gradle vs Maven), 루트 패키지명(예: `com.onestep`)
   - MyBatis 설정(`map-underscore-to-camel-case` 사용 여부, Mapper XML 경로)
   - 공통 응답 래퍼(예: `ApiResponse<T>`)와 전역 예외 처리 포맷(`ErrorCode`, 커스텀 예외 클래스)
   - `@EnableAsync` 비동기 스레드풀 설정 존재 여부 (`guardian_reports` 비동기 생성용)
2. **책임 경계 및 연동 방식** *(섹션 5.2에서 옵션 A `:8081` 독립 서버로 확정 완료 — BE 병합 시 HTTP 계약 기준)*
   - AI 파트가 Spring Service 인터페이스/구현체만 제공하고 BE가 Controller에서 호출할지, AI 엔드포인트 Controller까지 AI 파트가 작성할지
   - `chat_turns`, `video_letter_attempts`, `guardian_reports`, `guardian_alerts` DB Insert/Update를 AI Service가 직접 호출할지, BE Service가 AI 응답 DTO를 받아 저장할지
   - 성장 리포트(`F1314`) 차트용 SQL 집계(7~9번 테이블)는 BE가 작성하고 AI는 `summary`·`home_mission`만 생성하는지, 집계 DTO도 AI가 함께 정의할지
3. **ERD 세부 계약 확인**
   - **안건 #7**: 장소별 기본 콘텐츠를 `places.default_content`(JSON 컬럼)에서 읽을지, BE `resources` 파일에서 읽을지
   - `practice_topics.target_skill`과 `rag_documents.target_skill`의 값 형식: 고정 코드/태그 목록(예: `EMOTION_RECOGNITION`, `EMPATHY`, `REFUSAL`)을 쓸지 자유 한글 문자열을 쓸지 → 경량 RAG 매칭 로직에 직결
   - `chat_turns.choices` JSON 컬럼의 내부 키 구조 합의 여부
   - `chat_answers.is_blocked` 사용 맥락: 짧은 대화(`SCR-SES-001`)에 선택지 외 직접 텍스트/음성 입력이 존재하는지, 아니면 확장/API 방어용인지 (`F1330` 연동)
   - `npcs`, `places`, `practice_topics`, `rag_documents` 초기 시드 SQL 작성 담당

### 5.2 AI → BE에게 알려줘야 할 것 (AI 파트가 정의·제공하는 사항)
1. **아키텍처 확정: 독립 AI 서버 (`:8081`, 옵션 A — DB 없는 순수 AI 서버)**
   - **MySQL 조회·저장은 BE(`:8080`)가 전담**하고, BE가 `/api/ai/...` HTTP API로 요청 JSON을 보내면 AI 서버(`:8081`)가 추론·가드레일·STT·방안 D 캐시 결과를 JSON으로 반환합니다.
   - 따라서 AI 서버는 DB 커넥션 없이 독립 실행·테스트 가능하며, BE 스키마·트랜잭션 충돌 위험이 없습니다. (단, BE → AI `RestClient` 타임아웃은 AI 내부 10초 제한보다 긴 **12~15초** 설정 필요)
2. **ERD v5 수정사항 요약 — 기존 12개 테이블 변경 0건 (+ 반정규화 스냅샷 테이블 `child_learning_profiles` 1개 선택 추가 제안)**
   - 방안 D 확정으로 `learning_sessions`·`chat_turns`에 **새 컬럼을 추가하지 않음** (4턴 초안은 AI 서버 메모리 캐시 `SessionDraftCache`에 보관, 실제 노출된 확정 턴만 BE가 `chat_turns`에 1행씩 INSERT).
   - 성능 최적화를 위해 `child_learning_profiles` 테이블 1개 추가를 제안함(섹션 4.2.1 DDL 참조). 옵션 A에서는 BE가 해당 행(1건 PK 조회)을 읽어 세션 시작 요청 JSON에 담아주고, 리포트 생성 완료 후 BE가 `UPSERT`합니다. (팀에서 12개 테이블 고정을 원할 경우 `ChildLearningProfilePort` 계약에 맞춰 BE가 최근 통계를 넘겨주거나 생략 가능)
   - 기존 JSON 컬럼(`chat_turns.choices`, `places.default_content`) 내부 키 스키마(`npcReaction`, `choiceType`, `closingChoice` 포함)는 BE와 합의 필요 (섹션 6 레지스트리 등록).
3. **3~5단계 확정 스택·엔드포인트·모델 정책**
   - 스택: `Java 21` 타깃(`options.release=21`) + `Spring Boot 4.1.3` (`Jackson 3` `tools.jackson.*`) + `Gradle 9.9.4` + `LangChain4j 1.25.0 GA` + `RestClient` + `Caffeine`.
   - 제공 엔드포인트:
     - `GET :8081/api/ai/health` (상태·모델 목록 확인, 키 미노출)
     - `POST :8081/api/ai/health/prompt-test` (10초 타임아웃 + 재시도 + Fallback 연동 확인)
     - `POST :8081/api/ai/safety/check` (`{source, text}` → `{blocked, category, stabilizingMessage, shouldCreateAlert, detectionTier, matchedRule}`)
     - `POST :8081/api/ai/topics/summarize` (`{placeCode, rawGuardianPrompt, preferredEmotion}` → `{title, npcEmotion, situation, targetSkill, difficulty, fallback, blocked, stabilizingMessage, elapsedMs}`)
     - `POST :8081/api/ai/dialogue/sessions/draft` (`CreateDraftRequest` → `CreateDraftResponse`: 1턴 즉시 반환 + `SessionDraftCache` 4턴 캐싱)
     - `POST :8081/api/ai/dialogue/sessions/{sessionId}/refine` (`RefineTurnRequest` → `RefineTurnResponse`: `0ms` 즉시 힌트/반응 + 비동기 다음 턴 리파인)
     - `POST :8081/api/ai/dialogue/sessions/{sessionId}/next-turn` (`NextTurnRequest` → `NextTurnResponse`: 칭찬 반응 + 리파인 적용/원본 다음 턴 즉시 반환)
     - `DELETE :8081/api/ai/dialogue/sessions/{sessionId}/draft` (`204 No Content`, 캐시 정리 — **영상편지 `DONE` 또는 4턴 `QUIT` 확정 시 호출 권장**)
     - `POST :8081/api/ai/video-letter/sessions/{sessionId}/prepare` (`PrepareVideoLetterRequest` → `PrepareVideoLetterResponse`: `SCR-SES-002` 진입 시 시나리오 맞춤 인사 음성 `0ms` 반환 + 힌트/축하 음성 백그라운드 사전 합성 + `ChildLevelTimings` 반환)
     - `GET :8081/api/ai/video-letter/coaching-pack` (전역 고정 표정 코칭 6종 + 칭찬 브릿지 2종 MP3 팩 1회 사전 로딩용)
     - `POST :8081/api/ai/video-letter/evaluate` (`VideoLetterEvaluateRequest` JSON → `VideoLetterEvaluateResponse`: 통합 판정 + 캐시 음성 코칭 + 오답 누적 이력)
     - `POST :8081/api/ai/video-letter/evaluate-audio` (`multipart/form-data`: `metadata` + `audio` → `whisper-1` 메모리 STT + 통합 판정)
     - `GET :8081/api/ai/video-letter/sessions/{sessionId}/summary` (세션 내 누적 오답 횟수 및 상세 시도 이력 조회 — 7단계 리포트 전달용)
     - `DELETE :8081/api/ai/video-letter/sessions/{sessionId}/cache` (`204 No Content`, 세션 종료/리포트 생성 완료 후 시나리오 음성·추적 이력 정리)
     - `POST :8081/api/ai/reports/generate` (`ReportGenerateRequest` → `ReportGenerateResponse`: 한국 아동발달센터 SOAP·수용/표현·촉구·가정연계 리포트 + `child_learning_profiles` 스냅샷 반환)
   - 환경변수: `AI_SERVER_PORT`, `GMS_API_KEY`, `GMS_OPENAI_BASE_URL`, `AI_CHAT_MODEL`(`gpt-4.1`), `AI_FAST_MODEL`(`gpt-6-luna`), `AI_EVAL_MODEL`(`gpt-4.1`, `jsonMode=true`), `AI_REPORT_MODEL`(`gpt-6-astra`, `jsonMode=true`), `AI_STT_MODEL`(`whisper-1`), `AI_TTS_MODEL`(`gpt-4o-mini-tts`), `AI_TIMEOUT_SECONDS`(`10`), `AI_REPORT_TIMEOUT_SECONDS`(`60`), `AI_MOCK_ENABLED`, `AI_LOG_REQUESTS` (`.env.example` 참조, 키 원문 Git 미커밋).
   - **확정 대화·영상편지 세부 규칙 (1~6단계 임상·UX 점검 반영)**:
     - **한국어 발달·경계선 지능 아동 차등 타이밍 (`ChildLevelTimings`)**: `comm_level` 1/2/3별 `dialogueTransitionDelayMs` **6.0s / 4.5s / 3.5s**, 핸즈프리 VAD `vadSilenceEndMs` **4.5s / 3.5s / 3.0s**, 무응답 `noResponseThresholdMs` **15s / 12s / 10s**, 발화 직전 표정 버퍼 `preSpeechBufferMs` **2.0s**, 최소 발화 `minSpeechMs` **200ms** 일관 적용.
     - **'잘 모르겠어' (`isUnknown=true`)**: **1차 선택부터 바로 `hint` 제공**(`highlightCorrectChoice=false`), 2차 이상 시 `hint` + `highlightCorrectChoice=true`.
     - **일반 오답 (`isUnknown=false`)**: 1차 선택 시 해당 선택지의 `npcReaction`(`highlightCorrectChoice=false`), 2차 이상 실패 시 `chat_turns.hint` + `highlightCorrectChoice=true` 내려서 아동 정답 유도.
     - **영상편지(`CALL`)**: **핸즈프리 VAD 자동 발화 종료 + 발화 직전 2.0초 버퍼 피크-윈도우 표정 매칭(`Peak >= 0.55 & >=30% 또는 >=400ms`)** + **방식 ① 2계층 통합 판정(Tier-1 `0ms` 공감 키워드 + Tier-2 `gpt-4.1` `jsonMode=true`)** + **4가지 분기 `0ms` 캐시 음성 코칭(`CoachingAudioCache` 전역 8종 + 시나리오 3종)**. 2차 실패(`attempt_no=2`) 시 모범 답안 + 3차(`is_guided=true`) 따라 하기 전환, `SCR-SES-002`는 아동이 수락/거절 버튼을 누르기 전까지 화면 고정.
4. **BE 호출 시점 · DB 조회 · 저장 상세 매핑표 (`:8080` BE → `:8081` AI HTTP 호출 기준)**

| 흐름 시점 | BE가 DB에서 조회해 요청 JSON에 담을 것 | BE가 호출할 AI HTTP API | AI 반환값 | BE가 DB에 저장/수정할 것 |
| :--- | :--- | :--- | :--- | :--- |
| **⓪ 보호자 연습 주제 등록 (`F1301`, 선택)** | - | *(Optional)* `POST /api/ai/topics/summarize` (`gpt-6-luna`, 1cr) | `title`, `npcEmotion`, `situation`(핵심 1~2문장), `targetSkill`, `difficulty` | 보호자 확인 후 `practice_topics` INSERT *(미사용 시 기존 폼 그대로 동작)* |
| **① 세션 시작 (`CHAT` 진입)** | `child_profiles`(`nickname`, 만나이 `age`, `comm_level`, `interests`), `practice_topics`(지정 `topicId` 또는 `candidateTopics`), `npcs`, `places`(`default_content`), `rag_documents` 2~3건(생략 시 내장 12건 활용), `child_learning_profiles` 1행 + *(Optional)* `weatherType`/`temperature` | `POST /api/ai/dialogue/sessions/draft` (`gpt-4.1`, `jsonMode=true`, 10초 타임아웃 → 실패 시 `default_content` Fallback) | 선택된 `topicId`, `episodeSummary`, 1~4턴 Draft 캐시 저장 + **1턴 확정 데이터** & `isFallback` | `learning_sessions` INSERT(`status=CHAT`, `topic_id`, `is_fallback`), **1턴만 `chat_turns` INSERT**(`turn_no=1`) |
| **② 선택지 제출 — 오답 또는 `'잘 모르겠어'`** | 현재 `chat_turns`(`choices`, `hint`), 이전 `chat_answers` 시도 횟수(`attempt_no`), *(Optional)* `responseLatencyMs` | (자유 입력 포함 시 `SafetyGuardService` 내장 차단 + 별도 검사 `POST /api/ai/safety/check`) + **비동기 호출 `POST /api/ai/dialogue/sessions/{id}/refine`** (`gpt-6-luna` 1cr) | **즉시 반환(`0ms`)**: `'잘 모르겠어'`는 **1차부터 `hint`**, 일반 오답 1차는 선택지 `npcReaction`, 2차 이상 시 `hint` + `highlightCorrectChoice=true` | `chat_answers` INSERT(**`'잘 모르겠어'` 시 `is_correct=NULL`**, 일반 오답 `false`, `is_unknown`, `is_blocked`), 위험 시 `guardian_alerts` INSERT(`source=SHORT_CHAT`) |
| **③ 선택지 제출 — 정답 (다음 턴 이동)** | 현재 `chat_turns`, *(Optional)* `responseLatencyMs` | `POST /api/ai/dialogue/sessions/{id}/next-turn` (리파인 완료본 또는 같은 스토리 Draft 즉시 반환 → **추가 대기 `0ms`**) | 정답 `npcReaction` + **다음 턴 확정 데이터**(`npcLine`, `choices`, `hint`) + `isFallback` | `chat_answers` INSERT(`is_correct=true`), `isFallback=true`면 `learning_sessions.is_fallback=true` 보정, **다음 턴 `chat_turns` INSERT**(`turn_no=nextTurnNo`) |
| **④ 4턴 마무리 선택 (`READY` / `QUIT`)** | `learning_sessions`, `practice_topics`, `npcs` | `QUIT` 시에만 즉시 `DELETE /api/ai/dialogue/sessions/{id}/draft` / **`VIDEO_LETTER` 시 `POST /api/ai/video-letter/sessions/{id}/prepare`** *(Draft 유지 → `CoachingAudioCache`가 3턴 모범 발화·시나리오 재사용)* | `greetingText`, `greetingAudioBase64`(`0ms`), `speechHintText`, `timings` (`comm_level`별 VAD 수치) | `learning_sessions` UPDATE(`closing_choice`, `status=READY` 또는 `DONE`) |
| **⑤ 영상편지 판정 (`CALL`)** | `learning_sessions`, `practice_topics`(`npc_emotion`, `situation`, `target_skill`), `npcs`, `video_letter_attempts` 횟수, FE `expressionCue`/`peakConfidence`/`targetMatchRatio`/임상지표(잠복기·이탈률·음량) | `POST /api/ai/video-letter/evaluate-audio` 또는 `/evaluate` (`whisper-1` 메모리 STT → `SafetyGuardService` → Tier-1 `0ms` / Tier-2 `gpt-4.1` `jsonMode=true` + 4분기 캐시 TTS `feedbackAudios[]`) | `speechText`, `isExpressionOk`/`isSpeechOk`(예외 시 `null`), `isSuccess`, `failureReason`, `isBlocked`, `npcReaction`, `feedbackAudios[]`, `totalWrongCount`, `attemptLogs[]`, 2차 실패 시 모범 답안 | `video_letter_attempts` INSERT(수치 `0~1`/`0~100` 클램핑, 예외 시 `null`), 위험 시 `guardian_alerts` INSERT(`source=VIDEO_LETTER`) → 완료(`DONE`) 후 Draft 정리 |
| **⑥ 학습 세션 종료 (`DONE`)** | 7~9번 테이블 SQL 집계(`is_unknown=false` 분리 집계) + `guardian_alerts` 이력 + `GET /api/ai/video-letter/sessions/{id}/summary` + *(Optional)* `previousBaseline` + `rag_documents` 2~3건 | 종료 즉시 `guardian_reports` INSERT(`status=GENERATING`) 후 **BE `@Async` 스레드가 `POST /api/ai/reports/generate`** 호출 (`gpt-6-astra`, `reportTimeoutSeconds=60`) → 완료 후 `DELETE .../video-letter/sessions/{id}/cache` | `status`(`DONE`/`FAILED`), `summary`, `homeMission`, `detail`(JSON 6영역+미션2+차기계획), `updatedLearningProfile`, `retryRecommended` | BE가 `guardian_reports` UPDATE(`status=DONE`, `summary`, `home_mission`, `detail` 또는 `FAILED`) + `child_learning_profiles` `UPSERT` *(차트는 7~9번 SQL 집계)* |

5. **비기능 동작 정책**
   - LLM 호출 10초 타임아웃 + `OutputGuardrail` 형식/금지어 검증 실패 시 1회 자동 재시도(`reprompt`) + 재실패 시 `places.default_content` Fallback(`learning_sessions.is_fallback = true`).
   - 단일 서버 기준 캐시(`SessionDraftCache`) 미스/재시작 시에도 `places.default_content`로 안전 Fallback 보장.
   - 성장 리포트(`guardian_reports`) 및 `child_learning_profiles` 스냅샷 갱신은 세션 종료(`DONE`) 응답과 분리된 **비동기** 처리(`F1314`).
6. **2단계(`WBS 2.7`) 학습 콘텐츠·개인화·RAG 계약 공유** (`docs/ai/learning-content-spec.md`)
   - 표준 `target_skill` 6종(`감정 공감`, `위로하기`, `함께 화내주기`, `놀람 반응하기`, `정중한 거절`, `차례 기다리기`) 정의 — `practice_topics`·`rag_documents` 매칭 기준.
   - `places.default_content` JSON 스키마와 AI 4턴 Draft JSON 스키마를 100% 통일(4턴 `isCorrect=null`, `closingChoice=VIDEO_LETTER|QUIT`).
   - 경량 RAG 3단계 조회 우선순위 SQL 규칙(`place_id+target_skill` → `place_id IS NULL+target_skill` → `LIKE`/장소 보충 `LIMIT 3`) 공유.
   - 실시간 동적 시나리오 생성: 기본 `practice_topics` 10건은 `learning_sessions.topic_id` 연결 슬롯으로 유지하고 매 세션 날씨·1군/2군 컨텍스트·중복 방지로 새 에피소드 생성. 보호자 커스텀 주제는 `TopicRecommendationEngine`(최대 40% 상한 + 연속 출제 방지 + 빈도 감쇠)으로 편향 없이 우선 학습.

### 5.3 AI → FE에게 물어봐야 할 것 (개발·병합에 필요한 정보)
1. **프로젝트 기본 환경**
   - Vue 3 언어(TypeScript vs JavaScript), Vite 버전, 패키지 매니저(`npm`/`pnpm`/`yarn`), Pinia 사용 패턴
   - AI 모듈 제공 형태 선호: Vue Composable(`useFaceEmotion`, `useEyeContact`, `useSpeechToText`) vs 순수 JS/TS 클래스
2. **영상편지 화면(`SCR-SES-003`) 레이아웃 및 측정 규칙**
   - 반반 화면 배치 방향: **좌/우 분할인지 상/하 분할인지**, 그리고 **NPC 얼굴이 왼쪽(또는 위)인지 오른쪽(또는 아래)인지** → 눈맞춤 비율(`eye_contact_ratio`) 시선 기준 방향 계산에 필수
   - 표정·눈맞춤 측정 구간: "말하기 버튼을 누르고 있는 동안만" 측정할지, 영상편지 시도 전체 구간을 측정할지 / 표정 성공 기준(평균·최빈 표정 vs 목표 표정 일정 시간 유지)
   - 카메라 `<video>` 및 `MediaStream` 생성·권한 요청(`SCR-CMN-002`)을 FE가 만들고 `videoRef`만 넘길지, AI 모듈이 관리할지
   - 음량 게이지(`F1325`)용 오디오 볼륨 레벨을 AI STT 모듈에서 함께 반환해야 하는지 FE가 별도 구현할지
3. **짧은 대화(`SCR-SES-001`) UI 연동**
   - 선택지 클릭 외에 아동이 직접 입력(텍스트/음성)할 수 있는 UI가 있는지 (`F1330` 위험 발화 검사 연동)
   - 선택지 그림을 유니코드 이모지(`😊`)로 바로 렌더할지, FE 아이콘 키(예: `EMOTION_HAPPY`)로 매핑할지
   - 턴별 AI 생성 대기 시간(약 1~3초) 동안 필요한 로딩/스켈레톤/재시도 UI 상태
4. **미결정 안건 확인**
   - 안건 `#11`(영상 미전송 `NF1305` 준수) 및 STT 방식(브라우저 Web Speech API vs 오디오 서버 전송 STT)에 대한 FE 측 의견

### 5.4 AI → FE에게 알려줘야 할 것 (AI 파트가 제공하는 사항)
1. **FE 화면별 연동·조회·표시 상세 가이드**

| 화면 ID | 시점 / 액션 | FE가 받는 데이터 · 호출 | FE 표시 · UX 처리 사항 |
| :--- | :--- | :--- | :--- |
| **`SCR-SES-001`** (짧은 대화) | **대화 시작** | `turnNo`, `turnRole`, `npcLine`, `choices[]`(`index`, `text`, `emoji`, `isUnknown`), `isFallback` *(정답 스포일러 방지 위해 초기 응답에 `isCorrect` 비노출 권장 — BE와 확인)* | `npcLine` 1문장 표시, 선택지 2~3개(그림+글, `'잘 모르겠어'` 포함) 렌더 |
| **`SCR-SES-001`** (짧은 대화) | **오답 / `'잘 모르겠어'` 제출** | `isBlocked`, `alertCategory`, `stabilizingMessage`, `npcReaction`(`'잘 모르겠어'` 1차부터 `hint`, 일반 오답 1차 선택지 `npcReaction`, 2차 이상 `hint`), `highlightCorrectChoice` | 같은 턴 유지 + NPC 반응 표정·`npcReaction` 출력 후 재선택(2회 이상 실패 시 `highlightCorrectChoice=true`로 정답 시각 강조, `isBlocked=true` 시 안정화 문구만 표시) |
| **`SCR-SES-001`** (짧은 대화) | **정답 제출** | `isCorrect=true`, `npcReaction`(정답 칭찬 반응) + **`nextTurn` 객체 동시 포함** | **UX 요청**: `npcReaction`과 NPC 긍정 표정 애니메이션을 **`comm_level`별 차등 시간(`6.0초 / 4.5초 / 3.5초`)** 재생한 뒤, 별도 API 호출 없이 함께 받은 `nextTurn`으로 자동 전환 (**추가 대기 `0ms`**) |
| **`SCR-SES-002`** (전환 예고) | **안내 카드 진입** | AI 모듈 `preloadFaceLandmarker()` + `GET /coaching-pack` + `POST /sessions/{id}/prepare` 호출 | **아동이 수락/거절 버튼을 누르기 전까지 화면 고정(자동 전환 미적용)**, 대기 시간에 MediaPipe 모델(1~3초) 및 NPC 인사/힌트/축하 TTS 사전 합성 완료 |
| **`SCR-SES-003`** (영상편지) | **핸즈프리 자동 감지·제출** | 진입 즉시 `prepare`에서 받은 `greetingAudioBase64` 자동 재생(재생 중 VAD 일시정지) → 아동이 별도 녹음 시작/종료 버튼을 누르지 않아도 **핸즈프리 VAD**가 발화 시작~침묵 종료(`4.5s/3.5s/3.0s`) 자동 감지 + 발화 직전 2.0초 표정 피크-윈도우 측정 → 종료 시 오디오 파일 + `detectedEmotion`, `confidence`, `peakConfidence`, `targetMatchRatio`, `eyeContactRatio`, `isExpressionOk`, `expressionCue`, `exceptionType`(`NO_FACE`/`NO_RESPONSE`) 전송 | **카메라 원본 영상 서버 미전송(`NF1305`)**. 성공 시 `playEndingAnimation=true` 및 `celebrateClip` 재생 후 종료; 실패 시 `failureReason`에 맞춰 `feedbackAudios[]`(볼륨 **50% 이하**, `NF1307`) 순차 재생, 2차 실패 시 모범 답안(표정+예시 문장) 따라 하기 표시 |
| **`SCR-GRD-001`** (보호자 대시보드) | **리포트 조회** | `guardian_reports.status` (`GENERATING` / `DONE` / `FAILED`), `summary`, `home_mission`, `detail`(JSON) + SQL 집계 차트 수치 | `GENERATING` 시 로딩 표시, `DONE` 시 구조화 카드·분석 문단+가정 미션 표시, `FAILED` 시 다시 생성 버튼 노출 |

2. **브라우저 AI 모듈 (`mediapipe-client/`) 인터페이스**
   - `preloadFaceLandmarker()`: `SCR-SES-002` 수동 대기 카드 동안 WASM·FaceLandmarker 모델 사전 로드
   - `classifyEmotion(blendshapes, { neutralBaseline, previousSmoothed, alpha })`: 52개 Blendshape 기반 5감정 분류 + 중립 캘리브레이션 + EMA 스무딩 + `expressionCue`(`RAISE_MOUTH_CORNERS`, `SOFTEN_BROWS_AND_MOUTH`, `FURROW_BROWS`, `OPEN_EYES_AND_MOUTH`, `RELAX_FACE`, `FACE_NOT_VISIBLE`) 추출
   - `createSessionTracker(...)`: NPC 배치 방향(`LEFT`/`RIGHT`/`TOP`/`BOTTOM`/`CENTER`) 기준 홍채 눈맞춤 비율(0~100%) + 발화 직전 **2.0초 롤링 버퍼** + **피크-윈도우 표정 판정**(발화 중 입 움직임을 감안해 목표 표정 `peak >= 0.55 & matchRatio >= 30%` 또는 `>= 400ms` 유지 시 인정)
   - `createVoiceActivityDetector({ commLevel })`: 주변 소음 500ms 자동 보정 + `isNpcSpeaking` 에코 차단 일시정지 + `comm_level`별 무음 종료(`4.5s/3.5s/3.0s`) & 무응답(`15s/12s/10s`) 감지
   - `useVideoLetterAi()` Composable: `startHandsFreeSession(...)` + `setNpcSpeaking(...)` + `playFeedbackAudiosSequential(...)`(볼륨 상한 `0.5` 강제) + `evaluateResult` 추출 + `stop()`
3. **FE 추가 의존성 및 브라우저 제약**
   - 추가 npm 패키지: `@mediapipe/tasks-vision` (`^0.10.18`, `mediapipe-client/` 패키지로 제공)
   - Chrome·Edge 최신 버전 + HTTPS(로컬은 `localhost`) 환경 필수, **카메라 원본 영상 서버 미전송(`NF1305`) 보장**

---

## 6. 임의 생성·확장 항목 레지스트리 (Custom-Defined Registry)

> 명세서에 명시되지 않아 AI 파트에서 임의로 생성하거나 확장 명명한 **모든 테이블, 컬럼, 변수, DTO, Enum, API, 환경변수, 상수, 파일**을 빠짐없이 기록합니다. 나중에 BE/FE 코드와 병합할 때 이 표를 기준으로 이름을 맞추거나 매핑합니다.

| No | 구분 | 이름 | 타입/값 | 정의 위치 | 사용처 및 기능 | 임의 생성 이유 | BE·FE 병합 시 확인/조정 사항 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | JSON 필드 | `choices[].npcReaction` | `String` | `chat_turns.choices` 내부 | 선택지별 NPC 즉시 반응 문구 (정답 칭찬 / 1차 오답 맞춤 힌트 / `'잘 모르겠어'` 안심 반응) | ERD `choices` 세부 키 미정 — 오답 `0ms` 맞춤 반응 및 정답 1.5초 연출용 | BE·FE와 `choices` JSON 키명 합의 필요 |
| 2 | JSON 필드 | `choices[].choiceType` | `String` (`COOPERATIVE` / `POLITE_REFUSAL` / `HELP_REQUEST` / `DISTRACTOR`) | `chat_turns.choices` 내부 | 선택지 유형 분류 (학습 설계 원칙 6 균형 검증용) | 선택지 설계 원칙 자동 검증 | 서버 내부 검증용 (FE 미노출 가능) |
| 3 | 내부 캐시 | `SessionDraftCache` | `Map<Long, SessionDraft>` (`Caffeine`/`ConcurrentHashMap`) | `ai-backend` (`dialogue` 패키지 예정) | 방안 D의 세션별 1~4턴 Draft 및 백그라운드 리파인 결과·revision 임시 보관 | ERD 컬럼 추가 없이 `0ms` 지연 + 중간 단절 0% 구현 | 단일 서버 MVP 기준, 캐시 미스/재시작 시 `places.default_content` 안전 Fallback |
| 4 | 환경변수 | `GMS_API_KEY` 외 6종 (섹션 8.3 참조) | `String` / `int` | `application.yml` / `.env` | SSAFY GMS OpenAI 프록시 인증·모델 라우팅·10초 타임아웃 설정 | 명세서 환경변수명 미정 | BE 저장소 병합 및 배포 시크릿에 동일 키명 등록 필요 |
| 5 | 표준 코드값 | `target_skill` 표준 6종 (`감정 공감`, `위로하기`, `함께 화내주기`, `놀람 반응하기`, `정중한 거절`, `차례 기다리기`) | `VARCHAR(100)` | [learning-content-spec.md](file:///Users/ryuheebaek/projects/oneSetp/docs/ai/learning-content-spec.md) | `practice_topics`·`rag_documents` 매칭 및 `F1314` 리포트 RAG 필터 | 명세에 고정 목록 미정 — 경량 RAG 정확 매칭 확보 | BE·FE 연습 주제 등록 시 추천 선택지/자유입력 Fallback 합의 |
| 6 | JSON 필드 | `choices[].closingChoice` | `String` (`VIDEO_LETTER` / `QUIT`) | `chat_turns.choices` (4턴 전용) | 4턴 마무리 선택지 식별 값 (`learning_sessions.closing_choice` 매핑) | 4턴 선택지와 DB Enum 1:1 매핑 | BE·FE 4턴 선택 처리 시 키명 일치 확인 |
| 7 | 임시 시드값 | `npcs.model_key` (`npc_minsu`, `npc_jiyu`) | `VARCHAR(100)` | [learning-content-spec.md](file:///Users/ryuheebaek/projects/oneSetp/docs/ai/learning-content-spec.md) | FE 3D NPC 에셋 식별자 임시값 | FE 3D 에셋 키 미확정 | FE 3D 모델명 확정 시 시드 SQL 동기화 |
| 8 | JSON 스키마 | `places.default_content` (`placeCode`, `topicEmotion`, `turns[1..4]`) | `JSON` | `places.default_content` / `resources/ai/` | AI 장애·10초 타임아웃 시 대체할 장소별 고정 4턴 콘텐츠 | AI 4턴 Draft와 동일 스키마로 통일해 Fallback 코드 단순화 | 안건 `#7` 결정 위치(DB JSON vs resources 파일)에 그대로 적재 |
| 9 | 신규 테이블 (반정규화) | `child_learning_profiles` (10컬럼, 섹션 4.2.1 참조) | `MySQL TABLE` | `schema.sql` / `ai-backend` | 아동별 1군+2군 AI 컨텍스트 스냅샷 (`<1ms` PK 조회, 세션 `DONE` 비동기 `UPSERT`) | 매 세션 시작 시 5~6개 테이블 JOIN/GROUP BY 부하 제거 + 기존 ERD 12개 무변경 | BE DDL에 1개 추가 제안 (미채택 시 `ChildLearningProfilePort` 실시간 어댑터로 무수정 대체) |
| 10 | Java 인터페이스 (Port) | `ChildLearningProfilePort` | `Interface` | `ai-backend` (`profile` 패키지 예정) | `child_learning_profiles` 스냅샷 조회/갱신 추상화 | 반정규화 테이블 채택 여부와 무관하게 AI 핵심 로직 무수정 보장 | 병합 시 DB 환경에 따라 `Snapshot` / `LiveQuery` 어댑터 선택 |
| 11 | AI 엔진 | `TopicRecommendationEngine` | `Spring Component` | `ai-backend` (`dialogue` 패키지 예정) | 3중 편향 방지 가중치 스케줄러(커스텀 최대 40% + 연속 출제 방지 + 최근 10세션 감쇠 + 약한 감정 보정) | 보호자 주제 우선 학습과 5감정 편향 방지를 기존 ERD 수정 없이 구현 | 일반 NPC 말 걸기 시 동작 (특정 `topicId` 직접 선택 시 그대로 존중) |
| 12 | 선택 DTO 필드 | `weatherType`, `temperature`, `rawGuardianPrompt` | `String` / `Double` / `String` (Nullable) | `ai-backend` (`dto` 패키지 예정) | 오늘 날씨(`F1313`) 시나리오 반영 및 보호자 프롬프트 핵심 요약(`F1301`) | 날씨는 DB 미저장(`#13`), 보호자 프롬프트 입력 형식 미확정 → Optional 하위 호환 | 미전달 시 기본값(`SUNNY`, 원문 `situation`)으로 무중단 동작 |
| 13 | Java Config | `GmsAiProperties`, `GmsAiConfig` | Record / `@Configuration` | `com.onestep.ai.config` | `.env` 자동 로드(`optional:file:.env[.properties]`), 키 마스킹, 역할별 `ChatModel` 4종(`chatDialogueModel`, `fastRefineModel`, `evalModel`, `reportModel`) + `gmsOpenAiRestClient` + `aiAsyncExecutor` 빈 등록 | Spring Boot 4.1.3 + LangChain4j 1.25.0 GA 멀티 모델 라우팅 및 키 미설정 시 `MockChatModel` 대체 | 독립 AI 서버(`:8081`) 내장 설정 (BE는 HTTP 호출만 수행) |
| 14 | Java Guardrail | `ChildSafeJsonOutputGuardrail` | `OutputGuardrail` (`@Component`) | `com.onestep.ai.common.guardrail` | JSON 객체 유효성(Jackson 3 `JsonMapper`) + 아동 금지어(`"틀렸어"`, `"틀렸다"` 등) 차단 → 위반 시 `reprompt` 유도 | `NF1306` 검증 미통과 응답 차단 및 1회 재생성 공통화 | `Spring Boot 4.x` Jackson 3 패키지(`tools.jackson.databind.*`) 사용 |
| 15 | Java Executor | `AiResilientExecutor`, `AiExecutionResult` | `@Component` / Record | `com.onestep.ai.client` | `CompletableFuture.orTimeout` 기반 10초 제한 + 최대 1회 재시도 + 실패/타임아웃 시 즉시 Fallback 대체 | `NF1308` 10초 타임아웃 및 `F1324` 1회 재시도 공통 엔진 | BE HTTP 클라이언트 타임아웃은 10초보다 긴 12~15초 권장 |
| 16 | Java Fallback | `FallbackContentLoader`, `SessionDialogueDraft`, `DialogueTurn`, `DialogueChoice` | `@Component` / Records | `com.onestep.ai.fallback` | BE 전달 `places.default_content` JSON 우선 파싱 + 깨짐/누락 시 `resources/ai/fallback/*.json` 안전 대체 | 안건 `#7`(DB JSON vs 서버 파일) 양쪽 무수정 대응 | `SessionDialogueDraft.fallback`은 누락 JSON 방지를 위해 compact constructor에서 `false` 기본 처리 |
| 17 | Java Enum 10종 | `EmotionType`, `TurnRole`, `ClosingChoice`, `ChoiceType`, `AlertSource`, `AlertCategory`, `ExceptionType`, `PlaceCode`, `SessionStatus`, `ReportStatus` | `enum` | `com.onestep.ai.common.model` | ERD v5 공식 코드값 타입 안전 관리 (`ChoiceType`만 학습 설계 원칙 6 검증용 확장) | 문자열 오타 방지 및 OpenAI JSON 매핑 일관성 | ERD v5와 1:1 일치 (`ChoiceType`만 검증용 확장) |
| 18 | HTTP API | `GET /api/ai/health`, `POST /api/ai/health/prompt-test` | REST Endpoint (`AiHealthController`) | `com.onestep.ai.client` | 독립 AI 서버 기동 상태·모델 구성 확인(키 미노출) 및 10초 타임아웃·Fallback 동작 테스트 | WBS 3.5 완료 기준("테스트 프롬프트 호출 성공") 및 서버 헬스체크 | BE·Docker Compose 헬스체크 경로로 활용 가능 |
| 19 | 환경변수 확장 | `AI_SERVER_PORT`, `AI_FAST_MODEL`, `AI_MOCK_ENABLED`, `AI_LOG_REQUESTS` | `int` / `String` / `boolean` | `.env.example` / `application.yml` | `:8081` 포트, 방안 D `gpt-6-luna` 지정, 키 없는 단위 테스트용 Mock 토글, 요청 로그 토글 | 독립 AI 서버 + 방안 D + 로컬/CI 키 없는 테스트 지원 | 운영·시연 환경에서는 `AI_MOCK_ENABLED=false` 유지 |
| 20 | 환경변수 / 설정 | `AI_TTS_MODEL` (`GmsAiProperties.ttsModel`) | `String` (`gpt-4o-mini-tts`) | `.env.example` / `application.yml` / `GmsAiProperties` | 영상편지 표정·발화 실패 시 친절한 친구 말투 음성 피드백 생성용 TTS 모델 지정 (`20 Credit`) | 영상편지 방식 ① 음성 코칭 도입 결정 반영 | `GET /api/ai/health`의 `models.tts`에서도 확인 가능 |
| 21 | HTTP API | `POST /api/ai/safety/check` | REST Endpoint (`SafetyController`) | `com.onestep.ai.safety` | BE가 짧은 대화/영상편지 STT 결과를 AI 본 처리 전 사전 검사할 때 호출 | 독립 AI 서버(옵션 A) 기준 안전 검사 단일 진입점 | BE가 `blocked=true` 시 `guardian_alerts` INSERT 후 즉시 `stabilizingMessage` 반환 |
| 22 | DTO | `SafetyCheckRequest`, `SafetyCheckResult` | Record (`source`, `text` / `blocked`, `category`, `stabilizingMessage`, `shouldCreateAlert`, `detectionTier`, `matchedRule`) | `com.onestep.ai.safety` | BE ↔ AI 위험 발화 검사 요청/응답 규격 (`source`: `AlertSource`, `category`: `AlertCategory`) | ERD `guardian_alerts` 필드에 1:1 매핑하고 탐지 계층(`RULE`/`LLM`/`NONE`) 추적 | `shouldCreateAlert=true` 시 `guardian_alerts.category`에 `category` 그대로 저장 |
| 23 | Java Safety Engine | `RuleBasedSafetyDetector`, `StabilizingMessageCatalog`, `SafetyGuardService` | `@Component` / `@Service` | `com.onestep.ai.safety` | Tier-1 0ms 정규식 규칙(공백 제거 포함) + Tier-2 soft-cue `gpt-6-luna` 보조 분류 + 3유형 아동 친화 안정화 문구 반환 | 일상 갈등 오탐 0%와 띄어쓰기 회피("자 해", "죽 고 싶 어") 100% 차단을 동시 달성 | Tier-2는 `!mockEnabled && isApiKeyConfigured()`이고 soft cue일 때만 3초 제한으로 호출 |
| 24 | LangChain4j Guardrail | `SafetyInputGuardrail`, `SafetyBlockedException` | `InputGuardrail` (`@Component`) / `RuntimeException` | `com.onestep.ai.safety` | `AiServices` 실행 전 `UserMessage`·템플릿 변수 검사 → 위험 시 `fatal()`로 LLM 호출 원천 차단 | `F1330` "AI 호출 전 차단"을 프레임워크 수준에서 강제 | `InputGuardrailException.getCause()`에서 `SafetyBlockedException.getSafetyResult()` 추출 |
| 25 | 확장 필드 (구현 완료) | `highlightCorrectChoice` | `boolean` | `RefineTurnResponse` (`com.onestep.ai.dialogue`) | 짧은 대화 2회 이상 오답/`'잘 모르겠어'` 시 FE가 정답 선택지를 시각적으로 강조 표시하도록 유도 | 아동 좌절 방지 + 턴 교착 방지 UX 합의 | FE는 `true`일 때 테두리/부드러운 반짝임 등으로 정답 선택지 힌트 노출 |
| 26 | 확장 필드 / Enum (구현 완료) | `ExpressionCue`, `VideoLetterFailureReason`, `peakConfidence`, `targetMatchRatio`, `feedbackAudios[]`, `attemptLogs[]` | Enum / `Double` / `List<FeedbackAudioClip>` / `List<VideoLetterAttemptRecord>` | `com.onestep.ai.videoletter` & `mediapipe-client` | 표정 불일치 부위 단서(`RAISE_MOUTH_CORNERS` 등 7종), 발화 중 피크 표정 신뢰도·비율, 4가지 실패 유형별 순차 MP3 코칭 클립(`feedbackAudios[]`), 누적 오답 상세 이력(`attemptLogs[]`) | 영상편지 방식 ① + 피크-윈도우 + `0ms` 캐시 코칭 + 7단계 성장 리포트 연계 | FE는 `feedbackAudios[]` 재생 시 `NF1307`에 따라 **볼륨 50% 이하** 유지 |
| 27 | 경량 RAG 엔진 | `RagDocumentInput`, `DefaultRagCatalog`, `LightweightRagSelector` | Record / `@Component` | `com.onestep.ai.rag` | BE 전달 `rag_documents` 또는 내장 12건 카탈로그에서 3단계 우선순위(`장소+기술 > 공통+기술 > 장소/감정 보충`)로 2~3건 선별 | 외부 Vector DB 없이 일관된 2~3건 훈련 근거 주입 | BE가 `ragDocuments`를 비워 보내도 `DefaultRagCatalog` 12건으로 자동 동작 |
| 28 | 주제 추천/요약 엔진 | `TopicCandidate`, `ChildProfileContext`, `TopicRecommendationEngine` | Records / `@Component` | `com.onestep.ai.topic` | 3중 편향 방지 스케줄러(연속 방지 + 커스텀 40% 상한 + 빈도 감쇠/약점 보정) 및 개인화 컨텍스트 보관 | 보호자 커스텀 우선 학습과 5감정 균형 동시 달성 | `topic` 단건 지정 시 그대로 존중, `candidateTopics` 전달 시 가중치 추천 |
| 29 | HTTP API / DTO | `POST /api/ai/topics/summarize` (`TopicController`, `TopicPromptSummarizerService`, `TopicSummarizeRequest`, `TopicSummarizeResponse`) | REST / Service / Records | `com.onestep.ai.topic` | 보호자 자유 프롬프트를 `gpt-6-luna`(1cr)로 `title`, `npcEmotion`, `situation`, `targetSkill`, `difficulty` 구조화(위험 발화 시 선차단) | 보호자 주제 입력 방식(폼 vs 자유 프롬프트) 모두 호환 | 선택 API이며 미호출 시에도 기존 `practice_topics` 흐름 영향 없음 |
| 30 | HTTP API / DTO | `POST /api/ai/dialogue/sessions/draft`, `/{sessionId}/refine`, `/{sessionId}/next-turn`, `DELETE /{sessionId}/draft` (`DialogueController`, `CreateDraftRequest/Response`, `RefineTurnRequest/Response`, `NextTurnRequest/Response`) | REST / Records | `com.onestep.ai.dialogue` | 방안 D 기반 세션 시작(4턴 Draft 캐시+1턴 반환), 오답/모름 `0ms` 반응+비동기 리파인, 정답 시 다음 턴 즉시 전환, 캐시 정리 | BE(`:8080`) ↔ AI(`:8081`) DB 없는 순수 HTTP 연동 규격 | BE는 정답 채점을 위해 받은 `choices[].isCorrect`를 FE 응답 전 제거 권장 |
| 31 | 방안 D 핵심 컴포넌트 | `SessionDraftCache`, `DialoguePromptBuilder`, `DialogueDraftValidator`, `DialogueSessionService` | `@Component` / `@Service` | `com.onestep.ai.dialogue` | Caffeine TTL 60분 캐시(영상편지 연계 위해 연장), System/User 분리 프롬프트, 압축 3턴+`closingLine`↔Full 4턴 듀얼 파서·조립기, 비동기 리파인 엔진 | `gpt-4.1` 출력 토큰 50% 절감(2.35~3.40초 달성) 및 `'잘 모르겠어'`·4턴 선택지 서버 일관 조립 | 압축 JSON은 AI 내부-OpenAI 간 전송 포맷이며, `SessionDialogueDraft`/BE 응답은 기존 4턴 스키마 유지 |
| 32 | 임상 타이밍 상수 | `ChildLevelTimings` (`forCommLevel`) / JS `getLevelTimings` | Record / JS Function | `com.onestep.ai.common.model` & `mediapipe-client/src/voiceActivityDetector.js` | `comm_level` 1/2/3별 `dialogueTransitionDelayMs`(6000/4500/3500), `vadSilenceEndMs`(4500/3500/3000), `noResponseThresholdMs`(15000/12000/10000), `preSpeechBufferMs`(2000), `minSpeechMs`(200) 1:1 통일 | 한국어 발달·지적·경계선 지능 아동의 발화 대기 및 읽기 속도 편차 반영 | Java·JS 양쪽 수치를 항상 1:1 동일하게 유지 |
| 33 | HTTP API / 캐시 | `POST /api/ai/video-letter/sessions/{sessionId}/prepare`, `GET /coaching-pack` (`CoachingAudioCache`, `PrepareVideoLetterRequest/Response`) | REST / `@Component` / Records | `com.onestep.ai.videoletter` | 전환 예고(`SCR-SES-002`) 시 앞선 대화 시나리오(`SessionDraftCache`) 연동 NPC 인사 음성 `0ms` 반환 + 말하기 힌트/성공 축하 백그라운드 합성 + 전역 8종 코칭 MP3 제공 | `gpt-4o-mini-tts` 실시간 지연(약 2.4초)을 영상편지 진입 전에 제거 | BE는 `VIDEO_LETTER` 선택 시 `DELETE .../draft`를 먼저 지우지 말고 영상편지 완료 후 호출 권장 |
| 34 | HTTP API / 판정 | `POST /api/ai/video-letter/evaluate`, `evaluate-audio`, `GET /sessions/{id}/summary` (`VideoLetterController`, `VideoLetterService`, `VideoLetterSessionTracker`, `WhisperSttClient`, `OpenAiTtsClient`) | REST / `@Service` / Clients | `com.onestep.ai.videoletter` | `whisper-1` 메모리 STT + `SafetyGuardService` 선검사 + Tier-1 `0ms` 공감 키워드/Tier-2 `gpt-4.1` `jsonMode=true` 판정 + 4분기 캐시 TTS 코칭 + 세션별 오답 누적 요약 | 방식 ① 통합 판정 및 평균 `1.74s` 저지연 달성, 오답 세부 원인 기록(`F1314` 리포트 연동) | `/evaluate-audio`는 `multipart/form-data`(`metadata` JSON 파트 + `audio` 파일 파트) 수신 |
| 35 | 브라우저 AI 패키지 | `@onestep/mediapipe-client` (`emotionClassifier`, `eyeContactTracker`, `voiceActivityDetector`, `useVideoLetterAi`) | ES Module Package (`Node 22` & Browser) | `mediapipe-client/` | 52 Blendshape 5감정+캘리브레이션+EMA, 홍채 눈맞춤, 발화 직전 2.0초 버퍼+피크-윈도우 표정 판정, 핸즈프리 VAD(`isNpcSpeaking` 에코 차단), 볼륨 `<=50%` 순차 코칭 재생 + **임상 지표(`speechStartLatencyMs`, `speechDurationMs`, `targetMatchedDurationMs`, `facePresenceRatio`, `lowVolumeDetected`, `emotionScores`)** | 아동 조작 최소화(말하기 버튼 제거), `NF1305` 영상 미전송 보장, 상담사/부모 리포트 근거 데이터 자동 산출 | FE(`Vue 3`) 저장소에 패키지로 그대로 복사/연결 가능 |
| 36 | HTTP API / 캐시 정리 | `DELETE /api/ai/video-letter/sessions/{sessionId}/cache` | REST (`VideoLetterController`) | `com.onestep.ai.videoletter` | 리포트 생성 완료·세션 종료 시 `CoachingAudioCache` 및 `VideoLetterSessionTracker` 메모리 캐시 즉시 정리 (`204 No Content`) | 리포트가 tracker 백업 이력을 읽을 수 있도록 유지한 뒤 안전 정리 | BE는 `POST /api/ai/reports/generate` 호출 완료 후 정리 권장 |
| 37 | ERD 정합 보정 & 임상 확장 | `isExpressionOk`/`isSpeechOk` `Boolean NULL`, `episodeSummary`, `responseLatencyMs`, `lowVolumeDetected`, `facePresenceRatio`, `speechWordCount` | Boxed `Boolean` / `Integer` / `Double` / `String` | `videoletter/*`, `dialogue/*`, `topic/ChildProfileContext` | 예외(`NO_FACE`/`NO_RESPONSE`) 시 미판정 항목 `NULL` 유지, `confidence`/`eyeContactRatio` 범위 클램핑(`0~1`/`0~100`), `child_learning_profiles` 2군 5필드 순환 연결, 반응 잠복기/음량/얼굴이탈 Optional 수집 | 기존 ERD v5 12테이블을 전혀 수정하지 않으면서 통계 왜곡 방지 및 임상 보고서 근거 보강 | 모두 Optional/하위호환 생성자 유지로 미전달 시 무중단 |
| 38 | HTTP API / 리포트 DTO | `POST /api/ai/reports/generate` (`ReportController`, `ReportGenerateRequest/Response`, `ClinicalMetricsSummary`(내부전용), `GrowthReportDetail`, `UpdatedLearningProfile`) | REST / Records | `com.onestep.ai.report` | BE 집계(7~9번 테이블·`guardian_alerts`) + `VideoLetterSessionTracker` + 경량 RAG를 결합해 완성형 한국어 보고서(`summary`, `homeMission`), 구조화 상세(`detail` JSON: 6영역·미션2·차기계획), `child_learning_profiles` 8필드 스냅샷 반환 (`ClinicalMetricsSummary`는 AI 내부 환각 방지용) | 상담사·보호자 화면 동시 충족 + `guardian_reports.detail` 1컬럼 저장 단순화 + 차트 7~9번 SQL 집계 단일화 | LLM 실패 시에도 템플릿 채움 + `status=FAILED` / `retryRecommended=true` 반환 |
| 39 | 리포트 엔진 & 타임아웃 설정 | `ClinicalMetricsAnalyzer`, `ReportPromptBuilder`, `ReportResponseParser`, `ReportMarkdownFormatter`, `GrowthReportService`, `AI_REPORT_TIMEOUT_SECONDS` | `@Component` / `@Service` / `int`(`60`) | `com.onestep.ai.report`, `GmsAiProperties` | Java 0ms 결정론적 지표·촉구·격차 사전 산출 + 비낙인 JSON 검증 + 한국 아동발달센터 SOAP 포맷팅 + 리포트 전용 60초 타임아웃 분리 | LLM 수치 오산(Hallucination) 차단 및 실시간 10초 제한과 비동기 리포트 생성 시간 분리 | `AI_REPORT_MODEL=gpt-6-astra` (`jsonMode=true`) · `60초` 확정 |

---

## 7. 단계별 기술 선택 및 구현 상세 로그 (What / How / Why)

### [1단계] WBS 1.4 — AI 기술 선택 확정 **(완료, 2026-12-15)**
- **관련 요구사항 / WBS**: F1310, F1314, F1324, F1325, F1330 / WBS 1.4
- **확정 전제**: **SSAFY GMS (`https://gms.ssafy.io/gmsapi/api.openai.com/v1`)**, 총 가용 크레딧 **90,000 Credit**
- **선택한 기술·방식 (What)**:
  - ① **LLM 모델 (OpenAI 단일 통일)**: 짧은 대화 생성 `gpt-6.1-sol` (20cr, 테스트 `gpt-6-luna` 1cr) / 영상편지 판정 `gpt-6.1-sol` (20cr, 또는 `gpt-6-luna` 1cr) / 비동기 성장 리포트 `gpt-6-astra` (100cr, 또는 `gpt-6.1-sol` 20cr) / 오답 선제 리파인 `gpt-6-luna` (1cr)
  - ② **Java AI 라이브러리 & LangGraph4j**: **`LangChain4j 1.x`** (`langchain4j-open-ai` — `@AiService`, POJO Structured Output, `@InputGuardrails`, `@OutputGuardrails` `reprompt(1)`) + **`Spring RestClient`** (`whisper-1` 멀티파트 전용) / **`LangGraph4j` 미채택** (순수 Spring Service + Guardrail 구조)
  - ③ **짧은 대화 생성 방식**: **방안 D — 초안 선확정 + 오답 이벤트 선제 백그라운드 리파인 (Draft-First, Event-Driven Pre-Refine)**
  - ④ **STT 방식**: **`whisper-1` (5 Credit, SSAFY GMS OpenAI API)**
  - ⑤ **표정 인식 & 눈맞춤**: **`@mediapipe/tasks-vision` (`FaceLandmarker`) 2단계 전략** (1차: 478 랜드마크 홍채 눈맞춤 + 52 Blendshapes 5감정 + 정면 중립 캘리브레이션 + 스무딩, `EmotionClassifier` 인터페이스 분리 / 2차: 표본 정확도 70% 미달 감정에 한해 경량 ONNX 교체)
- **대안 비교 및 선택 이유 (Why & Trade-offs)**:
  - **OpenAI 단일 통일**: 90,000cr 예산으로 구세대(`gpt-4o-mini`) 대비 성능이 높은 최신 모델 사용 가능. 텍스트 3기능 + `whisper-1` STT가 단일 GMS 엔드포인트로 통일되어 `LangChain4j` 호환성과 BE 병합 안정성이 최상.
  - **LangChain4j + LangGraph4j 미채택**: 유즈케이스 6절의 `F1330` 입력 가드레일은 `@InputGuardrails`, `F1324` 검증·1회 재시도는 `@OutputGuardrails(reprompt)`로 바로 구현되며, `F1314` 리포트는 선형 파이프라인(SQL 집계→RAG→생성)이라 `LangGraph4j` 도입 대비 복잡도와 의존성 충돌 위험을 줄임.
  - **방안 D (vs 순수 턴제·단순 일괄)**:
    - 정답 클릭 후 LLM 호출(1.5~2.5초 대기)이나 중간 턴 타임아웃 단절을 제거하기 위해, **세션 시작 시 `gpt-6.1-sol`로 4턴 초안(Draft)을 선확정**하고 **오답/모름 클릭 시점**에 아동이 힌트를 읽고 다시 고르는 시간 동안 백그라운드에서 `gpt-6-luna`로 다음 턴 도입부만 비동기 리파인.
    - 애니메이션(1.5초) 종료 후 추가 대기 **`0ms`**, 중간 턴 단절 **`0%`**, ERD v5 컬럼 추가 **`0건`**, FE 비동기 타이밍 동기화 부담 **`0`**.
    - *트레이드오프*: AI 백엔드 내 메모리 캐시(`SessionDraftCache`)가 필요하므로 단일 서버 MVP 기준이며, 캐시 미스 시 `places.default_content`로 안전 Fallback.
  - **`whisper-1` (vs 브라우저 Web Speech API)**: 아동의 짧고 불명확한 한국어 발화 인식률 최강 및 `prompt` 키워드 힌트 지원. 오디오는 서버 메모리 스트림 전달 후 미보관(`NF1305` 영상 미전송 유지, 팀과 `#11` 오디오 일시 전송 합의 필요).
- **구현 방식 및 데이터 흐름 (How)**:
  - `F1314` AI 성장 리포트 생성 시에도 SQL 집계 결과(약한 감정/목표 기술)로 `rag_documents` 2~3건을 필터링해 `home_mission` 근거로 주입(유즈케이스 6절 반영).
  - 구체적 BE/FE 연동 흐름은 섹션 5.2(6단계 매핑표) 및 섹션 5.4(화면별 가이드) 참조.
- **팀 유즈케이스 7절 반영용 요약 문안**:
  - **LLM 호출 라이브러리**: `LangChain4j 1.x` (OpenAI 호환 `baseUrl`로 SSAFY GMS 연동, `@InputGuardrails`로 `F1330` 위험 발화 사전 차단, `@OutputGuardrails`로 `NF1306`/`F1324` JSON 형식 검증 및 1회 자동 재시도) + `RestClient` (`whisper-1` STT 호출)
  - **LangGraph4j 사용 여부**: **미사용** (`F1324` 재시도 루프는 `LangChain4j OutputGuardrail`로, `F1314` 리포트는 SQL 집계+RAG+LLM 선형 파이프라인으로 대체해 복잡도 최소화)
  - **짧은 대화 생성 방식**: **Draft-First + 오답 이벤트 선제 리파인** (세션 시작 시 4턴 초안 생성 후 캐시, 오답/모름 선택 시 백그라운드 리파인으로 턴 전환 대기 `0ms` 및 중간 단절 `0%` 보장, `chat_turns` 1턴=1행 저장)
  - **STT 방법**: **OpenAI `whisper-1` (SSAFY GMS)** — 말하기 버튼 녹음 음성을 서버 메모리에서 STT 변환 후 즉시 폐기, 카메라 원본 영상은 브라우저 미전송(`NF1305`)
  - **표정·눈맞춤**: **브라우저 MediaPipe `FaceLandmarker`** — 5감정 + 눈맞춤 비율만 서버 전송(`NF1305`)
- **병합 시 유의사항**: 섹션 5.1~5.4 및 섹션 6 레지스트리(No.1~4) 기준 BE·FE 합의 진행.

### [2단계] WBS 2.7 — 학습 콘텐츠 작성 **(완료 + 동적 개인화 설계 보강, 2026-12-15)**
- **관련 요구사항 / WBS**: F1301, F1310, F1313, F1322, NF1304, NF1305, NF1308 / WBS 2.7
- **선택한 기술·방식 (What)**:
  - 상세 설계 문서 [learning-content-spec.md](file:///Users/ryuheebaek/projects/oneSetp/docs/ai/learning-content-spec.md) 작성 및 동적 시나리오·개인화 아키텍처 확정:
    1. `comm_level` 1~3단계별 `npc_line` 어절/글자수, 선택지 길이, 1차 오답 반응, 2차 `hint` 세부 기준 확정
    2. `npcs` 2건(`민수`, `지유`), `places` 2건(`PLAYGROUND`, `BAKERY`), 표준 `target_skill` 6종, `practice_topics` 10건(장소×5감정, 안건 `#12` 놀람·평온 가안 포함 — 고정 대본이 아닌 `learning_sessions.topic_id` 연결 슬롯) 설계
    3. `places.default_content` 4턴 고정 JSON 스키마 및 완성본 2종(`PLAYGROUND`·`BAKERY` — 비상 Fallback 전용) 작성
    4. `rag_documents` 12건(공통 6건 + 놀이터 3건 + 빵집 3건, `[대화 지도 원칙]`+`[가정 연계 활동]`) 및 3단계 조회 우선순위 SQL 규칙 정의
    5. **실시간 동적 시나리오 생성 + 3중 편향 방지(`TopicRecommendationEngine`) + 보호자 프롬프트 핵심 요약 + 1군·2군 개인화 컨텍스트 + AI 전용 반정규화 테이블(`child_learning_profiles`) 무충돌 설계** 확정
- **대안 비교 및 선택 이유 (Why & Trade-offs)**:
  - **고정 시나리오 재사용 대신 실시간 동적 생성**: 말 걸 때마다 `[오늘 날씨 + 아동 닉네임·만나이·관심사 + 시간대·누적 세션 수 + 중복 방지 + 혼동 감정·취약 턴]`을 조합해 매번 새로운 에피소드와 대화를 생성함으로써 재방문 흥미와 상황 일반화 효과를 극대화.
  - **`child_learning_profiles` 반정규화 + `ChildLearningProfilePort` 격리**: 매 세션 시작 시 5~6개 테이블 JOIN/GROUP BY 부하를 PK 단건 조회(`<1ms`)로 줄이면서도, 기존 ERD 12개 테이블·회원가입·BE·FE 파이프라인을 단 1줄도 바꾸지 않는 경량 CQRS 구조 채택.
  - **`places.default_content`와 AI 4턴 Draft JSON 스키마 100% 통일**: 장애 Fallback 전용 변환 코드를 없애고 동일한 `SessionDraft` 객체로 처리 가능. 또한 4턴 `isCorrect`를 `null`로 두어 ERD v5 `chat_answers.is_correct` 규칙과 정합.
  - **표준 `target_skill` 6종 + 3단계 우선순위 RAG 조회**: MySQL 메타데이터 필터링만으로(외부 Vector DB 없이) 보호자 커스텀 자유 입력 상황에서도 항상 2~3건의 근거 문서를 확보.
  - **화남(`ANGRY`) 주제 순화**: 신체 폭력 표현 대신 일상적 또래 갈등(새치기, 줄 부딪힘)으로 설계해 `F1330` 위험 발화 가드레일과 충돌하지 않도록 예방.
- **구현 방식 및 데이터 흐름 (How)**:
  - 세션 시작 시 `ChildLearningProfilePort` 조회 → `TopicRecommendationEngine`으로 주제/감정 결정 → 1군/2군 컨텍스트 + RAG 2~3건 + 날씨로 4턴 생성. 세션 `DONE` 비동기 리포트 생성 후 `ChildLearningProfilePort.upsertSnapshot(...)`으로 스냅샷 갱신.
- **생성·수정 파일 및 의존성**: [learning-content-spec.md](file:///Users/ryuheebaek/projects/oneSetp/docs/ai/learning-content-spec.md) (문서 작성 단계, 코드/외부 의존성 추가 없음)
- **병합 시 유의사항**: `child_learning_profiles` DDL 1개 추가(미채택 시 Port 어댑터 교체), 안건 `#7`·`#12`, `npcs.model_key` FE 에셋명, `target_skill` 추천 목록, `weatherType`·`rawGuardianPrompt` Optional 전달을 BE·FE와 확인.

### [3단계] WBS 3.5 — AI 호출 기반 구축 **(완료, 2026-12-15)**
- **관련 요구사항 / WBS**: NF1303, NF1306, NF1308 / WBS 3.5
- **선택한 기술·방식 (What)**:
  - **독립 AI Spring Boot 서버 (`:8081`, 옵션 A: DB 없는 순수 AI 서버)** 구축: `Java 21` 타깃(`options.release = 21`) + `Spring Boot 4.1.3` + `Gradle 9.9.4` + `LangChain4j 1.25.0 GA` + `Jackson 3` (`tools.jackson.databind.*`) + `Caffeine`
  - **역할별 모델 Bean 분리 (`GmsAiConfig`)**: `chatDialogueModel`(`gpt-6.1-sol`), `fastRefineModel`(`gpt-6-luna`), `evalModel`(`gpt-6.1-sol`), `reportModel`(`gpt-6-astra`), `gmsOpenAiRestClient`(`whisper-1`용), `aiAsyncExecutor`
  - **회복탄력성 공통 엔진 (`AiResilientExecutor` + `ChildSafeJsonOutputGuardrail` + `FallbackContentLoader`)**: 10초 타임아웃 + 검증/예외 시 최대 1회 재시도 + `places.default_content` / classpath JSON 즉시 대체
  - **보안·환경 설정**: `.gitignore`에 `.env` 등록, `.env.example` 제공, `application.yml`에 `spring.config.import: optional:file:.env[.properties]` 적용, `GmsAiProperties.toString()` 키 마스킹
- **대안 비교 및 선택 이유 (Why & Trade-offs)**:
  - **Spring Boot 4.1.3 + LangChain4j 1.25.0 Core GA 직접 Bean 등록 (vs `-spring-boot4-starter` beta)**: Spring Boot 4용 Starter가 아직 beta이고 단일 모델 Bean만 자동 등록하므로, Core GA로 4개 역할별 모델을 명시적으로 등록해 버전 충돌 0%와 멀티 모델 라우팅을 동시에 확보.
  - **`maxRetries(0)` + `AiResilientExecutor` 직접 제어**: `OpenAiChatModel` 내부 HTTP 재시도와 `OutputGuardrail` 재시도가 겹쳐 `NF1308` 10초 제한을 넘기는 문제를 막기 위해, HTTP 클라이언트 재시도는 `0`으로 끄고 전체 데드라인(`remainingMs`) 안에서 재시도와 타임아웃을 통제.
  - **옵션 A (DB 없는 순수 AI 서버)**: BE와 MySQL 스키마/트랜잭션 결합을 제거해 AI 서버 단독 기동·테스트 속도 극대화.
- **구현 방식 및 데이터 흐름 (How)**:
  - 호출 요청 → `AiResilientExecutor`가 전체 데드라인 계산 후 `aiAsyncExecutor`에서 `ChatModel` 호출 → `ChildSafeJsonOutputGuardrail`로 JSON/금지어 검증 → 실패 시 남은 시간 내 1회 재시도 → 타임아웃 또는 재실패 시 `FallbackContentLoader`로 DB `default_content` 또는 `resources/ai/fallback/*.json` 반환.
- **생성·수정 파일 및 의존성**:
  - 빌드/설정: `build.gradle`, `settings.gradle`, `gradlew`, `gradle/wrapper/*`, `.gitignore`, `.env.example`, `src/main/resources/application.yml`
  - 리소스: `src/main/resources/ai/fallback/playground-default.json`, `bakery-default.json`
  - Java 메인(18개): `OneStepAiApplication`, `config/*`(2), `common/model/*`(8), `common/guardrail/*`(1), `fallback/*`(4), `client/*`(3)
  - Java 테스트(5개): `FallbackContentLoaderTest`, `ChildSafeJsonOutputGuardrailTest`, `AiResilientExecutorTest`, `AiHealthControllerTest`, `GmsLiveSmokeTest`
- **테스트 검증 결과**:
  - 단위 테스트 (`./gradlew test --no-daemon --rerun-tasks`): **13/13 PASS** (`AiHealthControllerTest` 2, `AiResilientExecutorTest` 4, `ChildSafeJsonOutputGuardrailTest` 4, `FallbackContentLoaderTest` 3 / `GmsLiveSmokeTest` 1 skipped)
  - SSAFY GMS 라이브 스모크 테스트 (`./gradlew test --no-daemon -DrunLiveTests=true --tests "*GmsLiveSmokeTest*"`): **1/1 PASS** (`gpt-6-luna`, `fallback=false`, `attempts=1`, `elapsedMs=3277ms`, `ChildSafeJsonOutputGuardrail` 통과)
- **BE 연동 유의사항**: BE는 `RestClient` 타임아웃을 12~15초로 설정해 `:8081/api/ai/...` 호출. API 키 원문은 `.env` 또는 배포 시크릿으로만 주입.

### [4단계] WBS 4.6.1 — 위험 발화 감지·안정화 응답 **(완료, 2026-12-15)**
- **관련 요구사항 / WBS**: F1330, NF1306 / WBS 4.6.1 (+ 5·6단계 연동 세부 흐름 확정 & `ttsModel` 사전 설정)
- **선택한 기술·방식 (What)**:
  - **2계층 위험 발화 감지 파이프라인 (`SafetyGuardService`)**: Tier-1 0ms 결정론적 패턴 엔진(`RuleBasedSafetyDetector`, 우선순위 `SELF_HARM > VIOLENCE > ANXIETY`) + Tier-2 애매한 soft-cue에 한정한 `gpt-6-luna`(1cr, 3초 제한) 보조 분류
  - **프레임워크 레벨 차단 (`SafetyInputGuardrail`)**: `LangChain4j 1.25.0` `InputGuardrail` 구현으로 `AiServices` 호출 전 `UserMessage` 및 템플릿 변수를 선검사하고, 감지 시 `fatal(..., SafetyBlockedException)` 반환해 **LLM API 호출 자체를 원천 차단**
  - **안정화 문구 카탈로그 (`StabilizingMessageCatalog`)**: 평가·비난 금지어(`"틀렸어"`, `"안 돼"`, `"혼나"` 등) 없이 아동 정서 안정 및 보호자/어른 연결 안내 제공
  - **REST API (`SafetyController`)**: `POST /api/ai/safety/check` 제공 + 이후 영상편지 음성 코칭(방식 ①)을 위한 `AI_TTS_MODEL=gpt-4o-mini-tts` 설정·헬스체크 사전 반영
- **대안 비교 및 선택 이유 (Why & Trade-offs)**:
  - **단순 키워드 일치 vs 공백 제거 + 구문 조합 정규식**: `"새치기해서 화나"`, `"모래성이 무너져서 슬퍼"` 같은 `ANGRY`/`SAD` 학습 문장과의 오탐을 0%로 막고, `"자 해"`, `"죽 고 싶 어"` 같은 띄어쓰기 회피와 `"칼로 찔러버릴 거야"` 같은 활용형(`찌르`/`찔러`)까지 잡기 위해 공백 제거 정규화 문자열 기반 구문 패턴과 일상 갈등 예외 분리를 채택.
  - **전수 LLM 검사 vs Tier-1 규칙 + Soft-Cue 조건부 LLM**: 매 입력마다 LLM을 부르면 지연(0.5~1.5초)과 크레딧 낭비가 크므로, 명확한 위기 30개 유형은 0ms로 즉시 차단하고 애매한 위기 징후(`hasSoftRiskCue`)가 있을 때만 `gpt-6-luna`를 호출하도록 절충.
- **구현 방식 및 데이터 흐름 (How)**:
  - BE가 `POST /api/ai/safety/check` 호출 또는 향후 `AiServices`가 `SafetyInputGuardrail` 경유 → `RuleBasedSafetyDetector.detect(text)` 매칭 시 즉시 `blocked=true`, `shouldCreateAlert=true`, `detectionTier="RULE"` 반환 → BE는 `guardian_alerts` INSERT 후 `stabilizingMessage`만 노출(LLM 미호출).
  - 미매칭 & `hasSoftRiskCue=true` & `!mockEnabled && isApiKeyConfigured()`일 때만 `fastRefineModel`로 JSON 위험 분류 후 차단/통과 결정(실패·타임아웃 시 안전 통과).
- **생성·수정 파일 및 의존성**:
  - 신규(8): `src/main/java/com/onestep/ai/safety/` (`SafetyCheckRequest.java`, `SafetyCheckResult.java`, `StabilizingMessageCatalog.java`, `RuleBasedSafetyDetector.java`, `SafetyBlockedException.java`, `SafetyGuardService.java`, `SafetyInputGuardrail.java`, `SafetyController.java`)
  - 신규 테스트(3): `src/test/java/com/onestep/ai/safety/` (`SafetyDataset30Test.java`, `SafetyInputGuardrailTest.java`, `SafetyControllerTest.java`)
  - 수정(6): `.env.example`, `application.yml`, `GmsAiProperties.java`, `AiHealthController.java`, `AiResilientExecutorTest.java`, `AiHealthControllerTest.java` (`ttsModel` = `gpt-4o-mini-tts` 추가)
- **병합 시 유의사항**:
  - `SafetyController` HTTP 응답은 차단 시에도 `200 OK` + `blocked: true`를 반환하므로, BE `RestClient`는 HTTP 예외 처리가 아닌 `result.blocked()` 플래그 분기로 `guardian_alerts` 적재 여부를 결정하면 됨.
  - `LangChain4j 1.25.0`의 `DefaultAiServices`는 요청 전 `ChatModel` 메타데이터 getter(`defaultRequestParameters`, `provider`, `supportedCapabilities`)는 조회하지만 실제 추론(`chat`/`doChat`)은 `SafetyInputGuardrail` 차단 시 0회 호출됨을 테스트로 확인 완료.

### [5단계] WBS 4.4.3, 4.4.2, 4.4.7 — 경량 RAG + 짧은 대화 생성 **(완료, 2026-12-15)**
- **관련 요구사항 / WBS**: F1301, F1310, F1324, NF1303, NF1304, NF1306 / WBS 4.4.3, 4.4.2, 4.4.7
- **선택한 기술·방식 (What)**:
  - **경량 RAG (`com.onestep.ai.rag`)**: `DefaultRagCatalog`(12건) + `LightweightRagSelector`(장소+기술 > 공통+기술 > 장소/감정 보충 3단계 우선순위, 최대 3건)
  - **주제 추천 & 보호자 프롬프트 요약 (`com.onestep.ai.topic`)**: `TopicRecommendationEngine`(연속 방지 + 커스텀 40% 상한 + 최근 10세션 빈도 감쇠/약점 보정) + `TopicPromptSummarizerService`(`gpt-6-luna` 1cr, `SafetyGuardService` 선검사 + `POST /api/ai/topics/summarize`)
  - **방안 D 짧은 대화 엔진 (`com.onestep.ai.dialogue`)**: `SessionDraftCache`(Caffeine 30분 TTL) + `DialogueSessionService` + `DialogueController`
  - **확정 대화 생성 모델 및 속도 최적화 (`AI_CHAT_MODEL=gpt-4.1`, `jsonMode=true`)**:
    - ① **출력 토큰 ~50% 다이어트 (`parseCompactDraft`)**: LLM은 핵심 학습 3턴(`line`, `hint`, `ok`, `no`) + `closingLine`만 생성하고, 매 턴 고정 `'잘 모르겠어'` 선택지와 4턴(`CLOSING`) 2개 선택지(`isCorrect=null`)·메타 필드는 서버 `DialogueDraftValidator`가 자동 조립.
    - ② **Prompt Caching & JSON 강제**: 고정 교육 규칙을 `SystemMessage`, 세션 동적 정보를 `UserMessage`로 분리하고 `chatDialogueModel`에 `.responseFormat("json_object")` 적용.
    - ③ **오답/`'잘 모르겠어'` 규칙 반영**: `'잘 모르겠어'`는 **1차부터 즉시 `hint`**, 일반 오답 1차는 선택지 `npcReaction`, 2차 이상 실패 시 `hint` + `highlightCorrectChoice=true`, 동시에 백그라운드(`gpt-6-luna`)로 다음 턴 `npcLine` 비동기 리파인.
- **대안 비교 및 선택 이유 (Why & Trade-offs — 실제 SSAFY GMS 벤치마크 근거)**:
  - **`gpt-6.1-sol` (20cr) vs `gpt-4.1` (16cr)**: 실서버 벤치마크(`DialogueLatencyBenchmarkTest`) 결과 `gpt-6.1-sol`은 Full JSON(`10,034ms` 타임아웃), `reasoningEffort("low")`(`15,108ms` 타임아웃), 압축 JSON(`20,125ms` 타임아웃) 모두 10초 초과 실패했으며, `reasoning_effort="none"`·`"minimal"`은 GMS OpenAI API가 HTTP 400으로 거부함.
  - 반면 **`gpt-4.1` (비추론 플래그십, 16cr)**은 Full JSON `5,543ms` → 1번 출력 다이어트 `3,744ms` → **1+3번(`System/User` 분리 + `json_object` + 출력 다이어트) `2,355ms`(`604자`)**로 단축되어 `NF1303`(5초 이내 목표)과 `NF1308`(10초 제한)을 동시 충족하고 회당 비용도 20% 절감(20cr → 16cr). *(영상편지 판정 `AI_EVAL_MODEL`은 6단계 테스트 시점에 별도 확정 예정.)*
- **구현 방식 및 데이터 흐름 (How)**:
  - `POST /api/ai/dialogue/sessions/draft`: `TopicRecommendationEngine` 주제 선정 → `LightweightRagSelector` 2~3건 추출 → `gpt-4.1` 1회 호출(`AiResilientExecutor` 10초/1회 재시도, 실패 시 `FallbackContentLoader`) → `SessionDraftCache` 저장 후 **1턴** 즉시 반환.
  - `POST /api/ai/dialogue/sessions/{id}/refine`: 자유 입력/선택 텍스트 `SafetyGuardService` 선검사 → `0ms` 즉시 반응/힌트 반환 + `aiAsyncExecutor`로 다음 턴 리파인 비동기 저장.
  - `POST /api/ai/dialogue/sessions/{id}/next-turn`: 칭찬 반응과 리파인 완료(또는 원본) 다음 턴을 `0ms` 대기로 반환. `DELETE .../draft`: 캐시 정리.
- **생성·수정 파일 및 의존성**:
  - 신규 메인(21): `rag/*`(3: `RagDocumentInput`, `DefaultRagCatalog`, `LightweightRagSelector`), `topic/*`(7: `TopicCandidate`, `ChildProfileContext`, `TopicRecommendationEngine`, `TopicSummarizeRequest`, `TopicSummarizeResponse`, `TopicPromptSummarizerService`, `TopicController`), `dialogue/*`(11: `CreateDraftRequest`, `CreateDraftResponse`, `RefineTurnRequest`, `RefineTurnResponse`, `NextTurnRequest`, `NextTurnResponse`, `SessionDraftCache`, `DialoguePromptBuilder`, `DialogueDraftValidator`, `DialogueSessionService`, `DialogueController`)
  - 신규 테스트(8): `LightweightRagSelectorTest`, `TopicRecommendationEngineTest`, `TopicControllerTest`, `DialogueDraftValidatorTest`, `DialogueSessionServiceTest`, `DialogueControllerTest`, `DialogueLiveQualityTest`, `DialogueLatencyBenchmarkTest`
  - 수정(6): `.env.example`, `application.yml`, `GmsAiProperties.java`, `GmsAiConfig.java` (`AI_CHAT_MODEL=gpt-4.1`, `jsonMode=true`), `AiHealthControllerTest.java`
  - **임상·안정성 후속 보강 (2026-12-16)**: `ChildLevelTimings`(`comm_level` 1/2/3별 `6.0/4.5/3.5s` 전환 권장), `SessionDraftCache` TTL `30분 → 60분` 연장, `DialogueSessionService` 장소 일치 Fallback 강화, `bakery-default.json` 직관적 힌트 보강, `SafetyGuardService` LLM 분류기 타임아웃 `3s → 5s`, `StabilizingMessageCatalog` 2문장 가독성 개선 반영.
- **실측·테스트 검증 결과**:
  - 단위·HTTP 통합 테스트 (`./gradlew test --no-daemon --rerun-tasks`, `mock-enabled=true`): **77/77 PASS** (0 실패, 경고 0건 / 라이브 3종 skipped)
  - 최종 실서버 E2E 검증 (`DialogueLiveQualityTest` — `-DrunLiveTests=true`):
    - 보호자 주제 요약(`gpt-6-luna`, 1cr): **`3,779ms`**, `fallback=false`
    - 4턴 대화 Draft 생성(`gpt-4.1`, `jsonMode=true`, 16cr): **`3,401ms`** (`NF1303` 5초 이내 통과), `fallback=false`, `ragDocsUsed=3`, 1~4턴 이모지·선택지·힌트 정상 생성
    - 오답 선제 비동기 리파인(`gpt-6-luna`, 1cr): 동기 응답 **`1ms`**(`syncReturnMs=1`), `refinedApplied=true` 확인
- **병합 시 유의사항**:
  - 로컬 `.env`에서 `AI_CHAT_MODEL=gpt-4.1`로 맞추면 실서버 동작 시 기본값과 일치합니다.
  - BE는 `places.default_content`와 `rag_documents`를 함께 넘기거나 생략해도 AI 서버가 내장 기본값(`DefaultRagCatalog`, `FallbackContentLoader`)으로 무중단 대응합니다.

### [6단계] WBS 4.5.1, 4.5.2, 4.5.4, 4.5.5 — 영상편지 AI 파이프라인 **(완료, 2026-12-16)**
- **관련 요구사항 / WBS**: F1325, F1326, F1327, F1328, NF1304, NF1305 / WBS 4.5.1, 4.5.2, 4.5.4, 4.5.5
- **선택한 기술·방식 (What)**:
  - **영상편지 통합 백엔드 (`com.onestep.ai.videoletter`, 15파일)**:
    - ① **예외 & 안전 선검사**: `NO_FACE`/`NO_RESPONSE` (`F1329`) 즉시 처리 → `whisper-1` 메모리 STT → `SafetyGuardService` (`F1330`) 위험 발화 사전 차단
    - ② **2계층 하이브리드 공감 발화 판정 (`AI_EVAL_MODEL=gpt-4.1`, `jsonMode=true`)**: 명확한 감정·공감 표현은 `Tier-1` `0ms` 키워드 판정, 애매한 발화만 `Tier-2` `gpt-4.1` 초경량 2필드 JSON 판정
    - ③ **`0ms` 캐시 기반 4분기 음성 코칭 (`CoachingAudioCache` + `OpenAiTtsClient`)**: 전역 고정 표정 보정 6종 + 칭찬 브릿지 2종(영구 캐시) + `SCR-SES-002` 시나리오 연동 인사·말하기 힌트·축하 음성 3종 사전 합성
    - ④ **오답 누적 이력 추적 (`VideoLetterSessionTracker`)**: 총 오답/표정 오답/발화 오답 카운트 + 시도별 혼동 감정·실제 발화 누적 기록 (`GET /sessions/{id}/summary`로 7단계 리포트 연동)
  - **브라우저 AI 모듈 (`mediapipe-client/`, 8파일)**:
    - 5감정 Blendshape 분류 + 정면 중립 캘리브레이션 + EMA 스무딩 + 부위별 `expressionCue` 추출
    - NPC 방향(`LEFT`/`RIGHT`/`TOP`/`BOTTOM`/`CENTER`) 기준 홍채 눈맞춤 비율(`0~100%`) + 발화 직전 `2.0초` 버퍼 + 피크-윈도우 표정 판정
    - **아동 조작 최소화 핸즈프리 VAD**: 주변 소음 500ms 보정 + `isNpcSpeaking` 에코 차단 + `comm_level`별 침묵 종료(`4.5s/3.5s/3.0s`) & 무응답(`15s/12s/10s`) 자동 감지 (`SCR-SES-002` 수락/거절 버튼은 명시적 수동 유지)
- **대안 비교 및 선택 이유 (Why & Trade-offs — 실제 SSAFY GMS 벤치마크 근거)**:
  - **핸즈프리 VAD + 피크-윈도우 (vs 말하기 버튼 누름 + 2.5초 표정 유지)**: 지적·경계선 지능 아동이 말하기 버튼을 누른 채 표정을 2.5초 유지하며 동시에 발화하는 이중 과제 부담을 제거. 말할 때 입이 움직여 표정 점수가 잠깐 흔들려도 발화 직전 2초 버퍼 + 피크(`>=0.55 & >=30%` 또는 `>=400ms`)로 자연스러운 성공 인정.
  - **`CoachingAudioCache` 사전 합성 (vs 실패 후 매번 TTS 합성)**: 실측 `gpt-4o-mini-tts` 1회 합성은 `2,445ms`(`96000 bytes` MP3) 소요되어 피드백이 2.5초 이상 늦어지므로, 전환 예고 카드(`SCR-SES-002`) 대기 시간에 사전 합성하여 실패 즉시 `0ms`로 코칭 재생.
  - **Tier-2 판정 모델 비교 실측 (`VideoLetterEvalBenchmarkTest`, `-DrunLiveTests=true`)**:
    - **`gpt-4.1` (16cr, 확정)**: 공감 발화 `2,009ms`(`true`), 주제 이탈 `1,475ms`(`false`), **평균 `1.74s`** · 2/2 정확 판정
    - `gpt-4o-mini` (2cr): 공감 `3,354ms`, 이탈 `1,220ms`, 평균 `2.29s`
    - `gpt-6-luna` (1cr): 공감 `2,512ms`, 이탈 `2,663ms`, 평균 `2.59s`
    - 따라서 5단계와 동일하게 `gpt-4.1` (`jsonMode=true`)로 통일하여 추론 지연 스파이크 없이 평균 `1.74s`를 확보하고, 75% 수준의 명확한 발화는 Tier-1 `0ms`로 처리해 크레딧도 절감.
- **구현 방식 및 데이터 흐름 (How)**:
  - `SCR-SES-002` 진입(`POST /prepare` + `GET /coaching-pack` + `preloadFaceLandmarker()`) → 아동이 수락 버튼 클릭 → `SCR-SES-003` 진입 즉시 `greetingClip` 자동 재생(재생 중 VAD 정지) → 핸즈프리 발화 시작/침묵 종료 → `/evaluate-audio` (또는 `/evaluate`) 호출 → 성공 시 `celebrateClip` + 종료 애니메이션 / 실패 시 `failureReason`(표정만 오답, 말만 오답, 둘 다 오답)에 따른 `feedbackAudios[]` 순차 재생(`<=50%` 볼륨) → `2회` 실패 시 모범 답안 제시 후 `3회` 따라 하기 안내.
- **생성·수정 파일 및 의존성**:
  - Java 메인(16): `common/model/ChildLevelTimings.java`, `videoletter/*`(15: `ExpressionCue`, `VideoLetterFailureReason`, `FeedbackAudioClip`, `VideoLetterAttemptRecord`, `VideoLetterSessionTracker`, `PrepareVideoLetterRequest`, `PrepareVideoLetterResponse`, `CoachingAudioCache`, `WhisperSttClient`, `OpenAiTtsClient`, `VideoLetterPromptBuilder`, `VideoLetterResponseParser`, `VideoLetterEvaluateRequest`, `VideoLetterEvaluateResponse`, `VideoLetterService`, `VideoLetterController`)
  - Java 테스트(3): `VideoLetterServiceTest`, `VideoLetterControllerTest`, `VideoLetterEvalBenchmarkTest`
  - FE 모듈(`mediapipe-client/`, 8): `package.json`, `README.md`, `src/types.js`, `src/emotionClassifier.js`, `src/eyeContactTracker.js`, `src/voiceActivityDetector.js`, `src/useVideoLetterAi.js`, `tests/videoLetterAi.test.js`
  - 수정(5): `.env.example`, `application.yml`, `GmsAiProperties.java`, `GmsAiConfig.java`(`AI_EVAL_MODEL=gpt-4.1`, `jsonMode=true`), `AiHealthControllerTest.java`
- **실측·테스트 검증 결과**:
  - Browser/Node 모듈 테스트 (`node --test tests/videoLetterAi.test.js`): **6/6 PASS** (`52.68ms`)
  - Java 단위·HTTP 통합 테스트 (`./gradlew test --no-daemon --rerun-tasks`): **82/82 PASS** (0 실패, 경고 0건 / 라이브 4종 skipped)
  - 실서버 GMS 검증: `gpt-4o-mini-tts` 2,445ms(96KB MP3) 확인 + `VideoLetterEvalBenchmarkTest` `gpt-4.1` 평균 `1.74s` 2/2 정확 판정
- **병합 시 유의사항**:
  - 로컬 `.env`에 `AI_EVAL_MODEL=gpt-4.1`을 설정하면 실서버 기본값과 일치합니다.
  - BE는 `4턴 → VIDEO_LETTER` 선택 시 `DELETE /api/ai/dialogue/sessions/{id}/draft`를 호출하지 말고 `POST /api/ai/video-letter/sessions/{id}/prepare`를 먼저 호출한 뒤, 영상편지 종료(`DONE`) 시 캐시를 정리해야 시나리오 맞춤 인사·모범 말하기 힌트가 유지됩니다.
  - `SCR-SES-002`는 자동 전환 없이 아동이 수락/거절 버튼을 누를 때까지 유지합니다.

### [7단계] WBS 4.7.1 — AI 성장 리포트 생성 + 1~6단계 ERD 정합 보완 **(완료, 2026-12-16)**
- **관련 요구사항 / WBS**: F1314 / WBS 4.7.1 (+ 1~6단계 ERD v5 매핑 검증 및 임상 데이터 수집 보강)
- **선택한 기술·방식 (What)**:
  - **한국 아동발달센터 표준 기반 리포트 구조 (`com.onestep.ai.report`, 11파일)**:
    - 실제 국내 언어발달센터·사회성 그룹치료 경과보고서의 **SOAP(O 객관적 수행 / A 임상 소견 / P 차기·가정연계 계획)** 및 **강점 우선(Strengths-First) · 비낙인 원칙** 적용
    - ① 회기 개요 및 보호자 강점 요약 → ② 수용·사회인지(짧은 대화 1~3턴, `'잘 모르겠어'`와 오답 분리, 촉구 수준 5단계) & 표현·화용·비언어(영상편지 1~3차, 표정/눈맞춤 추이, 실제 발화·어절 수·발화 개시 잠복기) → ③ 상담사·언어재활사용 임상 종합 소견(수용 vs 표현 격차 5분류, 혼동 감정 패턴, 인지 부하/주의집중 해석) → ④ 안전·정서 관찰 보고(`guardian_alerts` 통합) → ⑤ 차기 회기 중재 방향 → ⑥ RAG 기반 비중복 가정연계 지도계획 2종(핵심 10분 + 일상 5분 + 부모님 대화 예시 스크립트) → ⑦ `child_learning_profiles` 8필드 스냅샷 갱신 객체(`UpdatedLearningProfile`)
  - **확정 모델 & 타임아웃 (`AI_REPORT_MODEL=gpt-6-astra`, `AI_REPORT_TIMEOUT_SECONDS=60`, `jsonMode=true`)**: 실시간 대화(`10초`)와 분리해 비동기 생성의 안정성 확보
  - **기존 ERD v5 무변경(0건 수정) · 매핑 허점 7건 보완 및 임상 Optional 지표 확장**:
    - `NO_FACE`/`NO_RESPONSE` 시 `isExpressionOk`/`isSpeechOk`를 `BOOLEAN NULL` 규약에 맞춰 `null` 유지(통계 왜곡 제거), `confidence`(`0~1`)·`eyeContactRatio`(`0~100`) 범위 클램핑
    - `VideoLetterEvaluateResponse` 최상위에 `peakConfidence`·`targetMatchRatio` 노출, `CreateDraftResponse`에 `episodeSummary` 추가, `ChildProfileContext`에 `child_learning_profiles` 2군 5필드 연결 + 프롬프트 반영
    - `mediapipe-client/`·요청 DTO에 `responseLatencyMs`, `speechStartLatencyMs`, `speechDurationMs`, `targetMatchedDurationMs`, `facePresenceRatio`, `lowVolumeDetected`, `emotionScores` Optional 수집 추가(기존 테이블 무변경)
- **실측 모델 비교 (`ReportModelBenchmarkTest`, `-DrunLiveTests=true`, 동일 아동 회기 기준)**:

| 모델 (크레딧) | `jsonMode` | 소요 시간 | JSON 검증 | `summary` / `homeMission` 길이 | 임상·부모 보고서 특징 비교 |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **`gpt-4.1`** (`16cr`) | `true` | **`17,573ms`** | PASS | `2,324자` / `442자` | 가장 빠르고 16cr로 경제적. 수치 요약은 정확하나 `homeMission`이 간략하고 `comm_level` 대기시간 권장이 다소 일반적(잠복기 5.15s 상황에서 3초 권장 출력) |
| **`gpt-6.1-sol`** (`20cr`) | `false` *(API가 `json_object` 미지원 → 텍스트 JSON 폴백)* | **`39,403ms`** | PASS | `3,127자` / `896자` | `VOICE_COACHED_2ND` vs 독립 수행 구분, 기록 범위 한계 명시, 잠복기 반영 "최소 5초 대기", 아이 작품 대신 부모 블록 무너뜨리기 가정 미션 등 임상 엄밀도 우수 *(단 `reportModel` 빈을 `jsonMode=false`로 조정 필요)* |
| **`gpt-6-astra`** (`100cr`, **확정**) | `true` | **`41,300ms`** | PASS | **`3,357자` / `954자`** | **최고 임상 완성도**: 수용/표현 세부 지원도 분리, 단일 회기·자동 인식값 과해석 경계, 잠복기 5150ms 반영 6초 대기 제언, 직전 미션 중복 회피 + 눈맞춤·표정 비강요 원칙 반영한 실전형 인형극·일상 대화 미션 생성 *(안정성 확보 위해 타임아웃 `60초` 확정)* |
- **구현 방식 및 데이터 흐름 (How)**:
  - `POST /api/ai/reports/generate`: `ClinicalMetricsAnalyzer`가 BE 전달 7~9번 집계 + `VideoLetterSessionTracker` 백업 + 안전 알림을 `0ms`로 결정론적 사전 계산 → `LightweightRagSelector`가 약한 감정·기술 기준 `rag_documents` 2~3건 선별 → LLM 호출(실패 시 1회 재시도 후 안전 템플릿 + `status=FAILED`, `retryRecommended=true`) → `ReportMarkdownFormatter`로 기존 `summary`/`home_mission` 포맷 조립 반환.
- **생성·수정 파일 및 의존성**:
  - 신규(15): `common/model/SessionStatus.java`, `ReportStatus.java`, `report/*` 11파일(`ReportGenerateRequest`, `ClinicalMetricsSummary`, `UpdatedLearningProfile`, `GrowthReportDetail`, `ReportGenerateResponse`, `ClinicalMetricsAnalyzer`, `ReportPromptBuilder`, `ReportResponseParser`, `ReportMarkdownFormatter`, `GrowthReportService`, `ReportController`) + 테스트 4파일(`ClinicalMetricsAnalyzerTest`, `GrowthReportServiceTest`, `ReportControllerTest`, `ReportModelBenchmarkTest`)
  - 수정(19): `.env.example`, `application.yml`, `GmsAiProperties.java`, `GmsAiConfig.java`, `AiHealthController.java`, `ChildProfileContext.java`, `CreateDraftResponse.java`, `DialogueSessionService.java`, `DialoguePromptBuilder.java`, `RefineTurnRequest.java`, `NextTurnRequest.java`, `VideoLetterAttemptRecord.java`, `VideoLetterSessionTracker.java`, `VideoLetterEvaluateRequest.java`, `VideoLetterEvaluateResponse.java`, `VideoLetterService.java`, `CoachingAudioCache.java`, `VideoLetterController.java`, `mediapipe-client/src/{voiceActivityDetector,eyeContactTracker,useVideoLetterAi}.js` + 테스트 7파일(`SafetyInputGuardrailTest`, `SafetyDataset30Test`, `DialogueSessionServiceTest`, `VideoLetterServiceTest`, `AiHealthControllerTest`, `AiResilientExecutorTest`, `videoLetterAi.test.js`)
- **실측·테스트 검증 결과**:
  - Browser/Node 모듈 (`node --test tests/videoLetterAi.test.js`): **6/6 PASS** (`51.18ms`)
  - Java 단위·HTTP 통합 (`./gradlew test --no-daemon --rerun-tasks`): **86/86 PASS** (0 실패, 경고 0건 / 라이브 5종 skipped)
  - 실서버 3모델 비교 (`ReportModelBenchmarkTest`): `gpt-4.1`(17.6s)·`gpt-6.1-sol`(39.4s)·`gpt-6-astra`(41.3s) 모두 유효 리포트 생성 PASS
- **병합 시 유의사항**:
  - 기존 ERD 12테이블 수정 0건(`summary`·`home_mission` 2컬럼에 완성형 보고서 그대로 저장 가능). BE SQL 집계 시 `'잘 모르겠어'`(`is_unknown=true`) 행을 오답률 모수에서 제외하고, `video_letter_attempts` `NO_FACE`/`NO_RESPONSE`는 `is_expression_ok`/`is_speech_ok = NULL`로 저장해야 리포트 수치가 일치함.
  - 리포트 생성 완료 후 BE는 `DELETE /api/ai/video-letter/sessions/{id}/cache`와 `DELETE /api/ai/dialogue/sessions/{id}/draft`로 AI 서버 메모리 캐시를 정리.

### [8단계] WBS 5.1, 5.2 — 전 주기 통합 검증 및 최종 기능명세서 작성 **(완료, 2026-12-16)**
- **관련 요구사항 / WBS**: MVP AI 전체 (`F1301`, `F1310`, `F1314`, `F1324`, `F1325~F1330`, `NF1303~NF1308`) / WBS 5.1, 5.2
- **수행 내용 (What & How)**:
  - **전 주기 HTTP E2E 통합 테스트 (`OneStepAiEndToEndIntegrationTest.java`)**: `GET /health` → `POST /topics/summarize` → `POST /safety/check` → `POST /dialogue/sessions/draft` → `/refine` → `/next-turn` 1~4턴 → `GET /coaching-pack` & `POST /prepare` → `POST /evaluate`(클램핑·코칭) → `POST /evaluate-audio`(멀티파트 성공) → `GET /summary` → `POST /reports/generate` → `DELETE /video-letter/.../cache` & `DELETE /dialogue/.../draft` → 정리 확인까지 12단계를 실제 Spring Boot HTTP 서버에서 검증.
  - **FE 연동 가이드 최신화 (`mediapipe-client/README.md`)**: 핸즈프리 VAD, `SCR-SES-002` 수동 버튼 유지, `comm_level` 1~3 타이밍표, 임상 확장 필드 동기화.
  - **팀원 공유·발표용 최종 기능명세서 작성 ([AI_FUNCTIONAL_SPEC.md](file:///Users/ryuheebaek/projects/oneSetp/docs/ai/AI_FUNCTIONAL_SPEC.md))**: AI 아키텍처, 모델 6종 선택 근거, F/NF 매핑표, REST API 15종 전체 명세, FE 연동 가이드, ERD v5 정합 체크리스트, 실행·테스트 절차 정리.
- **최종 테스트 통과 현황**:
  - `./gradlew test --no-daemon --rerun-tasks`: **97/97 PASS** (`OneStepAiEndToEndIntegrationTest` + `ponytail-audit` + 교차검증 보완 단위/통합 테스트 포함, 실패 0, 경고 0 / 옵트인 라이브 5종 skipped)
  - `node --test tests/videoLetterAi.test.js`: **7/7 PASS** (`52.90ms`)
  - 실서버 라이브 재검증: `GmsLiveSmokeTest` (`3,507ms`, `fallback=false`), `DialogueLiveQualityTest` (`gpt-4.1` Draft `3,550ms`, 주제 요약 `4,212ms`, 오답 리파인 `1ms`) PASS; 벤치마크 3종(`DialogueLatencyBenchmarkTest`, `VideoLetterEvalBenchmarkTest`, `ReportModelBenchmarkTest`) 사전 실측 PASS.
- **교차검증 불일치 4건 추가 보완 (2026-12-16)**:
  - **`F1329` #2**: `VideoLetterService.buildAndRecordExceptionResponse`에서 `NO_RESPONSE` 발생 시 `showModelAnswer=true`, 모범 표정 가이드·모범 발화(`modelAnswerExpressionGuide`, `modelAnswerSpeech`) + 격려 메시지(`npcReaction`) 반환하도록 수정 (`isSpeechOk=null`·오답 미산입 규약 유지).
  - **`F1326` #2**: `CoachingAudioCache.getSpeechRetryNudgeClip` + `VideoLetterService` 분기로 **1차 실패(`attemptNo=1`) 시 `SPEECH_RETRY_NUDGE` 비스포일러 재도전 음성/대사**를 사용하고, **2차 실패(`attemptNo=2`) 시에만 `SCENARIO_SPEECH_HINT` + 모범 답안**을 노출하도록 분리.
  - **`F1310` #2·#7**: `playground-default.json`·`bakery-default.json` 전 턴 1문장 통일, `FallbackContentLoader` `comm_level` 1~3 자동 적응 + `DialogueDraftValidator` 문장 수(`<=2`)·어절 수(`L1<=4 / L2<=7 / L3<=10`) 검증 보강.
  - **문서 정합성**: `AI_FUNCTIONAL_SPEC.md`, `learning-content-spec.md`, `AI_DEV_SPEC_LOG.md` 상호 일치 동기화.
- **리포트 계약 `detail` 단일화 반영 (2026-12-17)**:
  - `ReportGenerateResponse`에서 최상위 `metrics`(`ClinicalMetricsSummary`) 필드를 제거(13필드 → 12필드)하고, `ClinicalMetricsAnalyzer`/`ClinicalMetricsSummary`는 AI 서버 내부 환각 방지·프롬프트 근거 계산 전용으로 유지.
  - BE `guardian_reports`는 `detail (JSON)` 1컬럼만 추가 저장하며, 대시보드 차트 수치는 7~9번 테이블 SQL 집계로 단일화. (`./gradlew test` **97/97 PASS**, `node --test` **7/7 PASS** 재검증 완료)
- **2차 `ponytail-audit` 비의도 버그·성능·동시성 일괄 보완 (2026-12-17, #7 DB JSON 우선순위 설계 의도 외 8건 수정)**:
  - **브라우저(`useVideoLetterAi.js`)**: `NO_RESPONSE` 시 `MediaRecorder` 재시작(새 WebM 헤더 보장) 및 `preloadFaceLandmarker` 실패 시 `loadingPromise` 초기화 재시도 가능 처리 (`videoLetterAi.test.js` **9/9 PASS**).
  - **영상편지(`VideoLetterService`, `VideoLetterSessionTracker`, `CoachingAudioCache`)**: 2차 시도 `NO_FACE` 시 `showModelAnswer=false` 고정 및 `NO_FACE` 오답 미산입, `getGlobalCoachingPack()` 8종 병렬 합성, `prepareSession` 캐시 `computeIfPresent` 원자적 교체.
  - **HTTP 타임아웃·취소·가드레일(`GmsAiConfig`, `AiResilientExecutor`, `WhisperSttClient`, `OpenAiTtsClient`, `TopicPromptSummarizerService`, `AiHealthController`)**: `gmsOpenAiRestClient` connect(`5s`)/read(`timeoutSeconds`) 타임아웃 및 `future.cancel(true)` 추가, 주제 요약 `@SystemMessage/@UserMessage` 분리로 안전 검사 1회 단일화, 미사용 `PromptTestRequest.prompt` 정리.
- **BE 연동 방어 개선 2건 (`ReportPromptBuilder`, `GrowthReportService`, `ClinicalMetricsAnalyzer`, `EmotionType`, `VideoLetterEvaluateRequest`, `ReportGenerateRequest`)**: `previousBaseline=null` 시 `childProfile.lastHomeMission`/`completedSessionCount` 폴백 보강 및 `emotionScores`를 `Map<String, Double>`로 수신해 대소문자·공백·미지원 키 방어 정규화(`EmotionType.normalizeEmotionScores`, 400 방지).
- **BE 실연동 검수 수정 6건 (`12/18`)**: ① `WhisperSttClient`·`GmsAiConfig` HTTP/1.1 + `Content-Length` 명시 multipart 직렬화(Cloudflare 400 해결) 및 STT 외부 실패 `503`(`WhisperSttException`) vs 무응답 `NO_RESPONSE` 분리, ② `ClinicalMetricsAnalyzer.averageNonNull` `null` 필터링, ③ `RuleBasedSafetyDetector` `"없어졌으면"`/`"사라졌으면"`/`"부수고 싶어"` 보강, ④ `DialogueDraftValidator`·`DialogueSessionService`·`FallbackContentLoader` 1~3턴 정답·오답 셔플(`"잘 모르겠어"` 3번 고정), ⑤ `ChildProfileContext.emotionStats` 수신 및 누적, ⑥ `KoreanParticles` 받침 기반 호격/서술격 조사(`"하늘아"`, `"지민이야"`) 적용.
- **30,000 Credit 예산 최적화 (`12/18`)**: `AI_REPORT_MODEL` 기본값을 `gpt-6-astra`(100cr) → **`gpt-4.1`(16cr)**로 전환하고, `CoachingAudioCache.prepareSession`에서 말하기 힌트(`SCENARIO_SPEECH_HINT`) TTS(20cr)를 사전 합성하지 않고 **실제 2차 발화 실패 시에만 지연 합성+캐싱**하도록 변경.
- **`ponytail-audit` 품질·부하·보안 하드닝 추가 반영 (의도된 설계 #12, #14, #15 제외 12건 전부 수정)**:
  - **부하/동시성(#1, #7, #13)**: `aiAsyncExecutor` Java 21 가상 스레드 전환(스레드 풀 데드락 제거), `CoachingAudioCache` 전역 캐시 `computeIfAbsent` 싱글플라이트 & `prepareSession` 인사 외 힌트/축하 진정한 비동기 처리, `FallbackContentLoader` classpath 캐싱
  - **안전/보안(#2, #4, #6, #8)**: `SafetyGuardService` Tier-2 `risk=true` 시 Fail-Closed(`ANXIETY` 폴백), `POST /api/ai/health/prompt-test` 고정 1줄 프롬프트 제한, `DialogueSessionService` 비동기 리파인 `comm_level` 글자수 제한 추가, `TopicPromptSummarizerService` LangChain4j `AiServices` + `SafetyInputGuardrail` 실연동
  - **연동/기능(#3, #5, #9, #10, #11)**: `mediapipe-client` NPC 발화 중 무응답 타이머 제외 및 `NO_RESPONSE` 시 버퍼/오디오 초기화, `application.yml` 멀티파트 `10MB/12MB` 상향 + `GlobalApiExceptionHandler`(400/413/500 JSON), `DefaultRagCatalog` 12건 `[가정 연계 활동]` 보강, 미사용 `spring-boot-starter-validation`·`buildDraftPrompt` 제거 및 `EmotionType`·`stripMarkdownFence` 공통화, 위험 분기 단위 테스트 8건 추가
- **FE 병합 후 남은 현장 검수 2건**: `NF1304`(실웹캠 5감정×20장 정확도 ≥70%), `NF1305`(Chrome DevTools Network 탭 원본 영상 미전송 캡처).

---

## 8. 외부 의존성 및 환경변수 관리표

> **보안 원칙**: 실제 API 키 값은 본 문서나 Git 저장소에 절대 기록·커밋하지 않습니다. 변수명, 용도, 필수 여부, 기본값 유무만 기록합니다.

### 8.1 AI 서버 의존성 (`build.gradle` — `Spring Boot 4.1.3 · Java 21 타깃`)
| 라이브러리 / 패키지 | 버전 | 용도 | 비고 |
| :--- | :--- | :--- | :--- |
| `org.springframework.boot:spring-boot-starter-webmvc` | `4.1.3` (Boot 관리) | 독립 AI 서버 HTTP REST API (`Jackson 3` 포함) | 포트 `8081` |
| `org.springframework.boot:spring-boot-starter-restclient` | `4.1.3` (Boot 관리) | `RestClient` 기반 `whisper-1` 멀티파트 STT 호출 (`10MB` 상한 설정) | 6단계 사용 |
| `dev.langchain4j:langchain4j` | `1.25.0` | `ChatModel`, `OutputGuardrail`/`InputGuardrail`, `@AiService` | Core GA |
| `dev.langchain4j:langchain4j-open-ai` | `1.25.0` | OpenAI 호환 `OpenAiChatModel` (SSAFY GMS `baseUrl` 지정) | Core GA |
| `com.github.ben-manes.caffeine:caffeine` | Boot BOM 관리 | 방안 D `SessionDraftCache` 인메모리 TTL 캐시 | 5단계 사용 |
| `org.springframework.boot:spring-boot-starter-test` | `4.1.3` (Boot 관리) | JUnit 5, AssertJ 단위/통합 테스트 | |

### 8.2 FE 의존성 (`mediapipe-client/`)
| 라이브러리 / 패키지 | 버전 | 용도 | 비고 |
| :--- | :--- | :--- | :--- |
| `@mediapipe/tasks-vision` | `^0.10.18` (peerDependency) | `FaceLandmarker` 표정 인식(5감정) + 홍채 눈맞춤 + 피크-윈도우 + 핸즈프리 VAD | 브라우저 내 처리(영상 미전송 `NF1305`), Node 22 ESM 단위 테스트(`18/18 PASS`) 검증 완료 |

### 8.3 환경변수 목록 (`.env.example` · `application.yml` 일치)
| 환경변수명 | 사용처 | 필수 여부 | 기본값 | 설명 |
| :--- | :--- | :--- | :--- | :--- |
| `AI_SERVER_PORT` | AI 서버 | 선택 | `8081` | 독립 AI 서버 HTTP 포트 |
| `AI_SERVER_ADDRESS` | AI 서버 | 선택 | `127.0.0.1` | 바인딩 주소 (내부망 컨테이너 접근 시 `0.0.0.0`) |
| `AI_INTERNAL_API_KEY` | AI 서버 | 선택 | 빈 값(비활성) | 설정 시 `GET /api/ai/health` 제외 `/api/ai/**` `X-AI-INTERNAL-KEY` 헤더 검증 |
| `GMS_API_KEY` | AI 서버 | 필수(운영) | 빈 값(Mock 대체) | SSAFY GMS API 인증 키 (`.env`에만 저장, Git 미커밋) |
| `GMS_OPENAI_BASE_URL` | AI 서버 | 선택 | `https://gms.ssafy.io/gmsapi/api.openai.com/v1` | SSAFY GMS OpenAI 프록시 Base URL |
| `AI_CHAT_MODEL` | AI 서버 | 선택 | `gpt-4.1` | 짧은 대화 4턴 Draft 생성 모델 (`16 Credit`, `jsonMode=true`) |
| `AI_FAST_MODEL` | AI 서버 | 선택 | `gpt-6-luna` | 방안 D 오답 선제 리파인·프롬프트 요약 모델 |
| `AI_EVAL_MODEL` | AI 서버 | 선택 | `gpt-4.1` | 영상편지 공감 발화 Tier-2 판정 모델 (`16 Credit`, `jsonMode=true`, 6단계 실측 평균 `1.74s` 확정) |
| `AI_REPORT_MODEL` | AI 서버 | 선택 | `gpt-4.1` | 비동기 AI 성장 리포트 모델 (`16 Credit`, `jsonMode=true`, `gpt-6-astra` 대비 6.2배 비용 절감 및 17.6s 응답) |
| `AI_STT_MODEL` | AI 서버 | 선택 | `whisper-1` | 영상편지 음성 인식(STT) 모델 |
| `TYPECAST_API_KEY` | AI 서버 | 선택 | 빈 값(음성 없이 텍스트만) | Typecast TTS 인증 키 (`.env`에만 저장, Git 미커밋) |
| `TYPECAST_BASE_URL` | AI 서버 | 선택 | `https://api.typecast.ai` | Typecast API Base URL |
| `TYPECAST_MODEL` | AI 서버 | 선택 | `ssfm-v30` | Typecast TTS 모델 |
| `TYPECAST_LANGUAGE` | AI 서버 | 선택 | `kor` | Typecast TTS 언어 |
| `TYPECAST_VOICE_DEFAULT` / `MINSU` / `JIYU` | AI 서버 | 선택 | `.env.example` 기본값 | 영상통화 안내 / 민수 피드백 / 지유 피드백 보이스 ID |
| `TYPECAST_VOLUME` / `AUDIO_PITCH` / `AUDIO_TEMPO` | AI 서버 | 선택 | `100` / `0` / `0.95` | Typecast 출력 음량·피치·속도 |
| `TYPECAST_TIMEOUT_SECONDS` | AI 서버 | 선택 | `6` | Typecast 요청 1건 타임아웃(초, 동시 2건 순서 대기 최대 10초는 별도) |
| `AI_TIMEOUT_SECONDS` | AI 서버 | 선택 | `10` | 실시간 대화·판정 LLM 호출 타임아웃(`NF1308` 10초 초과 시 Fallback) |
| `AI_REPORT_TIMEOUT_SECONDS` | AI 서버 | 선택 | `60` | 비동기 AI 성장 리포트 생성 전용 타임아웃(초) |
| `AI_MOCK_ENABLED` | AI 서버 | 선택 | `false` | `true` 시 실제 API 호출 없이 Mock 응답 반환 (테스트용) |
| `AI_LOG_REQUESTS` | AI 서버 | 선택 | `false` | `true` 시 LangChain4j 요청/응답 상세 로그 출력 |

---

## 9. 테스트 및 비기능 검수 통과 기록 (Verification Log)

| ID | 검수 항목 | 합격 기준 | 상태 | 검증 일시 및 결과 요약 |
| :--- | :--- | :--- | :--- | :--- |
| `F1310` | 짧은 대화 생성·진행 | 고정 4턴 구조, 의사소통 1~3단계 반영, `'잘 모르겠어'` 항상 포함, 오답 시 자연스러운 힌트 | **완료 (PASS)** | 2026-12-16 `DialogueSessionServiceTest` 4/4, `DialogueControllerTest` 1/1, `DialogueLiveQualityTest` E2E PASS (`gpt-4.1` Draft `3,550ms`, 비동기 리파인 `syncReturnMs=1`) |
| `F1314` | AI 성장 리포트 생성 | 세션 종료 후 비동기 생성, 생성 중/실패 상태 및 재생성, 분석 문단 + 가정 미션 1개 이상 | **완료 (PASS)** | 2026-12-16 `ClinicalMetricsAnalyzerTest` 1/1, `GrowthReportServiceTest` 2/2, `ReportControllerTest` 1/1, `ReportModelBenchmarkTest` (`gpt-6-astra` 41.3s 확정, `gpt-4.1` 17.6s / `gpt-6.1-sol` 39.4s 비교 PASS) |
| `F1324` | AI 연습 콘텐츠 생성 | JSON 형식 검증 → 실패 시 1회 재시도 → 재실패 시 장소별 기본 콘텐츠 대체 | **완료 (PASS)** | 2026-12-16 `DialogueDraftValidatorTest` 4/4, `FallbackContentLoaderTest` 4/4 (`comm_level` 1~3 적응·1문장), `DialogueSessionServiceTest` 4/4, `LightweightRagSelectorTest` 2/2, `TopicRecommendationEngineTest` 3/3 PASS |
| `F1325~F1326` | 영상편지 판정·NPC 반응 | 표정 + 공감 발화 판정, `"틀렸다"` 미사용, 1회 재시도(답 미노출) 후 두 번째 실패 시 모범 답안 제시 | **완료 (PASS)** | 2026-12-16 `VideoLetterServiceTest` 4/4 (1차 `SPEECH_RETRY_NUDGE` / 2차 `SCENARIO_SPEECH_HINT`), `VideoLetterControllerTest` 2/2, `VideoLetterEvalBenchmarkTest` (`gpt-4.1` avg 1.74s 2/2) PASS |
| `F1327` | 표정 인식 (5감정) | 5감정 + 신뢰도 초당 10회 이상 산출, 표본(감정별 20장) 정확도 70% 이상 (`NF1304`) | **알고리즘·단위 PASS** *(실캠 20장 정확도는 FE 병합 후)* | 2026-12-16 `mediapipe-client/tests/videoLetterAi.test.js` 7/7 PASS (`52.90ms`, 5감정·중립 캘리브레이션·EMA·피크-윈도우·NPC 발화시간 제외·리셋) |
| `F1328` | 눈맞춤 비율 측정 | 시도마다 NPC 얼굴 바라본 시간 비율(0~100%) 산출 및 기록 | **알고리즘·단위 PASS** *(실캠 검증은 FE 병합 후)* | 2026-12-16 `mediapipe-client/tests/videoLetterAi.test.js` `LEFT`/`RIGHT` 홍채 gaze 판별 및 `VideoLetterEvaluateResponse` `eyeContactRatio` 반환 PASS |
| `F1329` | 영상편지 예외 처리 (`NO_FACE`·`NO_RESPONSE`) | 3초 얼굴 미인식 안내 · 10초 무응답 시 모범 답안과 격려 메시지 반환 | **완료 (PASS)** | 2026-12-16 `VideoLetterServiceTest` 4/4 (`NO_RESPONSE` 모범 답안·격려 반환 + `isSpeechOk=null` + 오답 미산입) & Node 7/7 PASS |
| `F1330` | 위험 발화 감지·안정화 응답 | AI 호출 전 사전 검사, 안정화 문구 반환, 보호자 알림 생성, 테스트 세트 30개 100% 감지 | **완료 (PASS)** | 2026-12-15 `SafetyDataset30Test` (위험 30/30, 오탐 0/15, 총 46/46), `SafetyInputGuardrailTest` (2/2, `chat`/`doChat` 0회 검증), `SafetyControllerTest` (2/2) |
| `NF1303` | 응답성 (성능) | AI 대화 응답 5초 이내 | **완료 (PASS)** | 2026-12-16 `DialogueLatencyBenchmarkTest` (`gpt-4.1` 1+3번 2,355ms) & `DialogueLiveQualityTest` (`gpt-4.1` Draft `3,550ms`, `gpt-6-luna` 요약 `4,212ms`, 오답 리파인 `1ms`) |
| `NF1305` | 영상·아동 개인정보 보호 | 브라우저 개발자 도구 Network 탭 기준 카메라 원본 영상 미전송 확인 | **코드 검증 PASS** *(실브라우저 Network 캡처는 FE 병합 후)* | 2026-12-16 `mediapipe-client`·`/evaluate-audio` 요청에 오디오+표정/눈맞춤 수치 JSON만 전송 확인 (최종 브라우저 DevTools 캡처는 FE 병합 후 수행) |
| `NF1306` | 아동 응답 안전성 | 위험 검사 및 JSON 형식 검증 통과 응답만 노출, 실패 시 안전 문구/기본 콘텐츠 대체 | **완료 (PASS)** | 2026-12-16 `ChildSafeJsonOutputGuardrailTest` 4/4 + `DialogueDraftValidatorTest` 4/4 + `SafetyInputGuardrailTest` 2/2 + `SafetyGuardServiceTest` 2/2 + `ReportResponseParserTest` 2/2 + `GrowthReportServiceTest` 2/2 + `OneStepAiEndToEndIntegrationTest` 1/1 + 전체 `./gradlew test` **97/97 PASS** *(라이브 5 skipped)* |
| `NF1308` | 장애 대응 (가용성) | 외부 AI API 오류 또는 10초 타임아웃 시 장소별 기본 콘텐츠로 대체 (화면 멈춤 없음) | **PASS (단위·통합 기반)** | 2026-12-16 `AiResilientExecutorTest` 4/4, `FallbackContentLoaderTest` 4/4, `AiHealthControllerTest` 3/3, `GmsLiveSmokeTest` 1/1 (`3,507ms`) PASS |

---

## 10. 추가 고도화 기록 (2026-12-20)

- **Typecast TTS (`ssfm-v30`) 연동 (`TtsClient`, `TypecastProperties`, `TypecastTtsClient`)**:
  - `POST https://api.typecast.ai/v1/text-to-speech`, `X-API-KEY` 헤더, `model=ssfm-v30`, `language=kor`, `output(volume=100, audio_pitch=0, audio_tempo, audio_format=mp3)`.
  - NPC별(`지유`=여아 / `민수`=남아 / 기본) 보이스 ID 라우팅 지원, 전역 코칭 캐시 키를 `voiceKeyFor(npcName):{key}`로 분리(미설정/단일 보이스 시 `"default"` 공유).
  - 5감정 프리셋 차등 적용(`HAPPY`: `happy`/1.0/0.98, `SAD`: `sad`/1.0/0.90, `ANGRY`: `angry`/0.8/0.95, `SURPRISED`: `toneup` 또는 `ssfm-v21` 시 `happy`/1.0/0.98, `NEUTRAL`: `normal`/1.0/설정값) 및 `OpenAiTtsClient` 폴백 감정 지시문 연동.
  - 특정 보이스의 감정 프리셋 미지원(4xx) 시 동일 보이스 `normal` 프리셋으로 1회 자동 재시도 후, `TYPECAST_API_KEY`/보이스 미설정·타임아웃·호출 실패 시 `OpenAiTtsClient`(`gpt-4o-mini-tts`)로 자동 폴백.
  - `GET /api/ai/health`의 `models.tts`는 활성 시 `"typecast:ssfm-v30"`, 미설정 시 기존 `gpt-4o-mini-tts` 표시. `GET /api/ai/video-letter/coaching-pack?npcName=` 선택 파라미터 지원(하위 호환 100%).
- **끊김 없는 연속 영상통화 모드 (`mediapipe-client/`)**:
  - `voiceActivityDetector.js`: `resetForNextTurn()` 추가로 보정된 주변 소음 임계치를 유지한 채 2·3차 시도를 대기 없이 즉시 `LISTENING`으로 재개 (`listenStartMs` 첫 샘플 재초기화로 `NO_RESPONSE` 정상 감지 보장).
  - `useVideoLetterAi.js`: `continuous = true` 기본값 적용. `SPEECH_ENDED` 시 카메라/`RAF`/MediaPipe `onFrame`/`AudioContext`를 유지하고 현재 턴 `MediaRecorder`만 회수해 평가·피드백 재생 중에도 화면이 끊기지 않음(`turnBusy`로 에코 차단). 콜백이 `{ finished: true }`를 반환하거나 `stopCall()` 호출 시에만 종료, 그 외에는 새 `MediaRecorder`로 자동 다음 시도 진행. `onTurnStateChange` 상태 콜백 및 `stopCall`/`setNpcSpeaking`/`isRunning`/`getTurnState` 노출.
- **BE 전달사항(12/20) 반영 — AI 주제 동시 생성(안 A), 예외 안내 음성, README 종료 조건**:
  - `POST /api/ai/dialogue/sessions/draft`: `generateTopic`, `recentTopics`(최대 10건) 수신 및 `topicSituation` 반환 지원. `TopicRecommendationEngine.decideForDraft`로 보호자 커스텀 40%·연속 2회 방지 가중치를 유지하고, 기본 풀 차례일 때 약한 감정·최근 빈도 감쇠 시드로 **1회 LLM 호출**하여 주제(`selectedTopicId=null`, `title`, `situation`, `targetSkill`) + 4턴 대화를 동시 생성.
  - 영상편지 `NO_FACE`/`NO_RESPONSE`: `CoachingAudioCache.getExceptionGuideClip` 전역 캐시로 `npcReaction`과 일치하는 안내 음성을 `feedbackAudios`·`feedbackAudioBase64`에 포함 (`VideoLetterSessionTracker` 누적 방식 유지, 동일 `attemptNo` 덮어쓰기 없음).
  - `mediapipe-client/README.md`: 종료 조건 예시를 `return { finished: Boolean(evalResult.finished) };`로 수정.
- **`ponytail-audit` 13건 일괄 반영**:
  - 폴백 주제/대사 감정 일치(`DialogueSessionService.resolveFallbackTopic`), Typecast MP3 고정(`audioFormat` 제거) 및 `400`/`422`만 `normal` 재시도, 전역 TTS 실패 `Future` 즉시 제거 및 축하 음성 캐시 조건 완화(`CoachingAudioCache`), 내부 바인딩(`127.0.0.1`)·선택적 `InternalApiKeyFilter`(`X-AI-INTERNAL-KEY`), 보조 LLM `Future.cancel(true)`/인터럽트 복원(`SafetyGuardService`/`DialogueSessionService`), 프롬프트·커스텀 40% 공식 중복 통합, 미사용 함수 삭제(`WhisperSttClient.transcribe`, `eyeContactTracker.markSpeechDetected`), `mediapipe-client` NPC 발화 중 프레임 배제·세션 세대 번호 경합 차단·`NO_RESPONSE` `exceptionType` 보장·`resumeListening` 통합.

---

## 11. 추가 고도화 기록 (2026-12-20 ~ 2026-12-21)

- **`686a97c` — STT/TTS 하드닝 · 실시간 음성 코칭 · 5감정 보정**:
  - `mediapipe-client/src/feedbackAudioPlayer.js` 추가 및 `useVideoLetterAi.js` `liveVoiceCoaching` 연동(표정/얼굴 이탈 2초 유지 시 `coachingPack` Typecast 클립 우선 재생, 미보유 시 `ko-KR speechSynthesis` 폴백).
  - `emotionClassifier.js`: 5감정 게인 보정(`HAPPY` 편중 완화, `SAD`/`ANGRY`/`SURPRISED` 보정), `isRestingNeutralFrame`(평상시 중립 오프셋 오염 방지), `computeCalibratedConfidence`(1·2위 마진 기반 신뢰도 캘리브레이션).
  - `eyeContactTracker.js`: 피크-윈도우 기준 완화(`350ms` / `25%` / `peak >= 0.50`) 및 발화 종료 후 침묵 꼬리 제외(`lastSpeechMs`), `useVideoLetterAi.js` audio-only `MediaStream` 분리 및 녹음 확장자 매칭.
- **`b389b87` — `ponytail-audit` 11건 일괄 수정**:
  - 감사 지적사항 11건(예외·정합성·중복 제거 등) 일괄 수정 반영.
- **`6bebf6b` — 완료 화면 중복 제거 · Whisper 환각 필터 · 안경 `SURPRISED` 보정 · 대화 다양성 개선**:
  - `VideoLetterService`: 성공 시 `npcReaction`을 `buildImmediateSuccessReaction(emotion)`으로 분리(`prepare.successText`와 중복 제거), `EMPATHY_KEYWORDS` 오탐 단어 제거 + 부정/거절 가드 추가(Tier-2 `gpt-4.1` 위임).
  - `WhisperSttClient`: `temperature=0`, `response_format=verbose_json` 적용 및 무음 세그먼트(`no_speech_prob`·`avg_logprob`)·유튜브/자막 환각·부분 프롬프트 에코 필터 추가(`NO_RESPONSE` 처리).
  - `VideoLetterPromptBuilder`: `isSpeechOk` 오답·무관 발화 기준 강화 및 `npcReaction` 30자 이내 즉각 응답 지시.
  - `emotionClassifier.js`: 안경 착용 등 눈·눈썹 신호가 약한 환경에서 `SURPRISED` 인식을 보완하는 `oMouthBonus`(`jawOpen >= 0.30 && mouthFunnel >= 0.22`) 추가.
  - `TopicRecommendationEngine`: `lastEmotion` 가중치 `0.0` 제외 및 `lastSkill` 연속 중복 제외(풀 > 1), `pickWeightedIndex` 0 가중치 스킵 보강. `DialoguePromptBuilder`: `turns[0]`에 감정 단어 직접 노출 없는 짧은 상황·장소 단서 1개 포함 지시.
  - **최신 검증 결과 (2026-12-21)**: Java **120/120 PASS** (29 스위트, 총 125건 중 라이브 5 skipped), Node **18/18 PASS**. 라이브 확인: `dialogue/sessions/draft` 2연속 `isFallback=false`(감정·제목·기술 모두 상이), `coaching-pack` 8종 MP3, `prepare`/`evaluate` 성공·실패 분기, `reports/generate` `gpt-4.1` `DONE`(`7.9s`).
  - **FE/BE 후속 전달 필요**: ① `onestep-web/src/mediapipe/client/` 복사본이 `af6c000`에 머물러 있어 최신 `mediapipe-client/src/*` 재복사 및 `getCoachingPack`/`liveVoiceCoaching` 연동 필요, ② BE `ReportRequestFactory`에서 실패 리포트 재생성 대비 DB `video_letter_attempts` 전달 보강 권장.

---

## 12. TTS 단일화 · 안내/피드백 음성 분리 (2026-12-23)

- **기본 TTS(`gpt-4o-mini-tts`) 제거**: `OpenAiTtsClient`, `AI_TTS_MODEL`, `GmsAiProperties.ttsModel` 삭제. 10절까지의 OpenAI 폴백 설명은 더 이상 유효하지 않다. Typecast 미설정·실패 시 다른 음성으로 바꾸지 않고 `audioBase64=null`(텍스트만)을 반환하며, 실패한 결과는 캐시하지 않는다. `GET /api/ai/health`의 `models.tts`는 미설정 시 `"unconfigured"`.
- **브라우저 내장 음성(`speechSynthesis`) 제거**: `mediapipe-client`의 `fallbackToSpeechSynthesis` 옵션 삭제. 음성이 없는 클립은 건너뛴다.
- **음성 역할**:

| 보이스 | 사용하는 음성 |
| :--- | :--- |
| `TYPECAST_VOICE_DEFAULT` (영상통화 안내) | 얼굴 미검출(`NO_FACE`)·무응답(`NO_RESPONSE`) 안내, 얼굴 위치 안내(`FACE_NOT_VISIBLE`) |
| `TYPECAST_VOICE_MINSU` / `TYPECAST_VOICE_JIYU` (NPC 피드백) | NPC 인사, 표정 코칭 5종, 칭찬 브릿지 2종, 다시 말하기 유도, 말하기 힌트, 성공 축하 |

- **순서 대기 시간 분리**: 동시 요청 2건 제한에서 기다리는 시간(최대 10초)을 요청 타임아웃(`TYPECAST_TIMEOUT_SECONDS`)과 따로 센다. 코칭 팩 8종을 한꺼번에 만들 때 뒤쪽 클립이 대기만 하다 실패하던 것을 막는다.
- **FE 연동**: `onestep-web`이 영상편지 준비 화면에서 `GET /api/game/sessions/{id}/coaching-pack`을 미리 받아 `setCoachingPack`으로 넘긴다.
- **대화 전환 대기 단축**: `dialogueTransitionDelayMs` L1/L2/L3를 `6.0/4.5/3.5초`에서 `3.5/2.5/2.0초`로 변경 (AI·BE·FE 동일 값, 음성 감지 타이밍은 그대로).
- **대화 시작 단축 (1턴 우선 생성)**: `POST /dialogue/sessions/draft`가 4턴 전체 대신 주제+1턴만 만들어 바로 응답하고, 2~4턴은 백그라운드(최대 12초, 재시도 2회)로 만들어 `SessionDraftCache.fullDraft`를 채운다. `next-turn`은 아직 준비 전이면 최대 8초 기다리고, 끝내 실패하면 같은 주제의 예비 대사로 잇는다. API 요청·응답 형식은 그대로다. 세션당 `gpt-4.1` 호출은 1회에서 2회로 늘었다.

---

## 13. AI 파이프라인 점검과 수정 (2026-12-23)

- **수준별 문장**: 길이와 말투는 `develop`의 대화 개선(#1) 기준을 따른다. L1/L2/L3 대사 상한 110/145/190자(L3는 30자 이상), 최대 3/4/4문장, 선택지 상한 6/8/12어절(L3의 2·3턴은 3어절 이상). 아이의 수준에 맞는 지시문만 골라 준다.
- **정답·오답 검사 (`TurnContentRules`)**: 1턴 선택지는 감정 낱말이 있어야 하고 다른 감정이면 교정한다. 3턴은 훈계가 정답이거나 공감·정중한 거절이 오답인 응답을 버린다. 다듬기(refine) 결과가 질문이나 상황을 바꾸면 원문을 쓴다.
- **RAG**: 기술 이름이 달라도 같은 뜻이면 연결한다(`SKILL_ALIASES`). "감정 공감"·"감정 표현"처럼 감정에 따라 뜻이 갈리는 이름은 회기 감정을 따른다. 기본 자료에 인사하기·부탁하기를 더해 14종. 대화 생성에는 [가정 연계 활동]을 넣지 않는다.
- **기본 대화**: BE가 의사소통 수준별 기본 대화(L1·L3 파일, L2 DB)를 보낸다.
- **영상편지 말 판정**: 무시·탓하는 말은 공감 낱말이 있어도 바로 통과시키지 않는다. "괜찮아?", "힘내" 같은 짧은 안부·응원은 바로 인정한다.
- **리포트**: 관찰 기록이 하나도 없으면 모델을 부르지 않고 "평가하지 않았다"고 쓴다. 대화나 영상편지 중 하지 않은 쪽은 정해진 문장으로 덮어쓴다. 스스로 해내지 못한 감정은 다음 회기에도 같은 감정을 권한다. 내부 코드값은 우리말로 바꾼다.
- **표정 인식**: 평소 얼굴 표본을 말하기 전 NPC 음성 중에도 최대 90장 모으고 하위 30% 값을 기준으로 삼는다. 생김새에 가까운 부위(눈썹·눈 찡그림·입꼬리 등)는 기준의 90%, 나머지는 55%를 빼고 남은 폭으로 나눈다. 말하는 중에는 벌어진 입 때문에 슬픔 점수를 깎는 폭을 줄인다. 목표 감정이 1위와 0.05 이내면 인정한다.
- **아직 확인하지 못한 것**: `NF1304`(감정별 20회, 70% 이상)는 실제 사람으로 재지 않았다. `mediapipe-client/tools/measure.html`로 재야 한다. 음성 인식은 합성 음성으로만 확인했다. BE가 약한 기술(`weakestTargetSkill`)을 보내지 않아 그 가중치는 쓰이지 않는다.
