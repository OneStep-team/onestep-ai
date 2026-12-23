import test from 'node:test';
import assert from 'node:assert/strict';
import {
  calibrateNeutralBaseline,
  classifyBlendshapes,
  createTemporalSmoother,
  extractExpressionCue,
  isRestingNeutralFrame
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
    await ai.stopCall();
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.Blob = origBlob;
  }
});

test('vad.resetForNextTurn()은 보정 임계치를 유지한 채 2차 턴 NO_RESPONSE를 정상 감지한다', () => {
  const vad = createVoiceActivityDetector({ commLevel: 3, ambientCalibrationMs: 300, noiseMargin: 0.03 });
  vad.pushSample({ timestampMs: 0, rms: 0.02 });
  const calibratedRes = vad.pushSample({ timestampMs: 350, rms: 0.02 });
  assert.equal(calibratedRes.state, 'LISTENING');
  const savedThreshold = vad.getThreshold();
  assert.ok(savedThreshold >= 0.049);

  // 1차 발화 및 종료
  vad.pushSample({ timestampMs: 450, rms: 0.12 });
  vad.pushSample({ timestampMs: 700, rms: 0.12 });
  vad.pushSample({ timestampMs: 800, rms: 0.005 });
  const ended = vad.pushSample({ timestampMs: 4000, rms: 0.005 });
  assert.equal(ended.event, 'SPEECH_ENDED');

  // 2차 턴 리셋: 재보정 없이 LISTENING 유지 + threshold 유지
  vad.resetForNextTurn();
  assert.equal(vad.getState(), 'LISTENING');
  assert.equal(vad.getThreshold(), savedThreshold);

  // 10초 무응답 시 NO_RESPONSE 정상 트리거
  vad.pushSample({ timestampMs: 5000, rms: 0.005 });
  vad.pushSample({ timestampMs: 10500, rms: 0.005 });
  const noResp = vad.pushSample({ timestampMs: 15500, rms: 0.005 });
  assert.equal(noResp.event, 'NO_RESPONSE');
});

test('연속 영상통화 모드에서 피드백 중 카메라/AudioContext를 유지하고 2턴 완료 시에만 종료한다', async () => {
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
  let audioCtxInstance = null;
  const recorders = [];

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
      audioCtxInstance = this;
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
      this.id = recorders.length + 1;
      this.state = 'inactive';
      this.mimeType = 'audio/webm';
      this.ondataavailable = null;
      this.onstop = null;
      recorders.push(this);
    }
    start() {
      this.state = 'recording';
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

    const turnStates = [];
    const payloads = [];
    let frameCount = 0;
    let speechStartCount = 0;
    let resolveTurn1 = null;

    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: {},
      landmarker: mockLandmarker,
      commLevel: 3, // vadSilenceEnd=3000ms
      targetEmotion: 'HAPPY',
      continuous: true,
      onTurnStateChange: (s) => turnStates.push(s),
      onFrame: () => {
        frameCount++;
      },
      onSpeechStarted: () => {
        speechStartCount++;
      },
      onAutoSpeechEnded: async (payload) => {
        payloads.push(payload);
        if (payloads.length === 1) {
          await new Promise((resolve) => {
            resolveTurn1 = resolve;
          });
          return { finished: false };
        }
        return { finished: true };
      }
    });

    // 1) 보정 (0 -> 600ms)
    rmsSample = 0.002;
    for (const t of [0, 600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }

    // 2) 1차 발화 및 침묵 종료
    rmsSample = 0.12;
    for (const t of [700, 1000]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
      recorders[0].emitSpeechChunk(`T1_${t}`);
    }
    rmsSample = 0.002;
    nowMs = 1100;
    videoEl.currentTime = 1.1;
    await nextTick();

    // 1차 SPEECH_ENDED 발생 (비동기 콜백 대기 시작)
    nowMs = 4300;
    videoEl.currentTime = 4.3;
    const turn1TickPromise = nextTick();
    await Promise.resolve();
    await Promise.resolve();

    assert.equal(payloads.length, 1);
    assert.equal(payloads[0].audioBlob.parts[0].tag, 'HEADER_1');
    assert.equal(audioCtxInstance.state, 'running');
    assert.equal(ai.isRunning(), true);
    assert.equal(ai.getTurnState(), 'EVALUATING');

    // 피드백 대기 중에도 프레임 추적은 유지되고 큰 에코 소리(0.20)는 무시된다
    const framesBeforeFeedback = frameCount;
    rmsSample = 0.20;
    nowMs = 4800;
    videoEl.currentTime = 4.8;
    await nextTick();
    nowMs = 5200;
    videoEl.currentTime = 5.2;
    await nextTick();
    assert.equal(frameCount, framesBeforeFeedback + 2);
    assert.equal(speechStartCount, 1);

    // 1차 콜백 완료({ finished: false }) -> 재보정 없이 즉시 새 녹음기로 LISTENING 복귀
    resolveTurn1();
    await turn1TickPromise;

    assert.equal(audioCtxInstance.state, 'running');
    assert.equal(ai.isRunning(), true);
    assert.equal(ai.getTurnState(), 'LISTENING');
    assert.equal(recorders.length, 2);
    assert.equal(recorders[1].state, 'recording');

    // 3) 2차 발화(재보정 500ms 없이 즉시 감지!) 및 종료
    rmsSample = 0.14;
    for (const t of [5300, 5600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
      recorders[1].emitSpeechChunk(`T2_${t}`);
    }
    assert.equal(speechStartCount, 2);

    rmsSample = 0.002;
    nowMs = 5700;
    videoEl.currentTime = 5.7;
    await nextTick();
    nowMs = 8900;
    videoEl.currentTime = 8.9;
    await nextTick();

    assert.equal(payloads.length, 2);
    assert.equal(payloads[1].audioBlob.parts[0].tag, 'HEADER_2');
    assert.ok(payloads[1].audioBlob.parts.some((p) => p.tag === 'T2_5600'));
    assert.equal(audioCtxInstance.state, 'closed');
    assert.equal(ai.isRunning(), false);
    assert.equal(ai.getTurnState(), 'ENDED');
    assert.ok(turnStates.includes('EVALUATING'));
    assert.ok(turnStates.includes('ENDED'));
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.Blob = origBlob;
  }
});

