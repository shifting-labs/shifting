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
import { assert, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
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
  id: 'read', title: 'Read the value', caption: 'Compare the submitted value with the limit.', basis: 'code', sources: ['source'],
  values: [{ node: 'value', text: '4' }], edges: [{ id: 'route', from: 'value', to: 'check', label: 'Compare' }],
  focus: ['value'], travel: ['route'],
};
const scene: GuideScene = {
  key: 'bounds', title: 'Trace the boundary', layout: 'flow',
  nodes: [{ id: 'value', role: 'input', label: 'Value' }, { id: 'check', role: 'decision', label: 'Limit' }],
  cues: [cue, {
    ...cue, id: 'compare', title: 'Compare it with four', caption: 'The limit is four.', focus: ['check'],
    predict: { question: 'Will four pass?', choices: [
      { id: 'yes', label: 'Yes', feedback: 'Equality fails a strict comparison.' },
      { id: 'no', label: 'No', feedback: 'Only lower values pass.' },
    ], expected: 'no' },
  }, { ...cue, id: 'result', title: null, caption: 'The handler rejects the value.' }],
};
const detour: GuideScene = {
  ...scene, key: 'equality', title: 'Try equality', layout: 'comparison',
  cues: [{ ...cue, id: 'example', title: 'Three and four', caption: 'Three passes. Four fails.', basis: 'example' }],
};
const checks: GuideScene = { ...scene, key: 'checks', title: 'Review the tests', cues: [cue] };
const lesson: GuideLesson = {
  head: 'a'.repeat(40), base: 'b'.repeat(40), question: 'Which inputs pass?',
  chapters: [scene, checks].map(({ key, title }) => ({ key, title })), scenes: [scene],
  evidence: [{ id: 'source', path: 'src/limit.ts', kind: 'code', startLine: 7, endLine: 8, excerpt: 'const limit = 4;\nreturn value < limit;' }],
  gaps: ['Only a part of the patch was read.'], exchanges: [], notes: [], recall: 'The limit is exclusive.', moment: null, earlier: null,
};
const HEAD = lesson.head;
const NEXT_HEAD = 'c'.repeat(40);

