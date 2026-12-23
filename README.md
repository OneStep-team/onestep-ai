# 한걸음 (OneStep) AI (`onestep-ai`)

발달·경계선 지능 아동 사회성 훈련 서비스 **한걸음**의 독립 AI 서버(`:8081`, DB 없는 옵션 A)와 브라우저 Edge AI(`mediapipe-client/`) 저장소입니다.

```mermaid
flowchart LR
  FE["FE (Vue 3) + mediapipe-client\n표정·눈맞춤·VAD (영상 미전송)"] -->|수치 + WebM| BE["BE (:8080)\nMySQL 전담"]
  BE -->|"/api/ai/** (HTTP)"| AI["AI (:8081)\ncom.onestep.ai"]
  AI -->|LangChain4j / RestClient| GMS["SSAFY GMS (OpenAI 호환)\ngpt-4.1 · gpt-6-luna · whisper-1"]
  AI -->|RestClient (미설정·실패 시 텍스트만)| TC["Typecast ssfm-v30 (TTS)"]
```

## 빠른 실행 및 검증
```bash
# 1. 환경변수 설정 (GMS_API_KEY 필수. 키 없이 개발할 때만 AI_MOCK_ENABLED=true)
cp .env.example .env

# 2. AI 서버 기동 (http://localhost:8081)
./gradlew bootRun

# 3. 전체 자동 테스트 (Java 127/127 PASS, 라이브 5 skipped + Node 19/19 PASS)
./gradlew test --no-daemon --rerun-tasks
cd mediapipe-client && node --test tests/videoLetterAi.test.js
```

## 팀원 공유 문서 바로가기

| 폴더 / 문서 | 대상 | 내용 요약 |
| :--- | :---: | :--- |
| [for-be/](docs/share/for-be/) ([README_FOR_BE.md](docs/share/for-be/README_FOR_BE.md)) | **BE** | **BE 전용 전달 폴더** — 연동 흐름·협의 체크리스트 7건 · [AI_API_SPEC.md](docs/share/for-be/AI_API_SPEC.md) · [seed_ai_data.sql](docs/share/for-be/seed_ai_data.sql) |
| [for-fe/](docs/share/for-fe/) ([README_FOR_FE.md](docs/share/for-fe/README_FOR_FE.md)) | **FE** | **FE 전용 전달 폴더**(+ [mediapipe-client/](mediapipe-client/)) — 화면별 연동·협의 체크리스트 6건 · [FE_DATA_CONTRACT.md](docs/share/for-fe/FE_DATA_CONTRACT.md) |
| [TEAM_AI_BRIEFING.md](docs/share/TEAM_AI_BRIEFING.md) | **전체** | 전체 AI 흐름 요약·모델 6종 선정 근거·3자 공통 확인 4건 |

> 상세 설계 근거·벤치마크·원시 로그는 [AI_FUNCTIONAL_SPEC.md](docs/ai/AI_FUNCTIONAL_SPEC.md), [learning-content-spec.md](docs/ai/learning-content-spec.md), [AI_DEV_SPEC_LOG.md](docs/ai/AI_DEV_SPEC_LOG.md) 참조.