test('NPC 발화 중 얼굴 이탈·무표정 프레임은 아동 표정 판정과 maxNoFaceGapMs에서 제외된다', () => {
  const tracker = createSessionTracker({
    targetEmotion: 'HAPPY',
    npcSide: 'LEFT',
    mirrorX: true,
    noFaceThresholdMs: 2000
  });
  const landmarks = createMockLandmarks({ gazeX: 0.35, mirrorX: true });

  // NPC가 말하는 3초 동안 아이가 고개를 돌려 얼굴 미인식 상태
  let alertSeen = false;
  for (let ms = 0; ms <= 3000; ms += 500) {
    const res = tracker.pushFrame({
      timestampMs: ms,
      faceDetected: false,
      isNpcSpeaking: true
    });
    if (res.noFaceAlert) {
      alertSeen = true;
    }
  }
  assert.equal(alertSeen, false);

  // NPC 발화 종료 직후 아이가 활짝 웃으며 말함
  tracker.markSpeechStart(3200);
  for (let ms = 3200; ms <= 3800; ms += 100) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.85, mouthSmileRight: 0.85, cheekSquintLeft: 0.7, cheekSquintRight: 0.7 },
      landmarks,
      isNpcSpeaking: false
    });
  }

  const summary = tracker.summarize({ audioDetected: true });
  assert.equal(summary.maxNoFaceGapMs, 0);
  assert.equal(summary.facePresenceRatio, 100);
  assert.equal(summary.isExpressionOk, true);
  assert.equal(summary.exceptionType, null);
});

