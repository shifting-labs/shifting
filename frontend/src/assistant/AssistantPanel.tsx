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
import { Fragment, createContext, useCallback, useContext, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import {
  AlarmClock, ArrowUp, ArrowUpRight, Ban, CalendarCheck, CalendarClock, CalendarPlus, CheckCheck, CircleCheck, CircleDot, Clock, Flag, GitBranch, GitCompareArrows, GitMerge, GitPullRequest,
  GitPullRequestArrow, GitPullRequestClosed, GitPullRequestDraft, Globe, History, ArrowLeft, LoaderCircle, Maximize2, Minimize2, PanelRightClose, Sparkles,
  EyeOff, ListEnd, ListPlus, ListTodo, Mail, MessageSquare, MessageSquarePlus, MessageSquareReply, Pencil, Play, RefreshCw, RotateCw, ScrollText, Send, ShieldCheck,
  SquareLibrary, SquarePen, SquarePlus, SlidersHorizontal, Tag, TrendingUp, TriangleAlert, Undo2, UserPlus, Wrench, X, type LucideIcon,
} from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import Composer from '../Composer';
import { errorMessage } from '../errorMessage';
import { renderMarkdown } from '../agents/markdown';
import { runningTaskRoute } from '../agents/RunningTasks';
import { usePickedDraft } from '../agents/usePickedDraft';
import PickedText from '../agents/PickedText';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { IconButton, SourceIcon } from '../cards/Card';
import { MyWorkBoard } from '../home/MyWork';
import { ASSISTANT } from '../home/askInCard';
import { NEW_ASK, conversationAsk, returnWords, shownTarget, useAskTarget, useShownPlace } from '../home/askTarget';
import { FinishedList, showDecide } from '../home/UpFront';
import { DayRecap, WeekRecap } from '../home/Recaps';
import TodayList, { PickCard, keptIn, openTarget } from '../home/TodayList';
import { reloadHandled, type AttentionSource } from '../home/attention';
import { areaFolder, clockTime, reviewsWaiting } from '../home/today';
import type { TodayAgenda } from '../home/useTodayAgenda';
import { useMyWork, useShownWork } from '../home/useMyWork';
import type { WorkItem, WorkLane } from '../home/work';
import { requestPullComment } from '../pulls/PullOverview';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import { settingsRoute, type SettingsSection } from '../settings/routes';
import type { AgendaItemDto, AgendaTargetDto, AssistantItemDto, AssistantReceiptDto, AssistantRowDto, AssistantSummaryDto, MedalKind, ReportSpan } from '../types';
import AssistantList from './AssistantList';
import { ApprovalCard, NoticeCard, RunningCard, RunningFold, StopButton } from './Cards';
import DraftCard from './DraftCard';
import { GrowthBlock, HomeGrowth, MilestoneList } from './Growth';
import { LatelyBlock } from './Lately';
import PreferenceOfferCard from './PreferenceOfferCard';
import RuleOfferCard from './RuleOfferCard';
import SlackSendCard from './SlackSendCard';
import CalendarOfferCard from './CalendarOfferCard';
import { openSummary } from '../calendar/report';
import { AboutChip, withAbout, type About } from '../ContextChip';
import StandardsOfferCard from './StandardsOfferCard';
import { DurableReportCard, ResultCard, ResultGroups, type CardHost } from './ResultCards';
import { inDecision, laneOf, type ResultDigest } from './results';
import {
  CONVERSATIONS_EVENT, SUGGESTION, answeredOffers, arrivedOpen, createdDrafts, decisionOrder, endedTurns, inAnswerOrder, linkRefs, pageRoute, reportActivity, refFromHref, refLabel,
  newShortcut, takesSuggestion, type AssistantRequest, localDay, type AssistantView, type Pill, type WaitingCard,
} from './model';
import AssistantPills, { useWaiting } from './Pills';
import { DockRunningCard, DockTabs, MyWorkList } from './DockViews';
import { PANEL_TABS, pickPanelTab, usePanelTab, type PanelTab } from './panelTabs';
import { approvePull, closePull, mergePull, type PullAction } from './pullActions';
import { useAssistant } from './useAssistant';
import { useLately } from './useLately';
import { useGrowth } from './useGrowth';
import { useRecap } from './useRecap';
import '../css/assistant.css';

/** How long the Assistant stays closed before it opens on a new conversation. */
const BREAK_MS = 15 * 60_000;

/** The dock's width on Home, which the user drags between these bounds; Home narrows to make room. */
const DOCK_WIDTH_KEY = 'shifting.assistant.dock-width';
const DOCK_MIN = 340;
const DOCK_MAX = 760;
const DOCK_DEFAULT = 400;
/** What the dock leaves of Home beside it, so the cards keep their width. */
const HOME_ROOM = 500;
/** With less room than this beside Home, the dock opens over the page's edge instead. */
const DOCK_BESIDE = 340;

const dockWidth = (width: number): number => Math.max(DOCK_MIN, Math.min(DOCK_MAX, Math.round(width / 10) * 10));

function storedDockWidth(): number {
  try {
    const stored = Number(window.localStorage.getItem(DOCK_WIDTH_KEY));
    return Number.isFinite(stored) && stored > 0 ? dockWidth(stored) : DOCK_DEFAULT;
  }
  catch { return DOCK_DEFAULT; }
}

function saveDockWidth(width: number) {
  try { window.localStorage.setItem(DOCK_WIDTH_KEY, String(width)); }
  catch { /* The width still holds for this visit. */ }
}

function setHash(hash: string) {
  window.location.hash = hash;
}

/**
 * The Assistant over every page, opened with ⌘J, ⌥Space from any app, or from Home: the composer and its pills on top, then one view under
 * them, the conversation until a pill opens another. Each topic gets its own conversation: New starts one, after a break the Assistant
 * opens on a new one, and the history or the line to continue goes back to an earlier one. It floats, and nothing paints over a native
 * view, so the app leaves a web page before it opens and the editor hides under any dialog.
 */
/** Whether a view is one of the dock's tabs. */
const isPanelTab = (view: AssistantView): view is PanelTab => (PANEL_TABS as readonly string[]).includes(view);

export default function AssistantPanel({ open, covered = false, docked = false, raised = false, beneath = false, chatEnabled = true, notices, request, onRequestDone, onScreen,
  onClose, onPage = setHash, onOpenDetail, onOpened }: {
  open: boolean;
  /** On Home it is the right column, showing only its tabs and no decisions, without its own composer: Home's composer answers into it. */
  docked?: boolean;
  /** The dock asked for over an item opened on Home, drawn above the items. */
  raised?: boolean;
  /** The dock under an item opened on Home, which takes no input there. */
  beneath?: boolean;
  /** A detail opened from here keeps this view mounted until the user returns. */
  covered?: boolean;
  chatEnabled?: boolean;
  notices: AppNotice[];
  /** Where to open, such as a pill from Home or an alert's card; a new object each time. */
  request: AssistantRequest | null;
  /** The request was taken; its holder lets it go, so a remount never acts on it again. */
  onRequestDone?: () => void;
  /** The ref of what the user is looking at, sent with a message unless they remove it. */
  onScreen: string | null;
  onClose: () => void;
  /** Opens a page's route with nothing left over it. */
  onPage?: (hash: string) => void;
  /** The window can cover this panel with a detail it opened. */
  onOpenDetail?: (target: AgendaTargetDto) => void;
  /** After opening a page or detail, where the user goes on. */
  onOpened?: () => void;
}) {
  const [conversation, setConversation] = useState<string>(() => crypto.randomUUID());
  const [history, setHistory] = useState(false);
  // The dock shows the panel's tab; the floating box opens on its conversation.
  const tab = usePanelTab();
  const home: AssistantView = docked ? tab : 'conversation';
  const [view, setView] = useState<AssistantView>(home);
  useEffect(() => { if (docked) setView(tab); }, [docked, tab]);
  const [width, setWidth] = useState(storedDockWidth);
  const [lane, setLane] = useState<WorkLane | null>(null);
  const [medal, setMedal] = useState<MedalKind | null>(null);
  const [card, setCard] = useState<string | null>(null);
  const [outgoing, setOutgoing] = useState<{ text: string; inCard: boolean } | null>(null);
  // On Home the conversation shows in a window over the page, apart from the dock, which keeps its views.
  const [zoomed, setZoomed] = useState(false);
  const [full, setFull] = useState(false);
  // Home can also show it in place of its cards, without the window; this still draws it, so its replies keep all they can do.
  const place = useShownPlace('conversation');
  // Home shows it in place of its cards, and the Calendar in its right column, while the floating box is closed.
  const carded = place !== null && !zoomed && (docked || !open);
  const { view: chat, conversations, error, sending, busy, send, stop, retry, refresh } = useAssistant(open || zoomed || carded, conversation);
  const [draft, setDraft] = useState('');
  const [about, setAbout] = useState<About | null>(null);
  const [hiddenScreen, setHiddenScreen] = useState<string | null>(null);
  const [answered, setAnswered] = useState<ReadonlySet<string>>(() => new Set());
  const [failure, setFailure] = useState<string | null>(null);
  const closedAt = useRef(Date.now());
  const replying = useRef(false);
  const input = useRef<HTMLTextAreaElement>(null);
  const scroller = useRef<HTMLDivElement>(null);
  const zoomScroller = useRef<HTMLDivElement>(null);
  const visible = useRef<string[]>([]);
  const returnFocus = useRef<Element | null>(null);
  const detailReturnFocus = useRef<Element | null>(null);
  const openedAt = useRef(0);
  const followed = useRef(new Set<string>());
  const items = chat?.items ?? [];
  const running = chat?.running ?? false;
  // A card answered here leaves at once; the notice itself goes on the host's next read.
  const waiting = notices.filter(notice => !answered.has(notice.id));
  const screen = onScreen !== null && onScreen !== hiddenScreen ? onScreen : null;
  const talkOpen = items.length > 0;
  // Messages sent while a reply was written wait in line on the backend, each answered in turn.
  const waitingIds = new Set(chat?.waiting ?? []);
  const picks = usePickedDraft(draft, setDraft, input);
  // A task command's repository list leads with the repository on screen.
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, onPick: picks.pick, inputRef: input, disabled: !chatEnabled, backport: false,
    artifacts: false,
    repository: { preferred: screen === null ? null : /^(?:pr|issue):([^#]+)#/.exec(screen)?.[1] ?? (screen.startsWith('ws:') ? screen.slice(3) : null) } });

  useEffect(() => { replying.current = running; }, [running]);

  // ⌘J's box over Home's open dock stays open throughout, so the box coming and going is the open and the close.
  const box = open && !docked;
  const wasBox = useRef(box);
  useLayoutEffect(() => {
    const boxClosed = wasBox.current && !box;
    wasBox.current = box;
    if (open && !boxClosed) {
      openedAt.current = Date.now();
      returnFocus.current = document.activeElement;
      // A reply still being written keeps its conversation, which the user comes back to read. On Home each send starts its own.
      if (!docked && Date.now() - closedAt.current >= BREAK_MS && !replying.current) setConversation(crypto.randomUUID());
      input.current?.focus();
      return;
    }
    setView(home);
    setLane(null);
    setHistory(false);
    setFailure(null);
    detailReturnFocus.current = null;
    closedAt.current = Date.now();
    const previous = returnFocus.current;
    returnFocus.current = null;
    const active = document.activeElement;
    if (previous instanceof HTMLElement && previous.isConnected && (active === null || active === document.body)) previous.focus();
    // Only open and close reset it; the dock's home view follows Home below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, box]);

  // Moving to or from Home swaps the floating box and the dock, each on its own first view: the dock's is its tab, set above.
  useLayoutEffect(() => {
    if (!docked) setView('conversation');
    setZoomed(false);
  }, [docked]);

  useLayoutEffect(() => {
    if (covered) return;
    openedAt.current = Date.now();
    const previous = detailReturnFocus.current;
    detailReturnFocus.current = null;
    if (previous instanceof HTMLElement && previous.isConnected) previous.focus({ preventScroll: true });
  }, [covered]);

  // Runs after the open above, so a message from Home goes to the conversation the Assistant opens on.
  useLayoutEffect(() => {
    if (request === null) return;
    if (request.fresh === true) setConversation(crypto.randomUUID());
    if (request.conversation !== undefined) setConversation(request.conversation);
    setHistory(request.history === true);
    if (!docked) setView(request.view ?? 'conversation');
    else {
      // The dock shows its tabs, Growth and the running tasks: a tab asked for is the user's pick, and decisions wait in Up front's Decide.
      // A message, a conversation or the history opens the conversation window, unless Home shows it as a card or sent it to the background.
      if (request.view !== undefined && isPanelTab(request.view)) {
        pickPanelTab(request.view);
        setView(request.view);
      }
      else if (request.view === 'running' || request.view === 'growth') setView(request.view);
      if ((request.message !== undefined || request.conversation !== undefined || request.history === true) && request.quiet !== true && request.inCard !== true) setZoomed(true);
    }
    setLane(request.lane ?? null);
    setMedal(request.medal ?? null);
    setCard(request.card ?? null);
    if (request.message !== undefined && request.message.trim() !== '') setOutgoing({ text: request.message.trim(), inCard: request.inCard === true });
    if (request.about !== undefined) setAbout(request.about);
    if (request.draft !== undefined) {
      setDraft(request.draft);
      window.setTimeout(() => input.current?.focus());
    }
    onRequestDone?.();
  }, [request, onRequestDone, docked]);

  useEffect(() => setAnswered(current => {
    const live = current.size === 0 ? current : new Set([...current].filter(id => notices.some(notice => notice.id === id)));
    return live.size === current.size ? current : live;
  }), [notices]);

  useLayoutEffect(() => {
    const node = scroller.current;
    // The landing reads from its top, where the decisions are.
    if (node !== null && view === 'conversation' && talkOpen) node.scrollTop = node.scrollHeight;
  }, [open, view, talkOpen, items.length, running]);

  // The floating box closes first, so nothing opens under it, and focus stays with what opened instead of going back. The dock stays
  // open: leaving Home hides it, and it shows again on the way back.
  const leave = useCallback((go: () => void) => {
    returnFocus.current = null;
    if (!docked) onClose();
    go();
    onOpened?.();
  }, [docked, onClose, onOpened]);

  const show = useCallback((target: AgendaTargetDto) => {
    if (onOpenDetail === undefined || target.kind === 'TASK' || target.kind === 'REVIEW') { leave(() => openTarget(target)); return; }
    detailReturnFocus.current = document.activeElement;
    onOpenDetail(target);
    onOpened?.();
  }, [leave, onOpenDetail, onOpened]);

  // Where a receipt opens, a page before an item.
  const openReceipt = useCallback((receipt: AssistantReceiptDto) => {
    const summary = receipt.page === null ? null : /^calendar\/summary\/(day|week|month)\/(\d{4}-\d{2}-\d{2})$/.exec(receipt.page);
    const hash = receipt.page === null || summary !== null ? null : pageRoute(receipt.page);
    if (summary !== null) leave(() => openSummary(summary[1] as ReportSpan, summary[2]));
    else if (hash !== null) leave(() => onPage(hash));
    else if (receipt.target !== null) show(receipt.target);
  }, [leave, onPage, show]);

  // An open the assistant made while the user watched goes there once; read later, its receipt only offers Open.
  useEffect(() => {
    if (!(open || carded) || covered) return;
    const arrived = arrivedOpen(chat?.items ?? [], openedAt.current, followed.current);
    if (arrived === null || arrived.receipt === null) return;
    followed.current.add(arrived.id);
    openReceipt(arrived.receipt);
  }, [open, carded, covered, chat, openReceipt]);

  // The lists read marks once at start, so a mark the assistant made reaches them when its receipt does.
  const marked = items.filter(item => item.receipt?.outcome === 'DONE' && (item.receipt.operation === 'ACKNOWLEDGE' || item.receipt.operation === 'SNOOZE')).length;
  useEffect(() => { if (marked > 0) void reloadHandled().catch(() => {}); }, [marked]);

  // Sent at once, even while a reply is written, with the cards and page on screen now; the backend answers it in turn.
  /** Sends words; `chip` is what the composer's chip names, which only the composer's own Send carries. */
  const submitText = (text: string, inCard = false, chip: About | null = null) => {
    if (!chatEnabled || text === '') return;
    void send(withAbout(chip, text), visible.current, screen).then(sent => {
      if (!sent) {
        // Home's composer is the one in sight then. It has the words back where the user is, in the conversation or as a new one's, unless
        // something new was typed there.
        const back = inCard && returnWords(shownTarget()?.id === conversationAsk(conversation) ? conversationAsk(conversation) : NEW_ASK, text);
        if (!back) setDraft(current => current.trim() === '' ? text : current);
        return;
      }
      setHistory(false);
      if (!docked) setView('conversation');
      setDraft(current => current.trim() === text ? '' : current);
      if (chip !== null) setAbout(null);
      setHiddenScreen(null);
    });
  };
  const submitRef = useRef(submitText);
  useLayoutEffect(() => { submitRef.current = submitText; });


  // Home's task chips and history list what this reads.
  useEffect(() => { window.dispatchEvent(new CustomEvent(CONVERSATIONS_EVENT, { detail: conversations })); }, [conversations]);

  useLayoutEffect(() => {
    if (!zoomed) return;
    input.current?.focus();
  }, [zoomed]);

  // The window and the card read their conversation from the end, where the reply is written.
  useLayoutEffect(() => {
    const node = zoomScroller.current;
    if (node !== null) node.scrollTop = node.scrollHeight;
  }, [zoomed, carded, conversation, items.length, running]);

  // Home makes room for the dock while it shows (home.css), as much as it can spare and keep its own column. With less than the dock
  // needs, the dock opens over the page's edge, so the cards are never squeezed. The room changes with the window and the sidebar.
  useEffect(() => {
    if (!docked || !open || covered) return;
    const root = document.documentElement;
    const page = document.querySelector<HTMLElement>('.home-page');
    const place = () => {
      const room = Math.max(0, Math.round(page?.getBoundingClientRect().width ?? window.innerWidth) - HOME_ROOM);
      root.dataset.assistantDock = Math.min(width, window.innerWidth * 0.6, room) >= DOCK_BESIDE ? 'open' : 'over';
      root.style.setProperty('--assistant-dock-room', `${room}px`);
    };
    root.style.setProperty('--assistant-dock-width', `${width}px`);
    place();
    const observer = new ResizeObserver(place);
    if (page !== null) observer.observe(page);
    window.addEventListener('resize', place);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', place);
      delete root.dataset.assistantDock;
      root.style.removeProperty('--assistant-dock-width');
      root.style.removeProperty('--assistant-dock-room');
    };
  }, [docked, open, covered, width]);

  useEffect(() => {
    if (outgoing === null) return;
    setOutgoing(null);
    submitRef.current(outgoing.text, outgoing.inCard);
  }, [outgoing]);

  const choose = (id: string) => {
    setConversation(id);
    setHistory(false);
    if (docked) setZoomed(true);
    else setView('conversation');
    input.current?.focus();
  };
  const closeZoom = () => {
    setZoomed(false);
    setHistory(false);
    setFull(false);
    // Back to Home's composer, where the next conversation starts.
    document.querySelector<HTMLTextAreaElement>('.assistant-home textarea')?.focus();
  };
  // On Home a new conversation starts from Home's composer; in the floating box, in its own.
  const startNew = () => {
    if (!docked) choose(crypto.randomUUID());
    else {
      setConversation(crypto.randomUUID());
      closeZoom();
    }
  };
  const openSettings = (section: SettingsSection) => leave(() => onPage(settingsRoute(section)));
  // Messages sent during a reply read right above their own answers.
  const activity = reportActivity(items, waiting);
  const historical = new Set([...activity.values()].flat().map(item => item.id));
  const shown = inAnswerOrder(items.filter(item => !historical.has(item.id)));
  // A receipt a card's button left after a failed reply, or a task's report, does not end that exchange, so Retry stays on the failure.
  const lastExchange = shown.findLast(item => item.kind !== 'RECEIPT' && item.kind !== 'REPORT')?.id;
  // A refusal in the exchange being answered points down at a card's buttons, so the decisions show under the conversation.
  const pointsDown = shown.slice(shown.findLastIndex(item => item.kind === 'USER' && !waitingIds.has(item.id))).some(item => item.receipt?.fix === 'BUTTONS');
  const ended = endedTurns(items);
  const targets: Record<string, AgendaTargetDto> = {};
  for (const item of items) Object.assign(targets, item.targets);
  const drafts = createdDrafts(items);
  const offersAnswered = answeredOffers(items);
  // A reminder the Assistant set keeps Undo until its removal's receipt is in.
  const undone = new Set(items.flatMap(item => item.key?.startsWith(UNDONE_KEY) === true ? [item.key.slice(UNDONE_KEY.length)] : []));
  const undoReminder = (item: AssistantItemDto) => {
    void window.bridge.undoAssistantReminder(item.conversationId, item.id).then(refresh, (failure: unknown) => setFailure(errorMessage(failure)));
  };
  // Reply links carry refs, so they open where the item's work lives instead of as a web page.
  const openLink = (event: ReactMouseEvent) => {
    const anchor = event.target instanceof Element ? event.target.closest('a') : null;
    const ref = anchor === null ? null : refFromHref(anchor.getAttribute('href') ?? '');
    if (ref === null) return;
    event.preventDefault();
    if (ref in targets) show(targets[ref]);
  };
  // The user's own click on a task's card; the list shows it completed once the day is read again, and the card says why it could not.
  const completeTask = (target: AgendaTargetDto): Promise<void> => {
    if (target.id === null || target.workspaceId === null) return Promise.resolve();
    return window.bridge.completeAgentTask(target.id, target.workspaceId).then(refresh);
  };
  // The user's own click on a pull request's card: Comment opens it at its comment box, and the others act as its page's controls do.
  const actOnPull = (target: AgendaTargetDto, action: PullAction, head: string | null): Promise<void> => {
    if (target.repo === null || target.number === null) return Promise.resolve();
    if (action === 'comment') {
      requestPullComment(target.repo, target.number);
      show(target);
      return Promise.resolve();
    }
    // The conversation keeps a receipt of the click, as it does for the assistant's own actions; a lost receipt never undoes the click.
    const kept = (done: 'approve' | 'merge' | 'close') => Promise.resolve()
      .then(() => window.bridge.recordAssistantPullAction(conversation, `pr:${target.repo}#${target.number}`, done)).catch(() => {}).then(refresh);
    // A review draft the user wrote goes out from the pull request's own review, never from a one-click button.
    if (action === 'approve') return approvePull(target.repo, target.number, head, target.workspaceId ?? undefined).then(sent => sent ? kept('approve') : show(target));
    const acted = action === 'merge' ? mergePull(target.repo, target.number, head, target.workspaceId ?? undefined) : closePull(target.repo, target.number, target.workspaceId ?? undefined);
    return acted.then(() => kept(action));
  };
  const noticeAction = (action: Promise<void>, message: string, then?: () => void) => {
    setFailure(null);
    void action.then(then).catch(() => setFailure(message));
  };
  const answeredNotice = (id: string) => {
    setAnswered(current => new Set(current).add(id));
    refresh();
  };
  const openNotice = (id: string) => noticeAction(window.bridge.openAppNotice(id), 'Unable to open this task.', docked ? undefined : onClose);
  const clearNotice = (id: string) => noticeAction(window.bridge.removeAppNotice(id), 'Unable to clear this notice.');
  // Only a task's latest report takes a reply; the earlier ones are its history.
  const latestReports = new Map<string, string>();
  for (const item of items.toSorted((left, right) => Date.parse(left.at) - Date.parse(right.at))) {
    const task = item.report?.target.id;
    if (task != null) latestReports.set(task, item.id);
  }
  // The user's words go straight to the report's task, with no model between; the receipt comes with the next read, a failure in the card.
  const replyOnReport = (itemId: string) => (text: string, key: string): Promise<void> =>
    window.bridge.replyFromAssistant(conversation, itemId, text, key).then(() => refresh());
  const reportEntry = (item: AssistantItemDto) => {
    const notice = waiting.find(each => each.id === item.report?.noticeId);
    // Not while the task waits on an approval, which its card's buttons answer.
    const replyable = item.report?.target.kind === 'TASK' && latestReports.get(item.report?.target.id ?? '') === item.id && notice?.id.startsWith(APPROVAL_NOTICE) !== true;
    return <Report key={item.id} item={item} notice={notice} conversation={conversation} onAnswered={answeredNotice} onOpenNotice={openNotice}
      onClearNotice={clearNotice} onShow={show} onReply={replyable ? replyOnReport(item.id) : undefined} />;
  };
  const pick = (pill: Pill) => {
    setHistory(false);
    setLane(null);
    // In the floating box the open pill again goes back to the conversation; the dock has none to go back to.
    setView(pill === view && !docked ? 'conversation' : pill);
  };
  // Dragging the dock's edge, or its arrow keys, sizes it in steps of 10px; the width is kept once the drag ends.
  const resize = (event: ReactPointerEvent<HTMLElement>) => {
    event.preventDefault();
    const edge = event.currentTarget;
    // The edge keeps the pointer, so a release outside the window still ends the drag.
    try { edge.setPointerCapture(event.pointerId); } catch { /* a pointer the browser no longer tracks */ }
    const from = event.clientX;
    const start = width;
    let last = start;
    const end = () => {
      edge.removeEventListener('pointermove', move);
      edge.removeEventListener('pointerup', end);
      edge.removeEventListener('pointercancel', end);
      edge.removeEventListener('lostpointercapture', end);
      document.documentElement.classList.remove('is-resizing-dock');
      saveDockWidth(last);
    };
    const move = (moved: PointerEvent) => {
      // No button held means the release went unseen: the drag is over.
      if (moved.buttons === 0) { end(); return; }
      last = dockWidth(start - (moved.clientX - from));
      setWidth(last);
    };
    document.documentElement.classList.add('is-resizing-dock');
    edge.addEventListener('pointermove', move);
    edge.addEventListener('pointerup', end);
    edge.addEventListener('pointercancel', end);
    edge.addEventListener('lostpointercapture', end);
  };
  const resizeByKey = (event: ReactKeyboardEvent<HTMLElement>) => {
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
    event.preventDefault();
    const next = dockWidth(width + (event.key === 'ArrowLeft' ? 10 : -10));
    setWidth(next);
    saveDockWidth(next);
  };

  const entries: ReactNode[] = shown.map(item => item.kind === 'RECEIPT'
    ? <Receipt key={item.id} item={item} ended={ended.has(item.id)} onOpen={openReceipt} onSettings={openSettings}
      onUndo={item.key?.startsWith(REMINDER_KEY) === true && !undone.has(item.key.slice(REMINDER_KEY.length)) ? () => undoReminder(item) : undefined} />
    : item.kind === 'REPORT'
      ? reportEntry(item)
      : <Entry key={item.id} item={item} waiting={waitingIds.has(item.id)} rows={chat?.rows ?? {}} drafts={drafts} offersAnswered={offersAnswered} model={chat?.model ?? null}
        retryable={chatEnabled && !running && item.id === lastExchange} onRetry={retry} onSettings={openSettings} onOpen={show} onComplete={completeTask}
        onPull={actOnPull} onRefresh={refresh} />);
  // Thinking stands under the message being answered, above any still waiting in line; in Home's window, as the design's three dots.
  const waitingFrom = shown.findIndex(item => waitingIds.has(item.id));
  const said = shown.map(item => item.kind !== 'USER');
  if (running) {
    const at = waitingFrom === -1 ? entries.length : waitingFrom;
    entries.splice(at, 0, docked
      ? <span key="thinking" className="assistant-typing" role="status" aria-label="The Assistant is writing"><span /><span /><span /></span>
      : <p key="thinking" className="assistant-thinking" role="status">Thinking<span className="assistant-caret" aria-hidden="true" /></p>);
    said.splice(at, 0, true);
  }
  // Home's window draws each turn of the Assistant's beside one sparkles tile, as the design does; the user's own words stand alone.
  const turns: { assistant: boolean; nodes: ReactNode[] }[] = [];
  entries.forEach((node, index) => {
    const last = turns.at(-1);
    if (said[index] && last?.assistant === true) last.nodes.push(node);
    else turns.push({ assistant: said[index], nodes: [node] });
  });

  // A new conversation opens on what needs the user; not while a chosen one is still being read, so the landing does not flash before it.
  const landing = !history && !talkOpen && chat?.id === conversation;
  // The newest conversation that is not on screen, one click away while it is from today; the history keeps older ones, and with chat
  // off, which has no history button, the line stays the way back.
  const latest = conversations.find(each => each.id !== conversation);
  const resume = latest !== undefined && (!chatEnabled || localDay(latest.updatedAt) === localDay(Date.now())) ? latest : undefined;
  const talk = history ? <Conversations conversations={conversations} current={conversation} onChoose={choose} />
    : !talkOpen ? landing && resume !== undefined && <Conversations conversations={[resume]} current={conversation} onChoose={choose} />
    : <div className="assistant-talk" onClickCapture={openLink} onAuxClickCapture={openLink}>{entries}</div>;

  const waits = <>
    {waitingIds.size > 0 && <div className="assistant-waiting-line"><Clock size={12} aria-hidden="true" />{waitingIds.size} waiting · answers after the current reply</div>}
    {(chat?.assessing ?? 0) > 0 && <div className="assistant-waiting-line">Reviewing {chat?.assessing} {chat?.assessing === 1 ? 'result' : 'results'} in the background · you can keep chatting</div>}
    {chat?.readsPages === true && <div className="assistant-waiting-line"><Globe size={12} aria-hidden="true" />A web page’s words are in this conversation, so the Assistant reads but doesn’t act here. New starts one that can.</div>}
  </>;
  // Shown as a card, the conversation goes on from Home's composer.
  useAskTarget(carded && chatEnabled ? {
    id: conversationAsk(conversation), about: null, answerer: ASSISTANT, agents: [], quick: [], busy: sending, error: error ?? failure, header: waits,
    onStop: running ? stop : undefined, onSend: text => send(text, visible.current, screen),
  } : null);
  const composer = chatEnabled ? (
    <Composer {...suggestions.inputProps} inputRef={input} aria-label={docked ? 'Reply to the Assistant' : 'Message the Assistant'} placeholder={docked ? 'Reply…' : SUGGESTION}
      value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024} busy={sending} onSubmit={() => submitText(draft.trim(), false, about)}
      onKeyDown={event => {
        if (picks.keyDown(event)) return;
        suggestions.inputProps.onKeyDown?.(event);
        if (event.defaultPrevented) return;
        if (!docked && takesSuggestion(event, draft)) {
          event.preventDefault();
          setDraft(SUGGESTION);
          return;
        }
        // With words in it, Tab moves on to the pills.
        if (event.key !== 'Tab' || event.shiftKey || event.altKey || event.ctrlKey || event.metaKey) return;
        const pills = event.currentTarget.closest('.assistant-float')?.querySelector<HTMLElement>('.assistant-pill.is-open, .assistant-pill:not(.is-empty)');
        if (!pills) return;
        event.preventDefault();
        pills.focus();
      }}
      header={<>
        <AboutChip about={about} onRemove={() => setAbout(null)} />
        {suggestions.list}
        {waits}
      </>}
      notice={(error ?? failure) !== null && <p className="assistant-error" role="alert">{error ?? failure}</p>}
      submitEnabled={draft.trim() !== '' && !sending} showSubmit={!running || draft.trim() !== ''}
      submitLabel={busy ? 'Send after the current reply' : 'Send to the Assistant'} submitTitle={busy ? 'Answers after the current reply (Enter)' : 'Send (Enter)'}
      submitContent={<ArrowUp size={16} aria-hidden="true" />}
      trailingActions={running && draft.trim() === '' && (
        <button type="button" className="agt-send is-stop" aria-label="Stop this reply" title="Stop this reply" onClick={stop}>
          <span className="agt-stop-square" aria-hidden="true" />
        </button>
      )}>
      {docked && <span className="assistant-zoom__hint">Esc or click outside to close · it keeps working</span>}
      {screen !== null && (
        <span className="assistant-chip" title="The item on the current page. Remove to ask without it.">
          <ScreenIcon screen={screen} />
          <span className="assistant-chip__name">On screen</span>
          <span className="assistant-chip__ref">{refLabel(screen)}</span>
          <button type="button" aria-label="Leave what's on screen out of this message" title="Leave it out"
            onClick={() => setHiddenScreen(screen)}><X size={12} aria-hidden="true" /></button>
        </span>
      )}
      <span className="assistant-spacer" />
      {!docked && <>
        <IconButton label="Rules" title="Rules" onClick={() => openSettings('rules')}><SlidersHorizontal size={16} aria-hidden="true" /></IconButton>
        {chat?.model && <span className="assistant-model" title={`Answers with ${chat.model}`}>{chat.model}</span>}
        {talkOpen && <IconButton label="New conversation" title="New conversation (⌘N)" onClick={startNew}><SquarePen size={16} aria-hidden="true" /></IconButton>}
        {latest !== undefined && (
          <IconButton label="Conversations" title="History" tone={history ? 'selected' : undefined} pressed={history} onClick={() => setHistory(shown => !shown)}><History size={16} aria-hidden="true" /></IconButton>
        )}
      </>}
    </Composer>
  ) : (
    <div className="assistant-off">
      <p>Task notices and your conversation are still available.</p>
      <button type="button" className="assistant-link" onClick={() => openSettings('features')}>Set up Assistant in Settings</button>
      {running && <button type="button" className="assistant-link" onClick={stop}>Stop this reply</button>}
    </div>
  );

  const turnsTalk = talkOpen ? <div className="assistant-talk" onClickCapture={openLink} onAuxClickCapture={openLink}>
    {turns.map((turn, index) => !turn.assistant ? <Fragment key={index}>{turn.nodes}</Fragment> : (
      <div key={index} className="assistant-zoom__turn">
        <span className="assistant-zoom__mark is-turn" aria-hidden="true"><Sparkles size={14} /></span>
        <div className="assistant-zoom__said">{turn.nodes}</div>
      </div>
    ))}
  </div> : null;
  const inPlace = carded && place !== null && createPortal(<>
    <div ref={zoomScroller} className="home-chat" role="log" aria-label="Conversation" tabIndex={0}>
      {turnsTalk ?? (sending && <span className="assistant-typing" role="status" aria-label="Sending"><span /><span /><span /></span>)}
    </div>
    {/* Only Home has the window to open it in. */}
    {docked && <div className="home-chat__foot">
      <Button variant="ghost" size="sm" type="button" title="Open it in a window" onClick={() => setZoomed(true)}>Open<ArrowUpRight size={14} aria-hidden="true" /></Button>
    </div>}
  </>, place);

  // The conversation window over Home, which stays while the dock is closed.
  const title = conversations.find(each => each.id === conversation)?.title ?? items.find(item => item.kind === 'USER')?.text ?? 'New conversation';
  const zoom = docked && zoomed && (
    <ConversationWindow title={title} running={busy} full={full} history={history} scroller={zoomScroller} onFull={() => setFull(value => !value)}
      onHistory={() => setHistory(shown => !shown)} onNew={startNew} onClose={closeZoom}
      conversations={<Conversations conversations={conversations} current={conversation} onChoose={choose} />}
      talk={turnsTalk}
      composer={composer} />
  );
  if (!open) return <>{inPlace}{zoom}</>;

  return <>
    <div className={`assistant-panel${docked ? ' is-docked' : ''}${raised ? ' is-raised' : ''}`} hidden={covered} inert={covered || beneath}>
      {!docked && <button type="button" className="assistant-backdrop" tabIndex={-1} aria-label="Close the Assistant" onClick={onClose} />}
      {docked && (
        <div className="assistant-dock-edge" role="separator" aria-orientation="vertical" aria-label="Assistant width" aria-valuemin={DOCK_MIN}
          aria-valuemax={DOCK_MAX} aria-valuenow={width} tabIndex={0} title={`Drag to resize (${DOCK_MIN}–${DOCK_MAX} px)`} onPointerDown={resize} onKeyDown={resizeByKey} />
      )}
      <section className={`assistant-float${busy || sending ? ' is-replying' : ''}${view === 'mywork' && !history && !docked ? ' is-wide' : ''}`}
        role={docked ? 'complementary' : 'dialog'} aria-label="Assistant"
        onKeyDown={event => {
          if (event.defaultPrevented || !event.currentTarget.contains(event.target as Node)) return;
          if (event.key === 'Escape') {
            event.preventDefault();
            if (history) setHistory(false);
            // The dock folds only from its own close button or Home's.
            else if (!docked) onClose();
          }
          else if (chatEnabled && newShortcut(event)) {
            event.preventDefault();
            startNew();
          }
        }}>
        <AssistantViews notices={waiting} view={history && !docked ? 'conversation' : view} home={home} lane={lane} medal={medal} onMedal={setMedal} card={card} talk={talk} landing={landing}
          pointsDown={pointsDown} composer={docked ? null : composer} scroller={scroller} visible={visible} conversation={conversation} onPick={pick} onView={setView}
          onLane={setLane} onCardShown={() => setCard(null)} onLeave={leave} onPage={onPage} onShow={show} onAnswered={answeredNotice} onOpenNotice={openNotice}
          onClearNotice={clearNotice} onDockClose={docked ? onClose : undefined} docked={docked} />
      </section>
    </div>
    {inPlace}
    {zoom}
  </>;
}

/**
 * On Home, the conversation in a window over the page, as large as a layer's: its title and whether it is still working on top, with the
 * history, a new conversation, full screen and close; then the conversation, and the reply under it. Esc or a click outside closes it,
 * and the conversation goes on.
 */
function ConversationWindow({ title, running, full, history, scroller, conversations, talk, composer, onFull, onHistory, onNew, onClose }: {
  title: string;
  running: boolean;
  full: boolean;
  history: boolean;
  scroller: React.RefObject<HTMLDivElement | null>;
  conversations: ReactNode;
  talk: ReactNode;
  composer: ReactNode;
  onFull: () => void;
  onHistory: () => void;
  onNew: () => void;
  onClose: () => void;
}) {
  return (
    <div className="assistant-zoom">
      <button type="button" className="assistant-zoom__scrim" tabIndex={-1} aria-label="Close the conversation" onMouseDown={onClose} />
      <section className={`assistant-zoom__card${full ? ' is-full' : ''}`} role="dialog" aria-modal="true" aria-label="Conversation"
        onKeyDown={event => {
          if (event.defaultPrevented || !event.currentTarget.contains(event.target as Node)) return;
          if (event.key === 'Escape') {
            event.preventDefault();
            if (history) onHistory();
            else onClose();
          }
          else if (newShortcut(event)) {
            event.preventDefault();
            onNew();
          }
        }}>
        <div className="assistant-zoom__head">
          <span className="assistant-zoom__mark" aria-hidden="true"><Sparkles size={14} /></span>
          <span className="assistant-zoom__title" title={title}>{title}</span>
          {running && <span className="assistant-zoom__status"><LoaderCircle size={12} aria-hidden="true" />Running</span>}
          <span className="assistant-spacer" />
          <IconButton label="Conversations" title="Continue a conversation" tone={history ? 'selected' : undefined} pressed={history} onClick={onHistory}><History size={16} aria-hidden="true" /></IconButton>
          <IconButton label="New conversation" title="New conversation (⌘N)" onClick={onNew}><SquarePen size={16} aria-hidden="true" /></IconButton>
          <IconButton label={full ? 'Exit full screen' : 'Enter full screen'} pressed={full} onClick={onFull}>
            {full ? <Minimize2 size={16} aria-hidden="true" /> : <Maximize2 size={16} aria-hidden="true" />}
          </IconButton>
          <IconButton label="Close conversation" title="Close (Esc)" onClick={onClose}><X size={16} aria-hidden="true" /></IconButton>
          {history && <div className="assistant-zoom__history" role="dialog" aria-label="Conversations">{conversations}</div>}
        </div>
        <div ref={scroller} className="assistant-zoom__scroll">
          <div className="assistant-zoom__log" role="log" aria-label="Conversation">{talk}</div>
        </div>
        <div className="assistant-zoom__foot">{composer}</div>
      </section>
    </div>
  );
}

/**
 * The pills and the view they open, mounted only while the Assistant is open, since it reads running tasks, today's agenda and the
 * viewer's work: the composer and pills on top, one scroll under them.
 */
function AssistantViews({ notices, view, home, lane, medal, onMedal, card, talk, landing, pointsDown, composer, scroller, visible, conversation, onPick, onView, onLane,
  onCardShown, onLeave, onPage, onShow, onAnswered, onOpenNotice, onClearNotice, onDockClose, docked }: {
  notices: AppNotice[];
  view: AssistantView;
  /** Where a view that empties hands back to: its tab in the dock, the conversation in the floating box. */
  home: AssistantView;
  lane: WorkLane | null;
  /** The medal Growth opens on, from Home or the pop-up. */
  medal: MedalKind | null;
  onMedal: (medal: MedalKind | null) => void;
  /** The card a request asked for, such as a running task's from its pill, until it has been shown. */
  card: string | null;
  talk: ReactNode;
  /** A new conversation, which opens on what needs the user. */
  landing: boolean;
  pointsDown: boolean;
  composer: ReactNode;
  scroller: React.RefObject<HTMLDivElement | null>;
  /** The notices drawn on screen, the only ones the user's next message may act on. */
  visible: React.RefObject<string[]>;
  conversation: string;
  onPick: (pill: Pill) => void;
  onView: (view: AssistantView) => void;
  onLane: (lane: WorkLane | null) => void;
  onCardShown: () => void;
  onLeave: (go: () => void) => void;
  onPage: (hash: string) => void;
  onShow: (target: AgendaTargetDto) => void;
  onAnswered: (id: string) => void;
  onOpenNotice: (id: string) => void;
  onClearNotice: (id: string) => void;
  /** Closes the dock; only the dock has this button, next to its pills. */
  onDockClose?: () => void;
  /** On Home: the panel's tabs, My work's lanes as rows, and Running's cards in full. */
  docked: boolean;
}) {
  const waiting = useWaiting(notices);
  const digests = new Map(waiting.cards.flatMap(each => 'digest' in each && each.digest !== undefined ? [[each.key, each.digest] as const] : []));
  const host: CardHost = { show: onShow, openNotice: onOpenNotice, openUrl: url => onLeave(() => void window.bridge.openInAppBrowser(url)) };
  const shown = useShownWork();
  const [read, setRead] = useState<WorkItem[]>([]);
  const lately = useLately();
  const { recap, rate } = useRecap(waiting.today.agenda);
  const { growth } = useGrowth();
  const work = shown ?? read;
  const week = recap?.week ?? recap?.thisWeek ?? null;
  const todayKeys = new Set((waiting.today.agenda?.items ?? []).filter(item => item.status === 'open').map(item => item.ref));
  const [opened, setOpened] = useState<string | null>(null);
  const { cards } = waiting;
  const decisions = decisionOrder(cards);
  const running = cards.filter(each => each.group === 'running');
  const finished = cards.filter(each => each.group === 'finished');
  const showsDecisions = view === 'decision' || view === 'all' || view === 'conversation' && (pointsDown || landing);
  // Not before the first read of running tasks, or a view opened from Home would close before its cards arrive.
  // All keeps Today and Lately, so it never empties.
  // The dock's Finished is Home's, which lists decisions rather than these results.
  const emptied = waiting.ready && (view === 'decision' && decisions.length === 0 || view === 'running' && running.length === 0
    || view === 'finished' && !docked && finished.length === 0);

  // A view that empties, such as Decision after its last answer, hands back to the first view.
  useEffect(() => { if (emptied) onView(home); }, [emptied, onView, home]);

  useLayoutEffect(() => {
    visible.current = showsDecisions ? decisions.flatMap(each => 'notice' in each ? [each.notice.id] : []) : [];
  });

  useEffect(() => {
    if (card === null) return;
    onCardShown();
    setOpened(card);
  }, [card, onCardShown]);

  useEffect(() => {
    if (opened === null) return;
    // The card itself, not one of its buttons, so a stray Enter cannot answer it.
    const node = scroller.current?.querySelector<HTMLElement>(`[data-card="${CSS.escape(opened)}"]`);
    node?.focus();
    node?.scrollIntoView({ block: 'nearest' });
    setOpened(null);
  }, [opened, scroller]);

  const decisionCard = (each: WaitingCard) => {
    if (!('notice' in each)) return null;
    const { notice } = each;
    if (each.lane !== undefined) return <ResultCard key={each.key} notice={notice} lane={each.lane} digest={each.digest} host={host} />;
    return notice.id.startsWith(APPROVAL_NOTICE)
      ? <ApprovalCard key={each.key} notice={notice} conversation={conversation} onAnswered={() => onAnswered(notice.id)}
        onOpen={() => onOpenNotice(notice.id)} />
      : <NoticeCard key={each.key} notice={notice} digest={digests.get(notice.id)} onOpen={() => onOpenNotice(notice.id)}
        onClear={() => onClearNotice(notice.id)} />;
  };
  const runningCard = (each: WaitingCard) => 'task' in each && <RunningCard key={each.key} task={each.task} onOpen={() => onLeave(() => onPage(runningTaskRoute(each.task)))} />;
  const section = (label: string, meta?: string) => <AssistantSection label={label} meta={meta} />;
  // Each single view leads with its name and a way back to All.
  const back = (label: string) => <AssistantSection label={label} onBack={() => onView('all')} />;
  const decisionGroup = decisions.length > 0 && <>{section('Decision', `${decisions.length} waiting`)}{decisions.map(decisionCard)}</>;
  const runningGroup = running.length > 0 && <>{section('Running', String(running.length))}{running.map(runningCard)}</>;
  const runningFold = running.length > 0 && <>{section('Running', String(running.length))}<RunningFold count={running.length} onOpen={() => onView('running')} /></>;
  const needsWork = work.filter(item => item.lane === 'needs').length;
  // Running counts as waiting on the pills, but it needs nothing from the user.
  const needed = decisions.length > 0 || needsWork > 0;

  const today = <div className="assistant-today"><TodayList today={waiting.today} scope="global" onOpen={onShow} /></div>;
  // Home's medal pop-up flies its medals to this card's slots, so nothing waits here to land.
  const growthCard = growth !== null && (
    <HomeGrowth growth={growth} next={waiting.today.agenda?.items.find(item => item.reason === 'explore' && item.status === 'open')} pending={[]} popped={[]}
      onOpen={kind => { onMedal(kind ?? null); onView('growth'); }} />
  );
  let body: ReactNode;
  switch (view) {
    case 'conversation':
      // FYI and Done stay behind Results and All, so the landing holds only what waits on the user; before the first read it says nothing.
      body = !landing ? (talk || pointsDown ? <>{talk}{pointsDown && decisions.map(decisionCard)}</> : null)
        : !needed && running.length === 0 && !waiting.ready && !talk ? null : <>
        {decisionGroup}
        {needsWork > 0 && <>{section('My work')}
          <button type="button" className="assistant-fold" title="Open Needs you in My work" onClick={() => { onLane('needs'); onView('mywork'); }}>
            <ListTodo size={16} className="assistant-fold__mark" aria-hidden="true" /><span>{needsWork} {needsWork === 1 ? 'needs' : 'need'} you</span>
          </button></>}
        {runningFold}
        {waiting.ready && !needed && <p className="assistant-clear"><CircleCheck size={16} aria-hidden="true" />Nothing needs you right now.</p>}
        {talk && <>{section('Last conversation')}{talk}</>}
      </>;
      break;
    case 'decision':
      body = <>{back('Decision')}{decisions.map(decisionCard)}</>;
      break;
    case 'running':
      body = !docked ? <>{back('Running')}{running.map(runningCard)}</>
        : running.length === 0 ? <div className="dock-empty">Nothing running. Start work from the composer on Home.</div>
          : running.map(each => 'task' in each && <DockRunningCard key={each.key} task={each.task} onOpen={() => onLeave(() => onPage(runningTaskRoute(each.task)))} />);
      break;
    case 'lately':
      // The week's look-back first, then what the user has been doing lately; a cold start's first steps under it.
      body = <>
        {week !== null && <WeekRecap week={week} soFar={recap?.week == null} items={waiting.today.agenda?.items ?? []} onOpen={onShow} stories={recap?.stories ?? {}} />}
        {lately !== null && <LatelyBlock lately={lately} onGrowth={() => onView('growth')} threads={[
          { kind: 'reviews', count: reviewsWaiting(waiting.today.agenda), onOpen: showDecide },
          { kind: 'running', count: running.length, onOpen: () => onView('running') },
          { kind: 'decisions', count: decisions.length, onOpen: () => showDecide() },
        ]} />}
        {lately?.cold === true && <FirstSteps />}
      </>;
      break;
    case 'finished':
      body = docked ? <FinishedList today={waiting.today} notices={notices} /> : <>{back('Results')}<ResultGroups cards={cards} host={host} section={section} /></>;
      break;
    case 'all':
      // What waits on the user and what came back first, then today's picks, then the rest: the week's step up on its first day, Growth,
      // and what they have been doing lately. A due recap takes the place of the picks and Lately.
      body = recap?.day != null ? <>
        {decisionGroup}
        {runningGroup}
        <ResultGroups cards={cards} host={host} section={section} />
        <DayRecap day={recap.day} today={waiting.today} work={work} onRate={rate} onOpen={onShow} stories={recap.stories} />
        {growthCard}
      </> : <>
        {decisionGroup}
        {runningGroup}
        <ResultGroups cards={cards} host={host} section={section} />
        {today}
        {recap?.week != null && <StepUp today={waiting.today} onShow={onShow} />}
        {growthCard}
        {recap?.week == null && lately !== null && <LatelyBlock lately={lately} onGrowth={() => onView('growth')} threads={[
          { kind: 'reviews', count: reviewsWaiting(waiting.today.agenda), onOpen: showDecide },
          { kind: 'running', count: running.length, onOpen: () => onView('running') },
          { kind: 'decisions', count: decisions.length, onOpen: () => onView('decision') },
        ]} />}
        {recap?.week == null && lately?.cold === true && <FirstSteps />}
      </>;
      break;
    case 'today':
      body = today;
      break;
    case 'growth':
      body = <GrowthPage today={waiting.today} since={lately?.cold === true ? lately.since : null} medal={medal} onMedal={onMedal} onBack={() => onView(docked ? home : 'all')}
        onShow={onShow} />;
      break;
    case 'mywork':
      body = docked ? <MyWorkList items={work} today={todayKeys} onOpen={onShow} />
        : <MyWorkBoard items={work} lane={lane} onLane={onLane} onOpen={onShow} onDecision={() => onView('decision')} onAllWork={() => onLeave(() => onPage('#/work'))} />;
      break;
  }

  return <>
    {shown === null && <MyWorkReader onWork={setRead} />}
    <div className="assistant-head">
      {composer}
      <div className="assistant-head__row">
        {docked ? <DockTabs open={isPanelTab(view) ? view : null} needsYou={needsWork > 0} onPick={tab => { pickPanelTab(tab); onView(tab); }} />
          : <AssistantPills waiting={waiting} needsYou={needsWork > 0} open={view === 'conversation' || view === 'growth' || view === 'lately' ? null : view} onPick={onPick} />}
        {onDockClose !== undefined && (
          <IconButton label="Close the Assistant" title="Close" onClick={onDockClose}><PanelRightClose size={16} aria-hidden="true" /></IconButton>
        )}
      </div>
    </div>
    {body !== null && <Digests.Provider value={{ digests, host }}><div ref={scroller} className="assistant-body">{body}</div></Digests.Provider>}
  </>;
}

/** A section's name in small capitals, then what it holds; a single view's name has a way back to All before it. */
function AssistantSection({ label, meta, onBack }: { label: string; meta?: string; onBack?: () => void }) {
  return (
    <div className="assistant-section">
      {onBack !== undefined && (
        <button type="button" className="assistant-section__back" aria-label="Back to All" title="Back to All" onClick={onBack}>
          <ArrowLeft size={14} aria-hidden="true" />
        </button>
      )}
      <span className="assistant-section__label">{label}</span>
      {meta !== undefined && <span className="assistant-section__meta">{meta}</span>}
    </div>
  );
}

/** A cold start's milestones under Lately, until the profile knows enough to explore from. */
function FirstSteps() {
  const { growth } = useGrowth();
  if (growth === null || !growth.areas.some(area => area.milestones.length > 0)) return null;
  return (
    <section className="today" aria-label="First steps">
      <div className="today-head"><span className="today-head__label"><span className="today-head__title">First steps</span></span></div>
      <MilestoneList growth={growth} />
    </section>
  );
}

/** Growth, read when it opens; today's explore pick is its Grow next. */
function GrowthPage({ today, since, medal, onMedal, onBack, onShow }: {
  today: TodayAgenda;
  /** A cold start's first action, which trades the medals for milestones. */
  since: string | null;
  medal: MedalKind | null;
  onMedal: (medal: MedalKind | null) => void;
  onBack: () => void;
  onShow: (target: AgendaTargetDto) => void;
}) {
  const { growth } = useGrowth();
  if (growth === null) return null;
  const next = today.agenda?.items.find(item => item.reason === 'explore' && item.status === 'open');
  return (
    <GrowthBlock growth={growth} since={since} opened={medal} onOpenMedal={onMedal} onBack={onBack}
      next={next !== undefined && (
        <PickCard item={next} scope="global" now={Date.now()} focused={false} onOpen={onShow} onMark={today.mark} onStart={today.start}
          label={growNext(next)} lesson={today.agenda === null ? undefined : keptIn(today.agenda, next)} />
      )} />
  );
}

/** The week's look-back ends in one step up: a change a size above the user's usual, in an area they are strong in. */
function StepUp({ today, onShow }: { today: TodayAgenda; onShow: (target: AgendaTargetDto) => void }) {
  const step = today.agenda?.stepUp ?? null;
  if (step === null || step.status !== 'open') return null;
  return (
    <PickCard item={step} scope="global" now={Date.now()} focused={false} onOpen={onShow} onMark={today.mark} onStart={today.start}
      label={{ name: 'Step up', note: step.area === null ? '' : areaFolder(step.area), tip: 'Slightly larger work in an area you are strong in', icon: TrendingUp }}
      lesson={today.agenda === null ? undefined : keptIn(today.agenda, step)} />
  );
}

/** Grow next names what links today's explore pick to the user's work. */
function growNext(item: AgendaItemDto): { name: string; note: string; tip: string } {
  const at = (link: string) => item.area === null ? link : `${areaFolder(item.area)}, ${link}`;
  switch (item.explore) {
    case 'proposed': return { name: 'Grow next', note: at('suggested from your work'), tip: 'An area suggested from your recent work, where a small item waits' };
    case 'author': return { name: 'Grow next', note: at('by someone you often review'), tip: 'A small item by someone whose changes you often review' };
    case 'faded': return { name: 'Grow next', note: at('an area you worked in'), tip: 'An area you worked in before, where a small item waits' };
    default: return { name: 'Grow next', note: at('a neighboring area'), tip: 'A neighboring area where a small item waits' };
  }
}

/** My work for the Assistant opened away from Home, which has no list to hand it. */
function MyWorkReader({ onWork }: { onWork: (work: WorkItem[]) => void }) {
  const { work } = useMyWork();
  // Before paint, so the board and the pill's dot draw with the list on the first frame, as they did when the Assistant read it itself.
  useLayoutEffect(() => onWork(work), [onWork, work]);
  return null;
}

/** Conversations as one-line rows, titled by their first message: the history, or the newest one to continue. */
function Conversations({ conversations, current, onChoose }: { conversations: AssistantSummaryDto[]; current: string; onChoose: (id: string) => void }) {
  return (
    <div className="assistant-list" role="group" aria-label="Conversations">
      {conversations.map(each => (
        <button key={each.id} type="button" className={`assistant-line${each.id === current ? ' is-current' : ''}`} title={each.title}
          aria-current={each.id === current} onClick={() => onChoose(each.id)}>
          <span className="assistant-line__icon" aria-hidden="true">{each.running ? <span className="assistant-spinner" /> : <History size={14} />}</span>
          <span className="assistant-line__text">{each.title}</span>
          <span className="assistant-line__meta">{relativeTime(each.updatedAt, { suffix: false })}</span>
        </button>
      ))}
    </div>
  );
}

const SCREEN_SOURCES: Record<string, AttentionSource> = { pr: 'pr', issue: 'issue', jira: 'jira', task: 'task', review: 'task' };

/** What kind of item is on screen, by its source's icon; a work item has no source and takes a list's work item icon. */
function ScreenIcon({ screen }: { screen: string }) {
  const source = SCREEN_SOURCES[screen.slice(0, screen.indexOf(':'))];
  return source === undefined ? <ListTodo size={12} aria-hidden="true" /> : <SourceIcon source={source} size={12} />;
}

function Entry({ item, waiting, rows, drafts, offersAnswered, model, retryable, onRetry, onSettings, onOpen, onComplete, onPull, onRefresh }: {
  item: AssistantItemDto;
  /** A message still in line behind the reply being written. */
  waiting: boolean;
  rows: Record<string, AssistantRowDto>;
  /** The work items of the drafts the user already created. */
  drafts: ReadonlySet<string>;
  /** The offered rules and preferences the user already saved or left unsaved. */
  offersAnswered: ReadonlySet<string>;
  /** The model the assistant answers with, as the composer names it. */
  model: string | null;
  retryable: boolean;
  onRetry: () => void;
  onSettings: (section: SettingsSection) => void;
  onOpen: (target: AgendaTargetDto) => void;
  onComplete: (target: AgendaTargetDto) => Promise<void>;
  onPull: (target: AgendaTargetDto, action: PullAction, head: string | null) => Promise<void>;
  onRefresh: () => void;
}) {
  if (item.kind === 'USER') {
    return <>
      <div className="assistant-time">{clockTime(item.at)}</div>
      <div className={`agt-user${waiting ? ' is-waiting' : ''}`}><div className="agt-user__bubble" title={`Sent at ${clockTime(item.at)}`}><PickedText text={item.text} /></div></div>
      {waiting && <div className="assistant-waiting-note"><Clock size={12} aria-hidden="true" />Answers after the current reply</div>}
    </>;
  }
  if (item.kind === 'REPLY') return <div className="assistant-reply">{renderMarkdown(linkRefs(item.text, item.targets))}</div>;
  if (item.kind === 'LIST') return <AssistantList item={item} rows={rows} onOpen={onOpen} onComplete={onComplete} onPull={onPull} />;
  if (item.kind === 'DRAFT') return <DraftCard item={item} created={item.draft !== null && drafts.has(item.draft.workItemId)} onCreated={onRefresh} onOpen={onOpen} />;
  if (item.kind === 'RULE') return <RuleOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'PREFERENCE') return <PreferenceOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'STANDARDS') return <StandardsOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'SLACK') return <SlackSendCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'CALENDAR') return <CalendarOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  return (
    <div className="assistant-failure" role="status"
      title={item.notReady ? `${model ?? 'The Assistant'} answers through your Claude account. Sign in from Settings → Models.` : undefined}>
      <TriangleAlert size={14} aria-hidden="true" />
      <span>{item.text}</span>
      <span className="assistant-spacer" />
      {item.notReady && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onSettings('models')}>Open Settings</Button>}
      {retryable && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onRetry}><RotateCw size={12} aria-hidden="true" />Retry</Button>}
    </div>
  );
}

