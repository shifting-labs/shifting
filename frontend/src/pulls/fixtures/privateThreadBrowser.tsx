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
import { timelineActivity, timelineComment, prDetail } from './pullRequest';
import '../../css/base.css';
import '../../css/tailwind.css';
import '../../css/markdown-editor.css';
import '../../css/pulls.css';
import '../../css/agent-review.css';
import { TaskPullRequestView } from '../../agents/TaskPullRequestPanel';
import { privateThreadSource } from '../PrivateThread';
import { useTaskDiscussions, type DiscussionBridgePort } from '../../agents/discussions/useTaskDiscussions';
import { SUMMARY_REQUEST, type AskCommentDiscussionRequest, type CommentTalkQuery, type TaskDiscussionDto } from '../../agents/discussions/contracts';
import type { Bridge } from '../../types';
import type { FixableComment } from '../../agents/taskFix';
import { element as fixtureElement, assert, changeInput, settle, until } from '../../fixtures/harness';
import { reviewFixture } from '../agent-review/fixtures/review';
import { remotePullRequest } from '../model';
import { errorMessage } from '../../errorMessage';

const AT = '2026-09-27T00:00:00Z';
const ROOT = 61;
const detail = prDetail({
  id: 7, repo: 'owner/repo', number: 7, title: 'Resolve owners', htmlUrl: 'https://github.com/owner/repo/pull/7', headRef: 'alice/resolve-owners-through-the-shared-helper-and-its-callers',
  mergeable: null, mergeableState: null, author: 'alice', createdAt: AT, updatedAt: AT,
  body: 'Resolves owners.', deletions: 1,
  recentActivity: [
    timelineActivity({ eventType: 'reviewed', timestamp: AT, remoteId: 50 }, { state: 'COMMENTED' }),
    timelineActivity({ timestamp: AT, remoteId: 70 }, {
      path: 'src/Owner.java', line: 3, originalLine: 3, side: 'RIGHT',
      comments: [timelineComment({ remoteId: ROOT, timestamp: AT, body: 'Rename `helper` to `resolveOwner`.', reviewId: 50 })] }),
    timelineActivity({ actor: 'alice', eventType: 'commented', timestamp: AT, body: 'Thanks, renaming it now.', remoteId: 80 }),
  ],
});
const pr = remotePullRequest(detail, 'alice');
const SUMMARY = JSON.stringify({ ask: 'Rename helper to resolveOwner.', valid: 'yes', why: 'The name hides what it does.',
  do: 'yes', plan: 'Rename it and its two callers.', size: 'trivial' });

let refresh: () => Promise<void> = async () => {};
const fixes: FixableComment[] = [];

function Harness({ bridge, both = false }: { bridge: DiscussionBridgePort; both?: boolean }) {
  const discussions = useTaskDiscussions({ taskId: 'task-1', workspaceId: 'workspace-1' }, { bridge });
  refresh = discussions.refresh;
  return (
    <div className="pull-detail__body" style={{ height: 880 }}>
      <TaskPullRequestView pr={pr} workspaceId="workspace-1" detail={detail} loading={false} error={null}
        onRefresh={async () => {}} onDetailUpdate={() => {}} onDetailChange={() => {}}
        privateThreads={{ ...privateThreadSource(discussions, pr), ...both ? { agent: 'DEVELOPER' as const, taskId: 'task-1' } : {}, fix: async comment => { fixes.push(comment); return 'sent'; } }} />
    </div>
  );
}

