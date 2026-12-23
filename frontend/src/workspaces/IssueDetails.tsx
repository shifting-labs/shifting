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
import { LabelChip, nearestLabelColor, WORK_INPUT_ICONS } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { CircleDot, Plus, X } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { epicLink, findWorkItem } from '../agents/WorkItemPrompt';
import Avatar from '../Avatar';
import { errorMessage } from '../errorMessage';
import { openGitHubReference, parseGitHubReference, zoomReference } from '../githubReference';
import { DetailNone, DetailSection, DetailTool } from '../pulls/DetailSection';
import { closesLine, NumberForm, Tasks, type PullWork } from '../pulls/PullDetails';
import { MetadataPicker, toggleSelection } from '../pulls/PullMetadata';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { usePullRequestBridge } from '../pulls/PullRequestWorkspace';
import type { IssueStandingDto, LinkedIssueDto, RepoLabelDto, RepositoryMetadataDto, RepoUserDto, WorkspaceIssueTypeDto } from '../types';
import UserAvatar from '../UserAvatar';
import { GOALS_CHANGED } from '../workitems/changes';
import type { UnifiedWorkItem, WorkItemContextLink } from '../workitems/contracts';
import { summarize } from '../workitems/model';
import { openContextLink } from '../workitems/open';
import { epicWork } from './epics';
import type { Issue } from './IssueRow';
import { IssueMark } from './IssueStatus';

export type IssuePerson = { login: string; avatarUrl: string | null };
/** A work item tied to the issue; `trackedWork` is the tracked work that holds the link, which is the other one where the issue is not tracked itself. */
type IssueLink = { link: Pick<WorkItemContextLink, 'id' | 'targetId' | 'source' | 'title' | 'status' | 'reference'>; trackedWork: UnifiedWorkItem; targetId: string };

const repositoryName = (repo: string): string => repo.slice(repo.lastIndexOf('/') + 1);
const colorOf = (color?: string | null): string => `var(--label-${nearestLabelColor(color)})`;

const ticketOrIssue = (reference: UnifiedWorkItem['reference']): WorkItemContextLink['reference'] =>
  reference?.kind === 'ISSUE' || reference?.kind === 'JIRA' ? { kind: reference.kind, key: reference.key, label: reference.label } : null;

/** The issue's own tracked work, the Epic that holds it and the work it is tied to, all from local reads. */
function useIssueWork(workspaceId: string, repository: string, issue: Issue) {
  const [read, setRead] = useState<{ items: UnifiedWorkItem[]; links: IssueLink[] }>({ items: [], links: [] });
  const key = `${repository}#${issue.number}`.toLowerCase();
  const identity = issue.epicId;
  useEffect(() => {
    let live = true;
    const load = async () => {
      const items = await window.bridge.listUnifiedWorkItems(workspaceId, true);
      const own = items.find(item => item.work !== null && item.reference?.kind === 'ISSUE' && item.reference.key.toLowerCase() === key);
      const from = own?.work == null || own.work.contextLinks.length === 0 ? [] : await window.bridge.listWorkItemContextLinks(workspaceId, own.work.id);
      const to = items.flatMap(item => item === own ? [] : (item.work?.contextLinks ?? []).filter(link => link.targetId === own?.id || (identity !== '' && link.targetId === identity))
        .map(link => ({ link: { id: item.id, targetId: item.id, source: item.source, title: item.title, status: item.status, reference: ticketOrIssue(item.reference) }, trackedWork: item, targetId: link.targetId })));
      if (live) setRead({ items, links: [...own === undefined ? [] : from.map(link => ({ link, trackedWork: own, targetId: link.targetId })), ...to.filter(entry => !from.some(link => link.id === entry.link.id))] });
    };
    const changed = (event: Event) => { if ((event as CustomEvent<string>).detail === workspaceId) void load().catch(() => {}); };
    void load().catch(() => {});
    window.addEventListener(GOALS_CHANGED, changed);
    return () => { live = false; window.removeEventListener(GOALS_CHANGED, changed); };
  }, [workspaceId, key, identity]);
  const own = read.items.find(item => item.work !== null && item.reference?.kind === 'ISSUE' && item.reference.key.toLowerCase() === key) ?? null;
  const epic = own === null ? null : findWorkItem(read.items, { itemId: own.id })?.epic ?? null;
  const epicId = own?.work?.epicId;
  const progress = epicId == null ? null : summarize({ items: epicWork(read.items.flatMap(item => item.work === null ? [] : [item.work]), epicId) });
  return { ...read, own, epic, progress };
}

