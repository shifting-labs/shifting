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
import { ArrowRight, ArrowUpRight, ChevronDown, Circle, CircleDot, CodeXml, Ellipsis, Eye, GitBranch, GitCommitHorizontal, GitMerge, GitPullRequest, GitPullRequestClosed,
  GitPullRequestDraft, Hash, Link as LinkIcon, ListChecks, ListFilter, Loader, Reply, Search, SlidersHorizontal, Sparkle, SquareKanban, Ticket, User, Wrench, X, type LucideIcon } from 'lucide-react';
import { Button } from './button';
import './activity.css';
import './work.css';

/** Amber = needs your decision, blue = done and not looked at yet, red = failed and not looked at yet, spinner = running. */
export type WorkStatusValue = 'needs-you' | 'unseen' | 'failed' | 'running';
type PullState = 'open' | 'draft' | 'merged' | 'closed';
type Repo = string | { name: string; avatar?: string };

export interface WorkInput { kind: 'issue' | 'jira' | 'slack' | 'assistant' | 'workitem' | 'pr'; label: string; title?: string; href?: string }

/** One of a pull request's own tasks, drawn as a chip on its meta row: its kind's icon and its status. `title` names it in the chip's tooltip. */
export interface WorkTask { id?: string; kind: 'code' | 'review' | 'fix' | 'reply' | 'investigate' | 'task'; title: string; status?: WorkStatusValue | null; selected?: boolean; href?: string }

/**
 * A pull request, or a task with no pull request yet, with its own tasks as chips and the work it started indented under it, drawn the same way: a
 * sub-task shows as its pull request once it opens one. An issue, a Jira issue or a commit can stand in a list too, as an item with nothing under it.
 */
