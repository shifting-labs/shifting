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
import { plural } from '@shifting/ui/displayText';
import { taskCardState, taskLastMessage, type WorkspaceTask } from '../agents/attention';
import { taskArchived } from '../agents/taskStatus';
import { pullRequestIsMine } from '../pulls/model';
import { isDecision, type AppNotice } from '../notices/contracts';
import { laneLabel } from '../settings/model';
import type { JiraIssue } from '../jira/contracts';
import type { AgendaTargetDto, AgentTaskActivityDto, AgentTaskDto, AuthoredIssueDto, PullRequestDto } from '../types';
import type { WorkItemDto } from '../workitems/contracts';
import { pullRequestAttentionKey, type AttentionItem, type AttentionTone } from './attention';
import { attentionKey } from './today';

/** Where a piece of work comes from; it picks the row's glyph and the tab that lists it. */
export type WorkSource = 'jira' | 'issue' | 'local' | 'pr';

/** Where work stands, in the order My work lists it. A row is in exactly one. */
export type WorkGroup = 'needs' | 'run' | 'ready' | 'review' | 'draft' | 'nopr' | 'merged' | 'closed';

export const WORK_GROUPS: { id: WorkGroup; name: string }[] = [
  { id: 'needs', name: 'Needs you' },
  { id: 'run', name: 'Running' },
  { id: 'ready', name: 'Ready to merge' },
  { id: 'review', name: 'In review' },
  { id: 'draft', name: 'Draft' },
  { id: 'nopr', name: 'No pull request yet' },
  { id: 'merged', name: 'Merged' },
  { id: 'closed', name: 'Closed' },
];

export type WorkTone = AttentionTone | 'draft';

/** The one next step a row offers: answer people, answer the agent, or something a click does. */
export type WorkAction = 'reply' | 'answer' | 'fix' | 'see' | 'merge' | 'ready' | 'done' | 'start';

/** What a row says under its title: who, then what they said or do. */
export type WorkNote = { who: string; text: string; live?: true };

type Place = { group: WorkGroup; state: { text: string; tone: WorkTone }; action: WorkAction | null; note: WorkNote | null };

/** One line of My work. */
export type WorkRow = Place & {
  key: string;
  item: WorkItem;
  /** The pull request its state and its next step are about. */
  pr: WorkPr | null;
  /** Whether that pull request names the row; otherwise the ticket, issue or local work does. */
  byPull: boolean;
  title: string;
  /** LAKE-412, repository #42, or the repository of local work. */
  ref: string;
  at: string;
};

/** A pull request a piece of work delivers through. */
export type WorkPr = {
  repo: string;
  number: number;
  title: string;
  state: 'open' | 'draft' | 'merged' | 'closed';
  /** The stored row when the attention list holds it; a task's own record names only its state. */
  row: PullRequestDto | null;
  /** Where it opens: the workspace that lists it, else the connected account that found it; neither opens through the desktop sign-in. */
  workspaceId: string | null;
  accountId: number | null;
};

export type WorkItem = {
  key: string;
  source: WorkSource;
  /** ENG-1, repository#42, or nothing for local work. */
  label: string;
  title: string;
  updatedAt: string;
  target: AgendaTargetDto;
  /** The task working on it: the running one, else the one waiting on you, else the newest open one. */
  task: AgentTaskDto | null;
  running: { laneId: string; agent: string; text: string; since: string } | null;
  prs: WorkPr[];
  /** What one of its tasks waits on the viewer for, exactly while Decide holds it. */
  decision: AppNotice | null;
  /** The ticket, for its status, its newest activity and who it is assigned to. */
  ticket: JiraIssue | null;
  /** The key a first task starts with; null when this cannot start one. */
  startKey: string | null;
  /** Every Needs attention and Today key this work stands for: its own, its pull requests' and its tasks'. */
  keys: string[];
  /** How the work ended, such as Done, Closed or Merged; null while it is open. Only My work lists ended work. */
  ended: string | null;
  /** The repositories it touches: its own, its pull requests' and its tasks'. */
  repos: string[];
  /** Every agent that worked on it. */
  agents: string[];
  /** An issue the viewer opened and nobody assigned to them: it waits on others. */
  authored?: true;
  /** The local work item started from this issue or ticket: it joins this row, with its tasks and pull requests, rather than listing twice. */
  note?: { id: string; workspaceId: string; title: string };
};

