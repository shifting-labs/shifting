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
import { PullRequestWorkspaceProvider, readPullRequestViewer, useHostingPresentation, usePullRequestBridge } from './PullRequestWorkspace';
import { shortSha } from '@shifting/ui/displayText';
import type { LucideIcon } from 'lucide-react';
import { Bell, Check, CircleSlash, Ellipsis, Eye, GitPullRequest, Maximize2, MessageCircle, MessageSquareCheck, PanelRight, RefreshCw, UserRound, X } from 'lucide-react';
import { startTransition, useCallback, useContext, useEffect, useId, useMemo, useRef, useState, type ComponentProps, type KeyboardEvent as ReactKeyboardEvent, type ReactNode, type RefObject } from 'react';
import { findConversationReview, followAgentReview } from '../agents/agentConversations';
import type { ReviewCardFocus } from '../agents/InstructionCard';
import TaskPaneDivider, { useTaskPane } from '../agents/TaskPaneDivider';
import { ConfirmDialog } from '../ConfirmDialog';
import type { IdeUnsavedChanges } from '../ide/contracts';
import UnsavedChanges from '../ide/UnsavedChanges';
import '../css/pulls.css';
import '../css/review-tasks.css';
import { isFindShortcut } from '../FindBar';
import { getCached } from '../dataCache';
import { ATTENTION_SEED, pullRequestAttentionKey, pullRequestItem } from '../home/attention';
import { completeAttentionVisit, recordAttentionAction, useAttentionVisit } from '../home/useAttentionVisit';
import type { MoreChoice } from '../home/MoreMenu';
import type { NavigationMode } from '../navigationHistory';
import { useRecentTouch } from '../recent/useRecentTouch';
import Toast from '../Toast';
import type { AgentTaskDto, Bridge, HostingCapabilitiesDto, HostingServerDto, DiffCommitDto, DiffFileDto, InlineReviewCommentDto, PullRequestDetailDto, PullRequestDto, PullRequestPageDto, PullRequestTaskLink, PullRequestViewer } from '../types';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import UserAvatar from '../UserAvatar';
import { useModalDialog } from '../useModalDialog';
import { useResizablePane } from '../useResizablePane';
import { workspaceReviewTaskRoute } from '../workspaces/model';
import { useLeavePage, useZoom, ZoomActions, ZoomAsPage, ZoomScrim } from '../Zoom';
import { DetailsButton, useScrolled } from '../WorkHeader';
import { openInPlace } from '../workListOpening';
import AgentReviewTab, { type ReviewNavigationTarget } from './agent-review/AgentReviewTab';
import { TaskReviewColumn } from './agent-review/TaskReviewSummary';
import PullBrief from './PullBrief';
import { takePullChanges } from './changesRequest';
import { PullRunContext } from './pullRun';
import type { AgentReviewDto, ReviewDraftDto, ReviewEvent } from './agent-review/contracts';
import { draftCommentCommit, latestReviewDraft, mergeReviewFindings, pendingDraftCount, reviewWithDraft } from './agent-review/model';
import { tabKeyTarget } from '../tabNavigation';
import PullRequestViews, { ChangesTools, type HeaderTab } from './PullRequestViews';
import { PageTabs, TaskBar } from '../agents/TaskTopBar';
import { reviewerOf } from './reviewerOf';
import { usePullWork } from './usePullWork';
import PullDetails, { PullColumns, TaskButtons, usePullDetails } from './PullDetails';
import MergeButton from './MergeBox';
import PullSearchBar from './PullSearchBar';
import BetterWordsButton from './BetterWordsButton';
import CodeExcerpt from './CodeExcerpt';
import CodeTestsTab from './code-tests/CodeTestsTab';
import DetailSkeleton from './DetailSkeleton';
import type { LocalReviewThreads } from './local-review/types';
import { useLocalReviewThreads } from './local-review/useLocalReviewThreads';
import MarkdownBody from './MarkdownBody';
import MarkdownEditor, { MarkdownComposer } from './MarkdownEditor';
import {
  canSubmitReview,
  exactPullNumber,
  keepSelectedPullRequest,
  PULL_TABS,
  reconcilePostedComment,
  reconcilePullRequestDetail,
  reconcileSubmittedReview,
  remotePullRequest,
  rowsForPullSearch,
  rowsForTab,
  tabForInitialPullRequest,
  visibleSelectedId,
  type PullRow,
  type PullTab,
} from './model';
import { usePrivateThreads, type PrivateThreadSource } from './PrivateThread';
import PullChanges, { PendingReviewCards, pendingManualComments, pullReviewThreads, type CommitRange, type DiffAgentComment } from './PullChanges';
import PullOverview, { commentedCodeLines } from './PullOverview';
import { useViewer } from './useViewer';
import { reviewCommentDiffLines, useReviewCommentDiff } from './reviewCommentDiff';
import { mergePullRequestWriteDetail, type PullDetailUpdater } from './pullDetail';
import { errorMessage } from '../errorMessage';
import ErrorDetails from '../ErrorDetails';
import PullRequestHeader, { LineDelta, type PrivateThreadsChoice } from './PullRequestHeader';
import { usePullRequestTaskActions } from './PullRequestTaskActions';
import PullRowItem from './PullRowItem';
import { PendingReviewComments, type PendingReviewCommentChange } from './ReviewDrafts';
import { usePendingReviewComments, useReviewDraft } from './usePendingReviewComments';
import { ReviewThreadCard, ReviewThreadCodeTitle, ReviewThreadMessage } from './ReviewThreadCard';
import { usePrCommentCommand } from './usePrCommentCommand';
import { usePullCommentThreads } from './usePullCommentThreads';
import { pullRequestDiffRevision, usePullRequestChanges } from './usePullRequestChanges';
import { mergePullRequestDetailStatus, usePullRequestDetail } from './usePullRequestDetail';

type AgentReviewContext = {
  workspaceId: string | undefined;
  review: AgentReviewDto | null;
  developerTask: PullRequestTaskLink | null;
};

export async function loadAgentReviewContext(
  bridge: Pick<Bridge, 'listWorkspaces' | 'findAgentReview' | 'getAgentReview' | 'findPullRequestTask' | 'findTaskAgentReview'>,
  repo: string,
  number: number,
  workspaceId?: string,
  /** The exact review, or its id to read it. */
  requested?: string | AgentReviewDto,
  findTask?: Bridge['findPullRequestTask'],
  pullUrl?: string,
): Promise<AgentReviewContext> {
  const context = async (workspaceId: string, knownTask?: PullRequestTaskLink | null): Promise<AgentReviewContext> => {
    const developerTask = knownTask === undefined ? await bridge.findPullRequestTask(workspaceId, repo, number) : knownTask;
    return { workspaceId, developerTask, review: await findConversationReview(bridge, workspaceId, developerTask?.taskId, { repo, number }) };
  };
  if (requested !== undefined) {
    const reviewId = typeof requested === 'string' ? requested : requested.id;
    const review = typeof requested === 'string' ? await bridge.getAgentReview(reviewId) : requested;
    if (review.id !== reviewId || review.repo.toLowerCase() !== repo.toLowerCase() || review.number !== number
      || (workspaceId !== undefined && review.workspaceId !== workspaceId)) {
      throw new Error('This review does not belong to the selected pull request and workspace.');
    }
    return { workspaceId: review.workspaceId, review, developerTask: review.sourceTaskId == null
      ? await bridge.findPullRequestTask(review.workspaceId, repo, number)
      : { workspaceId: review.workspaceId, taskId: review.sourceTaskId } };
  }
  if (workspaceId !== undefined) {
    return context(workspaceId);
  }
  const workspaces = (await bridge.listWorkspaces()).filter(workspace =>
    `${workspace.monitoredOwner}/${workspace.monitoredRepo}`.toLowerCase() === repo.toLowerCase()
    && (!pullUrl || pullUrl.startsWith(`${(workspace.hostingServer?.webBaseUrl ?? 'https://github.com').replace(/\/$/, '')}/`)));
  if (findTask !== undefined) {
    for (const workspace of workspaces) {
      const task = await findTask(workspace.id, repo, number);
      if (task !== null) return context(workspace.id, task);
    }
  }
  // Several fork workspaces can watch the same upstream. Reuse a review before offering a new one.
  let first: AgentReviewContext = { workspaceId: undefined, review: null, developerTask: null };
  for (const workspace of workspaces) {
    const value = await context(workspace.id);
    if (value.review !== null) return value;
    if (first.workspaceId === undefined || (first.developerTask === null && value.developerTask !== null)) first = value;
  }
  return first;
}

/**
 * The development task whose worktree Tears of time reads instead of any review: the interactive task that owns the pull
 * request and still has its worktree. Both reads are local.
 */
export async function findCodeTask(bridge: Pick<Bridge, 'findPullRequestTask' | 'getAgentTask'>, workspaceId: string, repo: string, number: number) {
  const link = await bridge.findPullRequestTask(workspaceId, repo, number);
  if (link === null) return null;
  const task = await bridge.getAgentTask(link.taskId, link.workspaceId);
  return task.checkoutRemovedAt === null ? task : null;
}

const DETAIL_MIN = 460;
const DETAIL_MAX = 1600;
const DETAIL_DEFAULT = 'min(1120px, calc(100% - 400px))';
const PAGE_SIZE = 50;

export function returnedFromInAppBrowser(wasOpen: boolean, isOpen: boolean) {
  return wasOpen && !isOpen;
}

export function showBlockingDetailLoading(loading: boolean, hasDetail: boolean) {
  return loading && !hasDetail;
}

export function pullRequestSyncNotice(failure: unknown): string | null {
  return errorMessage(failure).includes('A pull request refresh is already in progress')
    ? 'Pull requests are already refreshing.'
    : null;
}

/** Holds the typed text itself: kept in the screen, every letter would redraw the list and the open pull request. */
function PullListSearch({ inputRef, compact, clears, onQuery }: {
  inputRef: RefObject<HTMLInputElement | null>;
  compact: boolean;
  /** Each new count empties the box. */
  clears: number;
  onQuery: (query: string) => void;
}) {
  const [text, setText] = useState('');
  useEffect(() => setText(''), [clears]);
  useEffect(() => {
    const timeout = window.setTimeout(() => startTransition(() => onQuery(text.trim())), 250);
    return () => window.clearTimeout(timeout);
  }, [text, onQuery]);
  return <PullSearchBar inputRef={inputRef} value={text} compact={compact} onChange={setText} />;
}

/** Toolbar width under which the search placeholder shortens. */
const TOOLBAR_COMPACT_WIDTH = 440;

export function compactToolbar(width: number) {
  return width < TOOLBAR_COMPACT_WIDTH;
}

// Use physical keys because Option changes the character typed by the number row.
const FILTER_SHORTCUTS = PULL_TABS.map(({ key }, index) => ({ key, code: `Digit${index + 1}`, hint: `⌥⌘${index + 1}` }));

/** Filter an Option-Command-digit press selects, or null; ⌘1–⌘9 belong to the column's places. */
export function shortcutTab(event: Pick<KeyboardEvent, 'altKey' | 'ctrlKey' | 'code' | 'metaKey'>): PullTab | null {
  if (!event.metaKey || event.ctrlKey || !event.altKey) return null;
  return FILTER_SHORTCUTS.find(shortcut => shortcut.code === event.code)?.key ?? null;
}

/**
 * Tabs the strip has room for inside the toolbar. Four is a cap rather than a
 * fit: a fifth tab still fits a wide pane but stops being scannable.
 */
export function tabSlots(width: number) {
  return width < 260 ? 1 : width < 320 ? 2 : width < 430 ? 3 : 4;
}

/**
 * The filters that get a tab, in the fixed order. The selection takes the
 * last slot when the order would otherwise hide it, so no filter is ever
 * selected and reachable only through the overflow menu.
 */
export function visibleTabs(tab: PullTab, width: number): PullTab[] {
  const slots = tabSlots(width);
  const keys = PULL_TABS.slice(0, slots).map(item => item.key);
  return keys.includes(tab) ? keys : [...keys.slice(0, slots - 1), tab];
}

const TAB_ICONS: Record<PullTab, LucideIcon> = {
  all: GitPullRequest,
  active: UserRound,
  req: Eye,
  monitored: Bell,
  reviewed: Check,
  done: CircleSlash,
};

/**
 * The pull-request list filters: as many tabs as the pane fits, the rest
 * behind an overflow menu. Its own component rather than the segmented
 * control the issue list still uses, because only this one has to decide how
 * many of its filters are on screen.
 */
