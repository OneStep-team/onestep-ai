import { EMOTIONS, EXPRESSION_CUES } from './types.js';

/**
 * MediaPipe faceBlendshapes 배열([{ categoryName, score }]) 또는 key-value 맵을
 * { [categoryName]: number } 객체로 정규화한다.
 */
export function normalizeBlendshapes(input) {
  if (!input) {
    return {};
  }
  if (Array.isArray(input)) {
    const map = {};
    for (const item of input) {
      if (item && item.categoryName) {
        map[item.categoryName] = clamp01(item.score ?? 0);
      }
    }
    return map;
  }
  if (typeof input === 'object') {
    const map = {};
    for (const [k, v] of Object.entries(input)) {
      if (typeof v === 'number' && !Number.isNaN(v)) {
        map[k] = clamp01(v);
      }
    }
    return map;
  }
  return {};
}

/**
 * 아동별 평상시(정면 중립) 표정 오프셋을 평균내어 기준선(baseline)을 만든다.
 * @param {Array<Object|Array>} samples
 */
export function calibrateNeutralBaseline(samples = []) {
  if (!Array.isArray(samples) || samples.length === 0) {
    return {};
  }
  const sums = {};
  let validCount = 0;
  for (const sample of samples) {
    const map = normalizeBlendshapes(sample);
    const keys = Object.keys(map);
    if (keys.length === 0) {
      continue;
    }
    validCount++;
    for (const k of keys) {
      sums[k] = (sums[k] || 0) + map[k];
    }
  }
  if (validCount === 0) {
    return {};
  }
  const baseline = {};
  for (const [k, total] of Object.entries(sums)) {
    // 과도한 보정 방지를 위해 최대 0.35까지 중립 오프셋으로 인정
    baseline[k] = Math.min(0.35, total / validCount);
  }
  return baseline;
}

/**
 * ARKit 52 blendshape 점수에서 5감정 점수와 최종 판정 감정·신뢰도를 계산한다.
 */
export function classifyBlendshapes(rawBlendshapes, neutralBaseline = {}) {
  const raw = normalizeBlendshapes(rawBlendshapes);
  const b = (name) => Math.max(0, (raw[name] || 0) - (neutralBaseline[name] || 0) * 0.6);

  const smile = avg(b('mouthSmileLeft'), b('mouthSmileRight'));
  const cheekSquint = avg(b('cheekSquintLeft'), b('cheekSquintRight'));

  const browInnerUp = b('browInnerUp');
  const mouthFrown = avg(b('mouthFrownLeft'), b('mouthFrownRight'));

  const browDown = avg(b('browDownLeft'), b('browDownRight'));
  const mouthPress = avg(b('mouthPressLeft'), b('mouthPressRight'));
  const noseSneer = avg(b('noseSneerLeft'), b('noseSneerRight'));

  const jawOpen = b('jawOpen');
  const eyeWide = avg(b('eyeWideLeft'), b('eyeWideRight'));
  const browOuterUp = avg(b('browOuterUpLeft'), b('browOuterUpRight'));

  const happyScore = clamp01(smile * 0.72 + cheekSquint * 0.28);
  const sadScore = clamp01(mouthFrown * 0.60 + browInnerUp * 0.40 - smile * 0.25);
  const angryScore = clamp01(browDown * 0.55 + mouthPress * 0.25 + noseSneer * 0.20 - smile * 0.25);
  const surprisedScore = clamp01(jawOpen * 0.45 + eyeWide * 0.35 + avg(browInnerUp, browOuterUp) * 0.20);

  const peakActive = Math.max(happyScore, sadScore, angryScore, surprisedScore);
  const neutralScore = clamp01(0.75 - peakActive * 1.15);

  const scores = {
    HAPPY: round3(happyScore),
    SAD: round3(sadScore),
    ANGRY: round3(angryScore),
    SURPRISED: round3(surprisedScore),
    NEUTRAL: round3(neutralScore)
  };

  let detectedEmotion = 'NEUTRAL';
  let bestScore = scores.NEUTRAL;
  for (const emotion of EMOTIONS) {
    if (scores[emotion] > bestScore) {
      bestScore = scores[emotion];
      detectedEmotion = emotion;
    }
  }

  // active 감정이 임계치(0.28) 미만이면 NEUTRAL로 보정
  if (detectedEmotion !== 'NEUTRAL' && bestScore < 0.28) {
    detectedEmotion = 'NEUTRAL';
    bestScore = Math.max(0.55, neutralScore);
  }

  return {
    detectedEmotion,
    confidence: round3(Math.min(0.99, Math.max(0.35, bestScore))),
    scores
  };
}

/**
 * 목표 감정과 불일치할 때 아동에게 안내할 부위별 표정 보정 단서(expressionCue)를 추출한다.
 */
export function extractExpressionCue(targetEmotion, detectedEmotion, rawBlendshapes) {
  if (!targetEmotion || targetEmotion === detectedEmotion) {
    return EXPRESSION_CUES.NONE;
  }
  const map = normalizeBlendshapes(rawBlendshapes);
  switch (targetEmotion) {
    case 'HAPPY':
      return (avg(map.mouthSmileLeft || 0, map.mouthSmileRight || 0) < 0.32)
        ? EXPRESSION_CUES.RAISE_MOUTH_CORNERS
        : EXPRESSION_CUES.RELAX_FACE;
    case 'SAD':
      return EXPRESSION_CUES.SOFTEN_BROWS_AND_MOUTH;
    case 'ANGRY':
      return EXPRESSION_CUES.FURROW_BROWS;
    case 'SURPRISED':
      return EXPRESSION_CUES.OPEN_EYES_AND_MOUTH;
    case 'NEUTRAL':
    default:
      return EXPRESSION_CUES.RELAX_FACE;
  }
}

/**
 * 프레임 간 표정 튐(jitter)을 줄이는 지수 이동 평균(EMA) 스무더.
 */
export function createTemporalSmoother(alpha = 0.35) {
  let smoothedScores = null;
  const clampedAlpha = clamp01(alpha) || 0.35;

  return {
    update(classification) {
      if (!classification || !classification.scores) {
        return classification;
      }
      if (!smoothedScores) {
        smoothedScores = { ...classification.scores };
      } else {
        for (const emotion of EMOTIONS) {
          const prev = smoothedScores[emotion] || 0;
          const curr = classification.scores[emotion] || 0;
          smoothedScores[emotion] = round3(prev * (1 - clampedAlpha) + curr * clampedAlpha);
        }
      }

      let detectedEmotion = 'NEUTRAL';
      let bestScore = smoothedScores.NEUTRAL;
      for (const emotion of EMOTIONS) {
        if (smoothedScores[emotion] > bestScore) {
          bestScore = smoothedScores[emotion];
          detectedEmotion = emotion;
        }
      }
      return {
        detectedEmotion,
        confidence: round3(Math.min(0.99, Math.max(0.35, bestScore))),
        scores: { ...smoothedScores }
      };
    },
    reset() {
      smoothedScores = null;
    }
  };
}

function avg(a, b) {
  return (a + b) / 2;
}

function clamp01(v) {
  return Math.max(0, Math.min(1, v));
}

function round3(v) {
  return Math.round(v * 1000) / 1000;
}
