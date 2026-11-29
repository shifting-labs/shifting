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
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import type { Bridge } from '../../../types';
import { element as fixtureElement, assert, changeInput, settle } from '../../../fixtures/harness';
import { PullDetailHeader } from '../../PullsScreen';
import { pr } from '../../fixtures/pullRequest';
import AgentReviewTab from '../AgentReviewTab';
import type { AgentReviewDto, ReviewRunDto } from '../contracts';
import { candidateFixture, reviewFixture, runningReviewFixture } from './review';
import { errorMessage } from '../../../errorMessage';
import '../../../css/base.css';
import '../../../css/pulls.css';
import '../../../css/markdown-editor.css';
import '../../../css/agent-review.css';
import '../../../css/review-summary.css';

export function preview(host: HTMLElement) {
  const review = runningReviewFixture();
  const run = review.runs[0];
  const commits = run.commits.slice(0, 3);
  const original = reviewFixture().runs[0];
  const value: AgentReviewDto = { ...review, observedHeadSha: 'b'.repeat(40), messages: [], findings: reviewFixture().findings.slice(0, 2).map((finding, index) => ({ ...finding,
    state: index === 0 ? 'OPEN' as const : 'RESOLVED' as const })), runs: [{ ...original, commits },
  ...Array.from({ length: 7 }, (_, index): ReviewRunDto => ({ ...original, id: `run-${index + 2}`, ordinal: index + 2, headSha: String(index + 2).repeat(40) })),
  { ...run, id: 'run-9', ordinal: 9, commits, headSha: 'b'.repeat(40),
    createdAt: new Date(Date.now() - 1_803_000).toISOString(),
    investigation: { changeMap: 'Follow the sort field from parsing to storage.', reviewedFiles: ['src/SortField.java'], contextEvidenceRefs: [], perspectives: [], candidates: [candidateFixture('Check nested lookup')], validations: [], answers: [] },
    steps: [{ number: 2, kind: 'VALIDATE' as const, repair: false, investigation: null, validation: null }],
  }] };
  const previous = window.bridge;
  const calls: string[] = [];
  const bridge = { subscribeAgentReview: async () => () => {}, getAgentReview: async () => value,
    askAgentReview: async (_id, finding, revision, body) => { calls.push(`ask:${finding}:rev${revision}:${body}`); return value; },
    stopAgentReview: async () => { calls.push('stop'); return value; },
  } satisfies Pick<Bridge, 'subscribeAgentReview' | 'getAgentReview' | 'askAgentReview' | 'stopAgentReview'>;
  Object.defineProperty(window, 'bridge', { configurable: true, writable: true, value: bridge });
  function Surface() {
    const [tab, setTab] = useState<'review' | 'files'>('review');
    return <>
      <PullDetailHeader pr={pr({ number: 30304, repo: value.repo })} detail={null} tab={tab} review={value}
        onTab={next => setTab(next === 'review' ? 'review' : 'files')}
        onRefresh={async () => {}} onReviewSubmitted={() => {}} refreshing={false} pendingComments={[]} />
      <div className="pull-detail__body pull-detail__review" hidden={tab !== 'review'}>
        <AgentReviewTab review={value} workspaceId={value.workspaceId} viewer={null} ownStream={false}
          onReviewChange={() => {}} focusFindingId={null} onNavigateToChanges={() => {}} />
      </div>
    </>;
  }
  host.style.cssText = 'display:flex;flex-direction:column;width:1060px;height:900px;background:white';
  const root = createRoot(host);
  flushSync(() => root.render(<Surface />));
  return { calls, review: value, close: () => {
    flushSync(() => root.unmount());
    Object.defineProperty(window, 'bridge', { configurable: true, writable: true, value: previous });
  } };
}

