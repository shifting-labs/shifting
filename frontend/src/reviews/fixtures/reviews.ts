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
import { createPreviewBridge } from '../../agents/fixtures/previewBridge';
import type { RunningTask } from '../../agents/runningTaskModel';
import type { ResultDigest } from '../../assistant/results';
import type { AppNotice } from '../../notices/contracts';
import { reviewDraftFixture, reviewFixture } from '../../pulls/agent-review/fixtures/review';
import type { AgentReviewDto, ReviewDraftDto, ReviewFindingDto } from '../../pulls/agent-review/contracts';
import { pr, prDetail, timelineActivity, timelineComment } from '../../pulls/fixtures/pullRequest';
import type { AgendaDto, AgendaItemDto, Bridge, DiffCommitDto, DiffFileDto, PullRequestDetailDto, PullRequestDto, UserProfileDto, WaitingDto } from '../../types';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';

/** People, repositories and changes made up for the reviews' tests. */
export const VIEWER = 'jordan';
const HOUR = 3_600_000;
export const hoursAgo = (hours: number) => new Date(Date.now() - hours * HOUR).toISOString();

const REPOS = ['harbor/mirror', 'northwind/query-engine', 'northwind/connectors', 'northwind/lakehouse'];
const workspaceOf = (repo: string) => `ws-${repo.split('/')[1]}`;
const workspaces = REPOS.map((repo, index) => {
  const [owner, name] = repo.split('/');
  return workspaceFixture({ id: workspaceOf(repo), name: repo, selectedOwner: owner, selectedRepo: name, monitoredOwner: owner, monitoredRepo: name, selectedRepositoryId: 100 + index, monitoredRepositoryId: 100 + index });
});

type Change = { number: number; repo: string; title: string; author: string; branch: string; additions: number; deletions: number; files: number; body: string; asked?: number; action: AgendaItemDto['action'];
  intent?: string; row?: Partial<PullRequestDto>; activity?: PullRequestDetailDto['recentActivity'] };

const committed = (sha: string, message: string, author: string, hours: number) =>
  timelineActivity({ actor: author, eventType: 'committed', timestamp: hoursAgo(hours), remoteId: null }, { commitSha: sha, commitMessage: message });
const thread = (id: number, path: string, line: number, body: string, state: { outdated?: boolean; resolved?: boolean }, answer?: { actor: string; body: string }) =>
  timelineActivity({ actor: VIEWER, remoteId: id, timestamp: hoursAgo(50) }, { path, line, originalLine: line, side: 'RIGHT', ...state, diffHunk: `@@ -${line},1 +${line},1 @@\n+    code on line ${line}`,
    comments: [timelineComment({ remoteId: id, reviewId: 4700, actor: VIEWER, timestamp: hoursAgo(50), body }),
      ...answer === undefined ? [] : [timelineComment({ remoteId: id + 1, reviewId: null, inReplyToId: id, actor: answer.actor, timestamp: hoursAgo(5), body: answer.body })]] });

const KEEP = { sha: '4f1a2b9c8d7e6f5a4b3c', message: 'Keep the old method as deprecated' };
const COVER = { sha: '8c7d6e5f4a3b2c1d0e9f', message: 'Test an empty region' };

