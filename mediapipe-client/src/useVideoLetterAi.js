import { createSessionTracker } from './eyeContactTracker.js';
import { createVoiceActivityDetector, getLevelTimings } from './voiceActivityDetector.js';
import { EXCEPTION_TYPES, EXPRESSION_CUES } from './types.js';

let cachedLandmarker = null;
let loadingPromise = null;

/**
 * SCR-SES-002 전환 예고 카드 진입 시 미리 호출하여
 * MediaPipe WASM + FaceLandmarker 모델(1~3초)을 사전 로딩한다.
 */
export async function preloadFaceLandmarker({
  wasmPath = 'https://cdn.jsdelivr.net/npm/@mediapipe/tasks-vision@0.10.18/wasm',
  modelAssetPath = 'https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task',
  delegate = 'GPU',
  visionLoader = () => import('@mediapipe/tasks-vision')
} = {}) {
  if (cachedLandmarker) {
    return cachedLandmarker;
  }
  if (loadingPromise) {
    return loadingPromise;
  }

  loadingPromise = (async () => {
    try {
      const vision = await visionLoader();
      const filesetResolver = await vision.FilesetResolver.forVisionTasks(wasmPath);
      cachedLandmarker = await vision.FaceLandmarker.createFromOptions(filesetResolver, {
        baseOptions: {
          modelAssetPath,
          delegate
        },
        outputFaceBlendshapes: true,
        outputFacialTransformationMatrixes: false,
        runningMode: 'VIDEO',
        numFaces: 1
      });
      return cachedLandmarker;
    } catch (err) {
      loadingPromise = null;
      throw err;
    }
  })();

  return loadingPromise;
}

/**
 * 핸즈프리 VAD + 피크-윈도우 표정/눈맞춤 + 순차 음성 코칭 재생 Composable.
 * - 아이는 별도 시작/종료 버튼을 누르지 않아도 말소리 시작/끝이 자동 감지된다.
 * - NPC 음성 재생 중(isNpcSpeaking)에는 VAD 타이머가 일시정지되어 에코 오인을 차단한다.
 * - 카메라 원본 영상 프레임은 절대 서버로 전송하지 않는다(NF1305).
 */
