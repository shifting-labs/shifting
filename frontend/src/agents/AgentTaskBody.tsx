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

import McpServerPicker from './McpServerPicker';
import { Archive, ArchiveRestore, CircleCheck, ListChecks, Pin, PinOff, SquarePen } from 'lucide-react';
import React, { useCallback, useContext, useEffect, useMemo, useState, useSyncExternalStore, type ComponentProps } from 'react';
import '../css/agents.css';
import type { IdeUnsavedChanges } from '../ide/contracts';
import { useNoticeSource } from '../notices/useNoticeSource';
import type { CommitRange, DiffAgentComment } from '../pulls/PullChanges';
import { createPortal } from 'react-dom';
import { PendingReviewComments, type PendingReviewCommentChange } from '../pulls/ReviewDrafts';
import type { LocalReviewThreads } from '../pulls/local-review/types';
import { isDeepSeekKeyLane, providerAvailable } from '../settings/model';
import type { AgentPendingApprovalDto, AgentProviderStatus, DevelopmentAutomationDto, InlineReviewCommentDto, ModelOptionDto, PullRequestDto, RelatedPullRequestDto } from '../types';
import {
  AgentConversation,
  ConversationComposer,
  ConversationQueue,
  modelName,
  serviceTierName,
  Spinner,
  useConversationHistory,
  type ApprovalDecider,
  type AttachmentPreview
} from './AgentConversation';
import { AutomationControl, AutomationPill } from './AutomationControl';
import { PlanButton, type PlanState } from './PlanButton';
import { BackportChainCard, useBackportChains } from './BackportChains';
import type { ReviewCardFocus, ReviewRequestTarget } from './InstructionCard';
import { TaskSourceAttachment } from './TaskSourceAttachment';
import { useTaskWorkItem } from './WorkItemPrompt';
import { LinkedWorkCard, LinkedWorkRequest, SplitChips, SplitWaitRows, useLinkedWorkspaceWork } from './LinkedWorkspaceWork';
import RunNumbers, { NeedsDecision, runUsage } from './RunNumbers';
import { sameRelated, useRelatedPullRequests, WorkRelation, type RelatedKey } from './RelatedPullRequests';
import { taskInputs } from './lineage';
import PullRequestHeader, { BranchName, type PrivateThreadsChoice, type PullHeaderHost } from '../pulls/PullRequestHeader';
import { setPinned, usePinnedItems } from '../home/pinned';
import { useRenameDraft } from '../renameDraft';
import { openInPlace } from '../workListOpening';
import WorkHeader, { useScrolled } from '../WorkHeader';
import { ZoomAsPage } from '../Zoom';
import RepoCrumb from '../RepoCrumb';
import TaskPaneDivider, { useTaskPane } from './TaskPaneDivider';
import { NO_PULL_REQUEST_CHANGES, NO_PULL_REQUEST_DETAIL, samePullRequest, taskPullRequest, type TaskPullRequestChanges, type TaskPullRequestDetail } from './TaskPullRequestPanel';
import { ProviderRecoveryCard, RecoveryCard, TerminalSummary } from './TaskRecovery';
import TaskSidePanel, { type PanelTab, type UtilityTab } from './TaskSidePanel';
import { ciActivity, ciMessage, ciMessageUnavailable, ciWaitsWithoutYou } from './ciAutofix';
import { pasteImage } from './clipboard';
import { cacheJiraLinks, zoomReference } from '../githubReference';
import { automationSteps, developmentQuestion, mergeLabel } from './developmentAutomation';
import type { SelectedPassage } from './discussions/DiscussableAnswer';
import { discussionTurnSummaries } from './discussions/DiscussionsPanel';
import type { TaskDiscussions } from './discussions/useTaskDiscussions';
import { renderMarkdown } from './markdown';
import {
  acceptsImages,
  canComplete,
  canQueue,
  canSend,
  canSteer,
  historyAfter,
  historyBefore,
  retryableInput,
  runtimeStatus,
  type AgentRuntimeStatus,
  type AgentTaskState,
  type TaskDraft,
} from './model';
import type { FixableComment } from './taskFix';
import { taskArchived } from './taskStatus';
import { activeAgents, currentPlan, projectAgents, projectTranscript, settleFinalTurn, withApprovalAuthority, type PlanStep, type TranscriptTurn } from './transcript';
import { contextLine, taskLog } from '../home/taskActivity';

const CONNECTION_TEXT: Record<string, string> = {
  connecting: 'Connecting — loading task history…',
  open: 'Live',
  failed: 'Disconnected',
};

/**
 * The task's name, and the control that changes it: click to edit, Enter or blur to keep, Escape
 * to drop. While the background naming request runs, the title is a compact first-message
 * fallback and reads as provisional.
 */
/**
 * What the connection strip says.
 *
 * Reconnecting names the sequence it is resuming from, because "catching up" without a resume
 * point asks the user to take the claim that nothing was lost on faith.
 */
function connectionText(state: AgentTaskState): string {
  if (state.connection === 'reconnecting') {
    return `Reconnecting — catching up from event ${state.lastSequence}. Nothing is lost.`;
  }
  const text = CONNECTION_TEXT[state.connection] ?? state.connection;
  return state.connectionDetail === null ? text : `${text} — ${state.connectionDetail}`;
}

const STATUS_LABELS: Record<AgentRuntimeStatus, string> = {
  loading: 'Connecting',
  idle: 'Idle',
  running: 'Running',
  closing: 'Closing',
  recovery: 'Shutdown blocked',
  completed: 'Completed',
  failed: 'Failed',
};

/** Why Complete is unavailable, told on the button rather than left to be guessed. */
function completeTitle(status: AgentRuntimeStatus, state: AgentTaskState): string {
  if (state.task?.developmentContinuationUnfinished) return 'Available when automation finishes';
  switch (status) {
    case 'idle':
      return canComplete(state)
        ? 'Mark it complete'
        : 'Run or remove every waiting queued message first';
    case 'recovery':
      return 'Available after agent shutdown is verified';
    case 'closing':
      return 'Closing…';
    default:
      return 'Available when the task is idle';
  }
}

