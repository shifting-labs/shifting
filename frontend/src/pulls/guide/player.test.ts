/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { describe, expect, it } from 'vitest';
import { parseGuideView, type GuideCue, type GuideExchange, type GuideLesson, type GuideScene } from './contracts';
import { guideFrame, guideMoment, guidePlayer, lastOpenIdea, resumeGuide, startScene, type GuidePlayer } from './player';

const cue: GuideCue = {
  id: 'lookup', title: 'Which setting wins', caption: 'Follow both settings.', basis: 'example', sources: ['file'],
  values: [{ node: 'limit', text: '20' }], focus: ['limit'], travel: ['read', 'override'],
  edges: [{ id: 'read', from: 'default', to: 'limit' }, { id: 'override', from: 'custom', to: 'limit' }],
  predict: {
    question: 'If set to 8, what value wins?', expected: 'eight',
    choices: [{ id: 'eight', label: '8', feedback: 'The override wins.' }, { id: 'twenty', label: '20', feedback: 'An explicit setting has priority.' }],
  },
};
const scene: GuideScene = {
  key: 'setting', title: 'Compare settings', layout: 'comparison',
  nodes: [{ id: 'default', role: 'input', label: 'Default' }, { id: 'custom', role: 'input', label: 'Custom' }, { id: 'limit', role: 'output', label: 'Limit' }],
  cues: [cue, { ...cue, id: 'apply', caption: 'An override wins.', predict: undefined, values: [{ node: 'limit', text: '8' }] }],
};
const lesson: GuideLesson = {
  head: 'abc', base: null, question: scene.title, chapters: [{ key: scene.key, title: scene.title }], scenes: [scene],
  evidence: [{ id: 'file', kind: 'code', path: 'config', startLine: 2, endLine: 2, excerpt: 'limit = 20' }],
  gaps: [], exchanges: [], notes: [], recall: '', moment: null, earlier: null,
};

function tick(player: GuidePlayer, elapsedMs: number): GuidePlayer {
  return guidePlayer(player, { type: 'tick', elapsedMs, speed: 1, voice: false });
}

function reply(player: GuidePlayer, id: string, detour?: GuideScene): GuideExchange {
  return {
    id, thread: 'thread', moment: guideMoment(player), question: 'Why?', answer: 'Trace the override.', action: detour ? 'detour' : 'replay',
    sources: ['file'], focus: ['override'], scene: detour ?? null, takeaway: 'Explicit settings win.',
  };
}

const interrupted = guidePlayer(tick(guidePlayer(startScene(scene), { type: 'play' }), 4680), { type: 'select', anchor: { selected: 'override' } });

