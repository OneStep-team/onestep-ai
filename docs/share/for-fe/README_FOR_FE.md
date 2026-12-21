# FE 연동 가이드 (`for-fe`)

> 대상: 프론트엔드(Vue 3) + [mediapipe-client/](../../../mediapipe-client)  
> 데이터·상태 규약: [FE_DATA_CONTRACT.md](./FE_DATA_CONTRACT.md) · 원칙: **원본 영상 미전송(`NF1305`)** · **볼륨 `<= 50%`(`NF1307`)**

---

## 1. 설치 · 복사 (2단계)

```bash
# 1) FE 레포에 MediaPipe 의존성 설치
npm install @mediapipe/tasks-vision@^0.10.18

# 2) onestep-ai의 최신 mediapipe-client/src/* (6개 JS, feedbackAudioPlayer.js 포함) 를 FE의 src/ai/로 복사
```

---

## 2. 화면별 연동 요약

| 화면 코드 | 흐름 | FE 처리 핵심 | 연동 대상 (BE 경유) |
| :--- | :--- | :--- | :--- |
| **`SCR-SES-001`** | 짧은 대화 (`1~4턴`) | 정답 시 `recommendedTransitionDelayMs` 동안 칭찬 재생 후 `0ms` 전환 / 오답 2차+ 시 `highlightCorrectChoice=true` 강조 / `responseLatencyMs` 전송 | `draft`, `refine`, `next-turn` |
| **`SCR-SES-002`** | 영상편지 전환 예고 | **아동 수락/거절 전 화면 고정(자동 전환 금지)**. 대기 중 `preloadFaceLandmarker()` 호출 | `prepare`, `coaching-pack` |
| **`SCR-SES-003`** | 영상편지 (`continuous: true`) | 진입 즉시 인사 음성 재생 → `startHandsFreeSession()` 실행(피드백 중에도 카메라 유지) → `onAutoSpeechEnded`로 수치+`audioBlob`+`audioFilename` 전송 → **1차 답 비노출, 2차·`NO_RESPONSE` 모범 답안 표시** → BE 응답 **`finished`**로만 종료 판정 | `evaluate-audio` (or `evaluate`) |
| **`SCR-GRD-001`** | 보호자 리포트 | `status`: `GENERATING`(로딩) / `DONE`(`summary`·`home_mission`·`detail` 구조화 카드 + SQL 집계 차트) / `FAILED`([다시 생성] 버튼) | `reports/generate` |
| **`SCR-GRD-004`** | 보호자 주제 등록 | *(선택)* 긴 설명 입력 시 [AI 요약 채우기] → 5개 폼 채움 후 보호자 수정 허용 | `topics/summarize` |

---

## 3. `comm_level` 1~3 차등 타이밍 (`ChildLevelTimings`와 1:1 동일)

| `comm_level` | 대화 칭찬 전환 | VAD 침묵 종료 | 무응답(`NO_RESPONSE`) | 발화 전 표정 버퍼 | 최소 발화 인정 |
| :---: | :---: | :---: | :---: | :---: | :---: |
| **`1`** (단어·그림) | `6,000ms` | `4,500ms` | `15,000ms` | `2,000ms` | `200ms` |
| **`2`** (짧은 문장) | `4,500ms` | `3,500ms` | `12,000ms` | `2,000ms` | `200ms` |
| **`3`** (대화·설명) | `3,500ms` | `3,000ms` | `10,000ms` | `2,000ms` | `200ms` |

---

## 4. `SCR-SES-002` · `SCR-SES-003` 핵심 Vue 3 스니펫

