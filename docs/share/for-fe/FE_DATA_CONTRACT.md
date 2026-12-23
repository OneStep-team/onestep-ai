# FE 데이터 · 상태 계약 요약 (`FE_DATA_CONTRACT`)

> 목적: FE가 BE 경유로 주고받는 AI 관련 핵심 필드·상태값·예외·시도별 UI 분기 규칙만 요약 ([README_FOR_FE.md](./README_FOR_FE.md) 참고)

---

## 1. 짧은 대화 (`SCR-SES-001`) 핵심 데이터

| 시점 | FE가 받는 핵심 필드 | UI 처리 규칙 |
| :--- | :--- | :--- |
| **대화 시작 (1턴)** | `firstTurn`(`turnNo`, `turnRole`, `npcLine`, `choices[]`), `recommendedTimings`, `isFallback` | `npcLine` 1문장 출력, 선택지 `text` + `emoji` 렌더 (`isCorrect`는 BE가 제거) |
| **오답 / `'잘 모르겠어'`** | `isBlocked`, `stabilizingMessage`, `npcReaction`, `highlightCorrectChoice` | `isBlocked=true`면 `stabilizingMessage`만 표시 / `highlightCorrectChoice=true`면 정답 테두리 강조 |
| **정답 선택** | `praiseReaction`, `nextTurn`, `recommendedTransitionDelayMs` | `recommendedTransitionDelayMs`(`3500/2500/2000ms`) 동안 칭찬 후 `nextTurn` 즉시 전환 |
| **4턴 (`CLOSING`)** | `choices[]` (`closingChoice`: `"VIDEO_LETTER"` \| `"QUIT"`) | `VIDEO_LETTER` → `SCR-SES-002` 이동 / `QUIT` → 세션 종료 |

---

## 2. 영상편지 (`SCR-SES-002` · `SCR-SES-003`) 전달 · 수신 계약

### FE → BE 전송 (`onAutoSpeechEnded` 결과 → `/evaluate-audio` `metadata` + `audio`, `audioFilename` 포함)
- `attemptNo`는 **무응답·얼굴 미인식을 포함한 전체 순번(`INT`, 3 초과 가능)**이며, 통화 종료 여부는 반드시 BE 응답의 **`finished` 플래그**로만 판정한다.
- 연속 영상통화(`continuous: true`) 기본 동작: 평가/피드백 재생 중에도 카메라와 MediaPipe를 유지하고, `coachingPack`으로 실시간 하단 음성 코칭을 제공한다.
```json
{
  "sessionId": 101,
  "attemptNo": 1,
  "isGuided": false,
  "commLevel": 2,
  "targetEmotion": "HAPPY",
  "detectedEmotion": "HAPPY",
  "confidence": 0.88,
  "peakConfidence": 0.91,
  "targetMatchRatio": 78.5,
  "eyeContactRatio": 82.0,
  "isExpressionOk": true,
  "expressionCue": "NONE",
  "exceptionType": null,
  "speechStartLatencyMs": 2100,
  "speechDurationMs": 3200,
  "targetMatchedDurationMs": 950,
  "facePresenceRatio": 99.0,
  "lowVolumeDetected": false,
  "emotionScores": { "HAPPY": 0.88, "NEUTRAL": 0.12 }
}
```
- **원본 영상 프레임 절대 미전송 (`NF1305`)** — 위 수치 JSON과 마이크 녹음 `audioBlob`만 전송.

### BE → FE 판정 응답별 UI 분기

| 케이스 | 핵심 응답 필드 | FE 화면 · 음성 처리 |
| :--- | :--- | :--- |
| **성공** | `isSuccess=true`, `playEndingAnimation=true`, `feedbackAudios[]` | `feedbackAudios` 볼륨 `<=50%` 재생 후 종료 애니메이션 재생 |
| **1차 실패** (`attemptNo=1`) | `isSuccess=false`, `showModelAnswer=false`, `feedbackAudios[]`(`SPEECH_RETRY_NUDGE` 등) | **모범 답안 미노출**, 음성 코칭 재생 후 2차 재시도 |
| **2차 실패** (`attemptNo=2`) | `isSuccess=false`, **`showModelAnswer=true`**, `modelAnswerExpressionGuide`, `modelAnswerSpeech` | 음성(`SCENARIO_SPEECH_HINT`) 재생 + 모범 답안 표시 → **3차(`isGuided=true`)** 유도 |
| **얼굴 미인식 (`NO_FACE`)** | `exceptionType="NO_FACE"`, `showModelAnswer=false`, `npcReaction`, `expressionCoachingText` | 화면 가운데 안내 문구 표시 후 재측정 |
| **무응답 (`NO_RESPONSE`)** | `exceptionType="NO_RESPONSE"`, **`showModelAnswer=true`**, `npcReaction`, `modelAnswerExpressionGuide`, `modelAnswerSpeech` | 격려 문구 + 모범 표정/발화 가이드 표시 *(오답 횟수 미산입)* |
| **위험 발화 차단 (`F1330`)** | `isBlocked=true`, `stabilizingMessage` | 즉시 대화/촬영 중단, `stabilizingMessage`만 표시 |

---

## 3. 공통 상태 · Enum 값 (FE/BE 일치용)

| 구분 | 허용 값 |
| :--- | :--- |
| **5감정** (`EmotionType`) | `HAPPY`, `SAD`, `ANGRY`, `SURPRISED`, `NEUTRAL` |
| **표정 단서** (`ExpressionCue`) | `NONE`, `RAISE_MOUTH_CORNERS`, `SOFTEN_BROWS_AND_MOUTH`, `FURROW_BROWS`, `OPEN_EYES_AND_MOUTH`, `RELAX_FACE`, `FACE_NOT_VISIBLE` |
| **실패 원인** (`VideoLetterFailureReason`) | `NONE`, `EXPRESSION_MISMATCH`, `SPEECH_MISMATCH`, `BOTH_MISMATCH`, `NO_FACE`, `NO_RESPONSE`, `SAFETY_BLOCKED` |
| **세션 · 리포트 상태** | `CHAT` \| `READY` \| `CALL` \| `DONE` / `GENERATING` \| `DONE` \| `FAILED` |
