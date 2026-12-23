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
 * 얼굴 생김새 때문에 가만히 있어도 높게 나오는 부위(낮은 눈썹, 가는 눈, 처진 입꼬리 등).
 * 표정이 아니라 그 사람의 평소 얼굴이므로 거의 다 빼 준다.
 */
const FACE_SHAPE_CHANNELS = new Set([
  'browDownLeft', 'browDownRight', 'browInnerUp', 'browOuterUpLeft', 'browOuterUpRight',
  'eyeSquintLeft', 'eyeSquintRight', 'mouthFrownLeft', 'mouthFrownRight',
  'mouthPressLeft', 'mouthPressRight', 'mouthShrugLower', 'mouthShrugUpper', 'mouthPucker'
]);

/**
 * 평소 얼굴에서 얼마나 더 움직였는지를 0~1로 돌려준다. 뺀 만큼 남은 폭으로 나눠
 * 평소 값이 높은 사람도 같은 크기의 표정을 지으면 비슷한 점수가 나오게 한다.
 */
function movementFromRest(raw, neutralBaseline, name) {
  const offset = (neutralBaseline[name] || 0) * (FACE_SHAPE_CHANNELS.has(name) ? 0.90 : 0.55);
  return clamp01(((raw[name] || 0) - offset) / (1 - offset));
}

/**
 * 아동별 평상시(정면 중립) 표정 오프셋을 모아 기준선(baseline)을 만든다.
 * @param {Array<Object|Array>} samples
 */
export function calibrateNeutralBaseline(samples = []) {
  if (!Array.isArray(samples) || samples.length === 0) {
    return {};
  }
  const values = {};
  let validCount = 0;
  for (const sample of samples) {
    const map = normalizeBlendshapes(sample);
    const keys = Object.keys(map);
    if (keys.length === 0) {
      continue;
    }
    validCount++;
    for (const k of keys) {
      (values[k] ||= []).push(map[k]);
    }
  }
  if (validCount === 0) {
    return {};
  }
  const baseline = {};
  for (const [k, list] of Object.entries(values)) {
    // 중간에 잠깐 웃거나 찡그려도 평소 얼굴이 흔들리지 않도록 낮은 쪽(하위 30%) 값을 쓴다.
    list.sort((x, y) => x - y);
    const resting = list[Math.floor((list.length - 1) * 0.3)];
    // 표정을 지은 채 시작했을 때 표정까지 빼 버리지 않도록 상한을 둔다.
    baseline[k] = Math.min(FACE_SHAPE_CHANNELS.has(k) ? 0.40 : 0.25, resting);
  }
  return baseline;
}

/**
 * 자동 중립 보정 시 의도적 표정(웃음/찡그림/입 벌림)이 섞이지 않도록 평상시 프레임인지 판별한다.
 * 눈썹·입꼬리는 생김새만으로도 높게 나오는 사람이 있어 기준을 넉넉하게 둔다.
 */
export function isRestingNeutralFrame(rawBlendshapes) {
  const raw = normalizeBlendshapes(rawBlendshapes);
  const smile = avg(raw.mouthSmileLeft || 0, raw.mouthSmileRight || 0);
  const browDown = avg(raw.browDownLeft || 0, raw.browDownRight || 0);
  const browOuterUp = avg(raw.browOuterUpLeft || 0, raw.browOuterUpRight || 0);
  const eyeWide = avg(raw.eyeWideLeft || 0, raw.eyeWideRight || 0);
  const mouthFrown = avg(raw.mouthFrownLeft || 0, raw.mouthFrownRight || 0);
  const browInnerUp = raw.browInnerUp || 0;
  const jawOpen = raw.jawOpen || 0;
  return (
    smile < 0.32 &&
    browDown < 0.55 &&
    browOuterUp < 0.32 &&
    eyeWide < 0.32 &&
    jawOpen < 0.32 &&
    mouthFrown < 0.42 &&
    browInnerUp < 0.42
  );
}

/**
 * 1위/2위 감정 점수 차이(마진)를 반영해 캘리브레이션된 0~1 신뢰도를 계산한다.
 */
export function computeCalibratedConfidence(detectedEmotion, scores = {}) {
  const winner = scores[detectedEmotion] || 0;
  let second = 0;
  for (const emotion of EMOTIONS) {
    if (emotion !== detectedEmotion) {
      second = Math.max(second, scores[emotion] || 0);
    }
  }
  const margin = Math.max(0, winner - second);
  if (detectedEmotion === 'NEUTRAL') {
    return round3(Math.min(0.96, Math.max(0.45, winner + 0.25)));
  }
  return round3(Math.min(0.99, Math.max(0.40, 0.42 + winner * 0.45 + margin * 0.25)));
}

/**
 * ARKit 52 blendshape 점수에서 5감정 점수와 최종 판정 감정·신뢰도를 계산한다.
 * 실제 웹캠 MediaPipe 출력 스케일 편차(HAPPY >> SAD/ANGRY/SURPRISED)를 감정별 게인으로 보정한다.
 * speaking=true면 말하느라 벌어진 입 때문에 슬픈 표정 점수가 깎이지 않게 한다.
 */