const CHANGES: Change[] = [
  { number: 503, repo: 'harbor/mirror', title: 'Stop a sync when the disk is almost full', author: 'kenji-mori', branch: 'disk-guard', additions: 118, deletions: 24, files: 6, asked: 30, action: 'review',
    intent: 'A sync now checks the free space of its target disk before it starts. With less than 5% free it stops and names the mirror, so a sync no longer fills the disk overnight.',
    body: 'Twice last month a nightly sync filled the disk and stopped every other job on that host.\n\nThe check runs before the first download. The limit is a share of the disk, so it works for small and large disks alike.' },
  { number: 4795, repo: 'northwind/query-engine', title: 'Move region size helpers into BlockUtils', author: 'leo-brandt', branch: 'region-size-helpers', additions: 206, deletions: 188, files: 9, asked: 5, action: 'review',
    body: 'Three classes had their own copy of the same two helpers.',
    row: { reviewedAt: hoursAgo(50), commitsSinceReview: [COVER, KEEP].map((commit, index) => ({ ...commit, actor: 'leo-brandt', committedAt: hoursAgo(5 + index) })) },
    activity: [
      committed('1a2b3c4d5e6f7a8b9c0d', 'Move the helpers', 'leo-brandt', 60),
      timelineActivity({ actor: VIEWER, eventType: 'reviewed', timestamp: hoursAgo(50), remoteId: 4700 }, { state: 'COMMENTED', commitSha: '1a2b3c4d5e6f7a8b9c0d' }),
      thread(4710, 'core/src/main/java/engine/BlockUtils.java', 88, 'Keep the old method for one release. Other connectors call it.', { outdated: true, resolved: true }, { actor: 'leo-brandt', body: 'Done in 4f1a2b9.' }),
      thread(4720, 'core/src/test/java/engine/TestBlockUtils.java', 40, 'Please cover an empty region.', { outdated: true, resolved: true }, { actor: 'leo-brandt', body: 'Added in 8c7d6e5.' }),
      thread(4730, 'core/src/main/java/engine/BlockUtils.java', 12, 'Why is this public now?', {}, { actor: 'leo-brandt', body: 'Two connectors need it. I said so in the Javadoc.' }),
      committed(KEEP.sha, KEEP.message, 'leo-brandt', 6), committed(COVER.sha, COVER.message, 'leo-brandt', 5),
    ] },
  { number: 1204, repo: 'northwind/connectors', title: 'Name the catalog in connection errors', author: 'dana-park', branch: 'catalog-in-errors', additions: 36, deletions: 8, files: 3, asked: 4, action: 'review', body: 'An error now says which catalog could not connect.' },
  { number: 9951, repo: 'northwind/lakehouse', title: 'Keep the partition order when a compaction job rewrites a table', author: 'sam-reyes', branch: 'partition-order', additions: 342, deletions: 97, files: 14, asked: 2, action: 'review',
    body: 'A rewrite kept the rows and lost their order.' },
  { number: 9933, repo: 'northwind/lakehouse', title: 'Cache the metadata of small tables', author: 'ana-silva', branch: 'small-table-cache', additions: 147, deletions: 52, files: 4, action: 're_review', body: 'Small tables are read again and again.',
    row: { reviewedAt: hoursAgo(90), commitsSinceReview: ['Drop the cache when a table is replaced', 'Rename the cache settings', 'Fix the import order'].map((message, index) => ({ sha: `b41c7de0${index}`, message, actor: 'ana-silva', committedAt: hoursAgo(8 + index) })) },
    activity: [
      timelineActivity({ actor: VIEWER, eventType: 'reviewed', timestamp: hoursAgo(90), remoteId: 9900 }, { state: 'COMMENTED' }),
      ...['Drop the cache when a table is replaced', 'Rename the cache settings', 'Fix the import order'].map((message, index) => committed(`b41c7de0${index}`, message, 'ana-silva', 10 - index)),
    ] },
  { number: 4788, repo: 'northwind/query-engine', title: 'Drop unused columns before a hash join', author: 'leo-brandt', branch: 'drop-columns', additions: 64, deletions: 9, files: 3, action: 're_review', body: '',
    row: { reviewedAt: hoursAgo(70), commitsSinceReview: [{ sha: 'c0', message: 'Handle an empty join', actor: 'leo-brandt', committedAt: hoursAgo(20) }] } },
  { number: 477, repo: 'harbor/mirror', title: 'Sign downloads with the new key', author: 'kenji-mori', branch: 'new-key', additions: 12, deletions: 12, files: 2, action: 're_review', body: '', row: { reviewedAt: hoursAgo(70) } },
];

