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
import { Button, WORK_INPUT_ICONS, type WorkLineageNode } from '@shifting/ui/slate';
import { ArrowRight, AtSign, ChevronDown, CircleDot, CornerDownRight, GitPullRequest, Link2, ListChecks, Plus, X, type LucideIcon } from 'lucide-react';
import { Fragment, useCallback, useContext, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { LayerCovered } from '../Zoom';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import type { PullRequestDetailDto, PullRequestDto, RelatedPullRequestDto } from '../types';
import { CheckCounts } from '../pulls/PrChips';
import PullOverview from '../pulls/PullOverview';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { usePullRequestWorkspace } from '../pulls/PullRequestWorkspace';
import { usePullRequestDetail, type PullRequestDetailSource } from '../pulls/usePullRequestDetail';
import PullSearchBar from '../pulls/PullSearchBar';
import { parsePullSearch, pullRequestMatchesSearch, remotePullRequest } from '../pulls/model';
import { errorMessage } from '../errorMessage';
import { DirectionChip } from './LinkedWorkspaceWork';
import '../css/related-prs.css';

export type RelatedKey = { repo: string; number: number };

const GROUPS: { relation: RelatedPullRequestDto['relation']; label: string; icon: LucideIcon; collapsible?: boolean }[] = [
  { relation: 'THIS', label: 'Pull requests', icon: GitPullRequest },
  { relation: 'STARTED_FROM_HERE', label: 'Started from here', icon: CornerDownRight },
  { relation: 'STARTED_THIS', label: 'Started this task', icon: ListChecks },
  { relation: 'MENTIONED', label: 'Mentioned', icon: AtSign, collapsible: true },
  { relation: 'LINKED', label: 'Linked by you', icon: Link2 },
];
const inputIcon = (kind: WorkLineageNode['kind']): LucideIcon => WORK_INPUT_ICONS[kind] ?? CircleDot;
const RELATION_LINES: Record<RelatedPullRequestDto['relation'], string> = {
  THIS: '', STARTED_FROM_HERE: 'Started from here', STARTED_THIS: 'Started this task', MENTIONED: 'Mentioned in this task', LINKED: 'Linked by you',
};
const LIVE = new Set(['STARTING', 'RUNNING', 'STOPPING', 'NEEDS_YOU']);

export function sameRelated(item: RelatedPullRequestDto, key: RelatedKey | null): boolean {
  return key !== null && item.pullRequest !== null && item.pullRequest.number === key.number && item.repo.toLowerCase() === key.repo.toLowerCase();
}

/** The pull requests around a task, read again every few seconds while the panel shows them. */
export function useRelatedPullRequests(workspaceId?: string, taskId?: string): {
  items: RelatedPullRequestDto[];
  link?: (repo: string, number: number) => Promise<void>;
  unlink?: (item: RelatedPullRequestDto) => void;
} {
  const [items, setItems] = useState<RelatedPullRequestDto[]>([]);
  const covered = useContext(LayerCovered);
  useEffect(() => { setItems([]); }, [workspaceId, taskId]);
  useEffect(() => {
    if (covered || workspaceId === undefined || taskId === undefined) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    const read = async () => {
      // A failed read keeps the last list; the next read tries again.
      try { const next = await window.bridge.getRelatedPullRequests(workspaceId, taskId); if (active) setItems(next); }
      catch { /* kept */ }
      finally { if (active) timer = setTimeout(poll, 15_000); }
    };
    const poll = () => { if (!document.hidden) void read(); else timer = setTimeout(poll, 15_000); };
    void read();
    return () => { active = false; clearTimeout(timer); };
  }, [covered, workspaceId, taskId]);
  if (workspaceId === undefined || taskId === undefined) return { items };
  return {
    items,
    link: async (repo, number) => setItems(await window.bridge.linkTaskPullRequest(workspaceId, taskId, repo, number)),
    unlink: item => {
      if (item.pullRequest === null) return;
      void window.bridge.unlinkTaskPullRequest(workspaceId, taskId, item.repo, item.pullRequest.number).then(setItems, () => {});
    },
  };
}

/** One step of where the work came from or what it made, each hanging under the one before it. */
function RelGroup({ label, icon: Icon, children }: { label: string; icon: LucideIcon; children: ReactNode }) {
  return <div className="rel-group" role="group" aria-label={label}>
    <span className="rel-group__node"><Icon aria-hidden="true" /></span>
    <div className="rel-group__body"><div className="rel-group__head">{label}</div>{children}</div>
  </div>;
}

/** The grouped list, a line for each pull request: its state, number, title and checks. Empty groups hide. */
export function RelatedPrList({ items, current, ownRepo, lead, onPick, onLink, onUnlink }: {
  items: RelatedPullRequestDto[];
  /** This task's repository, which a direction is seen from. */
  ownRepo: string;
  current: RelatedKey | null;
  /** What comes before the pull requests: what started the work, and its task. */
  lead?: ReactNode;
  onPick: (item: RelatedPullRequestDto) => void;
  /** Links a pull request by URL or owner/repo#123; without it the list offers no linking. */
  onLink?: (repo: string, number: number) => Promise<void>;
  onUnlink?: (item: RelatedPullRequestDto) => void;
}): React.JSX.Element {
  const [more, setMore] = useState(false);
  const move = (event: KeyboardEvent<HTMLElement>, item: RelatedPullRequestDto) => {
    const options = [...(event.currentTarget.closest('.rel-list')?.querySelectorAll<HTMLElement>('[role="option"]') ?? [])];
    const index = options.indexOf(event.currentTarget);
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      options[Math.max(0, Math.min(options.length - 1, index + (event.key === 'ArrowDown' ? 1 : -1)))]?.focus();
    }
    if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); onPick(item); }
  };
  return <div className="rel-list">
    {lead}
    {GROUPS.map(group => {
      const rows = items.filter(item => item.relation === group.relation);
      const extra = group.relation === 'LINKED' && onLink !== undefined ? <LinkPrInput items={items} onLink={onLink} /> : undefined;
      if (rows.length === 0 && extra === undefined) return null;
      const folded = group.collapsible === true && !more && rows.length > 3;
      return <RelGroup key={group.relation} label={group.label} icon={group.icon}>
        {rows.length > 0 && <div role="listbox" aria-label={group.label}>{(folded ? rows.slice(0, 2) : rows).map(item => {
          const selected = sameRelated(item, current);
          const live = item.pullRequest === null && item.task !== null && LIVE.has(item.task.state);
          const title = item.pullRequest?.title ?? item.task?.title ?? 'No pull request yet';
          return <div key={`${item.relation}:${item.repo}:${item.pullRequest?.number ?? item.task?.taskId}`} role="option" aria-selected={selected} tabIndex={0}
            className={`rel-row${selected ? ' is-current' : ''}`} onClick={() => onPick(item)} onKeyDown={event => move(event, item)}>
            {item.pullRequest === null ? <ListChecks className="rel-row__icon" aria-hidden="true" />
              : <PullRequestStateIcon pullRequest={{ state: item.pullRequest.state.toLowerCase(), draft: item.pullRequest.draft }} size={16} className="rel-row__icon" />}
            <span className="rel-row__num" title={item.repo}>{item.repo.toLowerCase() !== ownRepo.toLowerCase() && `${item.repo.split('/')[1] ?? item.repo} `}
              {item.pullRequest !== null && `#${item.pullRequest.number}`}</span>
            <span className={`rel-row__title${item.pullRequest === null ? ' is-task' : ''}`} title={title}>{title}</span>
            {item.direction !== null && <DirectionChip direction={item.direction} repository={item.repo} from={ownRepo} />}
            {live && <span className="rel-row__live"><i aria-hidden="true" />{item.task?.state === 'NEEDS_YOU' ? 'Needs you' : 'Running'}</span>}
            {item.pullRequest !== null && <CheckCounts checks={item.pullRequest.checks} />}
            {item.relation === 'LINKED' && onUnlink !== undefined && <button type="button" className="rel-unlink" title="Unlink from this task (Shifting only)"
              aria-label={`Unlink #${item.pullRequest?.number ?? ''}`} onClick={event => { event.stopPropagation(); onUnlink(item); }}><X aria-hidden="true" /></button>}
          </div>;
        })}</div>}
        {folded && <button type="button" className="sh-quiet rel-more" onClick={() => setMore(true)}>Show {rows.length - 2} more</button>}
        {extra}
      </RelGroup>;
    })}
  </div>;
}