export async function run() {
  const { host, root, dispose } = createFixtureRoot();
  const previous = window.bridge;
  const requests: GuideRequest[] = [];
  const sentFiles: { id: string; title: string }[][] = [];
  const saved: GuideRecall[] = [];
  let view: GuideView;
  let number = 0;
  let head = HEAD;
  /** Keeps a request running until `finish`, as a real answer does; the default answers at once. */
  let hold = false;
  let finish: (failure?: string) => void = () => {};
  const answer = (request: GuideRequest, subjectHead: string): GuideLesson => {
    const now = view.version > 0 && view.lesson ? view.lesson : lesson;
    if (request.action === 'open') {
      const last = view.lesson;
      return { ...lesson, head: subjectHead, recall: '', notes: [], exchanges: [], earlier: last && { head: last.head, recall: last.recall, notes: last.notes.map(note => note.text) } };
    }
    if (request.action === 'teach') {
      assert(request.chapter === checks.key, 'Wrong chapter');
      return { ...now, scenes: [...now.scenes, checks] };
    }
    const branch = request.moment.selected === 'check';
    return { ...now, moment: request.moment, exchanges: [...now.exchanges, {
      id: request.requestId, moment: request.moment, thread: request.thread ?? request.requestId, question: request.question,
      answer: 'Equality is rejected.', takeaway: 'Check equal inputs.', action: branch ? 'detour' : 'answer',
      scene: branch ? detour : null, focus: ['check'], sources: ['source'],
    }] };
  };
  const bridge = {
    getBrief: async () => ({ artifactId: null, writingSince: null, failure: null, pages: [] }),
    getBriefRules: async () => ({ everywhere: '', repository: '', builtIn: [] }),
    getModelSettings: workspaceId => {
      assert(workspaceId === 'example', 'The box should show the model of this repository');
      return new Promise<never>(() => {});
    },
    fetchPrDiffFiles: async () => [
      { filename: 'src/limit.ts', status: 'modified', additions: 9, deletions: 3, patch: null },
      { filename: 'docs/limit.md', status: 'modified', additions: 2, deletions: 0, patch: null },
    ],
    pickAgentDraftAttachments: async () => ({ images: [{ id: 'picture', name: 'plan.png', mediaType: 'image/png' as const, bytes: new Uint8Array([1]) }], text: '', pageIds: [] }),
    discardAgentDraftAttachments: async () => {},
    getGuide: async () => parseGuideView(view),
    startGuide: async (subject, request, files) => {
      assert(subject.head === head && subject.number === number, 'Wrong pull request or head');
      assert(request.version === view.version, 'Stale lesson request');
      requests.push(request);
      sentFiles.push(files ?? []);
      const prior = view;
      const done = (failure?: string) => {
        view = failure === undefined ? { version: prior.version + 1, lesson: answer(request, subject.head), failure: null, running: null } : { ...prior, failure, running: null };
      };
      view = { ...prior, failure: null, running: request.requestId };
      if (hold) finish = done;
      else done();
      // A fresh guide crosses the same running-job poll as a real one.
      return parseGuideView(hold || request.action === 'open' ? { ...prior, failure: null, running: request.requestId } : view);
    },
    stopGuide: async () => {
      view = { ...view, running: null };
      return parseGuideView(view);
    },
    saveGuideRecall: async (_subject, memory) => {
      assert(view.lesson && memory.version === view.version && view.version > 0, 'Saved against the wrong version');
      saved.push(memory);
      const { notes, moment } = view.lesson;
      view = { ...view, version: view.version + 1, lesson: { ...view.lesson, recall: memory.recall, notes: memory.notes ?? notes, moment: memory.moment ?? moment } };
      return parseGuideView(view);
    },
  } satisfies Partial<Bridge>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: undefined });
  /** Pages that are turned away keep their buttons, which nobody can reach. */
  const button = (label: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>('button')]
      .find(item => !item.closest('[inert]') && (item.getAttribute('aria-label') ?? item.textContent?.trim()) === label);
    assert(found, `Missing button: ${label}`);
    return found;
  };
  const click = (label: string) => {
    const target = button(label);
    assert(!target.disabled, `${label} is off`);
    flushSync(() => target.click());
  };
  const inView = <T extends Element = HTMLElement>(selector: string) => {
    const found = [...host.querySelectorAll<T>(selector)].find(item => !item.closest('[inert]'));
    assert(found, `Missing ${selector} in view`);
    return found;
  };
  const shown = () => [...host.querySelectorAll('.pg-page:not([inert]), .pg-ask, .pg-beside')].map(item => item.textContent).join(' ');
  const pagesInView = () => [...host.querySelectorAll<HTMLElement>('.pg-leaf > .pg-page:not([inert])')].map(item => Number(item.dataset.page)).sort((a, b) => a - b).join();
  const press = (key: string) => {
    flushSync(() => element('.pg-reader', host).dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true })));
  };
  const type = (label: string, text: string) => flushSync(() => changeInput(inView<HTMLTextAreaElement>(`textarea[aria-label="${label}"]`), text));
  const goTo = async (page: number) => {
    flushSync(() => element<HTMLButtonElement>(`.pg-mark:nth-of-type(${page + 1})`, host).click());
    await settle();
  };
  const render = () => flushSync(() => root.render(
    <PullBrief workspaceId="example" accountId={2} repo="owner/repo" number={number} title="Reject values at the limit" author="Riley" headSha={head} active>
      {brief => <section className="sm-col sm-review">{brief?.guide}</section>}
    </PullBrief>));
  const mount = async (state: 'new' | 'ready' | 'stale' = 'ready', content = lesson) => {
    flushSync(() => root.render(null));
    head = state === 'stale' ? NEXT_HEAD : HEAD;
    hold = false;
    view = { version: state === 'ready' ? 1 : 0, lesson: state === 'new' ? null : content, failure: null, running: null };
    number++;
    requests.length = 0;
    sentFiles.length = 0;
    saved.length = 0;
    host.style.cssText = 'display:flex;flex-direction:column;width:1100px;height:740px';
    render();
    await settle();
    assert(!requests.length && !host.querySelector('.pg'), 'Opening Summary should not write a guide');
    click(state === 'new' ? 'Guide me' : state === 'ready' ? 'Resume guide' : 'Revisit guide');
    await until(() => !!host.querySelector('.pg-cover h1, .guide-diagram'), 'No book after opening');
    await settle();
  };
  /** The first chapter of a guide that is ready. */
  const read = async (content = lesson) => {
    await mount('ready', content);
    await goTo(4);
  };
  try {
    return await runScenarios([
      ['writes a guide only on request, on a cover that shows the files, and shares the screen with the review', async () => {
        await mount('new');
        assert(requests.length === 1 && requests[0].action === 'open', 'Expected one request for a new guide');
        await until(() => shown().includes('Start reading'), 'The cover did not get its guide');
        assert(shown().includes('Reject values at the limit') && shown().includes(lesson.question) && shown().includes('#1 by Riley'), 'The cover misses the pull request');
        assert(host.querySelectorAll('.pg-file').length === 2 && element('.pg-file.is-quoted', host).textContent === 'limit.ts', 'The cover does not tell the quoted file');
        click('Show review alongside');
        await settle();
        const review = element('.sm-review', host).getBoundingClientRect();
        const guide = element('.pg', host);
        assert(review.width > 0 && guide.getBoundingClientRect().left >= review.right, 'Guide covers the review');
        click('Hide review');
        host.style.width = '360px';
        await settle();
        for (let page = 1; page < 5; page++) press('ArrowRight');
        await settle();
        for (const selector of ['.pg-head', '.pg-desk', '.pg-foot__row', '.guide-diagram']) {
          const region = inView(selector);
          assert(region.clientWidth > 0 && region.scrollWidth <= region.clientWidth + 1, 'Overflow in ' + selector);
        }
        click('Back to Summary');
        await settle();
        assert(!host.querySelector('.pg') && button('Resume guide').isConnected, 'Summary lost the guide');
      }],
      ['has its chapters in the contents and turns pages by edge, mark and key', async () => {
        await mount();
        assert(pagesInView() === '1', 'Did not open at the cover');
        click('Next page');
        assert(pagesInView() === '2,3' && shown().includes('Only a part of the patch was read.'), 'The contents and the limits should face each other');
        const rows = [...host.querySelectorAll('.pg-row.is-chapter')].map(row => row.textContent);
        assert(rows[0]?.startsWith('4' + scene.title) && rows[1]?.includes('Not written yet'), 'The contents do not list the chapters by page');
        flushSync(() => inView<HTMLButtonElement>('.pg-row.is-chapter').click());
        await settle();
        assert(pagesInView() === '4,5' && inView('.guide-diagram').ariaLabel === scene.title, 'Did not open the chapter');
        press('ArrowRight');
        assert(pagesInView() === '6,7', 'The right arrow should turn on');
        press('ArrowLeft');
        press('ArrowLeft');
        assert(pagesInView() === '2,3', 'The left arrow should turn back');
        await goTo(12);
        assert(pagesInView() === '12' && shown().includes('What to keep'), 'The back cover should stand alone');
        host.style.width = '700px';
        await settle();
        press('ArrowLeft');
        assert(pagesInView() === '11', 'A narrow pane should turn one page at a time');
      }],
      ['asks about one object, unfolds a closer look and returns to the same frame', async () => {
        await read();
        flushSync(() => inView<HTMLButtonElement>('.gd-node[data-object="check"]').click());
        type('Question', 'Show equality');
        click('Send question');
        await until(() => !!host.querySelector('.pg-fold')?.textContent?.includes(detour.title), 'No closer look');
        const [request] = requests;
        assert(request.action === 'ask' && request.question === 'Show equality' && request.moment.selected === 'check', 'Object context missing');
        assert(request.moment.scene === scene.key && request.moment.cue === cue.id, 'Asked about the wrong idea');
        assert(pagesInView() === '5', 'The figure that was asked about should stay beside its closer look');
        click('Keep this');
        await settle();
        assert(saved[0]?.recall === lesson.recall + '\n\nCheck equal inputs.', 'Did not keep the takeaway');
        click('Back to page 5');
        assert(pagesInView() === '4,5' && inView('.gd-node[data-object="check"]').ariaPressed === 'true', 'The frame changed');
        await goTo(10);
        click('Open the closer look');
        assert(inView('.pg-fold').textContent?.includes(detour.title), 'The question lost its closer look');
      }],
      ['asks about a code line and follows up in its original thread', async () => {
        await mount();
        await goTo(8);
        click('Ask about line 8');
        assert(shown().includes('Ask about line 8 of limit.ts'), 'The box does not say what it asks about');
        type('Question', 'What is compared?');
        click('Send question');
        await until(() => !!host.querySelector('.pg-answer'), 'No answer');
        const [request] = requests;
        assert(request.action === 'ask' && request.moment.source === 'source' && request.moment.line === 8, 'Wrong evidence selection');
        assert(element('.pg-answer', host).textContent?.includes('Equality is rejected.'), 'Answer not rendered');
        type('Question', 'And three?');
        flushSync(() => inView('textarea[aria-label="Question"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })));
        await settle();
        const followup = requests[1];
        assert(followup.action === 'ask' && followup.thread === request.requestId && followup.moment.line === 8, 'Follow-up lost its context');
        await goTo(10);
        assert(inView('.pg-page[data-page="10"]').querySelectorAll('article').length === 2, 'Missing question history');
      }],
      ['sends added files with one question, stops it on request and keeps the words when it fails', async () => {
        await read();
        click('Ask');
        type('Question', 'Why is this slow?');
        click('Add files or photos');
        await until(() => shown().includes('plan.png'), 'The file was not added');
        hold = true;
        click('Send question');
        await until(() => shown().includes('Working through your question'), 'The question does not show that it is being answered');
        assert(sentFiles[0][0]?.title === 'plan.png' && inView<HTMLTextAreaElement>('textarea[aria-label="Question"]').value === '', 'Wrong files, or the words were still in the box');
        await until(() => !button('Stop this answer').disabled, 'The answer cannot be stopped');
        click('Stop this answer');
        await until(() => inView<HTMLTextAreaElement>('textarea[aria-label="Question"]').value === 'Why is this slow?', 'Stopping lost the words');
        await until(() => !button('Send question').disabled, 'The question cannot be sent again');
        click('Send question');
        await settle();
        finish('The model did not answer in time.');
        await until(() => shown().includes('The guide couldn’t answer. The model did not answer in time.'), 'The failure is not shown');
        assert(inView<HTMLTextAreaElement>('textarea[aria-label="Question"]').value === 'Why is this slow?' && shown().includes('plan.png'), 'A failure lost the words or the file');
        click('Close');
        await goTo(4);
        assert(button('Your question wasn’t answered').isConnected, 'A closed box hides the failure');
      }],
      ['saves a private note separately and lets the reviewer choose what the guide remembers', async () => {
        await read();
        await goTo(11);
        type('Private note', 'Private observation');
        click('Save note');
        await settle();
        assert(saved[0]?.notes?.[0].moment.cue === cue.id && saved[0].recall === lesson.recall, 'Note replaced Recall or lost its place');
        await goTo(12);
        type('What to keep', 'Remember to check equality.');
        click('Save');
        await settle();
        assert(view.lesson?.recall === 'Remember to check equality.' && view.lesson.notes[0]?.text === 'Private observation', 'Recall overwrote notes');
        await goTo(4);
        click('Ask');
        type('Question', 'Why a strict comparison?');
        click('Send question');
        await settle();
        assert(requests[0]?.action === 'ask' && !JSON.stringify(requests).includes('Private observation'), 'Note leaked into an agent request');
      }],
      ['prints nothing past a question until it is answered, and writes the next chapter on demand', async () => {
        await read();
        press('ArrowDown');
        assert(shown().includes('Will four pass?') && !shown().includes('The handler rejects the value.'), 'The page gives its own question away');
        press('ArrowDown');
        assert(shown().includes('Answer the question to read on') && inView('.pg-steps [aria-current]').textContent?.includes('Compare it with four'), 'Skipped the question');
        click('Yes');
        assert(shown().includes('Equality fails a strict comparison.') && shown().includes('The handler rejects the value.'), 'Feedback or the rest of the chapter missing');
        press('ArrowDown');
        // Older guides have ideas without a name, which then start as their text does.
        assert(inView('.pg-steps [aria-current]').textContent === '3The handler rejects the value', 'Did not go on');
        press('ArrowRight');
        hold = true;
        click('Write this chapter');
        await until(() => shown().includes('Writing this chapter…'), 'The page does not show that it is being written');
        await goTo(4);
        assert(inView('.pg-steps [aria-current]').textContent?.startsWith('3'), 'The first chapter lost its place');
        finish('The model did not submit a valid lesson step.');
        await until(() => !!host.querySelector('.pg-foot')?.textContent?.includes('Page 6 couldn’t be written'), 'The failed chapter is not reported');
        click('Page 6 couldn’t be written');
        assert(shown().includes('This chapter couldn’t be written.'), 'The page does not say what happened');
        click('Try again');
        await goTo(4);
        finish();
        await until(() => !!host.querySelector('.pg-foot')?.textContent?.includes('Page 6 is ready'), 'The new chapter is not reported');
        click('Page 6 is ready');
        await settle();
        assert(inView('.guide-diagram').ariaLabel === checks.title && requests.length === 2 && requests.every(request => request.action === 'teach'), 'Missing chapter');
      }],
      ['listens on into the next chapter without a voice and stops at its end', async () => {
        await mount('ready', { ...lesson, scenes: [{ ...scene, cues: [cue] }, checks] });
        const frames: FrameRequestCallback[] = [];
        const real = window.requestAnimationFrame;
        window.requestAnimationFrame = callback => { frames.push(callback); return frames.length; };
        try {
          const play = (milliseconds: number) => flushSync(() => { const due = frames.splice(0); due.forEach(run => run(performance.now() + milliseconds)); });
          click('Listen');
          assert(pagesInView() === '4,5' && button('Pause').isConnected, 'Listening did not open the first chapter');
          play(9000);
          await new Promise(resolve => { window.setTimeout(resolve, 20); });
          assert(pagesInView() === '6,7' && button('Pause').isConnected, 'Listening did not read on');
          play(9000);
          await new Promise(resolve => { window.setTimeout(resolve, 20); });
          assert(pagesInView() === '6,7' && button('Listen').isConnected, 'Listening did not stop after the last chapter');
        }
        finally { window.requestAnimationFrame = real; }
      }],
      ['bookmarks a frame on exit without sharing unsent drafts, then offers what was kept in Summary', async () => {
        await read();
        flushSync(() => inView<HTMLButtonElement>('.gd-node[data-object="value"]').click());
        type('Question', 'Unsent thought');
        click('Close');
        await goTo(12);
        type('What to keep', 'Unconfirmed summary');
        click('Back to Summary');
        await settle();
        assert(saved[0]?.moment?.selected === 'value' && saved[0].recall === lesson.recall, 'Lost the frame or shared unsaved text');
        assert(element('.pg-summary', host).textContent?.includes(lesson.recall), 'Recall missing from Summary');
        click('Resume guide');
        await until(() => pagesInView() === '4,5', 'Did not resume at its page');
        click('Ask');
        assert(inView<HTMLTextAreaElement>('textarea[aria-label="Question"]').value === 'Unsent thought', 'Lost the draft on resume');
        await goTo(12);
        assert(inView<HTMLTextAreaElement>('textarea[aria-label="What to keep"]').value === 'Unconfirmed summary', 'Forgot unsaved Recall');
        assert(!requests.length, 'Resuming sent text to the agent');
      }],
      ['suggests a recap once every chapter is written but waits for an explicit save', async () => {
        await mount('ready', { ...lesson, chapters: [lesson.chapters[0]], recall: '' });
        await goTo(10);
        click('Suggest a recap');
        const text = inView<HTMLTextAreaElement>('textarea[aria-label="What to keep"]').value;
        assert(text.includes(scene.cues[2].caption) && !saved.length, 'No editable suggestion or saved too early');
        click('Save');
        await settle();
        assert(saved[0].recall === text, 'Saved the wrong recap');
      }],
      ['keeps a guide of older commits readable, asks nothing in it and offers what was kept to the next one', async () => {
        const note = { text: 'Ask about equality.', moment: { scene: scene.key, cue: cue.id, progress: 1 } };
        await read({ ...lesson, notes: [note] });
        head = NEXT_HEAD;
        view = { ...view, version: 0 };
        render();
        await until(() => element('.pg-head', host).textContent?.includes('New commits') ?? false, 'New commits are not announced');
        assert(pagesInView() === '4,5' && element('.pg-head', host).textContent?.includes('Older revision aaaaaaa'), 'New commits took the page away');
        assert(button('Ask').disabled && inView<HTMLButtonElement>('.gd-node').disabled, 'An old guide can still be asked');
        click('New commits');
        assert(shown().includes('There’s no guide for revision ccccccc yet.') && shown().includes(lesson.recall) && shown().includes(note.text), 'The last guide is missing beside the new cover');
        click('Keep reading it');
        assert(pagesInView() === '2,3', 'The old guide did not open again');
        click('New commits');
        click('Write a new guide');
        await until(() => shown().includes('Start reading'), 'No new guide');
        assert(!saved.length && requests.length === 1, 'Reading an old guide saved or asked something');
        await goTo(12);
        assert(inView<HTMLTextAreaElement>('textarea[aria-label="What to keep"]').value === '', 'Old Recall came over without being asked for');
        click('Use this again');
        click('Save');
        await settle();
        assert(view.lesson?.recall === lesson.recall, 'Did not take up the old Recall');
        await goTo(11);
        click('Keep these');
        await settle();
        assert(view.lesson?.notes[0]?.text === note.text && !host.querySelector('.pg-page[data-page="11"] .pg-part h3'), 'Did not take up the old notes');
      }],
      ['says on the cover why a guide failed and tries again', async () => {
        await mount('stale');
        assert(!host.querySelector('.guide-diagram') && !requests.length, 'A stale guide was reused silently');
        hold = true;
        click('Write a new guide');
        await settle();
        assert(shown().includes('Your last guide') && shown().includes('You can leave this page'), 'The last guide went away while its successor was written');
        finish('The model did not submit a valid lesson step.');
        await until(() => shown().includes('The guide couldn’t be written.'), 'No failure on the cover');
        assert(shown().includes('The model did not submit a valid lesson step.'), 'No reason on the cover');
        hold = false;
        click('Try again');
        await until(() => shown().includes('Start reading'), 'Did not try again');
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
        await read();
        const choose = (position: number, value: string) => flushSync(() => {
          const select = host.querySelectorAll<HTMLSelectElement>('.pg-narration select')[position];
          select.value = value;
          select.dispatchEvent(new Event('change', { bubbles: true }));
        });
        click('Narration settings');
        choose(0, 'zh');
        await until(() => !!host.querySelector('.pg-status button'), 'No download offered');
        assert(!installed && !element('.pg-narration', host).textContent?.includes('Server'), 'Downloaded automatically or offered a remote voice');
        choose(1, 'zh-TW:Meijia');
        click('Narration settings');
        click('Download');
        await until(() => !!host.querySelector('.pg-original'), 'No translated caption');
        assert(element('.pg-original', host).textContent === cue.caption, 'Lost the original caption');
        click('Narration settings');
        click('Preview voice');
        assert(spoken.at(-1)?.text === translated[0] && button('Listen').isConnected, 'Preview started the guide or read the wrong sentence');
        click('Narration settings');
        click('Listen');
        assert(spoken.length === 2 && spoken.at(-1)?.text === translated[0] && spoken.at(-1)?.voice?.name === 'Meijia', 'Wrong text or voice');
        click('Narration settings');
        choose(0, 'ja');
        choose(0, 'auto');
        resolveJapanese();
        await settle();
        assert(spoken.at(-1)?.text === cue.caption && !host.querySelector('.pg-original'), 'Late translation replaced original speech');
        choose(0, 'zh');
        choose(1, 'zh-TW:Meijia');
        click('Narration settings');
        await read();
        await until(() => !!host.querySelector('.pg-original'), 'Language was not remembered');
        host.style.width = '360px';
        click('Narration settings');
        await settle();
        const menu = element('.pg-narration:popover-open', host);
        const bounds = menu.getBoundingClientRect();
        const controls = element('.pg-foot__row', host).getBoundingClientRect();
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
