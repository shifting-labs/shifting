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
import { prDetail } from '../../fixtures/pullRequest';
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../../fixtures/reactFixture';
import type { AgentTurnDto, Bridge, PullRequestDetailDto } from '../../../types';
import { parseAgentEventSequence, type AgentEventEnvelope } from '../../../agents/events';
import eventFixture from '../../../agents/fixtures/agent-events-v2.json';
import { parseAgentTurn } from '../../../agents/contracts';
import contracts from '../../../agents/fixtures/agent-contracts-v1.json';
import { createPreviewBridge } from '../../../agents/fixtures/previewBridge';
import PullsScreen from '../../PullsScreen';
import type { ReviewMessageDto, ReviewRunDto } from '../contracts';
import type { LocalReviewThreadDto } from '../../local-review/types';
import { reviewFixture } from './review';
import '../../../css/base.css';
import '../../../css/agents.css';
import '../../../css/agent-review.css';
import { element as fixtureElement, assert, settle } from '../../../fixtures/harness';

const internal = 'Review frozen scope. Use review_get_context, review_save_finding and review_finish. Reply privately with review_reply. Selected card: internal context.';
const base = reviewFixture();
const viewerAvatar = `data:image/svg+xml,${encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="22" height="22"><circle cx="11" cy="11" r="11" fill="blue"/></svg>')}`;
const original = base.runs[0];
const current: ReviewRunDto = { ...original, id: 'run-2', ordinal: 2, headSha: 'b'.repeat(40), turnIds: ['turn-review'] };
// Every question about no finding opens the review's one thread, whichever round it was asked in.
const question = (id: string, run = current, findingId: string | null = null): ReviewMessageDto => ({
  id, author: 'USER', body: `Explain ${id} in detail. ` + 'Keep the complete original question available. '.repeat(8),
  findingId, runId: run.id, targetRevision: 1,
  turnId: `turn-${id}`, queuedInputId: null, createdAt: run.createdAt,
});
const purpose = question('purpose');
const reply = question('reply');
const commit = question('commit');
const finding = question('finding', current, base.findings[0].id);
const older = question('older', original);
const limitations = question('limitations', original);
const review = { ...base, state: 'CLOSED' as const, runs: [original, current], latestCompletedRunId: current.id,
  observedHeadSha: current.headSha, shiftingTurnIds: current.turnIds, messages: [purpose, reply, commit, finding, older, limitations],
  findings: [{ ...base.findings[0], runId: current.id, state: 'RESOLVED' as const, validatedHeadSha: current.headSha }],
};
const local: LocalReviewThreadDto = {
  id: 'local-navigation', taskId: review.task.id, taskVersion: review.task.version, laneId: 'codex', workspaceId: review.workspaceId,
  repo: review.repo, number: review.number, path: 'src/Example.java', side: 'RIGHT', startLine: 12, line: 13,
  baseSha: current.baseSha, headSha: current.headSha, code: 'return fieldId;', resolved: true, version: 1,
  createdAt: current.createdAt, updatedAt: current.createdAt,
  messages: [{ id: 'local-question', author: 'USER', body: 'Why is this field ID returned?', createdAt: current.createdAt,
    turnId: 'turn-local', queuedInputId: null, messageEventId: null, deliveryState: 'COMPLETED', deliveryError: null }],
};
const source = parseAgentEventSequence(eventFixture.events)[0];
assert(source.type === 'user_message', 'Fixture needs a user event');
const events: AgentEventEnvelope[] = [];
const input = (turnId: string, text: string, deliveryKind: 'TURN' | 'STEER' = 'TURN') => {
  const sequence = events.length + 1;
  events.push({ ...source, taskId: review.task.id, turnId, sequence, eventId: `navigation-event-${sequence}`,
    source: { ...source.source, providerTurnId: turnId, providerItemId: `input-${sequence}`, providerEventId: `event-${sequence}` },
    payload: { text, deliveryKind, attachments: [] } });
};
input('turn-review', internal);
input('turn-review', 'Also check cancellation separately.', 'STEER');
for (const message of review.messages) {
  assert(message.turnId !== null, 'Saved questions need a delivered turn');
  input(message.turnId, internal);
}
input('turn-local', internal);
input('turn-ordinary', 'Please keep my ordinary question visible.');
const detail: PullRequestDetailDto = prDetail({
  id: 42, repo: review.repo, number: review.number, title: 'Resolve nested sort fields in Iceberg', htmlUrl: null, draft: true,
  mergeable: null, mergeableState: null, author: 'alice', updatedAt: null,
  baseRef: 'master', headRef: 'nested-fields', body: 'Support nested struct fields in the sort order.',
  additions: 12, deletions: 3, changedFiles: 2,
  viewerCanWrite: false,
});

