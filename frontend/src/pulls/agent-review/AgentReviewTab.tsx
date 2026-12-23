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
import {
  ArrowUpRight, Check, ChevronDown, ChevronRight, ChevronUp, CircleAlert, CircleHelp, Clock, Eye, GitCommitHorizontal, MessageSquare, PanelLeft, Pause, Pencil, Play, RefreshCw, Search, Square, X,
  type LucideIcon,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type MouseEvent, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { ThinComposer } from '../../Composer';
import AddRepoModal from '../../AddRepoModal';
import { ConfirmDialog } from '../../ConfirmDialog';
import { PendingApprovalCard } from '../../agents/AgentConversation';
import type { ReviewCardFocus, ReviewRequestTarget } from '../../agents/InstructionCard';
import { ProviderAvatar } from '../../agents/ProviderIcon';
import {
  agentTaskReducer,
  createDraftSubmissionTracker,
  historyAfter,
  historyBefore,
  initialAgentTaskState,
  readRecentAgentHistory,
  startAgentConversationSession,
  type AgentTaskAction,
} from '../../agents/model';
import { alreadySent, CHECKING_ACCEPTANCE, unconfirmedRequest } from '../../agents/contracts';
import { usePreparedAgentInput } from '../../agents/preparedInput';
import { useReviewCardFocus } from '../../agents/reviewCardNavigation';
import { useNoticeSource } from '../../notices/useNoticeSource';
import type {
  AgentApprovalDecision,
  AgentPendingApprovalDto,
  AgentRuntimeStopImpactDto,
  Bridge,
  DiffCommitDto,
  ModelProviderDto,
  PullRequestDetailDto,
  PullRequestViewer,
} from '../../types';
import { useNow } from '../../useNow';
import { CommitPicker, PLACEHOLDER_REVIEW, type CommitRange } from '../PullChanges';
import { workspaceRoute } from '../../workspaces/model';
import MarkdownBody from '../MarkdownBody';
import { errorMessage } from '../../errorMessage';
import ReviewCommentIndex, { agentAnswer, commentIndexTarget } from '../ReviewCommentIndex';
import LocalReviewThreadCard from '../local-review/LocalReviewThreadCard';
import type { LocalReviewThreads } from '../local-review/types';
import ReviewActivity, { type ReviewConversationPanel } from './ReviewActivity';
import MergeVerdict from './MergeVerdict';
import ReviewDetails from './ReviewDetails';
import ReviewFindingCard from './ReviewFindingCard';
import { PASSES, ReviewActivityPanel, ReviewEvidencePanel, useReviewActivity } from './ReviewRunPanels';
import ReviewHead, { SeverityCounts, StateTile, type ReviewHeadAction, type ReviewHeadState, type ReviewPanel } from './ReviewHead';
import ReviewStart from './ReviewStart';
import ReviewThread from './ReviewThread';
import SetAsidePoint from './SetAsidePoint';
import { LocalNote, SEVERITIES, severityOf, Tile, type Severity, type TileTone } from './parts';
import type { AgentReviewDto, ReviewFindingDto } from './contracts';
import { findingLines } from './contracts';
import { askQueues, completeCoverage, findingInResults, isExplanationRun, latestRun, messagesFor, newCommits, openFindings, provisional, queued, reviewConversationEvents, reviewElapsed, reviewPasses, reviewProgress, reviewRecoveryRequired, reviewRequests, reviewRunning, reviewStatus, reviewWorktreeNotice, setAside, ASIDE_DROPPED, type AsidePoint } from './model';
import { clock, plural, shortSha } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { recordReviewAttentionAction, useFindingActions } from './useFindingActions';

export type ReviewNavigationTarget = {
  path: string;
  side: 'LEFT' | 'RIGHT';
  startLine: number;
  endLine: number;
  findingId: string;
  /** Bumped per request, so asking for the same range twice still scrolls. */
  token: number;
};

type PendingAction = 'resume' | 'update' | 'refresh' | 'other';

// The More menu offers the newest commits to review alone; an older one is reached from Changes.
const MENU_COMMITS = 8;

/** The work's brief, as the review column needs it. */
export type SummaryBrief = {
  /** The row that offers to write the brief until there is a pane for it; `start` asks for the taller row the two starts share. */
  row: (start: boolean) => ReactNode;
  guide?: ReactNode;
  /** What the change does, as an agent read it before. */
  intent?: ReactNode;
  /** Whether the brief's pane shares the area, so the review is one of two columns. */
  beside: boolean;
  /** Whether the brief has the whole area and the review is folded to a rail. */
  folded: boolean;
  onUnfold: () => void;
};

export default function AgentReviewTab({
  detail = null,
  workspaceId,
  viewer,
  review,
  onReviewChange,
  onNavigateToChanges,
  focusFindingId, focusReviewCard, onOpenReview,
  mode = 'cards',
  ownStream = true,
  onOpenWorkspace,
  onRepositoryWatched,
  localReview,
  headSha,
  conversationPanel,
  brief,
  pending,
}: {
  detail?: PullRequestDetailDto | null;
  /** The workspace whose managed clone the review runs in; without one there is nothing to check out. */
  workspaceId: string | undefined;
  viewer: PullRequestViewer | null;
  review: AgentReviewDto | null;
  onReviewChange: (review: AgentReviewDto) => void;
  onNavigateToChanges: (target: ReviewNavigationTarget) => void;
  /** A finding the Changes tab asked to show; the card is opened and scrolled to. */
  focusFindingId: string | null;
  focusReviewCard?: ReviewCardFocus | null;
  onOpenReview?: (target: ReviewRequestTarget) => void;
  /** The working copy's head where the page tracks it, so a review behind it offers to review the latest. */
  headSha?: string;
  conversationPanel?: ReviewConversationPanel;
  mode?: 'cards' | 'conversation';
  /** The work's brief, where the Summary has one. */
  brief?: SummaryBrief;
  /** The user's own comments waiting in their draft review on GitHub, folded to one row above the findings. */
  pending?: { count: number; cards: ReactNode };
  /**
   * False for cards beside this review's conversation. Main keeps one stream per renderer and review,
   * so a second subscription would silently stop the conversation's; its reloads keep the shared review current.
   */
  ownStream?: boolean;
  onOpenWorkspace?: () => void;
  onRepositoryWatched?: () => void;
  localReview?: LocalReviewThreads;
}) {
  useNoticeSource(mode === 'conversation' ? review?.task.id ?? null : null);
  const [watchRepositoryId, setWatchRepositoryId] = useState<number | null>(null);
  const [pendingAction, setPendingAction] = useState<PendingAction | null>(null);
  const busy = pendingAction !== null;
  const resuming = pendingAction === 'resume';
  const [error, setError] = useState<string | null>(null);
  const [updateNotice, setUpdateNotice] = useState<{ reviewId: string; runId: string; reused: boolean } | null>(null);
  const [recoveryConfirmation, setRecoveryConfirmation] = useState<{ reviewId: string; impact: AgentRuntimeStopImpactDto } | null>(null);
  const recoveryPending = useRef(false);
  const recoveryRequest = useRef(0);
  const [conversation, setConversation] = useState(initialAgentTaskState);
  const [reviewSequence, setReviewSequence] = useState(0);
  const conversationRef = useRef(conversation);
  conversationRef.current = conversation;
  const conversationOwner = useRef<string | null>(null);
  const followingHistory = useRef(true);
  const historyRequestRef = useRef<symbol | null>(null);
  const [historyLoading, setHistoryLoading] = useState(false);
  const currentReviewId = useRef(review?.id ?? null);
  currentReviewId.current = review?.id ?? null;
  const currentTaskId = useRef(review?.task.id ?? null);
  currentTaskId.current = review?.task.id ?? null;
  const projectionRevision = useRef(0);
  const mounted = useRef(true);
  const actionRequest = useRef<symbol | null>(null);
  const [submissions] = useState(createDraftSubmissionTracker);
  const pendingSend = useRef<{ key: string; after: number } | null>(null);
  const { events, turns } = conversation;
  const [approvals, setApprovals] = useState<AgentPendingApprovalDto[]>([]);
  const [composer, setComposer] = useState('');
  usePreparedAgentInput(mode === 'conversation' ? review?.task.id ?? null : null, text => setComposer(current => [current, text].filter(Boolean).join('\n\n')));
  const [providers, setProviders] = useState<ModelProviderDto[]>([]);
  const models = useMemo(() => providers.flatMap(provider => provider.models), [providers]);
  const navigationToken = useRef(0);
  const askKeys = useRef(new Map<string, string>());
  const cardsRef = useRef<HTMLDivElement>(null);
  const [reportRunId, setReportRunId] = useState<string | null>(null);
  // Findings by review round: 'last' follows the newest round, 'all' shows every round, otherwise a run id.
  const [round, setRound] = useState('last');
  // One panel at a time opens at the top of the review body; a link to something inside one opens it.
  const [panel, setPanel] = useState<ReviewPanel | null>(null);
  const [severity, setSeverity] = useState<Severity | null>(null);
  const [outOpen, setOutOpen] = useState(false);
  const [draftOpen, setDraftOpen] = useState(false);
  const [ending, setEnding] = useState(false);
  const [commitsWanted, setCommitsWanted] = useState(false);
  const [askText, setAskText] = useState('');
  useEffect(() => {
    if (mode === 'cards' && focusReviewCard?.target.kind === 'card') setReportRunId(focusReviewCard.target.runId);
    if (focusReviewCard?.target.kind === 'card') setPanel(focusReviewCard.target.cardId.endsWith(':details') ? 'activity' : 'ask');
    if (focusReviewCard?.target.kind === 'finding') { setRound('all'); setSeverity(null); }
  }, [focusReviewCard, mode]);
  useReviewCardFocus(cardsRef, focusReviewCard, mode === 'cards' && review !== null
    && (focusReviewCard?.target.kind !== 'finding' || round === 'all'));
  const running = review !== null && reviewRunning(review);
  const recovery = review !== null && reviewRecoveryRequired(review);
  // A Tears of time run holds the working copy; agent work and head moves wait for it.
  const localRun = review?.state === 'OPEN' && review.task.mutationClaim === 'LOCAL_RUN';
  const localRunReason = localRun ? 'A run is using this working copy' : undefined;
  // The wait is a durable task fact; the fetched list only fills in the card, and a slow read
  // must not make a blocked run look like it is still working.
  const waiting = (review?.pendingApprovals ?? 0) > 0 || approvals.length > 0;

  const status: ReturnType<typeof reviewStatus> | null = review === null ? null
    : resuming && !running
      ? { status: 'running', label: 'Reviewing', tone: 'running', detail: 'starting the review', chip: null, busy: true }
      : reviewStatus(review);
  const currentRun = review === null ? null : latestRun(review);
  const worktreeNotice = review === null ? null : reviewWorktreeNotice(review);
  const run = review?.runs.find(item => item.id === reportRunId) ?? currentRun;
  const findings = review === null ? [] : openFindings(review);
  const withdrawn = review === null ? [] : review.findings.filter(finding => finding.state === 'WITHDRAWN' && findingInResults(review, finding));
  const rounds = review === null ? [] : review.runs.filter(item => !isExplanationRun(item));
  const listed = [...findings, ...withdrawn];
  // The newest round, unless its attempt ended without a result and found nothing: then the last review that did stays in view.
  const lastRound = rounds.at(-1) ?? null;
  const newestRound = lastRound !== null && lastRound.state !== 'RUNNING' && (lastRound.state !== 'ACCEPTED' || !completeCoverage(lastRound))
    && !listed.some(finding => finding.runId === lastRound.id) ? rounds.findLast(item => listed.some(finding => finding.runId === item.id)) ?? lastRound : lastRound;
  const roundRun = round === 'all' ? null : round === 'last' ? newestRound : rounds.find(item => item.id === round) ?? null;
  const inRound = (finding: ReviewFindingDto) => roundRun === null || finding.runId === roundRun.id;

  const now = useNow(running);
  // History is read only while Activity is open; a development task's Summary says whether it is shown.
  const activity = useReviewActivity(review, run, mode === 'cards' && panel === 'activity', running);

  // The catalog names the model each turn ran with; the transcript shows a name, never a raw slug.
  const laneId = review?.task.laneId ?? null;
  useEffect(() => {
    if (laneId === null || mode !== 'conversation') return;
    let live = true;
    void window.bridge.getModelSettings(workspaceId)
      .then(catalog => {
        if (live) setProviders(catalog.providers);
      })
      .catch(() => {});
    return () => { live = false; };
  }, [laneId, mode, workspaceId]);

  const dispatchConversation = useCallback((action: AgentTaskAction) => {
    setConversation(current => {
      const updated = agentTaskReducer(current, action);
      // The review's saved card identity can lag behind its accepted input in history.
      return current.pendingMessage !== null && (action.type === 'history/loaded' || action.type === 'events/applied')
        ? { ...updated, pendingMessage: current.pendingMessage } : updated;
    });
  }, []);

  useEffect(() => {
    const pending = conversation.pendingMessage;
    if (pending === null || review === null) return;
    const visible = reviewConversationEvents(conversation.events, reviewRequests(review), reviewSequence);
    if (visible.some(event => event.type === 'user_message' && event.sequence > pending.after)) {
      setConversation(current => current.pendingMessage === pending ? { ...current, pendingMessage: null } : current);
    }
  }, [conversation.pendingMessage, conversation.events, review, reviewSequence]);

  const refresh = useCallback(async (reviewId: string, turnId: string | null = null, reloadHistory = false, sequence = 0) => {
    const taskId = currentTaskId.current;
    const revision = ++projectionRevision.current;
    const history = !reloadHistory || mode !== 'conversation' || taskId === null || historyAfter(conversationRef.current) !== null
      ? null : await readRecentAgentHistory({ readAgentHistory: (id, before, after) => window.bridge.readAgentReviewHistory(reviewId, id, before, after) }, taskId);
    const observedSequence = Math.max(sequence, history?.page.latestSequence ?? conversationRef.current.lastSequence);
    // Read the review after history so every exposed input has its saved presentation available.
    const current = () => mounted.current && currentReviewId.current === reviewId && currentTaskId.current === taskId && projectionRevision.current === revision;
    const [updated, turn] = await Promise.all([
      window.bridge.getAgentReview(reviewId).then(updated => {
        if (!current()) return null;
        if (history !== null && historyAfter(conversationRef.current) === null) dispatchConversation({ type: 'history/loaded', ...history, direction: 'latest' });
        // Turn details can wait for provider startup; the request card must not.
        onReviewChange(updated);
        setReviewSequence(previous => Math.max(previous, observedSequence));
        return updated;
      }),
      turnId === null || mode !== 'conversation' ? Promise.resolve(null) : window.bridge.getAgentTurn(turnId),
    ]);
    if (!current()) return null;
    if (turn !== null) dispatchConversation({ type: 'turn/changed', turn });
    return updated;
  }, [dispatchConversation, mode, onReviewChange]);

  const run_ = useCallback(async (action: (current: () => boolean) => Promise<void>, pending: PendingAction = 'other', propagate = false) => {
    const request = Symbol();
    actionRequest.current = request;
    const reviewId = currentReviewId.current;
    const taskId = currentTaskId.current;
    const current = () => mounted.current && currentReviewId.current === reviewId && currentTaskId.current === taskId && actionRequest.current === request;
    projectionRevision.current++;
    setPendingAction(pending);
    setError(null);
    setUpdateNotice(null);
    try {
      await action(current);
    }
    catch (failure) {
      if (!current()) {
        if (propagate) throw failure;
        return;
      }
      if (pending !== 'refresh') setError(unconfirmedRequest(failure) ? CHECKING_ACCEPTANCE : errorMessage(failure));
      // A turn can finish before its stream update reaches this view. Keep the draft and original error,
      // but adopt the durable state so the next deliberate action does not repeat the same stale command.
      if (reviewId !== null) await refresh(reviewId, conversationRef.current.latestTurnId, true).catch(() => {});
      if (propagate) throw failure;
    }
    finally {
      if (current()) {
        projectionRevision.current++;
        setPendingAction(null);
      }
    }
  }, [refresh]);

  const reviewId = review?.id ?? null;
  const taskId = review?.task.id ?? null;
  const reviewOpen = review?.state === 'OPEN';
  useEffect(() => {
    const revisions = projectionRevision;
    mounted.current = true;
    pendingSend.current = null;
    setPendingAction(null);
    setError(null);
    return () => {
      mounted.current = false;
      actionRequest.current = null;
      revisions.current++;
    };
  }, [reviewId, taskId]);
  useEffect(() => {
    const requests = recoveryRequest;
    setRecoveryConfirmation(null);
    return () => { requests.current++; };
  }, [reviewId]);

  const requestRuntimeRecovery = (): void => {
    if (reviewId === null || taskId === null || recoveryPending.current) return;
    recoveryPending.current = true;
    const request = recoveryRequest.current;
    void run_(async () => {
      const impact = await window.bridge.getAgentReviewRuntimeStopImpact(reviewId);
      if (recoveryRequest.current === request && currentReviewId.current === reviewId && currentTaskId.current === taskId) {
        if (impact.taskId !== taskId) throw new Error('The recovery response belongs to a different task. Refresh this review and try again.');
        setRecoveryConfirmation({ reviewId, impact });
      }
    }).finally(() => { recoveryPending.current = false; });
  };

  const confirmRuntimeRecovery = (): void => {
    if (recoveryConfirmation === null || recoveryConfirmation.reviewId !== reviewId || recoveryPending.current) return;
    recoveryPending.current = true;
    const confirmed = recoveryConfirmation;
    const request = recoveryRequest.current;
    void run_(async () => {
      const updated = await window.bridge.stopAgentReviewRuntime(confirmed.reviewId, confirmed.impact.generation);
      recordReviewAttentionAction(updated, 'update');
      if (recoveryRequest.current === request && currentReviewId.current === confirmed.reviewId) onReviewChange(updated);
    }).finally(() => {
      recoveryPending.current = false;
      setRecoveryConfirmation(null);
    });
  };

  const conversationBridge = useMemo<Pick<Bridge, 'readAgentHistory' | 'subscribeAgentTask'> | null>(() => reviewId === null ? null : ({
    readAgentHistory: (requestedTaskId, before, after) => window.bridge.readAgentReviewHistory(reviewId, requestedTaskId, before, after),
    subscribeAgentTask: (_requestedTaskId, after, listener, statusOnly) => window.bridge.subscribeAgentReview(reviewId, after, listener, statusOnly),
  }), [reviewId]);

  // Review ownership stays at the bridge; history, follow mode and replay use the task conversation session.
  useEffect(() => {
    const historyRequests = historyRequestRef;
    historyRequests.current = null;
    setHistoryLoading(false);
    if (reviewId === null || taskId === null || conversationBridge === null) return;
    let live = true;
    const revisions = projectionRevision;
    let settlingRefresh: ReturnType<typeof setTimeout> | undefined;
    // A hidden task page runs this again when shown: its conversation stays on screen while the session re-reads the latest page.
    if (conversationOwner.current !== `${reviewId}:${taskId}`) {
      conversationOwner.current = `${reviewId}:${taskId}`;
      setConversation(initialAgentTaskState());
      setReviewSequence(0);
    }
    followingHistory.current = true;
    let reloading = false;
    let nextRefresh: { turnId: string | null; sequence: number } | null = null;
    const reload = async (turnId: string | null, sequence = 0) => {
      nextRefresh = { turnId, sequence };
      if (reloading) return;
      reloading = true;
      while (live && nextRefresh !== null) {
        const next = nextRefresh;
        nextRefresh = null;
        try {
          const updated = await refresh(reviewId, next.turnId, false, next.sequence);
          // The review observer settles after the task event. One follow-up covers a read that reached it first.
          if (live && updated !== null && updated.activeTurn === null && updated.task.mutationClaim === null && updated.runs.at(-1)?.state === 'RUNNING') {
            if (settlingRefresh !== undefined) clearTimeout(settlingRefresh);
            settlingRefresh = setTimeout(() => { if (live) void refresh(reviewId, next.turnId).catch(() => {}); }, 200);
          }
        }
        catch (failure) {
          if (live) setError(errorMessage(failure));
        }
      }
      reloading = false;
    };
    const session = mode === 'cards'
      ? reviewOpen && ownStream ? window.bridge.subscribeAgentReview(reviewId, 0, message => {
        if (!live) return;
        if (message.kind === 'changed') void reload(message.turnId);
        else if (message.kind === 'events') void reload(message.events.at(-1)?.turnId ?? null);
        else if (message.state === 'open') void reload(null);
      }, true) : Promise.resolve(() => {})
      : startAgentConversationSession(conversationBridge, taskId, action => {
      if (!live) return;
      dispatchConversation(action);
      // The shared session coalesces stream notifications into history reads.
      if (action.type === 'history/loaded') void reload(action.page.events.at(-1)?.turnId ?? null, action.page.latestSequence);
      else if (historyAfter(conversationRef.current) !== null) {
        if (action.type === 'live/changed') void reload(action.turnId, action.sequence);
        if (action.type === 'events/observed') void reload(action.events.at(-1)?.turnId ?? null, action.events.at(-1)?.sequence ?? 0);
      }
    }, () => live, () => historyAfter(conversationRef.current) === null, reviewOpen);
    session.catch(failure => { if (live) setError(errorMessage(failure)); });
    return () => {
      live = false;
      revisions.current++;
      historyRequests.current = null;
      if (settlingRefresh !== undefined) clearTimeout(settlingRefresh);
      void session.then(stop => stop(), () => {});
    };
  }, [conversationBridge, dispatchConversation, mode, ownStream, refresh, reviewId, reviewOpen, taskId]);

  const loadHistory = useCallback(async (direction: 'older' | 'newer' | 'latest') => {
    if (conversationBridge === null || taskId === null || (historyRequestRef.current !== null && direction !== 'latest')) return;
    const before = direction === 'older' ? historyBefore(conversationRef.current) : null;
    const after = direction === 'newer' ? historyAfter(conversationRef.current) : null;
    if ((direction === 'older' && before === null) || (direction === 'newer' && after === null)) return;
    const request = Symbol();
    historyRequestRef.current = request;
    const current = () => historyRequestRef.current === request && currentReviewId.current === reviewId && currentTaskId.current === taskId;
    setHistoryLoading(true);
    followingHistory.current = direction === 'latest';
    try {
      const history = direction === 'latest'
        ? await readRecentAgentHistory(conversationBridge, taskId)
        : { page: await conversationBridge.readAgentHistory(taskId, before ?? undefined, after ?? undefined) };
      if (current()) dispatchConversation({ type: 'history/loaded', ...history, direction });
      if (current() && reviewId !== null) await refresh(reviewId, history.page.events.at(-1)?.turnId ?? null, false, history.page.latestSequence);
    }
    catch (failure) {
      if (current()) setError(errorMessage(failure));
    }
    finally {
      if (current()) {
        historyRequestRef.current = null;
        setHistoryLoading(false);
      }
    }
  }, [conversationBridge, dispatchConversation, refresh, reviewId, taskId]);

  // Turn settings are what each message ran with, and only the durable turn records them.
  const turnIds = useMemo(
    () => [...new Set(events.map(event => event.turnId).filter((id): id is string => id !== null))],
    [events]);
  const unloaded = turnIds.filter(id => turns[id] === undefined).join(',');
  useEffect(() => {
    if (unloaded === '') return;
    let live = true;
    void Promise.all(unloaded.split(',').map(id => window.bridge.getAgentTurn(id)))
      .then(loaded => {
        if (!live) return;
        loaded.forEach(turn => dispatchConversation({ type: 'turn/loaded', turn }));
      })
      .catch(() => {});
    return () => { live = false; };
  }, [dispatchConversation, unloaded]);

  const activeTurnId = review?.activeTurn?.id ?? null;
  const pendingApprovals = review?.pendingApprovals ?? 0;
  // A missed stream update must not leave a finished review offering Steer and Run next forever.
  useEffect(() => {
    if (reviewId === null || !reviewOpen || (!running && !recovery) || busy || (mode === 'cards' && !ownStream)) return;
    let live = true;
    let timer: ReturnType<typeof setTimeout>;
    const poll = async () => {
      try { await refresh(reviewId, activeTurnId, true); }
      catch { /* Stream and action errors already surface failures; the next status check can retry. */ }
      finally { if (live) timer = setTimeout(() => { void poll(); }, 5000); }
    };
    timer = setTimeout(() => { void poll(); }, 5000);
    return () => { live = false; clearTimeout(timer); };
  }, [activeTurnId, busy, mode, ownStream, recovery, refresh, reviewId, reviewOpen, running]);

  useEffect(() => {
    // The cards answer a waiting reviewer in place, so they read its question too.
    if (reviewId === null || taskId === null || activeTurnId === null || (mode !== 'conversation' && pendingApprovals === 0)) {
      setApprovals([]);
      return;
    }
    let live = true;
    void window.bridge.readAgentReviewApprovals(reviewId, taskId, activeTurnId)
      .then(pending => { if (live) setApprovals(pending); })
      .catch(() => { if (live) setApprovals([]); });
    return () => { live = false; };
  }, [reviewId, taskId, activeTurnId, conversation.lastSequence, mode, pendingApprovals]);

  useEffect(() => {
    if (focusFindingId === null) return;
    setRound('all');
    setSeverity(null);
    const frame = requestAnimationFrame(() => scrollToFinding(focusFindingId));
    return () => cancelAnimationFrame(frame);
  }, [focusFindingId]);

  // Start review offers the pull request's commits, so the first run can cover only some of them; a later round reads them when its menu opens.
  const pullRepo = review === null ? detail?.repo : review.number !== null && !review.sourceTaskId && !review.replay ? review.repo : undefined;
  const startRepo = review === null || review.runs.length === 0 || commitsWanted ? pullRepo : undefined;
  const startNumber = review === null ? detail?.number : review.number ?? undefined;
  const [startCommits, setStartCommits] = useState<DiffCommitDto[]>([]);
  const [commitRange, setCommitRange] = useState<CommitRange>(null);
  useEffect(() => {
    if (startRepo === undefined || startNumber === undefined) return;
    let live = true;
    void window.bridge.fetchPrDiffCommits(startRepo, startNumber)
      .then(commits => { if (live) setStartCommits(commits); })
      .catch(() => { if (live) setStartCommits([]); });
    return () => { live = false; };
  }, [startRepo, startNumber]);
  const chosenCommits = commitRange === null ? undefined : startCommits.slice(commitRange.start, commitRange.end + 1).map(commit => commit.sha);
  const commitPicker = startRepo !== undefined && (review === null || review.runs.length === 0) && <CommitPicker commits={startCommits} range={commitRange} onChange={setCommitRange} />;

  const navigate = useCallback((finding: ReviewFindingDto) => {
    // A finding about the whole pull request has no lines to show in Changes.
    const lines = findingLines(finding);
    if (lines === null) return;
    navigationToken.current += 1;
    onNavigateToChanges({
      path: lines.path,
      side: lines.side,
      startLine: lines.startLine,
      endLine: lines.endLine,
      findingId: finding.id,
      token: navigationToken.current,
    });
  }, [onNavigateToChanges]);

  const findingActions = useFindingActions({
    review: review ?? PLACEHOLDER_REVIEW,
    onReviewChange,
    onNavigate: navigate,
  });
  const actions = findingActions.actions;

  if (workspaceId === undefined) {
    const repository = detail?.repo ?? review?.repo;
    return (
      <>
        <div className="sm-center">
          <div className="sm-unwatched">
            <Tile tone="neutral" size="lg"><Eye size={16} aria-hidden="true" /></Tile>
            <span>Watch {repository ?? 'this repository'} to write briefs and run reviews here.</span>
            {repository && <Button variant="outline" size="sm" type="button" className="sm-btn is-lg" disabled={busy} onClick={() => { void run_(async () => {
              const repositories = await window.bridge.searchRepositories(repository, 30);
              const match = repositories.find(candidate => candidate.fullName.toLowerCase() === repository.toLowerCase());
              if (!match) throw new Error(`Could not find ${repository}. Check your access and try again.`);
              setWatchRepositoryId(match.id);
            }); }}>
              {busy ? 'Loading repository…' : 'Watch repository'}
            </Button>}
            {error !== null && <div className="sm-error" role="alert">{error}</div>}
          </div>
        </div>
        {watchRepositoryId !== null && <AddRepoModal
          initialRepositoryId={watchRepositoryId}
          onAdded={() => onRepositoryWatched?.()}
          onOpenWorkspace={id => { window.location.hash = workspaceRoute(id); }}
          onClose={() => setWatchRepositoryId(null)}
        />}
      </>
    );
  }

  if (review === null) {
    if (detail === null) return null;
    const commits = detail.recentActivity.filter(activity => activity.eventType === 'committed').length;
    const start = <ReviewStart key={`${workspaceId}:${detail.repo}:${detail.number}`} workspaceId={workspaceId} detail={detail}
      commits={chosenCommits} commitPicker={commitPicker} onReviewChange={onReviewChange}
      scope={chosenCommits !== undefined ? `${chosenCommits.length} of ${plural(startCommits.length, 'commit')}`
        : `${plural(detail.changedFiles, 'file')}${commits > 0 ? `, ${plural(commits, 'commit')}` : ''}`} />;
    return <ReviewStartFrame brief={brief} after={<LocalComments localReview={localReview} />}>{start}</ReviewStartFrame>;
  }

  const applyReview = (read: () => Promise<AgentReviewDto>, action: 'prompt' | 'update', pending?: PendingAction) => run_(async () => {
    onReviewChange(await read());
    recordReviewAttentionAction(review, action);
  }, pending);

  const resume = () => applyReview(() => window.bridge.resumeAgentReview(review.id), 'prompt', 'resume');
  const stop = () => applyReview(() => window.bridge.stopAgentReview(review.id), 'update');

  const update = () => run_(async () => {
    const updated = await window.bridge.updateAgentReview(review.id);
    if (currentReviewId.current !== review.id) return;
    onReviewChange(updated);
    recordReviewAttentionAction(review, 'prompt');
    const result = latestRun(updated);
    const resultStatus = reviewStatus(updated).status;
    if (result !== null && (resultStatus === 'ready' || resultStatus === 'nofindings')
      && updated.task.mutationClaim === null && updated.queuedInputIds.length === 0
      && ((result.id === currentRun?.id && currentRun.state === 'ACCEPTED') || result.turnIds.length === 0)) {
      setUpdateNotice({ reviewId: updated.id, runId: result.id, reused: result.id !== currentRun?.id });
    }
  }, 'update');

  // Only Start carries chosen commits; on a prepared working copy it starts this open review's first run.
  const reviewChosen = (commits: string[], number: number) =>
    applyReview(() => window.bridge.startAgentReview(review.workspaceId, review.repo, number, commits), 'prompt', 'update');

  const message = (delivery: 'TURN' | 'STEER' | 'QUEUE') => run_(async current => {
    const text = composer.trim();
    if (text === '') return;
    const key = submissions.keyFor(delivery === 'TURN' ? 'send' : delivery === 'STEER' ? 'steer' : 'queue',
      review.activeTurn?.id ?? review.task.id, review.task.id, text, []);
    if (delivery === 'TURN') {
      // A new turn's message moves into the conversation at once; its durable event replaces it there.
      // A lost response can be retried after its original event has already reached history.
      const after = pendingSend.current?.key === key ? pendingSend.current.after : conversationRef.current.lastSequence;
      pendingSend.current = { key, after };
      setConversation(current => ({ ...current, pendingMessage: { text, attachments: [], after } }));
      setComposer('');
    }
    try {
      // A steer is for the turn on screen; the retained key also makes changing delivery after a lost answer safe.
      const updated = await window.bridge.messageAgentReview(review.id, text, delivery, key, delivery === 'STEER' ? review.activeTurn?.id : undefined);
      submissions.settled(key);
      if (pendingSend.current?.key === key && conversationRef.current.pendingMessage === null) pendingSend.current = null;
      if (!current()) return;
      onReviewChange(updated);
      recordReviewAttentionAction(review, 'prompt');
      setComposer('');
    }
    catch (failure) {
      if (!current()) throw failure;
      // Steer or Queue can finish while an earlier Send still awaits its review presentation.
      const ownsPending = pendingSend.current?.key === key;
      if (ownsPending && !unconfirmedRequest(failure)) pendingSend.current = null;
      if (alreadySent(failure)) {
        submissions.settled(key);
        if (ownsPending) dispatchConversation({ type: 'message/cleared' });
        setComposer('');
      }
      else {
        if (ownsPending) dispatchConversation({ type: unconfirmedRequest(failure) ? 'message/unconfirmed' : 'message/cleared' });
        setComposer(composer);
      }
      throw failure;
    }
  });

  const failedReviewNotice = status?.status === 'failed' ? <div className="agr-banner is-danger">
    <span className="agr-banner__chip">Could not finish</span>
    <div className="agr-banner__text">
      {status.detail}{' '}
      {provisional(review) ? 'Saved work from this attempt is provisional.' : 'The previous completed review is shown below.'}
      {' '}Resume review starts another review attempt with your saved context. Chat messages only continue the discussion.
    </div>
    <Button size="sm" type="button" className="agr-action is-primary" disabled={busy || recovery || localRun} title={localRunReason}
      onClick={() => { void resume(); }}>Resume review</Button>
    {onOpenWorkspace !== undefined && <Button variant="ghost" size="sm" type="button" className="agr-action is-quiet" onClick={onOpenWorkspace}>See what happened</Button>}
  </div> : null;
  const conversationNotices = <>
    {error !== null && <div className="agr-error" role="alert">{error}</div>}
    {updateNotice?.reviewId === review.id && updateNotice.runId === currentRun?.id && (status?.status === 'ready' || status?.status === 'nofindings') && (
      <div className="agr-banner is-neutral" role="status">
        <span className="agr-banner__chip">{updateNotice.reused ? 'Previous review reused' : 'Nothing new to review'}</span>
        <div className="agr-banner__text">{updateNotice.reused
          ? 'The code and commit messages are unchanged. The previous review still applies.'
          : 'The current changes are already covered by this review.'}</div>
      </div>
    )}
    {findingActions.error !== null && <div className="agr-error" role="alert">{findingActions.error}</div>}
    {recovery && (
      <div className="agr-banner is-danger" role="status">
        Provider shutdown could not be verified. New turns and worktree changes are blocked until recovery finishes.
        <Button variant="outline" size="sm" type="button" className="agr-action" disabled={busy} onClick={requestRuntimeRecovery}>
          {busy ? 'Checking runtime…' : 'Recover runtime'}
        </Button>
      </div>
    )}
  </>;
  const askWhole = () => run_(async () => {
    const body = askText.trim();
    if (body === '') return;
    // A retry keeps the question's key, so a lost answer cannot ask twice. The whole review has no revisions: 1 fills the field.
    const identity = `review:${body}`;
    const idempotencyKey = askKeys.current.get(identity) ?? `review-ask:${crypto.randomUUID()}`;
    askKeys.current.set(identity, idempotencyKey);
    onReviewChange(await window.bridge.askAgentReview(review.id, null, 1, body, idempotencyKey));
    askKeys.current.delete(identity);
    setAskText('');
    recordReviewAttentionAction(review, 'prompt');
  });

  const takeAside = (point: AsidePoint, keep: boolean) => run_(async () => {
    onReviewChange(await window.bridge.takeAgentReviewAside(review.id, point.runId, point.candidate, keep));
    recordReviewAttentionAction(review, 'update');
  });

  const cardBusy = busy || recovery || findingActions.busy;
  const card = (finding: ReviewFindingDto, quiet = false) => <ReviewFindingCard review={review} finding={finding}
    viewerLogin={viewer?.login ?? ''} viewerAvatarUrl={viewer?.avatarUrl ?? null}
    actions={quiet ? { ...actions, onNavigate: undefined } : actions} busy={cardBusy} defaultOpen={quiet ? false : undefined} />;
  const retained = review.findings.filter(finding => !findingInResults(review, finding) && finding.stateReason !== ASIDE_DROPPED);
  const elapsed = reviewElapsed(review, now);
  const progress = reviewProgress(review);
  const pass = run === null ? -1 : reviewPasses(run).indexOf('active');
  const passes = pass < 0 ? '' : `pass ${pass + 1} of ${PASSES.length}`;
  const behind = (headSha !== undefined && currentRun !== null && headSha !== currentRun.headSha) || newCommits(review);
  const blocked = busy || recovery || localRun;
  const finishedAt = currentRun?.endedAt == null ? '' : clock(currentRun.endedAt);
  const tip = status === null ? '' : [`${status.label} · ${status.detail}`, ...progress === null ? [] : [progress.phase, ...progress.facts]].join('\n');
  const kind = status?.status ?? 'ended';
  const headState: ReviewHeadState = kind === 'running' || kind === 'queued'
    ? { tone: 'info', icon: null, label: status?.label ?? 'Reviewing', sub: kind === 'queued' ? status?.detail ?? '' : passes || elapsed || '', title: tip }
    : kind === 'approval' ? { tone: 'warn', icon: CircleHelp, label: 'Waiting for you', sub: '', title: tip }
      : kind === 'stopped' ? { tone: 'neutral', icon: Pause, label: 'Stopped', sub: passes === '' ? '' : `at ${passes}`, title: tip }
        : kind === 'failed' ? { tone: 'bad', icon: CircleAlert, label: 'Review failed', sub: '', title: tip }
          : kind === 'recovery' ? { tone: 'bad', icon: CircleAlert, label: 'Recovery required', sub: '', title: tip }
            : kind === 'prepared' ? { tone: 'neutral', icon: Search, label: 'Not started', sub: 'working copy ready', title: tip }
              : kind === 'waiting' ? { tone: 'neutral', icon: Clock, label: 'Waiting for developer', sub: '', title: tip }
                : kind === 'ended' ? { tone: 'neutral', icon: Check, label: 'Ended', sub: finishedAt, title: tip }
                  : behind ? { tone: 'info', icon: GitCommitHorizontal, label: 'New commits', sub: finishedAt === '' ? '' : `since ${finishedAt}`,
                    title: `Reviewed ${shortSha(currentRun?.headSha ?? '')}. ${review.number === null ? 'The working copy' : 'The pull request'} is now at ${shortSha(headSha ?? review.observedHeadSha ?? '')}.` }
                    : { tone: 'ok', icon: Check, label: 'Reviewed', sub: finishedAt, title: tip };
  const again = () => { void (chosenCommits === undefined || startNumber === undefined ? update() : reviewChosen(chosenCommits, startNumber)); };
  const primary: ReviewHeadAction | null = review.state !== 'OPEN' || kind === 'waiting' ? null
    : kind === 'recovery' ? { label: busy ? 'Checking…' : 'Recover runtime', icon: RefreshCw, disabled: busy, onClick: requestRuntimeRecovery }
      : running ? { label: 'Stop', icon: Square, title: 'Stop the review. Findings so far stay.', disabled: busy, onClick: () => { void stop(); } }
        // A resume shows as Reviewing at once; until the reviewer answers, its button says so instead of offering another start.
        : resuming ? { label: 'Starting…', icon: Play, disabled: true, busy: true, onClick: () => {} }
          : kind === 'stopped' ? { label: 'Resume', icon: Play, title: localRunReason ?? 'Goes on from the saved state', disabled: blocked, onClick: () => { void resume(); } }
            : kind === 'failed' ? { label: 'Try again', icon: RefreshCw, title: localRunReason ?? 'Starts another review attempt with your saved context',
              disabled: blocked, onClick: () => { void resume(); } }
              : { label: pendingAction === 'update' ? 'Checking…' : review.runs.length === 0 ? 'Start review' : behind ? 'Review latest' : 'Review again',
                icon: review.runs.length === 0 ? Play : RefreshCw, title: localRunReason ?? (behind ? 'Review the new commits as a new round' : 'Review the latest changes'),
                disabled: blocked, busy: pendingAction === 'update', onClick: again };
  const chooseCommit = review.state === 'OPEN' && pullRepo !== undefined && startNumber !== undefined && kind !== 'waiting';
  const endLabel = review.runs.length === 0 && review.sourceTaskId == null ? 'Remove worktree' : 'End review';
  const menu = !chooseCommit && onOpenWorkspace === undefined && (review.state !== 'OPEN' || running) ? null : (closeMenu: () => void) => <>
    {chooseCommit && <>
      <span className="sm-label">Review a commit</span>
      {startCommits.length === 0 && <span className="sm-menu__i sm-dim">Reading commits…</span>}
      {[...startCommits].reverse().slice(0, MENU_COMMITS).map(commit => <button key={commit.sha} type="button" role="menuitem" className="sm-menu__i" disabled={blocked || running}
        title={localRunReason ?? (running ? 'Wait for the current agent work to finish' : commit.message ?? undefined)}
        onClick={() => { closeMenu(); if (startNumber !== undefined) void reviewChosen([commit.sha], startNumber); }}>
        <span className="sm-mono sm-dim">{shortSha(commit.sha)}</span><span className="sm-ell">{(commit.message ?? '').split('\n')[0]}</span>
        <span className="sm-menu__meta">{relativeTime(commit.authoredAt)}</span>
      </button>)}
      <div className="sm-menu__sep" />
    </>}
    {review.state === 'OPEN' && (kind === 'failed' || kind === 'stopped') && <button type="button" role="menuitem" className="sm-menu__i" disabled={blocked}
      title={localRunReason ?? 'Leaves this attempt and reviews the latest changes again'} onClick={() => { closeMenu(); again(); }}>
      <RefreshCw size={14} aria-hidden="true" />Review again</button>}
    {onOpenWorkspace !== undefined && <button type="button" role="menuitem" className="sm-menu__i" onClick={() => { closeMenu(); onOpenWorkspace(); }}>
      <MessageSquare size={14} aria-hidden="true" />Reviewer’s conversation</button>}
    {review.state === 'OPEN' && !running && <button type="button" role="menuitem" className="sm-menu__i is-danger" disabled={blocked}
      title={localRunReason ?? 'Completes the task and cleans the worktree; the findings and discussion stay'} onClick={() => { closeMenu(); setEnding(true); }}>
      <X size={14} aria-hidden="true" />{endLabel}</button>}
  </>;

  const shown = (finding: ReviewFindingDto) => inRound(finding) && (severity === null || severityOf(finding.severity) === severity);
  const counts = Object.fromEntries(SEVERITIES.map(each => [each,
    findings.filter(finding => finding.state === 'OPEN' && inRound(finding) && severityOf(finding.severity) === each).length])) as Record<Severity, number>;
  const open = findings.filter(finding => finding.state === 'OPEN' && shown(finding));
  const settled = findings.filter(finding => finding.state === 'RESOLVED' && shown(finding));
  // All rounds groups the findings under the round that found them, newest first; one round shows them flat, the resolved ones after.
  const groups: Array<{ key: string; label: string; sha: string; meta: string; items: ReviewFindingDto[] }> = (roundRun === null && rounds.length > 1
    ? [...[...rounds].reverse().map(item => ({ key: item.id, label: `Round ${rounds.indexOf(item) + 1}`, sha: shortSha(item.headSha), meta: relativeTime(item.endedAt ?? item.createdAt),
      items: [...open, ...settled].filter(finding => finding.runId === item.id) })),
    { key: 'other', label: 'Other', sha: '', meta: '', items: [...open, ...settled].filter(finding => !rounds.some(item => item.id === finding.runId)) }]
    : [{ key: 'open', label: '', sha: '', meta: '', items: open }, { key: 'resolved', label: `Resolved · ${settled.length}`, sha: '', meta: '', items: settled }])
    .filter(group => group.items.length > 0);
  const out = { withdrawn: withdrawn.filter(shown), left: retained.filter(finding => severity === null || severityOf(finding.severity) === severity),
    aside: severity === null ? setAside(review).filter(point => roundRun === null || point.runId === roundRun.id) : [] };
  const outLabel = [out.withdrawn.length > 0 ? `${out.withdrawn.length} withdrawn` : '', out.left.length > 0 ? `${out.left.length} left out` : '',
    out.aside.length > 0 ? `${out.aside.length} set aside` : ''].filter(Boolean).join(' · ');
  // Every card stays mounted under one parent, so a question being written survives a change of round, severity or grouping.
  const placed = new Set<string>();
  const place = (finding: ReviewFindingDto, hidden = false) => {
    placed.add(finding.id);
    return <div key={finding.id} hidden={hidden}>{card(finding, !findingInResults(review, finding))}</div>;
  };
  const cards = [
    ...groups.flatMap(group => [
      ...group.label === '' ? [] : [<div key={`group:${group.key}`} className="sm-group"><span className="sm-label">{group.label}</span>
        {group.sha !== '' && <span className="sm-mono sm-dim">{group.sha}</span>}{group.meta !== '' && <span className="sm-dim sm-small">{group.meta}</span>}</div>],
      ...group.items.map(finding => place(finding)),
    ]),
    ...running && currentRun?.state === 'RUNNING' ? [<div key="working" className="sm-rows"><div className="sm-row" role="status">
      <Tile tone="info" size="sm"><span className="agr-spinner" aria-hidden="true" /></Tile>
      <span className="sm-muted sm-ell sm-gap" style={{ fontSize: 12 }}>{progress?.phase ?? status?.detail ?? 'Reviewing'}</span>
      <span className="sm-skel" style={{ width: 80 }} />
    </div></div>] : [],
    ...outLabel === '' ? [] : [
      <button key="out" type="button" className={`sm-fold${findings.length === 0 ? ' is-centered' : ''}`} aria-expanded={outOpen}
        title="Findings the reviewer withdrew or left out, and points it set aside" onClick={() => setOutOpen(value => !value)}>
        {outOpen ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}{outLabel}
      </button>,
      ...out.withdrawn.map(finding => place(finding, !outOpen)),
      ...out.left.length === 0 ? [] : [<p key="left" className="sm-muted sm-small" hidden={!outOpen}>
        Left out of the result. Unfinished findings stay provisional; a supported one from a finished review can still be posted.</p>],
      ...out.left.map(finding => place(finding, !outOpen)),
      ...out.aside.length === 0 || !outOpen ? [] : [<div key="aside" className="sm-group"><span className="sm-label">Set aside</span>
        <span className="sm-dim sm-small">found, then judged not worth posting</span></div>,
      ...out.aside.map(point => <SetAsidePoint key={`aside:${point.runId}:${point.candidate}`} point={point} busy={cardBusy} onTake={keep => { void takeAside(point, keep); }} />)],
    ],
  ];
  cards.push(...review.findings.filter(finding => !placed.has(finding.id)).map(finding => place(finding, true)));
  const provisionalCount = running && provisional(review) && currentRun !== null ? findings.filter(finding => finding.runId === currentRun.id && finding.state === 'OPEN').length : 0;
  const coverage = run?.coverage ?? null;
  const warnings = [...new Set(coverage?.warnings ?? [])];
  const covered = run !== null && completeCoverage(run);
  const activityNote = run === null || run.state === 'RUNNING' ? null
    : [covered ? '' : 'coverage incomplete', warnings.length > 0 ? plural(warnings.length, 'warning') : ''].filter(Boolean).join(', ') || null;
  const askMessages = messagesFor(review, null);
  const lastAsked = askMessages.findLast(message => message.author === 'USER');
  const { lead: askLead, answer: askAnswer } = agentAnswer(lastAsked === undefined || askMessages.at(-1) !== lastAsked ? null
    : queued(review, lastAsked) ? 'Queued' : review.activeTurn == null ? null : 'Answering', askMessages.at(-1));
  const askIndex = lastAsked === undefined ? undefined
    : commentIndexTarget({ group: 'mine', lead: askLead, place: 'Whole review', code: false, notes: [askAnswer] }, lastAsked.body);
  // The whole review has one thread, so a link to a question asked in any round lands on it.
  const linked = focusReviewCard?.target.kind === 'card' && focusReviewCard.target.cardId.endsWith(':ask') ? focusReviewCard.target.cardId : null;
  const askCard = linked ?? (currentRun === null ? undefined : `${currentRun.id}:ask`);
  const canAsk = review.state === 'OPEN' && currentRun !== null && !recovery;
  const togglePanel = (next: ReviewPanel) => setPanel(current => current === next ? null : next);
  const closePanel = <button type="button" className="sm-ib" aria-label="Close" onClick={() => setPanel(null)}><X size={14} aria-hidden="true" /></button>;
  // An evidence link opens its reference, which is drawn only while the Evidence panel is open.
  const followLink = (event: MouseEvent) => {
    const link = event.target instanceof Element ? event.target.closest('a.agr-context__link') : null;
    if (link !== null && document.getElementById(decodeURIComponent(link.getAttribute('href')?.slice(1) ?? '')) === null) flushSync(() => setPanel('evidence'));
  };
  const notice = (tone: TileTone, Icon: LucideIcon, text: ReactNode, action?: ReactNode, role?: 'alert' | 'status') => <div className="sm-rows">
    <div className="sm-row is-top" role={role}>
      <Tile tone={tone}><Icon size={12} aria-hidden="true" /></Tile>
      <div className="sm-row__text">{text}</div>
      {action}
    </div>
  </div>;
  const notices = <>
    {error !== null && notice('bad', CircleAlert, error, undefined, 'alert')}
    {findingActions.error !== null && notice('bad', CircleAlert, findingActions.error, undefined, 'alert')}
    {updateNotice?.reviewId === review.id && updateNotice.runId === currentRun?.id && (kind === 'ready' || kind === 'nofindings')
      && notice('neutral', Check, updateNotice.reused ? 'The code and commit messages are unchanged. The previous review still applies.'
        : 'Nothing new to review. The current changes are already covered by this review.', undefined, 'status')}
    {recovery && notice('bad', CircleAlert, 'Provider shutdown could not be verified. New turns and worktree changes are blocked until recovery finishes.', undefined, 'status')}
  </>;
  const failedNotice = kind === 'failed' && notice('bad', CircleAlert, <>
    <div>The reviewer could not finish</div>
    <div className="sm-muted sm-small">{status?.detail} {provisional(review) ? 'Saved work from this attempt is provisional.' : 'The previous completed review is shown below.'}</div>
    {onOpenWorkspace !== undefined && <button type="button" className="sm-tl" onClick={onOpenWorkspace}>See what happened</button>}
  </>, <Button variant="outline" size="sm" type="button" className="sm-btn" disabled={blocked} title={localRunReason} onClick={() => { void resume(); }}>Try again</Button>);
  if (mode === 'conversation') {
    return (
      <div className="agr-pane">
        {conversationNotices}{failedReviewNotice}
        <ReviewActivity
          key={review.id}
          conversationPanel={conversationPanel}
          review={review}
          onOpenReview={onOpenReview}
          localReview={localReview === undefined ? undefined : { ...localReview, threads: localReview.threads.filter(thread => thread.taskId === review.task.id) }}
          findingCard={finding => <ReviewFindingCard review={review} finding={finding} viewerLogin={viewer?.login ?? ''} viewerAvatarUrl={viewer?.avatarUrl ?? null}
            actions={actions} busy={busy || recovery || findingActions.busy} />}
          events={events}
          pendingMessage={conversation.pendingMessage}
          turns={turns}
          models={models}
          providers={providers}
          onSelectModel={selection => { void run_(async () => {
            const updated = await window.bridge.configureAgentReview(review.id, review.task.version, selection.laneId, selection.model, selection.effort, selection.serviceTier);
            onReviewChange(updated);
          }); }}
          pendingApprovals={approvals}
          connection={conversation.connection}
          lastSequence={conversation.lastSequence}
          reviewSequence={reviewSequence}
          history={{
            before: historyBefore(conversation),
            after: historyAfter(conversation),
            loading: historyLoading,
            onLoad: (direction: 'older' | 'newer' | 'latest') => { void loadHistory(direction); },
            onFollow: (following: boolean) => {
              const resumed = following && !followingHistory.current;
              followingHistory.current = following;
              if (resumed && conversationRef.current.lastSequence > (conversationRef.current.events.at(-1)?.sequence ?? 0)) void loadHistory('latest');
            },
          }}
          now={now}
          composer={composer}
          busy={busy}
          onCompose={text => { submissions.draftChanged(review.task.id, text, []); setComposer(text); }}
          onSend={() => { void message('TURN'); }}
          onSteer={() => { void message('STEER'); }}
          onQueue={() => { void message('QUEUE'); }}
          onStop={() => { void stop(); }}
          onDecide={(approvalId: string, decision: AgentApprovalDecision, answers?: Record<string, string>) => {
            void run_(async () => {
              await window.bridge.resolveAgentReviewApproval(review.id, approvalId, decision, answers);
              recordReviewAttentionAction(review, 'update');
              await refresh(review.id);
            });
          }}
          onResumeQueue={() => { void applyReview(() => window.bridge.resumeAgentReviewQueue(review.id), 'prompt'); }}
          onRemoveQueued={queuedInputId => { void applyReview(() => window.bridge.removeAgentReviewQueued(review.id, queuedInputId), 'update'); }}
          onSteerQueued={queuedInputId => {
            const turnId = review.activeTurn?.id;
            if (turnId === undefined) return;
            void applyReview(() => window.bridge.steerAgentReviewQueued(review.id, queuedInputId, turnId), 'prompt');
          }} />
      {recovery && recoveryConfirmation?.reviewId === review.id && (
        <ConfirmDialog
          title="Recover this review’s runtime?"
          confirmLabel={busy ? 'Recovering…' : 'Recover runtime'}
          busy={busy}
          onConfirm={confirmRuntimeRecovery}
          onCancel={() => setRecoveryConfirmation(null)}>
          <p>Only this review’s agent runtime is affected. Its conversation, findings and worktree are kept.</p>
          <p>{recoveryConfirmation.impact.activeTurnId === null
            ? 'This checks and stops any remaining agent activity from the interrupted turn.'
            : 'The current response will be interrupted and pending approvals declined.'}</p>
          <p>Once cleanup is verified, use Resume to continue the same review. Nothing is resent automatically.</p>
        </ConfirmDialog>
      )}
      </div>
    );
  }
  const head = <ReviewHead state={headState} primary={primary} menu={menu} onMenuOpen={() => setCommitsWanted(true)}
    rounds={rounds.map(item => ({ id: item.id, headSha: item.headSha, when: relativeTime(item.endedAt ?? item.createdAt), count: listed.filter(finding => finding.runId === item.id).length }))}
    round={roundRun?.id ?? 'all'} onRound={setRound} total={listed.length} counts={counts} severity={severity} onSeverity={setSeverity} provisional={provisionalCount}
    panel={panel} onPanel={togglePanel} activityNote={activityNote} evidence={run?.evidence.length ?? 0}
    asked={askMessages.filter(message => message.author === 'USER').length} canAsk={canAsk} />;
  return (
    <>
      {brief?.folded === true && <aside className="sm-rail is-left" aria-label="Review, folded">
        <button type="button" className="sm-ib" aria-label="Show the review" title="Show the review" onClick={brief.onUnfold}><PanelLeft size={14} aria-hidden="true" /></button>
        <StateTile state={headState} />
        <SeverityCounts counts={counts} selected={severity} onSelect={next => { setSeverity(next); brief.onUnfold(); }} />
      </aside>}
      <div className={`agr-pane sm-review sm-col${brief?.beside === true ? ' is-beside' : ''}`} hidden={brief?.folded === true}>
        {head}
        <ReviewCommentIndex className="agr-summary sm-cards" mine="Your questions" ref={cardsRef}>
          <div className="sm-inner" onClickCapture={followLink}>
            {brief?.intent}
            {review.mergeVerdict != null && <MergeVerdict verdict={review.mergeVerdict} />}
            {run !== null && reportRunId !== null && run.id !== currentRun?.id && notice('neutral', Clock, `Earlier review · head ${shortSha(run.headSha)}`,
              <Button variant="outline" size="sm" type="button" className="sm-btn" onClick={() => setReportRunId(null)}>Show latest review</Button>)}
            {brief !== undefined && (!brief.beside || brief.guide) && <div className="sm-rows">{!brief.beside && brief.row(false)}{brief.guide}</div>}
            {pending !== undefined && pending.count > 0 && <div className="sm-rows">
              <div className="sm-row is-quiet" title="Comments you wrote that wait in your draft review on GitHub. Only you see them until you submit it.">
                <Tile tone="neutral" size="sm"><Pencil size={12} aria-hidden="true" /></Tile>
                <span>My draft review</span><span className="sm-muted sm-small">{plural(pending.count, 'comment')}</span>
                <span className="sm-gap" />
                <button type="button" className="sm-ib" aria-expanded={draftOpen} aria-label={draftOpen ? 'Hide my draft comments' : 'Show my draft comments'}
                  onClick={() => setDraftOpen(value => !value)}>{draftOpen ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}</button>
              </div>
              {draftOpen && <div className="sm-rows__more">{pending.cards}</div>}
            </div>}
            {notices}
            {kind === 'prepared' && notice('neutral', Search, 'Your working copy is ready in Tears of time. Start review when you want an agent to review this pull request.')}
            {worktreeNotice !== null && notice('neutral', GitCommitHorizontal, <><div>{worktreeNotice.label}</div><div className="sm-muted sm-small">{worktreeNotice.message}</div></>)}

            {panel === 'ask' && <section className="sm-panel" aria-label="Ask the reviewer" data-review-card={askCard} {...askIndex}>
              <div className="sm-panel__head"><span className="sm-label">Ask the reviewer</span><span className="sm-dim sm-small">whole review</span><span className="sm-gap" />{closePanel}</div>
              <div className="sm-panel__body">
                <ReviewThread review={review} messages={askMessages} viewerLogin={viewer?.login ?? ''} viewerAvatarUrl={viewer?.avatarUrl ?? null} />
                <ThinComposer field={<textarea className="agt-compose__input" rows={1} value={askText} disabled={!canAsk} placeholder="Ask about the whole review"
                  aria-label="Ask the reviewer about the whole review" onChange={event => setAskText(event.target.value)}
                  onKeyDown={event => {
                    if (event.key !== 'Enter' || !(event.metaKey || event.ctrlKey)) return;
                    event.preventDefault();
                    // The key sends what the button would, and like the button not while another request is out.
                    if (canAsk && !busy) void askWhole();
                  }} />}
                  end={onOpenWorkspace !== undefined && <button type="button" className="agt-compose__chip" onClick={onOpenWorkspace}>Reviewer’s conversation
                    <ArrowUpRight size={16} aria-hidden="true" /></button>}>
                  <Button size="sm" type="button" disabled={!canAsk || busy || askText.trim() === ''}
                    title={review.state === 'CLOSED' ? 'This review has ended' : askQueues(review) ? 'The reviewer is busy. Your question queues.' : undefined}
                    onClick={() => { void askWhole(); }}><MessageSquare aria-hidden="true" />{askQueues(review) ? 'Queue question' : 'Ask'}</Button>
                </ThinComposer>
              </div>
            </section>}

            {panel === 'activity' && <section className="sm-panel" aria-label="Activity" data-review-card={run === null ? undefined : `${run.id}:details`}>
              <div className="sm-panel__head"><span className="sm-label">Activity</span><span className="sm-gap" />{closePanel}</div>
              <div className="sm-panel__body">
                {run === null ? <p className="agr-run__empty">The review has not started yet.</p>
                  : <ReviewActivityPanel review={review} run={run} now={now} activity={activity} warnings={<>
                    {run.state !== 'RUNNING' && <div className="sm-coverage">
                      <Tile tone={covered ? 'ok' : 'warn'} size="sm">{covered ? <Check size={12} aria-hidden="true" /> : <CircleAlert size={12} aria-hidden="true" />}</Tile>
                      <span>{covered ? 'Coverage complete' : 'Coverage incomplete'}</span><span className="sm-muted sm-small">{plural(run.changedFiles, 'file')}</span>
                    </div>}
                    {warnings.map(warning => <div key={warning} className="sm-coverage" aria-label="Verification warning">
                      <Tile tone="warn" size="sm"><CircleAlert size={12} aria-hidden="true" /></Tile>
                      <div className="sm-msg__body"><MarkdownBody body={warning} repository={review.repo} /></div>
                    </div>)}
                  </>}>
                    <ReviewDetails run={run} repository={review.repo} />
                  </ReviewActivityPanel>}
              </div>
            </section>}

            {panel === 'evidence' && <section className="sm-panel" aria-label="Evidence">
              <div className="sm-panel__head"><span className="sm-label">Evidence · {plural(run?.evidence.length ?? 0, 'reference')}</span><span className="sm-gap" />{closePanel}</div>
              <div className="sm-panel__body">
                {run === null ? <p className="agr-run__empty">The review has not started yet.</p> : <ReviewEvidencePanel review={review} run={run} />}
              </div>
            </section>}

            {waiting && <section className="sm-panel is-asking" aria-label="The reviewer is waiting for your answer">
              <div className="sm-panel__body">
                {approvals.length === 0 ? <div className="sm-msg">
                  <span className="sm-avatar is-agent"><ProviderAvatar id={review.task.laneId} size={20} /></span>
                  <div className="sm-msg__body"><div className="sm-msg__who"><span>Reviewer asks</span></div>
                    The reviewer is waiting for your answer before it can go on.</div>
                </div> : approvals.map(approval => <PendingApprovalCard key={approval.approvalId} approval={approval}
                  onDecide={(approvalId, decision, answers) => { void run_(async () => {
                    await window.bridge.resolveAgentReviewApproval(review.id, approvalId, decision, answers);
                    recordReviewAttentionAction(review, 'update');
                    await refresh(review.id);
                  }); }} />)}
                {onOpenWorkspace !== undefined && <div className="sm-panel__foot">
                  <Button variant="outline" size="sm" type="button" className="sm-btn" onClick={onOpenWorkspace}>Open the reviewer’s conversation</Button>
                </div>}
              </div>
            </section>}

            {failedNotice}

            {findings.length === 0 && kind === 'nofindings' && <>
              <div className="sm-none">
                <Tile tone="ok" size="lg"><Check size={16} aria-hidden="true" /></Tile>
                <span title="The reviewer recorded complete coverage of the review scope. Complete means the scope was reviewed, not that the pull request is guaranteed correct.">No findings</span>
                {currentRun !== null && <span className="sm-muted sm-small">{plural(currentRun.changedFiles, 'file')}, round {Math.max(1, rounds.indexOf(currentRun) + 1)} · {shortSha(currentRun.headSha)}</span>}
              </div>
            </>}
            {roundRun !== null && listed.length > 0 && !listed.some(inRound) && <p className="sm-muted sm-small">No findings in this round.</p>}

            {cards}
            <LocalComments localReview={localReview} />
          </div>
        </ReviewCommentIndex>
      </div>
      {ending && <ConfirmDialog title={review.runs.length === 0 && review.sourceTaskId == null ? 'Remove this worktree?' : 'End this review?'} confirmLabel={endLabel}
        onConfirm={() => { setEnding(false); void applyReview(() => window.bridge.endAgentReview(review.id), 'update'); }} onCancel={() => setEnding(false)}>
        <p>This completes the review task and cleans its worktree. The findings and the discussion stay.</p>
      </ConfirmDialog>}
      {recovery && recoveryConfirmation?.reviewId === review.id && (
        <ConfirmDialog
          title="Recover this review’s runtime?"
          confirmLabel={busy ? 'Recovering…' : 'Recover runtime'}
          busy={busy}
          onConfirm={confirmRuntimeRecovery}
          onCancel={() => setRecoveryConfirmation(null)}>
          <p>Only this review’s agent runtime is affected. Its conversation, findings and worktree are kept.</p>
          <p>{recoveryConfirmation.impact.activeTurnId === null
            ? 'This checks and stops any remaining agent activity from the interrupted turn.'
            : 'The current response will be interrupted and pending approvals declined.'}</p>
          <p>Once cleanup is verified, use Resume to continue the same review. Nothing is resent automatically.</p>
        </ConfirmDialog>
      )}
    </>
  );
}

/** Where a review that has not started offers to: a column beside the brief's page, or with the brief's own offer in the middle of the area. */
export function ReviewStartFrame({ brief, after, children }: { brief: SummaryBrief | undefined; after?: ReactNode; children: ReactNode }) {
  const local = <div className="sm-start__local"><LocalNote /></div>;
  return brief?.beside === true ? <div className="agr-pane sm-review sm-col is-beside" hidden={brief.folded}>
    <div className="sm-scroll"><div className="sm-inner">{brief.intent}<div className="sm-rows">{children}{brief.guide}</div>{local}{after}</div></div>
  </div> : <div className="sm-center" hidden={brief?.folded}>
    <div className="sm-start">{brief?.intent}<div className="sm-rows">{brief?.row(true)}{children}{brief?.guide}</div>{local}{after}</div>
  </div>;
}

function scrollToFinding(findingId: string) {
  // Tears of time keeps a hidden copy of a finding card earlier in the page, so look only inside this tab.
  const element = document.querySelector(`.agr-summary [data-finding-id="${CSS.escape(findingId)}"]`);
  const card = element?.querySelector('details');
  if (card !== null && card !== undefined) card.open = true;
  for (let ancestor = element?.parentElement; ancestor; ancestor = ancestor.parentElement) {
    if (ancestor instanceof HTMLDetailsElement) ancestor.open = true;
  }
  element?.scrollIntoView({ behavior: 'smooth', block: 'center' });
}

export function LocalComments({ localReview }: { localReview: LocalReviewThreads | undefined }) {
  if (localReview === undefined || localReview.threads.length === 0) return null;
  return <section className="agr-local-comments" aria-label="Local review comments">
    <div className="sm-group"><span className="sm-label">Local review comments</span><span className="sm-dim sm-small">{localReview.threads.length} private</span></div>
    {localReview.threads.map(thread => <LocalReviewThreadCard key={thread.id} {...localReview} thread={thread} />)}
  </section>;
}
