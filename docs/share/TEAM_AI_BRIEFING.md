# 한걸음 AI 파트 팀 공유 브리핑 (`TEAM_AI_BRIEFING`)

> 기준: 요구사항 정의서 v0.9 · ERD v7 / Flyway V10 (13테이블) · 독립 AI 서버 `:8081`(옵션 A)

---

## 1. 전체 AI 실행 흐름 요약

```mermaid
flowchart TD
  S0["0. 보호자 주제 등록 (F1301, 선택)\nPOST /topics/summarize (gpt-6-luna 1cr)"] --> S1
  S1["1. 짧은 대화 시작 CHAT (F1310·F1324)\nPOST /dialogue/sessions/draft (generateTopic=true · gpt-4.1 + 경량RAG)\n주제+4턴 동시 생성·캐싱 → 1턴 즉시 반환"] --> S2
  S2{"2. 아동 선택 (1~3턴)"}
  S2 -->|"오답 / 잘 모르겠어"| S2R["POST /refine (0ms 즉시 힌트)\n+ 백그라운드 다음 턴 리파인 (gpt-6-luna)"] --> S2
  S2 -->|"위험 발화 (F1330)"| SA["즉시 차단 + 안정화 문구\nguardian_alerts 적재"]
  S2 -->|"정답"| S2N["POST /next-turn (추가대기 0ms)\n칭찬 지연 후 다음 턴 전환"] --> S2
  S2N -->|"4턴 CLOSING"| S3{"마무리 선택"}
  S3 -->|"QUIT"| DEL1["DELETE /dialogue/.../draft\n→ 리포트 생성"]
  S3 -->|"VIDEO_LETTER (READY)"| S4["3. 전환 예고 SCR-SES-002 (수동 버튼 대기)\nPOST /video-letter/.../prepare + GET /coaching-pack\n+ 브라우저 preloadFaceLandmarker()"]
  S4 --> S5["4. 영상편지 CALL (F1325~F1329, continuous=true)\n브라우저 MediaPipe 5감정 게인보정·눈맞춤·실시간 코칭\n→ POST /evaluate-audio (whisper-1 환각필터 + Tier1/gpt-4.1 + Typecast TTS)"]
  S5 -->|"1차 실패: 답 비노출\n2차·무응답: 모범답안"| S5
  S5 -->|"성공 or 3차 완료"| S6["5. 세션 종료 DONE (F1314)\nBE @Async → POST /reports/generate (gpt-4.1)\n→ DELETE /video-letter/.../cache & /dialogue/.../draft"]
```

| 단계 | 화면/상태 | 주체 | 핵심 동작 |
| :---: | :--- | :--- | :--- |
| **0** | 보호자 주제 등록 | BE → AI | *(선택)* 긴 프롬프트를 `practice_topics` 5필드로 요약 (`gpt-6-luna`) |
| **1** | 짧은 대화 시작 (`CHAT`) | BE → AI | **방안 D**: `generateTopic=true` 시 주제+4턴 초안을 1회 호출로 동시 생성·캐싱(60분 TTL, 직전 감정·목표기술 연속 제외)하고 1턴만 반환 (`gpt-4.1` + 경량 RAG 2~3건) |
| **2** | 1~3턴 진행 (`CHAT`) | BE → AI | 오답/`'잘 모르겠어'` 시 `0ms` 반응 + 비동기 리파인(`gpt-6-luna`), 정답 시 대기 `0ms` 다음 턴 전환 |
| **3** | 전환 예고 (`READY`) | FE·BE → AI | 아동 수락 전 화면 고정. 대기 중 `prepare`(인사·축하 TTS, 말하기 힌트는 2차 실패 시 지연 합성) + `coaching-pack` + MediaPipe 선로딩 |
| **4** | 영상편지 (`CALL`) | FE·BE → AI | **원본 영상 미전송(`NF1305`)**. 수치+음성만 전송 → 1차 실패 답 비노출(`SPEECH_RETRY_NUDGE`), 2차/`NO_RESPONSE` 모범 답안 |
| **5** | 세션 종료 (`DONE`) | BE `@Async` → AI | SQL 집계 + 오답 누적 + RAG 결합해 한국 아동발달센터 SOAP 성장 리포트·가정 미션 2건 생성 (`gpt-4.1`) |

---

## 2. 기능별 AI 기술·모델 선정 요약 (SSAFY GMS · 30,000 Credit 예산 최적화)

