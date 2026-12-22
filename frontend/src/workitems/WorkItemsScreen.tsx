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

import { Button } from '@shifting/ui/slate';
import { useAsyncAction } from '../useAsyncAction';
import { useAgentAvailability } from '../agents/availability';
import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { ChevronRight, CircleCheck, CircleDot, CircleDotDashed, CircleX, ExternalLink, Flag, Link2, ListTodo, LockKeyhole, Pencil, Play, Plus,
  RotateCcw, Upload, X } from 'lucide-react';
import { LocalBadge, Pill, SourceIcon } from '../cards/Card';
import type { WorkspaceDto } from '../types';
import { type CompletionRule, type WorkItemDto, type WorkItemKind, type WorkItemPriority, type GoalItemDto, type Publication, type UnifiedWorkItem } from './contracts';
import { GOAL_SOURCES, KIND_LABELS, isOpen, progressWidths, summarize, waitingOn } from './model';
import { GOALS_CHANGED } from './changes';
import { zoomReference } from '../githubReference';
import type { AttentionTone } from '../home/attention';
import type { JiraConnection } from '../jira/contracts';
import MarkdownBody from '../pulls/MarkdownBody';
import { useProviderName } from '../pulls/PullRequestWorkspace';
import { RefreshIcon } from '../pulls/PullsScreen';
import { relativeTime } from '@shifting/ui/relativeTime';
import { epicWork, localEpicId, startEpicWork, useEpicGoals, useEpicLend } from '../workspaces/epics';
import { EpicTabs, workProgress } from '../workspaces/EpicTabs';
import { EpicWork } from '../workspaces/EpicView';
import { useUnmarkEpic } from '../workspaces/useUnmarkEpic';
import { StartItemDialog } from '../agents/StartItemDialog';
import { IssueStartDialog } from '../workspaces/WorkspaceIssuesScreen';
import WorkItemContextLinks from './WorkItemContextLinks';
import { CloseRuleCard, LinkedWork } from './LinkedWork';
import { openGoalItem } from './open';
import { errorMessage } from '../errorMessage';
import '../css/issues.css';
import '../css/epic-view.css';
import './workitems.css';

/** A work item kept on this Mac; one pushed as an issue or to Jira stays here, linked to its remote copy. */
type LocalItem = UnifiedWorkItem & { work: WorkItemDto };
/** An Epic as a work item names it: its key, and its key and title together. */
type EpicName = { id: string; label: string; title: string };

const RULE: Record<CompletionRule, string> = { MERGED_DELIVERY: 'Merged delivery', ACCEPTED_RESULT: 'Accepted result' };
const PRIORITY: Record<WorkItemPriority, string> = { HIGH: 'High', NORMAL: 'Normal', LOW: 'Low' };
/** How each state reads here, and the state pill it borrows from pull requests. */
const STATE: Record<WorkItemDto['state'], { label: string; pill: string }> = {
  WORKING: { label: 'Working', pill: ' is-queued' },
  PLANNED: { label: 'Planned', pill: '' },
  DONE: { label: 'Finished', pill: ' is-merged' },
  DROPPED: { label: 'Closed', pill: ' is-draft' },
};
const LINK_KIND: Record<GoalItemDto['kind'], string> = { ISSUE: 'Issue', JIRA: 'Jira ticket', TASK: 'Agent task', PULL_REQUEST: 'Pull request' };
const LINK_TONE: Record<GoalItemDto['state'], AttentionTone> = { WORKING: 'blue', MERGED: 'purple', IDLE: 'neutral', ENDED: 'neutral', UNKNOWN: 'neutral' };
const CLOSED_BY_USER = 'Closed by the user';
const FINISHED_BY_USER = 'Marked finished by user';
const REOPENED_BY_USER = 'Reopened by the user';
/** What each history action says and the icon it shows; any other action is named as recorded. */
const EVENTS: Record<string, [string, typeof Plus, string]> = {
  CREATED: ['Created this work item', Plus, ''],
  EDIT: ['Edited the local context', Pencil, ''],
  DROP: ['Closed this locally', CircleX, ' is-danger'],
  REOPEN: ['Reopened this', RotateCcw, ' is-success'],
  BEGIN: ['Started work', Play, ' is-warning'],
  ACCEPT: ['Marked this done', CircleCheck, ' is-purple'],
  FINISH: ['Marked this finished', CircleCheck, ' is-purple'],
  DELIVERED: ['Done on merge', CircleCheck, ' is-purple'],
  PUBLISHED: ['Pushed this to remote', Upload, ' is-link'],
  LINKED: ['Linked', Link2, ''],
  CONTEXT_UPDATED: ['Updated context links', Link2, ''],
};
const remoteOf = (work: WorkItemDto) => work.links.find(link => link.kind === 'ISSUE' || link.kind === 'JIRA');
/** The attempt under way; another starts only once it ends. */
const taskOf = (work: WorkItemDto) => work.links.findLast(link => link.kind === 'TASK' && link.state !== 'ENDED');
const settledWord = (work: WorkItemDto) => `${work.state === 'DONE' ? 'finished' : work.state === 'DROPPED' ? 'closed' : 'updated'} ${relativeTime(work.updatedAt)}`;

