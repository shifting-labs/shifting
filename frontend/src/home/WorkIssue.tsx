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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { errorMessage } from '../errorMessage';
import { DetailNone, DetailSection } from '../pulls/DetailSection';
import MarkdownBody from '../pulls/MarkdownBody';
import { displayActor } from '../pulls/model';
import { groupTimelineActivities } from '../pulls/PullOverview';
import type { AgendaTargetDto, IssueStandingDto, RepositoryMetadataDto, WorkspaceIssueDetailDto, WorkspaceIssueTimelineEventDto } from '../types';
import { LinkedPullRequests, useIssueMetadata } from '../workspaces/IssueDetails';
import { notifyIssueDevelopmentChanged } from '../workspaces/issueDevelopment';
import type { Issue } from '../workspaces/IssueRow';
import { CLOSED_STATUS, IssueStatus, statusCloses, storedStatus } from '../workspaces/IssueStatus';
import { detailIsBehind, issueActivities, IssueEvents, loadWorkspaceIssueDetail, previewedIssue } from '../workspaces/WorkspaceIssuesScreen';
import { issueAttentionKey } from './attention';
import { Fold, Folds } from './Folds';
import { Scoped } from './pullFiles';
import { recordAttentionAction } from './useAttentionVisit';
import { AboutText, EVENTS_SHOWN } from './WorkPull';
import { Said, WorkReply } from './WorkReply';
import '../css/pulls.css';
import '../css/issues.css';
import '../css/home-cards.css';

/** An issue, and whether its server alone has it: one that is closed, or of a repository nobody watches here, is not stored. */
type Read = { issue: Issue; readOnly: boolean; closed: boolean };

async function readIssue(repo: string, number: number, workspaceId: string | null): Promise<Read> {
  const stored = workspaceId === null ? null : await window.bridge.fetchWorkspaceIssue(workspaceId, number);
  if (stored !== null) return { issue: stored, readOnly: false, closed: false };
  const [owner, name] = repo.split('/');
  const issue = previewedIssue(await (workspaceId === null ? window.bridge.fetchGitHubIssuePreview(owner, name, number) : window.bridge.fetchWorkspaceIssuePreview(workspaceId, number)), number);
  return { issue, readOnly: true, closed: issue.state.toLowerCase() === 'closed' };
}

/** The issue and its events as they are stored, read again from the server once when the issue is ahead of them. */
function useIssue(repo: string, number: number, workspaceId: string | null, version: string) {
  const [read, setRead] = useState<Read | null>(null);
  const [detail, setDetail] = useState<WorkspaceIssueDetailDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [again, setAgain] = useState({ fresh: false });
  // A read that left before a change here would take the change back, so it is dropped; each change reads again.
  const changes = useRef(0);
  useEffect(() => {
    let current = true;
    const before = changes.current;
    const dropped = () => !current || changes.current !== before;
    setError(null);
    void (async () => {
      try {
        const found = await readIssue(repo, number, workspaceId);
        if (dropped()) return;
        setRead(found);
        if (workspaceId === null) return;
        const stored = await loadWorkspaceIssueDetail(window.bridge, workspaceId, number, again.fresh);
        if (dropped()) return;
        setDetail(stored);
        if (again.fresh || !detailIsBehind(stored, found.issue.updatedAt)) return;
        const latest = await window.bridge.refreshWorkspaceIssueDetail(workspaceId, number);
        if (!dropped()) setDetail(latest);
      }
      catch (cause) { if (current) setError(errorMessage(cause)); }
    })();
    return () => { current = false; };
  }, [repo, number, workspaceId, version, again]);
  const change = (next: { issue?: Partial<Issue>; standing?: IssueStandingDto; event?: WorkspaceIssueTimelineEventDto }) => {
    changes.current++;
    if (next.issue !== undefined) setRead(now => now === null ? now : { ...now, issue: { ...now.issue, ...next.issue } });
    setDetail(now => now === null ? now : { ...now, standing: next.standing ?? now.standing, timeline: next.event === undefined ? now.timeline : [...now.timeline, next.event] });
    setAgain({ fresh: false });
  };
  return { read, detail, error, change, reload: (fresh: boolean) => setAgain({ fresh }) };
}