| 기능 | 확정 기술 / 모델 | 비용 | 채택 이유 (실측 근거) |
| :--- | :--- | :---: | :--- |
| **짧은 대화 생성** | LangChain4j `1.25.0` + **`gpt-4.1`** (`jsonMode=true`, 10s) | `16cr` | 추론형 `gpt-6.1-sol`은 10초 초과 실패; `gpt-4.1` + 압축 JSON은 실측 **`3.55s`**(`NF1303` 5초 이내 통과) |
| **리파인 · 요약 · 안전 보조** | **`gpt-6-luna`** (10s) | `1cr` | 고빈도 경량 작업 초저비용 처리(주제 요약 **`4.21s`**, 오답 리파인 비동기로 동기 **`1ms`**) |
| **영상편지 발화 판정** | `0ms` 규칙(Tier-1) + **`gpt-4.1`** (Tier-2, 10s) | `16cr` | 명확한 공감 발화는 `0ms/0cr` 규칙 처리, 애매한 자유 발화만 `gpt-4.1` 평균 **`1.74s`** 판정 |
| **음성 인식 / 코칭 TTS** | **`whisper-1`** (`temperature=0`, `verbose_json`) / **`Typecast ssfm-v30`** (미설정 시 `gpt-4o-mini-tts` 폴백) | `5cr` / `Typecast` (폴백 `20cr`) | 인메모리 STT(무음·유튜브 환각·부분 프롬프트 에코 필터) + NPC/5감정 보이스 프리셋 캐싱(말하기 힌트는 2차 실패 시 지연 합성) |
| **AI 성장 리포트** | **`gpt-4.1`** (`jsonMode=true`, 60s) | `16cr` | 세션당 1회 비동기 생성. `gpt-6-astra`(100cr, 41.3s) 대비 6.2배 비용 절감 + 실측 **`17.6s`** 2.3배 속도 향상으로 30,000cr 예산 최적화 |
| **경량 RAG / 위험 차단** | 규칙 메타데이터 RAG / 정규화 규칙 + `gpt-6-luna` | `0~1cr` | Vector DB(`F1338` 추후) 없이 3단계 SQL 필터(`0ms`). 위험 30/30 감지·오탐 0/15, Fail-Closed |
| **표정 · 눈맞춤 · VAD** | **`@mediapipe/tasks-vision`** + 연속 핸즈프리 VAD (`continuous: true`) | `0cr` | 브라우저 로컬 WASM 처리(영상 미전송 `NF1305`), 5감정 게인·안경 `SURPRISED` 보정 + 발화 전 2.0s 피크-윈도우(`350ms`/`25%`/`0.50`) + 실시간 음성 코칭 |

> **기술 스택 결론**: Java 21 + Spring Boot `4.1.3` + LangChain4j `1.25.0` GA 채택 (LangGraph4j 미채택 — 4턴 대화·리포트 흐름이 확정형이라 Java 직렬/비동기 제어가 더 빠르고 안정적).

---

## 3. 요구사항 v0.8 → v1.0 동기화 필요 사항 (의도 고도화 4건)

| 항목 | 기존 v0.8 명세 | AI 파트 고도화 구현 | 호환/비고 |
| :--- | :--- | :--- | :--- |
| **영상편지 녹음** (`F1325`) | 말하기 버튼을 누르는 동안 녹음 | **핸즈프리 VAD 자동 시작·종료** (NPC 발화 중 일시정지) | `submitNow()` 수동 버튼 방식도 병행 유지 |
| **무응답 기준** (`F1329`) | 10초 무응답 일괄 | **`comm_level` 차등** (`L1 15초 / L2 12초 / L3 10초`) | L3은 10초 동일, L1·L2는 발달장애 잠복기 배려 |
| **부위별 코칭** (`F1337` 일부) | 복합 감정·부위 교정 추후 | **기본 5감정 부위별 `0ms` 음성 코칭 선반영** | 복합 감정은 원래대로 추후 구현 유지 |
| **리포트·개인화 확장** | 기본 요약 + 가정 미션 1개 | **SOAP 리포트(`detail JSON` 1컬럼 확정) + 가정 미션 2건 + `child_learning_profiles` 제안** | 외부 `metrics` 제거(AI 내부 계산 유지), 차트는 7~9번 SQL 집계 |

---

## 4. 3자(BE · FE · AI) 공통 확인 및 팀 대기 안건 체크리스트

- [ ] **안건 `#12` (놀람·평온 기본 주제)**: `for-be/seed_ai_data.sql`에 포함된 4건 가안 문구 팀 리뷰 확정
- [ ] **안건 `#11` (영상 저장 여부)**: 현재 `NF1305` 기준 **원본 영상 미저장/미전송** 유지 확인
- [ ] **요구사항 v0.8 → v1.0 동기화 4건**: 핸즈프리 VAD / `comm_level`별 무응답 `15·12·10초` / 5감정 부위별 `0ms` 음성 코칭 / SOAP 리포트(`detail JSON` 1컬럼) 확정 반영
- [x] **리포트 노출 범위(`SCR-GRD-001`)**: `guardian_reports.detail (JSON)` 1컬럼 저장 확정(`metrics` 미저장, 차트는 7~9번 SQL 집계) — FE 카드 UI 필드 매핑 확인
- [ ] **기타 안건 (`#3`, `#7`)**: `#3` 소셜 로그인(AI 영향 없음) / `#7` `places.default_content` DB vs AI 파일 저장 위치(양쪽 호환 완료)
