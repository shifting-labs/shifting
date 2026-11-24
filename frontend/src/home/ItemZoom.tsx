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
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { ArrowUpRight, Bot, Circle, CircleCheck, CircleDot, CircleX, FileDiff, GitCommitHorizontal, GitPullRequest, LoaderCircle, MessageSquare, NotebookPen, X,
  type LucideIcon } from 'lucide-react';
import { relativeTime } from '@bytequay/ui/relativeTime';
import type { JiraIssueDetail } from '@bytequay/jira/contracts';
import { taskStatePill } from '../agents/taskStatus';
import Avatar from '../Avatar';
import { SourceIcon } from '../cards/Card';
import { zoomReference } from '../githubReference';
import { previewMarkdown } from '../ReferenceCard';
import { requestPullFiles } from '../pulls/changesRequest';
import MarkdownBody from '../pulls/MarkdownBody';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import type { AgentTaskDto, PullRequestDetailDto, PullRequestDto, PullRequestRoute, RepositoryIssueSnapshotDto, WorkspaceIssueDetailDto } from '../types';
import { useZoom } from '../Zoom';
import type { WorkItemDto } from '../workitems/contracts';
import { repoKey, type RefItem } from './RefChips';
import { openTarget } from './TodayList';
import '../css/upfront.css';

export type PeekTone = 'open' | 'run' | 'wait' | 'done' | 'muted' | 'danger';
type PeekRow = { icon: LucideIcon | 'jira'; tone: PeekTone | 'dim'; text: string; meta: string };

/** What the zoom draws for an item, from what ByteQuay stored about it: nothing here reaches GitHub or Jira, or marks a pull request viewed. */
export type Peek = {
  kind: RefItem['kind'];
  key: string;
  title: string;
  state: { label: string; tone: PeekTone } | null;
  meta: { label: string; value: string; avatar?: { login: string; url: string | null } }[];
  /** Markdown, and where its references resolve: a repository read through a workspace or an account. */
  body: { text: string; repo?: string; workspaceId?: string | null; accountId?: number } | null;
  list: { label: string; rows: PeekRow[] } | null;
  /** Where the item lives in full: GitHub or Jira outside ByteQuay, or the app's own page. */
  open: { label: string; outside: boolean; run: () => void };
  changes?: () => void;
};

const HEADS: Record<RefItem['kind'], { name: string; icon: LucideIcon | 'jira' }> = {
  pr: { name: 'Pull request', icon: GitPullRequest }, issue: { name: 'GitHub issue', icon: CircleDot }, jira: { name: 'Jira ticket', icon: 'jira' },
  local: { name: 'Local work item', icon: NotebookPen }, task: { name: 'Agent task', icon: Bot },
};

const OPEN_ITEM = 'bytequay:home-item';
const CLOSE_MS = 170;

/** Opens a linked item in the zoom over Home; one ByteQuay has nothing stored for opens in its own layer instead. */
export function openItemZoom(ref: RefItem): void {
  window.dispatchEvent(new CustomEvent<RefItem>(OPEN_ITEM, { detail: ref }));
}

const date = (iso: string | null | undefined): string => iso ? new Date(iso).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }) : '';
const age = (iso: string | null | undefined): string => relativeTime(iso, { suffix: false });
const firstLine = (text: string | null | undefined): string => (text ?? '').trim().split('\n')[0].trim();
const outside = (url: string) => () => { void window.bridge.openExternal(url); };
const markdown = (text: string | null | undefined, scope: Omit<NonNullable<Peek['body']>, 'text'> = {}): Peek['body'] => {
  const shown = previewMarkdown(text);
  return shown === '' ? null : { text: shown, ...scope };
};

/** How long a check ran, as "40s" or "3m". */
export function took(start: string | null, end: string | null): string {
  if (start === null || end === null) return '';
  const seconds = Math.max(0, Math.round((Date.parse(end) - Date.parse(start)) / 1000));
  return seconds < 60 ? `${seconds}s` : seconds < 3600 ? `${Math.round(seconds / 60)}m` : `${Math.floor(seconds / 3600)}h ${Math.round(seconds % 3600 / 60)}m`;
}

const CHECK_ROWS: Record<PullRequestDetailDto['checkRuns'][number]['category'], Pick<PeekRow, 'icon' | 'tone'>> = {
  successful: { icon: CircleCheck, tone: 'open' }, failing: { icon: CircleX, tone: 'danger' }, pending: { icon: LoaderCircle, tone: 'run' },
  neutral: { icon: Circle, tone: 'dim' }, skipped: { icon: Circle, tone: 'dim' }, cancelled: { icon: CircleX, tone: 'dim' },
};