test('이전 세션 콜백이 늦게 끝나도 새 세션을 덮어쓰지 않으며 VAD NO_RESPONSE는 항상 exceptionType을 포함한다', async () => {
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
  const recorders = [];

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
      this.id = recorders.length + 1;
      this.state = 'inactive';
      this.mimeType = 'audio/webm';
      this.ondataavailable = null;
      this.onstop = null;
      recorders.push(this);
    }
    start() {
      this.state = 'recording';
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

    // 1) 세션 1에서 늦게 끝나는 onAutoSpeechEnded 생성
    let resolveStale = null;
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: {},
      landmarker: mockLandmarker,
      commLevel: 3,
      targetEmotion: 'HAPPY',
      continuous: true,
      onAutoSpeechEnded: () => new Promise((resolve) => {
        resolveStale = () => resolve({ finished: false });
      })
    });
    for (const t of [0, 600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    rmsSample = 0.12;
    for (const t of [700, 1000]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    rmsSample = 0.002;
    nowMs = 1100;
    videoEl.currentTime = 1.1;
    await nextTick();
    nowMs = 4300;
    videoEl.currentTime = 4.3;
    const staleTick = nextTick();
    await Promise.resolve();
    await Promise.resolve();

    // 2) 세션 2 시작(재진입) 후 stale 콜백 완료 -> 세션 2 녹음기가 중복 생성되지 않아야 함
    let noRespSummary = null;
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: {},
      landmarker: mockLandmarker,
      commLevel: 3,
      targetEmotion: 'HAPPY',
      continuous: true,
      onNoResponse: (summary) => {
        noRespSummary = summary;
        return { finished: true };
      }
    });
    const recorderCountForSession2 = recorders.length;
    resolveStale();
    await staleTick;
    assert.equal(recorders.length, recorderCountForSession2);
    assert.equal(ai.isRunning(), true);

    // 3) 비디오 프레임 시간 정체 상태에서 VAD NO_RESPONSE 발생 -> exceptionType === 'NO_RESPONSE' 보장
    rmsSample = 0.002;
    for (const t of [5000, 5600, 10600, 15800]) {
      nowMs = t;
      videoEl.currentTime = 5.0; // 프레임 갱신 멈춤(tracker 시간 정체)
      await nextTick();
    }
    assert.ok(noRespSummary);
    assert.equal(noRespSummary.exceptionType, EXCEPTION_TYPES.NO_RESPONSE);
    assert.equal(ai.isRunning(), false);
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.Blob = origBlob;
  }
});

