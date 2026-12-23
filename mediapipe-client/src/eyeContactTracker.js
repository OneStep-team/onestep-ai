import { EXCEPTION_TYPES, EXPRESSION_CUES } from './types.js';
import {
  classifyBlendshapes,
  createTemporalSmoother,
  extractExpressionCue
} from './emotionClassifier.js';

/**
 * MediaPipe 478 랜드마크에서 홍채 위치 비율로 NPC 방향 응시 여부를 판정한다.
 */
export function isLookingAtNpc(landmarks, npcSide = 'CENTER', mirrorX = true) {
  if (!Array.isArray(landmarks) || landmarks.length === 0) {
    return false;
  }

  const normalizedSide = (npcSide || 'CENTER').toUpperCase();
  const hasIris = landmarks.length >= 474 && landmarks[468] && landmarks[473];
  if (!hasIris) {
    const nose = landmarks[1];
    const leftCheek = landmarks[234];
    const rightCheek = landmarks[454];
    if (!nose || !leftCheek || !rightCheek) {
      return true;
    }
    const width = Math.abs(rightCheek.x - leftCheek.x) || 0.001;
    const ratio = (nose.x - leftCheek.x) / width;
    return ratio >= 0.30 && ratio <= 0.70;
  }

  const rightEyeMinX = Math.min(landmarks[33].x, landmarks[133].x);
  const rightEyeMaxX = Math.max(landmarks[33].x, landmarks[133].x);
  const leftEyeMinX = Math.min(landmarks[362].x, landmarks[263].x);
  const leftEyeMaxX = Math.max(landmarks[362].x, landmarks[263].x);

  const rightRatioX = safeRatio(landmarks[468].x, rightEyeMinX, rightEyeMaxX);
  const leftRatioX = safeRatio(landmarks[473].x, leftEyeMinX, leftEyeMaxX);
  let gazeX = (rightRatioX + leftRatioX) / 2;
  if (mirrorX) {
    gazeX = 1 - gazeX;
  }

  const eyeCenterY = avg(landmarks[468].y, landmarks[473].y);
  const browY = landmarks[10] ? landmarks[10].y : eyeCenterY - 0.1;
  const mouthY = landmarks[13] ? landmarks[13].y : eyeCenterY + 0.1;
  const gazeY = safeRatio(eyeCenterY, browY, mouthY);

  switch (normalizedSide) {
    case 'LEFT':
      return gazeX <= 0.56;
    case 'RIGHT':
      return gazeX >= 0.44;
    case 'TOP':
      return gazeY <= 0.56;
    case 'BOTTOM':
      return gazeY >= 0.40;
    case 'CENTER':
    default:
      return gazeX >= 0.32 && gazeX <= 0.68;
  }
}

/**
 * 영상편지 1회 시도 동안의 프레임 누적기 (2.0초 말 시작 전 버퍼 + 피크 표정 인정).
 * 연속 유지가 아니라 발화(+직전 2.0초, 종료 후 대기 구간 제외) 안에서 목표 표정이
 * 총 0.35초(350ms) 또는 유효 프레임 25% 이상 + 최고 신뢰도 0.50 이상 잡히면 성공으로 인정한다.
 */
const EXPRESSION_PASS_CONFIDENCE = 0.50;
/** 마지막 말소리 뒤 이 시간까지는 입 모양이 말하는 중이라고 본다. */
const SPEAKING_MOUTH_MS = 400;
/** 슬픔·화남처럼 겹쳐 보이는 표정에서 목표 감정이 1위와 이만큼 이내면 목표 표정으로 인정한다. */
const NEAR_TIE_MARGIN = 0.05;
const MIN_TARGET_SCORE = 0.30;

