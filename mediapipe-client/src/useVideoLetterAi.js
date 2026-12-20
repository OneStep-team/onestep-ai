import { createSessionTracker } from './eyeContactTracker.js';
import { createVoiceActivityDetector, getLevelTimings } from './voiceActivityDetector.js';
import { calibrateNeutralBaseline, isRestingNeutralFrame } from './emotionClassifier.js';
import { EXCEPTION_TYPES, EXPRESSION_CUES, EXPRESSION_CUE_TEXTS } from './types.js';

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
  let sessionSeq = 0;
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
  let coachingPackClips = [];
  let activeAudioElement = null;
  let liveCoachingPendingCue = null;
  let liveCoachingPendingSinceMs = null;
  let lastLiveCoachingSpokenMs = -Infinity;
  let liveHintsSpokenInTurn = 0;
  let isLiveCoachingPlaying = false;

  function resolveAudioFilename(mimeType = '') {
    const lower = String(mimeType || '').toLowerCase();
    if (lower.includes('mp4') || lower.includes('m4a')) {
      return 'speech.mp4';
    }
    if (lower.includes('ogg')) {
      return 'speech.ogg';
    }
    if (lower.includes('wav')) {
      return 'speech.wav';
    }
    if (lower.includes('mpeg') || lower.includes('mp3')) {
      return 'speech.mp3';
    }
    return 'speech.webm';
  }

  function setCoachingPack(clips = []) {
    coachingPackClips = Array.isArray(clips)
      ? clips.filter((c) => c && typeof c === 'object')
      : [];
  }

  function resetLiveCoachingTurnState() {
    liveCoachingPendingCue = null;
    liveCoachingPendingSinceMs = null;
    liveHintsSpokenInTurn = 0;
    isLiveCoachingPlaying = false;
  }

  function findCoachingClip(cueOrText) {
    const raw = typeof cueOrText === 'string' ? cueOrText.trim() : '';
    if (!raw) {
      return null;
    }
    const targetText = EXPRESSION_CUE_TEXTS[raw] || raw;
    const matched = coachingPackClips.find(
      (c) => typeof c.text === 'string' && c.text.trim() === targetText && c.audioBase64
    );
    if (matched) {
      return matched;
    }
    return {
      kind: 'LIVE_FEEDBACK',
      text: targetText,
      audioBase64: null,
      mimeType: 'audio/mpeg'
    };
  }

  function canUseSpeechSynthesis() {
    return (
      typeof globalThis !== 'undefined' &&
      Boolean(globalThis.speechSynthesis) &&
      typeof globalThis.SpeechSynthesisUtterance === 'function'
    );
  }

  function hasPlayableTtsSource(clip, fallbackToSpeechSynthesis = true) {
    if (!clip) {
      return false;
    }
    if (clip.audioBase64 && typeof Audio !== 'undefined') {
      return true;
    }
    return Boolean(fallbackToSpeechSynthesis && clip.text && canUseSpeechSynthesis());
  }

  function stopActiveSpeech() {
    if (activeAudioElement) {
      const el = activeAudioElement;
      activeAudioElement = null;
      try {
        el.pause?.();
      } catch {
        // ignore audio pause errors
      }
      el.onended = null;
      el.onerror = null;
    }
    if (canUseSpeechSynthesis()) {
      try {
        globalThis.speechSynthesis.cancel?.();
      } catch {
        // ignore synthesis cancel errors
      }
    }
  }

  function speakTextWithBrowserTts(text, safeVolume) {
    const content = typeof text === 'string' ? text.trim() : '';
    if (!content || !canUseSpeechSynthesis()) {
      return Promise.resolve();
    }
    return new Promise((resolve) => {
      let settled = false;
      let timerId = null;
      const done = () => {
        if (settled) {
          return;
        }
        settled = true;
        if (timerId !== null) {
          clearTimeout(timerId);
          timerId = null;
        }
        resolve();
      };
      try {
        globalThis.speechSynthesis.cancel?.();
        const utterance = new globalThis.SpeechSynthesisUtterance(content);
        utterance.lang = 'ko-KR';
        utterance.volume = safeVolume;
        utterance.rate = 0.95;
        utterance.pitch = 1.05;
        utterance.onend = done;
        utterance.onerror = done;
        const timeoutMs = Math.max(4000, content.length * 250);
        timerId = setTimeout(done, timeoutMs);
        timerId?.unref?.();
        globalThis.speechSynthesis.speak(utterance);
      } catch {
        done();
      }
    });
  }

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
    let recorderStream = stream;
    if (typeof stream.getAudioTracks === 'function' && typeof MediaStream !== 'undefined') {
      const audioTracks = stream.getAudioTracks();
      if (audioTracks.length > 0) {
        recorderStream = new MediaStream(audioTracks);
      }
    }
    const recorder = new MediaRecorder(recorderStream);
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

  function resumeListening(recalibrate) {
    if (recalibrate) {
      vad.reset();
    } else {
      vad.resetForNextTurn();
    }
    tracker.reset();
    audioChunks = [];
    activeRmsSum = 0;
    activeRmsCount = 0;
    resetLiveCoachingTurnState();
    startRecorder(currentAudioStream);
    isNpcSpeaking = false;
    turnBusy = false;
    emitTurnState(recalibrate ? 'CALIBRATING' : 'LISTENING');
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
    coachingPack = null,
    liveVoiceCoaching = true,
    liveCoachingHoldMs = 2000,
    liveCoachingCooldownMs = 8000,
    liveCoachingMaxPerTurn = 2,
    liveCoachingVolume = 0.45,
    fallbackToSpeechSynthesis = true,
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
    const autoCalibrateBaseline = !neutralBaseline || Object.keys(neutralBaseline).length === 0;
    const calibrationSamples = [];
    let baselineApplied = false;
    currentAudioStream = audioStream;
    audioChunks = [];
    activeRmsSum = 0;
    activeRmsCount = 0;
    if (Array.isArray(coachingPack)) {
      setCoachingPack(coachingPack);
    }
    resetLiveCoachingTurnState();
    lastLiveCoachingSpokenMs = -Infinity;
    turnBusy = false;
    isNpcSpeaking = false;
    turnStateListener = onTurnStateChange;
    const mySeq = ++sessionSeq;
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
      if (!running || mySeq !== sessionSeq || !videoElement) {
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
            if (autoCalibrateBaseline && !baselineApplied) {
              baselineApplied = true;
              if (calibrationSamples.length >= 3) {
                tracker.setNeutralBaseline(calibrateNeutralBaseline(calibrationSamples));
              }
            }
            emitTurnState('LISTENING');
          }
          if (!isNpcSpeaking && vadResult.state === 'SPEAKING') {
            if (vadResult.activeVoice) {
              tracker.markSpeechActive(nowMs);
            }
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
            if (!running || mySeq !== sessionSeq) {
              return;
            }
            rafId = requestAnimationFrame(tick);
            try {
              const cbResult = typeof onAutoSpeechEnded === 'function'
                ? await onAutoSpeechEnded(payload)
                : null;
              if (!running || mySeq !== sessionSeq) {
                return;
              }
              if (shouldEndCall(cbResult)) {
                await stopAndBuildPayload();
                return;
              }
              resumeListening(false);
            } catch (err) {
              if (running && mySeq === sessionSeq) {
                resumeListening(false);
              }
              throw err;
            }
            return;
          } else if (vadResult.event === 'NO_RESPONSE') {
            turnBusy = true;
            isNpcSpeaking = true;
            const rawSummary = tracker.summarize({ audioDetected: false });
            const summary = {
              ...rawSummary,
              exceptionType: rawSummary.exceptionType === EXCEPTION_TYPES.NO_FACE
                ? EXCEPTION_TYPES.NO_FACE
                : EXCEPTION_TYPES.NO_RESPONSE
            };
            discardActiveRecorder();
            audioChunks = [];
            activeRmsSum = 0;
            activeRmsCount = 0;
            rafId = requestAnimationFrame(tick);
            try {
              const noRespResult = typeof onNoResponse === 'function'
                ? await onNoResponse(summary)
                : null;
              if (!running || mySeq !== sessionSeq) {
                return;
              }
              if (shouldEndCall(noRespResult)) {
                await stopAndBuildPayload();
                return;
              }
              resumeListening(true);
            } catch (err) {
              if (running && mySeq === sessionSeq) {
                resumeListening(true);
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

        if (
          autoCalibrateBaseline &&
          !baselineApplied &&
          turnState === 'CALIBRATING' &&
          faceDetected &&
          blendshapes &&
          calibrationSamples.length < 15 &&
          isRestingNeutralFrame(blendshapes)
        ) {
          calibrationSamples.push(blendshapes);
        }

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

        if (
          liveVoiceCoaching &&
          running &&
          mySeq === sessionSeq &&
          !turnBusy &&
          !isNpcSpeaking &&
          !isLiveCoachingPlaying &&
          turnState === 'LISTENING' &&
          liveHintsSpokenInTurn < liveCoachingMaxPerTurn
        ) {
          let activeCue = null;
          if (!latestFrameMetrics.faceDetected && latestFrameMetrics.noFaceAlert) {
            activeCue = EXPRESSION_CUES.FACE_NOT_VISIBLE;
          } else if (
            latestFrameMetrics.faceDetected &&
            !latestFrameMetrics.isExpressionOk &&
            latestFrameMetrics.expressionCue &&
            latestFrameMetrics.expressionCue !== EXPRESSION_CUES.NONE
          ) {
            activeCue = latestFrameMetrics.expressionCue;
          }

          if (!activeCue) {
            liveCoachingPendingCue = null;
            liveCoachingPendingSinceMs = null;
          } else {
            if (liveCoachingPendingCue !== activeCue) {
              liveCoachingPendingCue = activeCue;
              liveCoachingPendingSinceMs = nowMs;
            }
            const heldMs = nowMs - (liveCoachingPendingSinceMs ?? nowMs);
            const cooledDown = (nowMs - lastLiveCoachingSpokenMs) >= liveCoachingCooldownMs;
            if (heldMs >= liveCoachingHoldMs && cooledDown) {
              const clip = findCoachingClip(activeCue);
              if (hasPlayableTtsSource(clip, fallbackToSpeechSynthesis)) {
                isLiveCoachingPlaying = true;
                isNpcSpeaking = true;
                liveHintsSpokenInTurn++;
                lastLiveCoachingSpokenMs = nowMs;
                liveCoachingPendingCue = null;
                liveCoachingPendingSinceMs = null;
                playFeedbackAudioSequence([clip], liveCoachingVolume, { fallbackToSpeechSynthesis })
                  .catch(() => {})
                  .finally(() => {
                    if (mySeq === sessionSeq) {
                      isLiveCoachingPlaying = false;
                      isNpcSpeaking = turnBusy;
                    }
                  });
              }
            }
          }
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
      audioBlob,
      audioFilename: audioBlob ? resolveAudioFilename(audioBlob.type) : null
    };
  }

  async function stopAndBuildPayload() {
    sessionSeq++;
    running = false;
    turnBusy = false;
    isNpcSpeaking = false;
    resetLiveCoachingTurnState();
    stopActiveSpeech();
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
  async function playFeedbackAudioSequence(clips = [], requestedVolume = 0.5, options = {}) {
    const safeVolume = Math.min(0.5, Math.max(0, Number(requestedVolume) || 0.5));
    const list = Array.isArray(clips) ? clips : [clips];
    const fallbackToSpeechSynthesis = options.fallbackToSpeechSynthesis !== false;
    const playSeq = sessionSeq;

    if (running && turnBusy) {
      emitTurnState('FEEDBACK');
    }
    isNpcSpeaking = true;
    try {
      for (const item of list) {
        if (playSeq !== sessionSeq) {
          break;
        }
        const base64 = typeof item === 'string' ? item : item?.audioBase64;
        const mime = (typeof item === 'object' && item?.mimeType) ? item.mimeType : 'audio/mpeg';
        const text = typeof item === 'object' ? item?.text : '';
        if (base64 && typeof Audio !== 'undefined') {
          await new Promise((resolve) => {
            const audio = new Audio(`data:${mime};base64,${base64}`);
            activeAudioElement = audio;
            audio.volume = safeVolume;
            const finish = () => {
              if (activeAudioElement === audio) {
                activeAudioElement = null;
              }
              resolve();
            };
            audio.onended = finish;
            audio.onerror = finish;
            audio.play().catch(finish);
          });
        } else if (fallbackToSpeechSynthesis && text) {
          await speakTextWithBrowserTts(text, safeVolume);
        }
      }
    } finally {
      if (playSeq === sessionSeq) {
        isNpcSpeaking = turnBusy;
      }
    }
  }

  async function speakFeedback(textOrCue, options = {}) {
    const {
      volume = 0.45,
      fallbackToSpeechSynthesis = true,
      force = false
    } = options;
    if (!force && (isNpcSpeaking || isLiveCoachingPlaying)) {
      return false;
    }
    const clip = findCoachingClip(textOrCue);
    if (!hasPlayableTtsSource(clip, fallbackToSpeechSynthesis)) {
      return false;
    }
    if (force) {
      stopActiveSpeech();
    }
    const playSeq = sessionSeq;
    isLiveCoachingPlaying = true;
    try {
      await playFeedbackAudioSequence([clip], volume, { fallbackToSpeechSynthesis });
      return true;
    } finally {
      if (playSeq === sessionSeq) {
        isLiveCoachingPlaying = false;
      }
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
    setCoachingPack,
    speakFeedback,
    stopFeedbackAudio: stopActiveSpeech,
    getLatestFrameMetrics: () => latestFrameMetrics,
    getVolumeLevel: () => currentVolumeLevel
  };
}
