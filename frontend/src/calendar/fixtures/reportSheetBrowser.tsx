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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, button, changeInput, controlTimers, element, runScenarios, settle } from '../../fixtures/harness';
import type { Bridge, WeeklyReportDto } from '../../types';
import ReportSheet from '../ReportSheet';
import '../../index.css';

const SUMMARY = '- Shipped the storage layout.\n- Reviewed two changes for sam and riley.';
const LISTS = [
  '# Week of 16–20 Nov, so far',
  '',
  '## Shipped',
  '- Move blob storage to a content-addressed layout ([owner/repo#2184](https://github.com/owner/repo/pull/2184))',
  '',
  '## Reviewed for others',
  '- Approved: Rename StorageBackend.put to write ([owner/repo#2190](https://github.com/owner/repo/pull/2190), sam)',
  '',
].join('\n');
const DRAFTED = LISTS.replace('so far\n', `so far\n\n${SUMMARY}\n`);

const report = (extra: Partial<WeeklyReportDto> = {}): WeeklyReportDto => ({
  span: 'week', start: '2026-11-16', text: DRAFTED, drafted: DRAFTED, summary: SUMMARY, issue: null, drafting: false, people: ['sam', 'riley'],
  draftedAt: new Date().toISOString(), savedAt: new Date().toISOString(), past: false, ...extra,
});