function target(kind: AgendaTargetDto['kind'], fields: Partial<AgendaTargetDto>): AgendaTargetDto {
  return { kind, workspaceId: null, repo: null, number: null, id: null, connectionId: null, cloudId: null, ...fields };
}

const prKey = (repo: string, number: number) => `${repo}#${number}`.toLowerCase();

export const repoName = (repo: string) => repo.slice(repo.indexOf('/') + 1);

function prState(pr: Pick<PullRequestDto, 'state' | 'draft'>): WorkPr['state'] {
  const state = pr.state?.toLowerCase();
  return state === 'merged' || state === 'closed' ? state : pr.draft ? 'draft' : 'open';
}

function hasReviewFeedback(row: PullRequestDto): boolean {
  const activity = row.latestActivity;
  if (activity == null || activity.actor === null || activity.actor.toLowerCase() === row.author?.toLowerCase() || activity.actor.endsWith('[bot]')
    || !['commented', 'review_thread', 'reviewed'].includes(activity.event)) return false;
  // Reading is not responding; a reply or a new revision hands the PR back to reviewers.
  return [row.reviewedAt, row.headPushedAt].every(at => at === null || Date.parse(at) < Date.parse(activity.timestamp));
}

function readyToMerge(pr: WorkPr): boolean {
  const row = pr.row;
  return pr.state === 'open' && row !== null && row.reviewDecision === 'APPROVED' && row.mergeable === true && row.mergeableState === 'clean'
    && row.ciStatus !== 'FAILING' && row.ciStatus !== 'PENDING';
}

/** What someone else last wrote on the pull request. */
function lastWords({ latestActivity: activity, author }: PullRequestDto): WorkNote | null {
  if (activity == null || activity.actor === null || !activity.excerpt || activity.actor.toLowerCase() === author?.toLowerCase()) return null;
  return { who: activity.actor, text: activity.excerpt };
}

/** Where a pull request stands and what it asks of the viewer. */
export function pullPlace(pr: WorkPr): Place {
  const { row } = pr;
  const place = (group: WorkGroup, text: string, tone: WorkTone, action: WorkAction | null = null, note: WorkNote | null = null): Place =>
    ({ group, state: { text, tone }, action, note });
  if (pr.state === 'merged') return place('merged', 'Merged', 'purple');
  if (pr.state === 'closed') return place('closed', 'Closed, not merged', 'neutral');
  if (pr.state === 'draft') return place('draft', 'Draft', 'draft', 'ready');
  if (row === null) return place('review', 'Open', 'neutral');
  if (row.latestActivity?.event === 'added_to_merge_queue') return place('review', 'In the merge queue', 'neutral');
  if (readyToMerge(pr)) return place('ready', 'Approved', 'green', 'merge');
  if (row.reviewDecision === 'CHANGES_REQUESTED') return place('needs', 'Changes requested', 'red', 'reply', lastWords(row));
  // A reviewer's words come next, as Today picks them: many reviewers ask for changes in a plain comment review.
  if (hasReviewFeedback(row)) return place('needs', 'Feedback received', 'amber', 'reply', lastWords(row));
  if (row.ciStatus === 'FAILING') {
    const failing = row.failingChecks ?? [];
    return place('needs', failing.length === 0 ? 'Checks failing' : `${plural(failing.length, 'check')} failing`, 'red', 'fix',
      failing.length === 0 ? null : { who: failing.join(', '), text: 'failed on the last push' });
  }
  if (row.mergeableState === 'dirty') return place('needs', 'Merge conflicts', 'red', 'fix');
  if (row.reviewDecision === 'APPROVED') {
    return row.ciStatus === 'PENDING' ? place('review', 'Approved, checks running', 'green') : place('needs', 'Approved, can’t merge yet', 'amber', 'see');
  }
  const reviewers = row.requestedReviewers;
  return place('review', reviewers.length === 0 ? 'Waiting on review' : reviewers.length === 1 ? `Waiting on ${reviewers[0]}` : `Waiting on ${reviewers.length} reviewers`, 'neutral');
}