/** The task's part of the header's menu. A choice without a handler is left out, as in a static render. */
export function taskMenu(state: AgentTaskState, { pinned, onPin, onRename, onComplete, onArchive }: {
  pinned: boolean;
  onPin?: () => void;
  onRename?: () => void;
  onComplete: () => void;
  onArchive?: (archived: boolean) => void;
}): NonNullable<PullHeaderHost['taskChoices']> {
  const { task } = state;
  if (task === null) return [];
  const archived = taskArchived(task);
  return [
    ...onRename === undefined ? [] : [{ id: 'rename', label: 'Rename', icon: <SquarePen aria-hidden="true" />, hint: '', run: onRename }],
    ...onPin === undefined ? [] : [{ id: 'pin-task', label: pinned ? 'Unpin the task' : 'Pin the task', icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, hint: '', run: onPin }],
    ...task.state !== 'OPEN' ? [] : [{ id: 'complete', label: 'Mark complete', icon: <CircleCheck aria-hidden="true" />, hint: '', title: completeTitle(runtimeStatus(state), state),
      disabled: state.sending || !canComplete(state), run: onComplete }],
    ...onArchive === undefined ? [] : [{ id: 'archive', label: archived ? 'Restore' : 'Archive', icon: archived ? <ArchiveRestore aria-hidden="true" /> : <Archive aria-hidden="true" />, hint: '',
      disabled: state.sending, run: () => onArchive(!archived) }],
  ];
}

function TaskQueue({ composer, editEnabled, ...props }: React.ComponentProps<typeof ConversationQueue> & { composer: TaskDraft }) {
  const isEmpty = () => composer.read() === '';
  const empty = useSyncExternalStore(composer.subscribe, isEmpty, isEmpty);
  return <ConversationQueue {...props} editEnabled={editEnabled && empty} />;
}

function DraftControls({ composer, children }: { composer: TaskDraft; children: (text: string) => React.ReactNode }) {
  const text = useSyncExternalStore(composer.subscribe, composer.read, composer.read);
  return children(text);
}

