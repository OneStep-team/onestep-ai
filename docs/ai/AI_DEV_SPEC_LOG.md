# 한걸음(OneStep) AI 파트 개발·의사결정·명세 누적 기록 (`AI_DEV_SPEC_LOG`)

> 최종 업데이트: 2026-12-15  
> 상태: 5단계 완료 (WBS 4.4.3·4.4.2·4.4.7 경량 RAG + 주제 추천·요약 + 방안 D 짧은 대화 완료, `AI_CHAT_MODEL=gpt-4.1` 확정, 단위·HTTP 테스트 77/77 & 실서버 E2E 검증 통과 — 6단계 영상편지 AI 승인 대기)

---

## 1. 문서 개요 및 운영 규칙

- **프로젝트명**: 한걸음 (OneStep) — 자폐·발달장애 아동이 3D 마을에서 친구(NPC)와 대화하고 표정·눈맞춤을 연습하는 사회 적응 학습 웹 서비스
- **담당 파트**: AI 구현 파트 (BE · FE · AI 병렬 개발 후 통합 병합)
- **기준 문서**:
  - 요구사항 정의서 v0.8 (2026-12-14)
  - WBS v0.2 (2026-12-14)
  - ERD v5 (2026-12-15 반영 완료, 팀 확인 전 초안)
  - 유즈케이스 다이어그램 (2026-12-15 반영 완료 — 6절 AI 기술 매핑 및 `F1314` RAG 포함)
  - REST API 명세서 *(수령 대기 — 수령 즉시 엔드포인트·DTO 필드명 확정 반영)*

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
│   │   │   ├── model/                 # ERD v5 공식 Enum 8종
│   │   │   └── guardrail/             # ChildSafeJsonOutputGuardrail (JSON/금지어 검증 + reprompt)
│   │   ├── fallback/                  # SessionDialogueDraft, FallbackContentLoader
│   │   ├── safety/                    # RuleBasedSafetyDetector, SafetyGuardService, SafetyInputGuardrail, SafetyController
│   │   ├── rag/                       # RagDocumentInput, DefaultRagCatalog, LightweightRagSelector
│   │   ├── topic/                     # TopicCandidate, ChildProfileContext, TopicRecommendationEngine, TopicPromptSummarizerService, TopicController
│   │   ├── dialogue/                  # SessionDraftCache, DialoguePromptBuilder, DialogueDraftValidator, DialogueSessionService, DialogueController
│   │   └── client/                    # AiResilientExecutor (10초 타임아웃+재시도+Fallback), AiHealthController
│   └── resources/
│       ├── application.yml            # :8081, optional:file:.env[.properties], ai.gms.*
│       └── ai/fallback/               # playground-default.json, bakery-default.json
├── src/test/java/com/onestep/ai/      # 단위·HTTP 테스트 13종(77건 PASS) + GMS 옵트인 라이브 테스트 3종
└── mediapipe-client/                  # [6단계 승인 후 생성] 브라우저 MediaPipe 표정·눈맞춤 Composable (FE 전달용)
```

### BE·FE 연동 원칙 (옵션 A: DB 없는 순수 AI 서버)
- **BE (`:8080`) ↔ AI (`:8081`) HTTP 연동**:
  - MySQL DB 조회·저장은 **BE가 100% 전담**합니다. BE가 필요한 데이터(프로필·주제·RAG·집계 통계 등)를 요청 JSON으로 전달하면, AI 서버(`/api/ai/...`)는 AI 추론·가드레일·STT·방안 D 캐시 처리 후 결과 JSON만 반환합니다.
  - 성장 리포트(`F1314`)는 BE가 `guardian_reports`에 `GENERATING` INSERT 후 비동기(`@Async`) 스레드에서 `POST :8081/api/ai/reports/generate`를 호출하고, 반환된 `summary`·`homeMission`을 BE가 `DONE`/`FAILED`로 `UPDATE`합니다.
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
| 5단계 | 4.4.3, 4.4.2, 4.4.7 | 경량 RAG + 짧은 대화 생성 (고정 4턴·의사소통 1~3단계·힌트) | F1310, F1324, NF1304, NF1306 | **완료** (경량 RAG + 3중 스케줄러 + 주제 요약 + 방안 D + `gpt-4.1` 1+3번 최적화) | PASS (단위·HTTP 77/77, 라이브 E2E 3,401ms `fallback=false`) |
| 6단계 | 4.5.1, 4.5.2, 4.5.4, 4.5.5 | 영상편지 AI (5감정 표정 인식·눈맞춤·STT·공감 발화 판정 및 반응) | F1325~F1328, NF1304, NF1305 | 진행 예정 | 대기 |
| 7단계 | 4.7.1 | AI 성장 리포트 생성 (세션 종료 후 비동기, SQL 집계 + 분석 + 가정 미션) | F1314 | 대기 | 대기 |
| 8단계 | 5.1, 5.2 | AI 통합 테스트·비기능 검증 및 최종 기능명세서 작성 | MVP AI 전체, NF1303~NF1308 | 대기 | 대기 |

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
| 10 | `guardian_reports` | `report_id` | `session_id`(FK,UQ,NN), `status`(`ENUM('GENERATING','DONE','FAILED')`,NN), `summary`(TEXT,NULL), `home_mission`(TEXT,NULL), `created_at`, `updated_at` | **AI 비동기 생성**: `summary`, `home_mission` (차트는 7~9번 SQL 집계) |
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
| `#10` | F1324 / `learning_sessions` | AI 연습 콘텐츠 생성 범위 및 방식 | **확정** (방안 D: Draft-First + 오답 이벤트 선제 리파인, 2026-12-15) | 세션 시작 시 `gpt-6.1-sol`로 4턴 초안 생성 후 AI 캐시 보관, 실제 노출되는 턴만 `chat_turns`에 1행씩 INSERT. `learning_sessions`·`chat_turns` 컬럼 추가 불필요 |
| `#11` | F1325, NF1305 / `video_letter_attempts` | 영상편지 영상 저장 여부 (저장 시 `video_url` 추가) | **미결정** | `NF1305` 기본(원본 영상 미전송, 감정·신뢰도·눈맞춤·발화 텍스트만 전송) 준수 |
| `#12` | F1301, F1322 / `practice_topics` | 놀람(`SURPRISED`)·평온(`NEUTRAL`) NPC 상황 예시 | **가안 작성 완료** (팀 확인 대기) | 놀이터 `SURPRISED`(손등 위 무당벌레)·`NEUTRAL`(정중한 거절-쉬고 싶을 때), 빵집 `SURPRISED`(얼굴보다 큰 식빵)·`NEUTRAL`(차례 기다리기) 가안 도출 |