/** Who and what an issue is for, each with its picker. One picker is open at a time, and a click in it saves. */
export function useIssueMetadata({ issue, repository, workspaceId, readOnly, metadata, onChange }: {
  issue: Issue;
  repository: string;
  workspaceId: string;
  readOnly: boolean;
  metadata: RepositoryMetadataDto | null;
  onChange: (assignees: string[], labels: string[]) => Promise<void>;
}): { assignees: ReactNode; labels: ReactNode } {
  const [open, setOpen] = useState<'assignees' | 'labels' | null>(null);
  const [users, setUsers] = useState<RepoUserDto[]>([]);
  const [labels, setLabels] = useState<RepoLabelDto[]>([]);
  const [loading, setLoading] = useState(false);
  const [updating, setUpdating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const root = usePopoverDismiss(() => setOpen(null), false, open !== null);
  const colors = Object.fromEntries((metadata?.labels ?? []).map(label => [label.name, label.color]));
  const toggle = (kind: 'assignees' | 'labels') => {
    setQuery('');
    setError(null);
    setOpen(current => current === kind ? null : kind);
    if (loading || (kind === 'labels' ? labels.length > 0 : users.length > 0)) return;
    setLoading(true);
    void (kind === 'labels' ? window.bridge.fetchRepoLabels(repository).then(setLabels) : window.bridge.fetchRepoUsers(repository, workspaceId).then(setUsers))
      .catch(failure => setError(errorMessage(failure))).finally(() => setLoading(false));
  };
  const save = async (nextAssignees: string[], nextLabels: string[]) => {
    setUpdating(true);
    try { await onChange(nextAssignees, nextLabels); setOpen(null); }
    catch { /* The page shows the server's permission or validation message. */ }
    finally { setUpdating(false); }
  };
  const opener = (kind: 'assignees' | 'labels') => ({ disabled: updating, 'aria-expanded': open === kind, 'aria-haspopup': 'listbox' as const, onClick: () => toggle(kind) });
  const search = query.trim().toLowerCase();
  const chosen = new Set(issue.labels.map(label => label.toLowerCase()));
  const picker = { query, setQuery, loading, updating };
  const failed = (kind: 'assignees' | 'labels') => error !== null && open === kind && <div className="pull-details__error" role="alert">Could not load the choices. {error}</div>;
  return {
    assignees: <div className="pull-details__picker" ref={open === 'assignees' ? root : undefined}>
      <DetailSection title="Assignees" tools={!readOnly && <DetailTool label="Add assignees" icon={Plus} {...opener('assignees')} />}>
        {issue.assignees.length === 0 && <DetailNone />}
        {issue.assignees.map(login => <div key={login} className="pull-details__row"><Avatar login={login} size={20} /><span className="pull-details__name">{login}</span></div>)}
        {failed('assignees')}
      </DetailSection>
      {open === 'assignees' && <MetadataPicker {...picker} ariaLabel="assignees" placeholder="Search users..." loadingText="Loading repository users…" emptyText="No users found"
        options={issueAssigneeOptions(issue.assignees, users).filter(user => user.login.toLowerCase().includes(search))}
        onToggle={option => { void save(toggleSelection(issue.assignees, option.key), issue.labels); }} />}
    </div>,
    labels: <div className="pull-details__picker" ref={open === 'labels' ? root : undefined}>
      <DetailSection title="Labels" tools={!readOnly && <DetailTool label="Add labels" icon={Plus} {...opener('labels')} />}>
        {issue.labels.length === 0 ? <DetailNone /> : <div className="pull-details__labels">{issue.labels.map(label => <LabelChip key={label} size="sm" color={nearestLabelColor(colors[label])}>{label}</LabelChip>)}</div>}
        {failed('labels')}
      </DetailSection>
      {open === 'labels' && <MetadataPicker {...picker} ariaLabel="labels" placeholder="Search labels..." loadingText="Loading repository labels…" emptyText="No labels found"
        options={labels.filter(label => label.name.toLowerCase().includes(search)).map(label => ({ key: label.name, label: label.name, color: colorOf(label.color), selected: chosen.has(label.name.toLowerCase()) }))}
        onToggle={option => { void save(issue.assignees, toggleSelection(issue.labels, option.key)); }} />}
    </div>,
  };
}

/** An issue's details, beside its page as a pull request's are: who it is for, its task, and what it is tied to. */
export default function IssueDetails({ issue, repository, workspaceId, readOnly, standing, participants, metadata, issueType, work, over, onMetadataChange, onTypeChange, onLinked }: {
  issue: Issue;
  repository: string;
  workspaceId: string;
  /** The issue is not among the workspace's stored ones, so only its server can change it. */
  readOnly: boolean;
  standing: IssueStandingDto | null;
  participants: IssuePerson[];
  metadata: RepositoryMetadataDto | null;
  issueType: WorkspaceIssueTypeDto | null;
  work: Pick<PullWork, 'tasks' | 'start' | 'notes'>;
  over: boolean;
  onMetadataChange: (assignees: string[], labels: string[]) => Promise<void>;
  onTypeChange: (type: string | null) => Promise<void>;
  /** After a pull request is linked, so the issue is read again. */
  onLinked: () => void;
}): React.JSX.Element {
  const people = useIssueMetadata({ issue, repository, workspaceId, readOnly, metadata, onChange: onMetadataChange });
  const tied = useIssueWork(workspaceId, repository, issue);
  return <aside className={`pull-details${over ? ' is-over' : ''}`} aria-label="Details">
    {people.assignees}
    <DetailSection title="Participants" count={participants.length > 0 ? String(participants.length) : undefined}>
      {participants.length === 0 ? <DetailNone /> : <div className="pull-details__faces">{participants.map(person => <UserAvatar key={person.login} login={person.login} avatarUrl={person.avatarUrl} size={24} />)}</div>}
    </DetailSection>
    <Tasks work={work} />
    {people.labels}
    <LinkedWorkItems tied={tied} issue={issue} workspaceId={workspaceId} repository={repository} standing={standing} />
    <LinkedPullRequests issue={issue} repository={repository} workspaceId={workspaceId} standing={standing} own={tied.own} onLinked={onLinked} />
    <DetailSection title="Properties">
      <dl className="pull-details__props">
        {!readOnly && <><dt>Type</dt><dd><IssueTypeSelect issueType={issueType} onChange={onTypeChange} /></dd></>}
        <dt>Milestone</dt><dd>{standing?.milestone ?? <span className="pull-details__none">None</span>}</dd>
        {tied.epic !== null && <><dt>Epic</dt><dd><button type="button" className="pull-details__value" title={`Open Epic: ${tied.epic.title}`} onClick={() => {
          const link = tied.epic === null ? null : epicLink(workspaceId, tied.epic);
          if (link !== null) zoomReference(link.target);
        }}><span className="pull-details__name">{tied.epic.title}</span>{tied.progress !== null && tied.progress.total > 0 && <small>{tied.progress.finished}/{tied.progress.total}</small>}</button></dd></>}
        {issue.createdAt !== '' && <><dt>Created</dt><dd><time dateTime={issue.createdAt} title={issue.createdAt}>{relativeTime(issue.createdAt)}</time></dd></>}
        <dt>Updated</dt><dd><time dateTime={issue.updatedAt} title={issue.updatedAt}>{relativeTime(issue.updatedAt)}</time></dd>
      </dl>
    </DetailSection>
  </aside>;
}

/** Opens a linked issue in the app: one of this workspace's repository as the page, another as its link does. */
export function openLinkedIssue(issue: LinkedIssueDto, workspaceId: string, repository: string): void {
  if (issue.repository.toLowerCase() === repository.toLowerCase()) { zoomReference({ kind: 'issue', workspaceId, repo: repository, number: issue.number }); return; }
  const reference = parseGitHubReference(issue.url);
  if (reference !== null) void openGitHubReference(reference);
  else void window.bridge.openInAppBrowser(issue.url);
}

/** The work the issue is tied to: its sub-issues, then the local items, issues and tickets linked to it in Shifting. */
function LinkedWorkItems({ tied, issue, workspaceId, repository, standing }: {
  tied: ReturnType<typeof useIssueWork>;
  issue: Issue;
  workspaceId: string;
  repository: string;
  standing: IssueStandingDto | null;
}) {
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const root = usePopoverDismiss(() => setAdding(false), false, adding);
  const children = standing?.children ?? [];
  const change = async (write: () => Promise<unknown>) => {
    setBusy(true);
    setError(null);
    try {
      await write();
      setAdding(false);
      window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: workspaceId }));
    }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setBusy(false); }
  };
  // A link is held by tracked work: the issue's own, or the other item's while the issue has none.
  const link = (item: UnifiedWorkItem) => change(async () => {
    const [on, target] = tied.own?.work != null ? [tied.own.work, item.id] : [item.work, issue.epicId];
    if (on !== null) await window.bridge.linkWorkItemContext(workspaceId, on.id, on.revision, target);
  });
  const unlink = ({ trackedWork, targetId }: IssueLink) => change(async () => {
    if (trackedWork.work !== null) await window.bridge.unlinkWorkItemContext(workspaceId, trackedWork.work.id, trackedWork.work.revision, targetId);
  });
  const canLink = tied.own !== null || issue.epicId !== '';
  return <div className="pull-details__picker" ref={adding ? root : undefined}>
    <DetailSection title="Linked work items" tools={canLink && <DetailTool label="Link a work item" icon={Plus} aria-expanded={adding} aria-haspopup="listbox" onClick={() => setAdding(value => !value)} />}>
      {children.map(child => <button key={child.url} type="button" className="pull-details__row is-tall" title={child.title} onClick={() => openLinkedIssue(child, workspaceId, repository)}>
        <IssueMark status={child.status} className="pull-details__state" />
        <span className="pull-details__name">{child.title}<small>{repositoryName(child.repository)} #{child.number} · {child.status.name}</small></span>
      </button>)}
      {tied.links.map(entry => <div key={entry.link.id} className="pull-details__linked">
        <button type="button" className="pull-details__row is-tall" title={entry.link.title} onClick={() => openContextLink(entry.link, workspaceId, tied.items)}>
          <SourceMark source={entry.link.source} />
          <span className="pull-details__name">{entry.link.title}<small>{entry.link.reference?.label ?? 'Local work item'} · {entry.link.status}</small></span>
        </button>
        <button type="button" className="pull-details__again" disabled={busy} title="Unlink (Shifting only)" aria-label={`Unlink ${entry.link.title}`} onClick={() => { void unlink(entry); }}><X aria-hidden="true" /></button>
      </div>)}
      {children.length === 0 && tied.links.length === 0 && <DetailNone />}
      {error !== null && <div className="pull-details__error" role="alert">{error}</div>}
    </DetailSection>
    {adding && <WorkItemPicker tied={tied} workspaceId={workspaceId} busy={busy} onPick={item => { void link(item); }} />}
  </div>;
}

