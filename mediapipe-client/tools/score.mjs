/**
 * measure.html이 남긴 숫자로 표정 인식률을 계산한다. 서비스와 같은 판정기(createSessionTracker)를 쓴다.
 * 여러 사람 합산: node tools/score.mjs [--src <판정 코드 폴더>] 파일1.json 파일2.json ...
 */
export const EMOTION_LABELS = { HAPPY: '기쁨', SAD: '슬픔', ANGRY: '화남', SURPRISED: '놀람', NEUTRAL: '평온' };

export async function scorePerson(person, srcBase) {
  const { calibrateNeutralBaseline, isRestingNeutralFrame } = await import(new URL('emotionClassifier.js', new URL(srcBase, import.meta.url)));
  const { createSessionTracker } = await import(new URL('eyeContactTracker.js', new URL(srcBase, import.meta.url)));
  const rest = person.rest.map((f) => f.b).filter((b) => b && isRestingNeutralFrame(b));
  const baseline = rest.length >= 3 ? calibrateNeutralBaseline(rest) : {};
  const judge = (trial, targetEmotion) => {
    const tracker = createSessionTracker({ targetEmotion, neutralBaseline: baseline });
    for (const f of trial.frames) {
      if (trial.speaking) tracker.markSpeechActive(f.t);
      tracker.pushFrame({ timestampMs: f.t, faceDetected: Boolean(f.b), blendshapes: f.b, landmarks: null });
    }
    return tracker.summarize({ audioDetected: trial.speaking });
  };
  const rows = person.trials.map((trial) => ({
    emotion: trial.emotion,
    speaking: trial.speaking,
    // 지은 표정을 목표로 했을 때 통과했는가
    passed: judge(trial, trial.emotion).isExpressionOk,
    // 다른 표정이 목표였는데도 통과한 횟수(너무 너그러운지 확인)
    wrongPasses: Object.keys(EMOTION_LABELS).filter((e) => e !== trial.emotion && judge(trial, e).isExpressionOk).length
  }));
  return { rows, calibrated: rest.length >= 3 };
}

export function summarize(rows) {
  const rate = (list) => (list.length ? Math.round((list.filter((r) => r.passed).length / list.length) * 100) : null);
  const line = (label, list) => ({
    label,
    count: list.length,
    all: rate(list),
    quiet: rate(list.filter((r) => !r.speaking)),
    speaking: rate(list.filter((r) => r.speaking)),
    wrong: list.length ? Math.round((list.reduce((s, r) => s + r.wrongPasses, 0) / (list.length * 4)) * 100) : null
  });
  return [...Object.entries(EMOTION_LABELS).map(([e, label]) => line(label, rows.filter((r) => r.emotion === e))), line('전체', rows)];
}

export function toTable({ rows, calibrated }) {
  const cell = (v) => `<td>${v === null ? '-' : `${v}%`}</td>`;
  return `${calibrated ? '' : '<p>평소 얼굴을 충분히 읽지 못해 보정 없이 계산했어요.</p>'}<table><tr><th>표정</th><th>횟수</th><th>인식률</th><th>가만히</th><th>말하면서</th><th>다른 표정을 잘못 통과</th></tr>${
    summarize(rows).map((l) => `<tr><th>${l.label}</th><td>${l.count}</td>${cell(l.all)}${cell(l.quiet)}${cell(l.speaking)}${cell(l.wrong)}</tr>`).join('')}</table>`;
}

if (typeof process !== 'undefined' && process.argv?.[1]?.endsWith('score.mjs')) {
  const { readFile } = await import('node:fs/promises');
  const { pathToFileURL } = await import('node:url');
  const { resolve } = await import('node:path');
  const args = process.argv.slice(2);
  const at = args.indexOf('--src');
  const src = at >= 0 ? `${pathToFileURL(resolve(args.splice(at, 2)[1])).href}/` : '../src/';
  const people = await Promise.all(args.map(async (f) => scorePerson(JSON.parse(await readFile(f, 'utf8')), src)));
  console.log(`${people.length}명, 평소 얼굴 보정된 사람 ${people.filter((p) => p.calibrated).length}명`);
  console.table(summarize(people.flatMap((p) => p.rows)));
}
