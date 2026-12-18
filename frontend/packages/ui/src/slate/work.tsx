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

// Slate's work navigation: work items with their status and repo marks, the nav that groups them, and where work comes from.
// Ported from the design system's bundle with the same class names and markup.
import { useEffect, useId, useRef, useState, type CSSProperties, type FocusEventHandler, type KeyboardEventHandler, type MouseEvent, type ReactNode } from 'react';
import { cn } from 'cn';
import { DropdownMenu } from 'radix-ui';
import { ArrowRight, ArrowUpRight, ChevronDown, ChevronRight, Circle, CircleDot, CodeXml, Ellipsis, Eye, GitCommitHorizontal, GitMerge, GitPullRequest, GitPullRequestClosed,
  GitPullRequestDraft, Hash, Link as LinkIcon, ListChecks, ListFilter, Loader, Reply, Search, SlidersHorizontal, Sparkle, SquareKanban, Ticket, User, Wrench, X, type LucideIcon } from 'lucide-react';
import { Button } from './button';
import './activity.css';
import './work.css';

/** Amber = needs your decision, blue = done and not looked at yet, red = failed and not looked at yet, spinner = running. */
export type WorkStatusValue = 'needs-you' | 'unseen' | 'failed' | 'running';
type PullState = 'open' | 'draft' | 'merged' | 'closed';
type Repo = string | { name: string; avatar?: string };

export interface WorkInput { kind: 'issue' | 'jira' | 'slack' | 'assistant' | 'workitem' | 'pr'; label: string; title?: string; href?: string }

/**
 * A task. Its `subtasks` are tasks it started, with the same shape: their own status, pull requests and input. They start folded unless one needs
 * you or failed, or `open` is set; with `onOpenChange` too, `open` holds the fold and each toggle reports the new one.
 */
export interface WorkTask {
  id?: string; kind: 'code' | 'review' | 'fix' | 'reply' | 'investigate' | 'task'; title: ReactNode; status?: WorkStatusValue | null; selected?: boolean; href?: string;
  alsoIn?: string[]; prs?: { number: number; state?: PullState; repo?: Repo; href?: string }[]; input?: WorkInput; open?: boolean; onOpenChange?: (open: boolean) => void;
  subtasks?: WorkTask[];
}

/**
 * A pull request (or a task with no pull request yet) and the tasks that hang from it. A task lives under one home PR; other PRs show it in `refs`.
 * An issue, a Jira issue or a commit can stand in a list too, as an item with nothing under it. `open` and `onOpenChange` work as on a task.
 */
export interface WorkItemData {
  id: string; kind: 'pr' | 'task' | 'issue' | 'jira' | 'commit'; open?: boolean; onOpenChange?: (open: boolean) => void; state?: PullState; title: string; repo?: Repo;
  number?: number; author?: string; input?: WorkInput; status?: WorkStatusValue | null; selected?: boolean; href?: string; section?: string; tasks?: WorkTask[]; subtasks?: WorkTask[];
  refs?: { title: string; home: string; href?: string; /** Opens the task's home inside the app, in place of following `href`. */ onOpen?: () => void }[];
}

export interface WorkLineageNode {
  kind: 'issue' | 'jira' | 'slack' | 'assistant' | 'workitem' | 'pr' | 'task' | 'person'; label?: string; title?: string; href?: string;
  /** Opens it inside the app, in place of following `href`. */ onOpen?: () => void;
  state?: PullState; current?: boolean; initials?: string; preview?: { status?: string; title?: string; body?: string; meta?: string; opens?: string };
}

const RANK: Record<WorkStatusValue, number> = { 'needs-you': 4, failed: 3, unseen: 2, running: 1 };
const STATUS_LABEL: Record<WorkStatusValue, string> = { 'needs-you': 'Needs your decision', failed: 'Failed, not looked at yet', unseen: 'Done, not looked at yet', running: 'Running' };
type Status = WorkStatusValue | null | undefined;
const rankOf = (status: Status) => status ? RANK[status] : 0;
function topStatus(list: Status[]) {
  let best: WorkStatusValue | null = null;
  for (const status of list) if (status && rankOf(status) > rankOf(best)) best = status;
  return best;
}
function collect(list: WorkTask[] | undefined, into: Status[]) {
  for (const task of list ?? []) { into.push(task.status); collect(task.subtasks, into); }
  return into;
}
const attentionOf = (item: WorkItemData) => topStatus(collect(item.subtasks, collect(item.tasks, [item.status])));

