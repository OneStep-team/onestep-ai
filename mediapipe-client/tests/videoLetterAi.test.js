import test from 'node:test';
import assert from 'node:assert/strict';
import {
  calibrateNeutralBaseline,
  classifyBlendshapes,
  createTemporalSmoother,
  extractExpressionCue
} from '../src/emotionClassifier.js';
import { createSessionTracker, isLookingAtNpc } from '../src/eyeContactTracker.js';
import { createVoiceActivityDetector, getLevelTimings } from '../src/voiceActivityDetector.js';
import { preloadFaceLandmarker, useVideoLetterAi } from '../src/useVideoLetterAi.js';
import { EXCEPTION_TYPES, EXPRESSION_CUES } from '../src/types.js';

function createMockLandmarks({ gazeX = 0.5, mirrorX = true } = {}) {
  const arr = new Array(478).fill(null);
  const rawRatio = mirrorX ? 1 - gazeX : gazeX;
  arr[10] = { x: 0.5, y: 0.3 };
  arr[13] = { x: 0.5, y: 0.7 };
  arr[33] = { x: 0.30, y: 0.5 };
  arr[133] = { x: 0.40, y: 0.5 };
  arr[468] = { x: 0.30 + 0.10 * rawRatio, y: 0.5 };
  arr[362] = { x: 0.60, y: 0.5 };
  arr[263] = { x: 0.70, y: 0.5 };
  arr[473] = { x: 0.60 + 0.10 * rawRatio, y: 0.5 };
  return arr;
}

test('5감정 Blendshape 분류 + 중립 캘리브레이션 + 스무딩이 정확하게 동작한다', () => {
  const baseline = calibrateNeutralBaseline([
    { mouthSmileLeft: 0.15, mouthSmileRight: 0.15 },
    { mouthSmileLeft: 0.15, mouthSmileRight: 0.15 }
  ]);

  const cases = [
    ['HAPPY', { mouthSmileLeft: 0.85, mouthSmileRight: 0.85, cheekSquintLeft: 0.65, cheekSquintRight: 0.65 }],
    ['SAD', { mouthFrownLeft: 0.78, mouthFrownRight: 0.76, browInnerUp: 0.72 }],
    ['ANGRY', { browDownLeft: 0.82, browDownRight: 0.82, mouthPressLeft: 0.65, mouthPressRight: 0.65, noseSneerLeft: 0.5 }],
    ['SURPRISED', { jawOpen: 0.85, eyeWideLeft: 0.80, eyeWideRight: 0.80, browInnerUp: 0.60, browOuterUpLeft: 0.60, browOuterUpRight: 0.60 }],
    ['NEUTRAL', { mouthSmileLeft: 0.12, mouthSmileRight: 0.12 }]
  ];

  for (const [expected, blendshapes] of cases) {
    const smoother = createTemporalSmoother(0.5);
    const classified = smoother.update(classifyBlendshapes(blendshapes, baseline));
    assert.equal(classified.detectedEmotion, expected);
    assert.ok(classified.confidence >= 0.45);
  }
});

test('목표 표정과 다르면 부위별 expressionCue를 추출한다', () => {
  const cue = extractExpressionCue('HAPPY', 'NEUTRAL', {
    mouthSmileLeft: 0.05,
    mouthSmileRight: 0.05
  });
  assert.equal(cue, EXPRESSION_CUES.RAISE_MOUTH_CORNERS);

  const okCue = extractExpressionCue('HAPPY', 'HAPPY', {
    mouthSmileLeft: 0.8,
    mouthSmileRight: 0.8
  });
  assert.equal(okCue, EXPRESSION_CUES.NONE);
});