/**
 * A pull request as its stored row and detail have it. The list is what changed since the viewer's review, else its checks, else its
 * comments; a pull request no detail read has stored yet shows its row alone.
 */
export function pullPeek(repo: string, number: number, row: PullRequestDto | null, detail: PullRequestDetailDto | null, fallbackTitle: string,
  openChanges: () => void, scope: { workspaceId?: string | null; accountId?: number } = {}): Peek | null {
  if (row === null && detail === null) return null;
  const state = (detail?.state ?? row?.state ?? 'open').toLowerCase();
  const merged = (detail?.mergedAt ?? row?.mergedAt ?? null) !== null || state === 'merged';
  const draft = detail?.draft ?? row?.draft ?? false;
  const pill: Peek['state'] = merged ? { label: 'Merged', tone: 'done' } : state === 'closed' ? { label: 'Closed', tone: 'danger' }
    : draft ? { label: 'Draft', tone: 'muted' } : { label: 'Open', tone: 'open' };
  const author = detail?.author ?? row?.author ?? null;
  const runs = detail?.checkRuns ?? [];
  const passed = runs.filter(run => run.category === 'successful').length;
  const additions = detail?.additions ?? row?.additions ?? 0;
  const deletions = detail?.deletions ?? row?.deletions ?? 0;
  const files = detail === null ? '' : ` · ${detail.changedFiles} file${detail.changedFiles === 1 ? '' : 's'}`;
  const decided = detail?.reviewers.find(reviewer => reviewer.state === 'APPROVED' || reviewer.state === 'CHANGES_REQUESTED');
  const meta: Peek['meta'] = [
    ...(author === null ? [] : [{ label: 'Author', value: author, avatar: { login: author, url: detail?.authorAvatarUrl ?? row?.authorAvatarUrl ?? null } }]),
    ...((detail?.headRef ?? row?.headRef ?? null) === null ? [] : [{ label: 'Branch', value: detail?.headRef ?? row?.headRef ?? '' }]),
    ...(runs.length === 0 ? [] : [{ label: 'Checks', value: `${passed} of ${runs.length} pass` }]),
    { label: 'Changes', value: `+${additions} −${deletions}${files}` },
    ...(decided === undefined ? [] : [{ label: 'Review', value: `${decided.state === 'APPROVED' ? 'approved' : 'changes requested'} by ${decided.login}`,
      avatar: { login: decided.login, url: decided.avatarUrl } }]),
  ];
  const activity = detail?.recentActivity ?? [];
  const reviewed = row?.reviewedAt ?? null;
  const commits = reviewed === null ? [] : activity.filter(event => event.eventType === 'committed' && event.timestamp !== null && event.timestamp > reviewed);
  const comments = activity.filter(event => event.eventType === 'commented');
  const list: Peek['list'] = commits.length > 0
    ? { label: 'New commits', rows: commits.map(event => ({ icon: GitCommitHorizontal, tone: 'muted', text: firstLine(event.body), meta: age(event.timestamp) })) }
    : runs.length > 0
      ? { label: 'Checks', rows: runs.map(run => ({ ...CHECK_ROWS[run.category], text: run.name ?? 'Check', meta: took(run.startedAt, run.completedAt) })) }
      : comments.length > 0
        ? { label: `Comments · ${comments.length}`, rows: comments.map(event => ({ icon: MessageSquare, tone: 'muted', text: `${event.actor}: ${firstLine(event.body)}`, meta: age(event.timestamp) })) }
        : null;
  const url = detail?.htmlUrl ?? row?.htmlUrl ?? `https://github.com/${repo}/pull/${number}`;
  return {
    kind: 'pr', key: repoKey(repo, number), title: detail?.title ?? row?.title ?? fallbackTitle, state: pill, meta,
    body: markdown(detail?.body, { repo, ...scope }), list,
    open: { label: 'Open in GitHub', outside: true, run: outside(url) }, changes: openChanges,
  };
}

