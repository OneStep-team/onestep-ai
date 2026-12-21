# BE 연동 가이드 (`for-be`)

> 대상: 백엔드(`BE :8080`, MySQL 전담) → AI 서버(`http://localhost:8081/api/ai`, DB 없는 옵션 A)  
> 상세 API 스키마: [AI_API_SPEC.md](./AI_API_SPEC.md) · 초기 시드 SQL: [seed_ai_data.sql](./seed_ai_data.sql)

---

## 1. 기본 연결 · 타임아웃

- **Base URL**: `http://localhost:8081/api/ai` (`AI_SERVER_PORT=8081`, 기본 `AI_SERVER_ADDRESS=127.0.0.1`)
- **선택적 내부 인증**: `AI_INTERNAL_API_KEY` 설정 시 `GET /api/ai/health`를 제외한 모든 `/api/ai/**` 요청에 `X-AI-INTERNAL-KEY` 헤더 포함 필수
- **BE `RestClient`/`WebClient` 권장 타임아웃**:
  - 일반·실시간 API(`1~14번`): **12~15초** (AI 내부 10초 제한 + Fallback 여유)
  - 성장 리포트(`15번 /reports/generate`): BE `@Async` 스레드 **70초** (AI 내부 60초 제한 대응)
- **멀티파트 업로드 상한**: 파일 `10MB` / 요청 `12MB` (초과 시 `413 PAYLOAD_TOO_LARGE` JSON 반환)

---

## 2. BE ↔ AI 호출 흐름 및 DB 저장 매핑

```mermaid
sequenceDiagram
  autonumber
  participant FE as FE (Vue 3)
  participant BE as BE (:8080 · MySQL)
  participant AI as AI (:8081 · Cache)

  opt 보호자 주제 요약 (선택)
    BE->>AI: POST /topics/summarize
    AI-->>BE: title, npcEmotion, situation, targetSkill, difficulty
  end
  BE->>AI: POST /dialogue/sessions/draft (generateTopic·recentTopics·emotionStats·날씨·RAG·default_content)
  AI-->>BE: firstTurn(1턴) + recommendedTimings + episodeSummary
  Note over BE: learning_sessions INSERT, 1턴만 chat_turns INSERT

  loop 1~3턴 진행
    alt 오답 또는 '잘 모르겠어' (자유발화 시 /safety/check 선행)
      BE->>AI: POST /dialogue/sessions/{id}/refine
      AI-->>BE: npcReaction(0ms) + highlightCorrectChoice + 비동기 다음턴 리파인
      Note over BE: chat_answers INSERT ('잘 모르겠어'는 is_correct=NULL)
    else 정답
      BE->>AI: POST /dialogue/sessions/{id}/next-turn
      AI-->>BE: praiseReaction + nextTurn(2~4턴) + recommendedTransitionDelayMs
      Note over BE: chat_answers(true) + 다음턴 chat_turns INSERT
    end
  end

  alt 4턴 QUIT
    BE->>AI: DELETE /dialogue/sessions/{id}/draft
  else 4턴 VIDEO_LETTER (READY → CALL)
    BE->>AI: POST /video-letter/sessions/{id}/prepare + GET /coaching-pack?npcName={npcName}
    FE->>BE: MediaPipe 수치 + 녹음 WebM (원본영상 미전송)
    BE->>AI: POST /video-letter/evaluate-audio (or /evaluate)
    AI-->>BE: 판정 + feedbackAudios[] + 2차/NO_RESPONSE 모범답안
    Note over BE: video_letter_attempts INSERT (예외는 null 유지)
  end

  Note over BE: 세션 DONE → guardian_reports INSERT(GENERATING)
  BE->>AI: (@Async) POST /reports/generate
  AI-->>BE: summary, homeMission, detail, updatedLearningProfile
  Note over BE: guardian_reports UPDATE(DONE/FAILED, summary·home_mission·detail) + child_learning_profiles UPSERT
  BE->>AI: DELETE /video-letter/sessions/{id}/cache & /dialogue/.../draft
```

---

## 3. 시점별 AI 엔드포인트 매핑 요약 (`15종`)