function button(host: ParentNode, text: string): HTMLButtonElement {
  const found = [...host.querySelectorAll<HTMLButtonElement>('button')].find(candidate => candidate.textContent?.trim() === text);
  assert(found !== undefined, `Missing ${text} button`);
  return found;
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const results: { name: string; error?: string }[] = [];
  const asked: AskCommentDiscussionRequest[] = [];
  const posted: Parameters<Bridge['replyToReviewComment']>[] = [];
  const stored = new Map<string, TaskDiscussionDto>();
  let finishDraft: (text: string) => void = () => {};
  let draftCalls = 0;
  const unused = async (): Promise<never> => { throw new Error('This fixture only asks about comments'); };
  const bridge: DiscussionBridgePort = {
    listTaskDiscussions: async () => [...stored.values()],
    openTaskDiscussion: unused,
    askTaskDiscussion: unused,
    retryTaskDiscussion: unused,
    resolveTaskDiscussion: unused,
    askTaskDiscussionComment: async request => {
      asked.push(request);
      const thread: TaskDiscussionDto = { id: 'thread-1', taskId: request.taskId, turnId: 'review-comment', quote: request.key, occurrence: 1,
        resolved: false, pending: true, providerLane: 'codex', version: 1, createdAt: AT, updatedAt: AT,
        comment: { repo: request.repo, number: request.number, key: request.key }, replyDraft: null, replyDraftError: null,
        messages: [{ id: 'hidden', author: 'USER', body: request.question === '' ? SUMMARY_REQUEST : request.question, createdAt: AT, error: null }] };
      stored.set(thread.id, thread);
      return thread;
    },
    draftTaskDiscussionReply: () => { draftCalls++; return new Promise<string>(resolve => { finishDraft = resolve; }); },
  };
  const originalBridge = window.bridge;
  const pageBridge: Pick<Bridge, 'getUserProfile' | 'getWorkspaceHostingViewer' | 'fetchWorkspaceHostingAttention' | 'replyToReviewComment' | 'listAgentReviews'> = {
    listAgentReviews: async () => [],
    getWorkspaceHostingViewer: async () => (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null,
    fetchWorkspaceHostingAttention: async () => ({ login: (await window.bridge.getUserProfile?.().catch(() => null))?.login ?? null, pullRequests: await window.bridge.fetchAttentionPrs?.().catch(() => []) ?? [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0, following: 0,
      bio: null, location: null, company: null, email: null }),
    replyToReviewComment: async (...request) => {
      posted.push(request);
      return detail;
    },
  };
  Object.defineProperty(window, 'bridge', { configurable: true, value: pageBridge });
  const { host, root, dispose } = createFixtureRoot();
  const step = async (name: string, body: () => Promise<void>): Promise<void> => {
    try {
      await body();
      results.push({ name });
    }
    catch (failure) {
      results.push({ name, error: errorMessage(failure) });
    }
  };
  const chip = (): HTMLButtonElement | null => host.querySelector<HTMLButtonElement>('.pr-private-chip');
  const draftReply = async (): Promise<void> => {
    chip()?.click();
    await settle();
    button(host, 'Draft with agent').click();
    await settle();
  };
  try {
    flushSync(() => root.render(<Harness bridge={bridge} />));
    await settle();

    await step('Only other people’s comments offer Ask agent', async () => {
      const asks = [...host.querySelectorAll('.pr-ask-agent')].filter(ask => ask.textContent === 'Ask agent').length;
      assert(asks === 1 && host.textContent?.includes('Thanks, renaming it now.') === true,
        `Only bob's review comment may offer Ask agent, not alice's own comment; found ${asks}`);
    });

    await step('Fix with agent hands bob’s review comment to the task once, with its lines and link', async () => {
      assert([...host.querySelectorAll('button')].filter(fix => fix.textContent === 'Fix with agent').length === 1,
        'Only bob’s review comment may offer Fix with agent');
      button(host, 'Fix with agent').click();
      await settle();
      assert(JSON.stringify(fixes) === JSON.stringify([{ author: 'bob', body: 'Rename `helper` to `resolveOwner`.',
        url: 'https://github.com/owner/repo/pull/7', location: 'src/Owner.java:R3' }]), `Fix sent ${JSON.stringify(fixes)}`);
      assert(button(host, 'Sent to agent').disabled, 'A sent fix cannot be sent again from the same button');
    });

    await step('Ask agent brings the thread forward and Cmd+Enter asks for the summary', async () => {
      button(host, 'Ask agent').click();
      await settle();
      assert(host.querySelector('.pr-private-forward') !== null && host.textContent?.includes('on bob’s comment · only the agent sees this') === true,
        'Ask agent must bring the private thread forward in place');
      const field = fixtureElement<HTMLTextAreaElement>('[aria-label="Private question to the agent"]', host, 'The private composer did not open');
      field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
      await settle();
      const request = asked[0];
      assert(asked.length === 1 && request.key === `review_comment:${ROOT}` && request.question === ''
        && request.repo === 'owner/repo' && request.number === 7, `Cmd+Enter asked ${JSON.stringify(asked)}`);
      assert(host.textContent?.includes('Agent is answering…') === true && !host.textContent.includes(SUMMARY_REQUEST),
        'The hidden summary request must show as answering, never as a message');
      const middle = (node: Element) => { const { top, height } = node.getBoundingClientRect(); return Math.round(top + height / 2); };
      const waiting = host.querySelector<HTMLElement>('.agr-composer .agt-compose__row .agr-composer__waiting');
      const reply = button(host, 'Reply');
      assert(waiting !== null && waiting.textContent === '' && waiting.querySelector('.pr-task-spinner') !== null
        && waiting.getAttribute('aria-label') === 'Wait for the agent’s answer', 'Waiting must use an accessible running icon in the action row');
      assert(host.querySelector('.agr-composer .pull-diff-review__status') === null
        && middle(waiting) === middle(reply),
      'Waiting must not add a separate status line');
      const pendingField = host.querySelector<HTMLTextAreaElement>('[aria-label="Private question to the agent"]');
      assert(pendingField !== null && !pendingField.disabled && reply.disabled, 'The pending composer must allow editing but block sending');
      pendingField.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
      await settle();
      assert(asked.length === 1, 'Cmd+Enter must not send while the agent is answering');
    });

    await step('Back sends the answered thread behind its comment as a 6px tab and a chip', async () => {
      const thread = stored.get('thread-1');
      assert(thread !== undefined, 'The thread was not stored');
      stored.set(thread.id, { ...thread, pending: false, version: 2,
        messages: [...thread.messages, { id: 'summary', author: 'AGENT', body: SUMMARY, createdAt: AT, error: null }] });
      await refresh();
      await settle();
      assert(host.querySelector('.pr-private-summary')?.textContent?.includes('Plan: Rename it and its two callers.') === true,
        'The summary must render as the verdict');
      button(host, 'Back to comment').click();
      await settle();
      const tab = host.querySelector<HTMLElement>('.pr-private-tab');
      assert(tab !== null && getComputedStyle(tab).width === '6px', `The tab is ${tab === null ? 'missing' : getComputedStyle(tab).width} wide`);
      assert(chip()?.textContent === 'Local · 1 reply', `The chip reads "${chip()?.textContent ?? ''}"`);
    });

    await step('The branch-row icon hides and shows private threads, closing the forward card', async () => {
      const toggle = host.querySelector<HTMLButtonElement>('.pr-overview__actions > .pr-private-toggle');
      assert(toggle !== null, 'The private threads toggle must sit with the title\'s actions');
      assert(toggle.parentElement?.firstElementChild === toggle, 'The toggle must start the title\'s actions');
      host.style.width = '640px';
      try {
        await settle();
        const title = fixtureElement<HTMLElement>('.pr-overview__title h1', host, 'The title is missing');
        const branch = fixtureElement<HTMLElement>('.pr-overview__head code', host, 'The head branch is missing');
        // In a narrow pane the actions take their own line under the title, still above the state line.
        const toggleTop = toggle.getBoundingClientRect().top;
        const stateTop = fixtureElement<HTMLElement>('.pr-overview__state', host, 'The state line is missing').getBoundingClientRect().top;
        assert(toggleTop >= title.getBoundingClientRect().top && toggleTop < stateTop,
          `The toggle must stay with the title's actions, above the state line (${toggleTop} vs ${title.getBoundingClientRect().top}–${stateTop})`);
        assert(branch.scrollWidth > branch.clientWidth, `The long head branch must overflow its available width (${branch.scrollWidth} vs ${branch.clientWidth})`);
        for (const width of [560, 760, 860, 1100]) {
          host.style.width = `${width}px`;
          await settle();
          const row = fixtureElement<HTMLElement>('.pr-overview__state', host, 'The state line is missing').getBoundingClientRect();
          const copy = fixtureElement<HTMLElement>('.pr-overview__head button', host, 'The head branch copy button is missing').getBoundingClientRect();
          assert(copy.right <= row.right + 1 && copy.left >= branch.getBoundingClientRect().right - 1,
            `A long head branch must stay inside its row at ${width}px (${branch.getBoundingClientRect().right}, ${copy.right} vs ${row.right})`);
        }
      }
      finally { host.style.width = ''; }
      assert(host.querySelector('.pr-private-strip') === null && toggle.textContent === '', 'The old text toolbar must be absent');
      assert(toggle.getAttribute('aria-label') === 'Private threads' && toggle.getAttribute('aria-pressed') === 'true' && toggle.getAttribute('title') === 'Hide private threads', 'The toggle must start on');
      chip()?.click();
      await settle();
      assert(host.querySelector('.pr-private-forward') !== null, 'The thread must open before hiding');
      toggle.click();
      await settle();
      assert(chip()?.textContent === 'Private thread hidden' && toggle.getAttribute('title') === 'Show private threads (1 hidden)'
        && toggle.getAttribute('aria-pressed') === 'false' && host.querySelector('.pr-private-tab') === null
        && host.querySelector('.pr-private-forward') === null, 'Hiding must close the thread and leave its hidden marker');
      toggle.click();
      await settle();
      assert(host.querySelector('.pr-private-tab') !== null && toggle.getAttribute('aria-pressed') === 'true',
        'The toggle must show the threads again');
      toggle.click();
      await settle();
      chip()?.click();
      await settle();
      assert(host.querySelector('.pr-private-tab') !== null && toggle.getAttribute('aria-pressed') === 'true',
        'The hidden marker must also show the threads again');
    });

    await step('Draft with agent fills the reply editor with a mention and posts nothing', async () => {
      await draftReply();
      assert(host.querySelector('.pr-thread-draft')?.textContent?.includes('Agent is drafting a reply from your private thread…') === true
        && host.querySelector('.pr-private-forward') === null, 'Drafting must send the thread back and show its progress');
      finishDraft('Renamed it to resolveOwner.');
      await settle();
      const editor = host.querySelector<HTMLTextAreaElement>('[aria-label="Reply to review thread"]');
      assert(editor?.value === '@bob Renamed it to resolveOwner.', `The editor holds "${editor?.value ?? ''}"`);
      assert(host.querySelector('.pr-thread-draft__badge')?.textContent === 'Draft · not posted'
        && host.textContent?.includes('Posts as you') === true && posted.length === 0,
      'The draft must be marked unposted and nothing may reach GitHub');
    });

    await step('Discard clears the draft', async () => {
      button(host, 'Discard').click();
      await settle();
      assert(host.querySelector('[aria-label="Reply to review thread"]') === null && host.querySelector('.pr-thread-draft__badge') === null
        && posted.length === 0, 'Discard must drop the draft without posting');
    });

    await step('A late draft leaves the caret where the user types, and Cmd+Enter never posts it', async () => {
      await draftReply();
      chip()?.click();
      await settle();
      const composer = host.querySelector<HTMLTextAreaElement>('[aria-label="Private question to the agent"]');
      assert(composer !== null && document.activeElement === composer, 'Bringing the thread forward must focus its composer');
      finishDraft('Renamed it to resolveOwner.');
      await settle();
      const editor = host.querySelector<HTMLTextAreaElement>('[aria-label="Reply to review thread"]');
      assert(editor !== null && editor.value === '@bob Renamed it to resolveOwner.', `The editor holds "${editor?.value ?? ''}"`);
      assert(document.activeElement === composer, 'The draft must land without taking the caret from the private composer');
      editor.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
      await settle();
      assert(posted.length === 0 && host.querySelector('.pr-thread-draft__badge') !== null, 'Cmd+Enter must never post an agent draft');
      button(host, 'Back to comment').click();
      await settle();
      button(host, 'Discard').click();
      await settle();
    });

    await step('Use draft loads the saved automatic reply without another model call or publication', async () => {
      const thread = stored.get('thread-1');
      assert(thread !== undefined, 'The private thread must exist');
      const calls = draftCalls;
      stored.set(thread.id, { ...thread, replyDraft: 'I will rename the helper.', version: thread.version + 1 });
      await refresh();
      await settle();
      chip()?.click();
      await settle();
      assert(host.textContent?.includes('Private draft · review and edit before posting.') === true, 'The automatic draft must remain private');
      button(host, 'Use draft').click();
      await settle();
      const editor = host.querySelector<HTMLTextAreaElement>('[aria-label="Reply to review thread"]');
      assert(editor?.value === '@bob I will rename the helper.', 'The saved draft must fill the editable reply composer');
      assert(draftCalls === calls && posted.length === 0, 'Using a saved draft must neither regenerate nor publish it');
      button(host, 'Discard').click();
      stored.set(thread.id, thread);
      await refresh();
      await settle();
    });

    await step('Comment posts the draft once, to the thread root', async () => {
      await draftReply();
      finishDraft('Renamed it to resolveOwner.');
      await settle();
      button(host, 'Comment').click();
      await settle();
      assert(posted.length === 1 && posted[0][0] === 'owner/repo' && posted[0][1] === 7 && posted[0][2] === ROOT
        && posted[0][3] === '@bob Renamed it to resolveOwner.', `Comment posted ${JSON.stringify(posted)}`);
      assert(host.querySelector('.pr-thread-draft__badge') === null, 'A posted reply is no longer a draft');
    });
  }
  finally {
    dispose();
    Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge });
  }
  try { results.push({ name: await sharesOneTalk() }); }
  catch (failure) { results.push({ name: 'Both agents share one private talk about a comment', error: errorMessage(failure) }); }
  return results;
}

