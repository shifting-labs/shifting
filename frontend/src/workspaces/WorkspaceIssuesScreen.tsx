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
import { Button, Prose } from '@shifting/ui/slate';
import { useAgentAvailability } from '../agents/availability';
import { CodeXml, ExternalLink, Flag, Link, LoaderCircle, Maximize2, Pin, PinOff, RefreshCw } from 'lucide-react';
import { useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { PageInTab, useZoom, ZoomActions, ZoomAsPage, ZoomScrim } from '../Zoom';
import { StartItemDialog } from '../agents/StartItemDialog';
import '../css/issues.css';
import { bringIssue } from '../agents/useOpenPages';
import { issueAttentionItem, issueAttentionKey, loadHandled } from '../home/attention';
import { setPinned, usePinnedItems } from '../home/pinned';
import { completeAttentionVisit, recordAttentionAction, useAttentionVisit } from '../home/useAttentionVisit';
import { SkeletonTimeline } from '../pulls/DetailSkeleton';
import MarkdownBody, { linkIssueNumbers } from '../pulls/MarkdownBody';
import { PullColumns, usePullDetails } from '../pulls/PullDetails';
import { ActivityLine, CardHeader, DiscussionComposer, groupTimelineActivities, onRails, type QuoteRequest } from '../pulls/PullOverview';
import { useProviderName } from '../pulls/PullRequestWorkspace';
import { useViewer } from '../pulls/useViewer';
import { reactionEmoji } from '../pulls/PullReactions';
import { useDevelopmentTask } from '../pulls/usePullWork';
import type { MentionCandidate } from '../pulls/useMentions';
import { zoomReference } from '../githubReference';
import { errorMessage } from '../errorMessage';
import RepoCrumb from '../RepoCrumb';
import { useRecentTouch } from '../recent/useRecentTouch';
import { relativeTime } from '@shifting/ui/relativeTime';
import { issueCard } from '../starred/StarButton';
import type {
  Bridge,
  GitHubIssuePreviewDto,
  IssueDevelopmentTaskDto,
  IssueStandingDto,
  PullReactionDto,
  RepositoryIssueSnapshotDto,
  RepositoryMetadataDto,
  WorkspaceIssueDetailDto,
  WorkspaceIssueTimelineEventDto,
  WorkspaceIssueTypeDto,
} from '../types';
import UserAvatar from '../UserAvatar';
import { openInPlace } from '../workListOpening';
import WorkHeader, { DetailsButton, useScrolled, type WorkChoice } from '../WorkHeader';
import { EpicTabs, workProgress } from './EpicTabs';
import { EpicWork } from './EpicView';
import { epicIdentity, startEpicWork, useWorkItems } from './epics';
import { notifyIssueDevelopmentChanged } from './issueDevelopment';
import IssueDetails, { IssueChips, openLinkedIssue, type IssuePerson } from './IssueDetails';
import { EpicBadge, type Issue } from './IssueRow';
import { CLOSED_STATUS, IssueMark, IssueStatus, statusCloses, storedStatus } from './IssueStatus';
import { useUnmarkEpic } from './useUnmarkEpic';

const PAGE_SIZE = 50;

type IssueDetailBridge = Pick<Bridge, 'fetchWorkspaceIssueDetail' | 'refreshWorkspaceIssueDetail'>;

export async function loadWorkspaceIssueDetail(
  bridge: IssueDetailBridge,
  workspaceId: string,
  issueNumber: number,
  refresh = false,
): Promise<WorkspaceIssueDetailDto> {
  const detail = refresh
    ? await bridge.refreshWorkspaceIssueDetail(workspaceId, issueNumber)
    : await bridge.fetchWorkspaceIssueDetail(workspaceId, issueNumber);
  return !refresh && detail.refreshedAt === null
    ? bridge.refreshWorkspaceIssueDetail(workspaceId, issueNumber)
    : detail;
}

/** Whether a stored detail is older than its issue, or was stored before it held where the issue stands. */
export function detailIsBehind(detail: Pick<WorkspaceIssueDetailDto, 'refreshedAt' | 'standing'>, updatedAt: string | undefined): boolean {
  return detail.standing === null || (updatedAt !== undefined && detail.refreshedAt !== null && Date.parse(detail.refreshedAt) < Date.parse(updatedAt));
}

/** An issue read from its server alone: nothing stores it, so it has no row of its own and its key is negative. */
export function previewedIssue(preview: GitHubIssuePreviewDto, number: number, commentCount = 0): Issue & { state: string } {
  if (preview.pullRequest) throw new Error('This reference is a pull request, not an issue.');
  return { ...preview, id: -number, number, epicId: '', assignees: [], commentCount, createdAt: '' };
}

export default function WorkspaceIssuesScreen({ workspaceId, repository, initialIssueNumber, onViewTask, onChanged, synced = 0, onClose, openOnWork = false }: {
  workspaceId: string;
  repository: string;
  initialIssueNumber: number | null;
  onViewTask?: (link: IssueDevelopmentTaskDto) => void;
  /** After the issue is closed or changed, so a list beside it can reread. */
  onChanged?: () => void;
  /** Counts the page's Syncs; each new one rereads the issue from its provider, as the zoom's own Refresh does. */
  synced?: number;
  /** Shows the issue over the current page rather than in another page's detail pane. */
  onClose?: () => void;
  /** Opened from the Epic drawer: an Epic shows its Work tab first. */
  openOnWork?: boolean;
}) {
  const availability = useAgentAvailability(workspaceId);
  const overlay = onClose !== undefined;
  const overlayRef = useRef<HTMLDivElement | null>(null);
  const close = useCallback(() => {
    if (initialIssueNumber !== null) void completeAttentionVisit(issueAttentionKey(repository, initialIssueNumber, workspaceId));
    onClose?.();
  }, [initialIssueNumber, onClose, repository, workspaceId]);
  const zoom = useZoom(close, overlay);
  const [snapshot, setSnapshot] = useState<RepositoryIssueSnapshotDto | null>(null);
  const [previewIssue, setPreviewIssue] = useState<(Issue & { state: string }) | null>(null);
  const [metadata, setMetadata] = useState<RepositoryMetadataDto | null>(null);
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [timeline, setTimeline] = useState<WorkspaceIssueTimelineEventDto[]>([]);
  const [issueType, setIssueType] = useState<WorkspaceIssueTypeDto | null>(null);
  const [standing, setStanding] = useState<IssueStandingDto | null>(null);
  const [changingStatus, setChangingStatus] = useState(false);
  const [loading, setLoading] = useState(true);
  const [detailLoading, setDetailLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [mutationError, setMutationError] = useState<string | null>(null);
  const [changingEpic, setChangingEpic] = useState<number | null>(null);
  const [closedIssueId, setClosedIssueId] = useState<number | null>(null);
  const [startingIssue, setStartingIssue] = useState<Issue | null>(null);
  // The issue whose Work tab is showing; another issue picked from the list opens on its own tab.
  const [workFor, setWorkFor] = useState<number | null>(openOnWork ? initialIssueNumber : null);
  const detailRequest = useRef(0);
  const openedInitialIssue = useRef<number | null>(null);
  const live = useRef({ snapshot, selectedId });
  live.current = { snapshot, selectedId };

  const readPreview = useCallback(async (number: number): Promise<Issue & { state: string }> => {
    const preview = await window.bridge.fetchWorkspaceIssuePreview(workspaceId, number);
    return previewedIssue(preview, number, loadHandled()[issueAttentionKey(repository, number, workspaceId)]?.snoozedItem?.commentCount);
  }, [repository, workspaceId]);

  const refreshPreview = async (number: number) => {
    setDetailLoading(true); setDetailError(null);
    try {
      const issue = await readPreview(number);
      setPreviewIssue(current => current?.number === number ? issue : current);
      setClosedIssueId(issue.state.toLowerCase() === 'closed' ? issue.id : null);
    }
    catch (failure) { setDetailError(errorMessage(failure)); }
    finally { setDetailLoading(false); }
  };

  const refreshIssueRow = useCallback(async (issueNumber: number) => {
    const issue = await window.bridge.fetchWorkspaceIssue(workspaceId, issueNumber).catch((): null => null);
    if (issue !== null) setSnapshot(current => current === null || `${current.repository.owner}/${current.repository.repo}` !== repository ? current : {
      ...current, issues: current.issues.map(candidate => candidate.number === issueNumber ? issue : candidate),
    });
  }, [workspaceId, repository]);

  const apply = useCallback((value: RepositoryIssueSnapshotDto) => {
    setSnapshot(value);
    setSelectedId(current => value.issues.some(issue => issue.id === current)
      ? current
      // Only the issue asked for is shown; the page's first row never stands in for it.
      : null);
  }, []);

  const loadDetail = useCallback(async (issueNumber: number, refresh = false): Promise<WorkspaceIssueDetailDto | null> => {
    const request = ++detailRequest.current;
    setDetailLoading(true);
    setDetailError(null);
    try {
      const detail = await loadWorkspaceIssueDetail(window.bridge, workspaceId, issueNumber, refresh);
      if (request === detailRequest.current) {
        setTimeline(detail.timeline);
        setIssueType({ current: detail.currentType, available: detail.availableTypes });
        setStanding(detail.standing);
        await refreshIssueRow(issueNumber);
        return request === detailRequest.current ? detail : null;
      }
    }
    catch (failure) {
      if (request === detailRequest.current) {
        setDetailError(errorMessage(failure));
      }
    }
    finally {
      if (request === detailRequest.current) setDetailLoading(false);
    }
    return null;
  }, [workspaceId, refreshIssueRow]);

  const updateIssueType = async (issueNumber: number, type: string | null) => {
    const request = ++detailRequest.current;
    setMutationError(null);
    try {
      const nextType = await window.bridge.updateWorkspaceIssueType(workspaceId, issueNumber, type);
      recordAttentionAction(issueAttentionKey(repository, issueNumber, workspaceId), 'update');
      if (request !== detailRequest.current) return;
      setIssueType(nextType);
      await refreshIssueRow(issueNumber);
    }
    catch (failure) {
      if (request === detailRequest.current) {
        setMutationError(errorMessage(failure));
        throw failure;
      }
    }
  };

  const updateIssueMetadata = async (
    issueNumber: number,
    assignees: string[],
    labels: string[],
  ) => {
    setMutationError(null);
    try {
      const updated = await window.bridge.updateWorkspaceIssueMetadata(
        workspaceId,
        issueNumber,
        assignees,
        labels,
      );
      recordAttentionAction(issueAttentionKey(repository, issueNumber, workspaceId), 'update');
      setSnapshot(current => current ? {
        ...current,
        issues: current.issues.map(issue => issue.number === issueNumber
          ? { ...issue, assignees: updated.assignees, labels: updated.labels }
          : issue),
      } : current);
      await refreshIssueRow(issueNumber);
    }
    catch (failure) {
      setMutationError(errorMessage(failure));
      throw failure;
    }
  };

  const toggleEpic = async (issue: Issue) => {
    setChangingEpic(issue.id);
    setMutationError(null);
    try {
      const development = await window.bridge.setWorkspaceIssueEpic(workspaceId, issue.number, !issue.isEpic);
      recordAttentionAction(issueAttentionKey(repository, issue.number, workspaceId), 'update');
      setSnapshot(current => current === null ? null : {
        ...current,
        issues: current.issues.map(candidate => candidate.id === issue.id ? { ...candidate, ...development } : candidate),
      });
      notifyIssueDevelopmentChanged(issue.id);
      onChanged?.();
    }
    catch (failure) {
      setMutationError(errorMessage(failure));
    }
    finally { setChangingEpic(null); }
  };

  const unmarkEpic = useUnmarkEpic();
  // Unmarking also removes the Epic's view, so an Epic with work asks first.
  const requestEpic = (issue: Issue): void => {
    if (issue.isEpic) unmarkEpic.request(workspaceId, issue.epicId, () => { void toggleEpic(issue); });
    else void toggleEpic(issue);
  };

  /** `write` answers with the issue's new standing, or with nothing when it only closes it. */
  const changeStatus = async (issue: Issue, write: () => Promise<IssueStandingDto | void>) => {
    setMutationError(null);
    setChangingStatus(true);
    try {
      const next = await write();
      recordAttentionAction(issueAttentionKey(repository, issue.number, workspaceId), 'update');
      notifyIssueDevelopmentChanged();
      onChanged?.();
      if (live.current.selectedId !== issue.id) return;
      setStanding(current => next ?? (current && { ...current, status: CLOSED_STATUS }));
      // The store drops a closed issue, so reloading the list here would swap the issue being read.
      if (!next || statusCloses(next.status)) setClosedIssueId(issue.id);
      else {
        setClosedIssueId(null);
        const stored = await window.bridge.fetchWorkspaceIssue(workspaceId, issue.number).catch((): null => null);
        // One read from its server alone is stored again once it is open.
        if (stored !== null && live.current.selectedId === issue.id) {
          setPreviewIssue(null);
          setSnapshot(current => current && { ...current, issues: [stored, ...current.issues.filter(candidate => candidate.number !== stored.number)] });
          setSelectedId(stored.id);
        }
      }
      await loadDetail(issue.number, true);
    }
    catch (failure) {
      setMutationError(errorMessage(failure));
    }
    finally { setChangingStatus(false); }
  };

  useEffect(() => {
    if (!overlay) return;
    const previousFocus = document.activeElement;
    overlayRef.current?.focus();
    return () => {
      if (previousFocus instanceof HTMLElement && previousFocus.isConnected) previousFocus.focus();
    };
  }, [overlay]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setSnapshot(null);
    setPreviewIssue(null);
    // ponytail: the issue is looked up in the first stored page, then read alone if it is not there;
    // give it a single-issue load if that page ever stops being a local read.
    window.bridge.fetchWorkspaceIssues(workspaceId, 0, PAGE_SIZE)
      .then(value => {
        if (!cancelled) apply(value);
      })
      .catch(failure => {
        if (!cancelled) setError(errorMessage(failure));
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    void window.bridge.getWorkspaceMetadata(workspaceId)
      .then(value => { if (!cancelled) setMetadata(value); })
      .catch(() => {});
    return () => { cancelled = true; };
  }, [apply, workspaceId]);

  useEffect(() => {
    if (initialIssueNumber === null || loading || openedInitialIssue.current === initialIssueNumber) return;
    openedInitialIssue.current = initialIssueNumber;
    const local = snapshot?.issues.find(issue => issue.number === initialIssueNumber);
    if (local) {
      setSelectedId(local.id);
      return;
    }
    // Only another issue makes this read stale: a newer page re-runs the effect without reading again.
    const cancelled = () => openedInitialIssue.current !== initialIssueNumber;
    void window.bridge.fetchWorkspaceIssue(workspaceId, initialIssueNumber)
      .catch((): null => null)
      .then(issue => issue ?? readPreview(initialIssueNumber))
      // Named, so the preview's state survives: a cached issue and a preview of one would otherwise collapse into the cached type.
      .then((issue: Issue | (Issue & { state: string })) => {
        if (cancelled()) return;
        if ('state' in issue) {
          setPreviewIssue(issue);
          setClosedIssueId(issue.state.toLowerCase() === 'closed' ? issue.id : null);
        }
        else setSnapshot(current => current ? {
          ...current,
          issues: [issue, ...current.issues.filter(candidate => candidate.id !== issue.id)],
        } : current);
        setSelectedId(issue.id);
      })
      .catch(failure => {
        if (!cancelled()) setError(errorMessage(failure));
      });
  }, [initialIssueNumber, loading, snapshot, workspaceId, readPreview]);

  const selected = snapshot?.issues.find(issue => issue.id === selectedId) ?? (previewIssue?.id === selectedId ? previewIssue : null);
  // An Epic's issue has its Work tab wherever it opens.
  const epic = selected !== null && selected !== previewIssue && selected.isEpic ? issueAttentionItem(selected, repository, workspaceId) : null;
  const work = useWorkItems(epic === null ? null : workspaceId);
  const workShown = epic !== null && workFor === selected?.number;
  const selectedNumber = selected?.number ?? null;

  useEffect(() => {
    if (closedIssueId === null || closedIssueId === selectedId) return;
    setClosedIssueId(null);
    setSnapshot(current => current?.issues.some(issue => issue.id === closedIssueId) ? {
      ...current,
      issues: current.issues.filter(issue => issue.id !== closedIssueId),
      totalIssues: current.totalIssues - 1,
    } : current);
  }, [closedIssueId, selectedId]);

  useEffect(() => {
    setTimeline([]);
    setIssueType(null);
    setStanding(null);
    setMutationError(null);
    if (selectedNumber !== null) {
      // What is stored shows at once; a read that fell behind its issue is then made again.
      void loadDetail(selectedNumber).then(detail => {
        const row = live.current.snapshot?.issues.find(issue => issue.number === selectedNumber);
        if (detail !== null && detailIsBehind(detail, row?.updatedAt)) void loadDetail(selectedNumber, true);
      });
    }
    else {
      detailRequest.current += 1;
      setDetailLoading(false);
    }
  }, [loadDetail, selectedNumber]);

  // A reread row that changed on the provider brings its timeline up to date.
  const selectedVersion = selected !== null && selected !== previewIssue ? `${selected.id}:${selected.updatedAt}` : null;
  const seenVersion = useRef(selectedVersion);
  useEffect(() => {
    const previous = seenVersion.current;
    seenVersion.current = selectedVersion;
    if (selectedVersion === null || previous === null || previous === selectedVersion) return;
    if (previous.split(':')[0] === selectedVersion.split(':')[0] && selectedNumber !== null) void loadDetail(selectedNumber, true);
  }, [loadDetail, selectedNumber, selectedVersion]);

  // Reading an issue closely and doing nothing is exactly the case the other
  // surfaces miss, so the dwell timer records it.
  useRecentTouch(selected === null ? null : {
    type: 'ISSUE',
    repo: repository,
    number: selected.number,
    workspaceId,
  });

  const refreshSelected = () => {
    if (selected === null) return;
    if (selected === previewIssue) void refreshPreview(selected.number);
    void loadDetail(selected.number, true);
  };
  const seenSync = useRef(synced);
  useEffect(() => {
    if (seenSync.current === synced) return;
    seenSync.current = synced;
    refreshSelected();
  });
  const visit = useAttentionVisit(selected === null ? null : {
    ...issueAttentionItem(selected, repository, workspaceId),
    issueState: selected === previewIssue ? previewIssue.state : closedIssueId === selected.id ? 'closed' : 'open',
  }, selected !== null);
  const provider = useProviderName();
  const inTab = useContext(PageInTab);
  const asPage = useContext(ZoomAsPage);
  // In a list's pane and in a tab beside a task the header holds the title; on a page of its own the page does.
  const beside = !overlay || inTab;
  const [heading, setHeading] = useState<HTMLElement | null>(null);
  const details = usePullDetails('overview', `${repository}#${selectedNumber ?? ''}`);
  const { scrolled, onScrollCapture } = useScrolled(`${selectedNumber ?? ''}`);
  const openTask = onViewTask ?? ((link: IssueDevelopmentTaskDto) => openInPlace({ kind: 'task', ...link }, asPage));
  const link = selected?.developmentTask ?? null;
  const { row: taskRow } = useDevelopmentTask(link);
  const closed = selected !== null && (standing === null ? selected.id === closedIssueId : statusCloses(standing.status));
  const readOnly = selected === previewIssue;
  const pinKey = `${repository}#${selectedNumber ?? ''}`;
  const pinned = usePinnedItems().some(item => item.key === pinKey);

  const header = (issue: Issue) => {
    const status = standing?.status ?? (closed ? CLOSED_STATUS : storedStatus(issue.status));
    const showTask = () => { if (link !== null) { bringIssue(repository, issue.number); openTask(link); } };
    const start = link !== null || closed || readOnly || issue.isEpic || !availability.any ? undefined : () => setStartingIssue(issue);
    const menu: WorkChoice[] = [
      { id: 'open', label: `Open on ${provider}`, icon: <ExternalLink aria-hidden="true" />, hint: '', run: () => { void window.bridge.openInAppBrowser(issue.htmlUrl); } },
      { id: 'copy', label: 'Copy link', icon: <Link aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(issue.htmlUrl); } },
      { id: 'pin', label: pinned ? 'Unpin' : 'Pin to the work list', icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, hint: '',
        run: () => setPinned({ key: pinKey, title: issue.title, reference: `${repository} #${issue.number}`, target: { kind: 'issue', repo: repository, number: issue.number, workspaceId } }, !pinned) },
      ...readOnly ? [] : [{ id: 'epic', label: issue.isEpic ? 'Unmark as Epic' : 'Mark as Epic', icon: <Flag aria-hidden="true" />, hint: '', disabled: changingEpic !== null, run: () => requestEpic(issue) }],
      { id: 'refresh', label: 'Refresh', icon: <RefreshCw aria-hidden="true" />, hint: detailLoading ? 'Refreshing…' : '', disabled: detailLoading, run: refreshSelected },
    ].map(choice => ({ ...choice, section: 'Issue' as const }));
    const mark = <IssueMark status={status} />;
    const parent = standing?.parent ?? null;
    return <WorkHeader beside={beside} compact={scrolled || workShown} heading={workShown ? null : heading} mark={mark}
      star={issueCard(repository, issue, workspaceId)} menu={menu}
      title={<h1 className="work-head__title"><span title={issue.title}>{linkIssueNumbers(issue.title, repository, true)}</span><span className="work-head__number">{` #${issue.number}`}</span></h1>}
      lead={beside ? <span className="work-head__lead">
        <UserAvatar login={issue.author} avatarUrl={issue.authorAvatarUrl} size={20} />
        <RepoCrumb repo={repository} size={16} radius={4} className="work-fact work-fact--repo" workspaceId={workspaceId} />
        {issue.createdAt !== '' && <time dateTime={issue.createdAt} title={issue.createdAt}>{relativeTime(issue.createdAt)}</time>}
      </span> : <span className="work-head__where">
        {mark}<RepoCrumb repo={repository} label={repository.slice(repository.lastIndexOf('/') + 1)} size={16} className="work-head__repo" workspaceId={workspaceId} />
        <span className="work-head__here" title={issue.title}>{issue.title}</span>
      </span>}
      facts={<>
        <IssueStatus key={issue.number} status={status} standing={standing} workspaceId={workspaceId} number={issue.number} busy={changingStatus}
          onChange={(next, duplicateOf) => { void changeStatus(issue, () => window.bridge.updateWorkspaceIssueStatus(workspaceId, issue.number, next, duplicateOf)); }} />
        {issue.isEpic && <EpicBadge />}
        {parent !== null && <span className="work-fact">Parent <button type="button" className="work-sum issue-parent" title={parent.title} onClick={() => openLinkedIssue(parent, workspaceId, repository)}>
          <IssueMark status={parent.status} size={14} /><span>{parent.title}</span></button></span>}
        {!details.shown && <IssueChips issue={issue} metadata={metadata} issueType={issueType} standing={standing} workspaceId={workspaceId} repository={repository} onDetails={details.onToggle} />}
      </>}
      // Beside its task the conversation is already open.
      act={inTab ? null : link !== null ? <Button variant="outline" size="sm" type="button" onClick={showTask}>
        {taskRow?.status === 'running' ? <i className="task-buttons__mark is-running issue-task-mark" aria-hidden="true" /> : <CodeXml aria-hidden="true" />}{taskRow?.status === 'running' ? 'Working' : 'Open task'}</Button>
        : start !== undefined && <Button variant="outline" size="sm" type="button" onClick={start}><CodeXml aria-hidden="true" />Start task</Button>}
      details={workShown ? undefined : details}
      views={epic !== null && <div className="pull-detail__views"><EpicTabs source="Overview" progress={workProgress(work, epicIdentity(epic))} work={workShown}
        onWork={shown => setWorkFor(shown ? issue.number : null)} /></div>}
      actions={<>
        {beside && !workShown && <DetailsButton shown={details.shown} onToggle={details.onToggle} />}
        {!overlay && <Button variant="ghost" size="icon-sm" type="button" title="Open on its own page" aria-label="Open on its own page"
          onClick={() => zoomReference({ kind: 'issue', repo: repository, number: issue.number, workspaceId })}><Maximize2 aria-hidden="true" /></Button>}
        {overlay && !asPage && <ZoomActions {...zoom} label="issue details" className="work-head__action" />}
      </>} />;
  };
  const participants = selected === null ? [] : issueParticipants(selected, timeline);

  return (
    <div className={`pulls-page issues-page${overlay ? ' pulls-page--overlay' : ' issues-page--pane'}`}
      ref={overlayRef}
      role={overlay ? 'dialog' : undefined}
      data-navigation-layer={overlay ? true : undefined}
      aria-label={overlay ? `Issue ${repository} #${initialIssueNumber}` : undefined}
      tabIndex={overlay ? -1 : undefined}>
      {overlay && !zoom.full && <ZoomScrim onClose={zoom.close} />}

      {selected === null && (
        <section className={`pull-detail issues-detail${overlay ? ` ${zoom.cardClass}` : ''}`}>
          <div className="pull-detail__body">
            {error
              ? <div className="pull-detail__error" role="alert">{error}</div>
              : <div className="hp-loading">Loading…</div>}
          </div>
        </section>
      )}

      {selected && (
        <section className={`pull-detail issues-detail${overlay ? ` ${zoom.cardClass}` : ''}`} onScrollCapture={onScrollCapture}>
          {header(selected)}
          {detailError && !workShown && (
            <div className="pull-detail__error" role="alert">
              Could not load issue details. {detailError}
            </div>
          )}
          {mutationError && !workShown && <div className="pull-detail__error" role="alert">Could not update issue. {mutationError}</div>}
          {workShown && <div className="pull-detail__body">
            <EpicWork epic={epic} workspaceId={workspaceId} repository={repository} work={work} onShowSource={() => setWorkFor(null)} />
          </div>}
          <PullColumns details={details} hidden={workShown} aside={<IssueDetails key={selected.id} issue={selected} repository={repository} workspaceId={workspaceId} readOnly={readOnly} standing={standing}
            participants={participants} metadata={metadata} issueType={issueType} over={details.over}
            work={{ tasks: taskRow === null || link === null ? [] : [{ ...taskRow, open: false, onOpen: () => { bringIssue(repository, selected.number); openTask(link); } }],
              start: link !== null || closed || readOnly || selected.isEpic || !availability.any ? [] : [{ id: 'development', label: 'Start development', icon: <CodeXml aria-hidden="true" />, hint: '', run: () => setStartingIssue(selected) }] }}
            onMetadataChange={(assignees, labels) => updateIssueMetadata(selected.number, assignees, labels)} onTypeChange={type => updateIssueType(selected.number, type)}
            onLinked={() => { void loadDetail(selected.number, true); }} />}>
            <div className="pull-detail__body">
            <IssueOverview key={selected.id} issue={selected} readOnly={readOnly} metadata={metadata} timeline={timeline} participants={participants}
              repository={repository} workspaceId={workspaceId} heading={beside ? null : <div className="work-heading" ref={setHeading} />}
              timelineLoading={detailLoading} onClose={closed ? undefined : () => changeStatus(selected, () => window.bridge.closeWorkspaceIssue(workspaceId, selected.number))}
              onComment={async body => {
                const created = await window.bridge.commentWorkspaceIssue(workspaceId, selected.number, body);
                visit.onAction('comment');
                if (live.current.selectedId !== selected.id) return;
                if (created.remoteId === null) {
                  await loadDetail(selected.number);
                  return;
                }
                setTimeline(current => current.some(event => event.event === created.event && event.remoteId === created.remoteId)
                  ? current : [...current, created]);
                // Reconcile the stored history without keeping an accepted comment in "Posting…".
                void loadDetail(selected.number);
              }} />
            </div>
          </PullColumns>
        </section>
      )}

      {startingIssue && <IssueStartDialog workspaceId={workspaceId} repository={repository} number={startingIssue.number} title={startingIssue.title}
        onCancel={() => setStartingIssue(null)} />}
      {unmarkEpic.dialog}
    </div>
  );
}

export function IssueStartDialog({ workspaceId, repository, number, title, onCancel }: {
  workspaceId: string; repository: string; number: number; title: string; onCancel: () => void;
}) {
  return <StartItemDialog itemRef={issueAttentionKey(repository, number, workspaceId)} title={title} allowEdit onCancel={onCancel}
    onStart={(launch, send) => {
      onCancel();
      bringIssue(repository, number);
      startEpicWork({ workspaceId, issue: number, launch, send });
    }} />;
}

/** What happened to an issue, as a pull request's activity holds it: without comments since deleted, each label in its color. */
export function issueActivities(timeline: readonly WorkspaceIssueTimelineEventDto[], metadata: RepositoryMetadataDto | null) {
  const colors = Object.fromEntries((metadata?.labels ?? []).map(label => [label.name, label.color]));
  return timeline.filter(({ event }) => event !== 'comment_deleted').map(({ event, actor, payload, ...rest }) => (
    { ...rest, actor: actor ?? 'github', eventType: event, payload: { ...payload, labelColor: payload.labelColor ?? colors[payload.label ?? ''] ?? null } }));
}

/** An issue's events, oldest first: its comments as cards, the rest as lines on a rail. */
export function IssueEvents({ groups, issue, repository, onQuote }: {
  groups: ReturnType<typeof groupTimelineActivities>;
  issue: Pick<Issue, 'number' | 'htmlUrl'>;
  repository: string;
  onQuote?: (body: string) => void;
}) {
  return onRails(groups.map((group, index) => {
    const [event] = group;
    const key = event.remoteId ?? `${event.eventType}-${index}`;
    return event.eventType === 'commented'
      ? { line: false, node: <IssueComment key={key} event={event} fallbackUrl={issue.htmlUrl} repository={repository} onQuote={onQuote} /> }
      : { line: true, node: <ActivityLine key={key} issue activities={group} headRef={null} pr={{ repo: repository, number: issue.number }} /> };
  }));
}

/** An issue's page: its description, what happened to it, and the box that answers. */
export function IssueOverview({ issue, readOnly = false, metadata, timeline, participants, repository, workspaceId, heading = null, timelineLoading, onClose, onComment }: {
  issue: Issue;
  readOnly?: boolean;
  metadata: RepositoryMetadataDto | null;
  timeline: WorkspaceIssueTimelineEventDto[];
  participants: IssuePerson[];
  repository: string;
  workspaceId: string;
  /** Where the title shows, on a page that keeps it above the description. */
  heading?: ReactNode;
  timelineLoading: boolean;
  onClose?: () => Promise<void>;
  onComment: (body: string) => Promise<void>;
}) {
  const [quotedReply, setQuotedReply] = useState<QuoteRequest>();
  const viewer = useViewer(!readOnly, { workspaceId, repository });
  const candidates: MentionCandidate[] = participants.map(({ login, avatarUrl }) => ({ login, avatarUrl }));
  const description = issue.body || 'No description provided.';
  const quote = (body: string) => setQuotedReply(current => ({ id: (current?.id ?? 0) + 1, body }));

  return (
    <div className="pr-overview issue-overview">
      {heading}
      <main className="issue-conversation">
        <section className="pr-timeline" aria-label="Issue conversation and activity">
          <article className="pr-card pr-description">
            <CardHeader actor={issue.author} avatarUrl={issue.authorAvatarUrl} timestamp={issue.createdAt}
              actions={{ link: issue.htmlUrl, markdown: description, onQuote: () => quote(description) }} />
            <Prose className="px-4 py-(--card-pad-y)"><MarkdownBody body={description} repository={repository} /></Prose>
          </article>
          <IssueEvents groups={groupTimelineActivities(issueActivities(timeline, metadata))} issue={issue} repository={repository} onQuote={quote} />
          {timelineLoading && (timeline.length === 0
            // A first read has no activity to append to, so the pane shows the shape it is about to fill.
            ? <SkeletonTimeline label="Loading activity…" />
            : <div className="pr-event issues-activity-loading"><span className="issues-event-marker"><span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span></span><span>Loading activity…</span></div>)}
        </section>
        {!readOnly && <DiscussionComposer betterWords viewer={viewer} workspaceId={workspaceId}
          candidates={candidates} repository={repository} quotedReply={quotedReply} closeLabel="Close issue"
          onClose={onClose} onSubmit={onComment} />}
      </main>
    </div>
  );
}

function IssueComment({ event, fallbackUrl, repository, onQuote }: {
  event: Pick<WorkspaceIssueTimelineEventDto, 'actor' | 'timestamp' | 'body' | 'payload'>;
  fallbackUrl: string;
  repository: string;
  onQuote?: (body: string) => void;
}) {
  const actor = event.actor ?? 'github';
  const body = event.body || 'No comment provided.';
  return (
    <article className="pr-card issue-comment">
      <CardHeader actor={actor} avatarUrl={event.payload.actorAvatarUrl} bot={event.payload.actorBot}
        timestamp={event.timestamp} actions={{
          link: event.payload.htmlUrl ?? fallbackUrl,
          markdown: body,
          onQuote: onQuote && (() => onQuote(body)),
        }} />
      <Prose className="px-4 py-(--card-pad-y)"><MarkdownBody body={body} repository={repository} /></Prose>
      <ReactionCounts reactions={event.payload.reactions} />
    </article>
  );
}

function ReactionCounts({ reactions }: { reactions: PullReactionDto[] }) {
  if (reactions.length === 0) return null;
  return <div className="pr-reactions">{reactions.map(reaction => (
    <span key={reaction.content}>{reactionEmoji(reaction.content)} {reaction.count}</span>
  ))}</div>;
}

export function issueParticipants(issue: Issue, timeline: WorkspaceIssueTimelineEventDto[]): IssuePerson[] {
  const participants = new Map<string, IssuePerson>();
  const add = (login: string | null | undefined, avatarUrl: string | null = null) => {
    if (!login?.trim()) return;
    const key = login.toLowerCase();
    const current = participants.get(key);
    if (!current) participants.set(key, { login, avatarUrl });
    else if (!current.avatarUrl && avatarUrl) participants.set(key, { login: current.login, avatarUrl });
  };
  add(issue.author, issue.authorAvatarUrl);
  issue.assignees.forEach(login => add(login));
  timeline.forEach(event => add(event.actor, event.payload.actorAvatarUrl));
  return [...participants.values()];
}