export function useVideoLetterAi() {
  let rafId = null;
  let running = false;
  let turnBusy = false;
  let isNpcSpeaking = false;
  let turnState = 'IDLE';
  let turnStateListener = null;
  let mediaRecorder = null;
  let currentAudioStream = null;
  let audioChunks = [];
  let audioContext = null;
  let analyserNode = null;
  let rmsBuffer = null;
  let tracker = null;
  let vad = null;
  let latestFrameMetrics = null;
  let currentVolumeLevel = 0;
  let activeRmsSum = 0;
  let activeRmsCount = 0;

  function emitTurnState(nextState) {
    if (turnState === nextState) {
      return;
    }
    turnState = nextState;
    if (typeof turnStateListener === 'function') {
      turnStateListener(nextState);
    }
  }

  function shouldEndCall(callbackResult) {
    if (callbackResult === false) {
      return true;
    }
    if (!callbackResult || typeof callbackResult !== 'object') {
      return false;
    }
    if (typeof callbackResult.finished === 'boolean') {
      return callbackResult.finished;
    }
    if (typeof callbackResult.continueCall === 'boolean') {
      return !callbackResult.continueCall;
    }
    return Boolean(callbackResult.playEndingAnimation || callbackResult.isSuccess);
  }

  function startRecorder(stream) {
    if (!stream || typeof MediaRecorder === 'undefined') {
      return;
    }
    const recorder = new MediaRecorder(stream);
    mediaRecorder = recorder;
    recorder.ondataavailable = (ev) => {
      if (ev.data && ev.data.size > 0) {
        audioChunks.push(ev.data);
      }
    };
    recorder.start(250);
  }

  function discardActiveRecorder() {
    if (!mediaRecorder) {
      return;
    }
    const oldRecorder = mediaRecorder;
    mediaRecorder = null;
    oldRecorder.ondataavailable = null;
    oldRecorder.onstop = null;
    if (oldRecorder.state !== 'inactive') {
      try {
        oldRecorder.stop();
      } catch {
        // ignore stop errors when resetting after NO_RESPONSE
      }
    }
  }

  async function startHandsFreeSession({
    videoElement,
    audioStream = null,
    landmarker: providedLandmarker = null,
    commLevel = 2,
    targetEmotion = 'HAPPY',
    npcSide = 'LEFT',
    mirrorX = true,
    neutralBaseline = {},
    continuous = true,
    onFrame = null,
    onVolume = null,
    onSpeechStarted = null,
    onAutoSpeechEnded = null,
    onNoResponse = null,
    onTurnStateChange = null
  }) {
    if (running) {
      await stopAndBuildPayload();
    }
    const landmarker = providedLandmarker || (await preloadFaceLandmarker());
    const timings = getLevelTimings(commLevel);
    tracker = createSessionTracker({
      targetEmotion,
      npcSide,
      mirrorX,
      neutralBaseline,
      noResponseThresholdMs: timings.noResponseThresholdMs,
      preSpeechBufferMs: timings.preSpeechBufferMs
    });
    vad = createVoiceActivityDetector({ commLevel });
    currentAudioStream = audioStream;
    audioChunks = [];
    activeRmsSum = 0;
    activeRmsCount = 0;
    turnBusy = false;
    isNpcSpeaking = false;
    turnStateListener = onTurnStateChange;
    running = true;
    emitTurnState('CALIBRATING');

    startRecorder(currentAudioStream);

    if (audioStream && typeof AudioContext !== 'undefined') {
      audioContext = new AudioContext();
      const source = audioContext.createMediaStreamSource(audioStream);
      analyserNode = audioContext.createAnalyser();
      analyserNode.fftSize = 512;
      source.connect(analyserNode);
      rmsBuffer = new Float32Array(analyserNode.fftSize);
    }

    let lastVideoTime = -1;
    const tick = async () => {
      if (!running || !videoElement) {
        return;
      }
      const nowMs = performance.now();

      if (analyserNode && rmsBuffer && vad) {
        if (turnBusy) {
          currentVolumeLevel = 0;
          if (typeof onVolume === 'function') {
            onVolume(0);
          }
        } else {
          analyserNode.getFloatTimeDomainData(rmsBuffer);
          let sumSq = 0;
          for (let i = 0; i < rmsBuffer.length; i++) {
            sumSq += rmsBuffer[i] * rmsBuffer[i];
          }
          const rms = Math.sqrt(sumSq / rmsBuffer.length);
          currentVolumeLevel = Math.min(1, rms * 8);
          if (typeof onVolume === 'function') {
            onVolume(currentVolumeLevel);
          }

          const vadResult = vad.pushSample({ timestampMs: nowMs, rms, isNpcSpeaking });
          if (!isNpcSpeaking && vadResult.state === 'LISTENING') {
            emitTurnState('LISTENING');
          }
          if (!isNpcSpeaking && vadResult.state === 'SPEAKING') {
            activeRmsSum += rms;
            activeRmsCount++;
          }
          if (vadResult.event === 'SPEECH_STARTED') {
            tracker.markSpeechStart(nowMs);
            emitTurnState('SPEAKING');
            if (typeof onSpeechStarted === 'function') {
              onSpeechStarted();
            }
          } else if (vadResult.event === 'SPEECH_ENDED') {
            if (!continuous) {
              const payload = await stopAndBuildPayload();
              if (typeof onAutoSpeechEnded === 'function') {
                await onAutoSpeechEnded(payload);
              }
              return;
            }
            turnBusy = true;
            isNpcSpeaking = true;
            emitTurnState('EVALUATING');
            const payload = await extractTurnPayload();
            if (!running) {
              return;
            }
            rafId = requestAnimationFrame(tick);
            try {
              const cbResult = typeof onAutoSpeechEnded === 'function'
                ? await onAutoSpeechEnded(payload)
                : null;
              if (!running) {
                return;
              }
              if (shouldEndCall(cbResult)) {
                await stopAndBuildPayload();
                return;
              }
              tracker.reset();
              vad.resetForNextTurn();
              audioChunks = [];
              activeRmsSum = 0;
              activeRmsCount = 0;
              startRecorder(currentAudioStream);
              isNpcSpeaking = false;
              turnBusy = false;
              emitTurnState('LISTENING');
            } catch (err) {
              if (running) {
                tracker.reset();
                vad.resetForNextTurn();
                audioChunks = [];
                activeRmsSum = 0;
                activeRmsCount = 0;
                startRecorder(currentAudioStream);
                isNpcSpeaking = false;
                turnBusy = false;
                emitTurnState('LISTENING');
              }
              throw err;
            }
            return;
          } else if (vadResult.event === 'NO_RESPONSE') {
            turnBusy = true;
            isNpcSpeaking = true;
            const summary = tracker.summarize({ audioDetected: false });
            discardActiveRecorder();
            audioChunks = [];
            activeRmsSum = 0;
            activeRmsCount = 0;
            rafId = requestAnimationFrame(tick);
            try {
              const noRespResult = typeof onNoResponse === 'function'
                ? await onNoResponse(summary)
                : null;
              if (!running) {
                return;
              }
              if (shouldEndCall(noRespResult)) {
                await stopAndBuildPayload();
                return;
              }
              vad.reset();
              tracker.reset();
              startRecorder(currentAudioStream);
              isNpcSpeaking = false;
              turnBusy = false;
              emitTurnState('CALIBRATING');
            } catch (err) {
              if (running) {
                vad.reset();
                tracker.reset();
                startRecorder(currentAudioStream);
                isNpcSpeaking = false;
                turnBusy = false;
                emitTurnState('CALIBRATING');
              }
              throw err;
            }
            return;
          }
        }
      }

      if (videoElement.readyState >= 2 && videoElement.currentTime !== lastVideoTime) {
        lastVideoTime = videoElement.currentTime;
        const result = landmarker.detectForVideo(videoElement, nowMs);
        const faceDetected = Array.isArray(result.faceLandmarks) && result.faceLandmarks.length > 0;
        const landmarks = faceDetected ? result.faceLandmarks[0] : null;
        const blendshapes =
          result.faceBlendshapes && result.faceBlendshapes[0]
            ? result.faceBlendshapes[0].categories
            : null;

        latestFrameMetrics = tracker.pushFrame({
          timestampMs: nowMs,
          faceDetected,
          blendshapes,
          landmarks,
          isNpcSpeaking: isNpcSpeaking || turnBusy
        });

        if (typeof onFrame === 'function') {
          onFrame(latestFrameMetrics);
        }
      }
      if (running) {
        rafId = requestAnimationFrame(tick);
      }
    };

    rafId = requestAnimationFrame(tick);
  }

  async function extractTurnPayload() {
    let audioBlob = null;
    const activeRecorder = mediaRecorder;
    mediaRecorder = null;
    if (activeRecorder && activeRecorder.state !== 'inactive') {
      audioBlob = await new Promise((resolve) => {
        activeRecorder.onstop = () => {
          resolve(audioChunks.length > 0 ? new Blob(audioChunks, { type: activeRecorder.mimeType || 'audio/webm' }) : null);
        };
        activeRecorder.stop();
      });
    }

    const summary = tracker
      ? tracker.summarize({ audioDetected: audioBlob !== null && audioBlob.size > 0 })
      : {
          detectedEmotion: null,
          confidence: 0,
          peakConfidence: 0,
          targetMatchRatio: 0,
          targetMatchedDurationMs: 0,
          eyeContactRatio: 0,
          facePresenceRatio: 0,
          maxNoFaceGapMs: 0,
          emotionScores: {},
          isExpressionOk: false,
          expressionCue: EXPRESSION_CUES.FACE_NOT_VISIBLE,
          exceptionType: EXCEPTION_TYPES.NO_FACE,
          fps: 0
        };

    const vadMetrics = vad && typeof vad.getMetrics === 'function'
      ? vad.getMetrics()
      : { speechStartLatencyMs: null, speechDurationMs: null };
    const avgVoiceRms = activeRmsCount > 0 ? Math.round((activeRmsSum / activeRmsCount) * 10000) / 10000 : null;
    const lowVolumeDetected = activeRmsCount > 0 && avgVoiceRms < 0.045;

    audioChunks = [];
    activeRmsSum = 0;
    activeRmsCount = 0;

    return {
      metrics: {
        ...summary,
        speechStartLatencyMs: vadMetrics.speechStartLatencyMs,
        speechDurationMs: vadMetrics.speechDurationMs,
        avgVoiceRms,
        lowVolumeDetected
      },
      audioBlob
    };
  }

  async function stopAndBuildPayload() {
    running = false;
    turnBusy = false;
    isNpcSpeaking = false;
    if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }

    currentAudioStream = null;
    const payload = await extractTurnPayload();

    if (audioContext && audioContext.state !== 'closed') {
      await audioContext.close().catch(() => {});
      audioContext = null;
      analyserNode = null;
    }

    emitTurnState('ENDED');
    return payload;
  }

  /**
   * NF1307 준수: AI 서버에서 받은 캐시 음성 배열을 볼륨 50% 이하로 순서대로 재생한다.
   * 재생 동안 VAD를 자동 일시정지(isNpcSpeaking=true)해 NPC 음성을 아동 말로 오인하지 않는다.
   */
  async function playFeedbackAudioSequence(clips = [], requestedVolume = 0.5) {
    const safeVolume = Math.min(0.5, Math.max(0, Number(requestedVolume) || 0.5));
    const list = Array.isArray(clips) ? clips : [clips];

    if (running && turnBusy) {
      emitTurnState('FEEDBACK');
    }
    isNpcSpeaking = true;
    try {
      for (const item of list) {
        const base64 = typeof item === 'string' ? item : item?.audioBase64;
        const mime = (typeof item === 'object' && item?.mimeType) ? item.mimeType : 'audio/mpeg';
        if (!base64) {
          continue;
        }
        await new Promise((resolve) => {
          const audio = new Audio(`data:${mime};base64,${base64}`);
          audio.volume = safeVolume;
          audio.onended = resolve;
          audio.onerror = resolve;
          audio.play().catch(resolve);
        });
      }
    } finally {
      isNpcSpeaking = turnBusy;
    }
  }

  return {
    preloadFaceLandmarker,
    startHandsFreeSession,
    startMeasurement: startHandsFreeSession,
    submitNow: stopAndBuildPayload,
    stopByUser: stopAndBuildPayload,
    stopCall: stopAndBuildPayload,
    stopAndBuildPayload,
    setNpcSpeaking: (speaking) => {
      isNpcSpeaking = Boolean(speaking);
    },
    isRunning: () => running,
    getTurnState: () => turnState,
    playFeedbackAudioSequence,
    playFeedbackAudio: (base64, mimeType, vol) =>
      playFeedbackAudioSequence([{ audioBase64: base64, mimeType }], vol),
    getLatestFrameMetrics: () => latestFrameMetrics,
    getVolumeLevel: () => currentVolumeLevel
  };
}