/** An open issue as the workspace's stored list has it, with the comments its last detail read kept. */
export function issuePeek(repo: string, workspaceId: string, issue: RepositoryIssueSnapshotDto['issues'][number] | null, detail: WorkspaceIssueDetailDto | null): Peek | null {
  if (issue === null) return null;
  const comments = (detail?.timeline ?? []).filter(event => event.event === 'commented');
  return {
    kind: 'issue', key: repoKey(repo, issue.number), title: issue.title, state: { label: 'Open', tone: 'open' },
    meta: [
      { label: 'Author', value: issue.author, avatar: { login: issue.author, url: issue.authorAvatarUrl } },
      ...(issue.labels.length === 0 ? [] : [{ label: 'Labels', value: issue.labels.join(' · ') }]),
      { label: 'Opened', value: date(issue.createdAt) },
    ],
    body: markdown(issue.body, { repo, workspaceId }),
    list: comments.length === 0 ? null : { label: `Comments · ${issue.commentCount}`,
      rows: comments.map(event => ({ icon: MessageSquare, tone: 'muted', text: `${event.actor ?? 'Someone'}: ${firstLine(event.body)}`, meta: date(event.timestamp) })) },
    open: { label: 'Open in GitHub', outside: true, run: outside(issue.htmlUrl) },
  };
}

const JIRA_TONES: Record<string, PeekTone> = { done: 'done', indeterminate: 'run' };

/** A Jira ticket as ByteQuay last cached it, with the tickets it links and its agent task. */
export function jiraPeek(detail: JiraIssueDetail): Peek {
  const { issue } = detail;
  return {
    kind: 'jira', key: issue.key, title: issue.title, state: { label: issue.status.name, tone: JIRA_TONES[issue.status.category.toLowerCase()] ?? 'muted' },
    meta: [
      ...(issue.assignee === null ? [] : [{ label: 'Assignee', value: issue.assignee.displayName, avatar: { login: issue.assignee.displayName, url: issue.assignee.avatarUrl } }]),
      ...(issue.priority === null ? [] : [{ label: 'Priority', value: issue.priority.name }]),
      { label: 'Type', value: issue.type },
    ],
    body: markdown(issue.body),
    list: detail.links.length === 0 && issue.task === null ? null : { label: 'Linked', rows: [
      ...detail.links.map(link => ({ icon: 'jira' as const, tone: 'muted' as const, text: `${link.issue.key} ${link.issue.title}`, meta: link.relation })),
      ...(issue.task === null ? [] : [{ icon: Bot, tone: 'muted' as const, text: 'Agent task', meta: 'agent' }]),
    ] },
    open: { label: 'Open in Jira', outside: true, run: outside(issue.url) },
  };
}

/** A local work item, kept on this Mac, with what it links. */
export function workPeek(item: WorkItemDto, open: () => void): Peek {
  return {
    kind: 'local', key: 'Work item', title: item.title, state: { label: 'Local', tone: 'muted' },
    meta: [{ label: 'Where', value: 'This Mac' }, { label: 'Updated', value: date(item.updatedAt) }],
    body: markdown(item.acceptanceCriteria),
    list: item.links.length === 0 ? null : { label: 'Linked', rows: item.links.map(link => ({
      icon: link.kind === 'JIRA' ? 'jira' as const : link.kind === 'PULL_REQUEST' ? GitPullRequest : link.kind === 'ISSUE' ? CircleDot : Bot,
      tone: 'muted' as const, text: `${link.label} ${link.title}`, meta: link.status })) },
    open: { label: 'Open note', outside: false, run: open },
  };
}

const TASK_TONES: Record<string, PeekTone> = { 'is-running': 'run', 'is-failed': 'danger', 'is-recovery': 'wait', 'is-idle': 'muted', '': 'done' };

/** An agent task as its store has it: where it runs, what it last said, and what it links. */
export function taskPeek(task: AgentTaskDto, repo: string | null, lastMessage: string | null, open: () => void): Peek {
  const pill = taskStatePill(task);
  const ended = task.terminalAt !== null;
  const linked: PeekRow[] = [
    ...(task.pullRequest == null || repo === null ? [] : [{ icon: GitPullRequest, tone: 'muted' as const, text: `${repoKey(repo, task.pullRequest.number)} ${task.pullRequest.title}`, meta: 'PR' }]),
    ...(task.issueSource == null ? [] : [{ icon: CircleDot, tone: 'muted' as const, text: task.issueSource.title, meta: 'issue' }]),
    ...(task.jiraSource == null ? [] : [{ icon: 'jira' as const, tone: 'muted' as const, text: `${task.jiraSource.key} ${task.jiraSource.title}`, meta: 'Jira' }]),
  ];
  return {
    kind: 'task', key: 'Task', title: task.title, state: { label: pill.label, tone: TASK_TONES[pill.className] ?? 'muted' },
    meta: [
      ...(repo === null ? [] : [{ label: 'Repository', value: repo }]),
      ended ? { label: 'Took', value: took(task.createdAt, task.terminalAt) } : { label: 'Started', value: `${age(task.createdAt)} ago` },
      ...(task.generatedBranch === null ? [] : [{ label: 'Branch', value: task.generatedBranch }]),
    ],
    body: markdown(task.summary?.finalResponse ?? lastMessage), list: linked.length === 0 ? null : { label: 'Linked', rows: linked },
    open: { label: 'Open task', outside: false, run: open },
  };
}