export async function run() {
  const host = document.createElement('div');
  document.body.append(host);
  const fixture = preview(host);
  const button = (selector: string, label: string) => {
    const found = [...host.querySelectorAll<HTMLButtonElement>(selector)].find(item => item.textContent?.trim().startsWith(label));
    assert(found !== undefined, `Missing ${label}`);
    return found;
  };
  try {
    await settle();
    const head = fixtureElement('.rh', host, 'The review head must sit in the page');
    assert(host.querySelector('.pull-detail__subtoolbar .sm-btn') === null && head.textContent?.includes('Reviewing') === true, 'Review controls must sit above the cards, not in the WorkBench tab row');
    assert(host.querySelector('[aria-label="What changed"]') === null && host.querySelector('[role="tab"][aria-selected]')?.closest('.rh') == null,
      'The review must not carry its own explanation or tabs');
    const scroll = fixtureElement('.review-comment-scroll', host);
    const card = (index: number) => [...host.querySelectorAll<HTMLElement>('[data-finding-id]')][index];
    const round = () => fixtureElement<HTMLButtonElement>('.rh__round', host);
    const pick = async (label: string) => {
      round().click(); await settle();
      const items = [...host.querySelectorAll<HTMLButtonElement>('.rh .sm-menu [role="menuitemradio"]')];
      const item = items.find(each => each.textContent?.startsWith(label));
      assert(item !== undefined, `Missing ${label}`);
      const menu = fixtureElement('.rh .sm-menu', host).getBoundingClientRect();
      const column = fixtureElement('.sm-review', host).getBoundingClientRect();
      assert(menu.left >= column.left && menu.right <= column.right, 'The round menu must stay inside the review column');
      item.click(); await settle();
      return items.map(each => each.textContent).join('|');
    };
    assert(round().textContent === 'Round 9' && card(0).getBoundingClientRect().height === 0 && host.textContent?.includes('No findings in this round.') === true,
      'Findings must open on the newest round');
    const listed = await pick('Round 1');
    assert(listed.startsWith('All rounds2|Round 9') && listed.split('|').length === 10 && listed.includes('Round 1d9a0c41'), 'The menu must list every round newest first, with its commit and count');
    const groups = () => [...host.querySelectorAll('.sm-group')].map(item => item.textContent).join('|');
    assert(round().textContent === 'Round 1' && card(0).getBoundingClientRect().height > 0 && groups() === 'Resolved · 1',
      'Picking an older round must show its findings, the resolved one after the open one, without a round label');
    const top = head.getBoundingClientRect().top;
    host.style.height = '320px'; await settle();
    scroll.scrollTop = 120; await settle();
    assert(head.getBoundingClientRect().top === top && scroll.scrollTop > 0, 'The head must stay put while the cards scroll');
    scroll.scrollTop = 0;
    host.style.height = '900px'; await settle();
    button('.fc button', 'Ask').click(); await settle();
    const draft = fixtureElement<HTMLTextAreaElement>('textarea', card(0), 'A finding’s own question must open in its card');
    changeInput(draft, 'Keep this private draft'); await settle();
    await pick('Round 9');
    assert(card(0).getBoundingClientRect().height === 0, 'Returning to the newest round must hide older findings');
    await pick('All rounds');
    assert(card(0).querySelector('textarea')?.value === 'Keep this private draft', 'Switching rounds must retain a finding draft and its card instance');
    assert(groups().startsWith('Round 1d9a0c41'), 'All rounds must group findings under the round that found them');
    fixtureElement<HTMLButtonElement>('[aria-label="Ask the reviewer"]', host).click(); await settle();
    const panel = fixtureElement('[aria-label="Ask the reviewer"].sm-panel', host, 'Asking about the whole review must open its one panel');
    assert(panel.getBoundingClientRect().top < card(0).getBoundingClientRect().top, 'The panel must open above the cards');
    changeInput(fixtureElement<HTMLTextAreaElement>('textarea', panel), 'Explain the boundary'); await settle();
    button('.sm-panel button', 'Queue question').click(); await settle();
    assert(fixture.calls[0] === 'ask:null:rev1:Explain the boundary', 'A whole-review question must target no finding and the reviewed revision');
    // The tab row above has its own least width; the Summary itself must also fit a task's side panel.
    for (const width of [600, 420, 380]) {
      host.style.width = `${width}px`; await settle();
      const wide = [...width < 420 ? [] : [host], scroll, head, ...host.querySelectorAll<HTMLElement>('.fc')].filter(each => each.getBoundingClientRect().height > 0 && each.scrollWidth > each.clientWidth + 1);
      assert(wide.length === 0, `A ${width}px pane must wrap without horizontal overflow: ${wide.map(each => `${each.className || 'host'} ${each.scrollWidth}/${each.clientWidth}`).join(', ')}`);
    }
    assert(getComputedStyle(fixtureElement('.rh .sm-local__more', host)).display === 'none', 'A narrow head must keep the lock and Local, and drop the rest');
    fixtureElement<HTMLButtonElement>('[role="tab"][aria-label="Changes"]', host).click(); await settle();
    fixtureElement<HTMLButtonElement>('[role="tab"][aria-label="Summary"]', host).click(); await settle();
    button('.rh button', 'Stop').click(); await settle();
    assert(fixture.calls.at(-1) === 'stop', 'Stop must remain wired after returning to Summary');
    return [{ name: 'Summary keeps its head, rounds, discussions and narrow layouts' }];
  }
  catch (error) { return [{ name: 'Summary layout', error: errorMessage(error) }]; }
  finally { fixture.close(); host.remove(); }
}