export function PullFilterTabs({ tab, searching, counts, width, panelId, onSelect }: {
  tab: PullTab;
  /** A search overrides the filter, so no tab reads as selected while one runs. */
  searching: boolean;
  counts: string[];
  /** Available after the window controls and Assistant have taken their space. */
  width: number;
  panelId: string;
  onSelect: (tab: PullTab) => void;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const visible = visibleTabs(tab, width);
  const shown = PULL_TABS.filter(item => visible.includes(item.key));
  const hidden = PULL_TABS.filter(item => !visible.includes(item.key));

  const filters = usePopoverDismiss(() => setMenuOpen(false), false, menuOpen);

  const moveSelection = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    const target = tabKeyTarget(event.key, shown.findIndex(item => item.key === tab), shown.length);
    if (target === null) return;
    event.preventDefault();
    onSelect(shown[target].key);
    (event.currentTarget.children[target] as HTMLElement | undefined)?.focus();
  };

  const pick = (next: PullTab) => {
    setMenuOpen(false);
    onSelect(next);
  };

  return (
    <div className="pulls-toolbar__filters" ref={filters}>
      <div className="pulls-toolbar__tabs" role="tablist" aria-label="Pull request filters" onKeyDown={moveSelection}>
        {shown.map(item => (
          <button
            key={item.key}
            id={`${panelId}-${item.key}`}
            className="pulls-tab"
            type="button"
            role="tab"
            aria-selected={!searching && item.key === tab}
            aria-controls={panelId}
            tabIndex={item.key === tab ? 0 : -1}
            onClick={() => pick(item.key)}
          >
            {item.label}
          </button>
        ))}
      </div>
      <button
        className={`pulls-tab-more${menuOpen ? ' is-open' : ''}`}
        type="button"
        title="More filters"
        aria-label="More filters"
        aria-haspopup="menu"
        aria-expanded={menuOpen}
        onClick={() => setMenuOpen(open => !open)}
      >
        <Ellipsis size={16} aria-hidden="true" />
      </button>
      {menuOpen && (
        <div className="pulls-filter-menu" role="menu" aria-label="More filters">
          {hidden.map(item => {
            const index = PULL_TABS.indexOf(item);
            const Glyph = TAB_ICONS[item.key];
            const checked = !searching && item.key === tab;
            return (
              <button
                key={item.key}
                className="pulls-filter-menu__item"
                type="button"
                role="menuitemradio"
                aria-checked={checked}
                onClick={() => pick(item.key)}
              >
                <Glyph className="pulls-filter-menu__glyph" size={14} aria-hidden="true" />
                <span className="pulls-filter-menu__label">{item.label}</span>
                {/* Counts live here rather than on the tabs: the menu has the
                    room to show them whole. */}
                <span className="pulls-filter-menu__count">{counts[index]}</span>
                <span className="pulls-filter-menu__key" aria-hidden="true">{FILTER_SHORTCUTS[index].hint}</span>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}

export default function PullsScreen(props: Parameters<typeof PullsContent>[0]) {
  return <PullRequestWorkspaceProvider workspaceId={props.repositoryScope?.workspaceId} server={props.repositoryScope?.server} capabilities={props.repositoryScope?.capabilities} repository={props.repositoryScope?.repository}><PullsContent {...props} /></PullRequestWorkspaceProvider>;
}

function PullsContent({
  initialPr,
  initialReviewId,
  initialReview,
  repositoryScope,
  browserOpen = false,
  onSelectPullRequest,
  onClose,
  reviewWorkspace,
}: {
  initialPr?: { repo: string; number: number };
  /** Opens an exact retained review from the workspace Tasks list. */
  initialReviewId?: string;
  /** That review when the caller has just read it; only the first load uses it, so a retry reads it again. */
  initialReview?: AgentReviewDto;
  repositoryScope?: { workspaceId: string; repository: string; server?: HostingServerDto; capabilities?: HostingCapabilitiesDto };
  browserOpen?: boolean;
  onSelectPullRequest?: (reference: { repo: string; number: number }, mode: NavigationMode) => void;
  /** Opens only initialPr over the current page, without list reads or navigation. */
  onClose?: () => void;
  reviewWorkspace?: { actions?: ReactNode; choices?: MoreChoice[] };
}) {
  const bridge = usePullRequestBridge();
  const singlePullRequest = onClose !== undefined || reviewWorkspace !== undefined;
  const scopedWorkspaceId = repositoryScope?.workspaceId;
  const { accountId } = useHostingPresentation();
  const scopedRepository = repositoryScope?.repository;
  const overlay = onClose !== undefined;
  const reviewPane = useTaskPane();
  const overlayRef = useRef<HTMLDivElement | null>(null);
  const [prs, setPrs] = useState<PullRequestDto[]>([]);
  // Undefined until the first read answers.
  const [viewerRead, setViewerRead] = useState<PullRequestViewer | null>();
  const viewer = viewerRead ?? null;
  const viewerLogin = viewerRead === undefined ? undefined : viewerRead?.login ?? null;
  /** The open review of the selected pull request, loaded once per selection and kept live by its tab. */
  const [reviewContext, setReviewContext] = useState<(AgentReviewContext & { key: string; error: string | null }) | null>(null);
  const preloadedReview = useRef(initialReview);
  // Looked up apart from the review, so a slow or failed task lookup never holds up Summary.
  const [codeTaskLookup, setCodeTaskLookup] = useState<{ key: string; task: AgentTaskDto | null } | null>(null);
  const [reviewReload, setReviewReload] = useState(0);
  const retryReviewContext = () => setReviewReload(value => value + 1);
  /** Where Changes should scroll, set when a finding asks to be shown at its diff location. */
  const [reviewNavigation, setReviewNavigation] = useState<ReviewNavigationTarget | null>(null);
  const [changesToolbar, setChangesToolbar] = useState<HTMLElement | null>(null);
  const navigateToChanges = (target: ReviewNavigationTarget): void => {
    changes.changeCommitRange(null);
    setReviewNavigation(target);
    setFocusFindingId(null);
    setReviewCardFocus(null);
    setDetailTab('files');
  };
  /** A finding the Changes tab sent back to Agent review, so its card opens and scrolls. */
  const [focusFindingId, setFocusFindingId] = useState<string | null>(null);
  const [reviewCardFocus, setReviewCardFocus] = useState<ReviewCardFocus | null>(null);
  const [tab, setTab] = useState<PullTab>(PULL_TABS[0].key);
  const [selected, setSelected] = useState<number | null>(null);
  const [detailTab, setDetailTab] = useState<HeaderTab | 'agents' | 'discussions'>('overview');
  const agentView = detailTab === 'agents' || detailTab === 'discussions';
  const coveredAgentTab = useRef<HeaderTab>('overview');
  if (!agentView) coveredAgentTab.current = detailTab;
  const [agentTabTarget, setAgentTabTarget] = useState<HTMLSpanElement | null>(null);
  const [agentBodyTarget, setAgentBodyTarget] = useState<HTMLDivElement | null>(null);
  // Tears of time stays mounted after its first visit so drafts, open files and runs survive tab switches.
  const [codeTabKey, setCodeTabKey] = useState<string | null>(null);
  const [summaryTabKey, setSummaryTabKey] = useState<string | null>(null);
  // Unsaved Tears of time drafts live only in that tab; leaving the PR or closing the pane asks first.
  const codeUnsaved = useRef<IdeUnsavedChanges>({ files: [], drafts: 0 });
  const [discardDrafts, setDiscardDrafts] = useState<{ changes: IdeUnsavedChanges; act: () => void } | null>(null);
  const withCodeDrafts = useCallback((act: () => void) => {
    if (codeUnsaved.current.files.length === 0 && codeUnsaved.current.drafts === 0) act();
    else setDiscardDrafts({ changes: codeUnsaved.current, act });
  }, []);
  const leavePull = useCallback((act: () => void) => withCodeDrafts(() => {
    const pr = selectedPullRequest.current?.pr;
    if (pr !== undefined) void completeAttentionVisit(pullRequestAttentionKey(pr));
    act();
  }), [withCodeDrafts]);
  const closePane = useMemo(() => onClose === undefined ? undefined : () => leavePull(onClose), [leavePull, onClose]);
  const run = useContext(PullRunContext);
  useEffect(() => {
    if (run === null) return;
    const { leave } = run;
    leave.current = leavePull;
    return () => { leave.current = null; };
  }, [run, leavePull]);
  const navigate = (route: string): void => withCodeDrafts(() => {
    onClose?.();
    window.location.hash = route;
  });
  const asPage = useContext(ZoomAsPage);
  // Back never leaves a run's page through here: it goes through the run's own history.
  useLeavePage(closePane ?? withCodeDrafts, run === null);
  const [paneOpen, setPaneOpen] = useState(true);
  // A review's conversation folds away too; one of the two sides always shows.
  const [talkOpen, setTalkOpen] = useState(true);
  const { scrolled, onScrollCapture } = useScrolled(`${detailTab}:${selected ?? ''}`);
  const [privateThreadsChoice, setPrivateThreadsChoice] = useState<PrivateThreadsChoice | null>(null);
  const [heading, setHeading] = useState<HTMLElement | null>(null);
  const [reviewSheet, setReviewSheet] = useState(false);
  const [detailZoomed, setDetailZoomed] = useState(false);
  // One layer for both hosts: the list zooms its own pane, a preview opens already zoomed.
  const zoomLayer = detailZoomed || overlay;
  const leaveZoom = useCallback(() => {
    if (closePane === undefined) {
      const pr = selectedPullRequest.current?.pr;
      if (pr !== undefined) void completeAttentionVisit(pullRequestAttentionKey(pr));
      setDetailZoomed(false);
    }
    else closePane();
  }, [closePane]);
  const zoom = useZoom(leaveZoom, zoomLayer);
  const zoomClass = zoomLayer ? ` is-zoomed ${zoom.cardClass}` : '';
  const detailPane = useResizablePane(null, DETAIL_MIN, DETAIL_MAX, 'start');
  const [loading, setLoading] = useState(!singlePullRequest);
  const [syncing, setSyncing] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [syncError, setSyncError] = useState<string | null>(null);
  const [monitorError, setMonitorError] = useState<string | null>(null);
  const [monitoringIds, setMonitoringIds] = useState<number[]>([]);
  const [toast, setToast] = useState<{ id: number; text: string } | null>(null);
  const [searchClears, setSearchClears] = useState(0);
  const [query, setQuery] = useState('');
  /** Ordinary searches filter loaded pages; a complete #number can look beyond them. */
  const exactNumber = exactPullNumber(query);
  const [numberLookup, setNumberLookup] = useState<{ repo: string; number: number; loading: boolean; error: string | null } | null>(null);
  const hasExactNumber = prs.some(pr => pr.number === exactNumber && pr.repo.toLowerCase() === scopedRepository?.toLowerCase());
  const currentNumberLookup = numberLookup?.repo === scopedRepository && numberLookup?.number === exactNumber && !hasExactNumber
    ? numberLookup : null;
  // The toolbar, not the window: it also renders inside the narrower split pane.
  const [toolbarWidth, setToolbarWidth] = useState(Number.POSITIVE_INFINITY);
  const toolbar = useRef<HTMLElement | null>(null);
  const searchInput = useRef<HTMLInputElement | null>(null);
  const viewerLoginRef = useRef(viewerLogin);
  const rowsId = useId();
  const loadingMoreRequest = useRef(false);
  const loadMoreMarker = useRef<HTMLDivElement | null>(null);
  const openedInitialPr = useRef<string | null>(null);
  const routingInitialPr = useRef<string | null>(null);
  const detailState = useRef<PullRequestDetailDto | null>(null);
  const detailMutationVersion = useRef(0);
  const selectedPullRequest = useRef<{ id: number; key: string; pr: PullRequestDto; paneOpen: boolean } | null>(null);
  const listRequest = useRef(0);
  const manualDetailRefreshRequest = useRef(0);
  const toastId = useRef(0);
  const listContext = useRef({ workspaceId: scopedWorkspaceId, page });
  const browserWasOpen = useRef(browserOpen);
  const monitorRequests = useRef(new Set<number>());
  viewerLoginRef.current = viewerLogin;
  listContext.current = { workspaceId: scopedWorkspaceId, page };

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
    const read = readPullRequestViewer(bridge, { workspaceId: scopedWorkspaceId, accountId, repository: scopedRepository });
    void read.then(profile => { if (!cancelled) setViewerRead(profile); }).catch(() => { if (!cancelled) setViewerRead(null); });
    return () => { cancelled = true; };
  }, [accountId, bridge, scopedRepository, scopedWorkspaceId]);

  const reconcileSelectedRow = useCallback((pr: PullRequestDto) => {
    const selected = selectedPullRequest.current;
    const selectedDetail = detailState.current;
    if (selected === null || selectedDetail === null || pr.id !== selected.id
      || selected.key !== `${selectedDetail.repo.toLowerCase()}#${selectedDetail.number}`) return pr;
    return reconcilePullRequestDetail(pr, {
      state: pr.state,
      updatedAt: selectedDetail.updatedAt,
      author: selectedDetail.author,
      labels: selectedDetail.labels,
      reviewers: selectedDetail.reviewers,
      // The detail carries the card's CI, GitHub's combined status, as of its latest read.
      ciStatus: selected.paneOpen ? selectedDetail.ciStatus : undefined,
      mergeable: selected.paneOpen ? selectedDetail.mergeable : undefined,
      mergeableState: selected.paneOpen ? selectedDetail.mergeableState : undefined,
      unavailableSections: selectedDetail.unavailableSections,
    }, viewerLoginRef.current);
  }, []);

  const applyPage = useCallback((result: PullRequestPageDto) => {
    const selected = selectedPullRequest.current;
    const pullRequests = result.pullRequests.map(reconcileSelectedRow);
    const listed = keepSelectedPullRequest(pullRequests, selected?.pr ?? null);
    setPrs(listed);
    setPage(result.page);
    setHasMore(result.hasMore);
    setSelected(current => listed.some(pr => pr.id === current)
      ? current
      : null);
  }, [reconcileSelectedRow]);

  const readList = useCallback(async (throughPage?: number): Promise<PullRequestPageDto> => {
    const { workspaceId, page } = listContext.current;
    // Replace the loaded range together so refreshes never remove and reload the lower rows.
    const pages = await Promise.all(Array.from({ length: (throughPage ?? page) + 1 }, (_, index) => bridge.fetchPrs(workspaceId, index, PAGE_SIZE)));
    return { ...pages[pages.length - 1], pullRequests: [...new Map(pages.flatMap(result => result.pullRequests).map(pr => [pr.id, pr])).values()] };
  }, [bridge]);

  const loadList = useCallback(async (throughPage?: number) => {
    const request = ++listRequest.current;
    try {
      const result = await readList(throughPage);
      if (request === listRequest.current) {
        applyPage(result);
        setError(null);
      }
    }
    catch (failure) {
      if (request === listRequest.current) setError(errorMessage(failure));
    }
    finally {
      // Background updates can supersede the initial read and must finish its loading state too.
      if (request === listRequest.current) setLoading(false);
    }
  }, [applyPage, readList]);

  useEffect(() => {
    if (singlePullRequest) return;
    return bridge.onPullRequestsSynced(() => { void loadList(); });
  }, [bridge, loadList, singlePullRequest]);

  useEffect(() => {
    let knownIds: Set<number> | null = null;
    const updateAttention = (event: Event) => {
      // Some senders only say that something changed, without rows: the open detail refreshes itself, and the list waits for the next sync.
      const sent = (event as CustomEvent<PullRequestDto[] | null | undefined>).detail;
      if (sent == null) return;
      const rows = sent.filter(pr => scopedRepository === undefined || pr.repo.toLowerCase() === scopedRepository.toLowerCase());
      const updates = new Map(rows.map(pr => [pr.id, pr]));
      const discovered = knownIds === null || rows.some(pr => !knownIds?.has(pr.id));
      knownIds = new Set(updates.keys());
      setPrs(current => current.map(pr => reconcileSelectedRow(updates.get(pr.id) ?? pr)));
      if (singlePullRequest || !discovered) return;
      void loadList();
    };
    window.addEventListener('shifting:pr-attention-updated', updateAttention);
    return () => window.removeEventListener('shifting:pr-attention-updated', updateAttention);
  }, [loadList, reconcileSelectedRow, scopedRepository, scopedWorkspaceId, singlePullRequest]);

  const refreshList = async () => {
    let request: number | null = null;
    setSyncing(true);
    setError(null);
    setSyncError(null);
    try {
      await bridge.syncPrs(scopedWorkspaceId);
      if (listContext.current.workspaceId !== scopedWorkspaceId) return;
      request = ++listRequest.current;
      const result = await readList();
      if (request === listRequest.current) applyPage(result);
    }
    catch (e) {
      if (listContext.current.workspaceId === scopedWorkspaceId
        && (request === null || request === listRequest.current)) {
        const notice = pullRequestSyncNotice(e);
        if (notice !== null) {
          toastId.current += 1;
          setToast({ id: toastId.current, text: notice });
        } else {
          setSyncError(errorMessage(e));
        }
      }
    }
    finally {
      setSyncing(false);
    }
  };

  useEffect(() => {
    if (singlePullRequest) return;
    setLoading(true);
    setError(null);
    setSyncError(null);
    setPrs([]);
    // Another workspace lists different pull requests; don't let applyPage keep the old one before the next render.
    selectedPullRequest.current = null;
    setHasMore(false);
    setPage(0);
    void loadList(0);
  }, [loadList, singlePullRequest, scopedWorkspaceId]);

  useEffect(() => {
    if (singlePullRequest || loading || error !== null || scopedRepository === undefined || exactNumber === null
      || hasExactNumber) return;
    let cancelled = false;
    setNumberLookup({ repo: scopedRepository, number: exactNumber, loading: true, error: null });
    void bridge.lookupPullRequest(scopedRepository, exactNumber)
      .then(pr => {
        if (cancelled) return;
        setPrs(current => current.some(row => row.id === pr.id) ? current : [...current, pr]);
        setNumberLookup(null);
      })
      .catch(failure => {
        if (!cancelled) setNumberLookup({ repo: scopedRepository, number: exactNumber, loading: false, error: errorMessage(failure) });
      });
    return () => { cancelled = true; };
  }, [singlePullRequest, loading, error, scopedRepository, exactNumber, hasExactNumber, bridge]);

  const selectTab = useCallback((next: PullTab) => {
    setTab(next);
    setSearchClears(count => count + 1);
    setQuery('');
  }, []);

  useEffect(() => {
    const node = toolbar.current;
    if (node === null) return;
    const observer = new ResizeObserver(entries => setToolbarWidth(entries[0].contentRect.width));
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  // Capture phase: on this screen Command-F belongs to the list search, and
  // the window-level find bar would otherwise open on top of it.
  useEffect(() => {
    if (singlePullRequest || browserOpen) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      const shortcut = shortcutTab(event);
      if (shortcut === null && !isFindShortcut(event)) return;
      if (document.querySelector('dialog:modal') || (event.target instanceof Element && event.target.closest('.cm-editor, .xterm'))) return;
      event.preventDefault();
      if (shortcut !== null) selectTab(shortcut);
      else {
        event.stopPropagation();
        searchInput.current?.select();
      }
    };
    window.addEventListener('keydown', handleKeyDown, true);
    return () => window.removeEventListener('keydown', handleKeyDown, true);
  }, [singlePullRequest, selectTab, browserOpen]);

  const loadMore = useCallback(async () => {
    if (!hasMore || loadingMoreRequest.current) return;
    const request = listRequest.current;
    loadingMoreRequest.current = true;
    setLoadingMore(true);
    try {
      const result = await bridge.fetchPrs(scopedWorkspaceId, page + 1, PAGE_SIZE);
      if (request !== listRequest.current) return;
      setPrs(current => {
        const loaded = new Set(current.map(pr => pr.id));
        return [...current, ...result.pullRequests.filter(pr => !loaded.has(pr.id))];
      });
      setPage(result.page);
      setHasMore(result.hasMore);
    }
    catch (e) {
      if (request === listRequest.current) setError(errorMessage(e));
    }
    finally {
      loadingMoreRequest.current = false;
      setLoadingMore(false);
    }
  }, [bridge, hasMore, page, scopedWorkspaceId]);

  useEffect(() => {
    const marker = loadMoreMarker.current;
    if (!marker || !hasMore) return;
    const observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) void loadMore();
    }, { root: marker.parentElement, rootMargin: '240px' });
    observer.observe(marker);
    return () => observer.disconnect();
  }, [hasMore, loadMore]);

  useEffect(() => {
    if (!initialPr) {
      routingInitialPr.current = null;
      return;
    }
    if (loading || viewerLogin === undefined) return;
    const initialPrKey = `${initialPr.repo.toLowerCase()}#${initialPr.number}`;
    if (openedInitialPr.current === initialPrKey) return;
    openedInitialPr.current = initialPrKey;
    routingInitialPr.current = initialPrKey;
    const match = prs.find(pr => pr.repo.toLowerCase() === initialPr.repo.toLowerCase()
      && pr.number === initialPr.number);
    if (match) {
      setTab(current => tabForInitialPullRequest(match, current, viewerLogin));
      setSelected(match.id);
      return;
    }
    // Not an effect cleanup: this effect re-runs on every prs change (the first row's
    // own detail load is one), which would abandon the lookup and leave that row showing.
    const stillRouting = () => routingInitialPr.current === initialPrKey;
    bridge.fetchPullRequestDetailByRef(initialPr.repo, initialPr.number).then(value => {
      if (!stillRouting()) return;
      // Rebuilding the whole attention list takes seconds; its next push replaces a row built from the detail.
      const remote = getCached<PullRequestDto[]>(ATTENTION_SEED.prs)?.find(pr => pr.id === value.id) ?? remotePullRequest(value, viewerLogin ?? undefined);
      setPrs(current => current.some(pr => pr.id === remote.id) ? current : [remote, ...current]);
      setTab(current => tabForInitialPullRequest(remote, current, viewerLogin));
      setSelected(remote.id);
    }).catch(e => {
      if (stillRouting()) setError(errorMessage(e));
    });
  }, [bridge, initialPr, loading, prs, viewerLogin]);

  // Exact numbers cross tabs so a closed or unrelated PR is still reachable.
  // Text and author searches keep filtering the loaded rows within the selected tab.
  const rows = useMemo(
    () => rowsForPullSearch(prs, tab, query, viewerLogin),
    [prs, tab, query, viewerLogin],
  );
  const compact = compactToolbar(toolbarWidth);
  // ponytail: one pass per tab over the loaded page; revisit only if the list
  // ever holds thousands of rows. Unloaded pages make each count a floor. The
  // counts stay unfiltered, because rows are filtered below by a page-scoped search.
  const tabCounts = useMemo(
    () => PULL_TABS.map(item => `${rowsForTab(prs, item.key, viewerLogin).length}${hasMore ? '+' : ''}`),
    [hasMore, prs, viewerLogin],
  );
  // A route or a notification names a pull request the loaded page may not hold, and resolving
  // it costs a round trip. Standing the first row in meanwhile opens the wrong pull request.
  const awaitingInitialPr = initialPr !== undefined && selected === null;
  const visibleSelected = singlePullRequest || awaitingInitialPr ? selected : visibleSelectedId(rows, selected);
  const selectedPr = prs.find(pr => pr.id === visibleSelected) ?? null;
  const pendingReview = usePendingReviewComments(selectedPr);
  const { comments: pendingReviewComments, onChange: setPendingReviewComments } = pendingReview;
  const selectedPrId = selectedPr?.id;
  const selectedPrNumber = selectedPr?.number;
  const selectedPrRepo = selectedPr?.repo;
  const selectedPrUrl = selectedPr?.htmlUrl;
  selectedPullRequest.current = selectedPr === null
    ? null
    : { id: selectedPr.id, key: `${selectedPr.repo.toLowerCase()}#${selectedPr.number}`, pr: selectedPr, paneOpen };

  // Only a new selection writes the route. A host may pass a new callback on every render, and a render between another page's
  // hash change and its hashchange event would otherwise replace that route with this pull request's.
  const selectPullRequest = useRef(onSelectPullRequest); selectPullRequest.current = onSelectPullRequest;
  useEffect(() => {
    if (singlePullRequest) return;
    if (selectedPrId === undefined || selectedPrNumber === undefined || selectedPrRepo === undefined) return;
    const selectedKey = `${selectedPrRepo.toLowerCase()}#${selectedPrNumber}`;
    if (routingInitialPr.current !== null) {
      if (routingInitialPr.current === selectedKey) routingInitialPr.current = null;
      return;
    }
    if (selected === null) {
      setSelected(selectedPrId);
      return;
    }
    selectPullRequest.current?.({ repo: selectedPrRepo, number: selectedPrNumber }, 'replace');
  }, [singlePullRequest, selected, selectedPrId, selectedPrNumber, selectedPrRepo]);

  const localReview = useLocalReviewThreads(selectedPr === null ? null : {
    repo: selectedPr.repo, number: selectedPr.number, workspaceId: scopedWorkspaceId,
  }, { active: paneOpen });

  const {
    detail,
    loading: detailLoading,
    error: detailError,
    refresh: refreshDetail,
    update: updateDetail,
  } = usePullRequestDetail(selectedPr, {
    // The in-app browser hides the page. Closing it resumes the detail as an open, which reads again the reactions and
    // thread resolutions someone may have made on GitHub: those leave the pull request's activity unchanged.
    active: paneOpen && !browserOpen,
    onDetail: value => {
      changes.retryFailedRead();
      detailState.current = value;
      setPrs(current => current.map(pr => pr.id === value.id
        ? reconcilePullRequestDetail(pr, value, viewerLoginRef.current)
        : pr));
    },
    onStatus: status => {
      changes.retryFailedRead();
      if (detailState.current !== null) {
        detailState.current = mergePullRequestDetailStatus(detailState.current, status);
      }
      const selected = selectedPullRequest.current;
      setPrs(current => current.map(pr => pr.id === selected?.id
        ? reconcilePullRequestDetail(pr, { state: pr.state, updatedAt: pr.updatedAt, ...status })
        : pr));
    },
  });
  detailState.current = detail;
  const diffRevision = pullRequestDiffRevision(detail, selectedPr?.headPushedAt);
  const changes = usePullRequestChanges(selectedPr, {
    active: paneOpen && detailTab === 'files' && detail !== null,
    revision: diffRevision,
  });
  const { files: diffs, commits: diffCommits, commitRange: diffRange, loading: diffLoading } = changes;
  const displayedDetailError = detailError ?? pendingReview.error ?? (detailTab === 'files' ? changes.error : null) ?? error;

  const updateSelectedDetail = useCallback<PullDetailUpdater>((repo, number, update) => {
    updateDetail(repo, number, current => {
      const next = update(current);
      detailMutationVersion.current += 1;
      detailState.current = next;
      setPrs(rows => rows.map(pr => pr.id === next.id
        ? reconcilePullRequestDetail(pr, next, viewerLoginRef.current)
        : pr));
      return next;
    });
  }, [updateDetail]);

  useEffect(() => {
    manualDetailRefreshRequest.current += 1;
    setError(null);
  }, [selectedPrNumber, selectedPrRepo]);

  const requestedReviewId = selectedPrRepo?.toLowerCase() === initialPr?.repo.toLowerCase() && selectedPrNumber === initialPr?.number
    ? initialReviewId : undefined;
  const reviewKey = selectedPrRepo === undefined || selectedPrNumber === undefined
    ? null
    : `${scopedWorkspaceId ?? ''}:${selectedPrRepo.toLowerCase()}#${selectedPrNumber}:${requestedReviewId ?? ''}`;
  const currentReviewContext = reviewContext?.key === reviewKey ? reviewContext : null;
  // The selection can change without pick() (history, Recent, a route); an open Tears of time follows it to the new PR.
  if (detailTab === 'code' && codeTabKey !== reviewKey) setCodeTabKey(reviewKey);
  if (detailTab === 'review' && summaryTabKey !== reviewKey) setSummaryTabKey(reviewKey);
  const workspaceId = currentReviewContext?.workspaceId;
  const projectedReview = currentReviewContext?.review ?? null;
  const draft = pendingReview.draft;
  const review = useMemo(() => reviewWithDraft(projectedReview, draft), [projectedReview, draft]);
  // Home's review card asked for this pull request's Changes at a finding: shown once the review is here.
  useEffect(() => {
    if (review === null || selectedPrRepo === undefined || selectedPrNumber === undefined) return;
    const target = takePullChanges(selectedPrRepo, selectedPrNumber);
    if (target === null) return;
    changes.changeCommitRange(null);
    setReviewNavigation(target);
    setFocusFindingId(null);
    setReviewCardFocus(null);
    setDetailTab('files');
    // The setters and the range reset are stable; only a new review or selection can answer the request.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [review, selectedPrRepo, selectedPrNumber]);
  const reviewLoading = reviewKey !== null && currentReviewContext === null;
  const reviewError = currentReviewContext?.error ?? null;
  const authored = viewerLogin ? (detail?.author ?? selectedPr?.author)?.toLowerCase() === viewerLogin.toLowerCase() : selectedPr?.origin === 'AUTHORED';
  const codeTaskKey = reviewKey === null || workspaceId === undefined ? null : `${reviewKey}@${workspaceId}`;
  const codeTask = reviewWorkspace === undefined && codeTaskLookup !== null && codeTaskLookup.key === codeTaskKey ? codeTaskLookup.task : null;
  const codeTaskLoading = reviewWorkspace === undefined && codeTaskKey !== null && codeTaskLookup?.key !== codeTaskKey;
  // A watched repository can prepare a working copy before any agent review exists.
  const codeTabShown = workspaceId !== undefined;

  useEffect(() => {
    setReviewNavigation(null);
    setFocusFindingId(null);
    setReviewCardFocus(null);
    if (reviewKey === null || selectedPrRepo === undefined || selectedPrNumber === undefined) return;
    let cancelled = false;
    const preloaded = preloadedReview.current?.id === requestedReviewId ? preloadedReview.current : undefined;
    preloadedReview.current = undefined;
    void loadAgentReviewContext(bridge, selectedPrRepo, selectedPrNumber, scopedWorkspaceId, preloaded ?? requestedReviewId,
      authored ? bridge.findPullRequestTask : undefined, selectedPrUrl)
      .then(context => {
        if (!cancelled) setReviewContext({ ...context, key: reviewKey, error: null });
      })
      .catch(failure => {
        if (!cancelled) setReviewContext(current => current?.key === reviewKey
          ? { ...current, error: errorMessage(failure) }
          : { key: reviewKey, workspaceId: undefined, review: null, developerTask: null, error: errorMessage(failure) });
      });
    return () => { cancelled = true; };
  }, [scopedWorkspaceId, selectedPrRepo, selectedPrNumber, selectedPrUrl, reviewKey, reviewReload, requestedReviewId, authored, bridge]);

  useEffect(() => {
    if (requestedReviewId !== undefined || selectedPrRepo === undefined || selectedPrNumber === undefined || review?.number === selectedPrNumber) return;
    const reference = `${selectedPrRepo.toLowerCase()}#${selectedPrNumber}`;
    let last: string | undefined;
    return bridge.onAppNotices?.(({ notices }) => {
      const notice = notices.find(item => item.reviewId !== null && item.pullRequest?.toLowerCase() === reference
        && (scopedWorkspaceId === undefined || item.workspaceId === scopedWorkspaceId));
      if (notice === undefined || notice.id === last) return;
      last = notice.id;
      setReviewReload(value => value + 1);
    });
  }, [bridge, requestedReviewId, review?.number, scopedWorkspaceId, selectedPrNumber, selectedPrRepo]);

  // The worktree is what Tears of time binds to, so a development task wins however the pull request was opened.
  useEffect(() => {
    if (codeTaskKey === null || workspaceId === undefined || selectedPrRepo === undefined || selectedPrNumber === undefined) return;
    let cancelled = false;
    void findCodeTask(bridge, workspaceId, selectedPrRepo, selectedPrNumber)
      // A failed lookup falls back to the review host; the task window still offers the task's own Tears of time.
      .catch((): null => null)
      .then(task => {
        if (!cancelled) setCodeTaskLookup({ key: codeTaskKey, task });
      });
    return () => { cancelled = true; };
  }, [codeTaskKey, workspaceId, selectedPrRepo, selectedPrNumber, reviewReload, bridge]);

  const updateReview = useCallback((updated: AgentReviewDto) => {
    setReviewContext(current => current !== null && current.key === reviewKey
      && current.workspaceId === updated.workspaceId
      && updated.repo.toLowerCase() === selectedPrRepo?.toLowerCase()
      && (updated.number === selectedPrNumber || (codeTask !== null && updated.sourceTaskId === codeTask.id))
      ? { ...current, review: mergeReviewFindings(current.review, updated) }
      : current);
  }, [reviewKey, selectedPrRepo, selectedPrNumber, codeTask]);

  // Summary and Tears of time each follow the review while shown. PR and Changes draw its findings and their
  // threads too; main keeps one reader per review, so this one runs only while neither of those tabs is shown.
  const followedReviewId = reviewWorkspace === undefined && review?.state === 'OPEN' && (detailTab === 'overview' || detailTab === 'files') ? review.id : null;
  useEffect(() => followedReviewId === null ? undefined : followAgentReview(bridge, followedReviewId, updateReview), [bridge, followedReviewId, updateReview]);

  const privateThreads = usePullCommentThreads({
    pr: selectedPr, fixable: authored && (detail?.state ?? selectedPr?.state)?.toLowerCase() === 'open',
    workspaceId, review, task: codeTask, loading: reviewLoading || codeTaskLoading, error: reviewError,
    active: detailTab === 'overview', onReviewChange: updateReview, onReload: retryReviewContext,
  });

  const authoredByViewer = viewerLogin ? detail?.author?.toLowerCase() === viewerLogin.toLowerCase() : selectedPr?.origin === 'AUTHORED';
  const taskActions = usePullRequestTaskActions({
    repo: selectedPr?.repo, number: selectedPr?.number, title: detail?.title ?? selectedPr?.title, authored: authoredByViewer, open: detail?.state?.toLowerCase() === 'open',
    workspaceId, loading: reviewLoading, contextError: reviewError, review, existingTask: currentReviewContext?.developerTask != null,
    onRetryContext: retryReviewContext, onOpen: target => withCodeDrafts(() => openInPlace(target, asPage)),
  });

  const openFindingInReview = (findingId: string) => {
    setFocusFindingId(findingId);
    setReviewCardFocus(null);
    setDetailTab('review');
  };

  const pick = (row: PullRow) => withCodeDrafts(() => {
    onSelectPullRequest?.({ repo: row.repo, number: row.num }, 'push');
    setSelected(row.id);
    setDetailTab('overview');
    setReviewNavigation(null);
    setFocusFindingId(null);
    setReviewCardFocus(null);
  });

  const toggleMonitor = async (row: PullRow) => {
    if (monitorRequests.current.has(row.id)) return;
    monitorRequests.current.add(row.id);
    setMonitoringIds(current => [...current, row.id]);
    setMonitorError(null);
    try {
      const updated = await bridge.setPrMonitored(row.id, !row.monitored);
      setPrs(current => current.map(pr => pr.id === updated.id ? updated : pr));
      window.dispatchEvent(new CustomEvent('shifting:pr-monitor-changed'));
    }
    catch (failure) {
      setMonitorError(`Could not ${row.monitored ? 'stop monitoring' : 'monitor'} ${row.repo} #${row.num}. ${errorMessage(failure)}`);
    }
    finally {
      monitorRequests.current.delete(row.id);
      setMonitoringIds(current => current.filter(id => id !== row.id));
    }
  };

  const refreshChanges = changes.refresh;
  const refreshPendingReview = pendingReview.refresh;
  const refresh = useCallback(async () => {
    if (!selectedPr || detailLoading) return;
    const selectedKey = `${selectedPr.repo.toLowerCase()}#${selectedPr.number}`;
    if (selectedPullRequest.current?.key !== selectedKey) return;
    const request = ++manualDetailRefreshRequest.current;
    let listVersion = listRequest.current;
    const requestMutationVersion = detailMutationVersion.current;
    await Promise.all([refreshDetail(), refreshPendingReview()]);
    if (request !== manualDetailRefreshRequest.current
        || selectedPullRequest.current?.key !== selectedKey) return;
    refreshChanges();
    if (singlePullRequest || listVersion !== listRequest.current) return;
    try {
      listVersion = ++listRequest.current;
      const result = await readList();
      if (request === manualDetailRefreshRequest.current
          && selectedPullRequest.current?.key === selectedKey
          && listVersion === listRequest.current
          && requestMutationVersion === detailMutationVersion.current) applyPage(result);
    }
    catch (failure) {
      if (request === manualDetailRefreshRequest.current
          && selectedPullRequest.current?.key === selectedKey
          && listVersion === listRequest.current) setError(errorMessage(failure));
    }
  }, [applyPage, readList, detailLoading, singlePullRequest, refreshChanges, refreshDetail, refreshPendingReview, selectedPr]);

  const applyWrittenDetail = (value: PullRequestDetailDto,
    mark: (pr: PullRequestDto, written: Pick<PullRequestDetailDto, 'state' | 'updatedAt'>, at: string) => PullRequestDto) => {
    const current = selectedPullRequest.current;
    if (current?.key !== `${value.repo.toLowerCase()}#${value.number}`) return;
    updateSelectedDetail(value.repo, value.number, detail => mergePullRequestWriteDetail(detail, value));
    setPrs(rows => rows.map(pr => pr.id === current.id
      ? mark(pr, { state: value.state, updatedAt: value.updatedAt }, new Date().toISOString())
      : pr));
  };
  const applyPostedDetail = (value: PullRequestDetailDto, kind: 'discussion' | 'review') =>
    applyWrittenDetail(value, (pr, written, at) => reconcilePostedComment(pr, written, kind, at));
  const applySubmittedReview = (value: PullRequestDetailDto, event: 'COMMENT' | 'APPROVE' | 'REQUEST_CHANGES') =>
    applyWrittenDetail(value, (pr, written, at) => reconcileSubmittedReview(pr, written, event, at));

  useEffect(() => {
    const returned = returnedFromInAppBrowser(browserWasOpen.current, browserOpen);
    browserWasOpen.current = browserOpen;
    if (returned) void refreshPendingReview();
  }, [browserOpen, refreshPendingReview]);


  // Recent records reading, not clicking: the dwell timer decides, and
  // opening the diff lands immediately because that is already intent.
  const recordDiffOpened = useRecentTouch(selectedPr === null ? null : {
    type: 'PULL_REQUEST',
    repo: selectedPr.repo,
    number: selectedPr.number,
    workspaceId: scopedWorkspaceId ?? null,
  });

  const paneShown = paneOpen && (selectedPr !== null || awaitingInitialPr);
  const talkShown = talkOpen || !paneShown;
  const developerTask = review?.sourceTaskId == null ? currentReviewContext?.developerTask ?? null : { workspaceId: review.workspaceId, taskId: review.sourceTaskId };
  const reviewable = selectedPr !== null && detail?.state?.toLowerCase() === 'open';
  const reviewProps = { pr: selectedPr, detail, review, onReviewChange: updateReview, pendingComments: pendingReviewComments, onReviewSubmitted: applySubmittedReview };
  const reviewReady = reviewWaits(pendingReviewComments, review);
  const submitReview = reviewable && <SubmitReviewButton {...reviewProps} pr={selectedPr} detail={detail} />;
  // The review's conversation stands beside its pull request, whose page then opens as a tab.
  const beside = reviewWorkspace !== undefined && talkShown;
  const details = usePullDetails(agentView ? null : detailTab, selectedPr === null ? '' : `${selectedPr.repo}#${selectedPr.number}`);
  useAttentionVisit(detail === null || selectedPr === null ? null : pullRequestItem(selectedPr, 'updated', scopedWorkspaceId ?? null));
  const work = usePullWork({ developerTask, review, actions: taskActions, onOpen: target => withCodeDrafts(() => openInPlace(target, asPage)),
    ...reviewWorkspace === undefined ? {} : { reviewOpen: talkShown, onShowReview: () => setTalkOpen(true) } });
  const actions = reviewWorkspace !== undefined ? reviewWorkspace.actions : zoomLayer ? !asPage && <ZoomActions {...zoom} label="pull request details" className="work-head__action" />
    : <Button variant="ghost" size="icon-sm" type="button" title="Open larger · Esc returns" aria-label="Zoom pull request details" onClick={() => setDetailZoomed(true)}><Maximize2 aria-hidden="true" /></Button>;
  const header = selectedPr === null ? null : <PullRequestHeader key={`${selectedPr.repo.toLowerCase()}#${selectedPr.number}`} pr={selectedPr} detail={detail} workspaceId={scopedWorkspaceId}
    beside={beside} compact={scrolled || detailTab !== 'overview'} heading={detailTab === 'overview' ? heading : null}
    threads={privateThreadsChoice} refreshing={detailLoading} onRefresh={refresh} onDetailUpdate={updateSelectedDetail}
    act={<>
      {run?.tools}
      <TaskButtons tasks={work.tasks} start={work.start} />
      {(reviewReady || !authoredByViewer) && submitReview}
      {detail !== null && <MergeButton key={detail.id} pr={selectedPr} detail={detail} onRefresh={refresh} onDetailUpdate={updateSelectedDetail} mergeVerdict={review?.mergeVerdict}
        conflictFix={reviewWorkspace === undefined && workspaceId !== undefined ? { workspaceId, developerTask: currentReviewContext?.developerTask ?? null, authored: authoredByViewer } : undefined} />}
    </>}
    details={detail === null ? undefined : { shown: details.shown, onToggle: details.onToggle, status: work.tasks.find(task => task.status !== null)?.status }}
    views={<PullRequestViews tab={agentView ? null : detailTab} changes="files" codeDisabled={codeTabShown || codeTaskLoading ? undefined : 'Watch this repository to explore its code'}
      counts={{ overview: detail?.recentActivity.filter(item => ['commented', 'reviewed', 'review_thread'].includes(item.eventType)).length, changes: detail?.changedFiles }}
      onTab={next => {
        if (next === 'files' && detailTab !== 'files') recordDiffOpened();
        setDetailTab(next);
      }} end={detail !== null && <LineDelta additions={detail.additions} deletions={detail.deletions} />} />}
    choices={reviewable && authoredByViewer && !reviewReady ? [{ id: 'submit', label: 'Submit review', icon: <MessageSquareCheck aria-hidden="true" />, hint: '', run: () => setReviewSheet(true) }] : []}
    taskChoices={beside ? undefined : reviewWorkspace?.choices}
    actions={beside ? undefined : actions} />;
  const askAgent = detail === null ? undefined : codeTask !== null ? async (comment: DiffAgentComment) => {
    const current = await bridge.getAgentTask(codeTask.id, codeTask.workspaceId);
    await localReview.create(comment, { taskId: current.id, workspaceId: current.workspaceId,
      repo: detail.repo, number: detail.number, expectedTaskVersion: current.version });
  } : review?.state !== 'OPEN' || review.number === null ? undefined : async (comment: DiffAgentComment) => {
    const current = await bridge.getAgentReview(review.id);
    await localReview.create(comment, { taskId: current.task.id, workspaceId: current.workspaceId,
      repo: detail.repo, number: detail.number, expectedTaskVersion: current.task.version });
    updateReview(await bridge.getAgentReview(review.id));
  };

  const sides = <>
      {!singlePullRequest && <section className="pulls-list" inert={detailZoomed}>
        <header className="pulls-toolbar" ref={toolbar}>
          <PullFilterTabs
            tab={tab}
            searching={query !== ''}
            counts={tabCounts}
            width={toolbarWidth}
            panelId={rowsId}
            onSelect={selectTab}
          />
          {/* The only element allowed to give: everything around it is
              flex: none, so the row can never scroll sideways. */}
          <div className="pulls-toolbar__spacer" />
          <Button variant="ghost" size="icon-sm"
            className={`pulls-toolbar-button${syncing ? ' is-syncing' : ''}`}
            type="button"
            title={syncing ? 'Syncing pull requests…' : 'Sync pull requests'}
            aria-label="Sync pull requests"
            aria-busy={syncing}
            disabled={loading || syncing}
            onClick={() => { void refreshList(); }}
          >
            <span className={`sh-spinner${syncing ? ' is-spinning' : ''}`}><RefreshIcon /></span>
          </Button>
          <Button variant="ghost" size="icon-sm"
            className={`pulls-toolbar-button${paneShown ? ' is-active' : ''}`}
            type="button"
            title="Toggle pull request details"
            aria-label="Toggle pull request details"
            aria-pressed={paneShown}
            onClick={() => setPaneOpen(value => !value)}
          >
            <PaneIcon />
          </Button>
        </header>
        <PullListSearch inputRef={searchInput} compact={compact} clears={searchClears} onQuery={setQuery} />
        <div className="pulls-list__rows" id={rowsId} role="tabpanel" aria-labelledby={`${rowsId}-${tab}`}>
          {loading && <div className="hp-loading">Loading…</div>}
          {!loading && syncError && (
            <ErrorDetails className="pulls-sync-error" message={`Could not sync pull requests${repositoryScope ? ` for ${repositoryScope.repository}` : ''}. ${syncError}`} />
          )}
          {monitorError && <div className="pulls-sync-error" role="alert">{monitorError}</div>}
          {!loading && currentNumberLookup?.loading && <div className="hp-loading" role="status">Looking up #{exactNumber}…</div>}
          {!loading && currentNumberLookup?.error && (
            <ErrorDetails className="pulls-sync-error" message={`Could not load #${exactNumber} from ${scopedRepository}. ${currentNumberLookup.error}`} />
          )}
          {!loading && error && rows.length === 0 && (
            <ErrorDetails className="hp-empty" message={`Could not load pull requests${repositoryScope ? ` for ${repositoryScope.repository}` : ''}. ${error}`} />
          )}
          {!loading && !error && !syncError && !currentNumberLookup?.loading && !currentNumberLookup?.error && rows.length === 0 && (
            <div className="hp-empty">
              {query
                ? `No pull requests match “${query}”.`
                : `No ${PULL_TABS.find(item => item.key === tab)?.empty ?? 'pull requests'}`
                  + `${repositoryScope ? ` for ${repositoryScope.repository}` : ''}.`}
            </div>
          )}
          {!loading && rows.map(row => (
            <PullRowItem
              key={row.id}
              row={row}
              wide={!paneShown}
              selected={row.id === visibleSelected}
              monitoring={monitoringIds.includes(row.id)}
              onPick={() => pick(row)}
              onMonitor={() => { void toggleMonitor(row); }}
            />
          ))}
          <div ref={loadMoreMarker} aria-hidden="true" />
          <div className="hp-loading pulls-list__loading" role="status" aria-hidden={!loadingMore}>
            <span className={loadingMore ? 'is-loading' : undefined}>Loading more…</span>
          </div>
        </div>
      </section>}

      {reviewWorkspace !== undefined && <section className="agr-workspace-conversation" aria-label="Review agent conversation" hidden={!talkShown}>
        <TaskBar title={<h1 className="task-bar__title">{review === null ? 'Review' : reviewerOf(review).title}</h1>} status={review !== null && reviewerOf(review).status === 'running' ? 'running' : null}
          menu={reviewWorkspace.choices} onClose={() => { setPaneOpen(true); setTalkOpen(false); }} actions={<>
            {!paneShown && selectedPr !== null && <Button variant="outline" size="sm" type="button" title={selectedPr.title} onClick={() => setPaneOpen(true)}><GitPullRequest aria-hidden="true" />#{selectedPr.number}</Button>}
            {!paneShown && reviewWorkspace.actions}</>} />
        {detail !== null && review !== null ? <AgentReviewTab detail={detail} workspaceId={workspaceId} viewer={viewer}
          review={review} onReviewChange={updateReview} mode="conversation" localReview={localReview}
          conversationPanel={{ tabTarget: agentTabTarget, bodyTarget: agentBodyTarget, active: agentView ? detailTab : null,
            onSelect: tab => { setDetailTab(tab); setPaneOpen(true); },
            onClose: tab => { if (detailTab === tab) setDetailTab(coveredAgentTab.current); } }}
          onOpenReview={target => {
            setReviewCardFocus(previous => ({ target, token: (previous?.token ?? 0) + 1 }));
            setFocusFindingId(null);
            setDetailTab('review');
            setPaneOpen(true);
          }}
          focusFindingId={null} onNavigateToChanges={navigateToChanges} />
          : <div className="agr-workspace-status" role={reviewError === null ? 'status' : 'alert'}>
            {reviewError === null && <span className="agr-spinner" aria-hidden="true" />}
            <span>{reviewError ?? 'Loading review conversation…'}</span>
            {reviewError !== null && <Button variant="outline" size="sm" type="button" className="agt-action" onClick={retryReviewContext}>Retry</Button>}
          </div>}
      </section>}

      {reviewWorkspace !== undefined && talkShown && paneShown && <TaskPaneDivider pane={reviewPane} />}

      {zoomLayer && !zoom.full && <ZoomScrim onClose={zoom.close} />}

      {selectedPr === null && (singlePullRequest || paneShown) && (
        <section className={`pull-detail${overlay ? zoomClass : ''}${reviewWorkspace === undefined ? '' : ' agt-panel'}`}
          style={singlePullRequest
            ? reviewWorkspace === undefined ? undefined : { width: reviewPane.width }
            : { width: detailPane.width ?? DETAIL_DEFAULT }}>
          {initialPr !== undefined && <header className="work-head is-page"><div className="work-head__row">
            <div className="work-head__crumbs"><span>{initialPr.repo}</span><i aria-hidden="true">/</i><span className="work-head__here">#{initialPr.number}</span></div>
            <div className="work-head__tools">{reviewWorkspace !== undefined ? reviewWorkspace.actions : singlePullRequest && !asPage && <ZoomActions {...zoom} label="pull request details" className="work-head__action" />}</div>
          </div></header>}
          {error
            ? <ErrorDetails className="pull-detail__error" message={error} />
            : <div className="pull-detail__body"><DetailSkeleton label="Loading details…" /></div>}
        </section>
      )}

      {paneShown && selectedPr !== null && (
        <section className={`pull-detail${zoomLayer ? zoomClass : reviewWorkspace === undefined ? '' : ` agt-panel${talkShown ? '' : ' is-alone'}`}`}
          onScrollCapture={onScrollCapture}
          style={zoomLayer || !talkShown ? undefined : { width: reviewWorkspace === undefined ? detailPane.width ?? DETAIL_DEFAULT : reviewPane.width }}>
          {reviewWorkspace === undefined && <div className="pull-detail__resize" role="separator" aria-orientation="vertical"
            aria-label="Resize pull request panes" onMouseDown={event => detailPane.startResize(event, event.currentTarget.parentElement?.getBoundingClientRect().width)} title="Drag to resize" />}
          {beside && <PageTabs tabs={[{ key: 'own', label: `#${selectedPr.number}`, title: selectedPr.title, icon: <GitPullRequest aria-hidden="true" />,
              onClose: () => withCodeDrafts(() => setPaneOpen(false)) }]} active={agentView ? null : 'own'} onSelect={() => setDetailTab(coveredAgentTab.current)}
            tools={<>
              <Button variant="ghost" size="icon-sm" type="button" aria-label="Fill the window" title="Fill the window" onClick={() => setTalkOpen(false)}><Maximize2 aria-hidden="true" /></Button>
              {detail !== null && !agentView && <DetailsButton shown={details.shown} onToggle={details.onToggle} />}
              {reviewWorkspace.actions}
            </>}><span className="tb-slot" ref={setAgentTabTarget} /></PageTabs>}
          {!(beside && agentView) && header}
          {taskActions.dialog}
          {detailTab === 'files' && <ChangesTools onToolbar={setChangesToolbar} />}
          {reviewWorkspace !== undefined && <div className="agt-panel__scroll" ref={setAgentBodyTarget} hidden={!agentView} />}
          {displayedDetailError && <ErrorDetails className="pull-detail__error" message={displayedDetailError} />}
          <PullColumns details={details} hidden={agentView} aside={detail !== null && <PullDetails key={detail.id} pr={selectedPr} detail={detail} work={work} over={details.over}
            contributorsWorkspaceId={scopedWorkspaceId} workspaceId={workspaceId} onRefresh={refresh} onDetailUpdate={updateSelectedDetail} />}>
          {showBlockingDetailLoading(detailLoading, detail !== null) ? (
            <div className="pull-detail__body"><DetailSkeleton label="Loading details…" /></div>
          ) : detail === null ? (
            !displayedDetailError && <div className="pull-detail__loading">Select a pull request.</div>
          ) : (detailTab === 'review' || detailTab === 'code') && (reviewLoading || reviewError !== null) ? (
            <div className="pull-detail__body pull-detail__review">
              {reviewLoading ? <div className="hp-loading" role="status">Loading agent review…</div> : (
                <div className="agr-empty">
                  <div className="agr-error" role="alert">Could not load agent review. {reviewError}</div>
                  <Button variant="outline" size="sm" type="button" className="agr-action" onClick={retryReviewContext}>Retry</Button>
                </div>
              )}
            </div>
          ) : detailTab === 'code' && codeTaskLoading ? (
            // Waiting keeps Tears of time from opening the review and then switching to the task's worktree.
            <div className="pull-detail__body pull-detail__review">
              <div className="hp-loading" role="status">Loading working copy…</div>
            </div>
          ) : (
            <>
            {codeTabKey !== null && codeTabKey === reviewKey && (
              <div className="pull-detail__code" hidden={detailTab !== 'code'}>
                <CodeTestsTab
                  key={codeTabKey}
                  detail={detail}
                  workspaceId={workspaceId}
                  review={review}
                  task={codeTask}
                  onReviewChange={updateReview}
                  active={detailTab === 'code'}
                  ownReviewStream={reviewWorkspace === undefined}
                  onUnsavedChange={changes => { codeUnsaved.current = changes; }}
                  onAgentDraft={reviewWorkspace === undefined ? undefined : taskId => {
                    if (taskId !== review?.task.id) return false;
                    // The zoomed card covers the review conversation that now holds the draft.
                    if (detailZoomed) zoom.close();
                    return true;
                  }}
                  comments={{
                    repo: detail.repo,
                    number: detail.number,
                    workspaceId: scopedWorkspaceId, accountId,
                    canReview: canSubmitReview(selectedPr, detail),
                    threads: pullReviewThreads(selectedPr, detail, scopedWorkspaceId, refresh, updateSelectedDetail),
                    viewer,
                    pending: pendingReviewComments,
                    onPendingChange: setPendingReviewComments,
                    onDetailChange: value => applyPostedDetail(value, 'review'),
                    localReview,
                    onAskAgent: askAgent,
                    onOpenFindingInReview: openFindingInReview,
                  }} />
              </div>
            )}
            {summaryTabKey !== null && summaryTabKey === reviewKey && <div className="pull-detail__body pull-detail__review" hidden={detailTab !== 'review'}>
              {/* The brief waits for the task lookup: a task's brief is the pull request's too, and must not get a second one beside it. */}
              <PullBrief key={`${detail.repo.toLowerCase()}#${detail.number}`} workspaceId={workspaceId ?? codeTask?.workspaceId} repo={detail.repo} number={detail.number}
                title={detail.title} author={detail.author} accountId={accountId} onGuideDraft={canSubmitReview(selectedPr, detail) && detail.headSha ? setPendingReviewComments : undefined}
                taskId={codeTask?.id} headSha={detail.headSha} active={detailTab === 'review' && !codeTaskLoading}>
                {brief => {
                  const pending = { count: pendingManualComments(draft?.items ?? []).length, cards: <PendingReviewCards items={draft?.items ?? []} repository={detail.repo}
                    number={detailTab === 'review' ? detail.number : undefined} viewer={viewer} onChange={setPendingReviewComments} /> };
                  // A pull request an agent developed is reviewed by that task's own reviewer.
                  return codeTask !== null && (review === null || review.sourceTaskId === codeTask.id)
                    ? <TaskReviewColumn task={codeTask} viewer={viewer} brief={brief} pending={pending}
                      options={{ workspaceId: codeTask.workspaceId, active: detailTab === 'review', onReviewChange: updateReview,
                        focusFindingId, focusReviewCard: reviewCardFocus, onNavigateToChanges: navigateToChanges }} />
                    : <AgentReviewTab detail={detail} workspaceId={workspaceId} viewer={viewer} review={review} onReviewChange={updateReview}
                      onRepositoryWatched={retryReviewContext} brief={brief} pending={pending}
                      ownStream={reviewWorkspace === undefined && detailTab === 'review'} localReview={localReview}
                      focusFindingId={focusFindingId} focusReviewCard={reviewCardFocus}
                      onOpenWorkspace={review === null || reviewWorkspace !== undefined ? undefined
                        : () => navigate(workspaceReviewTaskRoute(review.workspaceId, review.id))}
                      onNavigateToChanges={navigateToChanges} />;
                }}
              </PullBrief>
            </div>}
            {(detailTab === 'overview' || detailTab === 'files') && <DetailBody
              localReview={localReview}
              privateThreads={privateThreads}
              tab={detailTab}
              toolbarTarget={changesToolbar}
              defaultTreeOpen={zoomLayer}
              onPrivateThreads={setPrivateThreadsChoice}
              onHeading={beside ? undefined : setHeading}
              lead={run?.lead({ pr: selectedPr, detail, review, viewer, onReviewChange: updateReview, onDetailUpdate: updateSelectedDetail, onNavigate: navigateToChanges,
                onShowCommits: (first, last) => { changes.selectCommit(first, last); setDetailTab('files'); } })}
              pr={selectedPr}
              detail={detail}
              viewer={viewer}
              review={review}
              reviewNavigation={reviewNavigation}
              onReviewChange={updateReview}
              onAskAgent={askAgent}
              onOpenInReview={openFindingInReview}
              diffs={diffs}
              diffCommits={diffCommits}
              diffRange={diffRange}
              diffLoading={diffLoading}
              reviewDraft={draft}
              pendingComments={pendingReviewComments}
              onCommitRangeChange={changes.changeCommitRange}
              onPendingCommentsChange={setPendingReviewComments}
              contributorsWorkspaceId={scopedWorkspaceId}
              workspaceId={workspaceId}
              onRefresh={refresh}
              onDetailUpdate={updateSelectedDetail}
              onDiscussionPosted={value => applyPostedDetail(value, 'discussion')}
              onReviewPosted={value => applyPostedDetail(value, 'review')}
            />}
            </>
          )}
          </PullColumns>
        </section>
      )}
  </>;

  return (
    <PendingReviewComments value={{ target: selectedPr, comments: pendingReviewComments, onChange: setPendingReviewComments }}>
    <div className={`pulls-page${overlay ? ' pulls-page--overlay' : ''}${reviewWorkspace === undefined ? '' : ' pulls-page--review-workspace'}`}
      ref={overlayRef}
      role={overlay ? 'dialog' : undefined}
      data-navigation-layer={overlay ? true : undefined}
      aria-label={overlay ? `Pull request ${initialPr?.repo} #${initialPr?.number}` : undefined}
      tabIndex={overlay ? -1 : undefined}>
      {sides}

      {toast && <Toast key={toast.id} text={toast.text} onDismiss={() => setToast(null)} />}
      {reviewSheet && reviewable && <ReviewDialog {...reviewProps} pr={selectedPr} detail={detail} onClose={() => setReviewSheet(false)} />}
      {discardDrafts !== null && (
        <ConfirmDialog
          title="Discard unsaved changes?"
          confirmLabel="Discard"
          onConfirm={() => { setDiscardDrafts(null); discardDrafts.act(); }}
          onCancel={() => setDiscardDrafts(null)}
        >
          <UnsavedChanges {...discardDrafts.changes} />
        </ConfirmDialog>
      )}
    </div>
    </PendingReviewComments>
  );
}

type ReviewSheetProps = {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  review?: AgentReviewDto | null;
  onReviewChange?: (review: AgentReviewDto) => void;
  pendingComments: InlineReviewCommentDto[];
  onReviewSubmitted: (detail: PullRequestDetailDto, event: 'COMMENT' | 'APPROVE' | 'REQUEST_CHANGES') => void;
};

/** How many comments a review would send. Promoted findings are outgoing comments too, so the count covers both. */
export function waitingComments(pendingComments: InlineReviewCommentDto[], review: AgentReviewDto | null | undefined): number {
  const savedIds = new Set(pendingComments.map(comment => comment.draftItemId));
  const saved = review?.draft;
  return pendingComments.length + pendingDraftCount(saved == null ? null : { ...saved, items: saved.items.filter(item => !savedIds.has(item.id)) });
}

/** Whether a review is ready to send: comments, or words already written for it. */
export function reviewWaits(pendingComments: InlineReviewCommentDto[], review: AgentReviewDto | null | undefined): boolean {
  return waitingComments(pendingComments, review) > 0 || !!review?.draft?.body.trim();
}

/** Opens the review sheet over the page, and says how many comments it would send. */
export function SubmitReviewButton(sheet: ReviewSheetProps) {
  const { detail } = sheet;
  const [open, setOpen] = useState(false);
  useEffect(() => { setOpen(false); }, [detail.repo, detail.number]);
  const count = waitingComments(sheet.pendingComments, sheet.review);
  return <>
    <Button size="sm" type="button" className="submit-review" onClick={() => setOpen(true)}
      aria-label={count === 0 ? 'Submit review' : `Submit review, ${count} pending review comment${count === 1 ? '' : 's'}`}>
      Submit
      {count > 0 && <span className="pull-detail__review-count" aria-hidden="true">{count}</span>}
    </Button>
    {open && <ReviewDialog {...sheet} onClose={() => setOpen(false)} />}
  </>;
}

function PullActionSheet({ number, busy, initialFocus, onClose, children, footer }: {
  number: number;
  busy: boolean;
  initialFocus: RefObject<HTMLElement | null>;
  onClose: () => void | Promise<void>;
  children: ReactNode;
  footer: ReactNode;
}) {
  const dialog = useModalDialog(initialFocus);
  return <dialog ref={dialog} className="pr-sheet-overlay" aria-modal="true" aria-labelledby="pr-review-title"
    onKeyDown={event => event.stopPropagation()}
    onCancel={event => {
      event.preventDefault();
      event.stopPropagation();
      if (!busy) void onClose();
    }}
    onMouseDown={event => {
      if (!busy && event.target === event.currentTarget) void onClose();
    }}>
    <section className="pr-review-sheet">
      <div className="pr-review-sheet__header">
        <h2 id="pr-review-title">Submit review <span>#{number}</span></h2>
        <button type="button" aria-label="Close review dialog" disabled={busy} onClick={() => { void onClose(); }}><X size={16} aria-hidden="true" /></button>
      </div>
      <div className="pr-review-sheet__content">{children}</div>
      <footer className="pr-review-sheet__footer">{footer}</footer>
    </section>
  </dialog>;
}

type DeliveryCheck = {
  draft: ReviewDraftDto;
  status: 'checking' | 'failed' | 'ambiguous' | 'missing' | 'posted' | 'restored' | 'moved';
  moveToHead?: string | null;
};

const deliveryMessages = {
  checking: 'Checking delivery on GitHub…',
  posted: 'GitHub confirmed delivery. Nothing was sent again.',
  restored: 'Missing items are pending again. Nothing was sent.',
  moved: 'Moved the pending comments to the current commit. Review them before posting.',
  missing: 'GitHub hasn’t shown these items yet. Updates can be delayed. Shifting will check again before returning them to pending.',
  failed: 'Couldn’t check GitHub. Your draft is saved. Check again or confirm delivery manually.',
  ambiguous: 'Some items may already be posted. Check again or confirm them individually.',
};

function uncertainDeliveries(draft: ReviewDraftDto | null) {
  const attempts = draft?.items.flatMap(item => item.publication?.state === 'UNCERTAIN' ? [`${item.id}:${item.publication.at}`] : []) ?? [];
  if (draft?.reviewPublication?.state === 'UNCERTAIN') attempts.push(`review:${draft.reviewPublication.at}`);
  return attempts;
}

function deliveryResult(before: ReviewDraftDto, after: ReviewDraftDto, canRestore: boolean): DeliveryCheck['status'] {
  if (uncertainDeliveries(after).length > 0) return canRestore ? 'missing' : 'ambiguous';
  // A second check can discover a delayed post even when the user asked to restore everything.
  const sent = new Map(before.items.filter(item => item.publication?.state === 'UNCERTAIN').map(item => [item.id, item.commitId]));
  const pending = after.items.filter(item => sent.has(item.id) && item.publication === null);
  if (pending.some(item => item.commitId !== sent.get(item.id))) return 'moved';
  const retained = before.reviewPublication !== null && (after.body !== '' || after.event !== 'COMMENT');
  return pending.length > 0 || retained ? 'restored' : 'posted';
}

export function ReviewDialog({
  pr,
  detail,
  review = null,
  onReviewChange = () => undefined,
  onReviewSubmitted,
  onClose,
}: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  /** Findings the user added to their review wait in its draft and go out with this review. */
  review?: AgentReviewDto | null;
  onReviewChange?: (review: AgentReviewDto) => void;
  onReviewSubmitted: (
    detail: PullRequestDetailDto,
    event: 'COMMENT' | 'APPROVE' | 'REQUEST_CHANGES',
  ) => void;
  onClose: () => void;
}) {
  const bridge = usePullRequestBridge();
  const run = useContext(PullRunContext);
  // The saved draft includes manual comments staged from any PR surface.
  const { draft: loadedDraft, error: draftError, refresh: refreshDraft } = useReviewDraft(detail);
  const draft = latestReviewDraft(review?.draft ?? null, loadedDraft);
  // A background refresh must not turn this verdict into approval of a later push.
  const reviewedHead = useRef(detail.headSha).current;
  const [body, setBody] = useState(draft?.body ?? '');
  const bodyRef = useRef<HTMLTextAreaElement>(null);
  const commentRef = useRef<HTMLTextAreaElement>(null);
  const [bodyPreview, setBodyPreview] = useState(false);
  const [commentPreview, setCommentPreview] = useState(false);
  const savedDraft = useRef(draft);
  const edited = useRef(false);
  const command = usePrCommentCommand({ repository: detail.repo, number: detail.number, value: body,
    onChange: text => { edited.current = true; setBody(text); }, textareaRef: bodyRef });
  const inFlight = useRef(false);
  const authored = pr.origin === 'AUTHORED';
  const { capabilities, server, accountId } = useHostingPresentation();
  const requestChanges = capabilities?.requestChanges !== false;
  const github = server?.provider === 'GITHUB' || (server === undefined && accountId === undefined);
  const [selectedEvent, setEvent] = useState<ReviewEvent>(authored ? 'COMMENT' : draft?.event ?? 'COMMENT');
  const event = authored || (!requestChanges && selectedEvent === 'REQUEST_CHANGES') ? 'COMMENT' : selectedEvent;
  const [submitting, setSubmitting] = useState(false);
  const [saving, setSaving] = useState(false);
  const [unsavedClose, setUnsavedClose] = useState(false);
  const [commentEdit, setCommentEdit] = useState<{ key: string; body: string; version: number } | null>(null);
  const busy = submitting || saving || command.loading;
  const [actionError, setError] = useState<string | null>(null);
  const error = actionError ?? draftError;
  const draftComments = draft?.items.filter(item => !item.published && (item.included || item.publication !== null)) ?? [];
  // Review text stays as sent until delivery is settled.
  const reviewSend = draft?.reviewPublication?.state ?? null;
  const sending = reviewSend === 'RESERVED' || draft?.items.some(item => item.publication?.state === 'RESERVED');
  const uncertain = uncertainDeliveries(draft);
  const unconfirmed = sending || uncertain.length > 0;
  const [delivery, setDelivery] = useState<DeliveryCheck | null>(null);
  // Settling one comment by hand should not check the rest again. A later send of the same item should.
  const checked = new Set(uncertainDeliveries(delivery?.draft ?? null));
  const status = delivery && delivery.draft.id === draft?.id && (uncertain.length > 0
    ? uncertain.every(key => checked.has(key)) : delivery.draft.version === draft.version) ? delivery.status : null;
  const checkable = github && !sending && uncertain.length > 0;
  const manual = !github || status === 'ambiguous' || status === 'failed';
  const moveToHead = status === 'missing' ? delivery?.moveToHead : null;
  const stale = moveToHead != null && (moveToHead !== reviewedHead || moveToHead !== detail.headSha);
  const deliveryMessage = sending ? 'Sending your review…'
    : !github ? 'Check the pull request before confirming each item.'
    : stale ? 'Refresh this pull request and reopen Submit review to check the latest commit.'
    : moveToHead ? 'The original commit is no longer in this pull request. The selected lines still match. Shifting will check GitHub again before moving these comments. Review them before posting.'
    : deliveryMessages[status ?? 'checking'];
  const earlierCommentsNeedText = event === 'REQUEST_CHANGES' && draftComments.length > 0
    && !draftComments.some(comment => comment.replyToCommentId != null || comment.commitId === reviewedHead);
  const bodyRequired = earlierCommentsNeedText || (event !== 'APPROVE' && draftComments.length === 0);
  const failed = useCallback((value: unknown) => setError(errorMessage(value)), []);

  // Draft writes notify every view. Publication can also resolve the originating findings.
  const reloadReview = useCallback(() => {
    if (review !== null) void bridge.getAgentReview(review.id).then(onReviewChange, () => {});
  }, [review, bridge, onReviewChange]);

  const showDraft = useCallback((updated: ReviewDraftDto) => {
    if (updated.body === savedDraft.current?.body && updated.event === savedDraft.current?.event) savedDraft.current = updated;
    if (review !== null) onReviewChange({ ...review, draft: updated });
  }, [review, onReviewChange]);

  useEffect(() => {
    const incoming = draft;
    const saved = savedDraft.current;
    if (incoming && saved === null && !edited.current) {
      savedDraft.current = incoming;
      setBody(incoming.body);
      setEvent(authored ? 'COMMENT' : incoming.event);
    }
    // Text typed before an empty draft arrived overwrites nothing, so it stays.
    else if (incoming && saved === null && incoming.body === '' && incoming.reviewPublication === null) savedDraft.current = incoming;
    // Item edits can advance the version; another editor's review prose must still conflict.
    if (incoming && saved && incoming.version >= saved.version && incoming.body === saved.body && incoming.event === saved.event) savedDraft.current = incoming;
  }, [draft, authored]);

  const close = useCallback(async () => {
    if (inFlight.current) return;
    if (commentEdit !== null) {
      setError('Save or cancel the comment edit before closing the review.');
      return;
    }
    const saved = savedDraft.current;
    if (saved === null && edited.current) {
      setError(draft === null
        ? 'The saved review draft is unavailable. Keep this text open until it loads, or close without saving.'
        : 'A different saved review draft arrived while you were typing. Copy your text, then close without saving and reopen the review to edit the saved draft.');
      setUnsavedClose(true);
      if (draft === null) void refreshDraft();
      return;
    }
    // Locked text cannot have changed, though it may differ from the stored copy by trimmed whitespace.
    if (saved === null || reviewSend !== null || (body === saved.body && event === saved.event)) {
      onClose();
      return;
    }
    inFlight.current = true;
    setSaving(true);
    setUnsavedClose(false);
    setError(null);
    try {
      savedDraft.current = await bridge.saveReviewDraft(detail.repo, detail.number, saved.version, body, event);
      reloadReview();
      onClose();
    }
    catch (value) {
      failed(value);
      setUnsavedClose(true);
      reloadReview();
    }
    finally {
      inFlight.current = false;
      setSaving(false);
    }
  }, [commentEdit, reviewSend, body, event, draft, refreshDraft, reloadReview, onClose, bridge, detail.repo, detail.number, failed]);

  const writeDraft = useCallback(async (write: (loaded: ReviewDraftDto) => Promise<void>) => {
    if (draft === null || inFlight.current) return;
    inFlight.current = true;
    setSaving(true);
    setError(null);
    try {
      await write(draft);
    }
    catch (value) {
      failed(value);
      reloadReview();
    }
    finally {
      inFlight.current = false;
      setSaving(false);
    }
  }, [draft, failed, reloadReview]);

  const removeComment = (itemId: string) => writeDraft(async loaded => {
    showDraft(await bridge.removeReviewDraftComment(detail.repo, detail.number, savedDraft.current?.version ?? loaded.version, itemId));
    reloadReview();
  });

  const confirmDelivery = (itemId: string, posted: boolean) => writeDraft(async loaded => {
    const version = savedDraft.current?.version ?? loaded.version;
    const updated = posted
      ? await bridge.confirmReviewDraftCommentPosted(detail.repo, detail.number, version, itemId)
      : await bridge.confirmReviewDraftCommentNotPosted(detail.repo, detail.number, version, itemId);
    showDraft(updated);
    if (posted && review !== null) reloadReview();
  });

  const showDelivery = useCallback((loaded: ReviewDraftDto, updated: ReviewDraftDto) => {
    if (loaded.reviewPublication !== null && updated.reviewPublication === null) {
      // Clear only the sent text and verdict. An editor can have unsaved changes when a draft arrives.
      savedDraft.current = updated;
      if (!edited.current || body.trim() === loaded.body) setBody(updated.body);
      if (!edited.current || event === loaded.event) setEvent(authored ? 'COMMENT' : updated.event);
    }
    showDraft(updated);
  }, [authored, body, event, showDraft]);

  const confirmReview = (posted: boolean) => writeDraft(async loaded => {
    const updated = await bridge.confirmReviewDraftReview(detail.repo, detail.number, savedDraft.current?.version ?? loaded.version, posted);
    showDelivery(loaded, updated);
    if (posted) reloadReview();
  });

  const checkDelivery = useCallback((restoreMissing: boolean, destination?: string) => writeDraft(async loaded => {
    setDelivery({ draft: loaded, status: 'checking' });
    try {
      const target: [string?] = destination === undefined ? [] : [destination];
      const { draft: updated, canRestore, moveToHead } = await bridge.checkReviewDraftDelivery(detail.repo, detail.number, loaded.version, loaded.id, restoreMissing, ...target);
      setDelivery({ draft: updated, status: deliveryResult(loaded, updated, canRestore), moveToHead });
      if (updated.version !== loaded.version) {
        showDelivery(loaded, updated);
        reloadReview();
      }
    }
    catch {
      setDelivery({ draft: loaded, status: 'failed' });
    }
  }), [bridge, detail.repo, detail.number, reloadReview, showDelivery, writeDraft]);

  useEffect(() => {
    if (checkable && status === null && !busy && commentEdit === null) void checkDelivery(false);
  }, [checkable, status, busy, commentEdit, checkDelivery]);

  const outgoing = draftComments.map(item => ({ key: item.id, comment: { ...item, commitId: draftCommentCommit(item, review?.findings ?? []) },
    remove: () => { void removeComment(item.id); },
    save: async (text: string, version: number) => {
      const updated = await bridge.editReviewDraftComment(detail.repo, detail.number, version, item.id, text, item.included);
      showDraft(updated);
    },
  }));
  const cancelCommentEdit = () => { setCommentEdit(null); setError(null); };
  const saveComment = async (save: (text: string, version: number) => void | Promise<void>) => {
    if (commentEdit === null || !commentEdit.body.trim()) return;
    await writeDraft(async () => {
      await save(commentEdit.body.trim(), commentEdit.version);
      setCommentEdit(null);
    });
  };
  const hasOutgoing = outgoing.length > 0;
  const viewer = useViewer(hasOutgoing);
  const needsSnapshot = outgoing.some(({ comment }) => comment.replyToCommentId == null && comment.commitId !== null && !comment.codeLines?.length
    && (comment.side === 'RIGHT' || comment.source === 'AGENT_FINDING'));
  const snapshot = useReviewCommentDiff(detail.repo, needsSnapshot ? detail.number : undefined, detail.headSha ?? '');

  const submit = async () => {
    if (inFlight.current || command.loading || unconfirmed || commentEdit !== null || detail.state?.toLowerCase() !== 'open' || (bodyRequired && !body.trim())) return;
    inFlight.current = true;
    setSubmitting(true);
    setError(null);
    try {
      // Everything leaves through the draft, which reserves each comment and the review text, so
      // Post comment now or a retry after an unknown outcome cannot send them again. Written
      // comments retain their commits in the same draft; the backend sends one batch per commit.
      if (!reviewedHead) throw new Error('Refresh the pull request before submitting a review.');
      const saved = savedDraft.current;
      if (saved === null) throw new Error('The review draft loaded after you started editing. Close and reopen to review its latest text.');
      savedDraft.current = await bridge.saveReviewDraft(detail.repo, detail.number, saved.version, body, event);
      await bridge.submitReviewDraft(detail.repo, detail.number, savedDraft.current.version, body.trim(), event, reviewedHead);
      recordAttentionAction(pullRequestAttentionKey(detail), event === 'COMMENT' ? 'comment' : 'review',
        event === 'COMMENT' ? Math.max(1, draftComments.length + Number(body.trim().length > 0)) : 1);
      reloadReview();
      // The draft answers with itself alone; the stored detail already carries the new review.
      void bridge.fetchPullRequestDetailByRef(detail.repo, detail.number)
        .then(reviewed => onReviewSubmitted(reviewed, event), () => {});
      onClose();
      run?.onSubmitted(event);
    }
    catch (value) {
      failed(value);
      setSubmitting(false);
      reloadReview();
    }
    finally {
      inFlight.current = false;
    }
  };

  // A restored verdict must stay visible even when a long list of pending threads fills the sheet.
  const verdict = event === 'APPROVE' ? 'Approve' : event === 'REQUEST_CHANGES' ? 'Request changes' : 'Post review';
  const submitLabel = run?.then === undefined ? verdict : `${verdict} and ${run.then}`;
  return (
    <PullActionSheet number={detail.number} busy={busy} initialFocus={bodyRef} onClose={close} footer={<>
        {(unconfirmed || status === 'restored' || status === 'moved' || status === 'posted') && <div className="pr-review-sheet__delivery">
          <span role="status">{deliveryMessage}</span>
          {checkable && status !== 'checking' && status !== null && <>
            <button type="button" disabled={busy || commentEdit !== null} onClick={() => { void checkDelivery(false); }}>Check again</button>
            {status === 'missing' && !stale && <button type="button" disabled={busy || commentEdit !== null}
              onClick={() => { void checkDelivery(true, moveToHead ?? undefined); }}>{moveToHead ? 'Move to current commit' : 'Return all to pending'}</button>}
          </>}
          {manual && !sending && detail.htmlUrl && <a href={detail.htmlUrl}>View pull request</a>}
        </div>}
        {hasOutgoing && !unconfirmed && <span className="pr-review-sheet__count" role="status">
          {outgoing.length} pending {outgoing.length === 1 ? 'comment' : 'comments'}
        </span>}
        {unsavedClose && <button className="pr-review-sheet__discard" type="button" disabled={busy} onClick={() => { reloadReview(); onClose(); }}>Close without saving</button>}
        <button type="button" disabled={busy} onClick={() => { void close(); }}>Close</button>
        <button className="is-primary" type="button"
          disabled={busy || unconfirmed || commentEdit !== null || (bodyRequired && !body.trim())}
          title={commentEdit !== null ? 'Save or cancel the comment edit before submitting.' : undefined}
          onClick={() => { void submit(); }}>
          {submitting ? 'Submitting…' : submitLabel}
        </button>
    </>}>
        <MarkdownComposer value={body} repository={detail.repo} preview={bodyPreview} textareaRef={bodyRef} busy={submitting || saving || reviewSend !== null}
          onChange={text => { edited.current = true; setBody(text); }} onPreviewChange={next => {
            setBodyPreview(next);
            if (next) command.dismiss();
          }}
          field={<>
            <textarea
              ref={bodyRef}
              className="agt-compose__input"
              rows={1}
              hidden={bodyPreview}
              disabled={submitting || saving || reviewSend !== null}
              value={body}
              placeholder="Leave a comment on this pull request…"
              aria-label="Review comment"
              {...command.inputProps}
              onBlur={command.dismiss}
              onKeyDown={command.keyDown}
              onChange={command.change} />
            {command.suggestion}
          </>}
          betterWords={<BetterWordsButton text={body} textareaRef={bodyRef} repository={detail.repo} workspaceId={review?.workspaceId}
            disabled={busy || reviewSend !== null || bodyPreview} onError={value => setError(value === null ? null : errorMessage(value))} />} />
        {earlierCommentsNeedText && !body.trim() && <p>Add review text to request changes when your comments are on earlier commits.</p>}
        {reviewSend !== null && <div className="pr-review-sheet__review-delivery">
          <span className="pull-diff-pending__badge">{reviewSend === 'UNCERTAIN' ? 'Delivery unconfirmed' : 'Sending…'}</span>
          {manual && reviewSend === 'UNCERTAIN' && <>
            <button className="pr-review-sheet__edit" type="button" disabled={busy || commentEdit !== null}
              title="I found this review on the remote. Mark it posted so it is never sent again."
              onClick={() => { void confirmReview(true); }}>Confirmed posted</button>
            <button className="pr-review-sheet__edit" type="button" disabled={busy || commentEdit !== null}
              title="I checked the remote and this review is not there. Unlock it without sending it."
              onClick={() => { void confirmReview(false); }}>Confirmed not posted</button>
          </>}
        </div>}
        <div className="pr-review-sheet__verdict" role="radiogroup" aria-label="Review decision">
          <ReviewChoice
            disabled={busy || reviewSend !== null}
            checked={event === 'COMMENT'}
            title="Comment"
            description="Submit general feedback without explicit approval."
            onChange={() => { edited.current = true; setEvent('COMMENT'); }} />
          {!authored && <ReviewChoice
            disabled={busy || reviewSend !== null}
            checked={event === 'APPROVE'}
            title="Approve"
            description="Submit feedback and approve merging these changes."
            onChange={() => { edited.current = true; setEvent('APPROVE'); }} />}
          {!authored && requestChanges && <ReviewChoice
            disabled={busy || reviewSend !== null}
            checked={event === 'REQUEST_CHANGES'}
            title="Request changes"
            description="Submit feedback that must be addressed before merging."
            onChange={() => { edited.current = true; setEvent('REQUEST_CHANGES'); }} />}
        </div>
        {hasOutgoing && (
          <div className="pr-review-sheet__pending">
            {outgoing.map(({ key, comment, remove, save }) => {
              const findingPatch = comment.source === 'AGENT_FINDING' && comment.side === 'LEFT' && comment.commitId !== null
                && comment.commitId === snapshot?.headSha ? snapshot.files.find(file => file.filename === comment.path)?.patch : null;
              const lines = findingPatch ? commentedCodeLines(findingPatch, comment.side, comment.startLine, comment.line)
                : reviewCommentDiffLines(snapshot, comment);
              const publication = 'publication' in comment ? comment.publication : null;
              const locked = publication !== null;
              return <ReviewThreadCard key={key} resolved={false} controls={null}
                title={comment.source === 'MANUAL' && comment.replyToCommentId == null
                  ? <ReviewThreadCodeTitle path={comment.path} line={comment.line} startLine={comment.startLine} />
                  : <span className="lrc__title"><code title={comment.path}>{comment.path}</code>
                  {comment.replyToCommentId != null && <span> · Reply to thread</span>}
                  {comment.replyToCommentId == null && comment.commitId !== null && <span> · commit {shortSha(comment.commitId)}</span>}</span>}
                badges={comment.source === 'MANUAL' && comment.replyToCommentId == null && comment.commitId !== null
                  && <span className="lrc__badge" title={comment.commitId}>commit {shortSha(comment.commitId)}</span>}
                code={lines.length > 0 && <CodeExcerpt path={comment.path} lines={lines} />}>
                <ReviewThreadMessage timestamp={null}
                  author={<>{viewer && <UserAvatar login={viewer.login} avatarUrl={viewer.avatarUrl} size={22} showLogin />}
                    <span className="pull-diff-pending__badge">{publication?.state === 'UNCERTAIN' ? 'Delivery unconfirmed'
                      : publication?.state === 'RESERVED' ? 'Sending…' : 'Pending'}</span></>}
                  menu={<>
                    {manual && publication?.state === 'UNCERTAIN' && <>
                      <button className="pr-review-sheet__edit" type="button" disabled={busy || commentEdit !== null}
                        title="I found this comment on the remote. Mark it posted so it is never sent again."
                        onClick={() => { void confirmDelivery(key, true); }}>Confirmed posted</button>
                      <button className="pr-review-sheet__edit" type="button" disabled={busy || commentEdit !== null}
                        title="I checked the remote and this comment is not there. Return it to pending without sending it."
                        onClick={() => { void confirmDelivery(key, false); }}>Confirmed not posted</button>
                    </>}
                    <button className="pr-review-sheet__edit" type="button" disabled={busy || locked || commentEdit !== null}
                      onClick={() => { setError(null); setCommentPreview(false); setCommentEdit({ key, body: comment.body, version: draft?.version ?? 0 }); }}>Edit</button>
                    <button className="pr-review-sheet__remove" type="button" disabled={busy || locked || commentEdit !== null} onClick={remove}>Remove</button>
                  </>}>
                  {commentEdit?.key === key ? <MarkdownEditor
                    textareaRef={commentRef} preview={commentPreview} onPreviewChange={setCommentPreview}
                    value={commentEdit.body} onChange={text => setCommentEdit({ ...commentEdit, body: text })}
                    ariaLabel="Edit pending review comment" repository={detail.repo} busy={busy} autoFocus
                    onSubmit={() => { void saveComment(save); }} onCancel={cancelCommentEdit}
                    betterWords={<BetterWordsButton text={commentEdit.body} textareaRef={commentRef} repository={detail.repo} workspaceId={review?.workspaceId}
                      disabled={busy || commentPreview} onError={value => setError(value === null ? null : errorMessage(value))} />}>
                    <Button variant="ghost" type="button" disabled={busy} onClick={cancelCommentEdit}>Cancel</Button>
                    <Button type="button" disabled={busy || !commentEdit.body.trim()} onClick={() => { void saveComment(save); }}>{saving ? 'Saving…' : 'Save'}</Button>
                  </MarkdownEditor> : <MarkdownBody body={comment.body} repository={detail.repo} />}
                </ReviewThreadMessage>
              </ReviewThreadCard>;
            })}
          </div>
        )}
        {error && <div className="pr-review-sheet__error" role="alert">{error}</div>}
    </PullActionSheet>
  );
}

function ReviewChoice({ checked, title, description, disabled = false, onChange }: {
  checked: boolean;
  title: string;
  description: string;
  disabled?: boolean;
  onChange: () => void;
}) {
  return (
    <label className="pr-review-choice">
      <input type="radio" name="review-event" checked={checked} disabled={disabled} onChange={onChange} />
      <span><strong>{title}</strong><small>{description}</small></span>
    </label>
  );
}

function DetailBody({
  tab, localReview, privateThreads, onPrivateThreads, onHeading, lead, toolbarTarget, defaultTreeOpen,
  pr,
  detail,
  viewer,
  review,
  reviewNavigation,
  onReviewChange,
  onAskAgent,
  onOpenInReview,
  diffs,
  diffCommits,
  diffRange,
  diffLoading,
  reviewDraft,
  pendingComments,
  onCommitRangeChange,
  onPendingCommentsChange,
  contributorsWorkspaceId,
  workspaceId,
  onRefresh,
  onDetailUpdate,
  onDiscussionPosted,
  onReviewPosted,
}: {
  tab: 'overview' | 'files';
  toolbarTarget?: HTMLElement | null;
  defaultTreeOpen?: boolean;
  localReview?: LocalReviewThreads;
  /** The private threads of the conversation's host; absent when the pull request has none. */
  privateThreads?: PrivateThreadSource;
  onPrivateThreads?: (choice: PrivateThreadsChoice | null) => void;
  onHeading?: ComponentProps<typeof PullOverview>['onHeading'];
  lead?: ReactNode;
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  viewer: PullRequestViewer | null;
  review: AgentReviewDto | null;
  reviewNavigation: ReviewNavigationTarget | null;
  onReviewChange: (review: AgentReviewDto) => void;
  onAskAgent?: (comment: DiffAgentComment) => Promise<void>;
  onOpenInReview: (findingId: string) => void;
  diffs: DiffFileDto[] | null;
  diffCommits: DiffCommitDto[];
  diffRange: CommitRange;
  diffLoading: boolean;
  reviewDraft: ReviewDraftDto | null;
  pendingComments: InlineReviewCommentDto[];
  onCommitRangeChange: (range: CommitRange) => void;
  onPendingCommentsChange: PendingReviewCommentChange;
  contributorsWorkspaceId?: string;
  /** The workspace watching this pull request's repository, wherever the page opens. */
  workspaceId?: string;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
  onDiscussionPosted: (detail: PullRequestDetailDto) => void;
  onReviewPosted: (detail: PullRequestDetailDto) => void;
}) {
  if (tab === 'files') {
    if (diffs === null) return <div className="pull-detail__body">
      <div className="hp-loading">Loading files…</div>
      <PendingReviewCards items={reviewDraft?.items ?? []} repository={detail.repo} viewer={viewer} onChange={onPendingCommentsChange} />
    </div>;
    return <div className="pull-detail__body pull-detail__changes"><PullChanges
      toolbarTarget={toolbarTarget} defaultTreeOpen={defaultTreeOpen}
      localReview={localReview}
      onAskAgent={onAskAgent}
      onAskAgentDisabled={review?.task.mutationClaim === 'LOCAL_RUN' ? 'A run is using this working copy' : null}
      repo={detail.repo} number={detail.number} workspaceId={contributorsWorkspaceId}
      canReview={canSubmitReview(pr, detail)}
      reviewThreads={pullReviewThreads(pr, detail, contributorsWorkspaceId, onRefresh, onDetailUpdate)}
      files={diffs}
      commits={diffCommits}
      commitRange={diffRange}
      loading={diffLoading}
      reviewDraft={reviewDraft}
      pendingComments={pendingComments}
      agentReview={review === null ? undefined : {
        review,
        viewer,
        navigation: reviewNavigation,
        onReviewChange,
        onOpenInReview,
      }}
      onCommitRangeChange={onCommitRangeChange}
      onPendingCommentsChange={onPendingCommentsChange}
      onDetailChange={onReviewPosted}
    /></div>;
  }
  return <div className="pull-detail__body"><PullConversation
    source={privateThreads}
    onPrivateThreads={onPrivateThreads}
    onHeading={onHeading}
    lead={lead}
    localReview={localReview}
    key={pr.id}
    pr={pr}
    detail={detail}
    contributorsWorkspaceId={contributorsWorkspaceId}
    workspaceId={workspaceId}
    onRefresh={onRefresh}
    onDetailUpdate={onDetailUpdate}
    onDetailChange={onDiscussionPosted}
  /></div>;
}

/** The conversation and its private threads, whose view state the key resets for each pull request. */
function PullConversation({ source, ...overview }: { source?: PrivateThreadSource } & Omit<ComponentProps<typeof PullOverview>, 'privateThreads'>) {
  const privateThreads = usePrivateThreads(source, String(overview.pr.id));
  return <PullOverview {...overview} privateThreads={privateThreads} />;
}

export function RefreshIcon() {
  return <RefreshCw size={16} aria-hidden="true" />;
}

export function PaneIcon() {
  return <PanelRight size={16} aria-hidden="true" />;
}

export function CommentIcon() {
  return <MessageCircle size={14} aria-hidden="true" />;
}