export function WorkStatus({ status, label, className }: { status?: WorkStatusValue | null; label?: string; className?: string }) {
  if (!status) return <span className={cn('slate-wstatus', className)} aria-hidden="true" />;
  const text = label ?? STATUS_LABEL[status];
  return <span className={cn('slate-wstatus', className)} data-status={status} role="img" aria-label={text} title={text}>
    {status === 'running' ? <Loader className="slate-spin" /> : <i />}
  </span>;
}

const TINTS = ['teal', 'green', 'purple', 'pink', 'gray'];
function hash(text: string) {
  let value = 0;
  for (let index = 0; index < text.length; index++) value = (value * 31 + text.charCodeAt(index)) | 0;
  return Math.abs(value);
}
const repoName = (repo: Repo | undefined) => repo === undefined ? '' : typeof repo === 'string' ? repo : repo.name;
const shortName = (name: string) => name.split('/').pop() ?? '';

/** The repo's avatar, or a tinted initial until one is set. */
export function RepoMark({ repo, name, src, size = 14, decorative = false, className }:
  { repo?: Repo; name?: string; src?: string; size?: number; decorative?: boolean; className?: string }) {
  const full = repoName(repo) || name || '';
  const image = src ?? (typeof repo === 'object' ? repo.avatar : undefined);
  if (image) return <img src={image} alt={decorative ? '' : full} width={size} height={size} className={cn('slate-repomark', className)} style={{ width: size, height: size }}
    aria-hidden={decorative || undefined} />;
  const a11y = decorative ? { 'aria-hidden': true } : { role: 'img', 'aria-label': full };
  return <span className={cn('slate-repomark', className)} data-tint={TINTS[hash(full) % TINTS.length]} style={{ width: size, height: size, fontSize: Math.round(size * 0.62) }}
    title={full} {...a11y}>{shortName(full).charAt(0).toUpperCase()}</span>;
}

const PR: Record<PullState, [LucideIcon, string]> = {
  open: [GitPullRequest, 'success'], draft: [GitPullRequestDraft, 'muted'], merged: [GitMerge, 'merged'], closed: [GitPullRequestClosed, 'destructive'],
};
const TASK: Record<WorkTask['kind'], LucideIcon> = { code: CodeXml, review: Eye, fix: Wrench, reply: Reply, investigate: Search, task: ListChecks };
const OTHER: Record<Exclude<WorkItemData['kind'], 'pr'>, [LucideIcon, string]> = {
  task: [ListChecks, 'Task'], issue: [CircleDot, 'Issue'], jira: [Ticket, 'Jira issue'], commit: [GitCommitHorizontal, 'Commit'],
};
const INPUT: Partial<Record<WorkLineageNode['kind'], LucideIcon>> = {
  issue: CircleDot, jira: Ticket, slack: Hash, assistant: Sparkle, workitem: SquareKanban, pr: GitPullRequest, person: User,
};

type RowLinkProps = { href?: string; onSelect?: () => void; className: string; title?: string; current?: boolean; children: ReactNode; 'aria-describedby'?: string;
  'data-current'?: string; onFocus?: FocusEventHandler<HTMLElement>; onBlur?: FocusEventHandler<HTMLElement>; onKeyDown?: KeyboardEventHandler<HTMLElement> };

// A row follows `href` when it has one; otherwise it is a button for `onSelect`, so the app can navigate without anchors.
function RowLink({ href, onSelect, current = false, ...props }: RowLinkProps) {
  const shared = { ...props, 'aria-current': current ? 'page' as const : undefined };
  return href === undefined ? <button type="button" {...shared} onClick={onSelect} />
    : <a href={href} {...shared} onClick={onSelect === undefined ? undefined : event => { event.preventDefault(); onSelect(); }} />;
}