const DECISION_STATES: Partial<Record<AppNotice['kind'], string>> = { QUESTION: 'Agent has a question', APPROVAL: 'Agent needs approval', STUCK: 'Agent looks stuck',
  QUEUE_PAUSED: 'Agent is paused', CI_ATTENTION: 'Agent is stuck on checks' };

/** The most pressing pull request speaks for work that has several. */
const PRESSING: WorkGroup[] = ['needs', 'ready', 'review', 'draft', 'merged', 'closed'];

const isEnd = (group: WorkGroup) => group === 'merged' || group === 'closed';

/** What the ticket itself asks, when none of its open pull requests asks for anything. */
function ticketAsks(ticket: JiraIssue, merged: WorkPr | null): Place | null {
  const { latestActivity: activity, assignee, status } = ticket;
  const { actor, note } = activity ?? { actor: null, note: null };
  if (activity?.kind === 'COMMENTED' && actor !== null && actor.accountId !== assignee?.accountId && note?.includes('?')) {
    return { group: 'needs', state: { text: 'Question on the ticket', tone: 'amber' }, action: 'reply', note: { who: actor.displayName, text: note } };
  }
  if (merged === null) return null;
  // Someone moved it on after the merge, such as to a test column, so it is where they want it.
  const moved = activity?.kind === 'STATUS_CHANGED' && merged.row?.mergedAt != null && Date.parse(activity.at) > Date.parse(merged.row.mergedAt);
  return moved ? { group: 'review', state: { text: status.name, tone: 'neutral' }, action: null, note: null }
    : { group: 'needs', state: { text: 'Ticket is behind', tone: 'amber' }, action: 'done',
      note: { who: `${repoName(merged.repo)} #${merged.number}`, text: `is merged. The ticket still says ${status.name}.` } };
}

/**
 * The row for a piece of work, or for some of its pull requests. The viewer's own decision comes first, then what an agent is already
 * doing about it, then what people ask.
 *
 * @param byItem lists it under its own name even when one pull request delivers it, as its own tab does
 */
export function workRow(item: WorkItem, prs: WorkPr[] = item.prs, byItem = false): WorkRow {
  const [lead] = prs.map(pr => ({ pr, place: pullPlace(pr) })).sort((left, right) => PRESSING.indexOf(left.place.group) - PRESSING.indexOf(right.place.group));
  const some = prs.length < item.prs.length;
  const row = (place: Place, about: 'pull' | 'item', at: string | null | undefined = null): WorkRow => {
    const pr = lead?.pr ?? null;
    const byPull = pr !== null && about === 'pull' && !byItem && (item.source === 'pr' || prs.length === 1);
    return { ...place, key: some && pr !== null ? prKey(pr.repo, pr.number) : item.key, item, pr, byPull, title: byPull ? pr.title : item.title,
      ref: byPull ? `${repoName(pr.repo)} #${pr.number}` : item.source === 'jira' ? item.label
        : item.source === 'local' ? repoName(item.repos[0] ?? '') : item.label.replace('#', ' #'),
      at: at ?? (byPull ? pr.row?.updatedAt : null) ?? item.updatedAt };
  };
  const ended = lead !== undefined && isEnd(lead.place.group);
  // Its task works on one of the pull requests, so a row for another one says nothing of it.
  const mine = !some || lead !== undefined && item.task?.pullRequest?.number === lead.pr.number;
  const own: Place = lead?.place ?? { group: 'nopr', state: { text: 'No pull request yet', tone: 'neutral' }, action: null, note: null };
  if (item.decision !== null && mine) {
    const { kind, laneId, message, occurredAt } = item.decision;
    return row({ group: 'needs', state: { text: DECISION_STATES[kind] ?? 'Agent needs you', tone: 'amber' }, action: 'answer',
      note: { who: laneLabel(laneId), text: message.split('\n')[0] } }, 'pull', occurredAt);
  }
  if (item.running !== null && mine) {
    return row({ group: 'run', state: ended ? { text: 'No pull request yet', tone: 'neutral' } : own.state, action: null,
      note: { who: item.running.agent, text: item.running.text, live: true } }, ended ? 'item' : 'pull', item.running.since);
  }
  if (lead !== undefined && !ended && (some || item.ticket === null || lead.place.group === 'needs' || lead.place.group === 'ready')) {
    return row(own, 'pull', own.action === 'reply' ? lead.pr.row?.latestActivity?.timestamp : null);
  }
  const merged = lead?.place.group === 'merged' ? lead.pr : null;
  const asks = some || item.ticket === null || item.ended !== null ? null : ticketAsks(item.ticket, merged);
  if (asks !== null) return row(asks, 'item', item.ticket?.latestActivity?.kind === 'COMMENTED' && asks.action === 'reply' ? item.ticket.latestActivity.at : null);
  if (lead !== undefined && !ended) return row(own, 'pull');
  if (merged !== null) return row(own, 'pull', merged.row?.mergedAt);
  if (some || item.source === 'pr') return row(own, 'pull');
  if (item.ended !== null) return row({ group: 'closed', state: { text: item.ended, tone: 'neutral' }, action: null, note: null }, 'item', item.ticket?.completedAt);
  const status = item.ticket?.status.name ?? (item.authored ? 'Opened by you' : item.source === 'issue' ? 'Open issue' : 'No pull request yet');
  return row({ group: 'nopr', state: { text: status, tone: 'neutral' }, action: item.startKey === null ? null : 'start', note: null }, 'item');
}

