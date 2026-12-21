# ERD

---

<aside>
📌

기준: 요구사항 정의서 v0.9 · ERD v7 / Flyway V1~V10 반영 (13테이블, V6에서 `members.account_type` 삭제, V8 `response_latency_ms` 추가, V9 `learning_sessions` 주제 스냅샷 추가, V10 `video_letter_attempts.attempt_no` `INT` 확장) · 팀 확인 전 초안. DB 읽기·쓰기(1~13번 전체)는 BE(Spring)가 전담하고, AI 서버(:8081)는 DB에 직접 접근하지 않는 Stateless API로 동작한다. 리포트는 `summary`, `home_mission`, `detail`(JSON)을 저장·조회하고, 차트 수치는 7~9번 테이블 SQL로 집계한다.

</aside>

## 규칙

- 테이블명: 소문자 snake_case, 복수형
- PK: `단수형_id` BIGINT AUTO_INCREMENT
- FK 컬럼명: 참조하는 PK 이름 그대로 (members를 참조하면 `member_id`)
- 삭제: `deleted_at`으로 논리 삭제
- 표기: PK 기본키, FK 외래키, UQ 유니크, NN NOT NULL, AI AUTO_INCREMENT

[](https://www.erdcloud.com/d/NDuECpH2p2tifxcuX)

![image.png](ERD/image.png)

## 1. members

보호자 계정. 로그인하는 주체는 보호자뿐이고 아동은 이 계정 안의 프로필이다. 회원가입할 때 1행 생긴다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| member_id | BIGINT | PK, AI |  |
| email | VARCHAR(100) | UQ, NN | 로그인 아이디 |
| password | VARCHAR(255) | NN | BCrypt 해시. 소셜 로그인을 넣으면 NULL 허용으로 변경 |
| name | VARCHAR(50) | NN |  |
| phone | VARCHAR(20) | NULL | 연락처(선택) |
| pin | VARCHAR(255) | NN | 보호자 화면 PIN 4자리 해시 (F1331) |
| pin_fail_count | TINYINT | NN | 기본값 0. 5회 연속 틀리면 잠금 |
| pin_locked_until | DATETIME | NULL | 잠금 해제 시각 |
| region_name | VARCHAR(100) | NULL | 동네 이름 (날씨용) |
| region_lat | DECIMAL(9,6) | NULL | 날씨 API용 위도 |
| region_lon | DECIMAL(9,6) | NULL | 날씨 API용 경도 |
| provider | VARCHAR(20) | NULL | 보류 소셜 로그인 제공자 |
| provider_id | VARCHAR(100) | NULL | 보류 소셜 계정 고유 ID |
| agreed_at | DATETIME | NN | 아동 정보 수집 동의 시각 |
| created_at | DATETIME | NN |  |
| updated_at | DATETIME | NN |  |
| deleted_at | DATETIME | NULL | 탈퇴(비활성). 같은 이메일로 재가입 불가 (email UQ 유지) |

## 2. child_profiles

아동 프로필. 프로필 선택 화면의 "아이" 카드이고, 학습 기록은 모두 여기에 붙는다. 가입할 때 보호자와 함께 생긴다(MVP는 1명).

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| child_id | BIGINT | PK, AI |  |
| member_id | BIGINT | FK → members, NN | 보호자 |
| nickname | VARCHAR(50) | NN | 실명은 받지 않음 |
| birth_date | DATE | NN | 생년월일. 나이는 계산해서 사용 |
| comm_level | TINYINT | NN | 의사소통 수준 1~3 |
| interests | VARCHAR(255) | NULL | 관심사(선택) |
| created_at | DATETIME | NN |  |
| updated_at | DATETIME | NN |  |
| deleted_at | DATETIME | NULL | 보호자가 탈퇴하면 함께 비활성 |

## 3. npcs

마을의 대화 상대 캐릭터(민수, 지유). 개발할 때 미리 넣어 두는 고정 데이터다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| npc_id | BIGINT | PK, AI |  |
| name | VARCHAR(50) | NN |  |
| personality | TEXT | NN | AI 프롬프트에 넣을 성격 설명 |
| model_key | VARCHAR(100) | NN | 프론트가 띄울 3D 모델 식별자 |

## 4. places

마을 장소(놀이터, 빵집). 장소 하나에 NPC 하나가 있고(결정 #9), 연습 주제와 RAG 자료가 장소 기준으로 묶인다. 고정 데이터다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| place_id | BIGINT | PK, AI |  |
| npc_id | BIGINT | FK → npcs, NULL | 이 장소의 NPC |
| code | VARCHAR(30) | UQ, NN | PLAYGROUND, BAKERY (3D 오브젝트 매칭용) |
| name | VARCHAR(50) | NN |  |
| description | VARCHAR(255) | NULL |  |
| default_content | JSON | NULL | AI 실패 시 쓰는 기본 콘텐츠. 저장 위치는 결정 #7 |

## 5. practice_topics

연습 주제. "빵집에서, 지유가 생일이라 기쁜 상황" 같은 설정이고 대사는 없다. AI가 이 설정으로 대화를 만든다. 기본 연습 주제는 미리 넣어 두고, 커스텀은 보호자가 등록한다(F1301~F1304).

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| topic_id | BIGINT | PK, AI |  |
| member_id | BIGINT | FK → members, NULL | 작성자. NULL이면 기본 연습 주제 |
| place_id | BIGINT | FK → places, NN |  |
| title | VARCHAR(100) | NN |  |
| npc_emotion | ENUM('HAPPY','SAD','ANGRY','SURPRISED','NEUTRAL') | NN | NPC 감정 = 영상편지 목표 표정 |
| situation | TEXT | NULL | 감정의 이유가 되는 상황 설명 |
| target_skill | VARCHAR(100) | NN | 목표 기술 |
| difficulty | TINYINT | NULL | 난이도(선택) |
| is_default | BOOLEAN | NN | 기본 연습 주제는 수정·삭제 불가 |
| created_at | DATETIME | NN |  |
| updated_at | DATETIME | NN |  |
| deleted_at | DATETIME | NULL | 논리 삭제. 지워도 과거 세션 기록은 남음 |

## 6. learning_sessions

아동이 NPC를 눌러 연습을 한 번 시작할 때 1행 생긴다. 대화 기록·영상편지 시도·리포트·알림이 모두 이 세션에 매달려 "어느 연습의 기록인지"를 묶어 준다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| session_id | BIGINT | PK, AI |  |
| child_id | BIGINT | FK → child_profiles, NN |  |
| place_id | BIGINT | FK → places, NN | V9 추가 |
| topic_id | BIGINT | FK → practice_topics, NULL | NULL이면 AI가 만든 주제 (V9 변경) |
| topic_title | VARCHAR(100) | NULL | 시작 처리 중이면 NULL (V9 추가) |
| topic_situation | TEXT | NULL | V9 추가 |
| npc_emotion | ENUM('HAPPY','SAD','ANGRY','SURPRISED','NEUTRAL') | NULL | 영상편지 목표 표정 (V9 추가) |
| target_skill | VARCHAR(100) | NULL | V9 추가 |
| status | ENUM('CHAT','READY','CALL','DONE') | NN | 대화 중 → 영상편지 준비 → 영상편지 중 → 완료 |
| closing_choice | ENUM('VIDEO_LETTER','QUIT') | NULL | 4턴 마무리 선택 (F1341) |
| is_fallback | BOOLEAN | NN | AI 대신 기본 콘텐츠를 썼는지 |
| started_at | DATETIME | NN |  |
| ended_at | DATETIME | NULL |  |

## 7. chat_turns

짧은 대화의 NPC 쪽 기록. 턴 1개 = 1행이라 세션 하나에 최대 4행이다. AI가 매번 대사를 새로 만들기 때문에, 무슨 질문에 무엇을 골랐는지 알 수 있도록 대사와 선택지를 저장한다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| turn_id | BIGINT | PK, AI |  |
| session_id | BIGINT | FK → learning_sessions, NN | (session_id, turn_no) UQ |
| turn_no | TINYINT | NN | 1~4 |
| turn_role | ENUM('EMOTION','SITUATION','REACTION','CLOSING') | NN | 감정 읽기 / 상황 이해 / 반응 고르기 / 마무리 |
| npc_line | TEXT | NN | NPC 대사 |
| choices | JSON | NN | 보여준 선택지 2~3개(글·이모지·정답 여부) |
| hint | TEXT | NULL | 오답일 때 NPC가 주는 힌트 |
| created_at | DATETIME | NN |  |

## 8. chat_answers

짧은 대화의 아동 쪽 기록. 선택지를 한 번 고를 때마다 1행 생긴다(기본 4행, 오답 후 다시 고르면 늘어남). 리포트의 턴별 정답률과 '잘 모르겠어' 횟수가 여기서 나온다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| answer_id | BIGINT | PK, AI |  |
| turn_id | BIGINT | FK → chat_turns, NN |  |
| attempt_no | TINYINT | NN | 같은 턴에서 몇 번째 선택인지 |
| answer_text | VARCHAR(255) | NN | 고른 선택지 |
| is_correct | BOOLEAN | NULL | 4턴(마무리) 및 '잘 모르겠어'(is_unknown=true)는 NULL |
| is_unknown | BOOLEAN | NN | '잘 모르겠어'를 골랐는지 |
| is_blocked | BOOLEAN | NN | 위험 발화로 막혔는지 (F1330) |
| response_latency_ms | INT | NULL | 답변 반응 시간(ms) (V8 추가) |
| created_at | DATETIME | NN |  |

## 9. video_letter_attempts

영상편지 기록. 시도 1번 = 1행이라 최대 3행(첫 시도 → 다시 시도 → 모범 답안 따라 하기). 영상은 저장하지 않고 분석 결과와 말만 남긴다. 감정별 성공률·혼동 감정·눈맞춤 차트가 여기서 나온다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| attempt_id | BIGINT | PK, AI |  |
| session_id | BIGINT | FK → learning_sessions, NN |  |
| attempt_no | INT | NN | 세션 안 전체 시도 순번 (무응답·얼굴 미인식 포함, V10 확장) |
| is_guided | BOOLEAN | NN | 모범 답안을 보고 한 시도인지 |
| target_emotion | ENUM(5감정) | NN | 목표 표정 |
| detected_emotion | ENUM(5감정) | NULL | 인식 결과 |
| confidence | DECIMAL(4,3) | NULL | 인식 신뢰도 |
| eye_contact_ratio | DECIMAL(5,2) | NULL | NPC 얼굴을 바라본 시간 비율 0~100 |
| speech_text | TEXT | NULL | 아동이 한 말 (STT 결과) |
| is_expression_ok | BOOLEAN | NULL | 표정 판정 (NO_FACE/NO_RESPONSE 예외 시 NULL) |
| is_speech_ok | BOOLEAN | NULL | 말 판정(AI) (NO_FACE/NO_RESPONSE 예외 시 NULL) |
| is_success | BOOLEAN | NN | 최종 판정 |
| exception_type | ENUM('NO_FACE','NO_RESPONSE') | NULL | 얼굴 미인식·무응답 (comm_level별 15/12/10초, F1329) |
| is_blocked | BOOLEAN | NN | 위험 발화 |
| created_at | DATETIME | NN |  |

## 10. guardian_reports

AI 성장 리포트. 세션이 끝나면 BE(Spring)가 비동기(`@Async`)로 AI 서버를 호출해 받아온 분석 문단(`summary`), 가정 미션(`home_mission`), 구조화 상세(`detail`)를 저장하고 조회한다. 차트 수치는 기존대로 7~9번 테이블을 SQL로 집계해 그린다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| report_id | BIGINT | PK, AI |  |
| session_id | BIGINT | FK → learning_sessions, UQ, NN | 세션 하나에 리포트 하나 |
| status | ENUM('GENERATING','DONE','FAILED') | NN | 생성 중 / 완료 / 실패(다시 생성 버튼) |
| summary | TEXT | NULL | AI 분석 문단 |
| home_mission | TEXT | NULL | 가정 미션 |
| detail | JSON | NULL | AI 구조화 리포트 상세 (SOAP 6영역·가정 미션 2건·차기 계획) |
| created_at | DATETIME | NN |  |
| updated_at | DATETIME | NN |  |

## 11. guardian_alerts

위험 발화가 감지되면 생기는 보호자 알림(F1330 → F1316). 대시보드의 "확인하지 않은 알림 n건"과 알림 목록에 쓰인다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| alert_id | BIGINT | PK, AI |  |
| session_id | BIGINT | FK → learning_sessions, NN | 발생한 학습 세션 |
| source | ENUM('SHORT_CHAT','VIDEO_LETTER') | NN | 어디서 감지됐는지 |
| category | ENUM('SELF_HARM','VIOLENCE','ANXIETY') | NN | 감지 유형 |
| is_checked | BOOLEAN | NN | 확인 처리 여부 |
| checked_at | DATETIME | NULL |  |
| created_at | DATETIME | NN | 발생 시각 |

## 12. rag_documents

AI를 부르기 전에 프롬프트에 붙이는 사회성 훈련 자료. 장소와 목표 기술로 2~3개를 골라 쓴다(경량 RAG). 개발할 때 미리 넣어 둔다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| doc_id | BIGINT | PK, AI |  |
| place_id | BIGINT | FK → places, NULL | NULL이면 모든 장소 공통 |
| target_skill | VARCHAR(100) | NULL |  |
| title | VARCHAR(200) | NN |  |
| content | TEXT | NN |  |
| source | VARCHAR(255) | NULL | 출처 |
| created_at | DATETIME | NN |  |

## 13. child_learning_profiles

아동 학습 요약 스냅샷 (AI 개인화·중복 방지용, 선택). 세션 종료 시 BE(Spring)가 AI 리포트 응답(`updatedLearningProfile`)을 UPSERT하고, 다음 대화 시작 시 조회해 AI 요청에 담아 보낸다.

| 컬럼 | 타입 | 제약 | 비고 |
| --- | --- | --- | --- |
| child_id | BIGINT | PK, FK → child_profiles | 아동 하나에 1행 |
| completed_session_count | INT | NN | 기본값 0 |
| recent_topic_ids | JSON | NULL |  |
| recent_episode_summaries | JSON | NULL |  |
| emotion_stats | JSON | NULL |  |
| confused_emotion_pairs | JSON | NULL |  |
| weak_turn_role | ENUM('EMOTION','SITUATION','REACTION') | NULL |  |
| recent_closing_choices | JSON | NULL |  |
| last_home_mission | VARCHAR(255) | NULL |  |
| updated_at | DATETIME | NN |  |

## 관계

N:M 관계는 없다. 전부 1:N 또는 1:1이고, 식별 관계는 `child_learning_profiles` 하나뿐이다.

| 부모 | 자식 | 관계 | 식별 | 부모 필수 | FK |
| --- | --- | --- | --- | --- | --- |
| members | child_profiles | 1 : N (MVP는 1명) | 비식별 | 필수 | member_id |
| members | practice_topics | 1 : 0..N | 비식별 | 선택 | member_id (NULL이면 기본 연습 주제) |
| npcs | places | 1 : 0..N | 비식별 | 선택 | npc_id |
| places | practice_topics | 1 : N | 비식별 | 필수 | place_id |
| places | rag_documents | 1 : 0..N | 비식별 | 선택 | place_id (NULL이면 모든 장소 공통) |
| child_profiles | learning_sessions | 1 : 0..N | 비식별 | 필수 | child_id |
| places | learning_sessions | 1 : 0..N | 비식별 | 필수 | place_id (V9) |
| practice_topics | learning_sessions | 1 : 0..N | 비식별 | 선택 | topic_id (NULL이면 AI 생성 주제, V9) |
| learning_sessions | chat_turns | 1 : 0..4 | 비식별 | 필수 | session_id |
| chat_turns | chat_answers | 1 : 0..N | 비식별 | 필수 | turn_id |
| learning_sessions | video_letter_attempts | 1 : 0..N | 비식별 | 필수 | session_id ([종료]를 고르면 0, V10) |
| learning_sessions | guardian_reports | 1 : 0..1 | 비식별 | 필수 | session_id (UQ) |
| learning_sessions | guardian_alerts | 1 : 0..N | 비식별 | 필수 | session_id |
| child_profiles | child_learning_profiles | 1 : 0..1 | **식별** | 필수 | child_id (PK 겸 FK) |

### 관계 읽는 법 (ERDCloud)

**관계 종류**

| 표기 | 뜻 | 예시 |
| --- | --- | --- |
| 1:1 | A 하나에 B 하나 | 학습 세션 ↔ 리포트 |
| 1:N | A 하나에 B 여러 개 | 보호자 → 연습 주제 |
| N:M | A 여러 개 ↔ B 여러 개 | 학생 ↔ 수업 |

N:M은 테이블로 바로 만들 수 없다. 중간에 연결 테이블(예: 수강 테이블에 student_id, class_id)을 두고 1:N 두 개로 나눈다.

**선 끝 모양 (까마귀발 표기)**

- 세로줄 두 개: 반드시 1
- 동그라미 + 세로줄: 0 또는 1
- 세로줄 + 까마귀발: 1개 이상
- 동그라미 + 까마귀발: 0개 이상

**식별 / 비식별**

- 비식별(점선): 부모 PK가 자식의 일반 FK 컬럼으로 들어간다. 자식은 자기 PK가 따로 있다
- 식별(실선): 부모 PK가 자식의 PK가 된다

**부모 필수 / 선택**

자식 FK가 NOT NULL이면 필수, NULL을 허용하면 선택이다. 선택이면 부모 쪽 선 끝에 동그라미를 붙인다.

**DDL 가져온 뒤 ERDCloud에서 고칠 것**

- guardian_reports: 1:N → 1:1
- child_learning_profiles: 1:1 식별
- `practice_topics.member_id`, `places.npc_id`, `rag_documents.place_id`: 부모 선택

## 아직 정할 것

| 안건 | ERD에 미치는 영향 |
| --- | --- |
| #2 탈퇴 후 데이터 | 재가입 불가로 결정 (email UQ 유지). 남은 데이터 처리는 미정 |
| #3 소셜 로그인 | 넣으면 password를 NULL 허용으로, provider·provider_id 사용 |
| #7 기본 콘텐츠 저장 위치 | places.default_content / 서버 resources 파일 / 별도 테이블 (AI 서버는 양쪽 호환 구현 완료) |
| #10 AI 연습 콘텐츠 생성 범위 (확정) | 방안 D 확정: 4턴 초안은 AI 서버 인메모리 캐시(60분 TTL)에 보관하고 진행한 턴만 chat_turns에 저장 → learning_sessions 컬럼 추가 불필요 |
| #11 영상편지 영상 저장 | 저장하면 video_letter_attempts에 video_url 추가 (현재 NF1305 기준 미저장) |

날씨는 마을에 들어올 때 보호자가 설정한 동네로 API를 호출해 보여주기만 하고 저장하지 않는다.