test('실시간 하단 피드백 음성 코칭: Typecast 클립 우선 재생, 에코 차단, 쿨다운/상한, 브라우저 내장 음성 미사용 및 audioFilename 반환', async () => {
  const origPerf = globalThis.performance;
  const origRaf = globalThis.requestAnimationFrame;
  const origCancelRaf = globalThis.cancelAnimationFrame;
  const origAudioContext = globalThis.AudioContext;
  const origMediaRecorder = globalThis.MediaRecorder;
  const origBlob = globalThis.Blob;
  const origAudio = globalThis.Audio;
  const origSpeechSynthesis = globalThis.speechSynthesis;
  const origUtterance = globalThis.SpeechSynthesisUtterance;

  let nowMs = 0;
  let nextTick = null;
  let rmsSample = 0.002;
  let seq = 0;
  let speechStartCount = 0;
  let endedPayload = null;
  const playedAudios = [];
  const spokenUtterances = [];
  let finishCurrentAudio = null;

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
      this.state = 'inactive';
      this.mimeType = 'audio/mp4';
      this.ondataavailable = null;
      this.onstop = null;
    }
    start() {
      this.state = 'recording';
      if (this.ondataavailable) {
        this.ondataavailable({ data: { size: 12, tag: 'MP4_CHUNK' } });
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
  globalThis.Audio = class {
    constructor(src) {
      this.src = src;
      this.volume = 1;
      this.onended = null;
      this.onerror = null;
      this.paused = false;
      playedAudios.push(this);
    }
    pause() {
      this.paused = true;
    }
    play() {
      finishCurrentAudio = () => {
        if (this.onended) {
          this.onended();
        }
      };
      return Promise.resolve();
    }
  };
  globalThis.SpeechSynthesisUtterance = class {
    constructor(text) {
      this.text = text;
      this.lang = '';
      this.volume = 1;
      this.rate = 1;
      this.pitch = 1;
      this.onend = null;
      this.onerror = null;
    }
  };
  globalThis.speechSynthesis = {
    speak(u) {
      spokenUtterances.push(u);
      if (u.onend) {
        u.onend();
      }
    },
    cancel() {}
  };

  try {
    const ai = useVideoLetterAi();
    const videoEl = { readyState: 2, currentTime: 0 };
    const neutralLandmarker = {
      detectForVideo: () => ({
        faceLandmarks: [[{ x: 0.5, y: 0.5 }, { x: 0.4, y: 0.5 }, { x: 0.6, y: 0.5 }]],
        faceBlendshapes: [{ categories: [{ categoryName: 'mouthSmileLeft', score: 0.05 }, { categoryName: 'mouthSmileRight', score: 0.05 }] }]
      })
    };

    const coachingPack = [
      {
        kind: 'EXPRESSION_COACHING',
        text: '입꼬리를 살짝 위로 올려서 활짝 웃어 볼까?',
        audioBase64: 'U1VCU0NSSVBU',
        mimeType: 'audio/mpeg'
      }
    ];

    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: {},
      landmarker: neutralLandmarker,
      commLevel: 3,
      targetEmotion: 'HAPPY',
      coachingPack,
      liveVoiceCoaching: true,
      liveCoachingHoldMs: 2000,
      liveCoachingCooldownMs: 4000,
      liveCoachingMaxPerTurn: 1,
      liveCoachingVolume: 0.8,
      onSpeechStarted: () => {
        speechStartCount++;
      },
      onAutoSpeechEnded: (payload) => {
        endedPayload = payload;
        return { finished: true };
      }
    });

    // 1) ambient 보정 -> LISTENING 진입
    for (const t of [0, 600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }

    // 2) 잘못된 표정(무표정)을 2초 이상 유지 -> Typecast coachingPack 클립 자동 재생
    nowMs = 1000;
    videoEl.currentTime = 1.0;
    await nextTick();
    assert.equal(playedAudios.length, 0);

    nowMs = 3200;
    videoEl.currentTime = 3.2;
    await nextTick();
    assert.equal(playedAudios.length, 1);
    assert.equal(playedAudios[0].volume, 0.5);
    assert.ok(playedAudios[0].src.includes('U1VCU0NSSVBU'));

    // 3) 재생 중 큰 에코 소리(0.25)가 들어와도 VAD 발화 시작되지 않음
    rmsSample = 0.25;
    nowMs = 3400;
    videoEl.currentTime = 3.4;
    await nextTick();
    nowMs = 3800;
    videoEl.currentTime = 3.8;
    await nextTick();
    assert.equal(speechStartCount, 0);

    // 4) 재생 종료 후 쿨다운(4s) 경과 후에도 상한(1회) 때문에 다시 재생되지 않음
    finishCurrentAudio();
    await Promise.resolve();
    await Promise.resolve();
    rmsSample = 0.002;
    nowMs = 4500;
    videoEl.currentTime = 4.5;
    await nextTick();
    nowMs = 7500;
    videoEl.currentTime = 7.5;
    await nextTick();
    assert.equal(playedAudios.length, 1);

    // 5) 발화 종료 -> audioFilename 이 audio/mp4 기준 speech.mp4 로 반환됨
    rmsSample = 0.14;
    for (const t of [7600, 7900]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    rmsSample = 0.002;
    nowMs = 8000;
    videoEl.currentTime = 8.0;
    await nextTick();
    nowMs = 11200;
    videoEl.currentTime = 11.2;
    await nextTick();
    assert.ok(endedPayload);
    assert.equal(endedPayload.audioFilename, 'speech.mp4');

    // 6) coachingPack에 없는 문구는 브라우저 내장 음성으로 대신 읽지 않음
    const spoke = await ai.speakFeedback('두 눈을 동그랗게 떠 볼까?', { volume: 0.9 });
    assert.equal(spoke, false);

    // 7) audioBase64 없이 text만 있는 클립은 건너뛰고 바로 끝남
    await ai.playFeedbackAudioSequence([{ text: '좋아, 다시 해 볼까?', audioBase64: null }], 0.45);
    assert.equal(spokenUtterances.length, 0);
    assert.equal(playedAudios.length, 1);

    // 8) 재생 중 stopCall() 호출 시 활성 오디오를 멈추고 대기를 끝냄
    const playing = ai.playFeedbackAudioSequence([coachingPack[0]], 0.45);
    assert.equal(playedAudios.length, 2);
    await ai.stopCall();
    await playing;
    assert.equal(playedAudios[1].paused, true);
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.Blob = origBlob;
    globalThis.Audio = origAudio;
    globalThis.speechSynthesis = origSpeechSynthesis;
    globalThis.SpeechSynthesisUtterance = origUtterance;
  }
});

test('실측 웹캠 스케일 5감정 보정(슬픔/화남/놀람/살짝 웃음)과 말하기 중 놀람 오인 차단 검증', () => {
  const sad = classifyBlendshapes({ mouthFrownLeft: 0.28, mouthFrownRight: 0.28, browInnerUp: 0.30, mouthShrugLower: 0.20 });
  assert.equal(sad.detectedEmotion, 'SAD');
  assert.ok(sad.confidence >= 0.50, `SAD confidence=${sad.confidence}`);

  const angry = classifyBlendshapes({ browDownLeft: 0.36, browDownRight: 0.36, mouthPressLeft: 0.20, mouthPressRight: 0.20, eyeSquintLeft: 0.15, eyeSquintRight: 0.15, noseSneerLeft: 0, noseSneerRight: 0 });
  assert.equal(angry.detectedEmotion, 'ANGRY');
  assert.ok(angry.confidence >= 0.50, `ANGRY confidence=${angry.confidence}`);

  const surprised = classifyBlendshapes({ jawOpen: 0.40, browOuterUpLeft: 0.32, browOuterUpRight: 0.32, eyeWideLeft: 0.12, eyeWideRight: 0.12 });
  assert.equal(surprised.detectedEmotion, 'SURPRISED');
  assert.ok(surprised.confidence >= 0.50, `SURPRISED confidence=${surprised.confidence}`);

  const talking = classifyBlendshapes({ jawOpen: 0.50, browOuterUpLeft: 0.05, browOuterUpRight: 0.05, eyeWideLeft: 0.05, eyeWideRight: 0.05 });
  assert.equal(talking.detectedEmotion, 'NEUTRAL');

  // 실시간 화면(pushFrame)에서 isExpressionOk === true면 summarize에서도 동일하게 통과
  const tracker = createSessionTracker({ targetEmotion: 'HAPPY', npcSide: 'LEFT', mirrorX: true });
  const landmarks = createMockLandmarks({ gazeX: 0.35, mirrorX: true });
  let liveMatchedCount = 0;
  for (let ms = 0; ms <= 600; ms += 100) {
    const res = tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.45, mouthSmileRight: 0.45, cheekSquintLeft: 0.20, cheekSquintRight: 0.20 },
      landmarks
    });
    if (res.isExpressionOk) {
      liveMatchedCount++;
    }
  }
  assert.ok(liveMatchedCount >= 5);
  const summary = tracker.summarize({ audioDetected: true });
  assert.equal(summary.isExpressionOk, true);
  assert.equal(summary.detectedEmotion, 'HAPPY');
  assert.ok(summary.peakConfidence >= 0.50);
});