### 4.4 수령 대기 중인 팀 기준 정보
| 구분 | 필요한 정보 | 현재 상태 | 수령 시 반영 위치 |
| :--- | :--- | :--- | :--- |
| DB 스키마 | ERD v5 (테이블 12개 테이블명·컬럼명·타입·Enum) | **수령 완료** (팀 확인 전 초안, 확정 DDL 시 대조) | 섹션 4.2 반영 완료 |
| API 계약 | REST API 명세서 (URL, HTTP 메서드, 요청/응답 JSON 필드명, 공통 응답/에러 포맷) | 대기 중 | 섹션 4 보완 및 AI DTO 계약 동기화 |
| BE 환경 | Java 버전, Spring Boot 버전, 빌드 도구(Gradle vs Maven), 루트 패키지명 | **확정 완료** (`Java 21 · Spring Boot 4.1.3 · Gradle 9.9.4 · com.onestep.ai · 독립 AI 서버 :8081 옵션 A`) | 3단계 프로젝트 반영 완료 |
| FE 환경 | Vue 3 언어(TypeScript vs JavaScript), 패키지 매니저(npm vs pnpm) | 대기 중 | `ai-frontend/` 초기 세팅 시 반영 |

---

## 5. BE·FE 협업 커뮤니케이션 체크리스트

> 병렬 개발 후 병합 시 변수명·컬럼명·API 계약 불일치를 막기 위해 **BE/FE 팀원에게 확인해야 할 항목(Ask)**과 **AI 파트에서 확정해 공유할 항목(Share)**을 정리합니다.

### 5.1 AI → BE에게 물어봐야 할 것 (개발·병합에 필요한 정보)
1. **프로젝트 기본 환경·규칙**
   - Java 버전(17/21/25), Spring Boot 버전(3.x), 빌드 도구(Gradle vs Maven), 루트 패키지명(예: `com.onestep`)
   - MyBatis 설정(`map-underscore-to-camel-case` 사용 여부, Mapper XML 경로)
   - 공통 응답 래퍼(예: `ApiResponse<T>`)와 전역 예외 처리 포맷(`ErrorCode`, 커스텀 예외 클래스)
   - `@EnableAsync` 비동기 스레드풀 설정 존재 여부 (`guardian_reports` 비동기 생성용)
