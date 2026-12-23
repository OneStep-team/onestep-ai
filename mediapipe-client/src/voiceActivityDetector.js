/**
 * 한국어 발달·지적·경계선 지능 아동의 의사소통 수준(comm_level 1~3)별 차등 타이밍 테이블.
 * Java ChildLevelTimings.java와 100% 동일한 값을 유지한다.
 */
export function getLevelTimings(commLevel = 2) {
  const level = Math.max(1, Math.min(3, Number(commLevel) || 2));
  if (level === 1) {
    return {
      commLevel: 1,
      dialogueTransitionDelayMs: 3500,
      vadSilenceEndMs: 4500,
      noResponseThresholdMs: 15000,
      preSpeechBufferMs: 2000,
      minSpeechMs: 200
    };
  }
  if (level === 3) {
    return {
      commLevel: 3,
      dialogueTransitionDelayMs: 2000,
      vadSilenceEndMs: 3000,
      noResponseThresholdMs: 10000,
      preSpeechBufferMs: 2000,
      minSpeechMs: 200
    };
  }
  return {
    commLevel: 2,
    dialogueTransitionDelayMs: 2500,
    vadSilenceEndMs: 3500,
    noResponseThresholdMs: 12000,
    preSpeechBufferMs: 2000,
    minSpeechMs: 200
  };
}

/**
 * 아동 조작 없는 핸즈프리 음성 활동 감지기 (Web Audio RMS 기반 VAD).
 * - NPC 음성 재생 중(isNpcSpeaking=true)에는 에코 오인 및 무응답 카운트를 정지한다.
 * - 주변 소음을 ambientCalibrationMs(500ms) 동안 자동 보정한 뒤 발화를 감지한다.
 * - 발화 중 침묵이 comm_level별 vadSilenceEndMs(4.5s/3.5s/3.0s) 이상 이어지면 SPEECH_ENDED를 발생시킨다.
 */
export function createVoiceActivityDetector({
  commLevel = 2,
  ambientCalibrationMs = 500,
  noiseMargin = 0.025,
  minThreshold = 0.035
} = {}) {
  const timings = getLevelTimings(commLevel);

  let state = 'CALIBRATING'; // CALIBRATING | LISTENING | SPEAKING | ENDED | NO_RESPONSE
  let calibrated = false;
  let startMs = null;
  let lastMs = null;
  let listenStartMs = null;
  let ambientSum = 0;
  let ambientCount = 0;
  let threshold = minThreshold;
  let speechAccumMs = 0;
  let continuousSilenceMs = 0;
  let activeListenElapsedMs = 0;
  let speechStartLatencyMs = null;
  let speechDurationMs = 0;

  return {
    pushSample({ timestampMs = Date.now(), rms = 0, isNpcSpeaking = false } = {}) {
      if (state === 'ENDED' || state === 'NO_RESPONSE') {
        return { state, event: null, threshold, activeVoice: false };
      }

      if (isNpcSpeaking) {
        lastMs = timestampMs;
        return { state: 'PAUSED_NPC_SPEAKING', event: null, threshold, activeVoice: false };
      }

      if (startMs === null) {
        startMs = timestampMs;
      }
      const deltaMs = lastMs !== null ? Math.max(0, timestampMs - lastMs) : 0;
      lastMs = timestampMs;

      if (state === 'CALIBRATING') {
        ambientSum += Math.max(0, rms);
        ambientCount++;
        if (timestampMs - startMs >= ambientCalibrationMs) {
          const avgAmbient = ambientCount > 0 ? ambientSum / ambientCount : 0;
          threshold = Math.max(minThreshold, avgAmbient + noiseMargin);
          calibrated = true;
          state = 'LISTENING';
          listenStartMs = timestampMs;
        }
        return { state, event: null, threshold, activeVoice: false };
      }

      const activeVoice = rms >= threshold;

      if (state === 'LISTENING') {
        if (listenStartMs === null) {
          listenStartMs = timestampMs;
        }
        const stepMs = deltaMs > 0 ? deltaMs : 50;
        activeListenElapsedMs += stepMs;
        if (activeVoice) {
          speechAccumMs += stepMs;
          if (speechAccumMs >= timings.minSpeechMs) {
            state = 'SPEAKING';
            continuousSilenceMs = 0;
            speechStartLatencyMs = Math.max(0, Math.round(activeListenElapsedMs));
            speechDurationMs = speechAccumMs;
            return { state, event: 'SPEECH_STARTED', threshold, activeVoice: true };
          }
        } else {
          speechAccumMs = 0;
          if (listenStartMs !== null && activeListenElapsedMs >= timings.noResponseThresholdMs) {
            state = 'NO_RESPONSE';
            return { state, event: 'NO_RESPONSE', threshold, activeVoice: false };
          }
        }
        return { state, event: null, threshold, activeVoice };
      }

      // SPEAKING 상태: 침묵이 vadSilenceEndMs 이상 지속되면 발화 종료 판정 기점 트리거
      if (activeVoice) {
        speechDurationMs += deltaMs;
        continuousSilenceMs = 0;
      } else {
        continuousSilenceMs += deltaMs;
        if (continuousSilenceMs >= timings.vadSilenceEndMs) {
          state = 'ENDED';
          return { state, event: 'SPEECH_ENDED', threshold, activeVoice: false };
        }
      }
      return { state, event: null, threshold, activeVoice };
    },

    reset() {
      state = 'CALIBRATING';
      calibrated = false;
      startMs = null;
      lastMs = null;
      listenStartMs = null;
      ambientSum = 0;
      ambientCount = 0;
      threshold = minThreshold;
      speechAccumMs = 0;
      continuousSilenceMs = 0;
      activeListenElapsedMs = 0;
      speechStartLatencyMs = null;
      speechDurationMs = 0;
    },

    resetForNextTurn() {
      state = calibrated ? 'LISTENING' : 'CALIBRATING';
      if (!calibrated) {
        startMs = null;
        ambientSum = 0;
        ambientCount = 0;
        threshold = minThreshold;
      }
      lastMs = null;
      listenStartMs = null;
      speechAccumMs = 0;
      continuousSilenceMs = 0;
      activeListenElapsedMs = 0;
      speechStartLatencyMs = null;
      speechDurationMs = 0;
    },

    getState: () => state,
    getThreshold: () => threshold,
    getTimings: () => timings,
    getMetrics: () => ({
      speechStartLatencyMs,
      speechDurationMs: speechDurationMs > 0 ? Math.round(speechDurationMs) : null
    })
  };
}