test('발화 종료 후 3.5초 침묵 대기 중 표정을 풀어도 최종 표정 판정이 희석되지 않는다', () => {
  const tracker = createSessionTracker({ targetEmotion: 'HAPPY', npcSide: 'LEFT', mirrorX: true, preSpeechBufferMs: 2000 });
  const landmarks = createMockLandmarks({ gazeX: 0.35, mirrorX: true });

  // 발화 중(0~1500ms): 웃음
  tracker.markSpeechStart(0);
  for (let ms = 0; ms <= 1500; ms += 150) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.72, mouthSmileRight: 0.72, cheekSquintLeft: 0.45, cheekSquintRight: 0.45 },
      landmarks
    });
  }
  tracker.markSpeechActive(1500);

  // 발화 끝난 뒤 3.5초 침묵 대기(1650~5000ms): 무표정
  for (let ms = 1650; ms <= 5000; ms += 150) {
    tracker.pushFrame({
      timestampMs: ms,
      faceDetected: true,
      blendshapes: { mouthSmileLeft: 0.02, mouthSmileRight: 0.02 },
      landmarks
    });
  }

  const summary = tracker.summarize({ audioDetected: true });
  assert.equal(summary.isExpressionOk, true);
  assert.ok(summary.targetMatchRatio >= 50, `targetMatchRatio=${summary.targetMatchRatio}`);
});

