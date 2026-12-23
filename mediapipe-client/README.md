# OneStep MediaPipe Client (`@onestep/mediapipe-client`)

FE(Vue 3) 레포의 `src/ai/`로 그대로 복사·연동하는 브라우저 전용 표정·눈맞춤·핸즈프리 음성 감지(VAD) 모듈입니다.

## 핵심 설계 원칙
- **원본 영상 미전송 (`NF1305`)**: 카메라 프레임은 브라우저 메모리의 MediaPipe WASM(`FaceLandmarker`)에서만 처리되며, 서버로는 숫자 결과와 핸즈프리 구간 음성 오디오만 전달합니다.
- **감각 과부하 방지 (`NF1307`)**: `playFeedbackAudioSequence` / `playFeedbackAudio`는 볼륨을 항상 `0.5`(50%) 이하로 제한하고, `SCR-SES-002` 전환 예고 화면은 아동이 수락/거절 버튼을 누르기 전까지 자동 전환하지 않습니다.
- **아동 조작 최소화 핸즈프리 VAD + 피크-윈도우 판정**:
  - 아동이 매번 말하기 버튼을 누르지 않아도 발화 시작과 침묵 종료를 자동 감지합니다.
  - NPC 인사/피드백 음성이 재생되는 동안(`isNpcSpeaking=true`) VAD와 무응답 타이머를 자동 일시정지해 에코 오인을 차단합니다.
  - 말하면서 입이 움직여도 발화 직전 `2.0초` 버퍼와 발화 구간 내 피크(발화 종료 후 침묵 꼬리 제외, `peakConfidence >= 0.50` 및 `>= 25%` 또는 `>= 350ms`)가 잡히면 목표 표정으로 인정합니다.
  - 5감정 게인 보정·`isRestingNeutralFrame`·안경 친화 `SURPRISED` 보정(`oMouthBonus`), `feedbackAudioPlayer.js` 실시간 음성 코칭, audio-only `MediaStream` 분리를 지원합니다.
- **초당 10회 이상 측정 (`NF1304`)**: `SCR-SES-002` 전환 예고 카드에서 `preloadFaceLandmarker()`로 모델을 미리 불러와 영상편지 진입 지연을 제거합니다.

## 실제 사람 얼굴로 인식률 재기

```powershell
node tools/serve.mjs
```

이 폴더에서 실행하고 `http://127.0.0.1:5190/tools/measure.html`을 열면 5감정 × 4회(2회는 말하면서)를 재고 표로 보여 줍니다. 영상은 저장·전송하지 않고 부위별 숫자만 파일로 저장할 수 있습니다. 여러 명은 `node tools/score.mjs 파일1.json 파일2.json ...`로 합산합니다. 판정 코드를 바꿀 때 같은 파일로 전후를 비교하세요(`--src <이전 코드 폴더>`).

## `comm_level` 1~3 차등 타이밍 (Java `ChildLevelTimings`와 1:1 동일)
| `comm_level` | 대화 칭찬 전환 (`dialogueTransitionDelayMs`) | VAD 침묵 종료 (`vadSilenceEndMs`) | 무응답 판정 (`noResponseThresholdMs`) | 발화 전 표정 버퍼 (`preSpeechBufferMs`) | 최소 발화 (`minSpeechMs`) |
| :---: | :---: | :---: | :---: | :---: | :---: |
| `1` | `6,000ms` | `4,500ms` | `15,000ms` | `2,000ms` | `200ms` |
| `2` | `4,500ms` | `3,500ms` | `12,000ms` | `2,000ms` | `200ms` |
| `3` | `3,500ms` | `3,000ms` | `10,000ms` | `2,000ms` | `200ms` |

## Vue 3 연동 예시
1. **`SCR-SES-002` (전환 예고 화면 진입 시 — 수동 수락/거절 버튼 유지)**
   ```js
   import { preloadFaceLandmarker } from '@/ai/useVideoLetterAi';
   onMounted(() => preloadFaceLandmarker());
   // 동시에 BE → POST /api/ai/video-letter/sessions/{sessionId}/prepare & GET /coaching-pack 호출
   // 아동이 [영상편지 시작하기] 버튼을 누를 때까지 화면 고정
   ```
2. **`SCR-SES-003` (영상편지 50:50 분할 화면 — 끊김 없는 연속 영상통화 기본 `continuous: true`)**
   ```js
   const ai = useVideoLetterAi();

   // 진입 즉시 사전 합성된 NPC 인사 음성 재생 (재생 동안 VAD 자동 일시정지)
   await ai.playFeedbackAudio(prepareResp.greetingAudioBase64, prepareResp.audioMimeType, 0.45);

   // 핸즈프리 연속 측정 시작: 피드백 재생 중에도 카메라/FaceLandmarker/AudioContext가 끊기지 않음
   await ai.startHandsFreeSession({
     videoElement: videoRef.value,
     audioStream,
     commLevel: child.commLevel,
     targetEmotion: topic.npcEmotion,
     npcSide: 'LEFT',
     continuous: true,
     coachingPack, // GET /api/game/sessions/{sessionId}/coaching-pack 응답 (실시간 하단 피드백 음성 재생용)
     liveVoiceCoaching: true, // 표정/얼굴 이탈 2초 유지 시 Typecast 코칭 음성 자동 재생 (음성이 없으면 재생하지 않음, 브라우저 내장 음성 미사용)
     onTurnStateChange: (state) => {
       // 'CALIBRATING' | 'LISTENING' | 'SPEAKING' | 'EVALUATING' | 'FEEDBACK' | 'ENDED'
     },
     onFrame: (m) => { /* 실시간 표정/눈맞춤 배지 및 얼굴 이탈 안내 */ },
     onVolume: (v) => { /* 음량 게이지(0~1) 표시 */ },
     onAutoSpeechEnded: async ({ metrics, audioBlob, audioFilename }) => {
       // formData.append('audio', audioBlob, audioFilename || 'speech.webm')로 전송해야 Whisper 확장자 오류 방지
       // metrics에 peakConfidence, targetMatchRatio, targetMatchedDurationMs,
       // eyeContactRatio, facePresenceRatio, maxNoFaceGapMs, emotionScores,
       // speechStartLatencyMs, speechDurationMs, avgVoiceRms, lowVolumeDetected 포함
       // → BE POST /evaluate-audio 호출 후 feedbackAudios[] 50% 이하 순차 재생
       if (evalResult.feedbackAudios?.length) {
         await ai.playFeedbackAudioSequence(evalResult.feedbackAudios, 0.45);
       } else if (evalResult.npcReaction) {
         await ai.speakFeedback(evalResult.npcReaction, { volume: 0.45 });
       }
       // Spring의 attemptNo는 무응답·얼굴 미인식을 포함한 전체 순번이므로 attemptNo >= 3으로 판단하지 않고 evalResult.finished를 사용
       return { finished: Boolean(evalResult.finished) };
     },
     onNoResponse: async (metrics) => { /* NO_RESPONSE 안내 처리 (재생 중 에코 차단) */ }
   });

   // 아동이 종료 버튼을 누르거나 화면을 떠날 때(unmount)
   await ai.stopCall();
   ```

## 단위 테스트 실행 (Node 22, 22/22 PASS)
```bash
node --test tests/videoLetterAi.test.js
```