function StateIcon({ state, size = 16 }: { state: WorkItemDto['state']; size?: number }) {
  const Icon = state === 'DONE' ? CircleCheck : state === 'DROPPED' ? CircleX : state === 'WORKING' ? CircleDotDashed : CircleDot;
  return <Icon size={size} aria-hidden="true" />;
}

/** One local work item's detail: its context, linked work, close rule, history and actions. */
export function LocalWorkItems({ workspace, zoomedItemId, headerAction }: { workspace: WorkspaceDto; zoomedItemId: string; headerAction?: ReactNode }) {
  const [items, setItems] = useState<UnifiedWorkItem[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const { error, setError } = useAsyncAction();
  const lend = useEpicLend(workspace.id);
  const [issueTitles, setIssueTitles] = useState<ReadonlyMap<string, string>>(new Map());
  const reload = useCallback(async () => setItems(await window.bridge.listUnifiedWorkItems(workspace.id, true)), [workspace.id]);
  useEffect(() => {
    let active = true;
    const read = (): void => { void window.bridge.listUnifiedWorkItems(workspace.id, true).then(value => { if (active) { setItems(value); setLoaded(true); } }).catch(cause => { if (active) setError(errorMessage(cause)); }); };
    // An Epic's Work tab can change this work from a layer over the page.
    const changed = (event: Event) => { if ((event as CustomEvent<string>).detail === workspace.id) read(); };
    read();
    window.addEventListener(GOALS_CHANGED, changed);
    return () => { active = false; window.removeEventListener(GOALS_CHANGED, changed); };
  }, [workspace.id, setError]);
  const local = items.filter((value): value is LocalItem => value.work !== null);
  const all = local.map(value => value.work);
  const epicName = (id: string): EpicName => {
    const source = items.find(value => value.id === (id.startsWith('LOCAL:') ? id.slice(6) : id));
    const label = source?.reference?.label;
    const title = source?.title || lend.epicTitles.get(id) || issueTitles.get(id);
    return { id, label: label ? `Epic ${label}` : 'Epic', title: [label, title].filter(Boolean).join(' ') || 'Epic' };
  };
  const item = local.find(value => value.id === zoomedItemId);
  // The issue cache may not hold an Epic's issue, which the catalog then names by number only; the provider names it for the open work item.
  const epicId = item?.work.epicId ?? null;
  const unnamedEpic = items.find(value => value.id === epicId && value.title === '' && value.reference?.kind === 'ISSUE')?.reference?.key ?? null;
  const epicNamed = epicId !== null && (lend.epicTitles.has(epicId) || issueTitles.has(epicId));
  useEffect(() => {
    if (epicId === null || unnamedEpic === null || epicNamed) return;
    let active = true;
    const [repository, number] = unnamedEpic.split('#');
    const [owner, repo] = repository.split('/');
    window.bridge.fetchGitHubIssuePreview(owner, repo, Number(number))
      .then(issue => { if (active) setIssueTitles(current => new Map(current).set(epicId, issue.title)); }, (): void => undefined);
    return () => { active = false; };
  }, [epicId, unnamedEpic, epicNamed]);
  const viewTask = (value: LocalItem) => { const task = taskOf(value.work); if (task) zoomReference({ kind: 'task', workspaceId: workspace.id, taskId: task.key }); };
  return <div className="pulls-page issues-page work-items">
    <section className="pull-detail issues-detail" aria-label="Work item details" style={{ width: '100%' }}>
      {item ? <WorkItemDetail key={item.id} workspace={workspace} item={item} all={all} catalog={items} epic={item.work.epicId ? epicName(item.work.epicId) : null}
        publishing={publishing} onPublishing={setPublishing} onViewTask={() => viewTask(item)}
        onOpenEpic={() => {
          const id = item.work.epicId;
          if (id?.startsWith('LOCAL:')) zoomReference({ kind: 'work', workspaceId: workspace.id, itemId: id.slice(6) });
          else openReference(workspace, items.find(value => value.id === id)?.reference ?? null);
        }} onChanged={reload} headerAction={headerAction} />
        : <>
          <DetailHeader label="Local work">{headerAction}</DetailHeader>
          <div className="pull-detail__body"><div className="work-items__empty">{error ?? (loaded ? 'Work item not found.' : 'Loading work item…')}</div></div>
        </>}
    </section>
  </div>;
}

/** Opens the issue or ticket where it lives; `start` opens it ready to start development. */
function openReference(workspace: WorkspaceDto, reference: UnifiedWorkItem['reference'], start = false) {
  if (reference?.kind === 'JIRA') {
    const [connectionId, cloudId, issueId] = reference.key.split(':');
    zoomReference({ kind: 'jira', connectionId, cloudId, issueId, ...(start ? { start: true } : {}) });
  }
  else if (reference?.kind === 'ISSUE') {
    const number = Number(reference.key.slice(reference.key.lastIndexOf('#') + 1));
    zoomReference({ kind: 'issue', repo: `${workspace.monitoredOwner}/${workspace.monitoredRepo}`, number, workspaceId: workspace.id });
  }
}

function DetailHeader({ label, tabs, children }: { label: string; tabs?: ReactNode; children?: ReactNode }) {
  return <header className="pull-detail__header pull-detail__header--tabs">
    <div className="pull-detail__toolbar">
      {tabs ?? <span className="work-items__label"><LocalBadge />{label}</span>}
      {children && <div className="pull-detail__header-actions">{children}</div>}
    </div>
  </header>;
}

function WorkItemForm({ workspaceId, item, epics = [], onClose, onSaved, headerAction }: {
  workspaceId: string; item?: WorkItemDto; epics?: EpicName[]; headerAction?: ReactNode; onClose: () => void; onSaved: (value: WorkItemDto) => Promise<void>;
}) {
  const goals = useEpicGoals(workspaceId);
  const [id] = useState(() => item?.id ?? crypto.randomUUID());
  const [title, setTitle] = useState(item?.title ?? '');
  const [body, setBody] = useState(item?.acceptanceCriteria ?? '');
  const [kind, setKind] = useState<WorkItemKind>('DEVELOP');
  const [epic, setEpic] = useState('');
  const { busy, error, run } = useAsyncAction();
  const save = () => run(async () => {
    const value = item ? await goals.decideWork(item, { operationId: crypto.randomUUID(), expectedRevision: item.revision, action: 'EDIT', title: title.trim(), acceptanceCriteria: body, detail: '' })
      : await goals.createWork({ id, title: title.trim(), kind, acceptanceCriteria: body, completionRule: kind === 'DEVELOP' ? 'MERGED_DELIVERY' : 'ACCEPTED_RESULT',
        ...(epic === '' ? {} : { epicId: epic }) });
    await onSaved(value);
  });
  return <>
    <DetailHeader label={item ? 'Editing work item' : 'New work item'}>{headerAction}</DetailHeader>
    <div className="pull-detail__body">
      <form className="pr-overview work-items__form" onSubmit={event => { event.preventDefault(); void save(); }}>
        <div>
          <h1>{item ? 'Edit local work' : 'New local work item'}</h1>
          <p className="work-items__note"><LockKeyhole size={14} aria-hidden="true" />{item ? 'Changes to this context are saved locally only.' : 'Stays local until you publish it.'}</p>
        </div>
        <div className="pr-overview__rule" />
        <label>Title<input autoFocus required maxLength={500} placeholder="What should change?" value={title} onChange={event => setTitle(event.target.value)} /></label>
        {/* Kind and Epic are chosen when the work is created; an Epic's Work tab moves work between Epics. */}
        {!item && <div className="work-items__fields">
          <label>Kind<select value={kind} onChange={event => setKind(event.target.value as WorkItemKind)}>
            {Object.entries(KIND_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select></label>
          <label className="is-wide">Epic<select value={epic} onChange={event => setEpic(event.target.value)}>
            <option value="">No epic</option>
            {epics.map(value => <option key={value.id} value={value.id}>{value.title}</option>)}
          </select></label>
        </div>}
        <label>Context and acceptance criteria<textarea rows={12} maxLength={65536} value={body} onChange={event => setBody(event.target.value)}
          placeholder="What needs to change, why, and how to know it is done. Include the context an agent will need." /></label>
        {error && <div className="issues-error" role="alert">{error}</div>}
        <div className="pr-description-editor__actions">
          <button type="button" disabled={busy} onClick={onClose}>Cancel</button>
          <button className="is-primary" disabled={busy || !title.trim()}>{busy ? 'Saving…' : 'Save locally'}</button>
        </div>
      </form>
    </div>
  </>;
}

function WorkItemDetail({ workspace, item, all, catalog, epic, publishing, onPublishing, onViewTask, onOpenEpic, onChanged, headerAction }: {
  workspace: WorkspaceDto; item: LocalItem; all: WorkItemDto[]; catalog: UnifiedWorkItem[]; epic: EpicName | null; publishing: boolean; onPublishing: (value: boolean) => void;
  onViewTask: () => void; onOpenEpic: () => void; onChanged: () => Promise<void>; headerAction?: ReactNode;
}) {
  const goals = useEpicGoals(workspace.id);
  const [editing, setEditing] = useState(false);
  const { busy, error, setError, run } = useAsyncAction();
  const availability = useAgentAvailability(item.work.workspaceId);
  const work = item.work;
  const repository = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
  const provider = useProviderName();
  const [workShown, setWorkShown] = useState(work.isEpic);
  const unmark = useUnmarkEpic();
  const open = isOpen(work);
  const remote = remoteOf(work);
  const task = taskOf(work);
  const development = work.links.filter(link => link.kind === 'TASK' || link.kind === 'PULL_REQUEST');
  const canStart = availability.any && open && !work.isEpic && !task;
  const [starting, setStarting] = useState(false);
  const onStart = () => {
    if (item.reference?.kind === 'JIRA') openReference(workspace, item.reference, true);
    else setStarting(true);
  };
  // One item may be pushed both as an issue and to Jira; its links keep both.
  const canPublish = work.state !== 'DROPPED' && !(work.links.some(link => link.kind === 'ISSUE') && work.links.some(link => link.kind === 'JIRA'));
  const blockers = waitingOn(work, all);
  const progress = epic === null ? null : summarize({ items: epicWork(all, epic.id) });
  const toggleEpic = () => run(async () => {
    await window.bridge.setLocalWorkItemEpic(workspace.id, work.id, !work.isEpic);
    setWorkShown(!work.isEpic);
    await onChanged();
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id }));
  });
  const decide = (command: { action: 'FINISH' | 'DROP' | 'REOPEN' | 'PRIORITIZE' | 'EDIT'; detail: string; priority?: WorkItemPriority; completionRule?: CompletionRule }) => run(async () => {
    await goals.decideWork(work, { operationId: crypto.randomUUID(), expectedRevision: work.revision, ...command }); await onChanged();
  });
  const openLink = (link: GoalItemDto) => openGoalItem(link, workspace.id, taskId => zoomReference({ kind: 'task', workspaceId: workspace.id, taskId }));
  if (editing) return <WorkItemForm workspaceId={workspace.id} item={work} onClose={() => setEditing(false)} onSaved={async () => { await onChanged(); setEditing(false); }} headerAction={headerAction} />;
  return <>
    {starting && (item.reference?.kind === 'ISSUE'
      ? <IssueStartDialog workspaceId={workspace.id} repository={repository} number={Number(item.reference.key.split('#').at(-1))} title={work.title} onCancel={() => setStarting(false)} />
      : <StartItemDialog itemRef={`work:${work.id}`} title={work.title} allowEdit onCancel={() => setStarting(false)} onStart={(launch, send) => {
        setStarting(false);
        startEpicWork({ workspaceId: workspace.id, itemId: work.id, launch, send,
          draft: `Develop this work item: ${work.title}\n\nCall read_issue_context before starting to read this item's full context, linked work items, and its parent Epic, if any. Deliver only this work item.` });
      }} />)}
    <DetailHeader label={remote ? `Work item · on ${item.source === 'JIRA' ? 'Jira' : provider} ${remote.label}` : 'Work item'}
      tabs={work.isEpic ? <EpicTabs source={<><LocalBadge /> Context</>} progress={workProgress(all, localEpicId(work.id))} work={workShown && !publishing}
        onWork={shown => { setWorkShown(shown); if (shown) onPublishing(false); }} /> : undefined}>
      {remote && <Button variant="ghost" size="icon-sm" className="pull-detail__icon-action" type="button" title={`Open ${remote.label}`} aria-label={`Open ${remote.label}`} onClick={() => openLink(remote)}>
        <ExternalLink size={16} aria-hidden="true" /></Button>}
      <Button variant="ghost" size="icon-sm" className="pull-detail__icon-action" type="button" title="Refresh" aria-label="Refresh" disabled={busy} onClick={() => { void onChanged().catch(cause => setError(errorMessage(cause))); }}>
        <RefreshIcon /></Button>
      {(open || work.isEpic) && <button className="work-items__header-action" type="button" aria-label={work.isEpic ? 'Unmark as Epic' : 'Mark as Epic'} aria-pressed={work.isEpic}
        title={!work.isEpic && work.epicId ? 'Remove this item from its Epic before marking it as an Epic.' : work.isEpic ? 'Unmark as Epic' : 'Mark as Epic'}
        disabled={busy || (!work.isEpic && !!work.epicId)} onClick={() => {
          if (work.isEpic) unmark.request(workspace.id, localEpicId(work.id), () => { void toggleEpic(); });
          else void toggleEpic();
        }}><Flag size={14} aria-hidden="true" />{work.isEpic ? 'Epic' : 'Mark as Epic'}</button>}
      {canPublish && <button className="work-items__header-action" type="button" aria-expanded={publishing} onClick={() => { setWorkShown(false); onPublishing(!publishing); }}><Upload size={14} aria-hidden="true" />Push to remote…</button>}
      {canStart && <Button size="sm" className="pull-detail__review-action" type="button" onClick={onStart}><Play size={14} aria-hidden="true" />Start development</Button>}
      {task && <button className="work-items__header-action" type="button" onClick={onViewTask}><ListTodo size={14} aria-hidden="true" />View task</button>}
      {work.state !== 'DONE' && <button className="work-items__header-action" type="button" disabled={busy} onClick={() => void decide({ action: 'FINISH', detail: FINISHED_BY_USER })}>
        <CircleCheck size={14} aria-hidden="true" />Mark finished</button>}
      {headerAction}
    </DetailHeader>
    {error && <div className="pull-detail__error" role="alert">{error}</div>}
    {work.isEpic && workShown && !publishing
      ? <div className="pull-detail__body">
        <EpicWork epic={work} workspaceId={workspace.id} repository={repository} work={all} onShowSource={() => setWorkShown(false)} />
      </div>
      : <div className="pull-detail__body">
      <div className="pr-overview work-items__overview">
        <section className="pr-overview__summary">
          <div className="pr-overview__title">
            <h1>{item.title}</h1>
            {open && <button type="button" title="Edit title and context" aria-label="Edit title and context" onClick={() => setEditing(true)}><Pencil size={16} aria-hidden="true" /></button>}
          </div>
          <div className="pr-overview__branches">
            <span className={`pr-state${STATE[work.state].pill}`}><StateIcon state={work.state} size={16} /> {STATE[work.state].label}</span>
            <LocalBadge />
            <span>created {relativeTime(work.createdAt)}</span>
            <span>· {settledWord(work)}</span>
          </div>
        </section>
        <div className="pr-overview__rule" />
        <div className="pr-meta">
          <span><small>Visibility</small>{remote
            ? <>Local + <SourceIcon source={GOAL_SOURCES[remote.kind]} size={14} />{remote.kind === 'JIRA' ? 'Jira' : provider} {remote.label}</>
            : <><LockKeyhole size={14} aria-hidden="true" />Local only</>}</span>
          <span><small>Kind</small>{KIND_LABELS[work.kind]}</span>
          <label className={`pr-meta__chip issue-type-chip${work.priority === 'HIGH' ? ' is-high' : ''}`}><small>Priority</small>
            <select aria-label="Priority" value={work.priority} disabled={busy} onChange={event => void decide({ action: 'PRIORITIZE', detail: '', priority: event.target.value as WorkItemPriority })}>
              {Object.entries(PRIORITY).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
          <label className="pr-meta__chip issue-type-chip"><small>Done when</small>
            <select aria-label="Done when" value={work.completionRule} disabled={busy || !open} onChange={event => void decide({ action: 'EDIT', detail: '', completionRule: event.target.value as CompletionRule })}>
              {Object.entries(RULE).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </select>
          </label>
        </div>
        {publishing && canPublish && <PublishWorkItem workspace={workspace} item={work} onChanged={onChanged} onClose={() => onPublishing(false)} />}
        <div className="work-items__cards">
          <article className="pr-card pr-description">
            <header className="pr-card__header">
              <strong>Context</strong><span>· edited {relativeTime(work.updatedAt)}</span>
              {open && <div className="pr-card__menu"><Button variant="ghost" size="sm" type="button" className="work-items__quiet" title="Edit local context" onClick={() => setEditing(true)}>
                <Pencil size={14} aria-hidden="true" />Edit</Button></div>}
            </header>
            <MarkdownBody body={item.description || 'No description yet.'} repository={repository} />
            {item.source !== 'LOCAL' && work.acceptanceCriteria && work.acceptanceCriteria !== item.description && <>
              <h3 className="work-items__subhead">Local context and acceptance criteria</h3>
              <MarkdownBody body={work.acceptanceCriteria} repository={repository} />
            </>}
            <WorkItemContextLinks work={work} catalog={catalog} onChanged={onChanged} />
            <footer className="work-items__card-foot"><LockKeyhole size={12} aria-hidden="true" />{remote
              ? `Pushed to ${remote.kind === 'JIRA' ? 'Jira as' : `${provider} as issue`} ${remote.label}. Local history and task conversations stay local.`
              : 'Private local work. Development can deliver a pull request without creating an issue or ticket.'}</footer>
          </article>
          <LinkedWork work={work} onChanged={onChanged} />
          {remote && (remote.kind === 'ISSUE' || remote.kind === 'JIRA')
            && <CloseRuleCard work={work} source={{ kind: remote.kind, label: remote.label }} onChanged={onChanged} />}
          {/* Linked pull requests and tasks list themselves above; this card keeps the start, the source, the Epic and what it waits on. */}
          {(development.length === 0 || remote || epic !== null && progress !== null || blockers.length > 0) && <article className="pr-card">
            <header className="pr-card__header">
              <strong>Development</strong>
              {development.length === 0 && <span>· not started</span>}
            </header>
            {development.length === 0 && <div className="work-items__dev-row is-empty">
              <span>No task yet. An agent reads this context and can deliver a pull request without creating an issue or ticket.</span>
              {canStart && <button type="button" className="work-items__plain" onClick={onStart}>Start development</button>}
            </div>}
            {work.links.filter(link => link.kind === 'ISSUE' || link.kind === 'JIRA').map(link => <div className="work-items__dev-row" key={`${link.kind}:${link.key}`}>
              <SourceIcon source={GOAL_SOURCES[link.kind]} size={16} tinted ended={link.state === 'MERGED' ? 'merged' : null} />
              <span><button type="button" className="work-items__link" onClick={() => openLink(link)}>{link.title}</button><span className="card-key">{link.label}</span>
                <small>{link.kind === 'ISSUE' ? `${provider} issue` : LINK_KIND[link.kind]}</small></span>
              <Pill tone={LINK_TONE[link.state]} className="is-square">{link.status}</Pill>
            </div>)}
            {epic !== null && progress !== null && <div className="work-items__dev-row">
              <Flag size={16} aria-hidden="true" />
              <span><small>Epic</small><button type="button" className="work-items__link" onClick={onOpenEpic}>{epic.title}</button></span>
              <span className="work-items__progress">
                <span className="epic-progress" aria-hidden="true"><span className="is-done" style={{ width: progressWidths(progress).finished }} /></span>
                {progress.finished} of {progress.total} done
              </span>
            </div>}
            {blockers.length > 0 && <div className="work-items__dev-row">
              <Link2 size={16} aria-hidden="true" />
              <span><small>Waiting on</small>{blockers.join(', ')}</span>
            </div>}
          </article>}
          <details className="work-items__history" open>
            <summary><ChevronRight size={14} aria-hidden="true" />History<span>{work.history.length}</span></summary>
            <div className="pr-timeline">
              {work.history.toReversed().map(event => {
                const [words, Icon, tone] = EVENTS[event.action] ?? [`${event.action.charAt(0)}${event.action.slice(1).toLowerCase().replaceAll('_', ' ')}`, CircleDot, ''];
                const canned = event.detail === CLOSED_BY_USER || event.detail === FINISHED_BY_USER || event.detail === REOPENED_BY_USER;
                // Creation wraps the original Markdown in labels; keep them outside its headings, lists and code fences.
                const detail = event.action === 'CREATED'
                  ? event.detail.replace(/^(Work item accepted: [\s\S]*?)\nSuccess: ([\s\S]*)\n(Completion: [^\n]+)$/, '$1\n\nSuccess:\n\n$2\n\n$3') : event.detail;
                return <div className="pr-event work-items__event" key={event.operationId}>
                  <span className={`issues-event-marker${tone}`}><Icon size={14} aria-hidden="true" /></span>
                  <div>
                    {words} <time>· {relativeTime(event.at)}</time>
                    {detail && !canned && <MarkdownBody className="work-items__event-detail" body={detail} repository={repository} />}
                  </div>
                </div>;
              })}
            </div>
          </details>
          <div className="pr-description-editor__actions work-items__actions">
            {open
              ? <button type="button" disabled={busy} onClick={() => void decide({ action: 'DROP', detail: CLOSED_BY_USER })}><CircleX size={14} aria-hidden="true" />Close locally</button>
              : <button type="button" disabled={busy} onClick={() => void decide({ action: 'REOPEN', detail: REOPENED_BY_USER })}><RotateCcw size={14} aria-hidden="true" />Reopen local work</button>}
          </div>
        </div>
      </div>
    </div>}
    {unmark.dialog}
  </>;
}

function PublishWorkItem({ workspace, item, onChanged, onClose }: { workspace: WorkspaceDto; item: WorkItemDto; onChanged: () => Promise<void>; onClose: () => void }) {
  const [source, setSource] = useState<'ISSUE' | 'JIRA'>(() => item.links.some(link => link.kind === 'ISSUE') ? 'JIRA' : 'ISSUE');
  const provider = useProviderName();
  const [connections, setConnections] = useState<JiraConnection[]>([]);
  const [site, setSite] = useState('');
  const [project, setProject] = useState('');
  const [types, setTypes] = useState<{ id: string; name: string }[]>([]);
  const [type, setType] = useState('');
  const [key, setKey] = useState('');
  const { busy, error, setError, run } = useAsyncAction();
  useEffect(() => { void window.bridge.listJiraConnections().then(setConnections).catch(cause => setError(errorMessage(cause))); }, [setError]);
  const [connectionId, cloudId] = site.split('/');
  const pending = item.history.some(event => event.action === 'PUBLISH_STARTED' && !item.history.some(done => done.operationId === `${event.operationId}:settled`));
  const already = item.links.some(link => link.kind === source);
  const destination: Publication = { source, expectedRevision: item.revision, ...(source === 'JIRA' ? { connectionId, cloudId, project, issueTypeId: type } : {}) };
  const loadTypes = () => run(async () => {
    const values = await window.bridge.workItemJiraTypes(workspace.id, connectionId, cloudId, project); setTypes(values); setType(values[0]?.id ?? '');
  });
  const publish = (reconcile: boolean) => run(async () => {
    try {
      if (reconcile) await window.bridge.reconcileWorkItem(workspace.id, item.id, destination, key.trim());
      else await window.bridge.publishWorkItem(workspace.id, item.id, destination);
      await onChanged();
      window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspace.id }));
      onClose();
    }
    catch (cause) { setError(errorMessage(cause)); await onChanged().catch(() => {}); }
  });
  const destinations = [['ISSUE', `${provider} issue`, `${workspace.monitoredOwner}/${workspace.monitoredRepo}`, 'issue'], ['JIRA', 'Jira ticket', 'A connected Jira site', 'jira']] as const;
  return <article className="pr-card work-items__publish" aria-label={`Push to ${provider} or Jira`}>
    <header className="pr-card__header">
      <Upload size={16} aria-hidden="true" /><strong>Push to {provider} or Jira</strong>
      <div className="pr-card__menu"><Button variant="ghost" size="sm" type="button" className="work-items__quiet" title="Cancel" aria-label={`Close Push to ${provider} or Jira`} onClick={onClose}><X size={16} aria-hidden="true" /></Button></div>
    </header>
    <div className="work-items__publish-body">
      <p>Push this work item to {provider} as an issue or to Jira as a ticket. It stays in Local, linked to the remote copy; the title and context become visible to people with
        access to the destination. Task conversations and local history stay local.</p>
      <div className="work-items__dests">
        {destinations.map(([value, label, sub, icon]) => <button key={value} type="button" aria-pressed={source === value} disabled={busy} onClick={() => setSource(value)}>
          <span><SourceIcon source={icon} size={14} tinted />{label}</span><small>{sub}</small>
        </button>)}
      </div>
      {source === 'JIRA' && <div className="work-items__fields">
        <label className="is-wide">Site<select value={site} disabled={busy} onChange={event => { setSite(event.target.value); setTypes([]); setType(''); }}>
          <option value="">Choose a connected Jira site</option>
          {connections.filter(value => value.state === 'connected').flatMap(connection => connection.sites.map(value =>
            <option key={`${connection.id}/${value.id}`} value={`${connection.id}/${value.id}`}>{value.name} · {connection.account?.displayName}</option>))}
        </select></label>
        <label>Project key<input value={project} disabled={busy} placeholder="ENG" onChange={event => { setProject(event.target.value.toUpperCase()); setTypes([]); setType(''); }} /></label>
        {types.length > 0
          ? <label>Work type<select value={type} disabled={busy} onChange={event => setType(event.target.value)}>{types.map(value => <option key={value.id} value={value.id}>{value.name}</option>)}</select></label>
          : <button type="button" className="work-items__plain" disabled={busy || !site || !project} onClick={() => void loadTypes()}>Load work types</button>}
      </div>}
      <div className="work-items__preview">
        <small>Preview</small>
        <strong>{item.title}</strong>
        <MarkdownBody body={item.acceptanceCriteria || 'No description.'} repository={`${workspace.monitoredOwner}/${workspace.monitoredRepo}`} />
      </div>
      {already && <p>This item already has a {source === 'JIRA' ? 'Jira' : provider} source.</p>}
      {pending && <p role="alert">The previous publication may have succeeded. Find the existing issue or ticket and link it below; Shifting will not create another copy.</p>}
      {error && <div className="issues-error" role="alert">{error}</div>}
      <div className="pr-description-editor__actions work-items__publish-actions">
        <button type="button" className="is-primary" disabled={busy || already || pending || (source === 'JIRA' && !type)} onClick={() => void publish(false)}>
          {busy ? 'Working…' : source === 'ISSUE' ? `Create ${provider} issue` : 'Create Jira ticket'}
        </button>
        <button type="button" disabled={busy} onClick={onClose}>Cancel</button>
        <span>or link existing</span>
        <input aria-label={source === 'ISSUE' ? 'Issue number in this repository' : 'Ticket key on the selected site'} placeholder={source === 'ISSUE' ? 'Issue #' : 'ENG-123'}
          value={key} onChange={event => setKey(event.target.value)} />
        <button type="button" disabled={busy || already || !key.trim() || (source === 'JIRA' && !site)} onClick={() => void publish(true)}><Link2 size={14} aria-hidden="true" />Link</button>
      </div>
    </div>
  </article>;
}
