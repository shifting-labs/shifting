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
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import type { Bridge } from '../../types';
import { parseGuideView, type GuideCue, type GuideLesson, type GuideRecall, type GuideRequest, type GuideScene, type GuideView } from '../guide/contracts';
import PullBrief from '../PullBrief';
import '../../css/base.css';
import '../../css/pulls.css';
import '../../css/home-cards.css';
import '../../css/review-summary.css';
import '../../css/tailwind.css';

const cue: GuideCue = {
  id: 'read', caption: 'Compare the submitted value with the limit.', basis: 'code', sources: ['source'],
  values: [{ node: 'value', text: '4' }], edges: [{ id: 'route', from: 'value', to: 'check', label: 'Compare' }],
  focus: ['value'], travel: ['route'],
};
const scene: GuideScene = {
  key: 'bounds', title: 'Trace the boundary', layout: 'flow',
  nodes: [{ id: 'value', role: 'input', label: 'Value' }, { id: 'check', role: 'decision', label: 'Limit' }],
  cues: [cue, {
    ...cue, id: 'compare', caption: 'The limit is four.', focus: ['check'],
    predict: { question: 'Will four pass?', choices: [
      { id: 'yes', label: 'Yes', feedback: 'Equality fails a strict comparison.' },
      { id: 'no', label: 'No', feedback: 'Only lower values pass.' },
    ], expected: 'no' },
  }, { ...cue, id: 'result', caption: 'The handler rejects the value.' }],
};
const detour: GuideScene = {
  ...scene, key: 'equality', title: 'Try equality', layout: 'comparison',
  cues: [{ ...cue, id: 'example', caption: 'Three passes. Four fails.', basis: 'example' }],
};
const checks: GuideScene = { ...scene, key: 'checks', title: 'Review the tests', cues: [cue] };
const lesson: GuideLesson = {
  head: 'a'.repeat(40), base: 'b'.repeat(40), question: 'Which inputs pass?',
  chapters: [scene, checks].map(({ key, title }) => ({ key, title })), scenes: [scene],
  evidence: [{ id: 'source', path: 'src/limit.ts', kind: 'code', startLine: 7, endLine: 8, excerpt: 'const limit = 4;\nreturn value < limit;' }],
  gaps: [], exchanges: [], notes: [], recall: 'The limit is exclusive.', moment: null,
};