/** My work's tabs: everything, or what comes from one place. */
export type WorkTab = 'all' | WorkSource;

const newest = (left: WorkRow, right: WorkRow) => Date.parse(right.at) - Date.parse(left.at);

/** A tab's rows, newest first. Each piece of work is one row, except under Pull requests, which lists every pull request once. */
export function workRows(items: WorkItem[], tab: WorkTab = 'all'): WorkRow[] {
  if (tab === 'all') return items.map(item => workRow(item)).sort(newest);
  if (tab !== 'pr') return items.filter(item => item.source === tab).map(item => workRow(item, item.prs, true)).sort(newest);
  const rows = items.flatMap(item => item.prs.map(pr => workRow(item, [pr])));
  const seen = new Set<string>();
  return rows.filter(({ pr }) => {
    if (pr === null || seen.has(prKey(pr.repo, pr.number))) return false;
    seen.add(prKey(pr.repo, pr.number));
    return true;
  }).sort(newest);
}

const later = (left: string, right: string) => Date.parse(right) > Date.parse(left) ? right : left;

/**
 * Builds one piece of work from what it is and the tasks working on it. Pull requests come from the tasks' records, read in full from
 * the attention rows when they hold them, plus any the work names itself.
 */
function workItem(
  base: Pick<WorkItem, 'key' | 'source' | 'label' | 'title' | 'updatedAt' | 'target' | 'ended'> & Partial<Pick<WorkItem, 'ticket' | 'startKey' | 'authored'>>,
  tasks: WorkspaceTask[],
  named: WorkPr[],
  rows: ReadonlyMap<string, PullRequestDto>,
  activity: Record<string, AgentTaskActivityDto>,
  decisions: ReadonlyMap<string, AppNotice>,
  note: WorkItemDto | null = null,
): WorkItem {
  const prs = new Map(named.map(pr => [prKey(pr.repo, pr.number), pr]));
  for (const { task, workspace } of tasks) {
    const pr = task.pullRequest;
    if (pr == null || prs.has(prKey(workspace.repository, pr.number))) continue;
    const row = rows.get(prKey(workspace.repository, pr.number)) ?? null;
    prs.set(prKey(workspace.repository, pr.number), { repo: workspace.repository, number: pr.number, title: pr.title, state: prState(row ?? pr), row,
      workspaceId: row?.workspaceId ?? workspace.id, accountId: row?.accountId ?? null });
  }
  const open = tasks.map(({ task }) => ({ task, state: taskCardState(task, activity[task.id] ?? null) })).filter(entry => entry.task.state === 'OPEN')
    .sort((left, right) => Number(right.state.spinning) - Number(left.state.spinning)
      || Number(right.state.label === 'Needs you') - Number(left.state.label === 'Needs you')
      || Date.parse(right.task.updatedAt) - Date.parse(left.task.updatedAt));
  const chosen = open[0] ?? null;
  const task = chosen?.task ?? null;
  const message = task === null ? null : taskLastMessage(task, activity[task.id] ?? null);
  const list = [...prs.values()];
  return {
    ticket: null,
    ...base,
    startKey: task === null ? base.startKey ?? null : null,
    ...(note === null ? {} : { note: { id: note.id, workspaceId: note.workspaceId, title: note.title } }),
    updatedAt: [...tasks.map(({ task: linked }) => linked.updatedAt), ...list.flatMap(pr => pr.row === null ? [] : [pr.row.updatedAt]),
      ...note === null ? [] : [note.updatedAt]].reduce(later, base.updatedAt),
    task,
    running: task === null || chosen?.state.spinning !== true ? null : {
      laneId: task.laneId, agent: laneLabel(task.laneId), since: task.mutationClaim?.acquiredAt ?? task.updatedAt,
      text: message?.author === 'AGENT' ? message.text.split('\n')[0] : 'Working',
    },
    prs: list,
    decision: tasks.map(({ task: linked }) => decisions.get(linked.id)).find(notice => notice !== undefined) ?? null,
    keys: [attentionKey(base.target), ...list.flatMap(pr => pr.row === null ? [] : [pullRequestAttentionKey(pr.row)]), ...tasks.map(({ task: linked }) => `task:${linked.id}`)]
      .filter((key): key is string => key !== null).map(key => key.toLowerCase()),
    repos: [...new Set([base.target.repo, ...list.map(pr => pr.repo), ...tasks.map(({ workspace }) => workspace.repository)]
      .filter((repo): repo is string => repo !== null))],
    agents: [...new Set(tasks.map(({ task: linked }) => laneLabel(linked.laneId)))],
  };
}