const targetOf = ({ repo, number }: Change): AgendaItemDto['target'] => ({ kind: 'PULL', workspaceId: workspaceOf(repo), repo, number, id: `${number}`, connectionId: null, cloudId: null });
const refOf = ({ repo, number }: Change) => `pr:${repo}#${number}`;
const waitingOf = (change: Change): WaitingDto => ({ group: 'people', checks: 'passing', fixable: false, chore: false,
  item: { ref: refOf(change), reason: 'asked', action: change.action, title: change.title, why: change.action === 'review' ? `${change.author} asked for your review` : `${change.author} pushed since your review`,
    at: hoursAgo(change.asked ?? 9), workspaceId: workspaceOf(change.repo), target: targetOf(change), where: null, area: null, size: null, upNextOf: null, explore: null, status: change.number === 477 ? 'fyi' : 'open',
    byYou: false, doneText: null, doneAt: null, finish: null, author: change.author } });
const rowOf = (change: Change): PullRequestDto => pr({ id: change.number, repo: change.repo, number: change.number, title: change.title, author: change.author, origin: 'REVIEW_REQUESTED',
  requestedReviewers: change.action === 'review' ? [VIEWER] : [], htmlUrl: `https://github.com/${change.repo}/pull/${change.number}`, additions: change.additions, deletions: change.deletions, headRef: change.branch,
  headPushedAt: hoursAgo(8), createdAt: hoursAgo(120), updatedAt: hoursAgo(change.asked ?? 9), ...change.row });
const detailOf = (change: Change): PullRequestDetailDto => prDetail({ id: change.number, repo: change.repo, number: change.number, title: change.title, author: change.author, body: change.body,
  htmlUrl: `https://github.com/${change.repo}/pull/${change.number}`, headRef: change.branch, headSha: `head-${change.number}`, additions: change.additions, deletions: change.deletions, changedFiles: change.files,
  ciStatus: 'PASSING', createdAt: hoursAgo(120), updatedAt: hoursAgo(change.asked ?? 9), recentActivity: change.activity ?? [] });

/** What another team's pull request looks like in the stored list: their team was asked, not the user. */
const TEAM = pr({ id: 9940, repo: 'northwind/lakehouse', number: 9940, title: 'Rename the snapshot summary keys', author: 'sam-reyes', origin: 'REVIEW_REQUESTED', requestedReviewers: ['northwind/*'], updatedAt: hoursAgo(20),
  htmlUrl: 'https://github.com/northwind/lakehouse/pull/9940', headPushedAt: hoursAgo(30) });

const finding = (index: number, fields: Pick<ReviewFindingDto, 'severity' | 'title' | 'body' | 'path' | 'startLine' | 'endLine' | 'excerpt'> & Partial<ReviewFindingDto>): ReviewFindingDto => ({
  ...reviewFixture().findings[0], id: `finding-${index}`, label: `F-${index}`, range: `R${fields.startLine}`, evidence: [], memories: [], validatedHeadSha: 'head-503', ...fields });
const FINDINGS = [
  finding(1, { severity: 'High', title: 'The free space is read once', body: 'The free space is read once, before the first download. A long sync can still fill the disk.\n\nA full sync downloads about 40 GB. Checking again before each download would catch it.',
    path: 'src/main/java/mirror/sync/DiskGuard.java', startLine: 47, endLine: 49, excerpt: ['    if (disk.freeShare() < MIN_FREE) {', '        throw new DiskFullException(sync.mirror());', '    }'], addedLines: [47, 48, 49] }),
  finding(2, { severity: 'Medium', title: 'A fixed limit', body: '5% of a 10 TB disk is 500 GB. Could the limit also be a fixed size?', path: 'src/main/java/mirror/sync/Limits.java', startLine: 21, endLine: 21, excerpt: ['    static final double MIN_FREE = 0.05;'], addedLines: [21] }),
  finding(3, { severity: 'Low', title: 'What the log says', body: 'Should the log also say how much space was left?', path: 'src/main/java/mirror/sync/SyncLog.java', startLine: 131, endLine: 131, excerpt: ['        log.warn("Stopped {}", mirror);'], addedLines: [131] }),
];
export const reviewOf503 = (): AgentReviewDto => {
  const base = reviewFixture();
  return reviewFixture({ id: 'review-503', workspaceId: 'ws-mirror', repo: 'harbor/mirror', number: 503, observedHeadSha: 'head-503', findings: FINDINGS, messages: [],
    runs: [{ ...base.runs[0], headSha: 'head-503', steps: base.runs[0].steps.map(step => step.validation === null ? step : { ...step, validation: { ...step.validation, selectedFindingIds: FINDINGS.map(each => each.id) } }) }] });
};
const NOTICE: AppNotice = { delivery: 'INTERRUPT', deliveryReason: '', report: null, id: 'review-result:503', kind: 'TURN_FINISHED', taskId: 'task-503', workspaceId: 'ws-mirror', turnId: 'turn-503', reviewId: 'review-503',
  title: 'Review', pullRequest: 'harbor/mirror#503', pullRequestTitle: CHANGES[0].title, changes: null, message: 'Three comments.', repository: 'harbor/mirror', laneId: 'claude', occurredAt: hoursAgo(28) };