/**
 * Where the work came from and what it made, as a chip with an icon for each step: what started it, its task, its pull requests. A step
 * there is nothing to say about is left out. Pressed, it names them all, and a pull request picked there shows in the page.
 */
export function WorkRelation({ inputs, task, items, current, ownRepo, onPick, onLink, onUnlink }: {
  inputs: WorkLineageNode[];
  task: { title: string; onOpen?: () => void } | null;
  items: RelatedPullRequestDto[];
  current: RelatedKey | null;
  ownRepo: string;
  onPick: (item: RelatedPullRequestDto) => void;
  onLink?: (repo: string, number: number) => Promise<void>;
  onUnlink?: (item: RelatedPullRequestDto) => void;
}): React.JSX.Element | null {
  const [open, setOpen] = useState(false);
  const close = useCallback(() => setOpen(false), []);
  const popover = usePopoverDismiss<HTMLDivElement>(close, true, open);
  if (inputs.length === 0 && task === null && items.length === 0) return null;
  const pulls = items.filter(item => item.pullRequest !== null).length;
  const InputIcon = inputs.length === 0 ? null : inputIcon(inputs[0].kind);
  const steps = [
    ...InputIcon === null ? [] : [{ key: 'input', node: <><InputIcon aria-hidden="true" /><span className="rel-chip__name">{inputs[0].label}</span>{inputs.length > 1 && <span>+{inputs.length - 1}</span>}</> }],
    ...task === null ? [] : [{ key: 'task', node: <ListChecks aria-hidden="true" /> }],
    ...current === null && pulls === 0 ? [] : [{ key: 'pulls', node: <><GitPullRequest aria-hidden="true" />{pulls > 1 && <span>{pulls}</span>}</> }],
  ];
  const says = [...inputs.map(input => input.label), ...task === null ? [] : [`task ${task.title}`], ...pulls > 1 ? [`${pulls} pull requests`] : []].join(', ');
  const pick = (act: (() => void) | undefined) => () => { setOpen(false); act?.(); };
  return <span className="rel-chip-host">
    <button type="button" className="rel-chip" aria-haspopup="dialog" aria-expanded={open} aria-label={`Related work${says === '' ? '' : `: ${says}`}`} title="Where this came from, and its pull requests"
      onClick={() => setOpen(value => !value)}>
      {steps.map((step, index) => <Fragment key={step.key}>{index > 0 && <ArrowRight className="rel-chip__to" aria-hidden="true" />}{step.node}</Fragment>)}
      <ChevronDown className="rel-chip__to" aria-hidden="true" />
    </button>
    {open && <div ref={popover} className="rel-popover" role="dialog" aria-label="Related work">
      <RelatedPrList items={items} current={current} ownRepo={ownRepo} onPick={item => { setOpen(false); onPick(item); }} onLink={onLink} onUnlink={onUnlink}
        lead={<>
          {inputs.length > 0 && <RelGroup label="Started from" icon={inputIcon(inputs[0].kind)}>{inputs.map(input => <button key={`${input.kind}:${input.label}`} type="button" className="rel-row"
            onClick={pick(input.onOpen)}><span className="rel-row__num">{input.label}</span><span className="rel-row__title">{input.title}</span></button>)}</RelGroup>}
          {task !== null && <RelGroup label="Task" icon={ListChecks}><button type="button" className="rel-row" onClick={pick(task.onOpen)}><span className="rel-row__title">{task.title}</span></button></RelGroup>}
        </>} />
    </div>}
  </span>;
}

