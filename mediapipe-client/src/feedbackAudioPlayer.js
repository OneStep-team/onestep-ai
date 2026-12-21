import { EXPRESSION_CUE_TEXTS } from './types.js';

/**
 * 피드백 MP3(Typecast coachingPack) 우선 재생 + ko-KR 브라우저 speechSynthesis 폴백 재생기.
 * - 모든 출력 볼륨을 50% 이하(NF1307)로 강제 제한한다.
 * - stop() 호출 시 대기 중인 <audio>/speechSynthesis Promise를 즉시 resolve하여 멈춤을 방지한다.
 */
export function createFeedbackAudioPlayer() {
  let coachingPackClips = [];
  let activeAudioElement = null;
  let activeSpeechFinish = null;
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
    if (canUseSpeechSynthesis()) {
      try {
        globalThis.speechSynthesis.cancel?.();
      } catch {
        // ignore synthesis cancel errors
      }
    }
    if (activeSpeechFinish) {
      const finish = activeSpeechFinish;
      activeSpeechFinish = null;
      finish();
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
        if (activeSpeechFinish === done) {
          activeSpeechFinish = null;
        }
        if (timerId !== null) {
          clearTimeout(timerId);
          timerId = null;
        }
        resolve();
      };
      activeSpeechFinish = done;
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

  async function playSequence(
    clips = [],
    requestedVolume = 0.5,
    { fallbackToSpeechSynthesis = true, shouldContinue = () => true } = {}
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
        const text = typeof item === 'object' ? item?.text : '';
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
              if (activeSpeechFinish === finish) {
                activeSpeechFinish = null;
              }
              resolve();
            };
            activeSpeechFinish = finish;
            audio.onended = finish;
            audio.onerror = finish;
            try {
              Promise.resolve(audio.play()).catch(finish);
            } catch {
              finish();
            }
          });
        } else if (fallbackToSpeechSynthesis && text) {
          await speakTextWithBrowserTts(text, safeVolume);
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