| 단계 / 시점 | BE가 DB에서 읽어 보낼 데이터 | 호출 API ([AI_API_SPEC.md](./AI_API_SPEC.md)) | BE DB 저장·처리 |
| :--- | :--- | :--- | :--- |
| **헬스·연동 점검** | `placeCode`(선택) | `GET /health`, `POST /health/prompt-test` | 서버 기동·Fallback 동작 확인 |
| **위험 발화 선검사** | 발화 원문 (`SHORT_CHAT`/`VIDEO_LETTER`) | `POST /safety/check` | `blocked=true` 시 `guardian_alerts` INSERT + 본 AI 중단 |
| **0. 주제 등록** *(선택)* | 보호자 자유 프롬프트, 선호 감정 | `POST /topics/summarize` | 보호자 확인 후 `practice_topics` INSERT |
| **1. 대화 시작 (`CHAT`)** | `child_profiles`(만나이), `practice_topics`, `npcs`, `places.default_content`, `rag_documents`, `child_learning_profiles`(`emotion_stats` 포함), 최근 주제(`recentTopics`), 날씨 | `POST /dialogue/sessions/draft` (`generateTopic=true` 지원) | `learning_sessions` INSERT (`topic_title` 등 스냅샷 저장, AI 생성 시 `topic_id=NULL`) + **1턴만** `chat_turns` INSERT |
| **2a. 오답/모름 (`CHAT`)** | 현재 턴, `attemptNo`, `isUnknown`, `responseLatencyMs` | `POST /dialogue/sessions/{id}/refine` | `chat_answers` INSERT (`is_unknown=true` 시 `is_correct=NULL`) |
| **2b. 정답 (`CHAT`)** | 현재 턴, 선택지, `responseLatencyMs` | `POST /dialogue/sessions/{id}/next-turn` | `chat_answers(true)` + 다음 턴 `chat_turns` INSERT, `isFallback` 보정 |
| **3. 전환 예고 (`READY`)** | `practice_topics`, `npcs`, `child_profiles` | `QUIT`→`DELETE .../draft` / `VIDEO_LETTER`→`POST .../prepare` + `GET /coaching-pack?npcName=` | `closing_choice`, `status` UPDATE (**`Draft` 선삭제 금지**) |
| **4. 영상편지 (`CALL`)** | `practice_topics`, `attemptNo`, FE 수치 + WebM | `POST /video-letter/evaluate-audio`(or `/evaluate`), `GET .../summary` | `video_letter_attempts` INSERT(예외 `null`), 위험 시 `guardian_alerts` INSERT |
| **5. 리포트 (`DONE`)** | 7~9번 SQL 집계(`video_letter_attempts` 포함 권장 — 재생성 대비), `guardian_alerts`, `rag_documents`, 이전 추이 | `@Async` `POST /reports/generate` → 완료 후 `DELETE .../cache` & `.../draft` | `guardian_reports` `GENERATING`→`DONE`/`FAILED` (`summary`, `home_mission`, `detail`) + `child_learning_profiles` `UPSERT` *(차트는 7~9번 SQL 집계)* |

---

## 4. BE 팀원과 맞춰봐야 할 7가지 협의 체크리스트

1. [ ] **API 경로·DTO·타임아웃**: [AI_API_SPEC.md](./AI_API_SPEC.md) 15종 필드명·Enum 대문자 일치, 일반 `12~15초` / 리포트 `@Async` `70초`, `/evaluate-audio` 멀티파트(`metadata` + `audio`, `10MB` 상한) 확인
2. [ ] **정답 스포일러 제거**: AI `choices[]`의 `isCorrect`를 **BE가 FE 응답 전 제거/마스킹**할지 및 `choices` 내부 키(`npcReaction`, `choiceType`, `closingChoice`) 합의
3. [ ] **DB `NULL` · 통계 규약**:
   - `'잘 모르겠어'`(`is_unknown=true`) → `chat_answers.is_correct = NULL` 저장 또는 SQL 집계 시 `WHERE is_unknown = false` 분리
   - `NO_FACE`·`NO_RESPONSE` 예외 → `video_letter_attempts.is_expression_ok`/`is_speech_ok`에 **`NULL` 그대로 저장**
4. [ ] **캐시 삭제 순서**: `4턴 → VIDEO_LETTER` 진입 시 `DELETE .../draft`를 먼저 부르지 말고(`/prepare`가 3턴 모범 발화 재사용), 세션 `DONE`·리포트 후 `/cache`와 함께 정리
5. [ ] **시드 데이터 & `target_skill`**: [seed_ai_data.sql](./seed_ai_data.sql) 적재 담당, 안건 `#7`(`places.default_content` DB vs AI 파일 — 양쪽 호환), `target_skill` 표준 6종 드롭다운/자유입력 여부 확정
6. [x] **테이블 `child_learning_profiles` · Flyway `V1~V10` 반영**: 13개 테이블 스키마 반영 완료 (`V6` `account_type` 삭제, `V8` `response_latency_ms`, `V9` `learning_sessions` 주제 스냅샷, `V10` `attempt_no INT`)
7. [ ] **개인정보 미전달(`NF1305`)**: AI 요청 시 `birth_date` 원문(`age` 정수만)·`region_name`(날씨/기온만)·보호자 연락처 제외 확인