/** Another pull request in the PR view only; Changes, Summary and Code stay on the task. */
export function RelatedPrView({ shown, renderHeader }: {
  shown: RelatedPullRequestDto;
  /** Names it in the page's header, which is outside this pull request's own workspace. */
  renderHeader: (source: { pr: PullRequestDto; detail: PullRequestDetailDto; workspaceId: string | undefined } & Pick<PullRequestDetailSource, 'loading' | 'refresh' | 'update'>) => ReactNode;
}): React.JSX.Element {
  const workspaceId = usePullRequestWorkspace();
  const number = shown.pullRequest?.number;
  const { detail, error, loading, refresh, update, replace } = usePullRequestDetail(number === undefined ? null : { repo: shown.repo, number });
  const relation = RELATION_LINES[shown.relation];
  return <div className="rel-view">
    {detail !== null && renderHeader({ pr: remotePullRequest(detail), detail, workspaceId, loading, refresh, update })}
    {relation !== '' && <div className="rel-view__relation">{relation}{shown.direction !== null && ` · ${shown.direction.charAt(0)}${shown.direction.slice(1).toLowerCase()}`}</div>}
    {error !== null && <div className="agt-panel__empty" role="alert">{error}
      <Button variant="outline" size="sm" type="button" className="agt-action" disabled={loading} onClick={() => { void refresh(); }}>Retry</Button></div>}
    {error === null && detail === null && <div className="agt-panel__empty" role="status">Loading #{number}…</div>}
    {detail !== null && <PullOverview pr={remotePullRequest(detail)} detail={detail} contributorsWorkspaceId={workspaceId} onRefresh={refresh}
      onDetailUpdate={update} onDetailChange={replace} />}
  </div>;
}

/** A pull request URL or owner/repo#123; anything else is refused before it reaches the backend. */
export function parsePullRequestRef(text: string): { repo: string; number: number } | null {
  const value = text.trim();
  const match = /^https?:\/\/github\.com\/([\w.-]+)\/([\w.-]+)\/pull\/(\d+)(?:[/?#].*)?$/i.exec(value) ?? /^([\w.-]+)\/([\w.-]+)#(\d+)$/.exec(value);
  return match === null || Number(match[3]) <= 0 ? null : { repo: `${match[1]}/${match[2]}`, number: Number(match[3]) };
}

/** Links a pull request to the task by hand; kept in Shifting only. */
function LinkPrInput({ items, onLink }: { items: RelatedPullRequestDto[]; onLink: (repo: string, number: number) => Promise<void> }): React.JSX.Element {
  const [editing, setEditing] = useState(false);
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [candidates, setCandidates] = useState<PullRequestDto[]>([]);
  useEffect(() => {
    if (!editing) return;
    let active = true;
    // The pull request list's own stored rows: searching them reads nothing from GitHub, and a link or reference still links any PR.
    void Promise.resolve().then(() => window.bridge.fetchPrs(undefined, 0, 100))
      .then(page => { if (active) setCandidates(page.pullRequests); }, () => {});
    return () => { active = false; };
  }, [editing]);
  const ref = parsePullRequestRef(text);
  const search = ref === null ? parsePullSearch(text) : null;
  const matches = search === null ? [] : candidates
    .filter(pr => pullRequestMatchesSearch(pr, search) && !items.some(item => sameRelated(item, { repo: pr.repo, number: pr.number })))
    .slice(0, 6);
  const form = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    // The form sits at the bottom of the menu. Keep new results and errors next to the focused field in view.
    form.current?.scrollIntoView({ block: 'nearest' });
  }, [editing, error, matches.length]);
  const close = () => { setEditing(false); setText(''); setError(null); };
  const link = async (repo: string, number: number) => {
    setBusy(true);
    try { await onLink(repo, number); close(); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setBusy(false); }
  };
  const submit = () => {
    const only = matches.length === 1 ? matches[0] : undefined;
    if (ref !== null) void link(ref.repo, ref.number);
    else if (only !== undefined) void link(only.repo, only.number);
    else setError(matches.length === 0 ? 'No pull request matches. Paste a URL or owner/repo#123.' : 'Pick one of the pull requests below.');
  };
  if (!editing) return <button type="button" className="sh-quiet rel-link" onClick={() => setEditing(true)}><Plus aria-hidden="true" />Link pull request</button>;
  return <div ref={form} className="rel-link-form">
    <div className="rel-link-form__row">
      {/* Focus moves into the box the user just asked for. */}
      <PullSearchBar className="rel-link-search" autoFocus value={text} label="Pull request to link" placeholder="Search, or paste a link" disabled={busy}
        onChange={value => { setText(value); setError(null); }}
        onKeyDown={event => {
          if (event.key === 'Enter') { event.preventDefault(); submit(); }
          if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); close(); }
        }} />
      <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} onClick={submit}>Link</Button>
    </div>
    {error !== null && <div className="rel-link-form__error" role="alert">{error}</div>}
    {matches.length > 0 && <div className="rel-link-results" role="listbox" aria-label="Matching pull requests">
      {matches.map(pr => <button key={`${pr.repo}#${pr.number}`} type="button" role="option" aria-selected={false} className="rel-row" disabled={busy}
        onClick={() => { void link(pr.repo, pr.number); }}>
        <span className="rel-row__num">{pr.repo} #{pr.number}</span>
        <span className="rel-row__title">{pr.title}</span>
      </button>)}
    </div>}
  </div>;
}