export function classifyBlendshapes(rawBlendshapes, neutralBaseline = {}, { speaking = false } = {}) {
  const raw = normalizeBlendshapes(rawBlendshapes);
  const b = (name) => movementFromRest(raw, neutralBaseline, name);

  const smile = avg(b('mouthSmileLeft'), b('mouthSmileRight'));
  const smileMax = Math.max(b('mouthSmileLeft'), b('mouthSmileRight'));
  const smileSignal = smile * 0.75 + smileMax * 0.25;
  const cheekSquint = avg(b('cheekSquintLeft'), b('cheekSquintRight'));

  const browInnerUp = b('browInnerUp');
  const browOuterUp = avg(b('browOuterUpLeft'), b('browOuterUpRight'));
  const browUpMax = Math.max(browInnerUp, browOuterUp);

  const mouthFrown = avg(b('mouthFrownLeft'), b('mouthFrownRight'));
  const mouthFrownMax = Math.max(b('mouthFrownLeft'), b('mouthFrownRight'));
  const mouthFrownSignal = mouthFrown * 0.70 + mouthFrownMax * 0.30;
  const mouthShrugLower = b('mouthShrugLower');
  const mouthShrugUpper = b('mouthShrugUpper');
  const mouthPucker = b('mouthPucker');

  const browDown = avg(b('browDownLeft'), b('browDownRight'));
  const browDownMax = Math.max(b('browDownLeft'), b('browDownRight'));
  const browDownSignal = browDown * 0.70 + browDownMax * 0.30;
  const mouthPress = avg(b('mouthPressLeft'), b('mouthPressRight'));
  const noseSneer = avg(b('noseSneerLeft'), b('noseSneerRight'));
  const eyeSquint = avg(b('eyeSquintLeft'), b('eyeSquintRight'));
  const jawForward = b('jawForward');

  const jawOpen = b('jawOpen');
  const mouthFunnel = b('mouthFunnel');
  const eyeWide = avg(b('eyeWideLeft'), b('eyeWideRight'));
  const eyeWideMax = Math.max(b('eyeWideLeft'), b('eyeWideRight'));
  const eyeWideSignal = eyeWide * 0.70 + eyeWideMax * 0.30;

  const happyScore = clamp01(
    (smileSignal * 0.80 + cheekSquint * 0.28 - browDownSignal * 0.22 - mouthFrownSignal * 0.25) * 1.15
  );

  const sadMouth = Math.max(
    mouthFrownSignal,
    mouthFrownSignal * 0.70 + mouthShrugLower * 0.55 + mouthPucker * 0.25
  );
  const sadCombo = sadMouth * 0.55 + browInnerUp * 0.50 + Math.max(sadMouth, browInnerUp) * 0.25;
  const sadScore = clamp01(
    (sadCombo - smileSignal * 0.35 - browDownSignal * 0.25 - jawOpen * (speaking ? 0.08 : 0.30)) * 1.45
  );

  const angryMouth = Math.max(mouthPress, mouthFrownSignal * 0.75, mouthShrugUpper * 0.65, jawForward * 0.50);
  const angryAux = angryMouth * 0.35 + eyeSquint * 0.25 + noseSneer * 0.25;
  const angryScore = clamp01(
    (browDownSignal * 0.78 + angryAux + Math.min(browDownSignal, angryAux) * 0.25 - smileSignal * 0.35 - browUpMax * 0.25) * 1.45
  );

  const mouthSurprise = Math.max(jawOpen, mouthFunnel * 0.90);
  const surpriseBrow = Math.max(browOuterUp, browInnerUp * 0.78);
  const upperSurprise = Math.max(surpriseBrow, eyeWideSignal) * 0.65 + avg(surpriseBrow, eyeWideSignal) * 0.35;
  const upperGate = clamp01(upperSurprise / 0.18);
  const wideMouthBonus = Math.max(0, mouthSurprise - 0.55) * 0.50;
  const oMouthBonus = (jawOpen >= 0.30 && mouthFunnel >= 0.22)
    ? Math.min(jawOpen, mouthFunnel) * 0.55
    : 0;
  const surprisedScore = clamp01(
    (upperSurprise * 0.72 + mouthSurprise * 0.48 * upperGate + wideMouthBonus + oMouthBonus - browDownSignal * 0.30 - smileSignal * 0.20 - mouthFrownSignal * 0.30) * 1.35
  );

  const peakActive = Math.max(happyScore, sadScore, angryScore, surprisedScore);
  const neutralScore = clamp01(0.62 - peakActive * 1.05);

  const scores = {
    HAPPY: round3(happyScore),
    SAD: round3(sadScore),
    ANGRY: round3(angryScore),
    SURPRISED: round3(surprisedScore),
    NEUTRAL: round3(neutralScore)
  };

  const { detectedEmotion, confidence } = resolveDetectedEmotion(scores);
  return {
    detectedEmotion,
    confidence,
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
export function createTemporalSmoother(alpha = 0.42) {
  let smoothedScores = null;
  const clampedAlpha = clamp01(alpha) || 0.42;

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

      const { detectedEmotion, confidence } = resolveDetectedEmotion(smoothedScores);
      return {
        detectedEmotion,
        confidence,
        scores: { ...smoothedScores }
      };
    },
    reset() {
      smoothedScores = null;
    }
  };
}

function resolveDetectedEmotion(scores) {
  let detectedEmotion = 'NEUTRAL';
  let bestScore = scores.NEUTRAL;
  for (const emotion of EMOTIONS) {
    if (scores[emotion] > bestScore) {
      bestScore = scores[emotion];
      detectedEmotion = emotion;
    }
  }
  // active 감정이 임계치(0.30) 미만이면 NEUTRAL로 보정
  if (detectedEmotion !== 'NEUTRAL' && bestScore < 0.30) {
    detectedEmotion = 'NEUTRAL';
  }
  return {
    detectedEmotion,
    confidence: computeCalibratedConfidence(detectedEmotion, scores)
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
