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
import { NO_AGENT_CAPABILITIES } from '../../agents/capabilities';
import type { BriefDto, BriefRulesDto, BriefSubject } from '../../artifacts/contracts';
import { assert, button, element, runScenarios, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import type { AgentPendingApprovalDto, Bridge, ModelSettingsDto } from '../../types';
import AgentReviewTab from '../agent-review/AgentReviewTab';
import PullBrief from '../PullBrief';
import { prDetail } from './pullRequest';
import { NO_BRIEF, SAMPLE_BRIEF, SAMPLE_HEAD, summarySample, type SummaryState } from './summarySample';
import '../../css/base.css';
import '../../css/pulls.css';
import '../../css/agents.css';
import '../../css/markdown-editor.css';
import '../../css/agent-review.css';
import '../../css/review-summary.css';

const CATALOG: ModelSettingsDto = {
  agents: [{ type: 'REVIEW', explicit: true, configId: 'claude', label: 'Claude', model: 'opus', modelLabel: 'Opus', effort: 'high' }],
  providers: [{ id: 'claude', label: 'Claude', readiness: 'READY', diagnostic: '', capabilities: { ...NO_AGENT_CAPABILITIES, permissionPolicies: ['AUTO'] },
    selectedModel: 'opus', selectedEffort: 'high', models: [{ id: 'opus', name: 'Opus', description: '', efforts: ['high'], defaultEffort: 'high' }] }],
  apiKeys: [], keyProviders: [],
};

const APPROVAL: AgentPendingApprovalDto = {
  approvalId: 'approval-1', taskId: 'task-1', turnId: 'turn-1', source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: null, providerEventId: null },
  occurredAt: '2026-11-29T14:21:00Z', expiresAt: '2026-11-29T15:21:00Z',
  title: 'Should a retry also cover HTTP 429, or only 5xx and timeouts?', detail: 'The description says “transient errors”, and HttpTransport.java:240 maps 429 to RateLimitedException.',
  approvalKind: 'question', scope: [], sandboxed: true, availableDecisions: ['ALLOW', 'DENY'], actionable: true,
};

type Mounted = { stored: BriefDto; rules: BriefRulesDto; writes: number; subjects: BriefSubject[]; saved: BriefRulesDto[]; shown: Parameters<Bridge['showArtifact']>[];
  asked: string[]; index: number; read: (section: string, index: boolean) => void; close: () => void };

/**
 * Draws one state of a Summary over a bridge that answers from the sample; `close` puts the real bridge back. With `taskId` it is the
 * Summary of a task that has no pull request yet.
 */