2. **책임 경계 및 연동 방식**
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
     - `DELETE :8081/api/ai/dialogue/sessions/{sessionId}/draft` (`204 No Content`, 캐시 정리)
   - 환경변수: `AI_SERVER_PORT`, `GMS_API_KEY`, `GMS_OPENAI_BASE_URL`, `AI_CHAT_MODEL`(`gpt-4.1`), `AI_FAST_MODEL`(`gpt-6-luna`), `AI_EVAL_MODEL`*(6단계 최종 확정 예정)*, `AI_REPORT_MODEL`(`gpt-6-astra`), `AI_STT_MODEL`(`whisper-1`), `AI_TTS_MODEL`(`gpt-4o-mini-tts`), `AI_TIMEOUT_SECONDS`, `AI_MOCK_ENABLED`, `AI_LOG_REQUESTS` (`.env.example` 참조, 키 원문 Git 미커밋).
   - **확정 대화·영상편지 세부 규칙 (점검 반영)**:
     - **'잘 모르겠어' (`isUnknown=true`)**: **1차 선택부터 바로 `hint` 제공**(`highlightCorrectChoice=false`), 2차 이상 시 `hint` + `highlightCorrectChoice=true`.
     - **일반 오답 (`isUnknown=false`)**: 1차 선택 시 해당 선택지의 `npcReaction`(`highlightCorrectChoice=false`), 2차 이상 실패 시 `chat_turns.hint` + `highlightCorrectChoice=true` 내려서 아동 정답 유도.
     - **영상편지(`CALL`)**: **방식 ①(표정+말 통합 판정)** — 표정 불일치 시 FE가 수집한 부위별 보정 단서(`expressionCue`)를 반영해 `gpt-4o-mini-tts`(20cr)로 친절한 친구 말투 음성 피드백 생성, 2차 실패(`attempt_no=2`) 시 모범 답안 + 3차(`is_guided=true`) 따라 하기로 전환. *(판정 LLM 모델은 6단계 실측 후 최종 확정)*
4. **BE 호출 시점 · DB 조회 · 저장 상세 매핑표 (`:8080` BE → `:8081` AI HTTP 호출 기준)**

| 흐름 시점 | BE가 DB에서 조회해 요청 JSON에 담을 것 | BE가 호출할 AI HTTP API | AI 반환값 | BE가 DB에 저장/수정할 것 |
| :--- | :--- | :--- | :--- | :--- |
| **⓪ 보호자 연습 주제 등록 (`F1301`, 선택)** | - | *(Optional)* `POST /api/ai/topics/summarize` (`gpt-6-luna`, 1cr) | `title`, `npcEmotion`, `situation`(핵심 1~2문장), `targetSkill`, `difficulty` | 보호자 확인 후 `practice_topics` INSERT *(미사용 시 기존 폼 그대로 동작)* |
| **① 세션 시작 (`CHAT` 진입)** | `child_profiles`(`nickname`, 만나이 `age`, `comm_level`, `interests`), `practice_topics`(지정 `topicId` 또는 `candidateTopics`), `npcs`, `places`(`default_content`), `rag_documents` 2~3건(생략 시 내장 12건 활용), `child_learning_profiles` 1행 + *(Optional)* `weatherType`/`temperature` | `POST /api/ai/dialogue/sessions/draft` (`gpt-4.1`, `jsonMode=true`, 10초 타임아웃 → 실패 시 `default_content` Fallback) | 선택된 `topicId`, 1~4턴 Draft 캐시 저장 + **1턴 확정 데이터** & `isFallback` | `learning_sessions` INSERT(`status=CHAT`, `topic_id`, `is_fallback`), **1턴만 `chat_turns` INSERT**(`turn_no=1`) |
| **② 선택지 제출 — 오답 또는 `'잘 모르겠어'`** | 현재 `chat_turns`(`choices`, `hint`), 이전 `chat_answers` 시도 횟수(`attempt_no`) | (자유 입력 포함 시 `SafetyGuardService` 내장 차단 + 별도 검사 `POST /api/ai/safety/check`) + **비동기 호출 `POST /api/ai/dialogue/sessions/{id}/refine`** (`gpt-6-luna` 1cr) | **즉시 반환(`0ms`)**: `'잘 모르겠어'`는 **1차부터 `hint`**, 일반 오답 1차는 선택지 `npcReaction`, 2차 이상 시 `hint` + `highlightCorrectChoice=true` | `chat_answers` INSERT(`is_correct=false`, `is_unknown`, `is_blocked`), 위험 시 `guardian_alerts` INSERT(`source=SHORT_CHAT`) |
| **③ 선택지 제출 — 정답 (다음 턴 이동)** | 현재 `chat_turns` | `POST /api/ai/dialogue/sessions/{id}/next-turn` (리파인 완료본 또는 같은 스토리 Draft 즉시 반환 → **추가 대기 `0ms`**) | 정답 `npcReaction` + **다음 턴 확정 데이터**(`npcLine`, `choices`, `hint`) | `chat_answers` INSERT(`is_correct=true`), **다음 턴 `chat_turns` INSERT**(`turn_no=nextTurnNo`) |
| **④ 4턴 마무리 선택** | - | `DELETE /api/ai/dialogue/sessions/{id}/draft` (캐시 정리) | `204 No Content` | `learning_sessions` UPDATE(`closing_choice`, `status=READY` 또는 `DONE`) |
| **⑤ 영상편지 판정 (`CALL`)** | `learning_sessions`, `practice_topics`(`npc_emotion`, `situation`), `npcs`, `video_letter_attempts` 횟수, FE `expressionCue` | `POST /api/ai/video-letter/evaluate` (`whisper-1` 메모리 STT → `SafetyInputGuardrail` → `gpt-6.1-sol` + 실패 시 `gpt-4o-mini-tts` 음성 코칭) | `speechText`, `isSpeechOk`, `isSuccess`, `isBlocked`, `npcReaction`, `feedbackAudioBase64`, 2차 실패 시 모범 답안 | `video_letter_attempts` INSERT, 위험 시 `guardian_alerts` INSERT(`source=VIDEO_LETTER`) |
| **⑥ 학습 세션 종료 (`DONE`)** | 7~9번 테이블 SQL 집계 결과 + 약한 기술 기준 `rag_documents` 2~3건 | 종료 즉시 `guardian_reports` INSERT(`status=GENERATING`) 후 **BE `@Async` 스레드가 `POST /api/ai/reports/generate`** 호출 (`gpt-6-astra`) | `summary`, `homeMission`, 갱신된 스냅샷 필드 | BE가 `guardian_reports` UPDATE(`status=DONE`, `summary`, `home_mission` 또는 `FAILED`) + `child_learning_profiles` `UPSERT` |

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
| **`SCR-SES-001`** (짧은 대화) | **정답 제출** | `isCorrect=true`, `npcReaction`(정답 칭찬 반응) + **`nextTurn` 객체 동시 포함** | **UX 요청**: `npcReaction`과 NPC 긍정 표정 애니메이션을 **약 1.5초 재생**한 뒤, 별도 API 호출 없이 함께 받은 `nextTurn`으로 전환 (**추가 대기 `0ms`**) |
| **`SCR-SES-002`** (전환 예고) | **안내 카드 진입** | AI 모듈 `preloadFaceLandmarker()` 호출 | 아동이 버튼을 누르기 전까지 화면 고정(`NF1307`), 대기 시간에 MediaPipe WASM/모델(1~3초) 사전 로딩 |
| **`SCR-SES-003`** (영상편지) | **말하기 버튼 녹음·제출** | 말하기 버튼 동안 `MediaRecorder` 오디오 녹음 + MediaPipe 실시간 측정 → 종료 시 오디오 파일 + `detectedEmotion`, `confidence`, `eyeContactRatio`, `isExpressionOk`, `expressionCue`, `exceptionType`(`NO_FACE`/`NO_RESPONSE`) 전송 | **카메라 원본 영상 서버 미전송(`NF1305`)**. 화면에는 목표 NPC 예시 표정을 함께 표시하고, 실패 시 `npcReaction` + `feedbackAudioBase64` 친절한 음성 코칭(FE 볼륨 **50% 이하**, `NF1307`) 재생, 2차 실패 시 모범 답안(표정+예시 문장) 따라 하기 표시 |
| **`SCR-GRD-001`** (보호자 대시보드) | **리포트 조회** | `guardian_reports.status` (`GENERATING` / `DONE` / `FAILED`), `summary`, `home_mission` + SQL 집계 차트 수치 | `GENERATING` 시 로딩 표시, `DONE` 시 분석 문단+가정 미션 표시, `FAILED` 시 다시 생성 버튼 노출 |