const DIGEST: ResultDigest = { noticeId: NOTICE.id, host: 'GitHub', pull: null, report: null, options: [], asked: null, answer: null,
  review: { reviewedHead: 'head-503', currentHead: 'head-503', filesRead: 6, filesChanged: 6, complete: true, omissions: [], warnings: [], commands: [], handled: 0, fixTask: null, submittedAt: null,
    findings: FINDINGS.map(each => ({ id: each.id, label: each.label, title: each.title, body: each.body, severity: each.severity, path: each.path, line: each.startLine, outdated: false, version: 0, revision: 1, ran: null })) } };
export const readingTask = (repo: string, number: number): RunningTask => ({ id: `task-${number}`, workspaceId: workspaceOf(repo), title: 'Review', repository: repo, kind: 'REVIEW', targetId: `review-${number}`, status: 'RUNNING',
  startedAt: hoursAgo(0.1), expiresAt: null, pullRequestNumber: number, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false });

const COMMITS: DiffCommitDto[] = [
  { sha: '1a2b3c4d5e6f7a8b9c0d', parentSha: 'base', message: 'Move the helpers', author: 'leo-brandt', authoredAt: hoursAgo(60) },
  { ...KEEP, parentSha: '1a2b3c4d5e6f7a8b9c0d', author: 'leo-brandt', authoredAt: hoursAgo(6) },
  { ...COVER, parentSha: KEEP.sha, author: 'leo-brandt', authoredAt: hoursAgo(5) },
];
const NEW_FILES: DiffFileDto[] = [
  { filename: 'core/src/main/java/engine/BlockUtils.java', status: 'modified', additions: 6, deletions: 0, patch: ['@@ -87,2 +87,8 @@ public final class BlockUtils', ' ', '+    /** @deprecated Use {@link #regionSizeInBytes}. Removed in the next release. */',
    '+    @Deprecated', '+    public static long getRegionSize(Block block, int position, int length)', '+    {', '+        return regionSizeInBytes(block, position, length);', '+    }', ' '].join('\n') },
  { filename: 'core/src/test/java/engine/TestBlockUtils.java', status: 'modified', additions: 13, deletions: 2, patch: ['@@ -40,3 +40,5 @@ public class TestBlockUtils', '     @Test', '-    public void testRegion()', '+    public void testEmptyRegion()', '     {', '+        assertThat(regionSizeInBytes(EMPTY, 0, 0)).isZero();'].join('\n') },
];

/** What the pretend backend was asked to do, in order. */
export type Calls = [string, ...unknown[]][];

