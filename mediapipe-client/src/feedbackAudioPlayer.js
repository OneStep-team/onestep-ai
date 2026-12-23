import { EXPRESSION_CUE_TEXTS } from './types.js';

/**
 * 피드백 MP3(Typecast) 재생기. 음성이 없는 클립은 건너뛰며 브라우저 내장 음성으로 대신 읽지 않는다.
 * - 모든 출력 볼륨을 50% 이하(NF1307)로 강제 제한한다.
 * - stop() 호출 시 대기 중인 <audio> Promise를 즉시 resolve하여 멈춤을 방지한다.
 */
export function createFeedbackAudioPlayer() {
  let coachingPackClips = [];
  let activeAudioElement = null;
  let activeAudioFinish = null;
  let playbackSeq = 0;
  let playing = false;

  function setCoachingPack(clips = []) {
    coachingPackClips = Array.isArray(clips)
      ? clips.filter((c) => c && typeof c === 'object')
      : [];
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

  function hasPlayableTtsSource(clip) {
    return Boolean(clip?.audioBase64) && typeof Audio !== 'undefined';
  }

  function stop() {
    playbackSeq++;
    playing = false;
    if (activeAudioElement) {
      const el = activeAudioElement;
      activeAudioElement = null;
      el.onended = null;
      el.onerror = null;
      try {
        el.pause?.();
      } catch {
        // ignore audio pause errors
      }
    }
    if (activeAudioFinish) {
      const finish = activeAudioFinish;
      activeAudioFinish = null;
      finish();
    }
  }

  async function playSequence(
    clips = [],
    requestedVolume = 0.5,
    { shouldContinue = () => true } = {}
  ) {
    const parsedVolume = requestedVolume == null || requestedVolume === '' ? NaN : Number(requestedVolume);
    const safeVolume = Number.isFinite(parsedVolume) ? Math.min(0.5, Math.max(0, parsedVolume)) : 0.5;
    const list = Array.isArray(clips) ? clips : [clips];
    const mySeq = ++playbackSeq;
    playing = true;

    try {
      for (const item of list) {
        if (mySeq !== playbackSeq || !shouldContinue()) {
          break;
        }
        const base64 = typeof item === 'string' ? item : item?.audioBase64;
        const mime = (typeof item === 'object' && item?.mimeType) ? item.mimeType : 'audio/mpeg';
        if (base64 && typeof Audio !== 'undefined') {
          await new Promise((resolve) => {
            let settled = false;
            const audio = new Audio(`data:${mime};base64,${base64}`);
            activeAudioElement = audio;
            audio.volume = safeVolume;
            const finish = () => {
              if (settled) {
                return;
              }
              settled = true;
              if (activeAudioElement === audio) {
                activeAudioElement = null;
              }
              if (activeAudioFinish === finish) {
                activeAudioFinish = null;
              }
              resolve();
            };
            activeAudioFinish = finish;
            audio.onended = finish;
            audio.onerror = finish;
            try {
              Promise.resolve(audio.play()).catch(finish);
            } catch {
              finish();
            }
          });
        }
      }
    } finally {
      if (mySeq === playbackSeq) {
        playing = false;
      }
    }
  }

  return {
    setCoachingPack,
    findCoachingClip,
    hasPlayableTtsSource,
    playSequence,
    stop,
    isPlaying: () => playing
  };
}