function SubtaskRow({ task, onSelect }: { task: WorkTask; onSelect?: (task: WorkTask) => void }) {
  const prs = task.prs ?? [];
  const deeper = collect(task.subtasks, []).length;
  const meta: ReactNode[] = [];
  if (prs.length > 0) {
    const [Icon, tone] = PR[prs[0].state ?? 'open'];
    meta.push(<span key="p" className="slate-wsub-pr"><span className="slate-witem-icon" data-tone={tone}><Icon /></span>#{prs[0].number}</span>);
    if (prs[0].repo) meta.push(<span key="r" className="slate-witem-repo"><RepoMark repo={prs[0].repo} size={12} decorative />{shortName(repoName(prs[0].repo))}</span>);
    if (prs.length > 1) meta.push(<span key="m">+{prs.length - 1}{prs.length === 2 ? ' PR' : ' PRs'}</span>);
  }
  if (task.input) { const Icon = INPUT[task.input.kind] ?? LinkIcon; meta.push(<span key="i" className="slate-witem-input"><Icon />{task.input.label}</span>); }
  if (deeper > 0) meta.push(<span key="d">{deeper}{deeper === 1 ? ' more sub-task' : ' more sub-tasks'}</span>);
  const Icon = TASK[task.kind] ?? ListChecks;
  return <li data-id={task.id}><RowLink href={task.href} onSelect={onSelect && (() => onSelect(task))} className="slate-wsub-row" current={task.selected}>
    <span className="slate-wtask-icon" aria-hidden="true"><Icon /></span>
    <span className="slate-wsub-body"><span className={cn('slate-wsub-text', task.status === 'running' && 'slate-shimmer')}>{task.title}</span>
      {meta.length > 0 && <span className="slate-wsub-meta">{meta}</span>}</span>
    <WorkStatus status={task.status} />
  </RowLink></li>;
}

function Subtasks({ items, open: chosen = false, onOpenChange, onSelect }: {
  items: WorkTask[]; open?: boolean; onOpenChange?: (open: boolean) => void; onSelect?: (task: WorkTask) => void }) {
  const [own, setOwn] = useState(chosen || items.some(task => task.status === 'needs-you' || task.status === 'failed'));
  const open = onOpenChange === undefined ? own : chosen;
  const id = useId();
  return <div className="slate-wsub">
    <button type="button" className="slate-wsub-toggle" aria-expanded={open} aria-controls={id} onClick={() => { setOwn(!open); onOpenChange?.(!open); }}>
      <ChevronRight className="slate-wsub-chev" /><span className="slate-wsub-count">{items.length}{items.length === 1 ? ' sub-task' : ' sub-tasks'}</span>
      {open ? <span className="slate-wstatus" aria-hidden="true" /> : <WorkStatus status={topStatus(collect(items, []))} />}
    </button>
    {open && <ul id={id} className="slate-wsub-list" aria-label="Sub-tasks">{items.map((task, index) => <SubtaskRow key={task.id ?? index} task={task} onSelect={onSelect} />)}</ul>}
  </div>;
}

function TaskRow({ task, onSelect }: { task: WorkTask; onSelect?: (task: WorkTask) => void }) {
  const Icon = TASK[task.kind] ?? ListChecks;
  const also = task.alsoIn ?? [];
  return <li className="slate-wtask" data-id={task.id} data-selected={task.selected ? '' : undefined}>
    <RowLink href={task.href} onSelect={onSelect && (() => onSelect(task))} className="slate-wtask-row" current={task.selected}>
      <span className="slate-wtask-icon" aria-hidden="true"><Icon /></span>
      <span className="slate-wtask-text"><span className={task.status === 'running' ? 'slate-shimmer' : undefined}>{task.title}</span>
        {also.length > 0 && <span className="slate-wtask-also" title={`Also linked to ${also.join(', ')}`}>also {also.join(', ')}</span>}</span>
      <WorkStatus status={task.status} />
    </RowLink>
    {task.subtasks !== undefined && task.subtasks.length > 0 && <Subtasks items={task.subtasks} open={task.open} onOpenChange={task.onOpenChange} onSelect={onSelect} />}
  </li>;
}

/** One pull request or task in the work nav, with its tasks, sub-tasks and work linked from elsewhere hanging below. */
export function WorkItem({ item, density = 'detailed', showRepo = true, actions = true, onSelect, onSelectTask, onMore }: {
  item: WorkItemData; density?: 'detailed' | 'compact'; showRepo?: boolean; actions?: boolean; onSelect?: (item: WorkItemData) => void;
  onSelectTask?: (task: WorkTask) => void; /** The … button; the app opens its own menu. */ onMore?: (event: MouseEvent<HTMLButtonElement>) => void }) {
  const compact = density === 'compact';
  const [Icon, tone]: [LucideIcon, string] = item.kind === 'pr' ? PR[item.state ?? 'open'] : [OTHER[item.kind][0], 'muted'];
  const meta: ReactNode[] = [];
  if (showRepo && item.repo) meta.push(<span key="r" className="slate-witem-repo"><RepoMark repo={item.repo} decorative />{shortName(repoName(item.repo))}</span>);
  if (item.number !== undefined) meta.push(<span key="n">#{item.number}</span>);
  if (item.author) meta.push(<span key="a">{item.author}</span>);
  if (item.input) {
    const InputIcon = INPUT[item.input.kind] ?? LinkIcon;
    meta.push(<span key="i" className="slate-witem-input" title={`Started from ${item.input.title || item.input.label}`}><InputIcon />{item.input.label}</span>);
  }
  const linked = compact ? [] : [
    ...(item.tasks ?? []).map((task, index) => <TaskRow key={`t${task.id ?? index}`} task={task} onSelect={onSelectTask} />),
    ...(item.refs ?? []).map((link, index) => <li key={`r${index}`} className="slate-wref">
      <RowLink href={link.href} onSelect={link.onOpen} className="slate-wtask-row" title={`Lives under ${link.home}`}>
        <span className="slate-wtask-icon" aria-hidden="true"><LinkIcon /></span>
        <span className="slate-wtask-text"><span>{link.title}</span><span className="slate-wtask-also">in {link.home}</span></span>
        <span className="slate-wstatus" aria-hidden="true" />
      </RowLink>
    </li>),
  ];
  return <li className="slate-witem" data-id={item.id} data-density={compact ? 'compact' : 'detailed'} data-selected={item.selected ? '' : undefined}>
    <RowLink href={item.href} onSelect={onSelect && (() => onSelect(item))} className="slate-witem-main" current={item.selected}>
      <span className="slate-witem-icon" data-tone={tone} role="img" aria-label={item.kind === 'pr' ? `${item.state ?? 'open'} pull request` : OTHER[item.kind][1]}><Icon /></span>
      <span className="slate-witem-body">
        <span className="slate-witem-title">{compact && showRepo && item.repo && <RepoMark repo={item.repo} decorative className="slate-witem-inline-repo" />}
          <span className={cn('slate-witem-text', item.kind === 'task' && item.status === 'running' && 'slate-shimmer')}>{item.title}</span></span>
        {!compact && <span className="slate-witem-meta">{meta}</span>}
      </span>
      <WorkStatus status={compact ? attentionOf(item) : item.status} />
    </RowLink>
    {actions && <button type="button" className="slate-witem-more" aria-label={`More actions for ${item.title}`} onClick={onMore}><Ellipsis /></button>}
    {!compact && item.kind === 'task' && item.subtasks !== undefined && item.subtasks.length > 0
      && <div className="slate-witem-children slate-witem-sub"><Subtasks items={item.subtasks} open={item.open} onOpenChange={item.onOpenChange} onSelect={onSelectTask} /></div>}
    {linked.length > 0 && <ul className="slate-witem-children" aria-label="Linked work">{linked}</ul>}
  </li>;
}

type Mode = 'sections' | 'repo' | 'attention';
type Density = 'detailed' | 'compact';
const MODES: [Mode, string][] = [['sections', 'Sections'], ['repo', 'Repository'], ['attention', 'Attention']];
const ATTENTION = [['needs-you', 'Needs you'], ['look', 'To look at'], ['running', 'Running'], ['rest', 'Everything else']];
const bucket = (status: Status) => status === 'needs-you' ? 'needs-you' : status === 'unseen' || status === 'failed' ? 'look' : status === 'running' ? 'running' : 'rest';
function matches(item: WorkItemData, query: string) {
  if (!query) return true;
  const hay = [item.title, item.number !== undefined ? `#${item.number}` : '', repoName(item.repo), item.author, item.input?.label,
    ...(item.tasks ?? []).map(task => task.title)].join(' ').toLowerCase();
  return hay.includes(query.toLowerCase());
}
type Group = { id: string; title: string; repo?: Repo; items: WorkItemData[] };

function MenuRadio({ value, children }: { value: string; children: ReactNode }) {
  return <DropdownMenu.RadioItem value={value} className="slate-menu-item">
    <span className="slate-menu-check"><DropdownMenu.ItemIndicator><Circle /></DropdownMenu.ItemIndicator></span>{children}
  </DropdownMenu.RadioItem>;
}

/** The left nav's work: a quiet header with filter and view tucked into icons, then groups by the chosen mode. `/` opens the filter. */
export function WorkNav({ items, sections = [], mode: chosenMode, defaultMode = 'sections', onModeChange, density: chosenDensity, defaultDensity = 'detailed', onDensityChange,
  filter, onFilterChange, onSelect, onSelectTask, onMore, title, globalShortcut = true, 'aria-label': label, className, style }: {
    items: WorkItemData[]; sections?: { id: string; title: string }[]; mode?: Mode; defaultMode?: Mode; onModeChange?: (mode: Mode) => void;
    density?: Density; defaultDensity?: Density; onDensityChange?: (density: Density) => void;
    /** Controls the filter's text; the nav then shows `items` as given, so the app filters them its own way. */ filter?: string; onFilterChange?: (filter: string) => void;
    onSelect?: (item: WorkItemData) => void; onSelectTask?: (task: WorkTask) => void;
    /** Shows each item's … button; the app opens its own menu. */ onMore?: (item: WorkItemData, event: MouseEvent<HTMLButtonElement>) => void;
    title?: ReactNode; /** False keeps `/` to when focus is inside the nav. */ globalShortcut?: boolean; 'aria-label'?: string; className?: string; style?: CSSProperties }) {
  const [ownMode, setOwnMode] = useState(defaultMode);
  const mode = chosenMode ?? ownMode;
  const setMode = (next: Mode) => { setOwnMode(next); onModeChange?.(next); };
  const [ownDensity, setOwnDensity] = useState(defaultDensity);
  const density = chosenDensity ?? ownDensity;
  const setDensity = (next: Density) => { setOwnDensity(next); onDensityChange?.(next); };
  const [filtering, setFiltering] = useState(false);
  const [ownQuery, setOwnQuery] = useState('');
  const query = filter ?? ownQuery;
  const setQuery = (next: string) => { setOwnQuery(next); onFilterChange?.(next); };
  const [closed, setClosed] = useState<Record<string, boolean>>({});
  const input = useRef<HTMLInputElement>(null);
  const root = useRef<HTMLElement>(null);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key !== '/' || event.metaKey || event.ctrlKey || event.altKey) return;
      const target = event.target;
      if (target instanceof HTMLElement && (target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName))) return;
      if (!globalShortcut && root.current !== null && !root.current.contains(document.activeElement)) return;
      event.preventDefault();
      setFiltering(true);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [globalShortcut]);
  useEffect(() => { if (filtering) input.current?.focus(); }, [filtering]);

  const shown = filter === undefined ? items.filter(item => matches(item, query)) : items;
  let groups: Group[];
  if (mode === 'repo') {
    const byRepo = new Map<string, Group>();
    for (const item of shown) {
      const name = repoName(item.repo) || 'No repository';
      const group = byRepo.get(name) ?? { id: `repo:${name}`, title: name, repo: item.repo, items: [] };
      byRepo.set(name, group);
      group.items.push(item);
    }
    groups = [...byRepo.values()];
    for (const group of groups) group.items.sort((a, b) => rankOf(attentionOf(b)) - rankOf(attentionOf(a)));
    groups.sort((a, b) => rankOf(topStatus(b.items.map(attentionOf))) - rankOf(topStatus(a.items.map(attentionOf))) || a.title.localeCompare(b.title));
  } else if (mode === 'attention') {
    groups = ATTENTION.map(([key, name]) => ({ id: `att:${key}`, title: name, items: shown.filter(item => bucket(attentionOf(item)) === key) }));
  } else {
    groups = sections.map(section => ({ id: `sec:${section.id}`, title: section.title, items: shown.filter(item => item.section === section.id) }));
  }
  groups = groups.filter(group => group.items.length > 0);

  const close = () => { setQuery(''); setFiltering(false); };
  const view = <DropdownMenu.Root>
    <DropdownMenu.Trigger asChild><Button variant="ghost" size="icon-sm" aria-label="View options"><SlidersHorizontal /></Button></DropdownMenu.Trigger>
    <DropdownMenu.Portal>
      <DropdownMenu.Content align="end" sideOffset={4} className="slate-menu">
        <DropdownMenu.Label className="slate-menu-label">Group by</DropdownMenu.Label>
        <DropdownMenu.RadioGroup value={mode} onValueChange={value => { const next = MODES.find(([key]) => key === value); if (next !== undefined) setMode(next[0]); }}>
          {MODES.map(([key, name]) => <MenuRadio key={key} value={key}>{name}</MenuRadio>)}
        </DropdownMenu.RadioGroup>
        <DropdownMenu.Separator className="slate-menu-sep" />
        <DropdownMenu.Label className="slate-menu-label">Density</DropdownMenu.Label>
        <DropdownMenu.RadioGroup value={density} onValueChange={value => setDensity(value === 'compact' ? 'compact' : 'detailed')}>
          <MenuRadio value="detailed">Detailed</MenuRadio><MenuRadio value="compact">Compact</MenuRadio>
        </DropdownMenu.RadioGroup>
      </DropdownMenu.Content>
    </DropdownMenu.Portal>
  </DropdownMenu.Root>;
  const head = filtering
    ? <div className="slate-wnav-head" data-filtering="">
      <label className="slate-wnav-filter"><ListFilter />
        <input ref={input} value={query} placeholder="Filter work" aria-label="Filter work" onChange={event => setQuery(event.target.value)}
          onKeyDown={event => { if (event.key === 'Escape') { event.preventDefault(); close(); } }} /></label>
      <Button variant="ghost" size="icon-sm" aria-label="Close filter" onClick={close}><X /></Button>
    </div>
    : <div className="slate-wnav-head">
      <span className="slate-wnav-title">{title ?? 'Work'}</span>
      {query !== '' && <span className="slate-wnav-q">“{query}”</span>}
      <span className="slate-wnav-tools">
        <Button variant="ghost" size="icon-sm" aria-label="Filter work (/)" title="Filter (/)" onClick={() => setFiltering(true)}><ListFilter /></Button>
        {view}
      </span>
    </div>;
  return <nav ref={root} aria-label={label ?? 'Work'} data-slot="work-nav" data-mode={mode} data-density={density} className={cn('slate-wnav', className)} style={style}>
    {head}
    <div className="slate-wnav-body">
      {groups.length > 0 ? groups.map(group => {
        const isClosed = closed[group.id] === true;
        return <section key={group.id} className="slate-wnav-group" aria-label={group.title}>
          <button type="button" className="slate-wnav-ghead" aria-expanded={!isClosed} onClick={() => setClosed({ ...closed, [group.id]: !isClosed })}>
            {mode === 'repo' && <RepoMark repo={group.repo} size={16} decorative />}<span className="slate-wnav-gtitle">{group.title}</span>
            <span className="slate-wnav-gcount">{group.items.length}</span><ChevronDown className="slate-wnav-gchev" />
          </button>
          {!isClosed && <ul className="slate-wnav-list">{group.items.map(item => <WorkItem key={item.id} item={item} density={density} showRepo={mode !== 'repo'}
            onSelect={onSelect} onSelectTask={onSelectTask} actions={onMore !== undefined} onMore={onMore && (event => onMore(item, event))} />)}</ul>}
        </section>;
      }) : <p className="slate-wnav-empty">{query !== '' ? `Nothing matches “${query}”.` : 'No work yet.'}</p>}
    </div>
  </nav>;
}

