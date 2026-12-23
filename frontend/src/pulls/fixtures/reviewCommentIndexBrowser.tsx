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
import { NO_CHAT } from '@shifting/remote/contracts';
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { timelineActivity, timelineComment, prDetail } from './pullRequest';
import type { ReactNode } from 'react';
import type { Bridge, PullTimelineCommentDto } from '../../types';
import { element as fixtureElement, assert, settle, until } from '../../fixtures/harness';
import PullOverview from '../PullOverview';
import { remotePullRequest } from '../model';
import ReviewCommentIndex, { commentIndexTarget } from '../ReviewCommentIndex';
import AgentReviewTab from '../agent-review/AgentReviewTab';
import { reviewFixture } from '../agent-review/fixtures/review';
import type { LocalReviewThreadDto } from '../local-review/types';
import { errorMessage } from '../../errorMessage';
import '../../css/base.css';
import '../../css/pulls.css';
import '../../css/agent-review.css';
import '../../css/review-summary.css';
import '../../css/commits.css';

const base = reviewFixture();
const timestamp = base.createdAt;
const local: LocalReviewThreadDto = {
  id: 'local-index', taskId: base.task.id, taskVersion: base.task.version, laneId: 'codex', workspaceId: base.workspaceId,
  repo: base.repo, number: base.number, path: 'src/Example.java', side: 'RIGHT', startLine: 12, line: 13,
  baseSha: null, headSha: base.observedHeadSha, code: 'return fieldId;', resolved: false, version: 1,
  createdAt: timestamp, updatedAt: timestamp,
  messages: (['USER', 'AGENT'] as const).map((author, index): LocalReviewThreadDto['messages'][number] => ({ id: `local-${index}`, author,
    body: index === 0 ? 'Private question about the field ID' : 'Private agent answer about the field ID',
    createdAt: timestamp, turnId: null, queuedInputId: null, messageEventId: null, deliveryState: null, deliveryError: null })),
};
const localReview = { threads: [local], onReply: async () => {}, onResolve: async () => {}, onRetry: async () => {} };
const comment = (remoteId: number, actor: string, actorBot: boolean, body: string): PullTimelineCommentDto => (timelineComment({ remoteId, actor, actorBot, body, timestamp, reviewId: 2, inReplyToId: remoteId === 4 ? 3 : null }));
const detail = prDetail({
  repo: base.repo, number: base.number, title: 'Review nested field lookup', htmlUrl: null,
  mergeable: null, mergeableState: null, author: 'alice', createdAt: timestamp, updatedAt: timestamp,
  baseRef: 'master', body: 'Resolve nested fields safely.\n\n'.repeat(12),
  additions: 12, deletions: 4, viewerCanWrite: false,
  recentActivity: [
    timelineActivity({ actor: 'alice', eventType: 'commented', timestamp, body: 'Please check the nested field lookup.', remoteId: 1 }),
    timelineActivity({ actor: 'reviewer[bot]', eventType: 'reviewed', timestamp, body: 'One issue needs attention.', remoteId: 2 }, { actorBot: true, state: 'COMMENTED' }),
    timelineActivity({ actor: 'reviewer[bot]', timestamp, remoteId: 30 }, { resolved: false, outdated: true, path: 'src/Example.java', line: 12, side: 'RIGHT',
        comments: [comment(3, 'reviewer[bot]', true, 'Preserve the leaf field ID.'), comment(4, 'alice', false, 'Fixed the lookup.')] }),
  ],
});
const review = { ...base, findings: base.findings.map((finding, index) => ({ ...finding, state: index === 1 ? 'RESOLVED' as const : index === 2 ? 'WITHDRAWN' as const : 'OPEN' as const })),
  messages: base.messages.map(message => ({ ...message, findingId: base.findings[0].id })) };

