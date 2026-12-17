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
import { Fragment, useEffect, useRef, useState } from 'react';
import { Archive, ChevronDown, ChevronRight, Pin, SquareCheck, Trash2, X } from 'lucide-react';
import { LinkedTaskRows, pinItems, pinOf, runningTaskRoute, useAllRunningTasks } from '../agents/RunningTasks';
import { TaskTypeIcon } from '../agents/TaskListCards';
import { tasksOnPull, type RunningTask } from '../agents/runningTaskModel';
import { useSidebarRowStyle } from '../agents/sidebarRowStyle';
import { noteWorkingAccess } from '../agents/workingAccess';
import { useDeleteTask } from '../agents/DeleteTasksDialog';
import { errorMessage } from '../errorMessage';
import { setPinned } from '../home/pinned';
import type { JiraConnection } from '../jira/contracts';
import { NavRow } from '../NavRow';
import { PullRequestStateIcon, StoredPullRequestIcon } from '../pulls/PullRequestStateIcon';
import type { RecentRowDto } from '../types';
import { hostOf, linkItems, storedPullUrl, type RowMenuItem } from '../WorkRowMenu';
import { workspaceAgentTaskRoute } from '../workspaces/model';
import { clock } from '@shifting/ui/displayText';
import { DAY, DEFAULT_FOCUS_DAYS, focusDays, focusRows, leftLabel, onOpened, openedRows, taskIdOf, type FocusRow } from './focus';
import { isoDay, TYPE_ICON } from './model';
import { recentItemTarget } from './routes';
import { removeFromList, timedKeys, useRemovedRows } from './removedRows';
import { archiveTask, markTaskGone, useTaskFacts } from './taskFacts';

// ponytail: a light poll of local reads; a pushed "recent changed" event would replace it if one appears.
const REFRESH_MS = 60_000;

type Read = { workspaceId: string | null; rows: RecentRowDto[]; moved: Map<string, number>; days: number };