test('NPC 배치 방향(LEFT/RIGHT) 기준 홍채 눈맞춤 비율(0~100%)을 계산한다', () => {
  const lookingLeftLandmarks = createMockLandmarks({ gazeX: 0.35, mirrorX: true });
  const lookingRightLandmarks = createMockLandmarks({ gazeX: 0.85, mirrorX: true });

  assert.equal(isLookingAtNpc(lookingLeftLandmarks, 'LEFT', true), true);
  assert.equal(isLookingAtNpc(lookingRightLandmarks, 'LEFT', true), false);

  const tracker = createSessionTracker({
    targetEmotion: 'HAPPY',
    npcSide: 'LEFT',
    mirrorX: true
  });

  for (let i = 0; i < 10; i++) {
    tracker.pushFrame({
      timestampMs: i * 80,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.8, mouthSmileRight: 0.8, cheekSquintLeft: 0.6, cheekSquintRight: 0.6 },
      landmarks: i < 7 ? lookingLeftLandmarks : lookingRightLandmarks,
      hasAudioActivity: i === 5
    });
  }

  const summary = tracker.summarize({ audioDetected: true });
  assert.equal(summary.isExpressionOk, true);
  assert.equal(summary.detectedEmotion, 'HAPPY');
  assert.equal(summary.eyeContactRatio, 70);
  assert.equal(summary.exceptionType, null);
  assert.ok(summary.fps >= 10);
});

test('발화 직전 2.0초 표정 버퍼 + 피크 인정(말하면서 입이 움직여도 웃은 표정 유지 인정)', () => {
  const tracker = createSessionTracker({
    targetEmotion: 'HAPPY',
    npcSide: 'LEFT',
    mirrorX: true,
    preSpeechBufferMs: 2000
  });
  const landmarks = createMockLandmarks({ gazeX: 0.35, mirrorX: true });

  // 발화 3초 전: 무표정 (버퍼 밖이라 제외되어야 함)
  tracker.pushFrame({
    timestampMs: 0,
    faceDetected: true,
    blendshapes: { mouthSmileLeft: 0.05, mouthSmileRight: 0.05 },
    landmarks
  });

  // 발화 0.6초~0.1초 전(2.0초 버퍼 안): 아이가 먼저 0.5초 동안 활짝 웃음
  for (let ms = 2400; ms <= 2900; ms += 100) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.85, mouthSmileRight: 0.85, cheekSquintLeft: 0.7, cheekSquintRight: 0.7 },
      landmarks
    });
  }

  // 발화 시작(3000ms): 말하느라 입이 벌어져(jawOpen) 웃음 점수가 잠시 내려가도 성공 인정
  tracker.markSpeechStart(3000);
  for (let ms = 3000; ms <= 3800; ms += 100) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { jawOpen: 0.65, mouthSmileLeft: 0.10, mouthSmileRight: 0.10 },
      landmarks
    });
  }

  const summary = tracker.summarize({ audioDetected: true });
  assert.equal(summary.isExpressionOk, true);
  assert.equal(summary.detectedEmotion, 'HAPPY');
  assert.ok(summary.peakConfidence >= 0.55);
  assert.ok(summary.targetMatchRatio >= 30);
  assert.ok(summary.targetMatchedDurationMs >= 400);
  assert.equal(summary.facePresenceRatio, 100);
  assert.ok(typeof summary.emotionScores.HAPPY === 'number');
});

test('comm_level 1~3 핸즈프리 VAD 침묵 종료(4.5s/3.5s/3.0s) 및 NPC 음성 중 일시정지를 검증한다', () => {
  assert.equal(getLevelTimings(1).vadSilenceEndMs, 4500);
  assert.equal(getLevelTimings(2).vadSilenceEndMs, 3500);
  assert.equal(getLevelTimings(3).vadSilenceEndMs, 3000);
  assert.equal(getLevelTimings(1).noResponseThresholdMs, 15000);
  assert.equal(getLevelTimings(2).noResponseThresholdMs, 12000);
  assert.equal(getLevelTimings(3).noResponseThresholdMs, 10000);

  const vadL1 = createVoiceActivityDetector({ commLevel: 1, ambientCalibrationMs: 300 });
  // 주변 소음 보정 (0~300ms)
  vadL1.pushSample({ timestampMs: 0, rms: 0.005 });
  vadL1.pushSample({ timestampMs: 350, rms: 0.005 });

  // NPC가 말하는 중에는 20초가 지나도 NO_RESPONSE가 뜨지 않음
  const npcPaused = vadL1.pushSample({ timestampMs: 20000, rms: 0.12, isNpcSpeaking: true });
  assert.equal(npcPaused.state, 'PAUSED_NPC_SPEAKING');
  assert.equal(npcPaused.event, null);

  // 아동 말소리 250ms 이상 -> SPEECH_STARTED
  vadL1.pushSample({ timestampMs: 20100, rms: 0.10 });
  const started = vadL1.pushSample({ timestampMs: 20300, rms: 0.10 });
  assert.equal(started.event, 'SPEECH_STARTED');

  // 중간 단어 찾기 멈춤 3.0초 -> 아직 자르지 않고 기다림!
  const midPause = vadL1.pushSample({ timestampMs: 23300, rms: 0.005 });
  assert.equal(midPause.state, 'SPEAKING');
  assert.equal(midPause.event, null);

  // 다시 말한 뒤 4.5초 침묵 -> SPEECH_ENDED
  vadL1.pushSample({ timestampMs: 23500, rms: 0.11 });
  vadL1.pushSample({ timestampMs: 26000, rms: 0.004 });
  const ended = vadL1.pushSample({ timestampMs: 28100, rms: 0.004 });
  assert.equal(ended.event, 'SPEECH_ENDED');

  const vadMetrics = vadL1.getMetrics();
  assert.ok(vadMetrics.speechStartLatencyMs >= 200);
  assert.ok(vadMetrics.speechDurationMs >= 200);
});