function matchesTarget(smoothed, targetEmotion) {
  if (smoothed.detectedEmotion === targetEmotion) {
    return smoothed.confidence >= EXPRESSION_PASS_CONFIDENCE;
  }
  if (targetEmotion === 'NEUTRAL' || smoothed.detectedEmotion === 'NEUTRAL') {
    return false;
  }
  const target = smoothed.scores[targetEmotion] || 0;
  return target >= MIN_TARGET_SCORE && smoothed.scores[smoothed.detectedEmotion] - target <= NEAR_TIE_MARGIN;
}

export function createSessionTracker({
  targetEmotion = 'HAPPY',
  npcSide = 'LEFT',
  mirrorX = true,
  neutralBaseline = {},
  noFaceThresholdMs = 2000,
  noResponseThresholdMs = 10000,
  preSpeechBufferMs = 2000
} = {}) {
  const smoother = createTemporalSmoother(0.42);
  const frameHistory = [];

  let currentBaseline = neutralBaseline || {};
  let startTimeMs = null;
  let lastTimestampMs = null;
  let lastFaceSeenMs = null;
  let speechStartMs = null;
  let lastSpeechMs = null;
  let firstNoFaceMs = null;
  let hasAnySpeech = false;
  let activeElapsedMs = 0;
  let continuousNoFaceMs = 0;
  let maxNoFaceGapMs = 0;

  function recordSpeech(timestampMs = lastTimestampMs ?? Date.now()) {
    if (speechStartMs === null) {
      speechStartMs = timestampMs;
    }
    lastSpeechMs = Math.max(lastSpeechMs ?? timestampMs, timestampMs);
    hasAnySpeech = true;
  }

  return {
    pushFrame({
      timestampMs = Date.now(),
      faceDetected = false,
      blendshapes = null,
      landmarks = null,
      hasAudioActivity = false,
      isNpcSpeaking = false
    }) {
      if (startTimeMs === null) {
        startTimeMs = timestampMs;
      }
      const deltaMs = lastTimestampMs !== null ? Math.max(0, Math.min(500, timestampMs - lastTimestampMs)) : 80;
      lastTimestampMs = timestampMs;

      if (!isNpcSpeaking && !hasAnySpeech) {
        activeElapsedMs += deltaMs;
      }

      if (hasAudioActivity) {
        if (speechStartMs === null) {
          speechStartMs = timestampMs;
        }
        lastSpeechMs = timestampMs;
        hasAnySpeech = true;
      }

      if (!faceDetected) {
        if (isNpcSpeaking) {
          firstNoFaceMs = null;
          continuousNoFaceMs = 0;
          return {
            faceDetected: false,
            noFaceAlert: false
          };
        }
        if (firstNoFaceMs === null) {
          firstNoFaceMs = timestampMs;
        }
        continuousNoFaceMs = Math.max(0, timestampMs - firstNoFaceMs);
        maxNoFaceGapMs = Math.max(maxNoFaceGapMs, continuousNoFaceMs);
        frameHistory.push({
          timestampMs,
          deltaMs,
          faceDetected: false,
          npcSpeaking: false
        });
        return {
          faceDetected: false,
          noFaceAlert: continuousNoFaceMs >= noFaceThresholdMs
        };
      }

      firstNoFaceMs = null;
      continuousNoFaceMs = 0;
      lastFaceSeenMs = timestampMs;

      const rawResult = classifyBlendshapes(blendshapes, currentBaseline, {
        speaking: lastSpeechMs !== null && timestampMs - lastSpeechMs <= SPEAKING_MOUTH_MS
      });
      const smoothed = smoother.update(rawResult);
      const looking = isLookingAtNpc(landmarks, npcSide, mirrorX);
      const targetScore = smoothed.scores[targetEmotion] || 0;
      const isMatchedNow = matchesTarget(smoothed, targetEmotion);
      const cue = extractExpressionCue(targetEmotion, isMatchedNow ? targetEmotion : smoothed.detectedEmotion, blendshapes);

      frameHistory.push({
        timestampMs,
        deltaMs,
        faceDetected: true,
        npcSpeaking: Boolean(isNpcSpeaking),
        detectedEmotion: smoothed.detectedEmotion,
        confidence: smoothed.confidence,
        scores: smoothed.scores,
        targetConfidence: targetScore,
        isTargetMatched: isMatchedNow,
        isLookingAtNpc: looking,
        expressionCue: cue
      });

      return {
        faceDetected: true,
        detectedEmotion: smoothed.detectedEmotion,
        confidence: smoothed.confidence,
        emotionScores: smoothed.scores,
        isLookingAtNpc: looking,
        isExpressionOk: isMatchedNow,
        expressionCue: cue
      };
    },

    markSpeechStart: recordSpeech,

    markSpeechActive: recordSpeech,

    setNeutralBaseline(nextBaseline) {
      currentBaseline = nextBaseline || {};
    },

    summarize({ audioDetected = false } = {}) {
      if (audioDetected) {
        hasAnySpeech = true;
      }

      const childFrames = frameHistory.filter((f) => !f.npcSpeaking);
      const sourceHistory = childFrames.length > 0 ? childFrames : frameHistory;
      const windowStartMs = speechStartMs !== null ? (speechStartMs - preSpeechBufferMs) : -Infinity;
      const windowEndMs = lastSpeechMs !== null ? (lastSpeechMs + 500) : Infinity;
      const bounded = sourceHistory.filter((f) => f.timestampMs >= windowStartMs && f.timestampMs <= windowEndMs);
      const evaluated = bounded.length > 0
        ? bounded
        : sourceHistory.filter((f) => f.timestampMs >= windowStartMs);
      const frames = evaluated.length > 0 ? evaluated : sourceHistory;

      const totalFrames = frames.length;
      const faceList = frames.filter((f) => f.faceDetected);
      const faceFrames = faceList.length;

      const firstMs = totalFrames > 0 ? frames[0].timestampMs : 0;
      const lastMs = totalFrames > 0 ? frames[totalFrames - 1].timestampMs : 0;
      const durationMs = Math.max(1, lastMs - firstMs);
      const fps = totalFrames > 1 ? round2((totalFrames * 1000) / durationMs) : 0;

      if (faceFrames === 0 || (maxNoFaceGapMs >= noFaceThresholdMs && (faceFrames / Math.max(1, totalFrames)) < 0.35)) {
        return {
          targetEmotion,
          detectedEmotion: null,
          confidence: 0,
          peakConfidence: 0,
          targetMatchRatio: 0,
          targetMatchedDurationMs: 0,
          eyeContactRatio: 0,
          facePresenceRatio: round2((faceFrames / Math.max(1, totalFrames)) * 100),
          maxNoFaceGapMs: Math.round(maxNoFaceGapMs),
          emotionScores: {},
          isExpressionOk: false,
          expressionCue: EXPRESSION_CUES.FACE_NOT_VISIBLE,
          exceptionType: EXCEPTION_TYPES.NO_FACE,
          fps,
          faceFrames,
          totalFrames
        };
      }

      const emotionWeights = new Map();
      const scoreSums = { HAPPY: 0, SAD: 0, ANGRY: 0, SURPRISED: 0, NEUTRAL: 0 };
      const cueCounts = new Map();
      let eyeContactFrames = 0;
      let targetMatchedFrames = 0;
      let targetMatchedDurationMs = 0;
      let peakConfidence = 0;
      let confidenceSum = 0;
      let firstDetected = 'NEUTRAL';

      for (const f of faceList) {
        firstDetected = f.detectedEmotion;
        confidenceSum += f.confidence;
        emotionWeights.set(f.detectedEmotion, (emotionWeights.get(f.detectedEmotion) || 0) + f.confidence);
        if (f.scores) {
          for (const key of Object.keys(scoreSums)) {
            scoreSums[key] += f.scores[key] || 0;
          }
        }
        if (f.isLookingAtNpc) {
          eyeContactFrames++;
        }
        if (f.isTargetMatched) {
          targetMatchedFrames++;
          targetMatchedDurationMs += f.deltaMs;
          peakConfidence = Math.max(peakConfidence, f.confidence);
        } else if (f.expressionCue && f.expressionCue !== EXPRESSION_CUES.NONE) {
          cueCounts.set(f.expressionCue, (cueCounts.get(f.expressionCue) || 0) + 1);
        }
      }

      let majorityEmotion = firstDetected;
      let maxWeight = -1;
      for (const [emotion, weight] of emotionWeights.entries()) {
        if (weight > maxWeight) {
          maxWeight = weight;
          majorityEmotion = emotion;
        }
      }

      const avgConfidence = round3(confidenceSum / faceFrames);
      const targetMatchRatio = round2((targetMatchedFrames / faceFrames) * 100);
      const eyeContactRatio = round2((eyeContactFrames / faceFrames) * 100);
      const facePresenceRatio = round2((faceFrames / Math.max(1, totalFrames)) * 100);
      const emotionScores = {
        HAPPY: round3(scoreSums.HAPPY / faceFrames),
        SAD: round3(scoreSums.SAD / faceFrames),
        ANGRY: round3(scoreSums.ANGRY / faceFrames),
        SURPRISED: round3(scoreSums.SURPRISED / faceFrames),
        NEUTRAL: round3(scoreSums.NEUTRAL / faceFrames)
      };

      // 실시간 화면(pushFrame)과 동일한 신뢰도 기준(>= 0.50) 적용 + 발화 종료 후 대기 구간 제외
      const isExpressionOk =
        (targetMatchedDurationMs >= 350 || targetMatchRatio >= 25) &&
        Math.max(peakConfidence, majorityEmotion === targetEmotion ? avgConfidence : 0) >= EXPRESSION_PASS_CONFIDENCE;

      const resolvedEmotion = isExpressionOk ? targetEmotion : majorityEmotion;
      let bestCue = EXPRESSION_CUES.NONE;
      if (!isExpressionOk) {
        let bestCueCount = -1;
        for (const [cue, cnt] of cueCounts.entries()) {
          if (cnt > bestCueCount) {
            bestCueCount = cnt;
            bestCue = cue;
          }
        }
        if (bestCue === EXPRESSION_CUES.NONE) {
          bestCue = extractExpressionCue(targetEmotion, resolvedEmotion, {});
        }
      }

      const exceptionType = (!hasAnySpeech && activeElapsedMs >= noResponseThresholdMs)
        ? EXCEPTION_TYPES.NO_RESPONSE
        : null;

      return {
        targetEmotion,
        detectedEmotion: resolvedEmotion,
        confidence: avgConfidence,
        peakConfidence: round3(Math.max(peakConfidence, avgConfidence)),
        targetMatchRatio,
        targetMatchedDurationMs: Math.round(targetMatchedDurationMs),
        eyeContactRatio,
        facePresenceRatio,
        maxNoFaceGapMs: Math.round(maxNoFaceGapMs),
        emotionScores,
        isExpressionOk,
        expressionCue: bestCue,
        exceptionType,
        fps,
        faceFrames,
        totalFrames,
        lastFaceSeenMs
      };
    },

    reset() {
      smoother.reset();
      frameHistory.length = 0;
      startTimeMs = null;
      lastTimestampMs = null;
      lastFaceSeenMs = null;
      speechStartMs = null;
      lastSpeechMs = null;
      firstNoFaceMs = null;
      hasAnySpeech = false;
      activeElapsedMs = 0;
      continuousNoFaceMs = 0;
      maxNoFaceGapMs = 0;
    }
  };
}

function safeRatio(value, min, max) {
  const span = max - min;
  if (Math.abs(span) < 1e-5) {
    return 0.5;
  }
  return Math.max(0, Math.min(1, (value - min) / span));
}

function avg(a, b) {
  return (a + b) / 2;
}

function round2(v) {
  return Math.round(v * 100) / 100;
}

function round3(v) {
  return Math.round(v * 1000) / 1000;
}