function Surface({ children }: { children: ReactNode }) {
  return <div style={{ height: 650, width: '100%', display: 'flex', flexDirection: 'column', overflow: 'auto' }}>{children}</div>;
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const previous = window.bridge;
  let writes = 0;
  const bridge = {
    getRepositoryAvatar: async () => null,
    listWorkspaces: async () => [],
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: (await window.bridge.fetchAttentionPrs?.().catch(() => null))?.prs ?? [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0,
      followers: 0, following: 0, bio: null, location: null, company: null, email: null }),
    saveRecentDraft: async () => {},
    onChat: () => () => undefined, getChat: async () => ({ number: 0, state: NO_CHAT }),
  } satisfies Pick<Bridge, 'getRepositoryAvatar' | 'listWorkspaces' | 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'saveRecentDraft' | 'onChat' | 'getChat'>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: new Proxy(bridge, {
    get(target, property) {
      if (property in target) return Reflect.get(target, property);
      return async () => { writes++; throw new Error(`Unexpected bridge call: ${String(property)}`); };
    },
  }) });
  const { host, root, dispose } = createFixtureRoot('main');
  const mount = async (node: ReactNode) => { flushSync(() => root.render(node)); await settle(); await settle(); };
  const marks = () => fixtureElement<HTMLButtonElement>('.review-comment-index__marks', host, 'The comment index must exist');
  const count = () => host.querySelector('.review-comment-index__marks')?.childElementCount ?? 0;
  const list = () => host.querySelector<HTMLElement>('.review-comment-index__list');
  const rows = () => Array.from(list()?.querySelectorAll<HTMLButtonElement>('.pull-comment-list__row') ?? []);
  const middle = (element: Element) => { const box = element.getBoundingClientRect(); return box.top + box.height / 2; };
  /** Points at the mark at `index`. */
  const point = async (index = 0) => {
    await leave();
    marks().dispatchEvent(new MouseEvent('mouseover', { bubbles: true, clientY: middle(marks().children[index]) })); await settle();
  };
  const leave = async () => {
    host.querySelector('.review-comment-index')?.dispatchEvent(new MouseEvent('mouseout', { bubbles: true, relatedTarget: host })); await settle();
  };
  const row = async (text: string) => {
    if (list() === null) await point();
    const found = rows().find(button => button.textContent?.includes(text));
    assert(found !== undefined, `Missing index row: ${text}`);
    return found;
  };
  const has = async (text: string) => { await point(); const found = rows().some(button => button.textContent?.includes(text)); await leave(); return found; };
  const press = async (key: string, target: EventTarget = window, shiftKey = false) => {
    target.dispatchEvent(new KeyboardEvent('keydown', { key, shiftKey, bubbles: true, cancelable: true })); await settle();
  };
  const inView = () => rows().find(button => button.getAttribute('aria-current') === 'true')?.textContent ?? '';
  const checkRailPosition = () => {
    const pane = host.firstElementChild?.getBoundingClientRect();
    const rail = marks().getBoundingClientRect();
    assert(pane !== undefined && Math.abs(rail.left - pane.left) < 1, 'Index must sit at the pane boundary, outside the centered content column');
    assert(Math.abs(rail.top + rail.height / 2 - pane.top - pane.height / 2) < 1, 'Index must stay vertically centered in the visible pane');
  };
  const results: { name: string; error?: string }[] = [];
  try {
    for (const [name, test] of [
      ['PR conversations and collapsed replies', async () => {
        await mount(<Surface><PullOverview pr={remotePullRequest(detail)} detail={detail} localReview={localReview} onRefresh={async () => {}} /></Surface>);
        assert(count() === 4 && marks().getAttribute('aria-label') === 'Comment index, 4 open', 'Each conversation must have one mark, without its replies, the description or events');
        assert(marks().querySelectorAll('.is-first').length === 1 && marks().children[3].classList.contains('is-first'), 'Private questions must stand apart from GitHub comments');
        checkRailPosition();
        await point(1);
        assert(Array.from(list()?.querySelectorAll('h3') ?? [], heading => heading.textContent).join() === 'On GitHub · 3,Only you · 1', 'The list must name its groups');
        const pointed = rows()[1].getBoundingClientRect();
        assert(pointed.top <= middle(marks().children[1]) && pointed.bottom >= middle(marks().children[1]), 'The row for the pointed mark must open at the pointer');
        assert(rows().filter(button => button.classList.contains('is-pointed')).length === 1 && rows()[1].classList.contains('is-pointed'), 'Only the pointed row must be marked');
        assert(inView() === rows()[0].textContent && getComputedStyle(rows()[0]).backgroundColor === 'rgba(0, 0, 0, 0)' && getComputedStyle(rows()[1]).backgroundColor !== 'rgba(0, 0, 0, 0)',
          'Only the pointed row must be filled, not the one in view');
        marks().dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 })); await settle();
        assert(list() === null && document.activeElement?.textContent?.includes('One issue needs attention.') === true, 'A click beside the rows must go to the pointed conversation');
        assert((await row('Please check')).textContent?.includes('aliceComment') === true, 'A comment must say who wrote it');
        const threadRow = (await row('Preserve the leaf field ID.')).textContent ?? '';
        assert(['Example.java:12', 'Outdated', '1 reply'].every(fact => threadRow.includes(fact)), 'A thread must say where it is, its state and its replies');
        assert((await row('Private question')).textContent?.includes('Answered') === true, 'A private question must say it was answered');
        assert(!rows().some(button => button.textContent?.includes('Fixed the lookup.')), 'A reply must not have its own row');
        await leave();
        assert(list() === null, 'Leaving the index must close the list');
        await point();
        await press('Escape', document);
        assert(list() === null, 'Escape must close the list');
        marks().click(); await settle();
        assert(document.activeElement === rows()[1] && inView().includes('One issue needs attention.'), 'Opening by keyboard must focus the conversation in view');
        await press('ArrowDown', rows()[1]);
        assert(document.activeElement === rows()[2], 'The arrow keys must move through the rows');
        await press('Escape', rows()[2]);
        assert(list() === null && document.activeElement === marks(), 'Escape must hand the focus back to the marks');
        const thread = fixtureElement<HTMLDetailsElement>('.pr-inline-thread', host, 'The review thread must exist');
        thread.open = false;
        (await row('Preserve the leaf field ID.')).click(); await settle();
        assert(list() === null && thread.open && document.activeElement === thread, 'Navigation must close the list, then open and focus the thread');
        assert(getComputedStyle(thread).outlineStyle === 'none', 'Jumping to a comment must not add a blue outline to the card');
        // A smooth scroll can take more than a settle to move on a slow machine.
        await until(() => (host.querySelector('.review-comment-scroll')?.scrollTop ?? 0) > 0, 'Navigation must scroll the PR container');
        checkRailPosition();
        const pane = host.firstElementChild;
        assert(pane instanceof HTMLElement, 'The pane must exist');
        for (const [width, height] of [['500px', '420px'], ['320px', '300px']]) {
          pane.style.width = width; pane.style.height = height; await settle();
          checkRailPosition();
          await point(3);
          const bounds = list()?.getBoundingClientRect();
          const paneBounds = pane.getBoundingClientRect();
          assert(bounds !== undefined && bounds.right < paneBounds.right && bounds.bottom < paneBounds.bottom && bounds.top > paneBounds.top, 'The list must stay inside a narrow pane');
          assert(rows().every(button => button.scrollWidth <= button.clientWidth), 'A narrow list must not cut its rows');
        }
        const updated = { ...detail, recentActivity: detail.recentActivity.slice(1) };
        await mount(<Surface><PullOverview pr={remotePullRequest(updated)} detail={updated} localReview={localReview} onRefresh={async () => {}} /></Surface>);
        assert(count() === 3 && !await has('Please check'), 'Refresh must remove stale destinations');
        const resolved = { ...updated, recentActivity: updated.recentActivity.map(activity => activity.eventType === 'review_thread'
          ? { ...activity, payload: { ...activity.payload, resolved: true } } : activity) };
        await mount(<Surface><PullOverview pr={remotePullRequest(resolved)} detail={resolved}
          localReview={{ ...localReview, threads: [{ ...local, resolved: true }] }} onRefresh={async () => {}} /></Surface>);
        assert(count() === 1 && await has('One issue needs attention.'), 'Resolving threads must remove them from the index');
        await mount(<Surface><PullOverview pr={remotePullRequest(detail)} detail={{ ...detail, recentActivity: [] }} onRefresh={async () => {}} /></Surface>);
        assert(host.querySelector('.review-comment-index') === null, 'Empty pages must not reserve a rail');
      }],
      ['Index navigation preserves review card layout', async () => {
        const openDetail = { ...detail, recentActivity: detail.recentActivity.map(activity => activity.eventType === 'review_thread'
          ? { ...activity, payload: { ...activity.payload, outdated: false, diffHunk: '@@ -12 +12 @@\n+return fieldId;' } } : activity) };
        await mount(<Surface><PullOverview pr={remotePullRequest(openDetail)} detail={openDetail} onRefresh={async () => {}} /></Surface>);
        const thread = host.querySelector<HTMLDetailsElement>('.pr-inline-thread');
        const footer = thread?.querySelector<HTMLElement>('.lrc__foot');
        assert(thread !== null && footer !== null && footer !== undefined && thread.open, 'The open review thread and Reply footer must exist');
        const height = thread.getBoundingClientRect().height;
        const footerHeight = footer.getBoundingClientRect().height;
        const footerInset = thread.getBoundingClientRect().bottom - footer.getBoundingClientRect().bottom;
        for (const body of ['Preserve the leaf field ID.', 'Please check', 'Preserve the leaf field ID.']) {
          (await row(body)).click();
          await new Promise(resolve => setTimeout(resolve, 700));
          assert(document.activeElement?.textContent?.includes(body) === true, 'Navigation must focus the selected conversation');
          await point();
          assert(inView().includes(body), 'The conversation jumped to must be the one in view');
          await leave();
          assert(thread.scrollTop === 0 && thread.scrollLeft === 0, 'Index navigation must not scroll inside the review card');
          assert(Math.abs(thread.getBoundingClientRect().height - height) < 1
            && Math.abs(footer.getBoundingClientRect().height - footerHeight) < 1
            && Math.abs(thread.getBoundingClientRect().bottom - footer.getBoundingClientRect().bottom - footerInset) < 1,
          'Navigating between comments must preserve card and Reply footer geometry');
        }
        assert((host.querySelector('.review-comment-scroll')?.scrollTop ?? 0) > 0, 'Navigation must scroll the review page');
      }],
      ['Many marks, stepping and hidden pages', async () => {
        const render = (total: number, hidden = false) => <Surface><ReviewCommentIndex className="pr-overview" mine="Only you" hidden={hidden}>
          {Array.from({ length: total }, (_, index) => <article key={index} style={{ height: 120 }}
            {...commentIndexTarget({ group: 'On GitHub', lead: { login: 'reviewer', avatarUrl: null, bot: true }, place: 'Comment', code: false, notes: [''] }, `**Comment** ${index + 1}. _Keep_ \`sorted_by\`.`)}>
            <p>Comment {index + 1}.</p>
          </article>)}
        </ReviewCommentIndex></Surface>;
        const inPane = () => { const pane = host.firstElementChild?.getBoundingClientRect(); return Array.from(marks().children).every(mark => {
          const box = mark.getBoundingClientRect(); return pane !== undefined && box.top >= pane.top && box.bottom <= pane.bottom; }); };
        await mount(render(65));
        assert(count() === 65 && inPane() && marks().scrollHeight <= marks().clientHeight, 'Every mark must fit in the pane without scrolling');
        checkRailPosition();
        await point(64);
        const listBounds = list()?.getBoundingClientRect();
        const last = rows()[64].getBoundingClientRect();
        assert(listBounds !== undefined && last.top >= listBounds.top && last.bottom <= listBounds.bottom, 'The list must open at the pointed conversation');
        assert(rows()[64].textContent?.includes('Comment 65. Keep sorted_by.') === true, 'A row must show plain words, without Markdown marks');
        assert(inView().includes('Comment 1.'), 'The first conversation must be in view before scrolling');
        await press('n');
        assert(list() !== null && inView().includes('Comment 2.'), 'N must step to the next conversation and keep the list open');
        await press('N', window, true); await press('N', window, true);
        assert(inView().includes('Comment 65.'), 'Shift N must step back, going round');
        fixtureElement<HTMLButtonElement>('button[aria-label="Next comment"]', host, 'The list must have its step buttons').click(); await settle();
        assert(inView().includes('Comment 1.'), 'The step buttons must go round too');
        const field = document.createElement('input'); host.append(field);
        await press('n', field); field.remove();
        assert(inView().includes('Comment 1.'), 'N typed into a field must stay a letter');
        await leave();
        await press('n');
        assert(document.activeElement?.textContent === 'Comment 2.', 'N must focus the conversation when the list is closed');
        await mount(render(66));
        assert(count() === 66, 'New comments must join the index without remounting');
        await mount(render(66, true));
        await press('n');
        await mount(render(66));
        await point();
        assert(count() === 66 && inView().includes('Comment 2.'), 'A page behind another tab must keep its index and must not step');
        await leave();
        await mount(render(12));
        assert(count() === 12, 'A shorter page must drop its marks');
      }],
      ['Summary findings, filtering and scoped navigation', async () => {
        const twoRounds = { ...review, runs: [...review.runs, { ...review.runs[0], id: 'run-2', ordinal: 2 }] };
        const render = (extra = false, hidden = false, value = review) => <Surface><ReviewCommentIndex mine="Your questions" hidden={hidden}>
          <AgentReviewTab workspaceId={base.workspaceId} viewer={null} review={value} onReviewChange={() => {}}
            onNavigateToChanges={() => {}} focusFindingId={null} ownStream={false}
            localReview={{ ...localReview, threads: extra ? [local, { ...local, id: 'second-index', messages: [{ ...local.messages[0], id: 'second', body: 'Second question', deliveryState: 'RUNNING' }] }] : [local] }} />
        </ReviewCommentIndex></Surface>;
        const [finding] = review.findings;
        await mount(render());
        assert(host.querySelectorAll('.review-comment-index').length === 1 && count() === 2,
          'Nested review panels must share one index, with one entry for the open finding and one for the private question');
        await point();
        assert(Array.from(list()?.querySelectorAll('h3') ?? [], heading => heading.textContent).join() === 'Findings · 1,Your questions · 1', 'The list must name its groups');
        assert(rows()[0].textContent?.startsWith(finding.label) === true && rows()[0].textContent?.includes('resolveNestedFieldId descends by') === true, 'A finding must show its number and plain words');
        assert(host.querySelector(`[data-finding-id="${review.findings[2].id}"]`) !== null
          && !rows().some(button => [1, 2].some(index => button.textContent?.startsWith(review.findings[index].label))), 'Resolved and withdrawn findings must stay out of the index');
        checkRailPosition();
        rows()[0].click(); await settle();
        assert(list() === null, 'Jumping to a comment must close the list');
        assert(document.activeElement?.closest('[data-finding-id]')?.getAttribute('data-finding-id') === finding.id, 'Index must focus the selected finding');
        const round = async (text: string) => {
          fixtureElement<HTMLButtonElement>('.rh__round', host, 'Two rounds must offer the round picker').click(); await settle();
          const item = Array.from(host.querySelectorAll<HTMLButtonElement>('.rh .sm-menu [role="menuitemradio"]')).find(item => item.textContent?.startsWith(text));
          assert(item !== undefined, `Missing ${text} in the round picker`); item.click(); await settle();
        };
        await mount(render(false, false, twoRounds));
        assert(!await has(finding.label), 'Findings of another review round must not leave unreachable index entries');
        await round('All rounds');
        assert(await has(finding.label), 'Showing every round must index its findings again');
        await mount(render(true));
        assert(count() === 3 && (await row('Second question')).textContent?.includes('Answering') === true, 'A new question must join the index and say the agent is answering');
        (await row('Second question')).click(); await settle();
        assert(document.activeElement?.textContent?.includes('Second question') === true, 'A new question must have its own destination');
        await mount(render(true, true));
        const page = host.querySelector<HTMLElement>('.review-comment-layout');
        assert(page !== null && getComputedStyle(page).display === 'none', 'Kept Summary must stay hidden on another tab');
        await mount(render(true));
        assert(getComputedStyle(page).display === 'flex' && count() === 3, 'Reopened Summary must retain its destinations');
        checkRailPosition();
        assert(writes === 0, 'Index navigation must not write to GitHub or start agent work');
      }],
    ] as const) {
      try { await test(); results.push({ name }); }
      catch (error) { results.push({ name, error: errorMessage(error) }); }
      await mount(null);
    }
    return results;
  }
  finally { dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: previous }); }
}