const read = <T,>(call: () => Promise<T>): Promise<T | null> => Promise.resolve().then(call).catch(() => null);

/** Reads what ByteQuay stored about a linked item; null when it has nothing, or the item is one the zoom does not draw. */
export async function loadPeek(ref: RefItem, close: () => void): Promise<Peek | null> {
  const { target } = ref;
  const open = () => { close(); openTarget(target); };
  if (target.kind === 'PULL' && target.repo !== null && target.number !== null) {
    const { repo, number, workspaceId } = target;
    const accountId = target.accountId ?? undefined;
    const route: PullRequestRoute | undefined = workspaceId ?? (accountId === undefined ? undefined : { accountId });
    const [row, detail] = await Promise.all([read(() => window.bridge.findStoredPullRequest(repo, number, route)),
      read(() => window.bridge.findStoredPullRequestDetail(repo, number, route))]);
    return pullPeek(repo, number, row, detail, ref.title, () => {
      close();
      requestPullFiles(repo, number);
      zoomReference({ kind: 'pull', repo, number, workspaceId: workspaceId ?? undefined, ...(accountId === undefined ? {} : { accountId }) });
    }, { workspaceId, accountId });
  }
  if (target.kind === 'ISSUE' && target.repo !== null && target.number !== null && target.workspaceId !== null) {
    const { repo, number, workspaceId } = target;
    const [issue, detail] = await Promise.all([read(() => window.bridge.fetchWorkspaceIssue(workspaceId, number)),
      read(() => window.bridge.fetchWorkspaceIssueDetail(workspaceId, number))]);
    return issuePeek(repo, workspaceId, issue, detail);
  }
  if (target.kind === 'JIRA' && target.id !== null && target.connectionId !== null && target.cloudId !== null) {
    const { connectionId, cloudId, id } = target;
    const detail = await read(() => window.bridge.getJiraIssue({ connectionId, cloudId, issueId: id }));
    return detail === null ? null : jiraPeek(detail);
  }
  if (target.kind === 'WORK' && target.id !== null && target.workspaceId !== null) {
    const { id, workspaceId } = target;
    const item = (await read(() => window.bridge.listWorkItems(workspaceId)))?.find(each => each.id === id);
    return item === undefined ? null : workPeek(item, open);
  }
  if (target.kind === 'TASK' && target.id !== null && target.workspaceId !== null) {
    const { id, workspaceId } = target;
    const [task, activity, workspace] = await Promise.all([read(() => window.bridge.getAgentTask(id, workspaceId)),
      read(() => window.bridge.listAgentTaskActivity(workspaceId)), read(() => window.bridge.getWorkspace(workspaceId))]);
    return task === null ? null : taskPeek(task, workspace?.selectedRepo ?? null, activity?.[id]?.lastMessage?.text ?? null, open);
  }
  return null;
}

const reduced = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;

/**
 * The zoom Home opens a linked item in, over the page: the item's type, key, title and state, a few facts, its description, and one
 * list. It opens once the item is read, so an item ByteQuay has nothing stored for goes straight to its own layer; Escape and the
 * backdrop close it.
 */
export function ItemZoomHost() {
  const [peek, setPeek] = useState<Peek | null>(null);
  const [on, setOn] = useState(false);
  // Each open or close takes a turn; a later one cancels what an earlier one still had pending.
  const turn = useRef(0);
  const close = useCallback(() => {
    const mine = ++turn.current;
    setOn(false);
    if (reduced()) setPeek(null);
    else window.setTimeout(() => { if (mine === turn.current) setPeek(null); }, CLOSE_MS);
  }, []);
  useEffect(() => {
    const open = (event: Event) => {
      const ref = (event as CustomEvent<RefItem>).detail;
      const mine = ++turn.current;
      void loadPeek(ref, close).then(found => {
        if (mine !== turn.current) return;
        if (found === null) { openTarget(ref.target); return; }
        setPeek(found);
        if (reduced()) { setOn(true); return; }
        requestAnimationFrame(() => requestAnimationFrame(() => { if (mine === turn.current) setOn(true); }));
      });
    };
    window.addEventListener(OPEN_ITEM, open);
    return () => window.removeEventListener(OPEN_ITEM, open);
  }, [close]);
  useZoom(close, peek !== null);
  if (peek === null) return null;
  return createPortal(<ItemZoom peek={peek} on={on} onClose={close} />, document.body);
}