function SourceMark({ source }: { source: UnifiedWorkItem['source'] }) {
  const kind = source === 'LOCAL' ? 'workitem' : source === 'JIRA' ? 'jira' : 'issue';
  const Icon = WORK_INPUT_ICONS[kind] ?? CircleDot;
  return <Icon className={`pull-details__state is-${kind}`} aria-hidden="true" />;
}

function WorkItemPicker({ tied, workspaceId, busy, onPick }: { tied: ReturnType<typeof useIssueWork>; workspaceId: string; busy: boolean; onPick: (item: UnifiedWorkItem) => void }) {
  const [query, setQuery] = useState('');
  const [every, setEvery] = useState<UnifiedWorkItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const tracked = tied.own !== null;
  useEffect(() => {
    if (!tracked) return;
    let live = true;
    void window.bridge.listUnifiedWorkItems(workspaceId).then(items => { if (live) setEvery(items); }, failure => { if (live) setError(errorMessage(failure)); });
    return () => { live = false; };
  }, [tracked, workspaceId]);
  const linked = new Set([tied.own?.id, ...tied.links.map(entry => entry.link.id)]);
  const search = query.trim().toLowerCase();
  // Until the issue is tracked itself, only tracked work can hold the link.
  const choices = (tracked ? every ?? [] : tied.items).filter(item => !linked.has(item.id) && `${item.title} ${item.reference?.label ?? ''}`.toLowerCase().includes(search));
  return <MetadataPicker ariaLabel="work items" placeholder="Search work items..." query={query} setQuery={setQuery} loading={tracked && every === null} updating={busy}
    loadingText={error ?? 'Loading work items…'} emptyText="No other work item matches"
    options={choices.slice(0, 50).map(item => ({ key: item.id, label: item.title, hint: [item.reference?.label, item.status].filter(Boolean).join(' · '), icon: <SourceMark source={item.source} />, selected: false }))}
    onToggle={option => { const item = choices.find(candidate => candidate.id === option.key); if (item) onPick(item); }} />;
}