test('stopFeedbackAudio 즉시 Promise 해제, 오디오 전용 트랙 추출(NF1305), 놀람 중립 오인 차단 및 마이크 없는 500ms 보정 전환 검증', async () => {
  // 1) Finding #3: 눈썹 바깥쪽 올림/눈 크게 뜸은 평상시 프레임이 아님
  assert.equal(isRestingNeutralFrame({ browOuterUpLeft: 0.45, browOuterUpRight: 0.45 }), false);
  assert.equal(isRestingNeutralFrame({ eyeWideLeft: 0.40, eyeWideRight: 0.40 }), false);
  assert.equal(isRestingNeutralFrame({ mouthSmileLeft: 0.05, mouthSmileRight: 0.05 }), true);

  const origPerf = globalThis.performance;
  const origRaf = globalThis.requestAnimationFrame;
  const origCancelRaf = globalThis.cancelAnimationFrame;
  const origMediaRecorder = globalThis.MediaRecorder;
  const origMediaStream = globalThis.MediaStream;
  const origAudio = globalThis.Audio;

  let nowMs = 0;
  let nextTick = null;
  let seq = 0;
  const recordedStreams = [];
  const audioInstances = [];

  globalThis.performance = { now: () => nowMs };
  globalThis.requestAnimationFrame = (fn) => {
    nextTick = fn;
    return ++seq;
  };
  globalThis.cancelAnimationFrame = () => {
    nextTick = null;
  };
  globalThis.MediaStream = class {
    constructor(tracks) {
      this.tracks = tracks;
    }
  };
  globalThis.MediaRecorder = class {
    constructor(stream) {
      recordedStreams.push(stream);
      this.state = 'inactive';
      this.mimeType = 'audio/webm';
    }
    start() {
      this.state = 'recording';
    }
    stop() {
      this.state = 'inactive';
      this.onstop?.();
    }
  };
  globalThis.Audio = class {
    constructor(src) {
      this.src = src;
      this.volume = 1;
      this.paused = false;
      this.onended = null;
      this.onerror = null;
      audioInstances.push(this);
    }
    pause() {
      this.paused = true;
    }
    play() {
      // onended를 자동 호출하지 않음 -> stopFeedbackAudio()로 즉시 해제되는지 검증
      return Promise.resolve();
    }
  };

  try {
    const ai = useVideoLetterAi();

    // 2) Finding #1: stopFeedbackAudio() 호출 시 대기 중인 playFeedbackAudioSequence가 즉시 resolve됨
    let seqResolved = false;
    const playPromise = ai.playFeedbackAudioSequence(
      [{ kind: 'A', text: '첫 문장', audioBase64: 'AAA', mimeType: 'audio/mpeg' }, { kind: 'B', text: '둘째', audioBase64: 'BBB', mimeType: 'audio/mpeg' }],
      0.45
    ).then(() => {
      seqResolved = true;
    });
    await Promise.resolve();
    assert.equal(audioInstances.length, 1);
    assert.equal(seqResolved, false);
    ai.stopFeedbackAudio();
    await playPromise;
    assert.equal(seqResolved, true);
    assert.equal(audioInstances.length, 1); // 두 번째 클립 재생 안 됨
    assert.equal(audioInstances[0].paused, true);

    // 3) Finding #4: audioStream 없이 시작해도 500ms 후 CALIBRATING -> LISTENING 전환 & 자동 기준선 보정 적용
    const videoEl = { readyState: 2, currentTime: 0 };
    const neutralStates = [];
    const landmarker = {
      detectForVideo: () => ({
        faceLandmarks: [[{ x: 0.5, y: 0.5 }, { x: 0.4, y: 0.5 }, { x: 0.6, y: 0.5 }]],
        faceBlendshapes: [{ categories: [{ categoryName: 'mouthSmileLeft', score: 0.12 }, { categoryName: 'mouthSmileRight', score: 0.12 }] }]
      })
    };
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: null,
      landmarker,
      targetEmotion: 'HAPPY',
      liveVoiceCoaching: false,
      onTurnStateChange: (s) => neutralStates.push(s)
    });
    for (const t of [0, 150, 300, 600]) {
      nowMs = t;
      videoEl.currentTime = t / 1000;
      await nextTick();
    }
    assert.equal(ai.getTurnState(), 'LISTENING');
    assert.ok(neutralStates.includes('CALIBRATING'));
    assert.ok(neutralStates.includes('LISTENING'));
    await ai.stopCall();

    // 4) Finding #5: video+audio 혼합 스트림 전달 시 오디오 트랙만 추출해 MediaRecorder에 넘김 (NF1305)
    const audioTrack = { kind: 'audio', id: 'mic-1' };
    const mixedStream = {
      getAudioTracks: () => [audioTrack],
      getVideoTracks: () => [{ kind: 'video', id: 'cam-1' }]
    };
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: mixedStream,
      landmarker,
      targetEmotion: 'HAPPY',
      liveVoiceCoaching: false
    });
    assert.equal(recordedStreams.length, 1);
    assert.ok(recordedStreams[0] instanceof globalThis.MediaStream);
    assert.deepEqual(recordedStreams[0].tracks, [audioTrack]);
    await ai.stopCall();
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.MediaStream = origMediaStream;
    globalThis.Audio = origAudio;
  }
});

test('안경 등 약한 눈썹·눈 신호에서도 동그란 입 놀란 표정(SURPRISED)을 인식한다', () => {
  const oMouth = classifyBlendshapes({
    jawOpen: 0.42,
    mouthFunnel: 0.28,
    eyeWideLeft: 0.10,
    eyeWideRight: 0.10,
    browOuterUpLeft: 0.10,
    browOuterUpRight: 0.10
  });
  assert.equal(oMouth.detectedEmotion, 'SURPRISED');
  assert.ok(oMouth.confidence >= 0.50);

  // 일반 발화(mouthFunnel 낮음)는 계속 NEUTRAL 유지
  const normalSpeech = classifyBlendshapes({
    jawOpen: 0.42,
    mouthFunnel: 0.05,
    eyeWideLeft: 0.05,
    eyeWideRight: 0.05,
    browOuterUpLeft: 0.05,
    browOuterUpRight: 0.05
  });
  assert.equal(normalSpeech.detectedEmotion, 'NEUTRAL');
});