/** The results' digests and where their links go, for the reports the conversation shows inside the views. */
const Digests = createContext<{ digests: ReadonlyMap<string, ResultDigest>; host: CardHost } | null>(null);

/**
 * What a task the conversation started or sent words to raised: while its notice lasts, that notice's own card, answered or opened in
 * place; after, the durable result and its evidence remain. A task's latest report takes a reply.
 */
function Report({ item, notice, conversation, onAnswered, onOpenNotice, onClearNotice, onShow, onReply }: {
  item: AssistantItemDto;
  notice: AppNotice | undefined;
  conversation: string;
  onAnswered: (id: string) => void;
  onOpenNotice: (id: string) => void;
  onClearNotice: (id: string) => void;
  onShow: (target: AgendaTargetDto) => void;
  onReply?: (text: string, key: string) => Promise<void>;
}) {
  const shared = useContext(Digests);
  const report = item.report;
  if (report === null) return null;
  // While its notice lasts, the report is that notice's own card; the card then answers, acts and replies itself.
  if (notice !== undefined && report.outcome === null) {
    const open = () => onOpenNotice(notice.id);
    const digest = shared?.digests.get(notice.id);
    const entry = notice.id.startsWith(APPROVAL_NOTICE)
      ? <ApprovalCard notice={notice} conversation={conversation} onAnswered={() => onAnswered(notice.id)} onOpen={open} />
      : inDecision(notice) ? <NoticeCard notice={notice} digest={digest} onOpen={open} onClear={() => onClearNotice(notice.id)} />
        : shared !== null ? <ResultCard notice={notice} lane={laneOf(notice, digest)} digest={digest} host={shared.host}>
          {report.assessment !== null && <div className="assistant-card__assessment">{report.assessment}</div>}
        </ResultCard>
          : <DurableReportCard report={report} text={item.text} onOpen={() => onShow(report.target)} />;
    return <div className="assistant-work-report">{entry}</div>;
  }
  // One key per report for its offer, so a second click reaches the task once.
  return <div className="assistant-work-report"><DurableReportCard report={report} text={item.text} onOpen={() => onShow(report.target)} onReply={onReply}
    onOffer={onReply === undefined ? undefined : words => onReply(words, `offer:${item.id}`)} /></div>;
}