type Props = {
  repo: string;
  number: number;
  /** Null for an issue of a repository nobody watches here, which can only be read. */
  workspaceId: string | null;
  /** When the list last saw it change. */
  version: string;
  viewer: string | null;
  /** The button that starts its task, while there is none. */
  start: ReactNode;
  /** What else it is made of, and the pull requests among that, as "owner/repo#number". */
  links: ReactNode;
  listed: readonly string[];
  /** Its pull request, with the step that is next. */
  children: ReactNode;
  onSent: () => void;
};

/** An issue beside the list: where it stands, what it says, its newest comment with the box that answers, and what its page has beside it. */
export default function WorkIssue(props: Props) {
  return <Scoped where={{ workspaceId: props.workspaceId ?? undefined }}><IssueParts {...props} /></Scoped>;
}

function IssueParts({ repo, number, workspaceId, version, viewer, start, links, listed, children, onSent }: Props) {
  const { read, detail, error, change, reload } = useIssue(repo, number, workspaceId, version);
  const [changing, setChanging] = useState(false);
  const [refused, setRefused] = useState<string | null>(null);
  const standing = detail?.standing ?? null;
  const status = standing?.status ?? (read?.closed === true ? CLOSED_STATUS : storedStatus(read?.issue.status));
  const closed = statusCloses(status);
  const setStatus = async (next: string, duplicateOf: number | null) => {
    if (workspaceId === null) return;
    setChanging(true);
    setRefused(null);
    try {
      const now = await window.bridge.updateWorkspaceIssueStatus(workspaceId, number, next, duplicateOf);
      recordAttentionAction(issueAttentionKey(repo, number, workspaceId), 'update');
      change({ standing: now });
      if (statusCloses(now.status) !== closed) notifyIssueDevelopmentChanged();
    }
    catch (cause) { setRefused(errorMessage(cause)); }
    finally { setChanging(false); }
  };
  // The pull request below keeps its place while the issue loads, so words being typed there stay.
  return <>
    <div className="mw-facts">
      {read !== null && <IssueStatus status={status} standing={standing} workspaceId={workspaceId ?? ''} number={number} busy={changing} onChange={(next, duplicateOf) => { void setStatus(next, duplicateOf); }} />}
      {!closed && start}
      {read !== null && <span>{read.issue.createdAt === '' ? `Updated ${relativeTime(read.issue.updatedAt, { style: 'long' })}` : `Opened ${relativeTime(read.issue.createdAt, { style: 'long' })}`}</span>}
    </div>
    {refused !== null && <p className="mw-error" role="alert">Could not update the issue. {refused}</p>}
    {error !== null ? <p className="mw-error" role="alert">{error} <Button variant="outline" size="sm" type="button" onClick={() => reload(false)}>Try again</Button></p>
      : read === null && <p className="mw-quiet" role="status">Loading…</p>}
    {children}
    {read !== null && <Parts {...{ repo, number, workspaceId, viewer, links, listed, onSent, detail, change, reload, setRefused }} {...read} />}
  </>;
}

/** The colors of the repository's labels, from what is stored. */
function useMetadata(workspaceId: string | null): RepositoryMetadataDto | null {
  const [metadata, setMetadata] = useState<RepositoryMetadataDto | null>(null);
  useEffect(() => {
    if (workspaceId === null) return;
    let current = true;
    void Promise.resolve().then(() => window.bridge.getWorkspaceMetadata(workspaceId)).then(found => { if (current) setMetadata(found); }, () => { /* The labels show without their colors. */ });
    return () => { current = false; };
  }, [workspaceId]);
  return metadata;
}