2. **브라우저 AI 모듈 인터페이스 (`src/ai/`)**
   - 표정·눈맞춤 Composable: 입력(`videoElement`, `targetEmotion`, NPC 배치 방향) → 실시간 출력(`detectedEmotion` 5감정 Enum, `confidence` `0.000~1.000`, `eyeContactRatio` `0.00~100.00`, `isFaceDetected`, `isLookingAtNpc`, `isExpressionOk`, fps)
   - 예외 처리 신호(`F1329`): 얼굴 미인식(`NO_FACE`) 안내 트리거 및 10초 무응답(`NO_RESPONSE`) 예외 코드 전달 규격
   - 오디오 녹음/음량 Composable: `MediaRecorder` 기반 음성 캡처(서버 `whisper-1` 전달용) 및 실시간 음량 게이지 레벨 제공
3. **FE 추가 의존성 및 브라우저 제약**
   - 추가 npm 패키지: `@mediapipe/tasks-vision`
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
| 17 | Java Enum 8종 | `EmotionType`, `TurnRole`, `ClosingChoice`, `ChoiceType`, `AlertSource`, `AlertCategory`, `ExceptionType`, `PlaceCode` | `enum` | `com.onestep.ai.common.model` | ERD v5 공식 코드값 타입 안전 관리 (`ChoiceType`은 학습 설계 원칙 6 검증용 확장) | 문자열 오타 방지 및 OpenAI JSON 매핑 일관성 | ERD v5와 1:1 일치 (`ChoiceType`만 검증용 확장) |
| 18 | HTTP API | `GET /api/ai/health`, `POST /api/ai/health/prompt-test` | REST Endpoint (`AiHealthController`) | `com.onestep.ai.client` | 독립 AI 서버 기동 상태·모델 구성 확인(키 미노출) 및 10초 타임아웃·Fallback 동작 테스트 | WBS 3.5 완료 기준("테스트 프롬프트 호출 성공") 및 서버 헬스체크 | BE·Docker Compose 헬스체크 경로로 활용 가능 |
| 19 | 환경변수 확장 | `AI_SERVER_PORT`, `AI_FAST_MODEL`, `AI_MOCK_ENABLED`, `AI_LOG_REQUESTS` | `int` / `String` / `boolean` | `.env.example` / `application.yml` | `:8081` 포트, 방안 D `gpt-6-luna` 지정, 키 없는 단위 테스트용 Mock 토글, 요청 로그 토글 | 독립 AI 서버 + 방안 D + 로컬/CI 키 없는 테스트 지원 | 운영·시연 환경에서는 `AI_MOCK_ENABLED=false` 유지 |
| 20 | 환경변수 / 설정 | `AI_TTS_MODEL` (`GmsAiProperties.ttsModel`) | `String` (`gpt-4o-mini-tts`) | `.env.example` / `application.yml` / `GmsAiProperties` | 영상편지 표정·발화 실패 시 친절한 친구 말투 음성 피드백 생성용 TTS 모델 지정 (`20 Credit`) | 영상편지 방식 ① 음성 코칭 도입 결정 반영 | `GET /api/ai/health`의 `models.tts`에서도 확인 가능 |
| 21 | HTTP API | `POST /api/ai/safety/check` | REST Endpoint (`SafetyController`) | `com.onestep.ai.safety` | BE가 짧은 대화/영상편지 STT 결과를 AI 본 처리 전 사전 검사할 때 호출 | 독립 AI 서버(옵션 A) 기준 안전 검사 단일 진입점 | BE가 `blocked=true` 시 `guardian_alerts` INSERT 후 즉시 `stabilizingMessage` 반환 |
| 22 | DTO | `SafetyCheckRequest`, `SafetyCheckResult` | Record (`source`, `text` / `blocked`, `category`, `stabilizingMessage`, `shouldCreateAlert`, `detectionTier`, `matchedRule`) | `com.onestep.ai.safety` | BE ↔ AI 위험 발화 검사 요청/응답 규격 (`source`: `AlertSource`, `category`: `AlertCategory`) | ERD `guardian_alerts` 필드에 1:1 매핑하고 탐지 계층(`RULE`/`LLM`/`NONE`) 추적 | `shouldCreateAlert=true` 시 `guardian_alerts.category`에 `category` 그대로 저장 |
| 23 | Java Safety Engine | `RuleBasedSafetyDetector`, `StabilizingMessageCatalog`, `SafetyGuardService` | `@Component` / `@Service` | `com.onestep.ai.safety` | Tier-1 0ms 정규식 규칙(공백 제거 포함) + Tier-2 soft-cue `gpt-6-luna` 보조 분류 + 3유형 아동 친화 안정화 문구 반환 | 일상 갈등 오탐 0%와 띄어쓰기 회피("자 해", "죽 고 싶 어") 100% 차단을 동시 달성 | Tier-2는 `!mockEnabled && isApiKeyConfigured()`이고 soft cue일 때만 3초 제한으로 호출 |
| 24 | LangChain4j Guardrail | `SafetyInputGuardrail`, `SafetyBlockedException` | `InputGuardrail` (`@Component`) / `RuntimeException` | `com.onestep.ai.safety` | `AiServices` 실행 전 `UserMessage`·템플릿 변수 검사 → 위험 시 `fatal()`로 LLM 호출 원천 차단 | `F1330` "AI 호출 전 차단"을 프레임워크 수준에서 강제 | `InputGuardrailException.getCause()`에서 `SafetyBlockedException.getSafetyResult()` 추출 |
| 25 | 확장 필드 (구현 완료) | `highlightCorrectChoice` | `boolean` | `RefineTurnResponse` (`com.onestep.ai.dialogue`) | 짧은 대화 2회 이상 오답/`'잘 모르겠어'` 시 FE가 정답 선택지를 시각적으로 강조 표시하도록 유도 | 아동 좌절 방지 + 턴 교착 방지 UX 합의 | FE는 `true`일 때 테두리/부드러운 반짝임 등으로 정답 선택지 힌트 노출 |
| 26 | 확장 필드 (예정) | `expressionCue`, `feedbackAudioBase64` / `coachVoiceText` | `String` (Nullable) | 6단계 `mediapipe-client` & 영상편지 DTO | 표정 불일치 부위 단서(예: `"MOUTH_CORNERS_DOWN"`) 및 `gpt-4o-mini-tts` 20cr 친절 음성 코칭 반환 | 영상편지 방식 ①(표정+말 통합 평가 + 음성 피드백) 구현 | FE는 `feedbackAudioBase64` 재생 시 `NF1307`에 따라 **볼륨 50% 이하** 유지 |
| 27 | 경량 RAG 엔진 | `RagDocumentInput`, `DefaultRagCatalog`, `LightweightRagSelector` | Record / `@Component` | `com.onestep.ai.rag` | BE 전달 `rag_documents` 또는 내장 12건 카탈로그에서 3단계 우선순위(`장소+기술 > 공통+기술 > 장소/감정 보충`)로 2~3건 선별 | 외부 Vector DB 없이 일관된 2~3건 훈련 근거 주입 | BE가 `ragDocuments`를 비워 보내도 `DefaultRagCatalog` 12건으로 자동 동작 |
| 28 | 주제 추천/요약 엔진 | `TopicCandidate`, `ChildProfileContext`, `TopicRecommendationEngine` | Records / `@Component` | `com.onestep.ai.topic` | 3중 편향 방지 스케줄러(연속 방지 + 커스텀 40% 상한 + 빈도 감쇠/약점 보정) 및 개인화 컨텍스트 보관 | 보호자 커스텀 우선 학습과 5감정 균형 동시 달성 | `topic` 단건 지정 시 그대로 존중, `candidateTopics` 전달 시 가중치 추천 |
| 29 | HTTP API / DTO | `POST /api/ai/topics/summarize` (`TopicController`, `TopicPromptSummarizerService`, `TopicSummarizeRequest`, `TopicSummarizeResponse`) | REST / Service / Records | `com.onestep.ai.topic` | 보호자 자유 프롬프트를 `gpt-6-luna`(1cr)로 `title`, `npcEmotion`, `situation`, `targetSkill`, `difficulty` 구조화(위험 발화 시 선차단) | 보호자 주제 입력 방식(폼 vs 자유 프롬프트) 모두 호환 | 선택 API이며 미호출 시에도 기존 `practice_topics` 흐름 영향 없음 |
| 30 | HTTP API / DTO | `POST /api/ai/dialogue/sessions/draft`, `/{sessionId}/refine`, `/{sessionId}/next-turn`, `DELETE /{sessionId}/draft` (`DialogueController`, `CreateDraftRequest/Response`, `RefineTurnRequest/Response`, `NextTurnRequest/Response`) | REST / Records | `com.onestep.ai.dialogue` | 방안 D 기반 세션 시작(4턴 Draft 캐시+1턴 반환), 오답/모름 `0ms` 반응+비동기 리파인, 정답 시 다음 턴 즉시 전환, 캐시 정리 | BE(`:8080`) ↔ AI(`:8081`) DB 없는 순수 HTTP 연동 규격 | BE는 정답 채점을 위해 받은 `choices[].isCorrect`를 FE 응답 전 제거 권장 |
| 31 | 방안 D 핵심 컴포넌트 | `SessionDraftCache`, `DialoguePromptBuilder`, `DialogueDraftValidator`, `DialogueSessionService` | `@Component` / `@Service` | `com.onestep.ai.dialogue` | Caffeine TTL 30분 캐시, System/User 분리 프롬프트, 압축 3턴+`closingLine`↔Full 4턴 듀얼 파서·조립기, 비동기 리파인 엔진 | `gpt-4.1` 출력 토큰 50% 절감(2.35~3.40초 달성) 및 `'잘 모르겠어'`·4턴 선택지 서버 일관 조립 | 압축 JSON은 AI 내부-OpenAI 간 전송 포맷이며, `SessionDialogueDraft`/BE 응답은 기존 4턴 스키마 유지 |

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
- **실측·테스트 검증 결과**:
  - 단위·HTTP 통합 테스트 (`./gradlew test --no-daemon --rerun-tasks`, `mock-enabled=true`): **77/77 PASS** (0 실패, 경고 0건 / 라이브 3종 skipped)
  - 최종 실서버 E2E 검증 (`DialogueLiveQualityTest` — `-DrunLiveTests=true`):
    - 보호자 주제 요약(`gpt-6-luna`, 1cr): **`3,779ms`**, `fallback=false`
    - 4턴 대화 Draft 생성(`gpt-4.1`, `jsonMode=true`, 16cr): **`3,401ms`** (`NF1303` 5초 이내 통과), `fallback=false`, `ragDocsUsed=3`, 1~4턴 이모지·선택지·힌트 정상 생성
    - 오답 선제 비동기 리파인(`gpt-6-luna`, 1cr): 동기 응답 **`1ms`**(`syncReturnMs=1`), `refinedApplied=true` 확인