const KIND_NAME: Record<WorkLineageNode['kind'], string> = {
  issue: 'Issue', jira: 'Jira', slack: 'Slack', assistant: 'Home', workitem: 'Work item', pr: 'Pull request', task: 'Task', person: 'Person',
};
// One lineage card open at a time, across every lineage on the page.
const openCard: { close: { current: () => void } | null } = { close: null };

function LineageChip({ node, hereLabel }: { node: WorkLineageNode; hereLabel?: string }) {
  const current = node.current === true;
  const [open, setOpen] = useState(false);
  const [side, setSide] = useState<'start' | 'end'>('start');
  const timer = useRef(0);
  const wrap = useRef<HTMLSpanElement>(null);
  const closeMe = useRef(() => { clearTimeout(timer.current); setOpen(false); });
  const id = useId();
  useEffect(() => () => clearTimeout(timer.current), []);
  const [Icon, tone]: [LucideIcon, string?] = node.kind === 'pr' ? PR[node.state ?? 'open'] : [node.kind === 'task' ? ListChecks : INPUT[node.kind] ?? LinkIcon];
  const lead = node.kind === 'person' ? <span className="slate-lin-avatar">{node.initials || (node.label || '?').slice(0, 2)}</span>
    : <span className="slate-lin-icon" data-tone={tone}><Icon /></span>;
  const preview = node.preview;
  const show = () => {
    clearTimeout(timer.current);
    timer.current = window.setTimeout(() => {
      // Open toward the left when a 300px card would run past the window's right edge.
      if (wrap.current !== null) setSide(wrap.current.getBoundingClientRect().left + 300 > window.innerWidth - 8 ? 'end' : 'start');
      if (openCard.close !== null && openCard.close !== closeMe) openCard.close.current();
      openCard.close = closeMe;
      setOpen(true);
    }, 250);
  };
  const hide = () => { clearTimeout(timer.current); timer.current = window.setTimeout(() => setOpen(false), 120); };
  const chip = <RowLink href={node.href} onSelect={node.onOpen} className="slate-lin-chip" current={current} data-current={current ? '' : undefined}
    aria-describedby={preview !== undefined && open ? id : undefined} onFocus={preview === undefined ? undefined : show} onBlur={preview === undefined ? undefined : hide}
    onKeyDown={event => { if (event.key === 'Escape') setOpen(false); }}>
    {lead}
    {node.label && <span className={node.title ? 'slate-lin-key' : 'slate-lin-name'}>{node.label}</span>}
    {node.title && <span className="slate-lin-title">{node.title}</span>}
    {current && <span className="slate-lin-here">{hereLabel ?? 'this page'}</span>}
  </RowLink>;
  if (preview === undefined) return chip;
  return <span ref={wrap} className="slate-lin-wrap" onMouseEnter={show} onMouseLeave={hide}>{chip}
    {open && <div id={id} role="tooltip" className="slate-lin-card" data-side={side}>
      <div className="slate-lin-card-head">{lead}<span>{node.title ? node.label : KIND_NAME[node.kind]}</span>
        {preview.status && <span className="slate-lin-card-status">{preview.status}</span>}</div>
      <p className="slate-lin-card-title">{preview.title || node.title || node.label}</p>
      {preview.body && <p className="slate-lin-card-body">{preview.body}</p>}
      {preview.meta && <p className="slate-lin-card-meta">{preview.meta}</p>}
      <p className="slate-lin-card-foot">{current ? 'You’re on this page' : preview.opens || 'Click to open'}{!current && <ArrowUpRight />}</p>
    </div>}
  </span>;
}

