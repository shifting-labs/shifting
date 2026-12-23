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
import { CircleDot, Eye, FileDiff, GitPullRequest, Maximize2 } from 'lucide-react';
import React, { useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { parseGitHubReference, resolveGitHubReference, zoomReference } from '../githubReference';
import { DetailsButton, useScrolled } from '../WorkHeader';
import { LayerCovered, PageInTab, PageView, ZoomAsPage } from '../Zoom';
import type { IdeUnsavedChanges } from '../ide/contracts';
import { privateThreadSource } from '../pulls/PrivateThread';
import PullBrief from '../pulls/PullBrief';
import { RelatedPullRequestScope } from '../pulls/PullRequestWorkspace';
import { PendingReviewCards, pendingManualComments, pullReviewThreads, type CommitRange, type DiffAgentComment } from '../pulls/PullChanges';
import MergeButton from '../pulls/MergeBox';
import { reviewerOf } from '../pulls/reviewerOf';
import PullDetails, { PullColumns, TaskButtons, usePullDetails, type PullWork } from '../pulls/PullDetails';
import { LineDelta, type PrivateThreadsChoice, type PullHeaderHost } from '../pulls/PullRequestHeader';
import { usePullRequestTaskActions } from '../pulls/PullRequestTaskActions';
import { useViewer } from '../pulls/useViewer';
import { reviewWaits, SubmitReviewButton } from '../pulls/PullsScreen';
import type { PendingReviewCommentChange } from '../pulls/ReviewDrafts';
import PullRequestViews, { ChangesTools, type HeaderTab } from '../pulls/PullRequestViews';
import { AddPage, PageTabs, type PageTab } from './TaskTopBar';
import { parsePullRequestRef, RelatedPrList, sameRelated, type useRelatedPullRequests } from './RelatedPullRequests';
import RelatedPrView from './RelatedPrView';
import { issuePage, pullPage, type OpenPage, type useOpenPages } from './useOpenPages';
import AgentReviewTab, { LocalComments, ReviewStartFrame, type ReviewNavigationTarget } from '../pulls/agent-review/AgentReviewTab';
import { TaskSummary, type TaskReviewOptions } from '../pulls/agent-review/TaskReviewSummary';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { mergeReviewFindings, reviewWithDraft } from '../pulls/agent-review/model';
import { relativeTime } from '@shifting/ui/relativeTime';
import { taskInputs } from './lineage';
import { useReviewDraft } from '../pulls/usePendingReviewComments';
import CodeTestsTab from '../pulls/code-tests/CodeTestsTab';
import WorktreeChanges from '../pulls/code-tests/WorktreeChanges';
import type { CodeHostRef } from '../pulls/code-tests/contracts';
import type { LocalReviewThreadDto, LocalReviewThreads } from '../pulls/local-review/types';
import { useLocalReviewThreads } from '../pulls/local-review/useLocalReviewThreads';
import { canSubmitReview } from '../pulls/model';
import type { AgentChildSummaryDto, AgentTaskDto, InlineReviewCommentDto, PullRequestDto, RelatedPullRequestDto } from '../types';
import { workspaceReviewTaskRoute } from '../workspaces/model';
import type { PageTarget } from '../workListOpening';
import { useOutputWheel, type ApprovalDecider } from './AgentConversation';
import type { ReviewCardFocus } from './InstructionCard';
import SubagentsPanel from './SubagentsPanel';
import { NoPullRequestView, TaskChangesView, TaskPullRequestView, type TaskPullRequestChanges, type TaskPullRequestDetail } from './TaskPullRequestPanel';
import { findConversationReview } from './agentConversations';
import { DiscussionsPanel } from './discussions/DiscussionsPanel';
import type { TaskDiscussions } from './discussions/useTaskDiscussions';
import { useReviewCardFocus } from './reviewCardNavigation';
import type { FixableComment } from './taskFix';
import { agentDisplayName, type AgentNode, type TranscriptTurn } from './transcript';

export type PanelTab = 'pr' | 'files' | 'changes' | 'review' | 'code' | 'agents' | 'discussions';
/** Panel tabs that exist only once the conversation opens them, and close on their own ×. */
export type UtilityTab = Extract<PanelTab, 'agents' | 'discussions'>;

/**
 * The pages' tabs and the pull request's header stay put while only the selected view scrolls.
 *
 * The diff brings its own toolbar and scroller, so it mounts flush and fills the frame instead
 * of sitting inside a second scroller with its own padding.
 */
function PanelFrame({ label, head, details, aside, width, onScrollCapture, flush = false, overview = false, kept = null, keptShown = false, children }: {
  label: string;
  head: ReactNode;
  details: ReturnType<typeof usePullDetails>;
  /** The pull request's details, beside its own views. */
  aside?: ReactNode;
  width: number | null;
  onScrollCapture: ReturnType<typeof useScrolled>['onScrollCapture'];
  flush?: boolean;
  overview?: boolean;
  /**
   * A body kept mounted once visited (Tears of time, so its open files and drafts survive tab switches). It sits in the same
   * frame after the one header, so switching tabs never remounts the header or the frame the resize divider measures.
   */
  kept?: React.ReactNode;
  keptShown?: boolean;
  children?: React.ReactNode;
}): React.JSX.Element {
  const scrollRef = useRef<HTMLDivElement>(null);
  useOutputWheel(scrollRef);
  return (
    <aside className={`agt-panel${width === null ? ' is-alone' : ''}`} aria-label={label} style={width === null ? undefined : { width }} onScrollCapture={onScrollCapture}>
      {head}
      <PullColumns details={details} aside={aside}>
        {kept !== null && <div className="agt-panel__flush" hidden={!keptShown}>{kept}</div>}
        {keptShown ? null : flush
          ? <div className="agt-panel__flush">{children}</div>
          : <div className={overview ? 'pull-detail__body' : 'agt-panel__scroll'} ref={scrollRef}>{children}</div>}
      </PullColumns>
    </aside>
  );
}

/**
 * The side panel: the subagents this task delegated to, with one agent's own transcript when it
 * is opened, and the pull requests on the task's branch.
 *
 * Opening an agent filters the task's existing events by its thread; it is not another route and
 * not a second subscription. Once retention has removed the transcript the agent is still listed
 * from the task's kept summary, and opening it says its activity expired rather than inventing it.
 */
export default function TaskSidePanel({
  discussions, onJumpToPassage, onHoverDiscussion, discussionTurns, discussionFocus,
  agents, openAgent, expiredChildren, deleteAfter, transcript, now, tab: requestedTab, task = null, pullRequest,
  pullRequestError, pullRequestLoading, pullRequestChecked, onRefreshPullRequests,
  pullRequestDetail, pullRequestChanges, pullRequestCommitRange, pullRequestPendingComments,
  onPullRequestCommitRangeChange, onPullRequestPendingCommentsChange, workspaceId, branch, repository,
  activityChoice, onOpenAgent, onCloseAgent, onToggleActivity, onDecide, onSelectTab,
  onAskAgent, onAskAgentDisabled, onFixComment, localReview, reviewFocus, onCodeUnsavedChange,
  width, showAgents, utilityTabs, onCloseUtility, related, pages, onPickRelated: pickRelated, renderHeader, taskStatus, onShowTask, onFillWindow, onClose, actions, onOpenReviewTask, onPrivateThreads, logChoice = null, onToggleLog = () => {}, historyUnloaded = false, onLoadEarlier = () => {}, historyLoading = false,
}: {
  agents: AgentNode[];
  historyUnloaded?: boolean;
  historyLoading?: boolean;
  onLoadEarlier?: () => void;
  openAgent: string | null;
  expiredChildren: AgentChildSummaryDto[];
  deleteAfter: string | null;
  transcript: TranscriptTurn[];
  now: number;
  tab: PanelTab;
  /** The task whose worktree Tears of time reads. */
  task?: AgentTaskDto | null;
  /** The pull request on this task's branch, or null while the branch has none. */
  pullRequest: PullRequestDto | null;
  pullRequestError: string | null;
  pullRequestLoading: boolean;
  /** Whether a lookup has already answered, so a later one refreshes under the panel it filled. */
  pullRequestChecked: boolean;
  onRefreshPullRequests?: () => void;
  pullRequestDetail: TaskPullRequestDetail;
  pullRequestChanges: TaskPullRequestChanges;
  pullRequestCommitRange: CommitRange;
  pullRequestPendingComments: InlineReviewCommentDto[];
  onPullRequestCommitRangeChange: (range: CommitRange) => void;
  onPullRequestPendingCommentsChange: PendingReviewCommentChange;
  workspaceId?: string;
  /** The task's result branch and the repository a draft would target, for the empty state. */
  branch: string | null;
  repository: string | null;
  activityChoice: Record<string, boolean>;
  onOpenAgent: (threadId: string) => void;
  onCloseAgent: () => void;
  onToggleActivity: (id: string, open: boolean) => void;
  onDecide: ApprovalDecider;
  onSelectTab: (tab: PanelTab) => void;
  onAskAgent?: (comment: DiffAgentComment) => Promise<void>;
  onAskAgentDisabled?: string | null;
  onFixComment?: (comment: FixableComment) => Promise<'sent'>;
  localReview?: LocalReviewThreads;
  discussions?: TaskDiscussions;
  onJumpToPassage?: (target: { turnId: string; discussionId?: string }) => void;
  onHoverDiscussion?: (discussionId: string | null) => void;
  /** The answers the loaded transcript holds, so a thread's card can name the one it hangs under. */
  discussionTurns?: { turnId: string; ordinal: number; synopsis: string }[];
  /** The discussion a transcript footer asked to see, which opens its card. */
  discussionFocus?: { id: string } | null;
  reviewFocus?: ReviewCardFocus | null;
  /** Unsaved Tears of time files and text drafts, so the screen can identify what would be dropped. */
  onCodeUnsavedChange?: (changes: IdeUnsavedChanges) => void;
  /** Null while the panel has the page to itself. */
  width: number | null;
  showAgents: boolean;
  /** The Subagents and Discussions tabs the conversation opened, in the order it opened them. */
  utilityTabs: UtilityTab[];
  onCloseUtility: (tab: UtilityTab) => void;
  /** The pull requests around the task, and the pages open in tabs besides its own. */
  related: ReturnType<typeof useRelatedPullRequests>;
  pages: ReturnType<typeof useOpenPages>;
  onPickRelated: (item: RelatedPullRequestDto) => void;
  /** The header of the task's own pull request; absent before it has one. */
  renderHeader?: (host: PullHeaderHost) => ReactNode;
  taskStatus: 'running' | 'needs-you' | null;
  /** Brings the conversation back beside the pull request. */
  onShowTask: () => void;
  /** Leaves the pull request the whole window. */
  onFillWindow: () => void;
  /** Closes the panel, once its last tab is closed. */
  onClose: () => void;
  /** The window's own controls. */
  actions?: ReactNode;
  onOpenReviewTask: (target: PageTarget) => void;
  onPrivateThreads: (choice: PrivateThreadsChoice | null) => void;
  /** The agent whose log the user opened, or "!thread" for one they folded; live agents open by default. */
  logChoice?: string | null;
  onToggleLog?: (choice: string) => void;
}): React.JSX.Element {
  const codeAvailable = workspaceId !== undefined && task !== null && task.checkoutRemovedAt === null;
  const tab = requestedTab === 'changes' && pullRequest !== null ? 'files' : requestedTab;
  // Mounted on first visit and then kept, like the PR page's Tears of time tab.
  const [codeVisited, setCodeVisited] = useState(false);
  if (tab === 'code' && !codeVisited) setCodeVisited(true);
  const [changesVisited, setChangesVisited] = useState(false);
  if (tab === 'changes' && !changesVisited) setChangesVisited(true);
  const [summaryVisited, setSummaryVisited] = useState(false);
  if (tab === 'review' && !summaryVisited) setSummaryVisited(true);
  const reviewContainer = useRef<HTMLDivElement>(null);
  useReviewCardFocus(reviewContainer, reviewFocus, tab === 'review');
  const [projectedReview, setReview] = useState<AgentReviewDto | null>(null);
  const { draft } = useReviewDraft(pullRequest, workspaceId);
  const review = useMemo(() => reviewWithDraft(projectedReview, draft), [projectedReview, draft]);
  const updateReview = useCallback((value: AgentReviewDto) => setReview(current => mergeReviewFindings(current, value)), []);
  const [reviewLoading, setReviewLoading] = useState(true);
  const [reviewError, setReviewError] = useState<string | null>(null);
  const [reviewReload, setReviewReload] = useState(0);
  const [reviewNavigation, setReviewNavigation] = useState<ReviewNavigationTarget | null>(null);
  const [focusFindingId, setFocusFindingId] = useState<string | null>(null);
  const [changesToolbar, setChangesToolbar] = useState<HTMLElement | null>(null);
  const navigateToChanges = (target: ReviewNavigationTarget): void => {
    setReviewNavigation(target);
    setFocusFindingId(null);
    if (pullRequest !== null) onPullRequestCommitRangeChange(null);
    onSelectTab(pullRequest === null ? 'changes' : 'files');
  };
  const showReviewedChanges = review !== null && (!codeAvailable || reviewNavigation !== null);
  const changesHost: CodeHostRef | null = showReviewedChanges ? { kind: 'review', reviewId: review.id }
    : codeAvailable ? { kind: 'task', taskId: task.id, workspaceId } : null;
  const prRepo = pullRequest?.repo;
  const prNumber = pullRequest?.number;
  const covered = React.useContext(LayerCovered);
  const prLocalReview = useLocalReviewThreads(prRepo === undefined || prNumber === undefined ? null : {
    repo: prRepo, number: prNumber, workspaceId,
  }, { active: !covered });
  // The task hook accepts new comments immediately; the PR hook adds discussions from other tasks.
  const localSources = new Map<string, { thread: LocalReviewThreadDto; actions: LocalReviewThreads }>();
  for (const source of [localReview, prLocalReview]) {
    if (source === undefined) continue;
    for (const thread of source.threads) {
      if (thread.repo.toLowerCase() === prRepo?.toLowerCase() && thread.number === prNumber
        && (localSources.get(thread.id)?.thread.version ?? -1) < thread.version) {
        localSources.set(thread.id, { thread, actions: source });
      }
    }
  }
  const localThreads: LocalReviewThreads = {
    threads: [...localSources.values()].map(value => value.thread).sort((left, right) => left.createdAt.localeCompare(right.createdAt)),
    viewer: localReview?.viewer ?? prLocalReview.viewer,
    // Replies go to this task's agent, so they wait for what the task waits for, such as a running follow-up.
    disabledReason: localReview?.disabledReason,
    learningDisabledReason: localReview?.learningDisabledReason,
    onReply: (id, body) => (localSources.get(id)?.actions ?? prLocalReview).onReply(id, body),
    onResolve: (id, resolved) => (localSources.get(id)?.actions ?? prLocalReview).onResolve(id, resolved),
    onRetry: (id, messageId) => (localSources.get(id)?.actions ?? prLocalReview).onRetry(id, messageId),
  };
  // Questions once asked on the agent's own summary cards belong to the task alone; they stay listed with its private comments.
  const cardQuestions = localReview?.threads.filter(thread => thread.learningAnchor != null) ?? [];
  const actionsOf = (id: string): LocalReviewThreads => localReview !== undefined && cardQuestions.some(thread => thread.id === id) ? localReview : localThreads;
  const summaryThreads: LocalReviewThreads = cardQuestions.length === 0 ? localThreads : {
    ...localThreads, threads: [...cardQuestions, ...localThreads.threads],
    onReply: (id, body) => actionsOf(id).onReply(id, body),
    onResolve: (id, resolved) => actionsOf(id).onResolve(id, resolved),
    onRetry: (id, messageId) => actionsOf(id).onRetry(id, messageId),
  };
  const reviewIdentity = `${workspaceId ?? ''}:${task?.id ?? `${prRepo ?? ''}#${prNumber ?? ''}`}`;
  const loadedReviewIdentity = useRef(reviewIdentity);
  useEffect(() => {
    if (loadedReviewIdentity.current !== reviewIdentity) setReview(null);
    loadedReviewIdentity.current = reviewIdentity;
    setReviewError(null);
    setReviewLoading(true);
    setReviewNavigation(null);
    setFocusFindingId(null);
    if (workspaceId === undefined || (!task?.interactive && (prRepo === undefined || prNumber === undefined))) {
      setReviewLoading(false);
      return;
    }
    let active = true;
    void findConversationReview(window.bridge, workspaceId, task?.interactive ? task.id : undefined,
      prRepo === undefined || prNumber === undefined ? undefined : { repo: prRepo, number: prNumber })
      .then(value => { if (active) setReview(value); })
      .catch(failure => { if (active) setReviewError(failure instanceof Error ? failure.message : 'Unable to load review'); })
      .finally(() => { if (active) setReviewLoading(false); });
    return () => { active = false; };
  }, [workspaceId, prRepo, prNumber, reviewReload, task?.id, task?.interactive, reviewIdentity]);
  // This task's agent replies on findings from its own turns, which the review's events never report. Re-reading the review whenever the
  // active turn changes shows a finished turn's replies, also when a queued turn starts right behind it.
  const shownReview = useRef(review);
  shownReview.current = review;
  const activeTurn = task?.mutationClaim?.kind === 'TURN' ? task.mutationClaim.ownerId : null;
  useEffect(() => {
    const shown = shownReview.current;
    if (shown === null) return;
    void Promise.resolve().then(() => window.bridge.getAgentReview(shown.id))
      .then(value => setReview(current => current?.id === shown.id ? mergeReviewFindings(current, value) : current), () => {});
  }, [activeTurn]);
  const privateThreads = discussions === undefined || pullRequest === null || task?.interactive !== true ? undefined
    : { ...privateThreadSource(discussions, pullRequest, undefined, workspaceId), agent: 'DEVELOPER' as const, taskId: task.id, fix: onFixComment, fixDisabledReason: onAskAgentDisabled };
  const agentCount = agents.length + expiredChildren.length;
  const shownUtilities = utilityTabs.filter(utility => (utility === 'agents' ? showAgents : discussions !== undefined));
  const ownRepo = pullRequest?.repo ?? repository ?? '';
  const beside = width !== null;
  const utility = tab === 'agents' || tab === 'discussions' ? tab : null;
  // Another page stays in its tab while one of the conversation's own is in front.
  const page = utility === null && beside ? pages.shown : null;
  const ownView = useRef<PanelTab>('pr');
  if (utility === null) ownView.current = tab;
  const view: HeaderTab | null = tab === 'agents' || tab === 'discussions' ? null : tab === 'pr' ? 'overview' : tab;
  const details = usePullDetails(view, pullRequest === null ? 'task' : `${pullRequest.repo}#${pullRequest.number}`);
  const { scrolled, onScrollCapture } = useScrolled(`${tab}:${prNumber ?? ''}`);
  const [heading, setHeading] = useState<HTMLElement | null>(null);
  const pageView = useContext(PageView);
  const viewerLogin = useViewer(true)?.login;
  const authored = pullRequest !== null && (pullRequest.origin === 'AUTHORED'
    || (viewerLogin !== undefined && pullRequestDetail.detail?.author?.toLowerCase() === viewerLogin.toLowerCase()));
  const pullRequestNotice = pullRequestError !== null
    ? <div className="agt-note" role="status">
        Could not refresh this task&apos;s pull request. {pullRequestError}{' '}
        {onRefreshPullRequests !== undefined && <Button variant="outline" size="sm"
          type="button" className="agt-action" disabled={pullRequestLoading} onClick={onRefreshPullRequests}
        >{pullRequestLoading ? 'Retrying…' : 'Retry'}</Button>}
      </div>
    : pullRequest === null && pullRequestLoading && !pullRequestChecked
      ? <div className="agt-muted agt-panel__empty" role="status">Checking for a pull request…</div>
      : null;
  const reviewable = pullRequest !== null && pullRequestDetail.detail !== null && pullRequestDetail.detail.state?.toLowerCase() === 'open';
  const reviewReady = reviewWaits(pullRequestPendingComments, review);
  const submitReview = reviewable && pullRequestDetail.detail !== null && <SubmitReviewButton pr={pullRequest} detail={pullRequestDetail.detail}
    review={review} onReviewChange={updateReview} pendingComments={pullRequestPendingComments} onReviewSubmitted={pullRequestDetail.replace} />;
  const detail = pullRequestDetail.detail;
  const taskActions = usePullRequestTaskActions({
    repo: prRepo, number: prNumber, title: pullRequest?.title, authored, open: reviewable, workspaceId, loading: reviewLoading, contextError: reviewError, review, existingTask: task?.interactive === true,
    onRetryContext: () => setReviewReload(value => value + 1), onOpen: onOpenReviewTask,
  });
  const openPage = (target: OpenPage): void => {
    if (utility !== null) onSelectTab(ownView.current);
    pages.show(target, ownView.current);
  };
  const openInput: NonNullable<PullWork['onOpenInput']> = ({ target, title }) => {
    // A Jira ticket has its own window over the app.
    if (!beside || pageView === null || target.kind === 'jira') zoomReference(target);
    else openPage(issuePage(target, title));
  };
  const findings = review === null ? null : reviewerOf(review);
  const work: PullWork = {
    tasks: [
      ...task?.interactive === true ? [{ kind: 'development' as const, title: task.title, status: beside ? null : taskStatus,
        says: taskStatus === 'running' ? 'Working' : taskStatus === 'needs-you' ? 'Needs you' : relativeTime(task.updatedAt), open: beside, onOpen: onShowTask }] : [],
      ...review !== null && findings !== null ? [{ kind: 'review' as const, title: findings.title, status: findings.status, says: findings.says, open: false,
        onOpen: () => onOpenReviewTask({ kind: 'review', workspaceId: review.workspaceId, reviewId: review.id }) }] : [],
    ],
    start: taskActions.choices, notes: taskActions.notes, task, related, onPick: pickRelated, onOpenInput: openInput,
  };
  const openReference = async (text: string): Promise<boolean> => {
    const pull = parsePullRequestRef(text);
    if (pull !== null) { openPage(pullPage(pull.repo, pull.number)); return true; }
    const reference = parseGitHubReference(text);
    const found = reference === null ? null : await resolveGitHubReference(reference);
    if (reference !== null && found?.kind === 'issue' && found.workspaceId) {
      openInput({ kind: 'issue', label: `#${reference.number}`, title: found.issue.title, target: { kind: 'issue', workspaceId: found.workspaceId, repo: `${reference.owner}/${reference.repo}`, number: reference.number } });
      return true;
    }
    if (reference !== null && found?.kind === 'pull') { openPage(pullPage(`${reference.owner}/${reference.repo}`, reference.number)); return true; }
    if (!/^https?:\/\//i.test(text)) return false;
    await window.bridge.openInAppBrowser(text);
    return true;
  };
  const closeOwn = (): void => {
    if (pages.pages.length === 0 && shownUtilities.length === 0) { onClose(); return; }
    pages.closeOwn();
    if (pages.pages.length === 0) onSelectTab(shownUtilities[0]);
  };
  const closePage = (key: string): void => {
    if (!pages.own && pages.pages.length === 1 && shownUtilities.length === 0) onClose();
    pages.close(key);
  };
  const pageTab = (open: OpenPage): PageTab => ({ key: open.key, label: open.label, title: open.title, onClose: () => closePage(open.key),
    icon: open.target.kind === 'pull' ? <GitPullRequest aria-hidden="true" /> : <CircleDot aria-hidden="true" /> });
  const tabs: PageTab[] = [
    ...pages.pages.filter(open => open.key === pages.source?.key).map(pageTab),
    ...!pages.own ? [] : [{ key: 'own', label: pullRequest === null ? 'Changes' : `#${pullRequest.number}`, title: pullRequest?.title ?? 'This task’s changes',
      icon: pullRequest === null ? <FileDiff aria-hidden="true" /> : <GitPullRequest aria-hidden="true" />, onClose: closeOwn }],
    ...pages.pages.filter(open => open.key !== pages.source?.key).map(pageTab),
    ...shownUtilities.map(open => ({ key: open, label: open === 'agents' ? 'Subagents' : 'Discussions',
      count: open === 'agents' ? agentCount : discussions?.discussions.length ?? 0, onClose: () => onCloseUtility(open) })),
  ];
  const selectTab = (key: string): void => {
    if (key === 'agents' || key === 'discussions') { onSelectTab(key); return; }
    if (utility !== null) onSelectTab(ownView.current);
    const target = pages.pages.find(open => open.key === key);
    if (target === undefined) pages.showOwn();
    else pages.show(target, ownView.current);
  };
  const known = (key: string): boolean => tabs.some(open => open.key === key);
  const add = <AddPage onOpen={openReference} choices={[
    // Without a pull request there are no details to list it in.
    ...pullRequest !== null || review === null || findings === null ? [] : [{ id: 'review', label: findings.title, icon: <Eye aria-hidden="true" />,
      run: () => onOpenReviewTask({ kind: 'review', workspaceId: review.workspaceId, reviewId: review.id }) }],
    ...pages.own ? [] : [{ id: 'own', label: pullRequest === null ? 'Changes' : `#${pullRequest.number} ${pullRequest.title}`, icon: pullRequest === null ? <FileDiff aria-hidden="true" /> : <GitPullRequest aria-hidden="true" />,
      run: () => { if (utility !== null) onSelectTab(ownView.current); pages.showOwn(); } }],
    ...related.items.flatMap(item => item.pullRequest === null || (pullRequest !== null && sameRelated(item, pullRequest)) || known(pullPage(item.repo, item.pullRequest.number).key) ? []
      : [{ id: `${item.repo}#${item.pullRequest.number}`, label: `#${item.pullRequest.number} ${item.pullRequest.title}`, icon: <GitPullRequest aria-hidden="true" />, run: () => pickRelated(item) }]),
    ...(task === null ? [] : taskInputs(task)).flatMap(({ target, ...input }) => target?.kind !== 'issue' ? [] : [{ id: input.label ?? 'issue', label: [input.label, input.title].filter(Boolean).join(' '),
      icon: <CircleDot aria-hidden="true" />, run: () => openInput({ ...input, target }) }]),
  ]} />;
  const fill = page === null ? pullRequest === null || utility !== null ? null : onFillWindow
    : () => zoomReference(page.target);
  const strip = beside && <PageTabs tabs={tabs} active={utility ?? page?.key ?? 'own'} onSelect={selectTab} add={add} tools={<>
    {fill !== null && <Button variant="ghost" size="icon-sm" type="button" className="page-tabs__fill" aria-label="Fill the window" title={page === null ? 'Fill the window' : 'Open on its own page'} onClick={fill}><Maximize2 aria-hidden="true" /></Button>}
    {page === null && utility === null && detail !== null && <DetailsButton shown={details.shown} onToggle={details.onToggle} />}
    {actions}
  </>} />;
  const activity = detail?.recentActivity.filter(item => ['commented', 'reviewed', 'review_thread'].includes(item.eventType)).length;
  const views = <PullRequestViews label="Side panel" changes={pullRequest === null ? 'changes' : 'files'} tab={view} counts={{ overview: activity, changes: detail?.changedFiles }}
    onTab={key => onSelectTab(key === 'overview' ? 'pr' : key)} codeDisabled={codeAvailable ? undefined : 'The task’s worktree is unavailable'}
    end={detail !== null && <LineDelta additions={detail.additions} deletions={detail.deletions} />} />;
  const conflictFix = task?.interactive === true && workspaceId !== undefined ? { workspaceId, developerTask: { workspaceId, taskId: task.id }, authored } : undefined;
  const header = renderHeader?.({ beside, compact: tab !== 'pr' || scrolled, heading: tab === 'pr' ? heading : null, views,
    details: detail === null ? undefined : { shown: details.shown, onToggle: details.onToggle, status: taskStatus },
    act: <>
      <TaskButtons tasks={work.tasks} start={work.start} />
      {(reviewReady || !authored) && submitReview}
      {pullRequest !== null && detail !== null && <MergeButton pr={pullRequest} detail={detail} conflictFix={conflictFix} mergeVerdict={review?.mergeVerdict}
        onRefresh={pullRequestDetail.refresh} onDetailUpdate={pullRequestDetail.update} />}
    </>,
    actions: beside ? undefined : actions }) ?? views;
  const changesRow = <ChangesTools onToolbar={setChangesToolbar}>{!reviewReady && authored && submitReview}</ChangesTools>;
  const aside = pullRequest !== null && detail !== null && <PullDetails pr={pullRequest} detail={detail} work={work} over={details.over} contributorsWorkspaceId={workspaceId} workspaceId={workspaceId}
    onRefresh={pullRequestDetail.refresh} onDetailUpdate={pullRequestDetail.update} />;
  // In its own header, a page of the pull request's shows its details; a page without them shows their button in the strip alone.
  const frame = { width, details: utility === null ? details : { ...details, shown: false }, onScrollCapture };
  const codeBody = !codeAvailable && tab === 'code' ? <div className="agt-panel__empty">The task&apos;s worktree is unavailable.</div>
    : codeAvailable && (codeVisited || tab === 'code') ? (
    <div className="pull-detail__code" hidden={tab !== 'code'}>
      <CodeTestsTab
        detail={detail ?? undefined}
        workspaceId={workspaceId}
        review={review}
        task={task}
        onReviewChange={updateReview}
        active={tab === 'code'}
        ownReviewStream
        onUnsavedChange={onCodeUnsavedChange}
        comments={detail === null || pullRequest === null ? undefined : {
          repo: pullRequest.repo,
          number: pullRequest.number,
          workspaceId,
          canReview: canSubmitReview(pullRequest, detail),
          threads: pullReviewThreads(pullRequest, detail, workspaceId, pullRequestDetail.refresh, pullRequestDetail.update),
          viewer: null,
          pending: pullRequestPendingComments,
          onPendingChange: onPullRequestPendingCommentsChange,
          onDetailChange: pullRequestDetail.replace,
          localReview: localThreads,
          onAskAgent: onAskAgentDisabled == null ? onAskAgent : undefined,
          onOpenFindingInReview: findingId => { setFocusFindingId(findingId); onSelectTab('review'); },
        }} />
    </div>
  ) : null;
  const taskReview: TaskReviewOptions | undefined = task !== null && task.interactive && workspaceId !== undefined
    && (review === null || review.sourceTaskId === task.id) ? {
    workspaceId, active: tab === 'review', onReviewChange: setReview,
    focusFindingId, focusReviewCard: reviewFocus, onNavigateToChanges: navigateToChanges,
  } : undefined;
  const pendingReview = pullRequest === null ? undefined : { count: pendingManualComments(draft?.items ?? []).length, cards: <PendingReviewCards items={draft?.items ?? []}
    repository={pullRequest.repo} number={tab === 'review' ? pullRequest.number : undefined} route={workspaceId} onChange={onPullRequestPendingCommentsChange} /> };
  const summaryRepo = pullRequest?.repo ?? repository ?? '';
  // A development task's work has a brief, which is its pull request's too once it has one; any other task has none.
  const briefWorkspace = task?.interactive === true ? workspaceId : undefined;
  // The frame does not scroll: the brief's page is a native view, which cannot sit inside a scroller.
  const summaryBody = summaryVisited ? <div className="pull-detail__body pull-detail__review" ref={reviewContainer} hidden={tab !== 'review'}>
    {task !== null && taskReview !== undefined
      ? <TaskSummary key={task.id} task={task} options={taskReview} repo={summaryRepo}
        pull={pullRequest === null ? null : { number: pullRequest.number, headSha: detail?.headSha ?? null, title: detail?.title ?? null, author: detail?.author ?? null }} pending={pendingReview} localReview={summaryThreads} />
      : <PullBrief workspaceId={briefWorkspace} repo={summaryRepo} number={pullRequest?.number} title={detail?.title} author={detail?.author} taskId={briefWorkspace === undefined ? undefined : task?.id}
        headSha={detail?.headSha ?? null} active={tab === 'review'}>
        {brief => review !== null
          ? <AgentReviewTab detail={detail ?? undefined} workspaceId={workspaceId} viewer={null} review={review} onReviewChange={updateReview} brief={brief}
            pending={pendingReview} localReview={summaryThreads} focusFindingId={focusFindingId} ownStream={tab === 'review'}
            onOpenWorkspace={() => { window.location.hash = workspaceReviewTaskRoute(review.workspaceId, review.id); }} onNavigateToChanges={navigateToChanges} />
          : <ReviewStartFrame brief={brief} after={<LocalComments localReview={summaryThreads} />}>
            {pullRequest !== null && reviewLoading ? <div className="sm-row" role="status"><span className="sm-muted">Loading review cards…</span></div>
              : reviewError !== null ? <div className="sm-row" role="alert"><span className="sm-ell">{reviewError}</span><span className="sm-gap" />
                <Button variant="outline" size="sm" type="button" className="sm-btn" onClick={() => setReviewReload(value => value + 1)}>Retry</Button></div>
              : <div className="sm-row"><span className="sm-muted">No review yet.</span></div>}
          </ReviewStartFrame>}
      </PullBrief>}
  </div> : null;
  const changesBody = pullRequest === null && changesVisited ? <div className="pull-detail__changes" hidden={tab !== 'changes'}>
    {changesHost !== null ? <WorktreeChanges key={changesHost.kind === 'review' ? changesHost.reviewId : changesHost.taskId}
        reviewNavigation={reviewNavigation} review={review} onReviewChange={updateReview}
        onOpenInReview={findingId => { setFocusFindingId(findingId); onSelectTab('review'); }}
        host={changesHost} active={tab === 'changes'} toolbarTarget={changesToolbar} />
    : <div className="agt-panel__empty">The task&apos;s worktree is unavailable.</div>}
  </div> : null;
  const keptPanels = { kept: <>{codeBody}{summaryBody}{changesBody}</>, keptShown: tab === 'code' || tab === 'review' || tab === 'changes' };
  // One shape on every page, so moving between them keeps the tabs mounted.
  const pageHead = <>{strip}{null}{null}</>;
  const ownHead = (toolbar: ReactNode = null) => <>{strip}{header}{toolbar}{taskActions.dialog}</>;
  if (page !== null) {
    const { target } = page;
    // Mentions and manual links have no task. Only reuse this workspace for its own repository.
    const relatedTo = target.kind !== 'pull' ? undefined : related.items.find(item => sameRelated(item, target));
    const pageWorkspaceId = target.kind !== 'pull' ? undefined : relatedTo?.task?.workspaceId ?? (target.repo.toLowerCase() === ownRepo.toLowerCase() ? workspaceId : undefined);
    return <PanelFrame key="panel" label={page.title ?? page.label} head={pageHead} {...frame} details={{ ...details, shown: false }} {...keptPanels} keptShown={false} flush>
      {target.kind === 'pull'
        ? <RelatedPullRequestScope key={`${pageWorkspaceId ?? ''}:${page.key}`} workspaceId={pageWorkspaceId} repository={target.repo}>
            <RelatedPrView repo={target.repo} number={target.number} work={{ tasks: [], start: [], task: null, related, onPick: pickRelated }} />
          </RelatedPullRequestScope>
        : <PageInTab.Provider value><ZoomAsPage.Provider value><div className="page-in-tab" key={page.key}>{pageView?.(target, () => closePage(page.key))}</div></ZoomAsPage.Provider></PageInTab.Provider>}
    </PanelFrame>;
  }
  if (tab === 'discussions' && discussions !== undefined) {
    return <PanelFrame key="panel" label="Discussions" head={pageHead} {...frame} {...keptPanels}>
      <DiscussionsPanel discussions={discussions} repository={repository} turns={discussionTurns} focus={discussionFocus}
        onJump={onJumpToPassage} onHover={onHoverDiscussion} />
    </PanelFrame>;
  }
  if (keptPanels.keptShown) return <PanelFrame key="panel"
    label={tab === 'code' ? 'Code' : tab === 'review' ? 'Summary' : 'Changes'} head={ownHead(tab === 'changes' || (tab === 'code' && reviewable) ? changesRow : null)}
    aside={aside} {...frame} flush {...keptPanels} />;
  if (tab === 'pr') {
    return (
      <PanelFrame key="panel" label={pullRequest === null ? 'Pull request' : `Pull request #${pullRequest.number}`} head={ownHead()} aside={aside} {...frame} overview={pullRequest !== null} {...keptPanels}>
        {pullRequestNotice}
        {pullRequest === null
          ? pullRequestNotice === null && <>
            <NoPullRequestView branch={branch} onCheck={onRefreshPullRequests} checking={pullRequestLoading} />
            {task?.interactive === true && <div className="rel-nopr"><RelatedPrList items={related.items} current={null} ownRepo={ownRepo} onPick={pickRelated}
              onLink={related.link} onUnlink={related.unlink} /></div>}
          </>
          : (
            <TaskPullRequestView localReview={localThreads} privateThreads={privateThreads}
              key={`${pullRequest.repo.toLowerCase()}#${pullRequest.number}`}
              pr={pullRequest}
              workspaceId={workspaceId}
              onHeading={beside ? undefined : setHeading}
              detail={pullRequestDetail.detail}
              loading={pullRequestDetail.loading}
              error={pullRequestDetail.error}
              onRefresh={pullRequestDetail.refresh}
              onDetailUpdate={pullRequestDetail.update}
              onDetailChange={pullRequestDetail.replace}
              onPrivateThreads={onPrivateThreads}
            />
          )}
      </PanelFrame>
    );
  }
  if (tab === 'files') {
    return (
      <PanelFrame key="panel" label="Changes" head={ownHead(changesRow)} aside={aside} {...frame} flush={pullRequest !== null} {...keptPanels}>
        {pullRequestNotice}
        {(pullRequest !== null || pullRequestNotice === null) && <TaskChangesView
          pr={pullRequest}
          detail={pullRequestDetail.detail}
          changes={pullRequestChanges}
          toolbarTarget={changesToolbar}
          workspaceId={workspaceId}
          commitRange={pullRequestCommitRange}
          reviewDraft={draft}
          pendingComments={pullRequestPendingComments}
          localReview={localThreads}
          agentReview={review === null ? undefined : { review, viewer: null, navigation: reviewNavigation,
            onReviewChange: setReview, onOpenInReview: findingId => { setFocusFindingId(findingId); onSelectTab('review'); } }}
          onAskAgent={onAskAgent}
          onAskAgentDisabled={onAskAgentDisabled}
          onCommitRangeChange={onPullRequestCommitRangeChange}
          onPendingCommentsChange={onPullRequestPendingCommentsChange}
          onRefresh={pullRequestDetail.refresh}
          onDetailUpdate={pullRequestDetail.update}
          onDetailChange={pullRequestDetail.replace}
        />}
      </PanelFrame>
    );
  }
  const agentLabel = agents.find(agent => agent.threadId === openAgent)?.label
    ?? expiredChildren.find(agent => agent.threadId === openAgent)?.label ?? 'Agent';
  return <PanelFrame key="panel" label={openAgent === null ? 'Subagents' : `Agent: ${agentDisplayName(agentLabel)}`} head={pageHead} {...frame} {...keptPanels}>
    <SubagentsPanel agents={agents} openAgent={openAgent} expiredChildren={expiredChildren} deleteAfter={deleteAfter}
      transcript={transcript} now={now} repository={repository} activityChoice={activityChoice}
      onOpenAgent={onOpenAgent} onCloseAgent={onCloseAgent} onToggleActivity={onToggleActivity} onDecide={onDecide}
      logChoice={logChoice} onToggleLog={onToggleLog} historyUnloaded={historyUnloaded}
      onLoadEarlier={onLoadEarlier} historyLoading={historyLoading} />
  </PanelFrame>;
}