test('audit 회귀: NPC 재생 중 녹음 제외, volume=0 무음, 인터럽트 시 상태 해제, 비디오 전용 스트림 및 suspended AudioContext resume', async () => {
  const origPerf = globalThis.performance;
  const origRaf = globalThis.requestAnimationFrame;
  const origCancelRaf = globalThis.cancelAnimationFrame;
  const origAudioContext = globalThis.AudioContext;
  const origMediaRecorder = globalThis.MediaRecorder;
  const origMediaStream = globalThis.MediaStream;
  const origBlob = globalThis.Blob;
  const origAudio = globalThis.Audio;

  let nextTick = null;
  let seq = 0;
  let resumeCalls = 0;
  let audioCtxCreated = 0;
  const recorders = [];
  const audios = [];

  globalThis.performance = { now: () => 100 };
  globalThis.requestAnimationFrame = (fn) => {
    nextTick = fn;
    return ++seq;
  };
  globalThis.cancelAnimationFrame = () => {
    nextTick = null;
  };
  globalThis.AudioContext = class {
    constructor() {
      audioCtxCreated++;
      this.state = 'suspended';
    }
    async resume() {
      resumeCalls++;
      this.state = 'running';
    }
    createMediaStreamSource() {
      return { connect() {} };
    }
    createAnalyser() {
      return {
        fftSize: 8,
        getFloatTimeDomainData(buf) {
          buf.fill(0.002);
        }
      };
    }
    async close() {
      this.state = 'closed';
    }
  };
  globalThis.MediaStream = class {
    constructor(tracks) {
      this.tracks = tracks;
    }
  };
  globalThis.MediaRecorder = class {
    constructor() {
      this.id = recorders.length + 1;
      this.state = 'inactive';
      this.mimeType = 'audio/webm';
      this.ondataavailable = null;
      this.onstop = null;
      recorders.push(this);
    }
    start() {
      this.state = 'recording';
      this.ondataavailable?.({ data: { size: 4, tag: `REC_${this.id}` } });
    }
    stop() {
      this.state = 'inactive';
      this.onstop?.();
    }
  };
  globalThis.Blob = class {
    constructor(parts, opts) {
      this.parts = parts;
      this.type = opts?.type;
      this.size = parts.reduce((acc, p) => acc + (p.size || 0), 0);
    }
  };
  globalThis.Audio = class {
    constructor(src) {
      this.src = src;
      this.volume = 1;
      this.paused = false;
      this.onended = null;
      this.onerror = null;
      audios.push(this);
    }
    pause() {
      this.paused = true;
    }
    play() {
      return Promise.resolve();
    }
  };

  try {
    const ai = useVideoLetterAi();
    const videoEl = { readyState: 2, currentTime: 0 };
    const landmarker = {
      detectForVideo: () => ({ faceLandmarks: [], faceBlendshapes: [] })
    };

    // 1) 비디오 전용 스트림(getAudioTracks() === [])은 MediaRecorder/AudioContext를 열지 않는다
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: { getAudioTracks: () => [] },
      landmarker,
      targetEmotion: 'HAPPY',
      liveVoiceCoaching: false
    });
    assert.equal(audioCtxCreated, 0);
    assert.equal(recorders.length, 0);
    await ai.stopCall();

    // 2) suspended AudioContext는 startHandsFreeSession 중 resume() 호출 + 오디오 트랙 스트림 녹음 시작
    const mixedStream = { getAudioTracks: () => [{ kind: 'audio', id: 'mic' }] };
    await ai.startHandsFreeSession({
      videoElement: videoEl,
      audioStream: mixedStream,
      landmarker,
      targetEmotion: 'HAPPY',
      coachingPack: [
        { kind: 'LIVE', text: '코칭', audioBase64: 'AAA', mimeType: 'audio/mpeg' },
        { kind: 'LIVE', text: '재호출', audioBase64: 'CCC', mimeType: 'audio/mpeg' }
      ],
      liveVoiceCoaching: false
    });
    assert.equal(audioCtxCreated, 1);
    assert.equal(resumeCalls, 1);
    assert.equal(recorders.length, 1);

    // 3) volume=0 무음 보장 + 재생 중 녹음기 중단/종료 후 재시작으로 NPC 구간 청크 제외
    const speakPromise = ai.speakFeedback('코칭', { volume: 0 });
    await Promise.resolve();
    assert.equal(audios.length, 1);
    assert.equal(audios[0].volume, 0);
    assert.equal(recorders[0].state, 'inactive');

    // 4) 외부 playFeedbackAudioSequence가 실시간 코칭을 인터럽트한 뒤 종료 -> isLiveCoachingPlaying 고착 해제
    const interruptPromise = ai.playFeedbackAudioSequence(
      [{ text: '인터럽트', audioBase64: 'BBB', mimeType: 'audio/mpeg' }],
      0.3
    );
    await Promise.resolve();
    await speakPromise;
    assert.equal(audios.length, 2);
    assert.equal(audios[1].volume, 0.3);
    audios[1].onended();
    await interruptPromise;

    assert.equal(recorders.length, 2);
    const payload = await ai.stopCall();
    assert.deepEqual(payload.audioBlob.parts.map((p) => p.tag), ['REC_2']);

    // 고착 해제되어 force 없이도 speakFeedback이 정상 실행됨
    const afterPromise = ai.speakFeedback('재호출', { volume: 0.4 });
    await Promise.resolve();
    assert.equal(audios.length, 3);
    audios[2].onended();
    assert.equal(await afterPromise, true);
  } finally {
    globalThis.performance = origPerf;
    globalThis.requestAnimationFrame = origRaf;
    globalThis.cancelAnimationFrame = origCancelRaf;
    globalThis.AudioContext = origAudioContext;
    globalThis.MediaRecorder = origMediaRecorder;
    globalThis.MediaStream = origMediaStream;
    globalThis.Blob = origBlob;
    globalThis.Audio = origAudio;
  }
});

