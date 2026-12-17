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
import { flushSync } from 'react-dom';
import { assert, runScenarios } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import type { GuideScene } from '../guide/contracts';
import { guidePlayer, startScene, type GuideEvent } from '../guide/player';
import { useGuidePlayback } from '../guide/useGuidePlayback';

const scene: GuideScene = {
  key: 'limits', title: 'Compare inputs', layout: 'comparison', nodes: [{ id: 'limit', role: 'input', label: 'Limit' }],
  cues: ['Check the override.', 'Read the result.'].map((caption, index) => ({
    id: 'step-' + index, caption, basis: 'example', focus: ['limit'], edges: [], travel: [], sources: ['source'], values: [],
  })),
};

export async function run() {
  const { root, dispose } = createFixtureRoot();
  class Utterance {
    voice?: SpeechSynthesisVoice;
    onend?: () => void;
    onerror?: () => void;
    onboundary?: (event: { charIndex: number }) => void;
    constructor(readonly text: string) {}
  }
  const spoken: Utterance[] = [];
  let cancelled = 0;
  const remote = { name: 'Server', lang: 'en-US', localService: false, default: true };
  const local = { name: 'Local', lang: 'en-US', localService: true };
  const chinese = { name: 'Tingting', lang: 'zh-CN', localService: true };
  const synth = Object.assign(new EventTarget(), {
    getVoices: () => [remote, local, chinese],
    speak: (utterance: Utterance) => spoken.push(utterance),
    cancel: () => cancelled++,
  });
  // The browser is real but this suite never plays sound, even if an assertion fails.
  Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: synth });
  Object.defineProperty(window, 'SpeechSynthesisUtterance', { configurable: true, value: Utterance });
  let frame: FrameRequestCallback | undefined;
  window.requestAnimationFrame = callback => { frame = callback; return 1; };
  window.cancelAnimationFrame = () => { frame = undefined; };
  let player = startScene(scene);
  let status: ReturnType<typeof useGuidePlayback>;
  let active = true;
  let muted = false;
  function Test() {
    status = useGuidePlayback(player, dispatch, active, 1, muted);
    return null;
  }
  function dispatch(event: GuideEvent) { player = guidePlayer(player, event); root.render(<Test />); }
  function render(event: GuideEvent) { flushSync(() => dispatch(event)); }
  try {
    return await runScenarios([
      ['stays on a long spoken cue until the utterance ends', () => {
        render({ type: 'play' });
        assert(spoken[0].voice?.name === 'Local' && status.voice, 'Must choose a local voice over the default remote voice');
        flushSync(() => frame?.(performance.now() + 5000));
        flushSync(() => frame?.(performance.now() + 5300));
        assert(player.scene.cues[player.index].id === 'step-0', 'Speech was cut off');
        flushSync(() => spoken[0].onend?.());
        flushSync(() => frame?.(performance.now() + 5700));
        assert(player.index === 1 && spoken[1].text === scene.cues[1].caption, 'Second step did not start');
      }],
      ['cancels a hidden lesson and ignores late speech callbacks', () => {
        player = startScene(scene);
        render({ type: 'play' });
        const last = spoken.at(-1);
        flushSync(() => frame?.(performance.now() + 2000));
        last?.onboundary?.({ charIndex: 6 });
        const count = cancelled;
        active = false;
        flushSync(() => root.render(<Test />));
        assert(cancelled > count && !frame && player.paused === 'hidden', 'Hidden lesson kept running');
        last?.onerror?.();
        active = true;
        flushSync(() => root.render(<Test />));
        assert(!frame && status.voice, 'A stale callback restarted the lesson or marked speech unavailable');
        render({ type: 'play' });
        assert(spoken.at(-1)?.text === 'the override.', 'Resuming should start at the interrupted word');
        flushSync(() => frame?.(performance.now() + 500));
        render({ type: 'replay' });
        flushSync(() => frame?.(performance.now() + 700));
        assert(spoken.at(-1)?.text === scene.cues[0].caption, 'Replay should restart the spoken caption from the beginning');
        flushSync(() => window.dispatchEvent(new Event('blur')));
        assert(!frame && player.paused === 'hidden', 'Window blur should pause playback');
      }],
      ['runs muted replays but never advances the original position', () => {
        const count = spoken.length;
        muted = true;
        player = { ...startScene(scene), paused: 'answer', progress: 0.72, replay: { progress: 0, focus: ['limit'] } };
        flushSync(() => root.render(<Test />));
        flushSync(() => frame?.(performance.now() + 2700));
        assert(!player.replay && !frame && player.progress === 0.72 && spoken.length === count, 'A replay moved or spoke the parent cue');
      }],
      ['detects Chinese and resumes at a word in the spoken version of a code name', () => {
        muted = false;
        player = startScene({ ...scene, cues: [{ ...scene.cues[0], caption: '检查 TypeOperators 的结果。然后继续。' }] });
        render({ type: 'play' });
        const last = spoken.at(-1);
        assert(last?.voice?.name === 'Tingting' && last.text === '检查 Type Operators 的结果。然后继续。', 'Wrong Chinese voice or text');
        flushSync(() => frame?.(performance.now() + 500));
        last.onboundary?.({ charIndex: last.text.indexOf('Operators') });
        const position = player.progress;
        flushSync(() => status.narration.preview());
        const preview = spoken.at(-1);
        assert(!frame && preview?.text === '检查 Type Operators 的结果。', 'Preview advanced the clock or spoke beyond the first sentence');
        preview.onboundary?.({ charIndex: 0 });
        flushSync(() => preview.onend?.());
        assert(player.progress === position && !status.narration.previewing, 'Preview changed the playhead or did not finish');
        render({ type: 'play' });
        assert(spoken.at(-1)?.text === 'Operators 的结果。然后继续。', 'Resumed from a position in the preview or printed caption');
      }],
      ['falls back to captions and stops the clock on reduced motion', () => {
        muted = false;
        player = startScene(scene);
        render({ type: 'play' });
        const last = spoken.at(-1);
        assert(last !== undefined, 'Narration did not start');
        flushSync(() => last.onerror?.());
        assert(status.unavailable && !status.voice, 'Voice failure was hidden');
        flushSync(() => frame?.(performance.now() + 6800));
        assert(player.index === 1, 'Silent clock did not advance');
        render({ type: 'motion', reduced: true });
        assert(!frame, 'Reduced motion should require stepping');
      }],
    ]);
  }
  finally { dispose(); }
}