/**
 * Where a pull request has both agents, a comment has one talk with them. The agent the user switches to is given what they and the other
 * one said there, which the note shows word for word and can leave out of one question.
 */
async function sharesOneTalk(): Promise<string> {
  const at = (minute: number) => `2026-10-01T00:${String(minute).padStart(2, '0')}:00Z`;
  const review = reviewFixture({ id: 'review-7', repo: 'owner/repo', number: 7, workspaceId: 'workspace-1' });
  const key = `review_comment:${ROOT}`;
  const said = (id: string, author: 'USER' | 'AGENT', body: string, minute: number) => ({ id, author, body, createdAt: at(minute), error: null });
  const thread = (id: string, taskId: string, providerLane: string, messages: TaskDiscussionDto['messages']): TaskDiscussionDto => ({ id, taskId, turnId: 'review-comment',
    quote: key, occurrence: 1, resolved: false, pending: false, providerLane, version: 1, createdAt: messages[0].createdAt, updatedAt: at(9), replyDraft: null, replyDraftError: null,
    comment: { repo: 'owner/repo', number: 7, key }, messages });
  let developer = thread('developer', 'task-1', 'codex', [said('dq', 'USER', 'Is bob right?', 1), said('da', 'AGENT', 'Yes, the name hides what it does.', 2)]);
  let reviewer = thread('reviewer', review.task.id, 'claude', [said('rq', 'USER', 'Do you agree?', 3), said('ra', 'AGENT', 'Only for the **first** caller.', 4)]);
  const calls = { offered: [] as CommentTalkQuery[], developer: [] as AskCommentDiscussionRequest[], reviewer: [] as unknown[][], resolved: [] as string[], refuse: false };
  const talk = [{ id: 'dq', author: 'USER' as const, body: 'Is bob right?', createdAt: at(1) }, { id: 'da', author: 'AGENT' as const, body: 'Yes, the name hides what it does.', createdAt: at(2) }];
  const unused = async (): Promise<never> => { throw new Error('This fixture only asks about comments'); };
  const bridge: DiscussionBridgePort = { listTaskDiscussions: async () => [developer], openTaskDiscussion: unused, askTaskDiscussion: unused, retryTaskDiscussion: unused,
    resolveTaskDiscussion: async request => { calls.resolved.push(request.discussionId); developer = { ...developer, resolved: request.resolved, version: developer.version + 1 }; return developer; },
    draftTaskDiscussionReply: unused,
    askTaskDiscussionComment: async request => {
      calls.developer.push(request);
      developer = { ...developer, version: developer.version + 1, messages: [...developer.messages, said('dq2', 'USER', request.question, 5), said('da2', 'AGENT', 'It is renamed here.', 6)] };
      return developer;
    } };
  const originalBridge = window.bridge;
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    listAgentReviews: async () => [review],
    listReviewDiscussions: async () => [reviewer],
    commentTalk: async (query: CommentTalkQuery) => {
      calls.offered.push(query);
      return query.to === 'REVIEWER' ? { to: 'REVIEWER', messages: talk, total: 2, receiver: 'Claude' } : { to: 'DEVELOPER', messages: [], total: 0, receiver: null };
    },
    askReviewCommentThread: async (...args: unknown[]) => {
      calls.reviewer.push(args);
      if (calls.refuse) throw new Error('The messages to share changed. Check them, then send again');
      reviewer = { ...reviewer, version: reviewer.version + 1, messages: [...reviewer.messages,
        { ...said('rq2', 'USER', String(args[2]), 7), ...args[3] === undefined ? {} : { shared: { from: 'DEVELOPER' as const, messages: talk } } }, said('ra2', 'AGENT', 'Agreed.', 8)] };
      return reviewer;
    },
    resolveReviewDiscussion: async (_review: string, id: string, resolved: boolean) => { calls.resolved.push(id); reviewer = { ...reviewer, resolved, version: reviewer.version + 1 }; return reviewer; },
    getWorkspaceHostingViewer: async () => 'alice',
    fetchWorkspaceHostingAttention: async () => ({ login: 'alice', pullRequests: [] }),
    getUserProfile: async () => ({ login: 'alice', name: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0, following: 0, bio: null, location: null, company: null, email: null }),
  } as unknown as Bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '900px';
  const note = () => host.querySelector<HTMLElement>('.shared-talk__button');
  const toReviewer = () => calls.reviewer.length;
  const asked = () => [...host.querySelectorAll<HTMLButtonElement>('.pr-private-people [aria-pressed]')];
  const picked = () => asked().filter(each => each.getAttribute('aria-pressed') === 'true').map(each => each.textContent).join();
  const field = () => fixtureElement<HTMLTextAreaElement>('[aria-label="Private question to the agent"]', host, 'The private composer is open');
  const send = async (question: string) => {
    changeInput(field(), question);
    await settle();
    field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true }));
    await settle();
  };
  try {
    flushSync(() => root.render(<Harness bridge={bridge} both />));
    await until(() => host.querySelector('.pr-private-chip')?.textContent === 'Local · 2 replies', 'The chip counts both agents’ answers');
    host.querySelector<HTMLButtonElement>('.pr-private-chip')?.click();
    await until(() => note() !== null, 'The thread opens with what would be shared');
    const lines = [...host.querySelectorAll('.pr-private-thread .lrc__msg, .pr-private-thread [class*="lrc__message"]')].map(line => line.textContent ?? '');
    const text = host.querySelector('.pr-private-thread')?.textContent ?? '';
    assert(['Is bob right?', 'Yes, the name hides', 'Do you agree?', 'Only for the first caller.'].map(each => text.indexOf(each)).every((place, index, all) => place >= 0 && (index === 0 || place > all[index - 1])),
      `Both conversations read as one, by time: ${lines.join(' | ') || text}`);
    assert(text.includes('Dev agent') && text.includes('Reviewer') && text.includes('only the agents see this') && !text.includes('Other saved conversation'), `Each answer names its agent: ${text}`);
    assert(asked().map(each => each.textContent).join() === 'Dev agent,Reviewer' && picked() === 'Reviewer' && note()?.textContent === 'Shares 2 messages',
      `The one that spoke last goes on, and is given what it has not seen: ${picked()} ${note()?.textContent}`);
    assert(JSON.stringify(calls.offered[0]) === JSON.stringify({ workspaceId: 'workspace-1', repo: 'owner/repo', number: 7, key, to: 'REVIEWER', taskId: review.task.id }),
      `It is read for this comment and this review: ${JSON.stringify(calls.offered[0])}`);

    note()?.click();
    await settle();
    const panel = () => host.querySelector<HTMLElement>('.shared-talk__panel');
    assert(panel()?.querySelector('p')?.textContent === 'The reviewer (Claude) also gets' && panel()?.textContent?.includes('You, to the dev agent') === true
      && panel()?.textContent?.includes('Yes, the name hides what it does.') === true, `The note opens every message: ${panel()?.textContent}`);
    for (const width of ['900px', '440px']) {
      host.style.width = width;
      await settle();
      const inside = fixtureElement<HTMLElement>('.pr-private-compose', host, 'The composer has its box').getBoundingClientRect();
      const edge = panel()?.getBoundingClientRect();
      const box = field().getBoundingClientRect();
      assert(edge !== undefined && edge.left >= inside.left - 1 && edge.right <= inside.right + 1 && edge.width >= 240 && edge.bottom <= box.top,
        `${width}: the list opens in place, over the words and within the thread: ${edge?.left},${edge?.right},${edge?.bottom} in ${inside.left},${inside.right},${box.top}`);
      const [agent] = asked();
      const track = fixtureElement<HTMLElement>('.shared-talk__track', host, 'The switch shows').getBoundingClientRect();
      assert(getComputedStyle(agent).borderTopWidth === '0px' && track.width === 22 && host.querySelector('.shared-talk__away')?.getClientRects().length === 0,
        `${width}: its buttons and switch have their own styles here: ${getComputedStyle(agent).borderTopWidth} ${track.width}`);
    }
    host.style.width = '900px';
    panel()?.querySelector<HTMLButtonElement>('[role="switch"]')?.click();
    await settle();
    assert(note()?.textContent === 'Only my words', `Off, only the words go: ${note()?.textContent}`);
    await send('In my words only: is it?');
    assert(toReviewer() === 1 && calls.reviewer[0].length === 3 && panel() === null && note()?.textContent === 'Shares 2 messages',
      `One question only, and nothing of the talk went with it: ${JSON.stringify(calls.reviewer)} ${note()?.textContent}`);

    calls.refuse = true;
    const offered = calls.offered.length;
    await send('And with the dev agent?');
    assert(field().value === 'And with the dev agent?' && host.querySelector('.pr-thread-reply__error')?.textContent?.includes('messages to share changed') === true
      && calls.offered.length > offered, `Refused, the question stays, with the reason, and what it shares is read again: ${field().value} ${calls.offered.length}`);
    calls.refuse = false;
    await send('And with the dev agent?');
    assert(JSON.stringify(calls.reviewer.at(-1)) === JSON.stringify(['review-7', key, 'And with the dev agent?', ['dq', 'da']]), `Only ids are sent: ${JSON.stringify(calls.reviewer.at(-1))}`);
    await until(() => host.querySelector('.shared-talk__count') !== null, 'The question keeps what it shared');
    host.querySelector<HTMLButtonElement>('.shared-talk__count')?.click();
    await settle();
    assert(host.querySelector('.shared-talk__sent')?.textContent?.includes('Yes, the name hides what it does.') === true, 'It opens the saved copy');

    asked()[0].click();
    await settle();
    assert(picked() === 'Dev agent' && note() === null, `Nothing is new to the dev agent, so nothing is said: ${picked()} ${note()?.textContent}`);
    await send('Rename it, then?');
    assert(calls.developer.length === 1 && calls.developer[0].question === 'Rename it, then?' && calls.developer[0].shared === undefined && picked() === 'Dev agent',
      `It is asked in its own conversation, and stays picked: ${JSON.stringify(calls.developer)} ${picked()}`);

    button(host, 'Resolve locally').click();
    await settle();
    assert(calls.resolved.toSorted().join() === 'developer,reviewer' && toReviewer() === 3, `Resolving settles the whole talk, and posts nothing: ${calls.resolved.join()}`);
    return 'Both agents share one private talk about a comment';
  }
  finally {
    dispose();
    Object.defineProperty(window, 'bridge', { configurable: true, value: originalBridge });
  }
}