- **병합 시 유의사항**:
  - 로컬 `.env`에서 `AI_CHAT_MODEL=gpt-4.1`로 맞추면 실서버 동작 시 기본값과 일치합니다.
  - BE는 `places.default_content`와 `rag_documents`를 함께 넘기거나 생략해도 AI 서버가 내장 기본값(`DefaultRagCatalog`, `FallbackContentLoader`)으로 무중단 대응합니다.

### [6단계] WBS 4.5.1, 4.5.2, 4.5.4, 4.5.5 — 영상편지 AI 파이프라인
- **관련 요구사항 / WBS**: F1325, F1326, F1327, F1328, NF1304, NF1305 / WBS 4.5.1, 4.5.2, 4.5.4, 4.5.5
- **선택한 기술·방식 (What)**: *(6단계 승인 후 기록)*
- **대안 비교 및 선택 이유 (Why & Trade-offs)**: *(6단계 승인 후 기록)*
- **구현 방식 및 데이터 흐름 (How)**: *(6단계 승인 후 기록)*
- **생성·수정 파일 및 의존성**: *(6단계 승인 후 기록)*
- **병합 시 유의사항**: *(6단계 승인 후 기록)*

### [7단계] WBS 4.7.1 — AI 성장 리포트 생성
- **관련 요구사항 / WBS**: F1314 / WBS 4.7.1
- **선택한 기술·방식 (What)**: *(7단계 승인 후 기록)*
- **대안 비교 및 선택 이유 (Why & Trade-offs)**: *(7단계 승인 후 기록)*
- **구현 방식 및 데이터 흐름 (How)**: *(7단계 승인 후 기록)*
- **생성·수정 파일 및 의존성**: *(7단계 승인 후 기록)*
- **병합 시 유의사항**: *(7단계 승인 후 기록)*