/** Where work came from and what it produced: input → work → output, or one line of chips when `variant` is inline. */
export function WorkLineage({ inputs = [], work, outputs = [], variant = 'full', hereLabel, inputLabel, workLabel, outputLabel, 'aria-label': label, className, style }: {
  inputs?: WorkLineageNode[]; work?: WorkLineageNode; outputs?: WorkLineageNode[]; variant?: 'full' | 'inline'; hereLabel?: string; inputLabel?: string; workLabel?: string;
  outputLabel?: string; 'aria-label'?: string; className?: string; style?: CSSProperties }) {
  // A div, not the bundle's <p>: a chip's preview card holds paragraphs of its own.
  if (variant === 'inline') return <div data-slot="work-lineage" data-variant="inline" className={cn('slate-lineage-inline', className)} style={style}>
    {inputs.length > 0 && <span className="slate-lin-label">From</span>}
    {inputs.map((node, index) => <LineageChip key={`i${index}`} node={node} hereLabel={hereLabel} />)}
    {outputs.length > 0 && <span className="slate-lin-label">{inputs.length > 0 ? '· Output' : 'Output'}</span>}
    {outputs.map((node, index) => <LineageChip key={`o${index}`} node={node} hereLabel={hereLabel} />)}
  </div>;
  const cell = (name: string, nodes: WorkLineageNode[], empty: string) => <div className="slate-lin-cell"><span className="slate-lin-label">{name}</span>
    {nodes.length > 0 ? <div className="slate-lin-chips">{nodes.map((node, index) => <LineageChip key={index} node={node} hereLabel={hereLabel} />)}</div>
      : <span className="slate-lin-empty">{empty}</span>}</div>;
  return <div role="group" aria-label={label ?? 'Where this work came from and what it produced'} data-slot="work-lineage" className={cn('slate-lineage', className)} style={style}>
    <div className="slate-lin-grid">
      {cell(inputLabel ?? 'Input', inputs, 'Started here')}<ArrowRight className="slate-lin-arrow" />
      {cell(workLabel ?? 'Work', work === undefined ? [] : [work], '—')}<ArrowRight className="slate-lin-arrow" />
      {cell(outputLabel ?? 'Output', outputs, 'Nothing yet')}
    </div>
  </div>;
}