// Twins of AssistantCalendar.REMINDER and UNDONE: a reminder's receipt, and the one its Undo leaves.
const REMINDER_KEY = 'reminder:';
const UNDONE_KEY = 'reminder-undo:';

const ACTED: Record<AssistantReceiptDto['operation'], LucideIcon> = {
  START_TASK: Play, ANSWER_APPROVAL: ShieldCheck, ANSWER_QUESTION: MessageSquareReply, REPLY_TO_TASK: Send, OPEN: ArrowUpRight, MARK_EPIC: Flag,
  ADD_TO_EPIC: ListPlus, CREATE_WORK_ITEM: SquarePlus, CREATE_EPIC: CircleDot, ACKNOWLEDGE: CheckCheck, SNOOZE: AlarmClock,
  MAKE_AGENDA: CalendarCheck, SAVE_RULE: ScrollText, SAVE_PREFERENCE: SquareLibrary, CLOSE_PULL_REQUEST: GitPullRequestClosed, MARK_READY: GitPullRequestArrow, RERUN_CHECKS: RefreshCw,
  REQUEST_REVIEW: UserPlus, SET_LABELS: Tag, COMMENT: MessageSquare, APPROVE: CircleCheck, EDIT_PULL_REQUEST: Pencil, MERGE: GitMerge,
  REOPEN_PULL_REQUEST: GitPullRequest, MARK_DRAFT: GitPullRequestDraft, UPDATE_BRANCH: GitCompareArrows, RENAME_BRANCH: GitBranch,
  POST_FINDINGS: MessageSquarePlus, FIX_FINDINGS: Wrench, DISMISS_FINDINGS: EyeOff, SEND_INVITE: CalendarPlus, MOVE_EVENT: CalendarClock, SEND_MAIL: Mail,
  REMIND: AlarmClock,
};

