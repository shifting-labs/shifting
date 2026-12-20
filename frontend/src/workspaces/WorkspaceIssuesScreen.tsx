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
import { Button, LabelChip, nearestLabelColor, Prose } from '@shifting/ui/slate';
import { useAgentAvailability } from '../agents/availability';
import { CircleCheck, ExternalLink, LoaderCircle, Plus } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import Avatar from '../Avatar';
import CopyLinkButton from '@shifting/ui/CopyLinkButton';
import { useZoom, ZoomActions, ZoomScrim } from '../Zoom';
import { StartItemDialog } from '../agents/StartItemDialog';
import { workspaceAgentTaskRoute } from './model';
import '../css/issues.css';
import PinButton from '../home/PinButton';
import { issueAttentionItem, issueAttentionKey, loadHandled } from '../home/attention';
import { completeAttentionVisit, recordAttentionAction, useAttentionVisit } from '../home/useAttentionVisit';
import { SkeletonTimeline } from '../pulls/DetailSkeleton';
import MarkdownBody, { GitHubReferenceLink, linkIssueNumbers } from '../pulls/MarkdownBody';
import { CardHeader, DiscussionComposer, type QuoteRequest } from '../pulls/PullOverview';
import { useViewer } from '../pulls/useViewer';
import { MetadataPicker, toggleSelection } from '../pulls/PullMetadata';
import { reactionEmoji } from '../pulls/PullReactions';
import type { MentionCandidate } from '../pulls/useMentions';
import { errorMessage } from '../errorMessage';
import { RefreshIcon } from '../pulls/PullsScreen';
import { useRecentTouch } from '../recent/useRecentTouch';
import { relativeTime } from '@shifting/ui/relativeTime';
import type {
  Bridge,
  IssueDevelopmentTaskDto,
  PullReactionDto,
  RepoLabelDto,
  RepositoryIssueSnapshotDto,
  RepositoryMetadataDto,
  RepoUserDto,
  WorkspaceIssueDetailDto,
  WorkspaceIssueTimelineEventDto,
  WorkspaceIssueTypeDto,
} from '../types';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { EpicTabs, workProgress } from './EpicTabs';
import { EpicWork } from './EpicView';
import { epicIdentity, startEpicWork, useWorkItems } from './epics';
import { notifyIssueDevelopmentChanged } from './issueDevelopment';
import { EpicBadge, IssueDevelopmentActions, IssueIcon, type Issue } from './IssueRow';
import { useUnmarkEpic } from './useUnmarkEpic';