---

## 8. 외부 의존성 및 환경변수 관리표

> **보안 원칙**: 실제 API 키 값은 본 문서나 Git 저장소에 절대 기록·커밋하지 않습니다. 변수명, 용도, 필수 여부, 기본값 유무만 기록합니다.

### 8.1 AI 서버 의존성 (`build.gradle` — `Spring Boot 4.1.3 · Java 21 타깃`)
| 라이브러리 / 패키지 | 버전 | 용도 | 비고 |
| :--- | :--- | :--- | :--- |
| `org.springframework.boot:spring-boot-starter-webmvc` | `4.1.3` (Boot 관리) | 독립 AI 서버 HTTP REST API (`Jackson 3` 포함) | 포트 `8081` |
| `org.springframework.boot:spring-boot-starter-restclient` | `4.1.3` (Boot 관리) | `RestClient` 기반 `whisper-1` 멀티파트 STT 호출 | 6단계 사용 |
| `org.springframework.boot:spring-boot-starter-validation` | `4.1.3` (Boot 관리) | 요청 DTO 유효성 검증 (`@Valid`) | |
| `dev.langchain4j:langchain4j` | `1.25.0` | `ChatModel`, `OutputGuardrail`/`InputGuardrail`, `@AiService` | Core GA |
| `dev.langchain4j:langchain4j-open-ai` | `1.25.0` | OpenAI 호환 `OpenAiChatModel` (SSAFY GMS `baseUrl` 지정) | Core GA |
| `com.github.ben-manes.caffeine:caffeine` | Boot BOM 관리 | 방안 D `SessionDraftCache` 인메모리 TTL 캐시 | 5단계 사용 |
| `org.springframework.boot:spring-boot-starter-test` | `4.1.3` (Boot 관리) | JUnit 5, AssertJ 단위/통합 테스트 | |