export async function run() {
  const { host, root, dispose } = createFixtureRoot();
  const previous = window.bridge;
  const requests: GuideRequest[] = [];
  const saved: GuideRecall[] = [];
  let view: GuideView;
  let number = 0;
  const bridge = {
    getBrief: async () => ({ artifactId: null, writingSince: null, failure: null, pages: [] }),
    getBriefRules: async () => ({ everywhere: '', repository: '', builtIn: [] }),
    getGuide: async () => parseGuideView(view),
    startGuide: async (subject, request) => {
      assert(subject.head === lesson.head && subject.number === number, 'Wrong pull request or head');
      assert(request.version === view.version, 'Stale lesson request');
      requests.push(request);
      let next = view.lesson ?? lesson;
      if (request.action === 'teach') {
        assert(request.chapter === checks.key, 'Wrong chapter');
        next = { ...next, scenes: [...next.scenes, checks] };
      }
      if (request.action === 'ask') {
        const branch = request.moment.selected === 'check';
        next = { ...next, moment: request.moment, exchanges: [...next.exchanges, {
          id: request.requestId, moment: request.moment, thread: request.thread ?? request.requestId, question: request.question,
          answer: 'Equality is rejected.', takeaway: 'Check equal inputs.', action: branch ? 'detour' : 'answer',
          scene: branch ? detour : null, focus: ['check'], sources: ['source'],
        }] };
      }
      const prior = view;
      view = { ...view, lesson: next, version: view.version + 1 };
      // A fresh lesson crosses the same running-job poll boundary as real generation.
      return parseGuideView(request.action === 'open' ? { ...prior, running: request.requestId } : view);
    },
    saveGuideRecall: async (_subject, memory) => {
      assert(view.lesson && memory.version === view.version, 'Saved against the wrong version');
      saved.push(memory);
      const { notes, moment } = view.lesson;
      view = { ...view, version: view.version + 1, lesson: { ...view.lesson, recall: memory.recall, notes: memory.notes ?? notes, moment: memory.moment ?? moment } };
      return parseGuideView(view);
    },
  } satisfies Partial<Bridge>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: undefined });
  const click = (label: string) => flushSync(() => button(label, host).click());
  const press = (selector: string) => flushSync(() => element<HTMLButtonElement>(selector, host).click());
  const type = (text: string) => flushSync(() => changeInput(element<HTMLTextAreaElement>('.pg-drawer textarea', host), text));
  const mount = async (state: 'new' | 'ready' | 'stale' = 'ready', content = lesson) => {
    flushSync(() => root.render(null));
    view = { version: state === 'ready' ? 1 : 0, lesson: state === 'new' ? null : content, failure: null, running: null };
    number++;
    requests.length = 0;
    saved.length = 0;
    host.style.cssText = 'display:flex;flex-direction:column;width:1100px;height:740px';
    flushSync(() => root.render(
      <PullBrief workspaceId="example" accountId={2} repo="owner/repo" number={number} headSha={lesson.head} active>
        {brief => <section className="sm-col sm-review">{brief?.guide}</section>}
      </PullBrief>));
    await settle();
    assert(!requests.length && !host.querySelector('.pg'), 'Opening Summary should not generate a walkthrough');
    click(state === 'new' ? 'Guide me' : state === 'ready' ? 'Resume guide' : 'Revisit guide');
    if (state !== 'stale') await until(() => !!host.querySelector('.guide-diagram'), 'No diagram after opening');
    await settle();
  };
  try {
    return await runScenarios([
      ['starts only on request, polls, and shares the screen with the review', async () => {
        await mount('new');
        assert(requests.length === 1 && requests[0].action === 'open', 'Expected one request for a new lesson');
        assert(element('.guide-diagram', host).ariaLabel === scene.title && button('Captions').ariaPressed === 'true', 'Missing scene or silent captions');
        click('Show review alongside');
        await settle();
        const review = element('.sm-review', host).getBoundingClientRect();
        const guide = element('.pg', host);
        assert(review.width > 0 && guide.getBoundingClientRect().left >= review.right, 'Guide covers the review');
        click('Hide review');
        host.style.width = '360px';
        await settle();
        for (const selector of ['.pg-head', '.guide-diagram', '.pg-transport']) {
          const region = element(selector, host);
          assert(region.clientWidth > 0 && region.scrollWidth <= region.clientWidth + 1, 'Overflow in ' + selector);
        }
        click('Back to Summary');
        await settle();
        assert(!host.querySelector('.pg') && button('Resume guide').isConnected, 'Summary lost the guide');
      }],
      ['asks about one object, follows a detour and returns to the same frame', async () => {
        await mount();
        press('.gd-node[data-object="check"]');
        type('Show equality');
        click('Send question');
        await until(() => element('.guide-diagram', host).ariaLabel === detour.title, 'Question did not branch');
        const [request] = requests;
        assert(request.action === 'ask' && request.question === 'Show equality' && request.moment.selected === 'check', 'Object context missing');
        assert(request.moment.scene === scene.key && request.moment.cue === cue.id, 'Asked about the wrong cue');
        click('Back to frame');
        assert(element('.guide-diagram', host).ariaLabel === scene.title && element('.gd-node[data-object="check"]', host).ariaPressed === 'true', 'Parent frame changed');
      }],
      ['asks about a code line and follows up in its original thread', async () => {
        await mount();
        click('Evidence');
        click('Ask about line 8');
        type('What is compared?');
        click('Send question');
        await until(() => !!host.querySelector('.pg-answer'), 'No answer');
        const [request] = requests;
        assert(request.action === 'ask' && request.moment.source === 'source' && request.moment.line === 8, 'Wrong evidence selection');
        assert(element('.pg-answer', host).textContent?.includes('Equality is rejected.'), 'Answer not rendered');
        type('And three?');
        click('Send question');
        await settle();
        const followup = requests[1];
        assert(followup.action === 'ask' && followup.thread === request.requestId && followup.moment.line === 8, 'Follow-up lost its context');
        click('Questions');
        assert(host.querySelectorAll('.pg-drawer .pg-item').length === 2, 'Missing question history');
      }],
      ['saves a private note separately and lets the reviewer choose the shared Recall', async () => {
        await mount();
        click('Notes');
        type('Private observation');
        click('Save note');
        await settle();
        assert(saved[0]?.notes?.[0].moment.cue === cue.id && saved[0].recall === lesson.recall, 'Note replaced Recall or lost its cue');
        click('Recall');
        type('Remember to check equality.');
        click('Save Recall');
        await settle();
        assert(view.lesson?.recall === 'Remember to check equality.' && view.lesson.notes[0]?.text === 'Private observation', 'Recall overwrote notes');
        click('Close panel');
        press('.pg-ask');
        type('Why a strict comparison?');
        click('Send question');
        await settle();
        assert(requests[0]?.action === 'ask' && !JSON.stringify(requests).includes('Private observation'), 'Note leaked into an agent request');
      }],
      ['requires a prediction, explains the answer and requests the next chapter on demand', async () => {
        await mount();
        click('Next idea');
        assert(button('Next idea').disabled && host.textContent?.includes('Will four pass?'), 'Skipped the question');
        press('.pg-predict button');
        assert(host.textContent?.includes('Equality fails a strict comparison.') && !button('Next idea').disabled, 'Prediction feedback missing');
        click('Next idea');
        assert(host.textContent?.includes('The handler rejects the value.'), 'Did not advance');
        click('Next chapter');
        await until(() => element('.guide-diagram', host).ariaLabel === checks.title, 'Missing chapter');
        assert(requests.length === 1 && requests[0].action === 'teach', 'Unexpected chapter request');
      }],
      ['bookmarks a frame on exit without sharing unsent drafts, then offers the saved Recall in Summary', async () => {
        await mount();
        press('.gd-node[data-object="value"]');
        type('Unsent thought');
        click('Close panel');
        click('Recall');
        type('Unconfirmed summary');
        click('Back to Summary');
        await settle();
        assert(saved[0]?.moment?.selected === 'value' && saved[0].recall === lesson.recall, 'Lost the frame or shared unsaved text');
        assert(element('.pg-summary', host).textContent?.includes(lesson.recall), 'Recall missing from Summary');
        click('Resume guide');
        await until(() => !!host.querySelector('.guide-diagram'), 'Did not resume');
        press('.pg-ask');
        assert(element<HTMLTextAreaElement>('textarea', host).value === 'Unsent thought', 'Lost the draft on resume');
        click('Recall');
        assert(element<HTMLTextAreaElement>('textarea', host).value === 'Unconfirmed summary', 'Forgot unsaved Recall');
        assert(!requests.length, 'Resuming sent text to the agent');
      }],
      ['suggests a recap at the end but waits for an explicit save', async () => {
        await mount('ready', { ...lesson, chapters: [lesson.chapters[0]], recall: '' });
        click('Next idea');
        press('.pg-predict button');
        click('Next idea');
        click('Finish');
        const text = element<HTMLTextAreaElement>('textarea', host).value;
        assert(text.includes(scene.cues[2].caption) && !saved.length, 'No editable suggestion or saved too early');
        click('Save Recall');
        await settle();
        assert(saved[0].recall === text && saved[0].moment?.cue === 'result', 'Saved the wrong recap');
      }],
      ['shows old Recall without letting the reviewer question stale evidence', async () => {
        await mount('stale');
        await until(() => host.textContent?.includes(lesson.recall) ?? false, 'Previous Recall missing');
        assert(!host.querySelector('.guide-diagram, .pg-ask') && !requests.length, 'Stale lesson was reused silently');
      }],
      ['downloads only on request and remembers a local voice without replacing the original explanation', async () => {
        const spoken: SpeechSynthesisUtterance[] = [];
        const synth = Object.assign(new EventTarget(), {
          getVoices: () => [
            { name: 'Samantha', lang: 'en-US', localService: true },
            { name: 'Tingting', lang: 'zh-CN', localService: true },
            { name: 'Meijia', lang: 'zh-TW', localService: true },
            { name: 'Server', lang: 'zh-CN', localService: false },
          ],
          speak: (utterance: SpeechSynthesisUtterance) => spoken.push(utterance),
          cancel: () => {},
        });
        Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: synth });
        Object.defineProperty(window, 'SpeechSynthesisUtterance', { configurable: true, value: class {
          constructor(readonly text: string) {}
        } });
        let installed = false;
        let resolveJapanese: () => void = () => {};
        const japanese = new Promise<void>(resolve => { resolveJapanese = resolve; });
        const translated = ['比较输入值和上限。', '上限是四。', '输入值被拒绝。'];
        Object.assign(bridge, {
          translateGuideCaptions: async (from, to, captions) => {
            assert(from === 'en' && JSON.stringify(captions) === JSON.stringify(scene.cues.map(item => item.caption)), 'Expected only scene captions');
            if (to === 'ja') {
              await japanese;
              return { state: 'ready', captions: ['入力を比較します。', '上限は四です。', '入力は拒否されます。'] };
            }
            return installed ? { state: 'ready', captions: translated } : { state: 'missing' };
          },
          downloadGuideTranslation: async (from, to) => { installed = from === 'en' && to === 'zh'; },
        } satisfies Partial<Bridge>);
        await mount();
        const choose = (position: number, value: string) => flushSync(() => {
          const select = host.querySelectorAll<HTMLSelectElement>('.pg-narration select')[position];
          select.value = value;
          select.dispatchEvent(new Event('change', { bubbles: true }));
        });
        click('Narration language and voice');
        choose(0, 'zh');
        await until(() => !!host.querySelector('.pg-small[role=status] button'), 'No download offered');
        assert(!installed && !element('.pg-narration', host).textContent?.includes('Server'), 'Downloaded automatically or offered a remote voice');
        choose(1, 'zh-TW:Meijia');
        click('Narration language and voice');
        click('Download');
        await until(() => !!host.querySelector('.pg-original'), 'No translated caption');
        assert(element('.pg-original', host).textContent === cue.caption, 'Lost the original caption');
        click('Narration language and voice');
        click('Preview voice');
        assert(spoken.at(-1)?.text === translated[0] && button('Play').isConnected, 'Preview started the guide or read the wrong sentence');
        click('Narration language and voice');
        click('Play');
        assert(spoken.length === 2 && spoken.at(-1)?.text === translated[0] && spoken.at(-1)?.voice?.name === 'Meijia', 'Wrong text or voice');
        click('Narration language and voice');
        choose(0, 'ja');
        choose(0, 'auto');
        resolveJapanese();
        await settle();
        assert(spoken.at(-1)?.text === cue.caption && !host.querySelector('.pg-original'), 'Late translation replaced original speech');
        choose(0, 'zh');
        choose(1, 'zh-TW:Meijia');
        click('Narration language and voice');
        await mount();
        await until(() => !!host.querySelector('.pg-original'), 'Language was not remembered');
        host.style.width = '360px';
        click('Narration language and voice');
        await settle();
        const menu = element('.pg-narration:popover-open', host);
        const bounds = menu.getBoundingClientRect();
        const controls = element('.pg-controls', host).getBoundingClientRect();
        assert(bounds.left >= 0 && bounds.right <= innerWidth && bounds.width > 200 && Math.abs(controls.top - bounds.bottom) < 1, 'Narration menu misplaced');
        assert(menu.querySelectorAll('select')[1].value === 'zh-TW:Meijia' && !requests.length, 'Lost the voice choice or made an agent request');
      }],
    ]);
  }
  finally {
    dispose();
    Object.defineProperty(window, 'bridge', { configurable: true, value: previous });
  }
}