const PAGE_SIZE = 50;
const HIDDEN_EVENTS = new Set(['comment_deleted', 'mentioned', 'subscribed', 'unsubscribed']);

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
    if (preview.pullRequest) throw new Error('This reference is a pull request, not an issue.');
    const commentCount = loadHandled()[issueAttentionKey(repository, number, workspaceId)]?.snoozedItem?.commentCount ?? 0;
    // The read-only preview has no cache-row identity; its negative key stays in this component.
    return { ...preview, id: -number, number, epicId: '',
      assignees: [], commentCount, createdAt: '' };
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

  const loadDetail = useCallback(async (issueNumber: number, refresh = false) => {
    const request = ++detailRequest.current;
    setDetailLoading(true);
    setDetailError(null);
    try {
      const detail = await loadWorkspaceIssueDetail(window.bridge, workspaceId, issueNumber, refresh);
      if (request === detailRequest.current) {
        setTimeline(detail.timeline);
        setIssueType({ current: detail.currentType, available: detail.availableTypes });
        await refreshIssueRow(issueNumber);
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

  const closeIssue = async (issue: Issue) => {
    setMutationError(null);
    try {
      await window.bridge.closeWorkspaceIssue(workspaceId, issue.number);
      recordAttentionAction(issueAttentionKey(repository, issue.number, workspaceId), 'update');
      notifyIssueDevelopmentChanged();
      // The store has already dropped the issue, so reloading the list here would swap the issue being read.
      setClosedIssueId(issue.id);
      onChanged?.();
    }
    catch (failure) {
      setMutationError(errorMessage(failure));
    }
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
    setMutationError(null);
    if (selectedNumber !== null && selectedId !== previewIssue?.id) {
      void loadDetail(selectedNumber);
    }
    else {
      detailRequest.current += 1;
      setDetailLoading(false);
    }
  }, [loadDetail, selectedNumber, selectedId, previewIssue?.id]);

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
    if (selected !== null) void (selected === previewIssue ? refreshPreview(selected.number) : loadDetail(selected.number, true));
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
  const developmentActions = (issue: Issue) => <IssueDevelopmentActions issue={issue}
    onStart={availability.any ? () => setStartingIssue(issue) : undefined}
    onViewTask={onViewTask ?? (link => { window.location.hash = workspaceAgentTaskRoute(link.workspaceId, link.taskId); })}
    onToggleEpic={() => requestEpic(issue)} changingEpic={changingEpic !== null} />;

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
        <section className={`pull-detail issues-detail${overlay ? ` ${zoom.cardClass}` : ''}`}>
          {/* In a page's pane the page's header syncs; the row stays for an Epic's tabs and for the zoom's own actions. */}
          {(epic !== null || overlay) && <header className="pull-detail__header pull-detail__header--tabs">
            <div className="pull-detail__toolbar">
              {epic !== null && <EpicTabs source={<><IssueIcon /> Issue #{selected.number}</>} progress={workProgress(work, epicIdentity(epic))} work={workShown}
                onWork={(shown) => setWorkFor(shown ? selected.number : null)} />}
              {overlay && <div className="pull-detail__header-actions">
                <Button variant="ghost" size="icon-sm" className="pull-detail__icon-action" type="button" title="Refresh" aria-label="Refresh" disabled={detailLoading}
                  onClick={refreshSelected}><RefreshIcon /></Button>
                <ZoomActions {...zoom} label="issue details" className="pull-detail__icon-action" />
              </div>}
            </div>
          </header>}
          {detailError && !workShown && (
            <div className="pull-detail__error" role="alert">
              Could not load issue details. {detailError}
            </div>
          )}
          {mutationError && !workShown && <div className="pull-detail__error" role="alert">Could not update issue. {mutationError}</div>}
          {workShown && <div className="pull-detail__body">
            <EpicWork epic={epic} workspaceId={workspaceId} repository={repository} work={work} onShowSource={() => setWorkFor(null)} />
          </div>}
          <div className="pull-detail__body" hidden={workShown}>
            <IssueOverview key={selected.id} issue={selected} closed={selected.id === closedIssueId} readOnly={selected === previewIssue} metadata={metadata} timeline={timeline} issueType={issueType}
              repository={repository} workspaceId={workspaceId}
              actions={selected === previewIssue ? undefined : developmentActions(selected)}
              timelineLoading={detailLoading} onTypeChange={type => updateIssueType(selected.number, type)}
              onMetadataChange={(assignees, labels) => updateIssueMetadata(selected.number, assignees, labels)}
              onClose={() => closeIssue(selected)}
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
      startEpicWork({ workspaceId, issue: number, launch, send });
    }} />;
}

type IssueMetadataPickerKind = 'participants' | 'assignees' | 'labels';

export function IssueOverview({
  issue,
  closed = false,
  readOnly = false,
  metadata,
  timeline,
  issueType,
  repository,
  workspaceId,
  timelineLoading,
  onTypeChange,
  onMetadataChange,
  onClose,
  onComment,
  actions,
}: {
  issue: Issue;
  closed?: boolean;
  readOnly?: boolean;
  metadata: RepositoryMetadataDto | null;
  timeline: WorkspaceIssueTimelineEventDto[];
  issueType: WorkspaceIssueTypeDto | null;
  repository: string;
  workspaceId: string;
  timelineLoading: boolean;
  onTypeChange: (type: string | null) => Promise<void>;
  onMetadataChange: (assignees: string[], labels: string[]) => Promise<void>;
  onClose: () => Promise<void>;
  onComment: (body: string) => Promise<void>;
  actions?: React.ReactNode;
}) {
  const [open, setOpen] = useState<IssueMetadataPickerKind | null>(null);
  const [repoUsers, setRepoUsers] = useState<RepoUserDto[]>([]);
  const [repoLabels, setRepoLabels] = useState<RepoLabelDto[]>([]);
  const [loadingOptions, setLoadingOptions] = useState(false);
  const [updating, setUpdating] = useState(false);
  const [pickerError, setPickerError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [quotedReply, setQuotedReply] = useState<QuoteRequest>();
  const viewer = useViewer(!readOnly, { workspaceId, repository });
  const colors = Object.fromEntries((metadata?.labels ?? []).map(label => [label.name, label.color]));
  const participants = issueParticipants(issue, timeline);
  const visibleTimeline = timeline.filter(event => !HIDDEN_EVENTS.has(event.event));
  const candidates: MentionCandidate[] = participants.map(({ login, avatarUrl }) => ({ login, avatarUrl }));
  const description = issue.body || 'No description provided.';
  const quote = (body: string) => setQuotedReply(current => ({ id: (current?.id ?? 0) + 1, body }));

  const root = usePopoverDismiss(() => setOpen(null), false, open !== null);

  const togglePicker = (kind: IssueMetadataPickerKind) => {
    setQuery('');
    setPickerError(null);
    setOpen(current => current === kind ? null : kind);
    if (kind === 'participants' || loadingOptions
      || (kind === 'labels' ? repoLabels.length > 0 : repoUsers.length > 0)) return;
    setLoadingOptions(true);
    const request = kind === 'labels'
      ? window.bridge.fetchRepoLabels(repository).then(setRepoLabels)
      : window.bridge.fetchRepoUsers(repository, workspaceId).then(setRepoUsers);
    void request
      .catch(failure => setPickerError(errorMessage(failure)))
      .finally(() => setLoadingOptions(false));
  };

  const updateMetadata = async (assignees: string[], labels: string[]) => {
    setUpdating(true);
    setPickerError(null);
    try {
      await onMetadataChange(assignees, labels);
      setOpen(null);
    }
    catch {
      // The parent renders the backend's permission or validation message.
    }
    finally {
      setUpdating(false);
    }
  };

  const normalizedQuery = query.trim().toLowerCase();
  const participantOptions = participants
    .filter(person => person.login.toLowerCase().includes(normalizedQuery))
    .map(person => ({
      key: person.login,
      label: person.login,
      login: person.login,
      avatarUrl: person.avatarUrl,
      selected: true,
      disabled: true,
      disabledReason: 'Participants are derived from issue activity',
    }));
  const assigneeOptions = issueAssigneeOptions(issue.assignees, repoUsers)
    .filter(user => user.login.toLowerCase().includes(normalizedQuery));
  const selectedLabels = new Set(issue.labels.map(label => label.toLowerCase()));
  const labelOptions = repoLabels
    .filter(label => label.name.toLowerCase().includes(normalizedQuery))
    .map(label => ({
      key: label.name,
      label: label.name,
      color: labelColor(label.color),
      selected: selectedLabels.has(label.name.toLowerCase()),
    }));

  return (
    <div className="pr-overview issue-overview">
      <section className="pr-overview__summary">
        <div className="pr-overview__title">
          <h1>{linkIssueNumbers(issue.title, repository, true)} <span>#{issue.number}</span></h1>
          {issue.isEpic && <EpicBadge />}
          <PinButton className="pull-detail__icon-action" item={{ key: `${repository}#${issue.number}`, title: issue.title,
            reference: `${repository} #${issue.number}`, target: { kind: 'issue', repo: repository, number: issue.number, workspaceId } }} />
          <CopyLinkButton value={issue.htmlUrl} label="issue link" />
        </div>
        <div className="pr-overview__branches">
          {closed
            ? <span className="pr-state is-closed"><CircleCheck size={16} aria-hidden="true" /> Closed</span>
            : <span className="pr-state"><IssueIcon /> Open</span>}
          <span>opened by <strong>{issue.author}</strong> {relativeTime(issue.createdAt)}</span>
          <span>· updated {relativeTime(issue.updatedAt)}</span>
          <span className="issues-development-actions">
            <Button variant="ghost" size="icon-sm" className="pulls-toolbar-button" type="button" title="Open in browser" aria-label="Open in browser"
              onClick={() => { void window.bridge.openInAppBrowser(issue.htmlUrl); }}><ExternalLink size={16} aria-hidden="true" /></Button>
            {actions}
          </span>
        </div>
      </section>

      <div className="pr-overview__rule" />
      <div className="pr-meta" ref={root}>
        <div className="pr-meta__picker">
          <button type="button" className={`pr-meta__chip${open === 'participants' ? ' is-open' : ''}`}
            aria-expanded={open === 'participants'} aria-haspopup="listbox" onClick={() => togglePicker('participants')}>
            <small>Participants</small>
            {participants.length === 0
              ? 'None'
              : participants.length < 3
                ? participants.map(person => (
                  <span className="pr-meta__reviewer" key={person.login}>
                    <Avatar login={person.login} avatarUrl={person.avatarUrl} size={18} />{person.login}
                  </span>
                ))
                : `${participants.length} people`}
          </button>
          {open === 'participants' && <MetadataPicker ariaLabel="participants" placeholder="Search participants..."
            query={query} setQuery={setQuery} options={participantOptions} loading={false} updating={updating}
            loadingText="" emptyText="No participants found"
            onToggle={() => {}} />}
        </div>
        <div className="pr-meta__picker">
          <button type="button" className={`pr-meta__chip${open === 'assignees' ? ' is-open' : ''}`}
            disabled={readOnly}
            aria-label={!readOnly && issue.assignees.length === 0 ? 'Add assignees' : undefined}
            aria-expanded={open === 'assignees'} aria-haspopup="listbox" onClick={() => togglePicker('assignees')}>
            {issue.assignees.length === 0 && !readOnly && <Plus size={14} aria-hidden="true" />}
            <small>Assignees</small>{issue.assignees.length > 0 ? issue.assignees.length : readOnly ? 'None' : null}
          </button>
          {open === 'assignees' && <MetadataPicker ariaLabel="assignees" placeholder="Search users..."
            query={query} setQuery={setQuery} options={assigneeOptions} loading={loadingOptions} updating={updating}
            loadingText="Loading repository users…" emptyText="No users found"
            onToggle={option => { void updateMetadata(toggleSelection(issue.assignees, option.key), issue.labels); }} />}
        </div>
        <div className="pr-meta__picker">
          <button type="button" className={`pr-meta__chip${open === 'labels' ? ' is-open' : ''}`}
            disabled={readOnly}
            aria-label={!readOnly && issue.labels.length === 0 ? 'Add labels' : undefined}
            aria-expanded={open === 'labels'} aria-haspopup="listbox" onClick={() => togglePicker('labels')}>
            {issue.labels.length === 0 && !readOnly && <Plus size={14} aria-hidden="true" />}
            {issue.labels.length > 0 && <span className="pr-meta__label-dots" aria-hidden="true">
              {issue.labels.slice(0, 2).map(label => <i className="pr-meta__label-dot" style={{ background: labelColor(colors[label]) }} key={label} />)}
            </span>}
            {issue.labels.length === 0 ? <small>{readOnly ? 'No labels' : 'Labels'}</small>
              : issue.labels.length === 1 ? issue.labels[0] : `${issue.labels.length} labels`}
          </button>
          {open === 'labels' && <MetadataPicker ariaLabel="labels" placeholder="Search labels..."
            query={query} setQuery={setQuery} options={labelOptions} loading={loadingOptions} updating={updating}
            loadingText="Loading repository labels…" emptyText="No labels found"
            onToggle={option => { void updateMetadata(issue.assignees, toggleSelection(issue.labels, option.key)); }} />}
        </div>
        {!readOnly && <IssueTypeChip issueType={issueType} onChange={onTypeChange} />}
        {pickerError && <div className="pr-meta__error" role="alert">Could not load metadata options. {pickerError}</div>}
      </div>

      <main className="issue-conversation">
        <section className="pr-timeline" aria-label="Issue conversation and activity">
          <article className="pr-card pr-description">
            <CardHeader actor={issue.author} avatarUrl={issue.authorAvatarUrl} timestamp={issue.createdAt}
              actions={{ link: issue.htmlUrl, markdown: description, onQuote: () => quote(description) }} />
            <Prose className="px-4 py-(--card-pad-y)"><MarkdownBody body={description} repository={repository} /></Prose>
          </article>
          {visibleTimeline.map((event, index) => event.event === 'commented'
            ? <IssueComment event={event} fallbackUrl={issue.htmlUrl} repository={repository}
              onQuote={quote}
              key={event.remoteId ?? `comment-${index}`} />
            : <IssueEvent event={event} colors={colors} key={event.remoteId ?? `${event.event}-${index}`} />)}
          {timelineLoading && (timeline.length === 0
            // A first read has no activity to append to, so the pane shows the shape it is about to fill.
            ? <SkeletonTimeline label="Loading activity…" />
            : <div className="pr-event issues-activity-loading"><span className="issues-event-marker"><span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span></span><span>Loading activity…</span></div>)}
        </section>
        {!readOnly && <DiscussionComposer betterWords viewer={viewer} workspaceId={workspaceId}
          candidates={candidates} repository={repository} quotedReply={quotedReply} closeLabel="Close issue"
          onClose={closed ? undefined : onClose} onSubmit={onComment} />}
      </main>
    </div>
  );
}

function IssueComment({ event, fallbackUrl, repository, onQuote }: {
  event: WorkspaceIssueTimelineEventDto;
  fallbackUrl: string;
  repository: string;
  onQuote: (body: string) => void;
}) {
  const actor = event.actor ?? 'github';
  const body = event.body || 'No comment provided.';
  return (
    <article className="pr-card issue-comment">
      <CardHeader actor={actor} avatarUrl={event.payload.actorAvatarUrl} bot={event.payload.actorBot}
        timestamp={event.timestamp} actions={{
          link: event.payload.htmlUrl ?? fallbackUrl,
          markdown: body,
          onQuote: () => onQuote(body),
        }} />
      <Prose className="px-4 py-(--card-pad-y)"><MarkdownBody body={body} repository={repository} /></Prose>
      <ReactionCounts reactions={event.payload.reactions} />
    </article>
  );
}

function IssueEvent({ event, colors }: { event: WorkspaceIssueTimelineEventDto; colors: Record<string, string> }) {
  const actor = event.actor ?? 'github';
  return (
    <div className="pr-event issue-event">
      <Avatar login={actor} avatarUrl={event.payload.actorAvatarUrl} size={24} />
      <div>
        <strong>{actor}</strong>{event.payload.actorBot && <>{' '}<span className="pr-bot">bot</span></>}{' '}
        {issueEventText(event, colors)}
        {event.timestamp && <time> · {relativeTime(event.timestamp)}</time>}
      </div>
    </div>
  );
}

function issueEventText(event: WorkspaceIssueTimelineEventDto, colors: Record<string, string>) {
  const payload = event.payload;
  switch (event.event) {
    case 'system': return <>{event.body}</>;
    case 'assigned': return <>assigned this issue{payload.assignee ? <> to <strong>{payload.assignee}</strong></> : null}</>;
    case 'unassigned': return <>removed{payload.assignee ? <> <strong>{payload.assignee}</strong></> : <> an assignee</>} from this issue</>;
    case 'labeled': return <>added <LabelChip size="sm" color={nearestLabelColor(payload.labelColor ?? colors[payload.label ?? ''])}>{payload.label ?? 'a label'}</LabelChip></>;
    case 'unlabeled': return <>removed <LabelChip size="sm" color={nearestLabelColor(payload.labelColor ?? colors[payload.label ?? ''])}>{payload.label ?? 'a label'}</LabelChip></>;
    case 'milestoned': return <>added this to the <strong>{payload.milestoneTitle}</strong> milestone</>;
    case 'demilestoned': return <>removed this from the <strong>{payload.milestoneTitle}</strong> milestone</>;
    case 'renamed': return <>changed the title from <del>{payload.renameFrom}</del> to <strong>{payload.renameTo}</strong></>;
    case 'cross-referenced': return <>mentioned this in <GitHubReferenceLink href={payload.sourceUrl}>{payload.sourceTitle ?? `#${payload.sourceNumber ?? ''}`}</GitHubReferenceLink></>;
    case 'closed': return <>closed this issue</>;
    case 'reopened': return <>reopened this issue</>;
    case 'locked': return <>locked this conversation</>;
    case 'unlocked': return <>unlocked this conversation</>;
    case 'pinned': return <>pinned this issue</>;
    case 'unpinned': return <>unpinned this issue</>;
    case 'marked_as_duplicate': return <>marked this as a duplicate</>;
    default: return <>{event.event.replaceAll('_', ' ')}</>;
  }
}

function ReactionCounts({ reactions }: { reactions: PullReactionDto[] }) {
  if (reactions.length === 0) return null;
  return <div className="pr-reactions">{reactions.map(reaction => (
    <span key={reaction.content}>{reactionEmoji(reaction.content)} {reaction.count}</span>
  ))}</div>;
}

function IssueTypeChip({ issueType, onChange }: {
  issueType: WorkspaceIssueTypeDto | null;
  onChange: (type: string | null) => Promise<void>;
}) {
  const [updating, setUpdating] = useState(false);
  const options = issueType?.current && !issueType.available.includes(issueType.current)
    ? [issueType.current, ...issueType.available]
    : issueType?.available ?? [];
  const update = async (type: string) => {
    setUpdating(true);
    try {
      await onChange(type || null);
    }
    catch {
      // The parent renders the backend's permission or validation message.
    }
    finally {
      setUpdating(false);
    }
  };
  return (
    <label className="pr-meta__chip issue-type-chip" data-type={issueType?.current?.toLowerCase()}>
      <IssueIcon /> <small>Type</small>
      <select aria-label="Issue type" value={issueType?.current ?? ''} disabled={!issueType || updating}
        onChange={event => { void update(event.target.value); }}>
        <option value="">{issueType ? 'No type' : 'Loading…'}</option>
        {options.map(type => <option value={type} key={type}>{type}</option>)}
      </select>
    </label>
  );
}

export function issueParticipants(issue: Issue, timeline: WorkspaceIssueTimelineEventDto[]) {
  const participants = new Map<string, { login: string; avatarUrl: string | null }>();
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

export function issueAssigneeOptions(
  assignees: string[],
  repoUsers: RepoUserDto[],
) {
  const repositoryUsers = new Map(repoUsers.map(user => [user.login.toLowerCase(), user] as const));
  const selectedLogins = new Set(assignees.map(login => login.toLowerCase()));
  const selected = assignees.map(login => {
    const repositoryUser = repositoryUsers.get(login.toLowerCase());
    return {
      key: login,
      label: login,
      login,
      avatarUrl: repositoryUser?.avatarUrl ?? null,
      bot: repositoryUser?.bot ?? login.toLowerCase().endsWith('[bot]'),
      selected: true,
    };
  });
  return [
    ...selected,
    ...repoUsers
      .filter(user => !selectedLogins.has(user.login.toLowerCase()))
      .map(user => ({ key: user.login, label: user.login, login: user.login, avatarUrl: user.avatarUrl, bot: user.bot, selected: false })),
  ];
}

function labelColor(color?: string | null) {
  return `var(--label-${nearestLabelColor(color)})`;
}