test('얼굴 미인식(NO_FACE)과 10초 무응답(NO_RESPONSE) 예외를 감지한다', () => {
  const noFaceTracker = createSessionTracker({ targetEmotion: 'HAPPY', noFaceThresholdMs: 2000 });
  noFaceTracker.pushFrame({ timestampMs: 0, faceDetected: false });
  const check = noFaceTracker.pushFrame({ timestampMs: 2200, faceDetected: false });
  assert.equal(check.noFaceAlert, true);
  assert.equal(noFaceTracker.summarize().exceptionType, EXCEPTION_TYPES.NO_FACE);

  const noRespTracker = createSessionTracker({ targetEmotion: 'HAPPY', noResponseThresholdMs: 10000 });
  const landmarks = createMockLandmarks({ gazeX: 0.4, mirrorX: true });
  for (let ms = 0; ms <= 10500; ms += 500) {
    noRespTracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.8, mouthSmileRight: 0.8 },
      landmarks,
      hasAudioActivity: false
    });
  }
  assert.equal(noRespTracker.summarize({ audioDetected: false }).exceptionType, EXCEPTION_TYPES.NO_RESPONSE);
});

test('NPC 발화 시간은 무응답 시간에 합산되지 않으며 tracker.reset()은 이전 이력을 비운다', () => {
  const tracker = createSessionTracker({ targetEmotion: 'HAPPY', noResponseThresholdMs: 10000 });
  const landmarks = createMockLandmarks({ gazeX: 0.4, mirrorX: true });

  // 12초 동안 NPC가 말하는 중(isNpcSpeaking=true)이면 10초 무응답 임계치에 걸리지 않아야 함
  for (let ms = 0; ms <= 12000; ms += 500) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.8, mouthSmileRight: 0.8 },
      landmarks,
      hasAudioActivity: false,
      isNpcSpeaking: true
    });
  }
  assert.equal(tracker.summarize({ audioDetected: false }).exceptionType, null);

  // NO_RESPONSE 이후 reset() 호출 시 이전 프레임/경과 시간 초기화 확인
  tracker.reset();
  tracker.pushFrame({
    timestampMs: 20000,
    faceDetected: true,
    blendshapes: { mouthSmileLeft: 0.85, mouthSmileRight: 0.85 },
    landmarks,
    hasAudioActivity: true,
    isNpcSpeaking: false
  });
  const afterReset = tracker.summarize({ audioDetected: true });
  assert.equal(afterReset.totalFrames, 1);
  assert.equal(afterReset.exceptionType, null);
});

test('preloadFaceLandmarker 일시 실패 후 loadingPromise를 초기화하여 재시도에 성공한다', async () => {
  let calls = 0;
  await assert.rejects(
    preloadFaceLandmarker({
      visionLoader: async () => {
        calls++;
        throw new Error('CDN temporary error');
      }
    }),
    /CDN temporary error/
  );

  const mockLandmarker = { detectForVideo: () => ({ faceLandmarks: [], faceBlendshapes: [] }) };
  const loaded = await preloadFaceLandmarker({
    visionLoader: async () => {
      calls++;
      return {
        FilesetResolver: { forVisionTasks: async () => ({}) },
        FaceLandmarker: { createFromOptions: async () => mockLandmarker }
      };
    }
  });
  assert.equal(calls, 2);
  assert.equal(loaded, mockLandmarker);
});