describe('PR Guide playback', () => {
  it('holds an exact frame during a question and replays just the requested edge', () => {
    const original = guideMoment(interrupted);
    expect(original).toEqual({ scene: 'setting', cue: 'lookup', progress: 0.72, selected: 'override' });
    const ask = guidePlayer(interrupted, { type: 'ask', requestId: 'first' });
    expect(tick(ask, 10000)).toBe(ask);
    const replay = guidePlayer(ask, { type: 'reply', exchange: reply(ask, 'first') });
    expect(guideFrame(tick(replay, 500), false)).toMatchObject({ focus: ['override'], travel: ['override'], motion: 0.5 });
    expect(tick(replay, 2599).replay).toBeDefined();
    const finished = tick(replay, 2600);
    expect(finished.replay).toBeUndefined();
    expect(finished.paused).toBe('answer');
    expect(guideMoment(finished)).toEqual(original);
  });

  it('returns from nested questions after reopening, preserving diagram and code anchors', () => {
    const first = reply(interrupted, 'first', { ...scene, key: 'alternative' });
    const detour = guidePlayer(guidePlayer(interrupted, { type: 'ask', requestId: first.id }), { type: 'reply', exchange: first });
    expect(detour.scene.key).toBe('alternative');
    const point = guidePlayer(detour, { type: 'select', anchor: { source: 'file', line: 2 } });
    const replay = guidePlayer(guidePlayer(point, { type: 'ask', requestId: 'why' }), { type: 'reply', exchange: reply(point, 'why') });
    expect(guideMoment(guidePlayer(replay, { type: 'back' }))).toEqual(guideMoment(point));
    const second = reply(point, 'second', { ...scene, key: 'detail' });
    const inner = guidePlayer(guidePlayer(point, { type: 'ask', requestId: second.id }), { type: 'reply', exchange: second });
    const saved = { ...lesson, exchanges: [first, second], moment: guideMoment(inner) };
    const view = parseGuideView({ version: 2, lesson: saved, running: null, failure: null });
    if (!view.lesson) throw new Error('Missing guide');
    expect(view.lesson).toEqual(saved);
    for (const active of [inner, resumeGuide(view.lesson)]) {
      expect(active.scene.key).toBe('detail');
      const prior = guidePlayer(active, { type: 'back' });
      expect(guideMoment(prior)).toEqual(second.moment);
      const restored = guidePlayer(prior, { type: 'back' });
      expect(guideMoment(restored)).toEqual(first.moment);
      expect(tick(restored, 9000)).toBe(restored);
    }
  });

  it('does not let a late reply or timer interrupt another question or a hidden tab', () => {
    const first = guidePlayer(interrupted, { type: 'ask', requestId: 'a' });
    const second = guidePlayer(first, { type: 'ask', requestId: 'b' });
    expect(guidePlayer(second, { type: 'reply', exchange: reply(first, 'a') })).toBe(second);
    const hidden = guidePlayer(second, { type: 'pause', reason: 'hidden' });
    expect(guidePlayer(hidden, { type: 'reply', exchange: reply(second, 'b') })).toBe(hidden);
    expect(tick(hidden, 9000)).toBe(hidden);
    expect(guidePlayer(hidden, { type: 'play' }).progress).toBe(0.72);
  });

  it('waits at the prediction even on a long tick or Next, shows feedback and keeps the choice when stepping back', () => {
    const playing = guidePlayer(startScene(scene), { type: 'play' });
    const gate = guidePlayer(playing, { type: 'tick', speed: 1.25, elapsedMs: 4160, voice: true });
    expect(guideFrame(gate, true).prediction).toEqual(cue.predict);
    expect(guidePlayer(gate, { type: 'step', direction: 1 }).index).toBe(0);
    expect(guidePlayer(gate, { type: 'predict', choice: 'absent' })).toBe(gate);
    const feedback = guidePlayer(gate, { type: 'predict', choice: 'twenty' });
    expect(guideFrame(feedback, true).feedback).toBe('An explicit setting has priority.');
    expect(guideMoment(resumeGuide({ ...lesson, moment: guideMoment(feedback) })).choice).toBe('twenty');
    const next = guidePlayer(feedback, { type: 'play' });
    expect(guideFrame(next, true).previous).toEqual(cue);
    const end = tick(next, 9000);
    expect(guideFrame(end, false).end).toBe(true);
    expect(end.paused).toBe('end');
    expect(guideMoment(guidePlayer(end, { type: 'step', direction: -1 })).choice).toBe('twenty');
  });

  it('goes to any idea but none behind an unanswered prediction', () => {
    const player = startScene(scene);
    expect(lastOpenIdea(player)).toBe(0);
    expect(guidePlayer(player, { type: 'idea', index: 1 })).toMatchObject({ index: 0, progress: 1, paused: 'step' });
    const answered = guidePlayer(guidePlayer(player, { type: 'idea', index: 0 }), { type: 'predict', choice: 'eight' });
    expect(lastOpenIdea(answered)).toBe(1);
    expect(guidePlayer(answered, { type: 'idea', index: 9 }).index).toBe(1);
    expect(guidePlayer(answered, { type: 'idea', index: -1 }).index).toBe(0);
    // A guide resumed after its prediction has no record of the answer, and still shows what came after it.
    const resumed = resumeGuide({ ...lesson, moment: { scene: 'setting', cue: 'apply', progress: 1 } });
    expect(lastOpenIdea(resumed)).toBe(1);
  });

  it('steps through complete frames with reduced motion and no timer', () => {
    const player = startScene(scene, true);
    expect(guideFrame(player, false)).toMatchObject({ motion: 1, prediction: cue.predict });
    expect(tick(guidePlayer(player, { type: 'play' }), 13000)).toBe(player);
    const feedback = guidePlayer(player, { type: 'predict', choice: 'eight' });
    const next = guidePlayer(feedback, { type: 'step', direction: 1 });
    expect(guideFrame(next, false)).toMatchObject({ motion: 1, end: true, cue: { id: 'apply' } });
  });

  it('rejects malformed scenes, unsupported claims and invalid return points', () => {
    const parse = (scenes: unknown[], moment: unknown = null) => parseGuideView({ version: 1, lesson: { ...lesson, scenes, moment } });
    expect(() => parse([])).toThrow('Empty guide lesson');
    expect(() => parse([{ ...scene, cues: [] }])).toThrow('Empty guide scene');
    expect(() => parse([{ ...scene, cues: [{ ...cue, basis: 'observed' }] }])).toThrow('Malformed cue basis');
    expect(() => parse([scene], { ...guideMoment(interrupted), progress: 2 })).toThrow('Malformed guide progress');
  });
});
