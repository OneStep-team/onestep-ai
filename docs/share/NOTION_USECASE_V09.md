## 액터

| 액터 | 설명 |
| --- | --- |
| 보호자 | 계정 주인. 보호자 프로필 + PIN으로 대시보드 진입 |
| 아동 | 아이 프로필을 고르면 바로 마을로 |
| 외부 시스템 | 생성형 AI API (SSAFY GMS), 날씨 API, 소셜 로그인 제공자 |

#### 표기 읽는 법

- 실선 화살표: 액터가 직접 실행
- include: 항상 함께 실행
- extend: 조건이 맞을 때만 실행
- 노란 상자: 아직 정하지 않은 것

## 1. 가입·로그인·프로필 선택

```mermaid
usecase-beta
direction LR
actor Guardian("보호자")
actor Child("아동")
actor Social("소셜 로그인 제공자")
systemBoundary sbAuth["한걸음 - 가입·로그인·프로필 선택"]
  SignUp("`회원가입
(아동 프로필·PIN 함께) F1305`")
  Login("`로그인·로그아웃
F1309`")
  SocialLogin("`소셜 로그인
F1340`")
  Pin("`보호자 프로필 선택
→ PIN 입력 F1331`")
  ChildIn("`아이 프로필 선택
→ 마을 입장 F1321`")
end
Guardian --> SignUp
Guardian --> Login
Guardian --> Pin
Child --> ChildIn
SocialLogin ..> : extend Login
SocialLogin -- Social
```

## 2. 마이페이지

```mermaid
usecase-beta
direction LR
actor Guardian("보호자")
systemBoundary sbMy["한걸음 - 마이페이지"]
  MyInfo("`회원 정보 조회
(보호자·아동 프로필) F1306`")
  EditInfo("`회원 정보 수정
(아동 프로필·PIN) F1307`")
  Withdraw("`회원 탈퇴
(아동 프로필 함께 비활성) F1308`")
end
Guardian --> MyInfo
Guardian --> EditInfo
Guardian --> Withdraw
```

## 3. 아동: 마을·짧은 대화

NPC를 누르면 짧은 대화(감정 읽기 → 상황 이해 → 반응 고르기 → 마무리 선택)가 시작된다.

```mermaid
usecase-beta
direction LR
actor Child("아동")
actor Weather("날씨 API")
actor AI("생성형 AI API")
systemBoundary sbTalk["한걸음 - 아동: 마을·짧은 대화"]
  Npc("`마을에서 NPC 선택
F1322`")
  WeatherUC("`오늘 날씨 반영
F1313`")
  Custom("`커스텀 연습 주제로
연습하기 F1323`")
  Chat("`짧은 대화 (1~3턴)
F1310`")
  Finish("`마무리 선택 (4턴)
F1341`")
  Safety("`위험 발화 차단
F1330`")
  Gen("`AI 연습 콘텐츠 생성
F1324`")
end
Child --> Npc
Child --> Custom
Npc ..> : include WeatherUC
Npc ..> : include Chat
Custom ..> : include Chat
Chat ..> : include Gen
Chat ..> : include Safety
Chat ..> : include Finish
WeatherUC -- Weather
Chat -- AI
Gen -- AI
Safety -- AI
note for Gen "확정 #10 방안 D - 4턴 초안 생성·캐싱 + 오답 시 비동기 리파인"
```

## 4. 아동: 영상편지

마무리 선택에서 [영상편지 보내기]를 고르면 시작한다. 화면 반은 NPC 얼굴, 반은 아동 얼굴.

```mermaid
usecase-beta
direction LR
actor Child("아동")
actor AI("생성형 AI API")
systemBoundary sbLetter["한걸음 - 아동: 영상편지"]
  Letter("`영상편지
(표정 + 말) F1325`")
  Emotion("`표정 인식
(5감정) F1327`")
  Eye("`눈맞춤 비율 측정
F1328`")
  Judge("`영상편지 판정과
NPC 반응 F1326`")
  Except("`예외 처리 (얼굴 미인식
·무응답) F1329`")
  Safety("`위험 발화 차단
F1330`")
end
Child --> Letter
Letter ..> : include Emotion
Letter ..> : include Eye
Letter ..> : include Judge
Letter ..> : include Safety
Except ..> : extend Letter
Letter -- AI
Judge -- AI
Safety -- AI
note for Judge "STT(whisper-1)·발화판정(규칙+gpt-4.1)·부위별 코칭 TTS · 1차 비노출, 2차·무응답 모범 답안"
```

## 5. 보호자 대시보드

```mermaid
usecase-beta
direction LR
actor Guardian("보호자")
actor AI("생성형 AI API")
systemBoundary sbGrd["한걸음 - 보호자 대시보드"]
  TAdd("`연습 주제 등록
(NPC 감정 포함) F1301`")
  TView("`연습 주제 목록·상세
조회 F1302`")
  TEdit("연습 주제 수정 F1303")
  TDel("연습 주제 삭제 F1304")
  Report("`AI 성장 리포트 확인
(가정 미션 포함) F1314`")
  Alert("위험 알림 확인 F1316")
end
Guardian --> TAdd
Guardian --> TView
Guardian --> TEdit
Guardian --> TDel
Guardian --> Report
Guardian --> Alert
TAdd -- AI
Report -- AI
note for TAdd "선택 - 긴 보호자 프롬프트 AI(gpt-6-luna) 자동 요약"
note for Alert "위험 발화 차단(F1330) 때 생성"
```

## 6. AI 기술은 어디에 쓰이나 (확정)