/** The tasks a local work item names. */
const workTasks = (entry: WorkItemDto): ReadonlySet<string> => new Set(entry.links.filter(link => link.kind === 'TASK').map(link => link.key));

/** The pull requests a local work item names, in full where the attention rows hold them. */
function workPrs(entry: WorkItemDto, rows: ReadonlyMap<string, PullRequestDto>): WorkPr[] {
  return entry.links.flatMap((link): WorkPr[] => {
    if (link.kind !== 'PULL_REQUEST') return [];
    const row = rows.get(link.key.toLowerCase());
    if (row !== undefined) {
      return [{ repo: row.repo, number: row.number, title: row.title, state: prState(row), row, workspaceId: row.workspaceId ?? entry.workspaceId, accountId: row.accountId ?? null }];
    }
    const split = link.key.lastIndexOf('#');
    return [{ repo: link.key.slice(0, split), number: Number(link.key.slice(split + 1)), title: link.title, row: null,
      state: link.state === 'MERGED' ? 'merged' : link.state === 'ENDED' ? 'closed' : 'open', workspaceId: entry.workspaceId, accountId: null }];
  });
}

/** What waits on the user, by task, as Decide holds it, so a row says so exactly while its decision is there. */
export const taskDecisions = (notices: AppNotice[]): ReadonlyMap<string, AppNotice> => new Map(notices.filter(isDecision).map(notice => [notice.taskId, notice]));

/** Whether an attention item is the viewer's own work, which My Work lists rather than Needs attention. */
export function isOwnWork(item: AttentionItem, viewerLogin: string | null): boolean {
  if (item.task !== undefined || item.jira !== undefined) return true;
  if (item.pr !== null) return pullRequestIsMine(item.pr, viewerLogin);
  return item.kind === 'assigned' || viewerLogin !== null && item.author?.toLowerCase() === viewerLogin.toLowerCase();
}

/**
 * Everything the viewer is working on: open Jira tickets and issues assigned to them, issues they opened anywhere, local work in
 * progress, and their open pull requests that none of those already deliver. Each task and pull request belongs to one piece of work;
 * a task is a link on it, never a row of its own.
 */