export interface WorkItemData {
  id: string; kind: 'pr' | 'task' | 'issue' | 'jira' | 'commit'; state?: PullState; title: string; repo?: Repo; number?: number; author?: string; input?: WorkInput;
  /** A task item's kind, for its icon. */ taskKind?: WorkTask['kind'];
  /** The meta row's last word: where a sub-task came from, or that the work has no pull request yet. */ note?: string;
  status?: WorkStatusValue | null; selected?: boolean; href?: string; section?: string; tasks?: WorkTask[]; children?: WorkItemData[];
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
type Urgent = { status: WorkStatusValue; item: WorkItemData; task?: WorkTask };
/** The most urgent status on an item, and whose it is: the item's own, one of its tasks', or one from the work under it. */
function mostUrgent(item: WorkItemData): Urgent | null {
  let best: Urgent | null = item.status ? { status: item.status, item } : null;
  const under = [...(item.tasks ?? []).map((task): Urgent | null => task.status ? { status: task.status, item, task } : null), ...(item.children ?? []).map(mostUrgent)];
  for (const next of under) if (next !== null && rankOf(next.status) > rankOf(best?.status)) best = next;
  return best;
}
const attentionOf = (item: WorkItemData): WorkStatusValue | null => mostUrgent(item)?.status ?? null;

export function WorkStatus({ status, label, className }: { status?: WorkStatusValue | null; label?: string; className?: string }) {
  if (!status) return <span className={cn('slate-wstatus', className)} aria-hidden="true" />;
  const text = label ?? STATUS_LABEL[status];
  return <span className={cn('slate-wstatus', className)} data-status={status} role="img" aria-label={text} title={text}>
    {status === 'running' ? <span className="slate-spin"><Loader /></span> : <i />}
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
/** The icon of each kind of thing that starts work. */
export const WORK_INPUT_ICONS: Partial<Record<WorkLineageNode['kind'], LucideIcon>> = {
  issue: CircleDot, jira: Ticket, slack: Hash, assistant: Sparkle, workitem: SquareKanban, pr: GitPullRequest, person: User,
};

type RowLinkProps = { href?: string; onSelect?: () => void; className: string; title?: string; current?: boolean; children: ReactNode; 'aria-describedby'?: string; 'aria-label'?: string;
  'data-id'?: string;
  'data-current'?: string; onFocus?: FocusEventHandler<HTMLElement>; onBlur?: FocusEventHandler<HTMLElement>; onKeyDown?: KeyboardEventHandler<HTMLElement> };

// A row follows `href` when it has one; otherwise it is a button for `onSelect`, so the app can navigate without anchors.
function RowLink({ href, onSelect, current = false, ...props }: RowLinkProps) {
  const shared = { ...props, 'aria-current': current ? 'page' as const : undefined };
  return href === undefined ? <button type="button" {...shared} onClick={onSelect} />
    : <a href={href} {...shared} onClick={onSelect === undefined ? undefined : event => { event.preventDefault(); onSelect(); }} />;
}

/** A task of the item's own: hover names it, a click opens it. */
function TaskChip({ task, onSelect }: { task: WorkTask; onSelect?: (task: WorkTask) => void }) {
  const Icon = TASK[task.kind];
  const label = [task.title, task.status ? STATUS_LABEL[task.status] : undefined].filter(part => part).join(' · ');
  return <RowLink data-id={task.id} href={task.href} onSelect={onSelect && (() => onSelect(task))} className="slate-wchip" current={task.selected} title={label}
    aria-label={label}><Icon aria-hidden="true" />{task.status && <WorkStatus status={task.status} label={label} />}</RowLink>;
}

/** A compact row's status when it is a task's or a sub-task's: a click opens that one, where the row opens the item. */
function UrgentDot({ urgent: { status, item, task }, onSelect, onSelectTask }: { urgent: Urgent; onSelect?: (item: WorkItemData) => void; onSelectTask?: (task: WorkTask) => void }) {
  const { id, title, href } = task ?? item;
  const open = task === undefined ? onSelect && (() => onSelect(item)) : onSelectTask && (() => onSelectTask(task));
  const label = `${title} · ${STATUS_LABEL[status]}`;
  return <RowLink data-id={id} href={href} onSelect={open} className="slate-wchip slate-witem-dot" title={label} aria-label={label}><WorkStatus status={status} label={label} /></RowLink>;
}

/** One pull request or task in the work nav: its own tasks as chips on the meta row, and the work it started indented under it. */
export function WorkItem({ item, density = 'detailed', showRepo = true, nested = false, onSelect, onSelectTask, onMore }: {
  item: WorkItemData; density?: 'detailed' | 'compact'; showRepo?: boolean; /** Under another item, where a task with no pull request shows as its branch. */ nested?: boolean;
  onSelect?: (item: WorkItemData) => void; onSelectTask?: (task: WorkTask) => void;
  /** Shows the … button; the app opens its own menu. */ onMore?: (item: WorkItemData, event: MouseEvent<HTMLButtonElement>) => void }) {
  const compact = density === 'compact';
  const [Icon, tone]: [LucideIcon, string] = item.kind === 'pr' ? PR[item.state ?? 'open']
    : item.kind === 'task' ? [nested ? GitBranch : TASK[item.taskKind ?? 'task'], 'muted'] : [OTHER[item.kind][0], 'muted'];
  const meta: ReactNode[] = [];
  if (showRepo && item.repo) meta.push(<span key="r" className="slate-witem-repo"><RepoMark repo={item.repo} decorative />{shortName(repoName(item.repo))}</span>);
  if (item.number !== undefined) meta.push(<span key="n">#{item.number}</span>);
  if (item.author) meta.push(<span key="a">{item.author}</span>);
  if (item.input) {
    const InputIcon = WORK_INPUT_ICONS[item.input.kind] ?? LinkIcon;
    meta.push(<span key="i" className="slate-witem-input" title={`Started from ${item.input.title || item.input.label}`}><InputIcon /><span>{item.input.label}</span></span>);
  }
  if (item.note) meta.push(<span key="o">{item.note}</span>);
  const chips = compact ? [] : item.tasks ?? [];
  const children = compact ? [] : item.children ?? [];
  const urgent = compact ? mostUrgent(item) : null;
  const dot = urgent !== null && (urgent.task !== undefined || urgent.item !== item) ? urgent : null;
  // An open task marks its whole row, and its chip says which task it is.
  const marked = item.selected || item.tasks?.some(task => task.selected);
  const running = item.status === 'running' || item.tasks?.some(task => task.status === 'running');
  return <li className="slate-witem" data-id={item.id} data-density={compact ? 'compact' : 'detailed'} data-selected={marked ? '' : undefined}>
    <div className="slate-witem-row" data-chips={chips.length > 0 ? '' : undefined} style={chips.length > 0 ? { '--chips': chips.length } as CSSProperties : undefined}>
      <RowLink href={item.href} onSelect={onSelect && (() => onSelect(item))} className="slate-witem-main" current={item.selected}>
        <span className="slate-witem-icon" data-tone={tone} role="img" aria-label={item.kind === 'pr' ? `${item.state ?? 'open'} pull request` : OTHER[item.kind][1]}><Icon /></span>
        <span className="slate-witem-body">
          <span className="slate-witem-title">{compact && showRepo && item.repo && <RepoMark repo={item.repo} decorative className="slate-witem-inline-repo" />}
            <span className={cn('slate-witem-text', running && 'slate-shimmer')}>{item.title}</span></span>
          {!compact && <span className="slate-witem-meta">{meta}</span>}
        </span>
        <WorkStatus status={dot === null ? item.status : null} />
      </RowLink>
      {dot !== null && <UrgentDot urgent={dot} onSelect={onSelect} onSelectTask={onSelectTask} />}
      {onMore && <button type="button" className="slate-witem-more" aria-label={`More actions for ${item.title}`} onClick={event => onMore(item, event)}><Ellipsis /></button>}
      {chips.length > 0 && <span className="slate-wchips">{chips.map((task, index) => <TaskChip key={task.id ?? index} task={task} onSelect={onSelectTask} />)}</span>}
    </div>
    {children.length > 0 && <ul className="slate-witem-kids" aria-label="Sub-tasks">{children.map(child => <WorkItem key={child.id} item={child} density={density} nested
      onSelect={onSelect} onSelectTask={onSelectTask} onMore={onMore} />)}</ul>}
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
            onSelect={onSelect} onSelectTask={onSelectTask} onMore={onMore} />)}</ul>}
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
  const [Icon, tone]: [LucideIcon, string?] = node.kind === 'pr' ? PR[node.state ?? 'open'] : [node.kind === 'task' ? ListChecks : WORK_INPUT_ICONS[node.kind] ?? LinkIcon];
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