/** The sheet as the Calendar shows it, over a page of its own height, with the calls it makes kept to check. */
function sheet(initial: WeeklyReportDto) {
  const fixture = createFixtureRoot();
  const saves: [string, string][] = [];
  let again = 0;
  let closed = 0;
  let shown = initial;
  const previous = window.bridge;
  window.bridge = { ...previous,
    saveReport: async (span: string, start: string, text: string) => {
      saves.push([`${span}:${start}`, text]);
      return { ...shown, text, savedAt: new Date().toISOString() };
    },
    openInAppBrowser: async () => {},
  } as Bridge;
  const draw = (value: WeeklyReportDto) => {
    shown = value;
    flushSync(() => fixture.root.render(
      <div className="cal-page" style={{ height: 640 }}>
        <ReportSheet key={`${value.span}:${value.start}:${value.draftedAt}:${value.drafting}`} report={value} onClose={() => { closed++; }}
          onWriteAgain={async () => { again++; }} onSaved={saved => draw(saved)} />
      </div>));
  };
  draw(initial);
  // Read through functions: an assertion on a plain count would narrow it to the number it checked.
  return {
    host: fixture.host, draw, saves: (): [string, string][] => saves, again: () => again, closed: () => closed,
    foot: () => element('.cal-sheet__foot', fixture.host).textContent ?? '',
    dispose: () => { fixture.dispose(); window.bridge = previous; },
  };
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['writes the summary in the background, then shows what the Assistant drafted', async () => {
      const view = sheet(report({ text: LISTS, drafted: LISTS, summary: null, drafting: true }));
      try {
        assert(view.host.textContent?.includes('Writing the summary. You can leave this page; it keeps going.'), 'Drafting says the summary keeps going');
        assert(view.foot().includes('Writing…') && !view.foot().includes('Summary drafted'), `The footer waits for the summary: ${view.foot()}`);
        button('Edit', view.host).click(); await settle();
        assert(view.host.querySelector('textarea') === null, 'The draft cannot be edited while the Assistant writes it');
        button('Write again', view.host).click(); await settle();
        assert(view.again() === 0, 'Write again waits for the draft being written');
        view.draw(report({ drafting: false }));
        await settle();
        const drafted = element('.cal-report__drafted', view.host).getAttribute('title');
        assert(drafted === 'Drafted by the Assistant', `The summary is marked as the Assistant's: ${drafted}`);
        assert(view.foot().includes('Summary drafted by the Assistant') && /Saved \w{3}/.test(view.foot()), `The footer says who drafted it and that it is saved: ${view.foot()}`);
        const person = element('.cal-report__li .cal-person', view.host);
        assert(person.querySelector('.cal-avatar') !== null && person.textContent?.endsWith('sam'), `A person the report names shows with their avatar: ${person.outerHTML}`);
      }
      finally { view.dispose(); }
    }],
    ['saves an edit after a pause, says the summary changed, and copies what is shown', async () => {
      const copied: string[] = [];
      const clipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
      let blocked = true;
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (text: string) => {
        if (blocked) throw new Error('Clipboard unavailable');
        copied.push(text);
      } } });
      const timers = controlTimers(700);
      const feedback = controlTimers(1500);
      const view = sheet(report());
      try {
        const preview = button('Preview', view.host);
        const edit = button('Edit', view.host);
        preview.focus();
        preview.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true }));
        await settle();
        assert(document.activeElement === edit && preview.tabIndex === -1 && edit.tabIndex === 0, 'Arrow keys move focus and selection together');
        const edited = DRAFTED.replace('riley.', 'riley. Most of next week goes to the migration.');
        changeInput(element<HTMLTextAreaElement>('textarea', view.host), edited); await settle();
        assert(view.foot().includes('Saving…') && view.saves().length === 0, `A change waits for a pause before saving: ${view.foot()}`);
        timers.tick(); await settle();
        assert(view.saves().length === 1 && view.saves()[0][1] === edited, `The pause saves the text as typed: ${JSON.stringify(view.saves())}`);
        assert(view.foot().includes('Summary drafted by the Assistant, changed by you') && view.foot().includes('Edited · saved'), `The footer says it changed: ${view.foot()}`);
        const copy = button('Copy as Markdown', view.host);
        copy.click(); await settle();
        assert(button('Copy failed', view.host) === copy && view.foot().includes('Edited · saved') && view.saves().length === 1, 'Clipboard rejection leaves the saved report alone');
        feedback.tick(); await settle();
        assert(button('Copy as Markdown', view.host) === copy, 'Copy failure clears');
        blocked = false;
        copy.click(); await settle();
        assert(copied.length === 1 && copied[0] === edited && button('Copied', view.host) === copy, 'Copy as Markdown retries with the current text');
        feedback.tick(); await settle();
        assert(button('Copy as Markdown', view.host) === copy, 'Copy confirmation clears');
      }
      finally {
        feedback.restore();
        timers.restore();
        view.dispose();
        if (clipboard) Object.defineProperty(navigator, 'clipboard', clipboard);
        else Reflect.deleteProperty(navigator, 'clipboard');
      }
    }],
    ['asks before a fresh draft replaces the user’s changes', async () => {
      const view = sheet(report({ text: DRAFTED.replace('riley.', 'riley. Mine.') }));
      try {
        button('Write again', view.host).click(); await settle();
        const bar = element('.cal-sheet__confirm', view.host).textContent ?? '';
        assert(bar.includes('A fresh draft replaces your changes.') && view.again() === 0, `Write again asks first when the text was changed: ${bar}`);
        button('Keep mine', view.host).click(); await settle();
        assert(view.host.querySelector('.cal-sheet__confirm') === null && view.again() === 0, 'Keep mine keeps the changes');
        button('Write again', view.host).click(); await settle();
        button('Write again', element('.cal-sheet__confirm', view.host)).click(); await settle();
        assert(view.again() === 1, 'The confirmed Write again drafts it fresh');
      }
      finally { view.dispose(); }
      const unchanged = sheet(report());
      try {
        button('Write again', unchanged.host).click(); await settle();
        assert(unchanged.again() === 1 && unchanged.host.querySelector('.cal-sheet__confirm') === null, 'An unchanged report drafts again at once');
      }
      finally { unchanged.dispose(); }
    }],
    ['sends a change still waiting when the sheet closes', async () => {
      const timers = controlTimers(700);
      const view = sheet(report());
      try {
        button('Edit', view.host).click(); await settle();
        changeInput(element<HTMLTextAreaElement>('textarea', view.host), `${DRAFTED}- One more line\n`); await settle();
        view.dispose();
        await settle();
        assert(view.saves().length === 1 && view.saves()[0][1].endsWith('- One more line\n'), `Closing keeps the change: ${JSON.stringify(view.saves())}`);
      }
      finally { timers.restore(); }
    }],
    ['says why there is no summary, with the way to get one', async () => {
      const signedOut = sheet(report({ text: LISTS, drafted: LISTS, summary: null, issue: 'NO_MODEL' }));
      try {
        assert(signedOut.host.textContent?.includes('No summary: sign in to a model to have one drafted.') && element('.cal-report__quiet a', signedOut.host).textContent === 'Settings',
          'A missing model points to Settings');
        assert(!signedOut.foot().includes('Summary drafted'), 'No summary, no note about one');
      }
      finally { signedOut.dispose(); }
      const failed = sheet(report({ text: LISTS, drafted: LISTS, summary: null, issue: 'FAILED' }));
      try {
        button('Try again', failed.host).click(); await settle();
        assert(failed.again() === 1, 'Try again drafts it again');
      }
      finally { failed.dispose(); }
    }],
  ]);
}