export function myWorkItems({ candidates, tasks, activity, work, viewerLogin, authored = [], ended = false, decisions = new Map() }: {
  candidates: AttentionItem[];
  tasks: WorkspaceTask[];
  activity: Record<string, AgentTaskActivityDto>;
  /** What each task waits on the user for, as `taskDecisions` reads it from the notices. */
  decisions?: ReadonlyMap<string, AppNotice>;
  /** Local work items of every watched repository. */
  work: WorkItemDto[];
  viewerLogin: string | null;
  /** Open issues the viewer opened in any repository and that changed in the last thirty days. */
  authored?: AuthoredIssueDto[];
  /** Also lists done tickets, closed issues and pull requests, finished local work, and ended or archived tasks, as My work does. */
  ended?: boolean;
}): WorkItem[] {
  const rows = new Map(candidates.flatMap(item => item.pr === null ? [] : [[prKey(item.repo, item.number), item.pr] as const]));
  const live = ended ? tasks : tasks.filter(({ task }) => !taskArchived(task));
  const claimed = new Set<string>();
  const claim = (linked: WorkspaceTask[]) => {
    linked.forEach(({ task }) => claimed.add(task.id));
    return linked;
  };
  const items: WorkItem[] = [];
  const local = work.filter(entry => !entry.isEpic && entry.state !== 'PLANNED' && (ended || entry.state === 'WORKING'));
  // Local work started from an issue or a ticket is that issue's or ticket's work: it joins that row, with its tasks and pull requests,
  // instead of listing a second time under the same title.
  const started = new Map<string, WorkItemDto>();
  for (const entry of local) {
    for (const link of entry.links) {
      if (link.kind === 'ISSUE') started.set(`issue:${link.key.toLowerCase()}`, entry);
      else if (link.kind === 'JIRA') started.set(`jira:${link.key.split(':').slice(1).join(':')}`.toLowerCase(), entry);
    }
  }
  const joined = new Set<string>();
  const join = (key: string): WorkItemDto | null => {
    const entry = started.get(key.toLowerCase());
    if (entry === undefined || joined.has(entry.id)) return null;
    joined.add(entry.id);
    return entry;
  };
  const noteTasks = (note: WorkItemDto | null): ReadonlySet<string> => note === null ? new Set() : workTasks(note);

  for (const item of candidates) {
    const jira = item.jira;
    if (jira === undefined || !ended && jira.status.category === 'done') continue;
    const note = join(`jira:${jira.cloudId}:${jira.id}`);
    const named = noteTasks(note);
    const linked = claim(live.filter(({ task }) => task.id === jira.task?.id || task.jiraSource?.cloudId === jira.cloudId && task.jiraSource.issueId === jira.id
      || named.has(task.id)));
    items.push(workItem({
      key: item.key, source: 'jira', label: jira.key, title: item.title, updatedAt: item.updatedAt,
      ended: jira.status.category === 'done' ? jira.status.name : null, ticket: jira, startKey: item.canStartDevelopment === false ? null : item.key,
      target: target('JIRA', { id: jira.id, connectionId: jira.connectionId, cloudId: jira.cloudId }),
    }, linked, note === null ? [] : workPrs(note, rows), rows, activity, decisions, note));
  }

  for (const item of candidates) {
    if (item.type !== 'issue' || item.jira !== undefined || item.kind !== 'assigned' || !ended && item.issueState === 'closed') continue;
    const note = join(`issue:${item.repo}#${item.number}`);
    const named = noteTasks(note);
    const linked = claim(live.filter(({ task, workspace }) => task.issueSource?.number === item.number && workspace.repository.toLowerCase() === item.repo.toLowerCase()
      || named.has(task.id)));
    items.push(workItem({
      key: item.key, source: 'issue', label: `${repoName(item.repo)}#${item.number}`, title: item.title, updatedAt: item.updatedAt,
      ended: item.issueState === 'closed' ? 'Closed' : null, startKey: item.canStartDevelopment === false ? null : item.key,
      target: target('ISSUE', { workspaceId: item.workspaceId, repo: item.repo, number: item.number }),
    }, linked, note === null ? [] : workPrs(note, rows), rows, activity, decisions, note));
  }

  // An issue assigned to the viewer is their work and is already listed; one they only opened waits on others.
  const listedIssues = new Set(items.flatMap(item => item.source === 'issue' ? [`${item.target.repo}#${item.target.number}`.toLowerCase()] : []));
  for (const issue of authored) {
    const key = `${issue.repo}#${issue.number}`;
    if (listedIssues.has(key.toLowerCase())) continue;
    const workspaceId = candidates.find(item => item.type === 'issue' && `${item.repo}#${item.number}`.toLowerCase() === key.toLowerCase())?.workspaceId ?? null;
    const note = join(`issue:${key}`);
    const named = noteTasks(note);
    const linked = claim(live.filter(({ task, workspace }) => task.issueSource?.number === issue.number
      && workspace.repository.toLowerCase() === issue.repo.toLowerCase() || named.has(task.id)));
    items.push(workItem({
      key, source: 'issue', label: `${repoName(issue.repo)}#${issue.number}`, title: issue.title, updatedAt: issue.updatedAt, ended: null, authored: true,
      target: target('ISSUE', { workspaceId, repo: issue.repo, number: issue.number }),
    }, linked, note === null ? [] : workPrs(note, rows), rows, activity, decisions, note));
  }

  for (const entry of local) {
    if (joined.has(entry.id)) continue;
    const taskIds = workTasks(entry);
    const linked = claim(live.filter(({ task }) => taskIds.has(task.id)));
    const named = workPrs(entry, rows);
    items.push(workItem({
      key: `work:${entry.id}`, source: 'local', label: '', title: entry.title, updatedAt: entry.updatedAt,
      ended: entry.state === 'DONE' ? 'Done' : entry.state === 'DROPPED' ? 'Dropped' : null,
      target: target('WORK', { workspaceId: entry.workspaceId, id: entry.id }),
    }, linked, named, rows, activity, decisions));
  }

  const delivered = new Set(items.flatMap(item => item.prs.map(pr => prKey(pr.repo, pr.number))));
  for (const item of candidates) {
    const pr = item.pr;
    if (pr === null || !ended && pr.state !== 'open' || !pullRequestIsMine(pr, viewerLogin) || delivered.has(prKey(item.repo, item.number))) continue;
    const linked = live.filter(({ task, workspace }) => !claimed.has(task.id) && task.pullRequest?.number === item.number
      && workspace.repository.toLowerCase() === item.repo.toLowerCase());
    items.push(workItem({
      key: item.key, source: 'pr', label: `${repoName(item.repo)}#${item.number}`, title: item.title, updatedAt: item.updatedAt,
      ended: prState(pr) === 'merged' ? 'Merged' : prState(pr) === 'closed' ? 'Closed' : null,
      target: target('PULL', { repo: item.repo, number: item.number, id: String(pr.id), workspaceId: item.workspaceId, accountId: item.accountId ?? null }),
    }, claim(linked), [{ repo: item.repo, number: item.number, title: item.title, state: prState(pr), row: pr, workspaceId: item.workspaceId, accountId: item.accountId ?? null }],
    rows, activity, decisions));
  }

  // A task is never work of its own: it shows on the pull request, issue, ticket or work item it delivers. One whose pull request no
  // row holds leads with that pull request; one with no pull request yet shows only in Running and its task list.
  const listed = new Set(items.flatMap(item => item.prs.map(pr => prKey(pr.repo, pr.number))));
  const unlisted = new Map<string, WorkspaceTask[]>();
  for (const entry of live) {
    const pr = entry.task.pullRequest;
    if (claimed.has(entry.task.id) || pr == null || !ended && entry.task.state !== 'OPEN') continue;
    const key = prKey(entry.workspace.repository, pr.number);
    if (!listed.has(key)) unlisted.set(key, [...unlisted.get(key) ?? [], entry]);
  }
  for (const linked of unlisted.values()) {
    const { task, workspace } = linked[0];
    const pr = task.pullRequest;
    const state = pr == null ? 'open' : prState(pr);
    if (pr == null || !ended && (state === 'merged' || state === 'closed')) continue;
    items.push(workItem({
      key: `pull:${prKey(workspace.repository, pr.number)}`, source: 'pr', label: `${repoName(workspace.repository)}#${pr.number}`, title: pr.title,
      updatedAt: task.updatedAt, ended: state === 'merged' ? 'Merged' : state === 'closed' ? 'Closed' : null,
      target: target('PULL', { repo: workspace.repository, number: pr.number, workspaceId: workspace.id }),
    }, claim(linked), [], rows, activity, decisions));
  }

  return items.sort((left, right) => Date.parse(right.updatedAt) - Date.parse(left.updatedAt));
}