const TONE = (tone: PeekRow['tone']) => `is-${tone}`;

function HeadIcon({ icon: Icon, size }: { icon: LucideIcon | 'jira'; size: number }) {
  return Icon === 'jira' ? <SourceIcon source="jira" size={size} /> : <Icon size={size} aria-hidden="true" />;
}

export function ItemZoom({ peek, on, onClose }: { peek: Peek; on: boolean; onClose: () => void }) {
  const head = HEADS[peek.kind];
  const dialog = useRef<HTMLDivElement>(null);
  // Focus moves into the zoom while it is open and back to where it was after.
  useEffect(() => {
    const before = document.activeElement;
    dialog.current?.focus();
    return () => { if (before instanceof HTMLElement) before.focus(); };
  }, []);
  return (
    <>
      <div className={`item-zoom-scrim${on ? ' is-on' : ''}`} onMouseDown={onClose} />
      <div ref={dialog} tabIndex={-1} role="dialog" aria-modal="true" aria-label={`${head.name} ${peek.key}`} className={`item-zoom${on ? ' is-on' : ''}`}>
        <div className="item-zoom__head">
          <span className={`item-zoom__type is-${peek.kind}`}><HeadIcon icon={head.icon} size={16} /></span>
          <span className="item-zoom__key">{peek.key}</span>
          <span className="item-zoom__title" title={peek.title}>{peek.title}</span>
          {peek.state !== null && <span className={`item-zoom__state ${TONE(peek.state.tone)}`}>{peek.state.label}</span>}
          <span className="item-zoom__spacer" />
          {peek.changes !== undefined && (
            <button type="button" className="item-zoom__button" title="View in Changes" onClick={peek.changes}>
              <FileDiff size={14} aria-hidden="true" /><span className="item-zoom__button-label">View in Changes</span>
            </button>
          )}
          <button type="button" className="item-zoom__button" title={peek.open.outside ? `${peek.open.label} (outside ByteQuay)` : peek.open.label} onClick={peek.open.run}>
            <ArrowUpRight size={14} aria-hidden="true" /><span className="item-zoom__button-label">{peek.open.label}</span>
          </button>
          <button type="button" className="item-zoom__close" aria-label="Close" title="Close (Esc)" onClick={onClose}><X size={16} aria-hidden="true" /></button>
        </div>
        <div className="item-zoom__scroll">
          <div className="item-zoom__body">
            <div className="item-zoom__meta">
              {peek.meta.map(meta => (
                <div key={meta.label} className="item-zoom__fact">
                  <span className="item-zoom__label">{meta.label}</span>
                  <span className="item-zoom__value">
                    {meta.avatar !== undefined && <Avatar login={meta.avatar.login} avatarUrl={meta.avatar.url} size={18} />}
                    <span title={meta.value}>{meta.value}</span>
                  </span>
                </div>
              ))}
            </div>
            {peek.body !== null && <PeekBody body={peek.body} />}
            {peek.list !== null && peek.list.rows.length > 0 && (
              <div className="item-zoom__section">
                <span className="item-zoom__list-label">{peek.list.label}</span>
                <div role="list" className="item-zoom__list">
                  {peek.list.rows.map((row, index) => (
                    <div key={index} role="listitem" className="item-zoom__row">
                      <span className={`item-zoom__row-icon ${TONE(row.tone)}`}><HeadIcon icon={row.icon} size={15} /></span>
                      <span className="item-zoom__row-text">{row.text}</span>
                      <span className="item-zoom__row-meta">{row.meta}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </>
  );
}

function PeekBody({ body }: { body: NonNullable<Peek['body']> }): ReactNode {
  const text = <MarkdownBody body={body.text} repository={body.repo} className="item-zoom__text" />;
  if (body.repo === undefined) return text;
  return body.workspaceId != null
    ? <WorkspacePullRequestScope workspaceId={body.workspaceId}>{text}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={body.accountId}>{text}</AccountPullRequestScope>;
}