```js
// SCR-SES-002 진입 시 모델 사전 로딩 (아동 수락 버튼 클릭 전까지 화면 유지)
import { preloadFaceLandmarker, useVideoLetterAi } from '@/ai/useVideoLetterAi';
onMounted(() => preloadFaceLandmarker());

// SCR-SES-003 진입 시
const ai = useVideoLetterAi();
await ai.playFeedbackAudio(prepareResp.greetingAudioBase64, prepareResp.audioMimeType, 0.45); // <= 0.5 강제

await ai.startHandsFreeSession({
  videoElement: videoRef.value,
  audioStream,
  commLevel: child.commLevel,  // 1 | 2 | 3
  targetEmotion: topic.npcEmotion,
  npcSide: 'LEFT',             // 화면 내 NPC 위치: LEFT | RIGHT | TOP | BOTTOM | CENTER
  continuous: true,            // 피드백 재생 중에도 카메라·MediaPipe 끊김 없이 유지
  coachingPack,                // GET /api/game/sessions/{sessionId}/coaching-pack (실시간 하단 피드백 음성 재생용)
  liveVoiceCoaching: true,     // 2초 유지 시 Typecast 클립 우선 재생, 없으면 ko-KR speechSynthesis 폴백
  onFrame: (m) => { /* m.detectedEmotion, m.confidence, m.eyeContactRatio, m.exceptionType */ },
  onVolume: (v) => { /* 0~1 마이크 음량 게이지 */ },
  onAutoSpeechEnded: async ({ metrics, audioBlob, audioFilename }) => {
    // metrics + audioBlob을 FormData('metadata', 'audio', audioFilename || 'speech.webm')로 BE 전달 (원본 영상 전송 금지)
    if (res.feedbackAudios?.length) {
      await ai.playFeedbackAudioSequence(res.feedbackAudios, 0.45); // 재생 중 VAD 자동 일시정지
    } else if (res.npcReaction) {
      await ai.speakFeedback(res.npcReaction, { volume: 0.45 });
    }
    if (res.showModelAnswer) {
      // 2차 실패 또는 NO_RESPONSE 시: res.modelAnswerExpressionGuide, res.modelAnswerSpeech 노출
    }
    // attemptNo는 무응답/미인식 포함 전체 순번이므로 finished 플래그로만 종료 판정
    return { finished: Boolean(res.finished) };
  },
  onNoResponse: (metrics) => { /* exceptionType='NO_RESPONSE' 호출 → 격려 + 모범 답안 표시 */ }
});
// 종료/이탈 시 정리: await ai.stopCall();
// 수동 버튼 병행 필요 시: await ai.submitNow();
```

---

## 5. FE 팀원과 맞춰봐야 할 6가지 협의 체크리스트

1. [ ] **3D NPC 에셋 키 & 화면 배치**: `npcs.model_key` 임시값(`npc_minsu`, `npc_jiyu`) ↔ FE 모델명 일치, `SCR-SES-003`에서 **NPC 위치 `npcSide`**(`LEFT`/`RIGHT`/`TOP`/`BOTTOM`/`CENTER`) 확정 *(눈맞춤 계산 기준)*
2. [ ] **`mediapipe-client/` 이식 환경**: Vue 3 JS/TS 여부, `src/ai/` 복사 경로, `@mediapipe/tasks-vision@^0.10.18` 설치, 카메라 권한(`SCR-CMN-002`)·`MediaStream` 생성 주체 확인
3. [ ] **짧은 대화(`SCR-SES-001`) UX**: 선택지 그림을 **유니코드 이모지(`😄`)** 그대로 쓸지 아이콘 매핑할지, 칭찬 지연(`6.0s/4.5s/3.5s`), 2차 오답 `highlightCorrectChoice=true` 강조, `responseLatencyMs` 측정 전송 여부 확인
4. [ ] **영상편지(`SCR-SES-002`·`003`) UX**: `SCR-SES-002` 수동 대기 유지, 핸즈프리 VAD(`submitNow()` 병행 여부), 볼륨 **`<= 50%`**(`NF1307`), 1차 실패 답 비노출 / `showModelAnswer === true`일 때만 모범 답안 UI 노출 확인
5. [ ] **직접 입력 UI 유무(`F1330`)**: 짧은 대화에 선택지 외 직접 텍스트/음성 입력이 있는지 확인
6. [ ] **병합 후 현장 검수 2건**: ① `NF1304`(실웹캠 5감정 × 20장 정확도 `>= 70%`), ② `NF1305`(Chrome DevTools Network 원본 영상 미전송 캡처)