### 8.2 FE 의존성 (`mediapipe-client/`)
| 라이브러리 / 패키지 | 버전 | 용도 | 비고 |
| :--- | :--- | :--- | :--- |
| `@mediapipe/tasks-vision` | 최신 안정판 *(6단계 세팅 시 고정)* | `FaceLandmarker` 표정 인식(5감정) + 홍채 눈맞춤 + 얼굴 검출 | 브라우저 내 처리(영상 미전송 `NF1305`) |

### 8.3 환경변수 목록 (`.env.example` · `application.yml` 일치)
| 환경변수명 | 사용처 | 필수 여부 | 기본값 | 설명 |
| :--- | :--- | :--- | :--- | :--- |
| `AI_SERVER_PORT` | AI 서버 | 선택 | `8081` | 독립 AI 서버 HTTP 포트 |
| `GMS_API_KEY` | AI 서버 | 필수(운영) | 빈 값(Mock 대체) | SSAFY GMS API 인증 키 (`.env`에만 저장, Git 미커밋) |
| `GMS_OPENAI_BASE_URL` | AI 서버 | 선택 | `https://gms.ssafy.io/gmsapi/api.openai.com/v1` | SSAFY GMS OpenAI 프록시 Base URL |
| `AI_CHAT_MODEL` | AI 서버 | 선택 | `gpt-4.1` | 짧은 대화 4턴 Draft 생성 모델 (`16 Credit`, `jsonMode=true`) |
| `AI_FAST_MODEL` | AI 서버 | 선택 | `gpt-6-luna` | 방안 D 오답 선제 리파인·프롬프트 요약 모델 |
| `AI_EVAL_MODEL` | AI 서버 | 선택 | `gpt-6.1-sol` *(잠정 — 6단계 확정)* | 영상편지 공감 발화 판정 모델 (6단계 테스트 후 최종 확정) |
| `AI_REPORT_MODEL` | AI 서버 | 선택 | `gpt-6-astra` | 비동기 AI 성장 리포트 모델 |
| `AI_STT_MODEL` | AI 서버 | 선택 | `whisper-1` | 영상편지 음성 인식(STT) 모델 |
| `AI_TTS_MODEL` | AI 서버 | 선택 | `gpt-4o-mini-tts` | 영상편지 실패 시 친절한 음성 코칭(TTS) 생성 모델 (`20 Credit`) |
| `AI_TIMEOUT_SECONDS` | AI 서버 | 선택 | `10` | LLM 호출 타임아웃(`NF1308` 10초 초과 시 Fallback) |
| `AI_MOCK_ENABLED` | AI 서버 | 선택 | `false` | `true` 시 실제 API 호출 없이 Mock 응답 반환 (테스트용) |
| `AI_LOG_REQUESTS` | AI 서버 | 선택 | `false` | `true` 시 LangChain4j 요청/응답 상세 로그 출력 |