| 유즈케이스 | 쓰는 기술 | 하는 일 |
| --- | --- | --- |
| 짧은 대화 F1310 | LangChain4j `1.25.0` + `gpt-4.1` + `gpt-6-luna` + 경량 RAG | `generateTopic=true` 시 주제+4턴 대사·선택지를 1회 호출로 동시 생성·캐싱(60분 TTL, `gpt-4.1`, 직전 감정·목표기술 연속 제외) 후 1턴 즉시 반환. 오답·'잘 모르겠어' 시 0ms 힌트 + 백그라운드 다음 턴 리파인(`gpt-6-luna`). `comm_level`(1~3)별 문장 길이·전환 지연(6.0/4.5/3.5초) 적용 |
| 위험 발화 차단 F1330 | 2단계 가드레일 (정규화 규칙 + `gpt-6-luna`) | 모든 아동 입력(선택지·STT)을 AI 처리 전에 검사(Fail-Closed). 감지 시 안정화 문구로 응답하고 보호자 위험 알림(`SELF_HARM`·`VIOLENCE`·`ANXIETY`) 생성 |
| AI 연습 콘텐츠 생성 F1324 | LangChain4j `1.25.0` + 경량 RAG (방안 D) | 초안 생성 → 형식·수준 검증 → 1회 재생성 → 실패 시 `comm_level`별 기본 콘텐츠(`places.default_content`) 폴백 |
| 영상편지 녹음·STT·코칭 F1325·F1337(일부) | `whisper-1` (`temperature=0`, `verbose_json`) + `Typecast ssfm-v30` (폴백 `gpt-4o-mini-tts`) + 연속 핸즈프리 VAD | 원본 영상 미전송(`NF1305`). 인메모리 STT(무음·유튜브 환각·부분 프롬프트 에코 필터), 연속 영상통화(`continuous: true`), NPC/5감정 보이스 전역 8종·시나리오 캐싱 및 실시간 음성 코칭 제공 |
| 영상편지 판정·예외 처리 F1326·F1329 | Tier-1 규칙(0ms) + LangChain4j (`gpt-4.1`) | 표정(MediaPipe)+발화(STT) 결합 판정. 명확한 공감 발화는 0ms 규칙 처리, 애매한 발화만 `gpt-4.1` 판정. 1차 실패 시 답 비노출 힌트, 2차 실패·`comm_level`별 무응답(15·12·10초) 시 모범 답안 제시 |
| AI 성장 리포트 F1314 | SQL 집계 + LangChain4j (`gpt-4.1`) + 경량 RAG | 세션 종료 후 비동기(`@Async`) 생성. 정답률·감정/눈맞춤·잠복기 집계 + RAG를 결합해 한국 아동발달센터 SOAP 분석 문단과 가정 미션 2건 생성 |
| 표정 인식·눈맞춤 F1327·F1328 | `@mediapipe/tasks-vision` (브라우저 WASM) | LLM·영상 전송 없이 브라우저 로컬 처리. 5감정 게인 보정·안경 `SURPRISED` 보정 및 발화 직전 2.0초 피크-윈도우(`350ms`/`25%`/`0.50`, 침묵 꼬리 제외)로 5감정 신뢰도와 눈맞춤 비율 숫자만 서버로 전송 |
| 연습 주제 프롬프트 요약 F1301 (선택) | LangChain4j (`gpt-6-luna`) | 보호자가 자유롭게 입력한 긴 연습 주제 프롬프트를 `practice_topics` 5필드(제목·감정·상황·목표 기술·난이도)로 자동 구조화 요약 |

- **공통 서버·라이브러리**: Java 21 + Spring Boot `4.1.3` + **LangChain4j `1.25.0` GA** (독립 AI 서버 `:8081`, DB 미접근 Stateless 구조 — BE가 `/api/ai/**` 호출)
- **모델 라우팅 (SSAFY GMS + Typecast)**: 대화·발화판정·성장 리포트 `gpt-4.1` / 리파인·요약·안전보조 `gpt-6-luna` / STT `whisper-1` / 코칭 TTS `Typecast ssfm-v30` (미설정·장애 시 `gpt-4o-mini-tts` 자동 폴백)
- **RAG**: MVP는 벡터 DB 없이 `rag_documents` 테이블을 장소·목표 기술·공통 3단계 메타데이터 필터로 2~3건 선별 주입 (`0ms`)
- **LangGraph4j 미채택**: 4턴 대화·리포트 흐름이 확정형 파이프라인이므로 Java 직렬/비동기 제어로 지연과 복잡도를 최소화

## 7. 아직 정할 것

- ~~LLM 라이브러리(LangChain4j / Spring AI), LangGraph4j 사용 여부~~ → **확정**: LangChain4j `1.25.0` GA 채택, LangGraph4j 미채택
- ~~영상편지의 말을 글자로 바꾸는 방법(STT)~~ → **확정**: OpenAI `whisper-1` (인메모리 처리, 원본 미저장)
- ~~AI 연습 콘텐츠 생성 범위 (결정 #10)~~ → **확정**: 방안 D (4턴 초안 일괄 생성·캐싱 + 오답 시 비동기 리파인)
- **팀 최종 확인 대기**:
  - `F1325` 핸즈프리 VAD / `F1329` `comm_level`별 무응답(15·12·10초) / `F1337` 기본 5감정 부위별 코칭 선반영 (요구사항 v0.9 반영 완료, FE·BE 최종 합의)
  - 안건 `#7`(기본 콘텐츠 DB vs AI 파일 저장 위치 — 양쪽 호환), 안건 `#11`(영상 미저장 유지), 안건 `#12`(놀람·평온 기본 주제 문구)