/** A pretend app with these reviews, which answers a submission, Later, Dismiss and the rest as the backend does. */
export function reviewsBridge({ late = false, reading = true }: { /** The first request is old enough for a card in Decide. */ late?: boolean; /** The reviewer is at work on the third. */ reading?: boolean } = {}) {
  const calls: Calls = [];
  const preview = createPreviewBridge('ws-mirror');
  let waiting = CHANGES.map(waitingOf);
  if (late) waiting[0].item.at = hoursAgo(52);
  const rows = new Map([...CHANGES.map(rowOf), TEAM].map(row => [row.number, row]));
  const details = new Map(CHANGES.map(change => [change.number, detailOf(change)]));
  const drafts = new Map<number, ReviewDraftDto>();
  let tasks = reading ? [readingTask('northwind/connectors', 1204)] : [];
  const detail = (number: number) => details.get(number) ?? prDetail({ id: number, repo: TEAM.repo, number, title: TEAM.title, author: TEAM.author, htmlUrl: TEAM.htmlUrl, headSha: `head-${number}` });
  const drop = (ref: string) => { waiting = waiting.filter(each => each.item.ref !== ref); };
  const draft = (repo: string, number: number) => drafts.get(number) ?? reviewDraftFixture({ id: `${repo}#${number}`, repo, number });
  const agenda = (): AgendaDto => ({ day: new Date().toISOString().slice(0, 10), generatedAt: new Date().toISOString(), items: [], stepUp: null, lesson: null, lessons: {}, stories: {}, calendar: null, waiting,
    reads: { [refOf(CHANGES[6])]: { subject: '', newest: hoursAgo(9), at: hoursAgo(9), needsYou: false, happening: 'Rebased, same change', why: '', actions: [] } } });
  const answered = async (name: string, ref: string, ...rest: unknown[]) => { calls.push([name, ref, ...rest]); drop(ref); return agenda(); };
  const review = { value: reviewOf503() };
  const stubs: Partial<Bridge> & Record<string, unknown> = {
    ...preview,
    listHostingAccounts: async () => [], hasPat: async () => true, getSetupPreferences: async () => ({ step: 'COMPLETE' as const, assistantEnabled: true }),
    getInAppBrowserState: async () => ({ tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null }),
    getWindowState: async () => ({ fullScreen: false, focused: true }),
    listJiraConnections: async () => [], listJiraAttention: async () => [], listWorkspaces: async () => workspaces,
    getWorkspace: async (id: string) => workspaces.find(each => each.id === id) ?? workspaces[0],
    fetchRecent: async () => ({ day: null, rows: [], nextCursor: null, endOfWindow: true, activeDays: [], retentionDays: 14 }),
    getUserProfile: async () => ({ login: VIEWER, name: 'Jordan Lee', avatarUrl: null }) as unknown as UserProfileDto, getWorkspaceHostingViewer: async () => VIEWER, getRepositoryAvatar: async () => null,
    getAgendaToday: async () => agenda(), pullDecisions: async () => [], homeDecisions: async () => [], assistantFinished: async () => [], decisionTimeline: async () => [], decisionTimelines: async () => [],
    saveDecisionEvents: async () => {}, recordHomeDecision: async () => {}, fetchAuthoredIssues: async () => [], listWorkItems: async () => [], fetchWorkspaceIssueAttention: async () => ({ etag: null, snapshot: null }),
    fetchAttentionPrs: async () => ({ etag: null, prs: [...rows.values()] }), readAppNotices: async () => ({ notices: [NOTICE], popupIds: [], viewedIds: [], active: true, maxHeight: 0 }),
    readNoticeDigests: async (asked: { noticeId: string }[]) => asked.some(each => each.noticeId === NOTICE.id) ? [DIGEST] : [], listRunningTasks: async () => tasks,
    findStoredPullRequest: async (_: string, number: number) => rows.get(number) ?? null, findStoredActivity: async (_: string, number: number) => detail(number).recentActivity,
    findStoredPullRequestDescription: async (_: string, number: number) => ({ body: detail(number).body, changedFiles: detail(number).changedFiles, commits: 2 }),
    findStoredPullRequestIntent: async (_: string, number: number) => { const intent = CHANGES.find(each => each.number === number)?.intent; return intent === undefined ? null : { intent, at: hoursAgo(3) }; },
    fetchPullRequestDetailByRef: async (_: string, number: number) => detail(number), refreshAllPullRequestDetailByRef: async (_: string, number: number) => detail(number),
    refreshPullRequestDetailByRef: async (_: string, number: number, __?: boolean, ___?: boolean, route?: unknown) => { calls.push(['read', number, route]); return { full: true as const, detail: detail(number), status: null }; },
    findAgentReview: async (_: string, __: string, number: number) => number === 503 ? review.value : null, getAgentReview: async () => review.value, findPullRequestTask: async () => null, listAgentReviews: async () => [],
    listLocalReviewComments: async () => [], listPendingReviewComments: async () => [], recordRecentTouch: async () => {}, setPrAttentionHandled: async () => {}, setPrAttentionPinned: async () => {},
    fetchPrDiffCommits: async (_: string, number: number) => number === 4795 ? COMMITS : [], fetchPrDiffFiles: async () => NEW_FILES,
    refreshPrDiffFiles: async (_: string, number: number, base?: string, head?: string) => { calls.push(['diff', number, base, head]); return NEW_FILES; },
    getReviewDraft: async (repo: string, number: number) => draft(repo, number),
    saveReviewDraft: async (repo: string, number: number, _: number, body: string, event: ReviewDraftDto['event']) => { const next = { ...draft(repo, number), body, event }; drafts.set(number, next); return next; },
    submitReviewDraft: async (repo: string, number: number, _: number, body: string, event: string) => {
      calls.push(['submit', number, event, body]);
      const change = CHANGES.find(each => each.number === number);
      if (change !== undefined) drop(refOf(change));
      rows.set(number, { ...rows.get(number) ?? TEAM, reviewedAt: new Date().toISOString(), handledAction: event === 'APPROVE' ? 'APPROVED' : 'COMMENTED' });
      drafts.delete(number);
      return draft(repo, number);
    },
    startAgentReview: async (workspaceId: string, repo: string, number: number) => {
      calls.push(['prepare', number]);
      tasks = [...tasks, readingTask(repo, number)];
      const { runs, task, ...started } = reviewOf503();
      return { ...started, id: `review-${number}`, workspaceId, repo, number, task: { ...task, id: `task-${number}` }, runs: runs.map(each => ({ ...each, state: 'RUNNING' as const, endedAt: null })) };
    },
    stopAgentReview: async (id: string) => { calls.push(['stop', id]); tasks = tasks.filter(task => task.targetId !== id); return review.value; },
    setNoticeSource: async (_: string, taskId: string | null) => { calls.push(['quiet', taskId]); }, removeAppNotice: async (id: string) => { calls.push(['clear', id]); },
    holdAgendaItem: (ref: string, until: string) => answered('hold', ref, until), gotItPick: (ref: string) => answered('dismiss', ref), markAgendaItem: (ref: string, mark: string | null) => answered('mark', ref, mark),
    commentPr: async (repo: string, number: number, body: string) => { calls.push(['comment', number, body]); return detail(number); },
    updatePrReviewer: async (_: string, number: number, login: string, requested: boolean) => { calls.push(['reviewer', number, login, requested]); },
    setReviewThreadResolved: async (_: string, number: number, comment: number, resolved: boolean) => { calls.push(['resolve', number, comment, resolved]); },
    setPrMonitored: async (id: number, monitored: boolean) => { calls.push(['follow', id, monitored]); const row = { ...rows.get(id) ?? TEAM, monitoredAt: new Date().toISOString() }; rows.set(id, row); return row; },
  };
  // Whatever else the app asks on the way fails as an offline backend's would, and listeners hear nothing.
  const bridge = new Proxy(stubs, {
    get: (target, key) => key in target ? target[key as string] : typeof key === 'string' && key.startsWith('on') ? () => () => {} : async () => { throw new Error(`No ${String(key)} in this fixture`); },
  }) as unknown as Bridge;
  /** Its author asks for a review once more, and the next sync brings it. */
  const ask = (number: number) => {
    waiting = [...waiting, ...CHANGES.filter(each => each.number === number).map(change => waitingOf({ ...change, action: 'review', asked: 0 }))];
    window.dispatchEvent(new CustomEvent('shifting:pr-monitor-changed'));
  };
  return { bridge, calls, ask };
}