---

## 9. 테스트 및 비기능 검수 통과 기록 (Verification Log)

| ID | 검수 항목 | 합격 기준 | 상태 | 검증 일시 및 결과 요약 |
| :--- | :--- | :--- | :--- | :--- |
| `F1310` | 짧은 대화 생성·진행 | 고정 4턴 구조, 의사소통 1~3단계 반영, `'잘 모르겠어'` 항상 포함, 오답 시 자연스러운 힌트 | **완료 (PASS)** | 2026-12-15 `DialogueSessionServiceTest` 3/3, `DialogueControllerTest` 1/1, `DialogueLiveQualityTest` E2E PASS (`gpt-4.1` 3,401ms, 비동기 리파인 `syncReturnMs=1`, `refinedApplied=true`) |
| `F1314` | AI 성장 리포트 생성 | 세션 종료 후 비동기 생성, 생성 중/실패 상태 및 재생성, 분석 문단 + 가정 미션 1개 이상 | 대기 | - |
| `F1324` | AI 연습 콘텐츠 생성 | JSON 형식 검증 → 실패 시 1회 재시도 → 재실패 시 장소별 기본 콘텐츠 대체 | **완료 (PASS)** | 2026-12-15 `DialogueDraftValidatorTest` 3/3, `DialogueSessionServiceTest` (파싱/타임아웃 Fallback 검증), `LightweightRagSelectorTest` 2/2, `TopicRecommendationEngineTest` 3/3 PASS |
| `F1325~F1326` | 영상편지 판정·NPC 반응 | 표정 + 공감 발화 판정, `"틀렸다"` 미사용, 1회 재시도 후 두 번째 실패 시 모범 답안 제시 | 대기 | - |
| `F1327` | 표정 인식 (5감정) | 5감정 + 신뢰도 초당 10회 이상 산출, 표본(감정별 20장) 정확도 70% 이상 (`NF1304`) | 대기 | - |
| `F1328` | 눈맞춤 비율 측정 | 시도마다 NPC 얼굴 바라본 시간 비율(0~100%) 산출 및 기록 | 대기 | - |
| `F1330` | 위험 발화 감지·안정화 응답 | AI 호출 전 사전 검사, 안정화 문구 반환, 보호자 알림 생성, 테스트 세트 30개 100% 감지 | **완료 (PASS)** | 2026-12-15 `SafetyDataset30Test` (위험 30/30, 오탐 0/15, 총 46/46), `SafetyInputGuardrailTest` (2/2, `chat`/`doChat` 0회 검증), `SafetyControllerTest` (2/2) |
| `NF1303` | 응답성 (성능) | AI 대화 응답 5초 이내 | **완료 (PASS)** | 2026-12-15 `DialogueLatencyBenchmarkTest` (`gpt-4.1` 1+3번 2,355ms) & `DialogueLiveQualityTest` (`gpt-4.1` Draft 3,401ms, `gpt-6-luna` 요약 3,779ms, 오답 리파인 1ms) |
| `NF1305` | 영상·아동 개인정보 보호 | 브라우저 개발자 도구 Network 탭 기준 카메라 원본 영상 미전송 확인 | 대기 | - |
| `NF1306` | 아동 응답 안전성 | 위험 검사 및 JSON 형식 검증 통과 응답만 노출, 실패 시 안전 문구/기본 콘텐츠 대체 | **완료 (PASS)** | 2026-12-15 `ChildSafeJsonOutputGuardrailTest` 4/4 + `DialogueDraftValidatorTest` 3/3 + `SafetyInputGuardrailTest` 2/2 + 전체 `./gradlew test` 77/77 PASS *(라이브 3 skipped)* |
| `NF1308` | 장애 대응 (가용성) | 외부 AI API 오류 또는 10초 타임아웃 시 장소별 기본 콘텐츠로 대체 (화면 멈춤 없음) | **PASS (단위·통합 기반)** | 2026-12-15 `AiResilientExecutorTest` 4/4, `FallbackContentLoaderTest` 3/3, `AiHealthControllerTest` 2/2, `GmsLiveSmokeTest` 1/1 PASS |