const CLOSING = { draft: 'closes this issue', open: 'closes this issue', merged: 'closed this issue', closed: 'closed, not merged' } as const;

/** The pull requests that close the issue when they merge, then those its tracked work names. `children` are links of another kind under the same `title`. */
export function LinkedPullRequests({ issue, repository, workspaceId, standing, own, onLinked, title = 'Linked pull requests', listed = [], children }: {
  issue: Issue;
  repository: string;
  workspaceId: string;
  standing: IssueStandingDto | null;
  own: UnifiedWorkItem | null;
  onLinked: () => void;
  title?: string;
  /** The pull requests that show already, as "owner/repo#number". */
  listed?: readonly string[];
  children?: ReactNode;
}) {
  const bridge = usePullRequestBridge();
  const [adding, setAdding] = useState(false);
  const elsewhere = new Set(listed.map(key => key.toLowerCase()));
  const closing = (standing?.pullRequests ?? []).filter(pull => !elsewhere.has(`${pull.repository}#${pull.number}`.toLowerCase()));
  const named = (own?.work?.links ?? []).filter(link => link.kind === 'PULL_REQUEST' && !closing.some(pull => `${pull.repository}#${pull.number}`.toLowerCase() === link.key.toLowerCase()));
  const open = (repo: string, number: number) => zoomReference({ kind: 'pull', repo, number, ...repo.toLowerCase() === repository.toLowerCase() ? { workspaceId } : {} });
  const link = async (number: number) => {
    const { body } = await bridge.fetchPullRequestDetailByRef(repository, number);
    await bridge.updatePrDescription(repository, number, closesLine(body, issue.number));
    setAdding(false);
    onLinked();
  };
  return <DetailSection title={title} tools={<DetailTool label="Link a pull request" icon={Plus} aria-expanded={adding} onClick={() => setAdding(value => !value)} />}>
    {children}
    {closing.map(pull => <button key={pull.url} type="button" className="pull-details__row is-tall" title={pull.title} onClick={() => open(pull.repository, pull.number)}>
      <PullRequestStateIcon pullRequest={{ state: pull.state === 'draft' ? 'open' : pull.state, draft: pull.state === 'draft' }} size={16} className="pull-details__state" />
      <span className="pull-details__name">{pull.title}<small>{repositoryName(pull.repository)} #{pull.number} · {CLOSING[pull.state]}</small></span>
    </button>)}
    {named.map(item => {
      const split = item.key.lastIndexOf('#');
      const [repo, number] = [item.key.slice(0, split), Number(item.key.slice(split + 1))];
      return <button key={item.key} type="button" className="pull-details__row is-tall" title={item.title} onClick={() => open(repo, number)}>
        <PullRequestStateIcon pullRequest={item.state === 'MERGED' ? { state: 'merged', draft: false } : null} size={16} className="pull-details__state" />
        <span className="pull-details__name">{item.title}<small>{repositoryName(repo)} #{number} · {item.status}</small></span>
      </button>;
    })}
    {closing.length + named.length === 0 && !children && !adding && <DetailNone />}
    {adding && <NumberForm label="Pull request number" placeholder="Pull request number, such as 123" title={`Adds “Closes #${issue.number}” to its description`} onLink={link} onClose={() => setAdding(false)} />}
  </DetailSection>;
}