/**
 * What an action did, or why it did not, on one line, with the user's own words in its tooltip; then Stop for the turn it started in a
 * task until that turn ends, Settings to the switch that is off, and Open to where it acted, or to where to settle what refused it. A
 * refusal points down at the card's buttons when they are the way to do it.
 */
function Receipt({ item, ended, onOpen, onSettings, onUndo }: {
  item: AssistantItemDto;
  /** The turn it started has ended, as a later report or receipt in the conversation says. */
  ended: boolean;
  onOpen: (receipt: AssistantReceiptDto) => void;
  onSettings: (section: SettingsSection) => void;
  /** Takes back what it did, as a reminder the Assistant set; absent once taken back. */
  onUndo?: () => void;
}) {
  const receipt = item.receipt;
  if (receipt === null) return null;
  const { target, page, turnId, outcome, fix, words, detail } = receipt;
  // A reply to a task at work waits behind its turn, which its detail says.
  const Icon = outcome === 'FAILED' ? TriangleAlert : outcome === 'REFUSED' ? Ban
    : receipt.operation === 'REPLY_TO_TASK' && detail !== null ? ListEnd : ACTED[receipt.operation];
  // Exactly what was taken as the user's: what a task was sent, or what the assistant acted on.
  const tip = [item.text, words === null ? null : `“${words}”`, detail].filter(each => each !== null).join(' · ');
  return (
    <div className={`assistant-receipt${outcome === 'DONE' ? '' : ' is-refused'}`} title={tip}>
      <Icon className="assistant-receipt__icon" size={14} aria-hidden="true" />
      <div className="assistant-receipt__text">
        <span className="assistant-receipt__lead">{item.text}</span>{detail !== null && ` · ${detail}`}{fix === 'BUTTONS' && <span aria-hidden="true"> ↓</span>}
      </div>
      {turnId !== null && !ended && <StopButton turnId={turnId} />}
      {fix === 'SETTINGS' && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onSettings('features')}>Settings</Button>}
      {(outcome === 'DONE' || fix === 'OPEN') && (target !== null || page !== null) && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onOpen(receipt)}>Open</Button>}
      {onUndo !== undefined && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onUndo}><Undo2 size={12} aria-hidden="true" />Undo</Button>}
    </div>
  );
}