const pair = (name, value) => ({ [`${name}Left`]: value, [`${name}Right`]: value });

test('평소 눈썹이 낮고 눈이 가는 얼굴도 보정한 뒤 무표정은 무표정, 표정은 표정으로 읽는다', () => {
  const resting = { ...pair('browDown', 0.38), ...pair('eyeSquint', 0.45), ...pair('mouthFrown', 0.12), ...pair('mouthPress', 0.15) };
  assert.equal(isRestingNeutralFrame(resting), true);
  assert.equal(classifyBlendshapes(resting).detectedEmotion, 'ANGRY'); // 보정 전에는 화난 얼굴로 잘못 읽힌다

  const baseline = calibrateNeutralBaseline(Array.from({ length: 20 }, () => resting));
  const read = (change) => classifyBlendshapes({ ...resting, ...change }, baseline).detectedEmotion;
  assert.equal(read({}), 'NEUTRAL');
  assert.equal(read(pair('mouthSmile', 0.45)), 'HAPPY');
  assert.equal(read({ ...pair('browDown', 0.72), ...pair('mouthPress', 0.35) }), 'ANGRY');
  assert.equal(read({ ...pair('mouthFrown', 0.42), browInnerUp: 0.32, mouthShrugLower: 0.25 }), 'SAD');
  assert.equal(read({ ...pair('browDown', 0.10), ...pair('browOuterUp', 0.40), jawOpen: 0.42 }), 'SURPRISED');
});

test('보정 도중 잠깐 웃어도 평소 얼굴이 웃는 얼굴로 잡히지 않는다', () => {
  const samples = [...Array.from({ length: 12 }, () => pair('mouthSmile', 0.04)), ...Array.from({ length: 6 }, () => pair('mouthSmile', 0.30))];
  assert.ok(calibrateNeutralBaseline(samples).mouthSmileLeft <= 0.05);
});

test('말하면서 입이 벌어져도 슬픈 표정을 인정하고, 무표정으로 말하면 인정하지 않는다', () => {
  const run = (face) => {
    const tracker = createSessionTracker({ targetEmotion: 'SAD' });
    for (let ms = 0; ms <= 1500; ms += 100) {
      tracker.markSpeechActive(ms);
      tracker.pushFrame({ timestampMs: ms, faceDetected: true, blendshapes: face, landmarks: createMockLandmarks() });
    }
    return tracker.summarize({ audioDetected: true }).isExpressionOk;
  };
  assert.equal(run({ ...pair('mouthFrown', 0.24), browInnerUp: 0.30, mouthShrugLower: 0.10, jawOpen: 0.35 }), true);
  assert.equal(run({ jawOpen: 0.35 }), false);
  assert.equal(run({ ...pair('mouthSmile', 0.55), jawOpen: 0.30 }), false);
});