function IssueTypeSelect({ issueType, onChange }: { issueType: WorkspaceIssueTypeDto | null; onChange: (type: string | null) => Promise<void> }) {
  const [updating, setUpdating] = useState(false);
  const current = issueType?.current ?? '';
  const options = current !== '' && !issueType?.available.includes(current) ? [current, ...issueType?.available ?? []] : issueType?.available ?? [];
  const update = async (type: string) => {
    setUpdating(true);
    try { await onChange(type || null); }
    catch { /* The page shows the server's permission or validation message. */ }
    finally { setUpdating(false); }
  };
  return <span className="issue-type" data-type={current.toLowerCase() || undefined}>
    <select aria-label="Issue type" value={current} disabled={!issueType || updating} onChange={event => { void update(event.target.value); }}>
      <option value="">{issueType ? 'None' : 'Loading…'}</option>
      {options.map(type => <option value={type} key={type}>{type}</option>)}
    </select>
  </span>;
}

/** What the details say in one line, under the title, while they are put away. A pull request opens; the rest bring the details back. */
export function IssueChips({ issue, metadata, issueType, standing, workspaceId, repository, onDetails }: {
  issue: Issue;
  metadata: RepositoryMetadataDto | null;
  issueType: WorkspaceIssueTypeDto | null;
  standing: IssueStandingDto | null;
  workspaceId: string;
  repository: string;
  onDetails: () => void;
}) {
  const { assignees, labels } = issue;
  const color = metadata?.labels.find(label => label.name === labels[0])?.color;
  const some = (names: string[]) => names.length > 2 ? `${names[0]} +${names.length - 1}` : names.join(', ');
  return <div className="issue-chips">
    <button type="button" className="issue-chip" title="Assignees" onClick={onDetails}>{assignees.length > 0 && <Avatar login={assignees[0]} size={18} />}{some(assignees) || <small>Assignees</small>}</button>
    <button type="button" className="issue-chip" title="Labels" onClick={onDetails}>{labels.length > 0 && <i className="pr-meta__label-dot" style={{ background: colorOf(color) }} />}{some(labels) || <small>Labels</small>}</button>
    {issueType !== null && issueType.available.length > 0 && <button type="button" className="issue-chip" title="Type" onClick={onDetails}>{issueType.current ?? <small>Type</small>}</button>}
    {(standing?.pullRequests ?? []).slice(0, 2).map(pull => <button key={pull.url} type="button" className="issue-chip" title={pull.title}
      onClick={() => zoomReference({ kind: 'pull', repo: pull.repository, number: pull.number, ...pull.repository.toLowerCase() === repository.toLowerCase() ? { workspaceId } : {} })}>
      <PullRequestStateIcon pullRequest={{ state: pull.state === 'draft' ? 'open' : pull.state, draft: pull.state === 'draft' }} size={14} />#{pull.number}</button>)}
  </div>;
}

export function issueAssigneeOptions(assignees: string[], repoUsers: RepoUserDto[]) {
  const repositoryUsers = new Map(repoUsers.map(user => [user.login.toLowerCase(), user] as const));
  const selectedLogins = new Set(assignees.map(login => login.toLowerCase()));
  const selected = assignees.map(login => {
    const repositoryUser = repositoryUsers.get(login.toLowerCase());
    return { key: login, label: login, login, avatarUrl: repositoryUser?.avatarUrl ?? null, bot: repositoryUser?.bot ?? login.toLowerCase().endsWith('[bot]'), selected: true };
  });
  return [...selected, ...repoUsers.filter(user => !selectedLogins.has(user.login.toLowerCase()))
    .map(user => ({ key: user.login, label: user.login, login: user.login, avatarUrl: user.avatarUrl, bot: user.bot, selected: false }))];
}