export async function run(): Promise<string[]> {
  const agent = createPreviewBridge(review.workspaceId);
  const bridge = {
    findPullRequestTask: async () => null,
    getWorkspaceHostingViewer: async () => 'reader',
    fetchRepoUsers: async (repository, workspaceId) => {
      assert(repository === review.repo && workspaceId === review.workspaceId, 'Viewer avatars must come from the selected repository');
      return [{ login: 'reader', avatarUrl: viewerAvatar, bot: false }];
    },
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'reader', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0,
      following: 0, bio: null, location: null, company: null, email: null }),
    getModelSettings: agent.getModelSettings,
    getAgentTurn: async id => ({ ...parseAgentTurn(contracts.turn), id, taskId: review.task.id,
      createdAt: current.createdAt, startedAt: current.createdAt, endedAt: current.endedAt } as AgentTurnDto),
    getAgentReview: async id => { assert(id === review.id, 'Navigation must retain the selected review'); return review; },
    readAgentReviewHistory: async (id, taskId) => {
      assert(id === review.id && taskId === review.task.id, 'Replay must keep the review and task identity');
      return { events, firstSequence: events[0]?.sequence ?? null, lastSequence: events.at(-1)?.sequence ?? null, beforeCursor: null, afterCursor: null, latestSequence: events.length };
    },
    fetchAttentionPrs: async () => ({ etag: null, prs: [] }),
    fetchPullRequestDetailByRef: async () => detail,
    refreshPullRequestDetailByRef: async () => ({ full: true as const, detail, status: null }),
    listLocalReviewComments: async () => [local],
    fetchPrDiffFiles: async () => [],
    fetchPrDiffCommits: async () => [],
    readWorktreeChanges: async (_host, request) => ({ scope: request.scope, selectedCommit: request.commit ?? null,
      sourceFingerprint: 'review-head', baseSha: 'base', headSha: 'head', baseLabel: 'main', branch: 'review',
      files: [], commits: [], staged: [], unstaged: [], untracked: [], truncated: false }),
    recordRecentTouch: async () => {},
  } satisfies Pick<Bridge, 'findPullRequestTask' | 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchRepoUsers' | 'fetchWorkspaceHostingAttention' | 'getModelSettings' | 'getAgentTurn' | 'getAgentReview' | 'readAgentReviewHistory'
    | 'fetchAttentionPrs' | 'fetchPullRequestDetailByRef' | 'refreshPullRequestDetailByRef' | 'listLocalReviewComments'
    | 'fetchPrDiffFiles' | 'fetchPrDiffCommits' | 'readWorktreeChanges' | 'recordRecentTouch'>;
  const previous = window.bridge;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot('main');
  host.style.cssText = 'height: 850px; width: 1500px; max-width: 100vw';
  const results: string[] = [];
  const button = (scope: Element, text: string) => {
    // A view switch in the bar is an icon; its label is the tooltip.
    const found = scope.querySelector<HTMLButtonElement>(`[role="tab"][aria-label^="${text}"]`)
      ?? [...scope.querySelectorAll<HTMLButtonElement>('button')].find(item => item.textContent?.includes(text));
    assert(found !== undefined, `Missing ${text} button`);
    return found;
  };
  try {
    flushSync(() => root.render(<PullsScreen initialPr={{ repo: review.repo, number: review.number }} initialReviewId={review.id}
      repositoryScope={{ workspaceId: review.workspaceId, repository: review.repo }} reviewWorkspace={{}} />));
    for (let attempt = 0; attempt < 20 && host.querySelectorAll('.agt-instruction').length < 8; attempt++) await settle();
    const conversation = host.querySelector<HTMLElement>('.agr-workspace-conversation');
    const pane = host.querySelector<HTMLElement>('.pull-detail');
    assert(conversation !== null && pane !== null && conversation.parentElement === pane.parentElement,
      'Review requests and destinations must render in the actual sibling conversation and PR panes');
    assert(![...pane.querySelectorAll('.tb-link')].some(link => link.textContent?.includes('Reviewer')),
      'A standalone review is the screen you are on, so its bar does not link Reviewer');
    assert(conversation.querySelectorAll('.agt-instruction').length === 8, 'Replay must compact the generated request, six discussions and local question');
    assert(!conversation.innerText.includes('review_get_context') && !conversation.innerText.includes('review_reply')
      && !conversation.innerText.includes('Selected card:'), 'Sent prompts must start folded');

    assert(conversation.textContent?.includes('Also check cancellation separately.') === true
      && conversation.textContent?.includes('Please keep my ordinary question visible.') === true,
    'Ordinary user text and steering must remain visible');
    const request = (turnId: string) => {
      const card = conversation.querySelector<HTMLElement>(`[data-history-anchor="${turnId}"] .agt-instruction`);
      assert(card !== null, `Missing compact request for ${turnId}`);
      return card;
    };
    for (const card of conversation.querySelectorAll<HTMLElement>('.agt-instruction')) {
      assert(card.getBoundingClientRect().height <= 40, 'Long requests must collapse to one row');
      const toggle = card.querySelector<HTMLButtonElement>('.agt-instruction__toggle');
      const open = card.querySelector<HTMLButtonElement>('.agt-instruction__open');
      assert(toggle !== null && open !== null && toggle !== open, 'Opening the review and expanding text must be separate keyboard actions');
    }
    assert(request('turn-review').textContent?.includes('Review pull request') === true,
      'The initial generated request must use the same compact presentation');
    assert(request('turn-reply').textContent?.includes('Reply to review') === true, 'Repeated discussion input must retain its reply label');
    results.push('Actual review workspace replays one-row instruction cards and preserves ordinary input');

    const target = (selector: string) => {
      const element = pane.querySelector<HTMLElement>(selector);
      assert(element !== null, `Missing right-pane destination ${selector}`);
      return element;
    };
    const verifyTarget = async (selector: string) => {
      await settle();
      const destination = target(selector);
      const disclosure = destination.matches('details') ? destination as HTMLDetailsElement : destination.querySelector<HTMLDetailsElement>('details');
      // A panel has no disclosure of its own; it is drawn only while it is open.
      assert(disclosure === null ? destination.getBoundingClientRect().height > 0 : disclosure.open, `Navigation must expand destination ${selector}`);
      assert(document.activeElement === destination || destination.contains(document.activeElement), `Navigation must focus ${selector} in the right pane; active ${document.activeElement?.outerHTML.slice(0, 200)}`);
      const summary = disclosure?.querySelector('summary') ?? destination;
      const viewport = pane.getBoundingClientRect();
      for (let attempt = 0; attempt < 60; attempt++) {
        const rect = summary.getBoundingClientRect();
        if (rect.top >= viewport.top && rect.bottom <= viewport.bottom) return;
        await settle();
      }
      throw new Error(`Navigation must scroll ${selector} into the visible right pane`);
    };
    const open = async (turnId: string, selector: string) => {
      const card = request(turnId);
      const control = card.querySelector<HTMLButtonElement>('.agt-instruction__open');
      assert(control !== null && /^Open .+ in Summary$/.test(control.getAttribute('aria-label') ?? ''),
        'Request navigation must have an explicit accessible destination');
      control.click();
      await verifyTarget(selector);
    };
    const activityPanel = '.sm-panel[aria-label="Activity"]';
    const askPanel = '.sm-panel[aria-label="Ask the reviewer"]';
    button(pane, 'Changes').click(); await settle();
    assert(pane.querySelector('[aria-label="Changes source"]') === null, 'Changes must stay on the published PR without a source selector');
    await open('turn-review', `[data-review-card="${current.id}:details"]`);
    assert(target(`[data-review-card="${current.id}:details"]`).matches(activityPanel) && button(pane, 'Summary').getAttribute('aria-selected') === 'true',
      'The review request must open its run’s Activity in Summary');
    button(pane, 'Overview').click(); await settle();
    await open('turn-commit', `[data-review-card="${current.id}:ask"]`);
    const thread = target(`[data-review-card="${current.id}:ask"]`);
    assert(thread.matches(askPanel) && pane.querySelector(activityPanel) === null, 'A question about no finding must open the review’s one thread in place of Activity');
    assert(thread.textContent?.includes(purpose.body.trim()) === true && !thread.textContent.includes(finding.body.trim()),
      'The whole-review thread must hold the questions about no finding, and none about a finding');
    fixtureElement<HTMLButtonElement>('[aria-label="Close"]', thread, 'The thread must close').click(); await settle();
    assert(pane.querySelector(askPanel) === null, 'A closed panel must leave the Summary');
    pane.querySelector<HTMLElement>('.agr-summary > .review-comment-scroll')?.scrollTo(0, 0);
    await open('turn-commit', `[data-review-card="${current.id}:ask"]`);
    await open('turn-finding', '[data-finding-id="finding-1"]');
    const userAvatar = target('[data-finding-id="finding-1"]').querySelector<HTMLImageElement>('.sm-msg img[alt="reader"]');
    assert(userAvatar?.src === viewerAvatar && userAvatar.complete && userAvatar.naturalWidth > 0,
      'Saved user messages must display the repository account avatar');
    button(pane, 'Changes').click(); await settle();
    const localCard = request('turn-local');
    const inPlace = localCard.querySelector<HTMLButtonElement>('.agt-instruction__open');
    assert(inPlace !== null && !/in Summary$/.test(inPlace.getAttribute('aria-label') ?? ''), 'A code discussion card must not lead to Summary');
    inPlace.click(); await settle();
    assert(button(pane, 'Changes').getAttribute('aria-selected') === 'true' && localCard.classList.contains('is-open')
      && localCard.querySelector('[data-local-review-thread="local-navigation"]') !== null,
    'A code discussion card must open its thread in place and leave the pane on Changes');
    results.push('Clicking cards changes PR tabs, opens, focuses and scrolls the Activity, whole-review thread and finding cards; code discussions open in place');

    // An older round's question still belongs to the review's one thread; the Summary says which earlier review it shows.
    const earlier = () => [...pane.querySelectorAll<HTMLElement>('.sm-row')].find(row => row.textContent?.includes('Earlier review')) ?? null;
    await open('turn-older', askPanel);
    assert(earlier()?.textContent?.includes(`head ${original.headSha.slice(0, 7)}`) === true,
      'An older round’s question must show which earlier review it was asked on');
    assert(target(askPanel).textContent?.includes(purpose.body.trim()) === true, 'An older question must open the same whole-review thread');
    await open('turn-reply', `[data-review-card="${current.id}:ask"]`);
    assert(earlier() === null, 'Returning to the current reply must restore the latest review');
    const replyCard = request('turn-reply');
    const toggle = fixtureElement<HTMLButtonElement>('.agt-instruction__toggle', replyCard, 'Reply must have its own disclosure');
    toggle.click(); await settle();
    assert(toggle.getAttribute('aria-expanded') === 'true' && replyCard.querySelector('.agt-instruction__prompt > pre')?.textContent === internal,
      'The separate disclosure must expose the exact sent prompt');
    results.push('Repeated clicks, older-run identity and sent-prompt disclosure work');
    const tabs = fixtureElement<HTMLElement>('[aria-label="Open pages"]', host, 'The pull request is a page beside the conversation');
    assert(host.querySelector('.work-head__number')?.textContent === ` #${review.number}` && tabs.getBoundingClientRect().left >= conversation.getBoundingClientRect().right - 1,
      'Its tab and its header name the pull request beside the conversation');
    fixtureElement<HTMLButtonElement>(`[aria-label="Close #${review.number}"]`, tabs, 'The tab closes the pull request').click(); await settle();
    assert(pane.isConnected === false && conversation.offsetWidth === conversation.parentElement?.offsetWidth, 'Closing the pull request gives the conversation the page');
    button(conversation, `#${review.number}`).click(); await settle();
    assert(host.querySelector('[aria-label="Open pages"]') !== null, 'The conversation brings its pull request back');
    results.push('The pull request opens and closes as a tab beside its review');
    return results;
  }
  finally { dispose(); Object.assign(window, { bridge: previous }); }
}