test('NO_RESPONSE 후 MediaRecorder를 재시작해 새 WebM 헤더부터 정상 녹음한다', async () => {
  const origPerf = globalThis.performance;
  const origRaf = globalThis.requestAnimationFrame;
  const origCancelRaf = globalThis.cancelAnimationFrame;
  const origAudioContext = globalThis.AudioContext;
  const origMediaRecorder = globalThis.MediaRecorder;
  const origBlob = globalThis.Blob;

  let nowMs = 0;
  let nextTick = null;
  let rmsSample = 0.002;
  let seq = 0;
  const instances = [];

  globalThis.performance = { now: () => nowMs };
  globalThis.requestAnimationFrame = (fn) => {
    nextTick = fn;
    return ++seq;
  };
  globalThis.cancelAnimationFrame = () => {
    nextTick = null;
  };
  globalThis.AudioContext = class {
    constructor() {
      this.state = 'running';
    }
    createMediaStreamSource() {
      return { connect() {} };
    }
    createAnalyser() {
      return {
        fftSize: 8,
        getFloatTimeDomainData(buf) {
          buf.fill(rmsSample);
        }
      };
    }
    async close() {
      this.state = 'closed';
    }
  };
  globalThis.MediaRecorder = class {
    constructor() {
      this.id = instances.length + 1;
      this.state = 'inactive';
      this.mimeType = 'audio/webm';
      this.ondataavailable = null;
      this.onstop = null;
      instances.push(this);
    }
    start() {
      this.state = 'recording';
      // WebM 첫 청크에만 포함되는 파일 헤더 시뮬레이션
      if (this.ondataavailable) {
        this.ondataavailable({ data: { size: 10, tag: `HEADER_${this.id}` } });
      }
    }
    emitSpeechChunk(tag) {
      if (this.ondataavailable && this.state === 'recording') {
        this.ondataavailable({ data: { size: 20, tag } });
      }
    }
    stop() {
      this.state = 'inactive';
      if (this.onstop) {
        this.onstop();
      }
    }
  };
  globalThis.Blob = class {
    constructor(parts, opts) {
      this.parts = parts;
      this.type = opts?.type;
      this.size = parts.reduce((acc, p) => acc + (p.size || 0), 0);
    }
  };

  try {
    const ai = useVideoLetterAi();
    const videoEl = { readyState: 2, currentTime: 0 };
    const mockLandmarker = {
      detectForVideo: () => ({
        faceLandmarks: [[{ x: 0.5, y: 0.5 }, { x: 0.4, y: 0.5 }, { x: 0.6, y: 0.5 }]],
        faceBlendshapes: [{ categories: [{ categoryName: 'mouthSmileLeft', score: 0.85 }, { categoryName: 'mouthSmileRight', score: 0.85 }] }]
      })
    };

    let noRespCount = 0;
    let endedPayload = null;

    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: {},
      landmarker: mockLandmarker,
      commLevel: 3, // noResponse=10000ms, vadSilenceEnd=3000ms
      targetEmotion: 'HAPPY',
      onNoResponse: () => {
        noRespCount++;
      },
      onAutoSpeechEnded: (payload) => {
        endedPayload = payload;
      }
    });

    // 1) ambient 보정 (0 -> 600ms)
    rmsSample = 0.002;
    for (const t of [0, 600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }

    // 2) 10초 무응답 경과 -> NO_RESPONSE 발생 & MediaRecorder 재시작 확인
    for (const t of [5600, 10800]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    assert.equal(noRespCount, 1);
    assert.equal(instances.length, 2);
    assert.equal(instances[0].state, 'inactive');
    assert.equal(instances[1].state, 'recording');

    // 3) 새 녹음기에서 재보정 + 발화 + 침묵 종료
    rmsSample = 0.002;
    for (const t of [10900, 11500]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    rmsSample = 0.12;
    for (const t of [11600, 11900]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
      instances[1].emitSpeechChunk(`SPEECH_${t}`);
    }
    rmsSample = 0.002;
    for (const t of [12000, 15200]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }

    assert.ok(endedPayload);
    assert.equal(endedPayload.audioBlob.parts[0].tag, 'HEADER_2');
    assert.ok(endedPayload.audioBlob.parts.some((p) => p.tag === 'SPEECH_11900'));
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.Blob = origBlob;
  }
});