/** The window's work, read day by day back to the window's start, with what others moved since you looked. */
export function useFocusRows(workspaceId: string | null, hide: (row: RecentRowDto) => boolean): { focus: FocusRow[]; retiring: FocusRow[]; now: number } {
  const tasks = useAllRunningTasks().filter(task => workspaceId === null || task.workspaceId === workspaceId);
  // Rows remember whose they are, so another workspace's never show while its own are read.
  const [read, setRead] = useState<Read | null>(null);
  const [, setOpens] = useState(0);
  // An item others moved counts from when the list first saw it, so what you open after that still goes above it.
  const movedSeen = useRef(new Map<string, number>());
  useEffect(() => onOpened(() => setOpens(count => count + 1)), []);
  useEffect(() => {
    let live = true;
    const load = async () => {
      const days = await window.bridge.getAppPreferences().then(preferences => preferences.focusWindowDays, () => DEFAULT_FOCUS_DAYS);
      const to = isoDay(new Date());
      const from = isoDay(new Date(Date.now() - days * DAY));
      const rows: RecentRowDto[] = [];
      let cursor: string | undefined;
      // One day per read, so the window's days bound the reads.
      for (let page = 0; page <= days + 1; page++) {
        const result = await window.bridge.fetchRecent({ from, to, workspace: workspaceId ?? undefined, cursor });
        rows.push(...result.rows);
        if (result.endOfWindow || result.nextCursor === null) break;
        cursor = result.nextCursor;
      }
      const changes = await window.bridge.fetchRecentChanges().catch(() => []);
      const moved = new Set(changes.filter(change => change.moved).map(change => change.itemKey));
      const seen = movedSeen.current;
      for (const key of seen.keys()) if (!moved.has(key)) seen.delete(key);
      for (const key of moved) if (!seen.has(key)) seen.set(key, Date.now());
      if (live) setRead({ workspaceId, rows, days, moved: new Map(seen) });
    };
    // A failed read keeps the last rows; the Recent page reports read failures. Later refreshes wait while the window is hidden.
    const refresh = () => { if (document.visibilityState === 'visible') void load().catch(() => {}); };
    void load().catch(() => {});
    const timer = window.setInterval(refresh, REFRESH_MS);
    window.addEventListener('focus', refresh);
    window.addEventListener('hashchange', refresh);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      live = false;
      window.clearInterval(timer);
      window.removeEventListener('focus', refresh);
      window.removeEventListener('hashchange', refresh);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [workspaceId]);
  const now = Date.now();
  const current = read !== null && read.workspaceId === workspaceId ? read : null;
  const opens = current === null ? [] : openedRows().filter(open => workspaceId === null || open.row.workspaceId === workspaceId);
  // A task's reply counts as activity, so a task that opened a pull request in its last turn is read again.
  const replies = new Map(tasks.flatMap(task => task.endedAt === null ? [] : [[task.id, Date.parse(task.endedAt)] as const]));
  const facts = useTaskFacts([...current?.rows ?? [], ...opens.map(open => open.row)].flatMap(row => {
    const taskId = taskIdOf(row);
    return taskId === undefined || row.workspaceId === null ? []
      : [{ taskId, workspaceId: row.workspaceId, activeAt: Math.max(Date.parse(row.touchedAt), replies.get(taskId) ?? 0) }];
  }));
  const removed = useRemovedRows();
  if (current === null) return { focus: [], retiring: [], now };
  return { ...focusRows({ rows: current.rows, opens, tasks, moved: current.moved, facts, removed, days: current.days, now, hide }), now };
}

/** Pins what a Focus row names, keyed as the rest of the app keys it, so pinning the same thing twice keeps one pin. */
async function pinRow(row: RecentRowDto): Promise<void> {
  const taskId = taskIdOf(row);
  if (taskId !== undefined) {
    if (row.workspaceId !== null) setPinned({ key: `task:${taskId}`, title: row.title, reference: 'Task', target: { kind: 'task', workspaceId: row.workspaceId, taskId } }, true);
    return;
  }
  const connections = row.type === 'JIRA' ? await window.bridge.listJiraConnections().catch((): JiraConnection[] => []) : [];
  const target = recentItemTarget(row, connections);
  if (target === null || typeof target === 'string') return;
  if (target.kind === 'jira') setPinned({ key: `jira:${target.cloudId}:${target.issueId}`, title: row.title, target }, true);
  else if (target.kind === 'pull' || target.kind === 'issue') setPinned({ key: `${target.repo}#${target.number}`, title: row.title, reference: `#${target.number}`, target }, true);
}

/**
 * A Focus or Retiring row's menu: pin it, reach it on its host, or take it off the list until something new happens on it.
 * A task archives or deletes instead. Pinned rows show above, never here.
 */
function focusMenu({ row, taskId: madeBy, linkedTasks }: FocusRow, onArchive: (taskId: string, workspaceId: string) => void,
  onDelete: (taskId: string, workspaceId: string) => void): RowMenuItem[] {
  const pin: RowMenuItem = { label: 'Pin', icon: <Pin aria-hidden="true" />, run: () => { void pinRow(row); } };
  const taskId = taskIdOf(row);
  const workspaceId = linkedTasks?.[0]?.workspaceId ?? row.workspaceId;
  if (taskId !== undefined) {
    return workspaceId === null ? [pin] : [pin, 'separator',
      { label: 'Archive', icon: <Archive aria-hidden="true" />, run: () => onArchive(taskId, workspaceId) },
      { label: 'Delete task…', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => onDelete(taskId, workspaceId) }];
  }
  const url = row.htmlUrl;
  // A pull request a task opened may have no address in Recent yet; its stored row has one.
  const links = url !== null ? linkItems(row.type === 'JIRA' ? 'Jira' : hostOf(url), () => Promise.resolve(url))
    : row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? linkItems('GitHub', storedPullUrl(row.repo, row.number, row.workspaceId ?? undefined)) : [];
  const remove: RowMenuItem = { label: 'Remove from list', icon: <X aria-hidden="true" />, run: () => removeFromList(row.itemKey) };
  const task: RowMenuItem[] = madeBy === undefined || workspaceId === null ? []
    : [{ label: 'Open its task', icon: <SquareCheck aria-hidden="true" />, run: () => {
      noteWorkingAccess({ id: madeBy });
      window.location.hash = workspaceAgentTaskRoute(workspaceId, madeBy);
    } }];
  return [...row.type === 'COMMIT' ? [] : [pin], ...links, ...task, 'separator', remove];
}

// The longest Focus window: a fold older than that has no rows left to hide.
const folds = timedKeys('shifting:focus-folded-days', 7 * DAY);

/** Which days of Focus are folded, kept across restarts until the day is older than any window. */
function useFoldedDays(): [ReadonlyMap<string, number>, (day: string, at: number, fold: boolean) => void] {
  return [folds.useValue(), (day, at, fold) => folds.set(day, fold ? at : null)];
}

/** An earlier day's start in Focus: a short line, with the day's name under the pointer, with keyboard focus, or while folded. */
function DayLine({ label, count, folded, onToggle }: { label: string; count: number; folded: boolean; onToggle: () => void }) {
  return <button type="button" className={`focus-day${folded ? ' is-folded' : ''}`} aria-expanded={!folded}
    aria-label={folded ? `${label}, ${count} hidden` : label} onClick={onToggle}>
    <span className="focus-day__line" />
    <span className="focus-day__label">
      {label}{folded && <span className="focus-day__count"> · {count}</span>}
      {folded ? <ChevronRight size={12} aria-hidden="true" /> : <ChevronDown size={12} aria-hidden="true" />}
    </span>
  </button>;
}

/** Focus, its earlier days each under a short line that folds, or Retiring, each row saying how long it has left. */
export function FocusSection({ label, items, now, tasks = [], filtering = false, onOpenRow }: {
  label: 'Focus' | 'Retiring';
  items: FocusRow[];
  now: number;
  tasks?: RunningTask[];
  /** While the filter has text every day shows, so a match is never folded away. */
  filtering?: boolean;
  onOpenRow: (row: RecentRowDto) => void;
}) {
  const [expanded, setExpanded] = useState(true);
  const style = useSidebarRowStyle();
  const [folds, setFold] = useFoldedDays();
  const [error, setError] = useState<string | null>(null);
  const deletion = useDeleteTask(markTaskGone);
  const archive = (taskId: string, workspaceId: string) => {
    setError(null);
    archiveTask(taskId, workspaceId).catch((failure: unknown) => setError(errorMessage(failure)));
  };
  const retiring = label === 'Retiring';
  if (items.length === 0) return null;
  const id = `work-${label.toLowerCase()}`;
  const focusRow = (item: FocusRow) => {
    const { row, moved, activeAt, leavesAt, linkedTasks = [] } = item;
    const Icon = TYPE_ICON[row.type];
    const taskId = taskIdOf(row);
    const task = taskId === undefined ? undefined : tasks.find(each => each.id === taskId);
    const meta = retiring ? leftLabel(leavesAt - now) : clock(activeAt);
    // Reviews and backports can finish before a PR exists. They still open their own conversation.
    if (task && (task.kind === 'REVIEW' || task.kind === 'CHERRY_PICK')) {
      return <NavRow key={row.itemKey} label={task.title} active={false} meta={meta}
        detail={style === 'compact' ? undefined : [task.repository, style === 'detailed' && task.model].filter(Boolean).join(' · ')}
        icon={<TaskTypeIcon type={task.kind === 'REVIEW' ? 'review' : 'cherry'} size={16} />}
        menu={[...pinItems(pinOf(task), false), { label: 'Remove from list', icon: <X aria-hidden="true" />, run: () => removeFromList(row.itemKey) }]}
        onClick={() => { noteWorkingAccess(task); window.location.hash = runningTaskRoute(task); }} />;
    }
    const pull = row.type === 'PULL_REQUEST' && row.repo !== null && row.number !== null ? { repo: row.repo, number: row.number } : null;
    const linked = pull === null ? [] : tasksOnPull(tasks, pull.repo, pull.number, row.workspaceId);
    const extra = linkedTasks.filter(link => !linked.some(task => task.id === link.id));
    const detail = [row.number === null ? null : `#${row.number}`, row.repo, style === 'detailed' ? row.subtitle ?? row.reasonLabel : null].filter(Boolean).join(' · ');
    const title = linked.find(task => task.pullRequestTitle)?.pullRequestTitle ?? row.title;
    const header = <NavRow key={row.itemKey} label={title} active={false} title={moved ? `${title}: moved since you looked` : `${row.reasonLabel}: ${title}`}
      detail={style === 'compact' ? undefined : detail || row.reasonLabel}
      meta={meta}
      icon={pull && row.pullRequest === null ? <StoredPullRequestIcon {...pull} workspaceId={row.workspaceId ?? undefined} size={16} />
        : pull ? <PullRequestStateIcon pullRequest={row.pullRequest} size={16} /> : <Icon size={16} aria-hidden="true" />}
      menu={focusMenu(item, archive, deletion.request)} onClick={() => {
        const id = linked[0]?.id ?? linkedTasks[0]?.id ?? taskId;
        if (id) noteWorkingAccess({ id });
        onOpenRow(row);
      }} />;
    if (style !== 'detailed' || linked.length + extra.length === 0) return header;
    return <div className="work-pull" key={row.itemKey}>
      {header}
      <LinkedTaskRows tasks={linked} />
      {extra.map(task => <div className="task-row is-linked" key={task.id}>
        <NavRow label={task.title} active={false} icon={<SquareCheck size={14} aria-hidden="true" />}
          onClick={() => { noteWorkingAccess(task); window.location.hash = workspaceAgentTaskRoute(task.workspaceId, task.id); }} />
      </div>)}
    </div>;
  };
  return (
    <section className={`app-sidebar__focus${retiring ? ' is-retiring' : ''}`} aria-label={label}>
      <button type="button" className="app-sidebar__pinned-heading" aria-label={`${label} items`} aria-expanded={expanded}
        aria-controls={id} onClick={() => setExpanded(value => !value)}>
        <span className="app-sidebar__label">{label}</span>
        {expanded ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
      </button>
      {expanded && <nav id={id} className="app-sidebar__nav" aria-label={`${label} navigation`}>
        {retiring ? items.map(item => focusRow(item)) : focusDays(items, now).map(day => {
          const folded = !day.today && !filtering && folds.has(day.key);
          return <Fragment key={day.key}>
            {!day.today && <DayLine label={day.label} count={day.items.length} folded={folded}
              onToggle={() => setFold(day.key, day.items[0].activeAt, !folded)} />}
            {!folded && day.items.map(item => focusRow(item))}
          </Fragment>;
        })}
      </nav>}
      {(error ?? deletion.error) !== null && <span role="alert" className="task-row__error">{error ?? deletion.error}</span>}
      {deletion.dialog}
    </section>
  );
}