export function preview(host: HTMLElement, state: SummaryState, render: (node: React.JSX.Element) => void, taskId?: string): Mounted {
  const sample = summarySample(state);
  const previous = window.bridge;
  let reading: ((value: { section: string; index: boolean }) => void) | null = null;
  const mounted: Mounted = { stored: sample.brief, rules: sample.rules, writes: 0, subjects: [], saved: [], shown: [], asked: [], index: 0,
    read: (section, index) => reading?.({ section, index }),
    close: () => Object.defineProperty(window, 'bridge', { configurable: true, value: previous }) };
  let review = sample.review;
  const bridge = {
    getBrief: async (_workspaceId, subject) => { mounted.subjects.push(subject); return mounted.stored; },
    writeBrief: async () => { mounted.writes += 1; mounted.stored = { ...mounted.stored, writingSince: new Date(Date.now() - 42_000).toISOString(), failure: null }; return mounted.stored; },
    getBriefRules: async () => mounted.rules,
    saveBriefRules: async (_workspaceId, next) => { mounted.saved.push(next); mounted.rules = next; return next; },
    showArtifact: async (...args) => { mounted.shown.push(args); },
    toggleArtifactIndex: async () => { mounted.index += 1; },
    onArtifactReader: listener => { reading = listener; return () => { reading = null; }; },
    onArtifactReading: () => () => {},
    getModelSettings: async () => CATALOG,
    refreshModelSettings: async () => CATALOG,
    fetchPrDiffCommits: async () => [
      { sha: 'a1b2c3d0a1b2c3d4e5f60718293a4b5c6d7e8f91', parentSha: null, message: 'Retry failed upload chunks', author: 'sam', authoredAt: '2026-11-27T10:00:00Z' },
      { sha: 'b7c41e20a1b2c3d4e5f60718293a4b5c6d7e8f93', parentSha: null, message: 'Resume multipart sessions from the last confirmed part', author: 'sam', authoredAt: '2026-11-28T10:00:00Z' },
      { sha: SAMPLE_HEAD, parentSha: null, message: 'Cap backoff and add jitter', author: 'sam', authoredAt: '2026-11-29T12:00:00Z' },
    ],
    subscribeAgentReview: async () => () => {},
    getAgentReview: async () => { if (review === null) throw new Error('No review'); return review; },
    askAgentReview: async (_id, _finding, _revision, body) => { mounted.asked.push(body); if (review === null) throw new Error('No review'); return review; },
    readAgentReviewApprovals: async () => state === 'waiting' ? [APPROVAL] : [],
    readAgentReviewHistory: async () => ({ events: [], firstSequence: null, lastSequence: null, beforeCursor: null, afterCursor: null, latestSequence: 0 }),
    readAgentReviewEvents: async () => [],
  } satisfies Pick<Bridge, 'getBrief' | 'writeBrief' | 'getBriefRules' | 'saveBriefRules' | 'showArtifact' | 'toggleArtifactIndex' | 'onArtifactReader' | 'onArtifactReading'
    | 'getModelSettings' | 'refreshModelSettings' | 'fetchPrDiffCommits' | 'subscribeAgentReview' | 'getAgentReview' | 'askAgentReview' | 'readAgentReviewApprovals'
    | 'readAgentReviewHistory' | 'readAgentReviewEvents'>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  const detail = prDetail({ repo: 'owner/repo', number: 482, headSha: SAMPLE_HEAD, changedFiles: 41, author: 'sam',
    title: 'Retry failed upload chunks with backoff and resume interrupted multipart sessions from the last confirmed part' });
  function Surface() {
    const [value, setValue] = useState(review);
    const workspaceId = sample.watched ? 'workspace-1' : undefined;
    return <div className="pull-detail__body pull-detail__review" style={{ width: '100%', height: '100%' }}>
      <PullBrief workspaceId={workspaceId} repo="owner/repo" number={taskId === undefined ? 482 : undefined} taskId={taskId}
        headSha={state === 'behind' ? 'c3d4e5f0a1b2c3d4e5f60718293a4b5c6d7e8f94' : SAMPLE_HEAD} active>
        {brief => <AgentReviewTab detail={detail} workspaceId={workspaceId} viewer={{ login: 'riley', avatarUrl: null }} review={value}
          onReviewChange={next => { review = next; setValue(next); }} brief={brief} ownStream={false} focusFindingId={null}
          pending={state === 'main' || state === 'behind' ? { count: 3, cards: <p className="sm-muted sm-small">Three comments wait in your draft review.</p> } : undefined}
          onNavigateToChanges={() => {}} onOpenWorkspace={() => {}} />}
      </PullBrief>
    </div>;
  }
  host.style.cssText += ';display:flex;flex-direction:column';
  render(<Surface />);
  return mounted;
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const { host, root, dispose } = createFixtureRoot();
  host.style.cssText = 'width: 1100px; height: 700px';
  // The page polls on an interval while a brief is being written; the fixture runs that poll itself.
  const originalInterval = window.setInterval;
  let poll: (() => void) | null = null;
  window.setInterval = ((handler: TimerHandler, delay?: number, ...args: unknown[]): number => {
    if (delay !== 2_000 || typeof handler !== 'function') return originalInterval(handler, delay, ...args);
    poll = () => handler();
    return 1_000_001;
  }) as typeof window.setInterval;
  let mounted: Mounted | null = null;
  const mount = async (state: SummaryState, taskId?: string) => {
    mounted?.close();
    flushSync(() => root.render(null));
    const next = preview(host, state, node => flushSync(() => root.render(node)), taskId);
    mounted = next;
    await settle();
    return next;
  };
  try {
    return await runScenarios([
      ['Only a click writes the brief, and its page opens beside the review', async () => {
        const page = await mount('start');
        await until(() => button('Start review', host) !== null && !button('5 rules', host).disabled, 'Offer the two starts together');
        assert(host.querySelector('.sm-center .sm-rows')?.querySelectorAll('.sm-row').length === 2 && host.querySelector('.sm-brief') === null, 'The two starts share one block and no pane is open');
        const written = () => page.writes;
        assert(written() === 0 && page.shown.every(([target]) => target === null), 'Nothing is written or shown unasked');
        assert(page.subjects.length > 0 && page.subjects.every(subject => subject.pull?.repo === 'owner/repo' && subject.pull.number === 482 && subject.taskId === undefined),
          'The brief is asked for by its pull request');
        button('Write brief', host).click(); await settle();
        assert(written() === 1, 'The click asks for this pull request’s brief');
        await until(() => host.querySelector('.sm-brief .sm-writing') !== null && host.querySelector('.sm-review .sm-row.is-start') !== null, 'Open the pane at once, with the review start beside it');
        assert(/Writing brief0:4[2-9]/.test(element('.sm-brief .bb', host).textContent ?? ''), 'The bar says it is being written, and since when');
        page.stored = { ...SAMPLE_BRIEF, pages: [{ ...SAMPLE_BRIEF.pages[0], verdict: 'NOT_GOOD' }] };
        assert(poll !== null, 'A brief being written is read again');
        poll(); await settle();
        await until(() => host.querySelector('.sm-rect .artifacts-page__view') !== null, 'Show the page in the pane');
        const review = element('.sm-review', host).getBoundingClientRect();
        const pane = element('.sm-brief', host).getBoundingClientRect();
        assert(Math.abs(pane.width - 560) <= 1 && review.width >= 360 && pane.left >= review.right, 'The brief keeps its reading width beside the review');
        assert(element('.sm-verdict.is-bad', host).textContent === 'Not good', 'The verdict leads the bar');
        assert(element('.sm-behind', host).title === 'Written from 9f8e7d6. The pull request is now at f9e8d7c.' && button('Update', host) !== null, 'A brief behind the head says so and offers to update');
        await until(() => page.shown.some(([target, bounds]) => target?.artifactId === 'artifact-1' && target.pageId === 'v1' && target.bare === true && bounds !== null),
          'The page shows without its own bar');
      }],
      ['The bar drives the page, and nothing opens over it', async () => {
        const page = await mount('main');
        await until(() => host.querySelector('.sm-rect .artifacts-page__view') !== null, 'Show the page');
        page.read('Where it stands', false); await settle();
        assert(element('.bb__section', host).textContent === 'Where it stands', 'The bar names the section being read');
        button('Index', host).click(); await settle();
        assert(page.index === 1, 'Index opens inside the page');
        const rect = element('.sm-rect', host).getBoundingClientRect();
        element<HTMLButtonElement>('.bb__ver', host).click(); await settle();
        const drawer = element('.sm-drawer', host).getBoundingClientRect();
        assert(drawer.bottom <= element('.sm-rect', host).getBoundingClientRect().top + 1 && element('.sm-rect', host).getBoundingClientRect().top > rect.top, 'Versions push the page down');
        assert([...host.querySelectorAll('.sm-drawer .sm-menu__meta')].map(each => each.textContent).join() === 'Not good,Good', 'Each version tells its own verdict');
        element<HTMLButtonElement>('.sm-drawer .sm-menu__i:last-child', host).click(); await settle();
        await until(() => page.shown.at(-1)?.[0]?.pageId === 'v1', 'Picking a version loads it');
        assert(element('.bb__ver', host).textContent?.includes('older') === true && element('.sm-verdict', host).textContent === 'Good', 'An older version says so, with its own verdict');
        button('Read the brief in the whole area', host).click(); await settle();
        assert(host.querySelector('.sm-rail.is-left') !== null && element('.sm-review', host).hidden, 'Reading folds the review to a rail');
        button('Show the review', host).click(); await settle();
        button('Collapse the brief', host).click(); await settle();
        assert(host.querySelector('.sm-brief') === null && host.querySelector('.sm-rail:not(.is-left)') !== null, 'Collapsing folds the brief to a rail');
        assert(page.shown.at(-1)?.[0] === null, 'A collapsed brief shows no page');
      }],
      ['Rules open the Add a rule dialog over the page, on this repository’s pull request rules', async () => {
        const page = await mount('norules');
        await until(() => !button('Rules', host).disabled, 'Load the rules');
        assert(host.querySelector('.sm-verdict') === null, 'No rules, no verdict');
        button('Rules', host).click(); await settle();
        const dialog = element<HTMLDialogElement>('dialog.setw-dialog', host);
        assert(dialog.open && host.querySelector('.sm-rect') !== null, 'The dialog opens over the brief, which stays');
        await until(() => page.shown.at(-1)?.[1] === null, 'The native page steps aside while the dialog is open');
        assert(element('[role="radio"][aria-checked="true"]', dialog).textContent === 'A pull request is good if…', 'It opens on pull request rules');
        assert(element<HTMLSelectElement>('select[aria-label="Applies to"]', dialog).value === 'workspace-1', 'For this repository alone');
        assert(element('[aria-label="What the brief then shows"]', dialog).textContent?.includes('Not good') === true, 'It shows what a rule does to the brief');
        button('All CI checks pass', dialog).click(); await settle();
        assert(element<HTMLTextAreaElement>('textarea[aria-label="Rules"]', dialog).value === 'All CI checks pass', 'A suggestion fills the box');
        button('Save rule', dialog).click();
        await until(() => host.querySelector('dialog.setw-dialog') === null, 'Saving closes the dialog');
        assert(page.saved.length === 1 && page.saved[0].repository === 'All CI checks pass' && page.saved[0].everywhere === '', 'The rule joins this repository’s list');
        await until(() => host.querySelector('.bb .sm-ibc')?.textContent === '1', 'The bar counts the rule');
      }],
      ['A failed write says why and keeps what was there', async () => {
        await mount('briefFail');
        await until(() => host.querySelector('.sm-drawer.is-failed') !== null, 'Say why the update left no page');
        assert(element('.sm-drawer.is-failed', host).getAttribute('role') === 'alert' && host.querySelector('.sm-rect .artifacts-page__view') !== null, 'The old version stays readable');
        button('Dismiss', host).click(); await settle();
        assert(host.querySelector('.sm-drawer') === null, 'The reason can be dismissed');
        await mount('reviewFail');
        await until(() => host.querySelector('.sm-failed') !== null, 'A first failed write keeps the pane with its reason');
        assert(element('.sm-failed', host).textContent?.includes('without writing a page') === true && button('Try again', element('.sm-failed', host)) !== null, 'It offers to try again');
      }],
      ['A task’s work has the same brief, under the review in a narrow panel', async () => {
        host.style.width = '960px';
        try {
          const page = await mount('behind', 'task-1');
          await until(() => host.querySelector('.sm-rect .artifacts-page__view') !== null, 'Show the page');
          assert(page.subjects.length > 0 && page.subjects.every(subject => subject.taskId === 'task-1' && subject.pull === undefined), 'The brief is asked for by its task alone');
          assert(host.querySelector('.sm-area.is-stacked') !== null
            && element('.sm-brief', host).getBoundingClientRect().top >= element('.sm-review', host).getBoundingClientRect().bottom - 1, 'Under 1000 px the brief sits below the review');
          assert(element('.sm-behind', host).title === 'Written from a1b2c3d. The task is now at c3d4e5f.', 'A task’s brief says what it is behind');
          button('Update', host).click(); await settle();
          assert(page.writes === 1, 'Update writes the next version of the task’s brief');
        }
        finally { host.style.width = '1100px'; }
      }],
      ['A pull request outside a watched repository has no brief', async () => {
        const page = await mount('unwatched');
        assert(host.querySelector('.sm-brief') === null && button('Watch repository', host) !== null && host.querySelector('.sm-center .sm-row') === null, 'One line and one button');
        assert(page.shown.length === 0 && page.stored === NO_BRIEF, 'Nothing is read or shown');
      }],
    ], () => { poll = null; });
  }
  finally {
    (mounted as Mounted | null)?.close();
    flushSync(() => root.render(null));
    window.setInterval = originalInterval;
    dispose();
  }
}