/** The task view renders supplied task state; AgentTaskScreen owns its stream, actions, and clock. */
export function AgentTaskBody({
  state, models, onSend: send, onCancel, onComplete, onDecide, composer, onCompose, onSelectModel, onSelectMcpServers,
  discussions, onSelectPassage, onOpenDiscussion, onJumpToPassage, onHoverDiscussion, discussionFocus,
  onStopServer, onMarkFailed, onRename, onArchive, composerRef,
  provider = '',
  providerStatus = null,
  keyRemoved = false,
  providerStatusFresh = false,
  providerChecking = false,
  onRefreshProvider = () => {},
  onSignInProvider,
  onRetryAuthentication = () => {},
  onOpenSettings,
  now = Date.now(),
  activityChoice = {},
  turnChoice = {},
  previews = {},
  panelOpen = false,
  openAgent = null,
  panelTab = 'pr',
  pullRequests = [],
  pullRequestError = null,
  pullRequestLoading = false,
  pullRequestChecked = false,
  ciPollingError = null,
  ciApprovalError = null,
  ciSubmissionBlocked = false,
  ciStopping = false,
  onStopCi = () => {},
  onCancelAutoMerge = () => {},
  onRefreshPullRequests,
  pullRequestDetail = NO_PULL_REQUEST_DETAIL,
  pullRequestChanges = NO_PULL_REQUEST_CHANGES,
  pullRequestCommitRange = null,
  pullRequestPendingComments = [],
  onPullRequestCommitRangeChange = () => {},
  onPullRequestPendingCommentsChange = () => {},
  repository = null,
  logChoice = null,
  onToggleLog = () => {},
  onToggleActivity = () => {},
  onToggleTurn = () => {},
  onAttach,
  onPasteImages,
  attaching = false,
  onRemoveAttachment = () => {},
  onTogglePanel = () => {},
  onLeave = act => act(),
  onCodeUnsavedChange,
  onOpenAgent = () => {},
  onCloseAgent = () => {},
  onSelectPanelTab = () => {},
  utilityTabs = [],
  onCloseUtility = () => {},
  onSteer: steer = () => {},
  onQueue = () => {},
  onRemoveQueued = () => {},
  onEditQueued,
  onSteerQueued = () => {},
  onResumeQueue = () => {},
  onCleanup = () => {},
  historyLoading = false,
  durableTurnsLoading = false,
  onLoadHistory = () => {},
  onFollowHistory = () => {},
  pendingApprovals = null,
  automation,
  headerAction,
  attentionStatus,
  submissionBlocked = false,
  onAskAgent, onAskAgentDisabled, onFixComment, localReview, reviewFocus, onOpenReview,
}: {
  state: AgentTaskState;
  /** The task's accepted automation, null while it loads; absent for a task without automation. */
  automation?: DevelopmentAutomationDto | null;
  headerAction?: React.ReactNode;
  attentionStatus?: string;
  submissionBlocked?: boolean;
  onAskAgent?: (comment: DiffAgentComment) => Promise<void>;
  onAskAgentDisabled?: string | null;
  onFixComment?: (comment: FixableComment) => Promise<'sent'>;
  localReview?: LocalReviewThreads;
  discussions?: TaskDiscussions;
  onSelectPassage?: (passage: SelectedPassage, question: string) => Promise<unknown>;
  onOpenDiscussion?: (discussionId: string) => void;
  /** The discussion a transcript footer asked to see, which opens its card in the panel. */
  discussionFocus?: { id: string } | null;
  onJumpToPassage?: (target: { turnId: string; discussionId?: string }) => void;
  onHoverDiscussion?: (discussionId: string | null) => void;
  reviewFocus?: ReviewCardFocus | null;
  onOpenReview?: (target: ReviewRequestTarget) => void;
  models: ModelOptionDto[];
  historyLoading?: boolean;
  durableTurnsLoading?: boolean;
  onLoadHistory?: (direction: 'older' | 'newer' | 'latest') => void;
  onFollowHistory?: (following: boolean) => void;
  pendingApprovals?: AgentPendingApprovalDto[] | null;
  /** The lane's label, as the heading of its model list. */
  provider?: string;
  /** Fresh status for the immutable task lane, used only by typed authentication recovery. */
  providerStatus?: AgentProviderStatus | null;
  /** The task's key lane is absent from the current catalog after its key was removed. */
  keyRemoved?: boolean;
  /** A readiness probe completed after the typed failed turn currently on screen. */
  providerStatusFresh?: boolean;
  providerChecking?: boolean;
  onRefreshProvider?: () => void;
  /** Opens the provider's own sign-in terminal; absent when no bridge can open one. */
  onSignInProvider?: () => void;
  onRetryAuthentication?: () => void;
  onOpenSettings?: () => void;
  /** Asks about unsaved work first, when leaving for another page. */
  onLeave?: (act: () => void) => void;
  onSend: () => void;
  onCancel: () => void;
  onComplete: () => void;
  onDecide: ApprovalDecider;
  composer: TaskDraft;
  onCompose: (text: string) => void;
  onSelectMcpServers?: (ids: string[]) => Promise<void>;
  onSelectModel: (model: string, effort: string | null, serviceTier: string | null) => void;
  onStopServer: () => void;
  onMarkFailed: () => void;
  /** A person's name for the task; absent while the task is still loading or in a static render. */
  onRename?: (title: string) => void;
  /** Shelves the task or brings it back; absent while the task is still loading or in a static render. */
  onArchive?: (archived: boolean) => void;
  composerRef?: React.Ref<HTMLTextAreaElement>;
  /** The clock reading the elapsed times are drawn against; ticks once a second while a turn runs. */
  now?: number;
  /** Whether the user opened or folded an activity group, by block id; live updates never change it. */
  activityChoice?: Record<string, boolean>;
  turnChoice?: Record<string, boolean>;
  /** Object URLs for stored images, by attachment id; owned and revoked by the wrapper. */
  previews?: Record<string, AttachmentPreview>;
  panelOpen?: boolean;
  /** Which subagent the panel is showing, by thread id; null lists them all. */
  openAgent?: string | null;
  onToggleActivity?: (id: string, open: boolean) => void;
  onToggleTurn?: (id: string, open: boolean) => void;
  onAttach?: () => void;
  onPasteImages?: () => void;
  attaching?: boolean;
  onRemoveAttachment?: (attachmentId: string) => void;
  onTogglePanel?: () => void;
  onCodeUnsavedChange?: (changes: IdeUnsavedChanges) => void;
  onOpenAgent?: (threadId: string) => void;
  onCloseAgent?: () => void;
  /** Which side-panel tab is showing, and the pull requests found on the task's branch. */
  panelTab?: PanelTab;
  pullRequests?: PullRequestDto[];
  pullRequestError?: string | null;
  pullRequestLoading?: boolean;
  pullRequestChecked?: boolean;
  ciPollingError?: string | null;
  ciApprovalError?: string | null;
  ciSubmissionBlocked?: boolean;
  /** CI Autofix watches the pull request beside the task; this stops its current run. */
  ciStopping?: boolean;
  onStopCi?: () => void;
  onCancelAutoMerge?: () => void;
  onRefreshPullRequests?: () => void;
  /** What the wrapper has read for the panel's pull request; this body reads nothing itself. */
  pullRequestDetail?: TaskPullRequestDetail;
  pullRequestChanges?: TaskPullRequestChanges;
  pullRequestCommitRange?: CommitRange;
  pullRequestPendingComments?: InlineReviewCommentDto[];
  onPullRequestCommitRangeChange?: (range: CommitRange) => void;
  onPullRequestPendingCommentsChange?: PendingReviewCommentChange;
  /** The repository a pull request from this task targets, named in the no-pull-request state. */
  repository?: string | null;
  onSelectPanelTab?: (tab: PanelTab) => void;
  /** The Subagents and Discussions tabs the conversation opened; none until it opens one. */
  utilityTabs?: UtilityTab[];
  onCloseUtility?: (tab: UtilityTab) => void;
  logChoice?: string | null;
  onToggleLog?: (choice: string) => void;
  /** Steer sends the draft into the running turn; Run next queues it behind that turn. */
  onSteer?: () => void;
  onQueue?: () => void;
  onRemoveQueued?: (queuedInputId: string) => void;
  onEditQueued?: (queuedInputId: string) => void;
  onSteerQueued?: (queuedInputId: string) => void;
  onResumeQueue?: () => void;
  /** Retries safe checkout removal for a terminal task whose first attempt failed. */
  onCleanup?: () => void;
}): React.JSX.Element {
  const linkedWork = useLinkedWorkspaceWork(state.task?.workspaceId, state.task?.id);
  const workItem = useTaskWorkItem(state.task?.workspaceId, {
    taskId: state.task?.issueSource == null && state.task?.jiraSource == null ? state.task?.id : undefined,
  });
  const backports = useBackportChains(state.task?.workspaceId);
  const sidePanel = useTaskPane();
  const before = historyBefore(state);
  const after = historyAfter(state);
  const scroll = useConversationHistory(state.events, state.turn?.endedAt, {
    before, after, loading: historyLoading, onLoad: onLoadHistory, onFollow: onFollowHistory,
  });
  const { following, changeFollowing, followSend, loadHistory } = scroll;
  useNoticeSource(state.task?.id ?? null);
  const pendingIds = useMemo(() => new Set(pendingApprovals?.map((approval) => approval.approvalId) ?? []), [pendingApprovals]);
  const atLatest = after === null && (following || (state.events.at(-1)?.sequence ?? 0) >= state.lastSequence);
  const hasHistoryPages = state.historyPages.length > 0;
  const project = useCallback((threadId: string | null): TranscriptTurn[] => {
    const projected = projectTranscript(state.events, threadId, state.turns, before === null, atLatest);
    return hasHistoryPages ? withApprovalAuthority(projected, pendingIds) : projected;
  }, [state.events, state.turns, before, atLatest, hasHistoryPages, pendingIds]);
  const projectedTurns = useMemo(() => project(null), [project]);
  const terminalTask = state.task !== null && state.task.state !== 'OPEN';
  const turns = useMemo(() => projectedTurns.map((turn, index) => (
    terminalTask && index === projectedTurns.length - 1
      ? settleFinalTurn(turn, state.task?.terminalAt ?? null, state.task?.state === 'COMPLETED')
      : turn
  )), [projectedTurns, terminalTask, state.task?.terminalAt, state.task?.state]);
  // The group header names the answer a thread hangs under; a turn that has left the loaded window
  // has no ordinal and no synopsis, and the panel then draws no header rather than a useless one.
  const discussionTurns = useMemo(() => discussionTurnSummaries(turns), [turns]);
  const onSend = (): void => { followSend(); send(); };
  const onSteer = (): void => { changeFollowing(true); steer(); };
  const supportsNestedAgents = state.capabilities?.nestedAgentActivity === true;
  const activeAgentTurnId = !hasHistoryPages ? undefined : state.turn?.state === 'RUNNING' ? state.turn.id : null;
  const agents = useMemo(() => supportsNestedAgents ? projectAgents(state.events, activeAgentTurnId, after === null) : [],
    [supportsNestedAgents, state.events, activeAgentTurnId, after]);
  const agentTranscript = useMemo(() => !supportsNestedAgents || !panelOpen || openAgent === null ? [] : project(openAgent),
    [supportsNestedAgents, panelOpen, openAgent, project]);
  const agentLabels = useMemo(() => Object.fromEntries(agents.map((agent) => [agent.threadId, agent.label])), [agents]);
  const working = useMemo(() => activeAgents(agents), [agents]);
  // A child the summary names but the events no longer hold: its steps were cleaned up.
  const expiredChildren = (supportsNestedAgents ? state.task?.summary?.children ?? [] : [])
    .filter((child) => !agents.some((agent) => agent.threadId === child.threadId));
  const visiblePanelTab: PanelTab = supportsNestedAgents || panelTab !== 'agents' ? panelTab : 'pr';
  const taskPr = taskPullRequest(pullRequests, state.task?.pullRequest?.number);
  const resultBranch = state.task?.summary?.resultBranch ?? null;
  /** The chip and a transcript link both open the panel on the pull request, never another tab. */
  const showPullRequest = (): void => {
    onSelectPanelTab('pr');
    if (!panelOpen) onTogglePanel();
  };
  /**
   * A link to this task's own pull request reads in the panel instead of leaving for the provider.
   * The task route does not change, and every other link keeps its ordinary behaviour. It runs in the
   * capture phase because a pull request title link navigates from its own click handler, which runs first.
   */
  const selectPullRequestTab = (event: React.MouseEvent<HTMLDivElement>): void => {
    if (taskPr === null || event.defaultPrevented || event.metaKey || event.ctrlKey) return;
    const link = (event.target as Element | null)?.closest?.('a');
    if (link === null || link === undefined || !samePullRequest(link.getAttribute('href'), taskPr)) return;
    event.preventDefault();
    showPullRequest();
  };
  const status = runtimeStatus(state);
  const keyLane = isDeepSeekKeyLane(state.task?.laneId ?? '');
  const automationActive = state.task?.developmentContinuationUnfinished === true;
  const [mcpOpen, setMcpOpen] = useState(false);
  const mcpDisabled = state.sending || status !== 'idle' || automationActive;
  const mcpPicker = state.task?.interactive && onSelectMcpServers ? <McpServerPicker workspaceId={state.task.workspaceId} laneId={state.task.laneId}
    selected={state.task.defaults.mcpServerIds ?? []} onChange={onSelectMcpServers} disabled={mcpDisabled} open={mcpOpen} onOpenChange={setMcpOpen} /> : null;
  const currentCi = state.task?.developmentCi?.status === 'FINISHED' ? null : state.task?.developmentCi;
  // Shown only on the composer's automation chip: the stopped step turns red and its hover says why.
  const automationFailure = !automationActive && state.developmentProgress?.message.startsWith('Automation stopped.') ? state.developmentProgress.message : null;
  const terminal = status === 'completed' || status === 'failed';
  const waiting = state.historyPages.length > 0 ? (pendingApprovals?.length ?? 0) > 0
    : turns.some((turn) => turn.blocks.some((block) => block.kind === 'approval' && block.actionable && block.outcome === null));
  // Read only while something waits on the user, so a running turn's every event does not project the log again.
  const asking = useMemo(() => ({ who: 'Dev agent', log: waiting ? taskLog(state.events).map(contextLine) : [] }), [waiting, state.events]);
  const question = developmentQuestion(state);
  const generatedActivity = state.turn?.developmentOrigin?.kind === 'AUTO_COMMIT' ? 'Committing'
    : state.turn?.developmentOrigin?.kind === 'PRIVACY_REPAIR' ? 'Checking for private information'
    : state.turn?.developmentOrigin?.kind === 'CREATE_DRAFT_PR' ? 'Creating draft PR'
    : state.turn?.developmentOrigin?.kind === 'REFINE_SUMMARY' ? 'Refining summary…' : null;
  const ciWaiting = pendingApprovals?.some(approval => approval.taskId !== state.task?.id) ?? false;
  const ciQuiet = currentCi != null && ciWaitsWithoutYou(currentCi);
  const pillTone = ciWaiting || (currentCi?.status === 'PAUSED' && !ciQuiet) || currentCi?.activity === 'FIXING' ? 'amber' : 'blue';
  // A paused run says why on hover, such as a pipeline the provider stopped before any job.
  const ciPausedWhy = currentCi?.status === 'PAUSED' ? currentCi.summary ?? undefined : undefined;
  const autoMerge = state.task?.autoMerge;
  const automationPill = status === 'idle' && automationActive
    ? <AutomationPill tone={pillTone} label={currentCi != null ? ciWaiting ? 'Needs approval' : ciActivity(currentCi) : 'Automation active'} title={ciPausedWhy}
      stopLabel="Stop automation" stopTitle="Stop automation · your draft is kept" stopDisabled={state.sending || ciSubmissionBlocked} onStop={onStopServer} />
    // A run that waits without the user has only Stop to offer, which helps no one, so its line below says why instead.
    : !terminal && !automationActive && currentCi != null && !ciQuiet && status !== 'recovery'
      ? <AutomationPill tone={pillTone} label={ciWaiting ? 'Needs approval' : ciActivity(currentCi)} title={ciPausedWhy}
        stopLabel="Stop CI Autofix" stopTitle={ciStopping ? 'Stopping…' : 'Stop CI Autofix'} stopDisabled={ciStopping} onStop={onStopCi} />
      : !terminal && (autoMerge?.state === 'READY' || autoMerge?.state === 'MERGING')
        ? <AutomationPill tone="blue" label={mergeLabel(autoMerge, now)} stopLabel="Stop auto-merge"
          stopTitle="Stop auto-merge · the pull request stays open" stopDisabled={autoMerge.state === 'MERGING'} onStop={onCancelAutoMerge} />
        : null;
  const automationControl = automation === undefined ? undefined
    : automation === null ? <span className="agt-meta">Loading automation settings…</span>
    : <AutomationControl value={automation} status={automationSteps({
      level: automation.level,
      generated: status === 'running' ? state.turn?.developmentOrigin?.kind ?? null : null,
      delivered: !automationActive && automationFailure === null && state.turn?.state === 'COMPLETED' && state.turn.developmentResult?.readyForDelivery === true,
      failure: automationFailure,
      pullRequest: taskPr,
      ci: state.task?.developmentCi ?? null,
      reviewFix: state.task?.reviewFix ?? null,
      reviewRound: state.task?.reviewRound ?? null,
      autoMerge: autoMerge ?? null,
      now,
    })} />;
  // A task that never loaded and will not be read again says so rather than spinning as Connecting.
  const unopened = state.task === null && state.connection === 'failed';
  const statusLabel = unopened ? 'Couldn’t open' : question !== null ? 'Waiting for your response'
    : status === 'running' && waiting ? 'Needs approval'
    : status === 'running' && generatedActivity !== null ? generatedActivity
    : STATUS_LABELS[status];
  const statusText = state.turn === null
    ? statusLabel
    : `${statusLabel} · turn ${state.turn.state.toLowerCase()}`;
  const planOf = (id: string | null): PlanStep[] | null => (id === null ? null : state.turn?.id === id ? state.turn.plan : state.turns[id]?.plan)
    ?? (after === null ? currentPlan(id === null ? turns : turns.filter(turn => turn.turnId === id))?.steps ?? null : null);
  const latestTurnId = state.task?.mutationClaim?.kind === 'TURN' ? state.task.mutationClaim.ownerId
    : state.latestTurnId ?? state.turn?.id ?? (after === null ? turns.at(-1)?.turnId ?? null : null);
  // A turn automation starts, such as the one that commits, has no plan of its own and keeps the one it follows up.
  const followsUp = state.turn?.id === latestTurnId ? state.turn?.developmentOrigin?.parentUserTurnId ?? null : null;
  const planTurnId = planOf(latestTurnId) === null && followsUp !== null ? followsUp : latestTurnId;
  const plan = !terminal && state.capabilities?.structuredPlans === true ? planOf(planTurnId) ?? [] : [];
  const planState: PlanState = planTurnId !== latestTurnId ? 'still'
    : question !== null || (status === 'running' && waiting) ? 'waiting'
    : status === 'running' ? 'running'
    : status === 'recovery' || state.turn?.state === 'FAILED' ? 'failed' : 'still';
  const nextImagesAccepted = !keyLane && acceptsImages(models, state.task?.defaults.model, state.capabilities);
  const activeImagesAccepted = !keyLane && acceptsImages(models, state.turn?.settings?.model, state.capabilities);
  const imagesAccepted = nextImagesAccepted || (status === 'running' && state.capabilities?.steering === true && activeImagesAccepted);
  const attachTitle = imagesAccepted ? 'Add files or photos (⌘U), or paste a picture with ⌘V'
    : `Add files (⌘U); ${status === 'running' ? 'neither the current nor the next model' : `${modelName(models, state.task?.defaults.model ?? null)} doesn’t`} read${status === 'running' ? 's' : ''} pictures`;
  const hasDraftImages = state.attachments.length > 0;
  const steerImageBlocked = hasDraftImages && !activeImagesAccepted;
  const queueImageBlocked = hasDraftImages && !nextImagesAccepted;
  const authenticationFailure = state.turn?.failureKind === 'AUTHENTICATION_REQUIRED';
  const providerBlocked = keyRemoved || (providerStatus !== null && !providerAvailable(providerStatus.readiness));
  const providerRecoveryRequired = status === 'idle' && !automationActive && (authenticationFailure || providerBlocked);
  const providerStartBlocked = providerBlocked || (authenticationFailure && !providerStatusFresh);
  const authenticationRetry = authenticationFailure ? retryableInput(state) : null;
  const context = <>
    {state.task && <TaskSourceAttachment workspaceId={state.task.workspaceId} issue={state.task.issueSource} jira={state.task.jiraSource} workItem={workItem} />}

    {!terminal && <SplitWaitRows taskId={state.task?.id} links={linkedWork.links} />}

    {/* The agent's plan, and what automation is doing now. */}
    {(plan.length > 0 || automationPill !== null) && <div className="agt-auto-row">
      {plan.length > 0 && <PlanButton key={planTurnId} steps={plan} state={planState} repository={repository} />}
      {automationPill}
    </div>}
  </>;
  const { scrolled, onScrollCapture } = useScrolled(`${visiblePanelTab}:${taskPr?.number ?? ''}`);
  const asPage = useContext(ZoomAsPage);
  const task = state.task;
  // The conversation folds away beside the pull request; without the panel it is all there is.
  const [talkOpen, setTalkOpen] = useState(true);
  const talkShown = talkOpen || !panelOpen;
  const related = useRelatedPullRequests(task?.interactive === true ? task.workspaceId : undefined, task?.interactive === true ? task.id : undefined);
  const [shownKey, setShownKey] = useState<RelatedKey | null>(null);
  useEffect(() => { setShownKey(null); }, [task?.id]);
  const [headTarget, setHeadTarget] = useState<HTMLElement | null>(null);
  const [rolesTarget, setRolesTarget] = useState<HTMLElement | null>(null);
  const [privateThreadsChoice, setPrivateThreadsChoice] = useState<PrivateThreadsChoice | null>(null);
  // A related PR shows in the PR view only, with its own header; a linked task without one opens over the task.
  const pickRelated = (item: RelatedPullRequestDto): void => {
    if (item.pullRequest === null) {
      if (item.task !== null) zoomReference({ kind: 'task', workspaceId: item.task.workspaceId, taskId: item.task.taskId });
      return;
    }
    setShownKey(taskPr !== null && sameRelated(item, taskPr) ? null : { repo: item.repo, number: item.pullRequest.number });
    showPullRequest();
  };
  const rename = useRenameDraft(task?.title ?? 'Agent task', task === null ? undefined : onRename);
  const pin = task === null ? null : { key: `task:${task.id}`, title: task.title, reference: 'Task', target: { kind: 'task' as const, workspaceId: task.workspaceId, taskId: task.id } };
  const pinned = usePinnedItems().some(item => item.key === pin?.key);
  const needsYou = question !== null || waiting;
  const usage = useMemo(() => runUsage(state.events, state.turn?.id ?? null), [state.events, state.turn?.id]);
  const runModel = state.turn?.settings?.model;
  const host: PullHeaderHost = {
    compact: talkShown || visiblePanelTab !== 'pr' || scrolled,
    panes: task === null || status === 'loading' ? undefined : {
      task: { shown: talkShown, status: needsYou ? 'needs-you' : status === 'running' ? 'running' : null, onToggle: () => {
        setTalkOpen(!talkShown);
        if (!panelOpen) onTogglePanel();
      } },
      pull: { shown: panelOpen, changes: taskPr === null, onToggle: () => { setTalkOpen(true); onTogglePanel(); } },
    },
    // The task's own row also leads back from another pull request.
    task, related, ownRepo: taskPr?.repo ?? repository ?? undefined, onPickRelated: pickRelated, onOpenTask: () => { setTalkOpen(true); setShownKey(null); },
    taskChoices: taskMenu(state, { pinned, onPin: pin === null ? undefined : () => setPinned(pin, !pinned), onRename: onRename === undefined ? undefined : rename.start, onComplete, onArchive }),
    marks: <>
      <SplitChips taskId={task?.id} links={linkedWork.links} incoming={linkedWork.incoming} onShowSplits={showPullRequest} />
      {attentionStatus && <span className="attention-visit-status" role="status">{attentionStatus}</span>}
    </>,
    live: needsYou ? <NeedsDecision onOpen={() => { setTalkOpen(true); changeFollowing(true); }} />
      : status === 'running' ? <RunNumbers startedAt={state.turn?.startedAt ?? null} usage={usage} model={runModel == null ? null : modelName(models, runModel)} /> : null,
    actions: headerAction,
    renaming: rename.editing ? <input className="work-head__rename" {...rename.inputProps} /> : undefined,
  };
  const header = taskPr !== null && task !== null
    ? <PullRequestHeader key={`${taskPr.repo.toLowerCase()}#${taskPr.number}`} {...host} pr={taskPr} detail={pullRequestDetail.detail} workspaceId={task.workspaceId}
      threads={privateThreadsChoice} refreshing={pullRequestDetail.loading} onRefresh={pullRequestDetail.refresh} onDetailUpdate={pullRequestDetail.update} />
    : <WorkHeader compact={host.compact} panes={host.panes} live={host.live} actions={host.actions}
      title={host.renaming ?? <h1 className={`work-head__title${task?.titleSource === 'PROVISIONAL' ? ' is-provisional' : ''}`}><span title={task?.title}>{task?.title ?? 'Agent task'}</span></h1>}
      star={task === null ? null : { target: { kind: 'task', workspaceId: task.workspaceId, taskId: task.id }, title: task.title, meta: repository === null ? 'Task' : `Task · ${repository}` }}
      menu={(host.taskChoices ?? []).map(choice => ({ ...choice, section: 'Task' as const }))}
      point={task === null ? null : { kind: 'task', ref: `task:${task.id}`, label: task.title }}
      facts={<>
        <span className="work-fact"><ListChecks aria-hidden="true" />Task</span>
        {repository !== null && <RepoCrumb repo={repository} size={16} radius={4} className="work-fact work-fact--repo" workspaceId={task?.workspaceId} />}
        {task?.generatedBranch != null && <span className="work-fact work-fact--branches"><BranchName name={task.generatedBranch} /></span>}
        {task !== null && <WorkRelation inputs={taskInputs(task)} task={shownKey === null ? null : { title: task.title, onOpen: host.onOpenTask }} items={related.items} current={null} ownRepo={repository ?? ''} onPick={pickRelated} onLink={related.link} onUnlink={related.unlink} />}
        {host.marks}
      </>} />;
  const renderRelatedHeader: ComponentProps<typeof TaskSidePanel>['renderHeader'] = ({ pr, detail, workspaceId, loading, refresh, update }) => headTarget && createPortal(
    <PullRequestHeader key={`${pr.repo.toLowerCase()}#${pr.number}`} {...host} pr={pr} detail={detail} workspaceId={workspaceId} refreshing={loading} onRefresh={refresh} onDetailUpdate={update} />, headTarget);
  return (
    <PendingReviewComments value={{ target: taskPr, comments: pullRequestPendingComments, onChange: onPullRequestPendingCommentsChange }}>
    <div className="agt-screen">
      {/* A related pull request in the panel brings its own header, in this one's place. */}
      <div className="work-head-slot" ref={setHeadTarget} />
      {header}
      <div className="agt-body" onClickCapture={selectPullRequestTab}>
      <section className="agt-task-column" aria-label="Agent conversation" hidden={!talkShown}>
      <div className="task-roles-slot" ref={setRolesTarget} />
      {/* Only connection states needing attention take space in the conversation. */}
      {((state.connection !== 'open' && state.connection !== 'connecting') || state.gap) && (
        <div className={`agt-conn is-${state.connection}`}>
          {state.connection === 'reconnecting' && <Spinner warn />}
          {connectionText(state)}
          {state.gap ? ' — waiting for a missing event' : ''}
        </div>
      )}
      {state.notice !== null && <div className="agt-notice" role="alert">{state.notice}</div>}

      <AgentConversation
        turnRequest={(turnId, prompt) => linkedWork.incoming?.turnId === turnId ? <LinkedWorkRequest work={linkedWork.incoming} prompt={prompt} /> : null}
        turnFooter={turnId => <>{linkedWork.links.filter(work => work.sourceTaskId === state.task?.id && work.sourceTurnId === turnId)
          .map(work => <LinkedWorkCard key={`${work.createdAt}:${work.targetWorkspaceId}`} work={work} />)}
          {backports.chains.filter(view => view.chain.requestingTaskId === state.task?.id && view.chain.acceptances[0]?.turnId === turnId)
            .map(view => <BackportChainCard key={view.chain.id} view={view} />)}</>}
        turns={turns} repository={repository} durableTurns={state.turns} durableTurnsLoading={durableTurnsLoading} models={models} now={now} scroll={scroll} workspaceId={state.task?.workspaceId} asking={asking}
        localReview={localReview} onOpenReview={onOpenReview} issueSource={state.task?.issueSource} jiraSource={state.task?.jiraSource} workItem={workItem}
        planTurnId={plan.length > 0 ? planTurnId : null} discussions={discussions?.discussions} discussionBusy={discussions?.busy} onSelectPassage={onSelectPassage} onOpenDiscussion={onOpenDiscussion}
        generatedBranch={state.task?.generatedBranch}
        connection={state.connection} running={status === 'running'} activeTurn={state.turn} activeTurnId={state.turn?.id ?? state.latestTurnId}
        waiting={waiting} gap={state.gap} pendingMessage={state.pendingMessage} activityChoice={activityChoice} turnChoice={turnChoice}
        previews={previews} agentLabels={agentLabels} pendingApprovals={pendingApprovals ?? []}
        onToggleTurn={onToggleTurn} onToggleActivity={onToggleActivity} onDecide={onDecide} onOpenAgent={onOpenAgent}
        transcriptFooter={<>
          {working.length > 0 && (
            <div className="agt-barrier">
              {working.length === 1 ? '1 subagent is still working' : `${working.length} subagents are still working`}
              {' — Send, queued messages, and Complete unlock when every agent and command finishes.'}
            </div>
          )}
        </>}>
      {/* Bounded: the status and turn state change a handful of times, streamed text never lands here. */}
      <div className="agt-status" role="status" aria-live="polite">{statusText}</div>

      {terminal && state.task !== null && <TerminalSummary task={state.task} repository={repository} onCleanup={onCleanup} />}

      {(automationActive || currentCi != null) && ciPollingError !== null && <div className="agt-notice" role="alert">{ciPollingError}</div>}
      {(automationActive || currentCi != null) && ciApprovalError !== null && <div className="agt-notice" role="alert">{ciApprovalError}</div>}

      {currentCi?.status === 'PAUSED' && currentCi.canMessage && currentCi.summary !== null
        && <div className="agt-barrier" role="status">
          {renderMarkdown(currentCi.summary, repository)}
          <p className="agt-barrier__hint">Reply with @ci in the message box.</p>
        </div>}

      {ciQuiet && currentCi.summary !== null
        && <div className="agt-barrier" role="status"><p className="agt-barrier__hint">{currentCi.summary}</p></div>}

      {!terminal && automationActive && currentCi == null && status !== 'recovery' && state.developmentProgress?.message
        && <div className="agt-barrier" role="status">{state.developmentProgress.message}</div>}

      {!terminal && state.queue.length > 0 && (
        <TaskQueue composer={composer}
          queue={state.queue.map(input => ({
            ...input,
            preview: localReview?.threads.flatMap(thread => thread.messages).find(message => message.queuedInputId === input.id)?.body ?? input.preview,
            attachmentCount: input.settings.attachments.length,
            steerBlockedReason: input.settings.attachments.length > 0 && !activeImagesAccepted ? 'The running turn’s model does not accept images' : undefined,
            modelLabel: `${modelName(models, input.settings.model)}${input.settings.effort === null ? '' : ` ${input.settings.effort}`}${input.settings.serviceTier == null ? '' : ` · ${serviceTierName(models, input.settings.model, input.settings.serviceTier)}`}`,
          }))}
          running={status === 'running'}
          idle={status === 'idle'}
          resumeBlocked={providerStartBlocked || automationActive || question !== null}
          resumeBlockedReason={question !== null ? 'Answer the agent’s question before resuming earlier queued messages'
            : automationActive ? 'Available when automation finishes' : undefined}
          onRemove={onRemoveQueued}
          onEdit={onEditQueued}
          editEnabled={!state.sending && state.attachments.length === 0 && status !== 'closing'}
          steerEnabled={canSteer(state, state.queue[0]?.preview ?? '')}
          onSteer={onSteerQueued}
          onResume={onResumeQueue}
        />
      )}

      {status === 'recovery' && state.task !== null && (
        <RecoveryCard task={state.task} turn={state.turn} working={working} onStopServer={onStopServer} onMarkFailed={onMarkFailed} />
      )}

      <DraftControls composer={composer}>{text => {
        const ciText = ciMessage(text);
        const routedToCi = ciText !== null;
        const ciUnavailable = ciMessageUnavailable(state, ciText);
        return <>
          {providerRecoveryRequired && !routedToCi && (
            <ProviderRecoveryCard
              provider={provider}
              laneId={state.task?.laneId ?? ''}
              status={providerStatus}
              keyRemoved={keyRemoved}
              statusFresh={providerStatusFresh}
              failedTurn={authenticationFailure}
              checking={providerChecking}
              input={authenticationRetry}
              sending={state.sending}
              onRefresh={onRefreshProvider}
              onRetry={onRetryAuthentication}
              onOpenSettings={onOpenSettings}
              onSignIn={onSignInProvider}
            />
          )}
          {context}
          {!terminal && status !== 'recovery' && (!providerRecoveryRequired || routedToCi) && (
            <ConversationComposer
              automation={automationControl}
              mcp={routedToCi ? null : mcpPicker}
              onOpenMcp={routedToCi || mcpPicker === null || mcpDisabled ? undefined : () => setMcpOpen(true)}
              mentions={state.task?.interactive === true} routedToCi={routedToCi}
              ciMessageHint={routedToCi ? ciUnavailable ?? (currentCi?.status === 'ACTIVE' ? 'Steer the running CI agent' : 'Send to CI Autofix') : undefined}
              placeholder={question !== null ? 'Waiting for your response…'
                : status === 'idle' && automationActive && !routedToCi ? 'Draft your next message…' : undefined}
              value={text} onChange={onCompose} onSend={onSend} onStop={automationActive ? onStopServer : onCancel} onSteer={onSteer} onQueue={onQueue}
              running={status === 'running'} sending={state.sending}
              stopLabel={automationActive ? 'Stop automation' : undefined}
              stopTitle={automationActive ? 'Stops automation and keeps this task open after its agents stop' : undefined}
              disabled={status === 'closing' || state.connection === 'connecting' || (state.sending && !attaching)}
              sendEnabled={routedToCi ? ciUnavailable === null && ciPollingError === null && !ciSubmissionBlocked : canSend(state, text) && !submissionBlocked}
              steerEnabled={!routedToCi && canSteer(state, text) && !steerImageBlocked} queueEnabled={!routedToCi && canQueue(state, text) && !queueImageBlocked && !submissionBlocked}
              connection={state.connection} closing={status === 'closing'}
              composerRef={composerRef}
              onEditQueued={onEditQueued !== undefined && state.queue[0]?.turnId === null
                && ['QUEUED', 'PAUSED'].includes(state.queue[0].state) ? () => onEditQueued(state.queue[0].id) : undefined}
              onPaste={event => {
                cacheJiraLinks(event.clipboardData.getData('text/plain'));
                pasteImage(event, !routedToCi && imagesAccepted && (status === 'idle' || status === 'running') && !state.sending, onPasteImages);
              }}
              steerTitle={steerImageBlocked ? 'The running turn’s model does not accept images'
                : state.capabilities?.steering === true ? 'Sends into the running turn now' : 'This provider cannot take input into a running turn'}
              queueTitle={queueImageBlocked ? 'The next-turn model does not accept images' : 'Runs after this turn finishes'}
              attachments={state.attachments} previews={previews} onRemoveAttachment={onRemoveAttachment}
              onAttach={onAttach} attachEnabled={!routedToCi} attachTitle={routedToCi ? 'CI Autofix accepts text only' : onAttach === undefined ? undefined : attachTitle}
              models={models} provider={provider} model={state.task?.defaults.model ?? null}
              effort={state.task?.defaults.effort} serviceTier={state.task?.defaults.serviceTier} onSelectModel={onSelectModel} />
          )}
        </>;
      }}</DraftControls>
      </AgentConversation>
      </section>
      {panelOpen && state.task !== null && (
        <>
          {talkShown && <TaskPaneDivider pane={sidePanel} />}
          <TaskSidePanel
            discussions={discussions}
            discussionTurns={discussionTurns}
            discussionFocus={discussionFocus}
            onJumpToPassage={onJumpToPassage}
            onHoverDiscussion={onHoverDiscussion}
            agents={agents}
            openAgent={supportsNestedAgents ? openAgent : null}
            expiredChildren={expiredChildren}
            deleteAfter={state.task.deleteAfter}
            transcript={agentTranscript}
            historyUnloaded={before !== null || after !== null}
            onLoadEarlier={() => loadHistory('older')}
            historyLoading={historyLoading}
            now={now}
            tab={visiblePanelTab}
            task={state.task}
            pullRequest={taskPr}
            pullRequestError={pullRequestError}
            pullRequestLoading={pullRequestLoading}
            pullRequestChecked={pullRequestChecked}
            onRefreshPullRequests={onRefreshPullRequests}
            pullRequestDetail={pullRequestDetail}
            pullRequestChanges={pullRequestChanges}
            pullRequestCommitRange={pullRequestCommitRange}
            pullRequestPendingComments={pullRequestPendingComments}
            localReview={localReview}
            reviewFocus={reviewFocus}
            onAskAgent={state.task?.state === 'OPEN' ? onAskAgent : undefined}
            onAskAgentDisabled={onAskAgentDisabled}
            onFixComment={state.task?.state === 'OPEN' ? onFixComment : undefined}
            onPullRequestCommitRangeChange={onPullRequestCommitRangeChange}
            onPullRequestPendingCommentsChange={onPullRequestPendingCommentsChange}
            workspaceId={state.task.workspaceId}
            branch={resultBranch}
            repository={repository}
            activityChoice={activityChoice}
            onOpenAgent={onOpenAgent}
            onCloseAgent={onCloseAgent}
            onToggleActivity={onToggleActivity}
            onDecide={onDecide}
            onSelectTab={onSelectPanelTab}
            onCodeUnsavedChange={onCodeUnsavedChange}
            width={talkShown ? sidePanel.width : null}
            showAgents={supportsNestedAgents}
            utilityTabs={utilityTabs}
            onCloseUtility={onCloseUtility}
            related={related}
            shownKey={shownKey}
            onPickRelated={pickRelated}
            renderHeader={renderRelatedHeader}
            rolesTarget={rolesTarget}
            onOpenReviewTask={target => onLeave(() => openInPlace(target, asPage))}
            onPrivateThreads={setPrivateThreadsChoice}
            onScrollCapture={onScrollCapture}
            logChoice={logChoice}
            onToggleLog={onToggleLog}
          />
        </>
      )}
      </div>
    </div>
    </PendingReviewComments>
  );
}