function Parts({ repo, number, workspaceId, viewer, links, listed, onSent, issue, readOnly, detail, change, reload, setRefused }: Omit<Props, 'version' | 'start' | 'children'> & Read
  & Pick<ReturnType<typeof useIssue>, 'detail' | 'change' | 'reload'> & { setRefused: (reason: string | null) => void }) {
  const metadata = useMetadata(workspaceId);
  const people = useIssueMetadata({ issue, repository: repo, workspaceId: workspaceId ?? '', readOnly, metadata, onChange: async (assignees, labels) => {
    if (workspaceId === null) return;
    setRefused(null);
    try {
      const saved = await window.bridge.updateWorkspaceIssueMetadata(workspaceId, number, assignees, labels);
      recordAttentionAction(issueAttentionKey(repo, number, workspaceId), 'update');
      change({ issue: { assignees: saved.assignees, labels: saved.labels } });
    }
    catch (cause) { setRefused(errorMessage(cause)); throw cause; }
  } });
  const activities = issueActivities(detail?.timeline ?? [], metadata);
  const item = `issue:${repo}#${number}`;
  return <>
    <div className="pull-details is-inline">
      <DetailSection title="About">
        {issue.body.trim() === '' ? <DetailNone>No description</DetailNone> : <AboutText><MarkdownBody body={issue.body} repository={repo} /></AboutText>}
      </DetailSection>
      {workspaceId !== null && !readOnly && <Comment {...{ repo, number, workspaceId, viewer, issue, activities }} onPosted={event => {
        // Words that only gave a command leave no comment.
        change(event.remoteId === null ? {} : { event });
        onSent();
      }} />}
      {workspaceId !== null ? <LinkedPullRequests title="Linked" issue={issue} repository={repo} workspaceId={workspaceId} standing={detail?.standing ?? null} own={null} listed={listed} onLinked={() => reload(true)}>{links}</LinkedPullRequests>
        : links !== null && <DetailSection title="Linked">{links}</DetailSection>}
      {people.labels}
      {/* An issue its server alone has is read without them. */}
      {!readOnly && people.assignees}
    </div>
    {workspaceId !== null && <Folds><Fold item={item} name="activity" label="Activity">{() => <Activity repo={repo} issue={issue} activities={activities} loading={detail === null} />}</Fold></Folds>}
  </>;
}

type Activities = ReturnType<typeof issueActivities>;

/** The last thing a person wrote on it, and the box that answers. */
function Comment({ repo, number, workspaceId, viewer, issue, activities, onPosted }: {
  repo: string;
  number: number;
  workspaceId: string;
  viewer: string | null;
  issue: Issue;
  activities: Activities;
  onPosted: (event: WorkspaceIssueTimelineEventDto) => void;
}) {
  const box = useRef<HTMLTextAreaElement>(null);
  const last = activities.findLast(each => each.eventType === 'commented' && !each.payload.actorBot && (each.body?.trim() ?? '') !== '');
  const who = last === undefined || last.actor.toLowerCase() === viewer?.toLowerCase() ? null : displayActor(last.actor);
  const target: AgendaTargetDto = { kind: 'ISSUE', repo, number, workspaceId, accountId: null, id: null, connectionId: null, cloudId: null };
  return <DetailSection title={last === undefined ? 'Comment' : 'Newest comment'}>
    {last !== undefined && <Said who={displayActor(last.actor)} avatarUrl={last.payload.actorAvatarUrl} at={last.timestamp} text={last.body?.trim() ?? ''} repo={repo} />}
    <WorkReply id={`reply:my-work:issue:${repo}#${number}`} label={who === null ? 'Write a comment' : `Reply to ${who}`} placeholder={who === null ? 'Write a comment' : `Reply to ${who}`} submit="Comment"
      target={target} place={issue.htmlUrl.includes('github.com') ? 'GitHub' : 'the issue'} viewer={viewer} inputRef={box} post={async text => {
        const created = await window.bridge.commentWorkspaceIssue(workspaceId, number, text);
        recordAttentionAction(issueAttentionKey(repo, number, workspaceId), 'comment');
        onPosted(created);
      }} />
  </DetailSection>;
}

/** What happened on it, as its page draws it. */
function Activity({ repo, issue, activities, loading }: { repo: string; issue: Issue; activities: Activities; loading: boolean }) {
  const [limit, setLimit] = useState(EVENTS_SHOWN);
  const groups = groupTimelineActivities(activities);
  if (groups.length === 0) return <p className="home-fold__note">{loading ? 'Reading what happened…' : 'Nothing happened yet.'}</p>;
  const earlier = groups.length - Math.min(limit, groups.length);
  return <>
    {earlier > 0 && <Button variant="ghost" size="sm" type="button" className="home-fold__more" onClick={() => setLimit(size => size + 24)}>Show {earlier} earlier</Button>}
    <div className="pr-timeline"><IssueEvents groups={groups.slice(-limit)} issue={issue} repository={repo} /></div>
  </>;
}
