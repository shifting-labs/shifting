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
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from 'react';
import AppSidebar, { WindowBar, type AppPage } from './AppSidebar';
import AssistantPage from './assistant/AssistantPage';
import AskBar, { focusAskBar } from './assistant/AskBar';
import { SmallCards } from './assistant/SmallCard';
import TaskPills from './assistant/TaskPills';
import { conversationFromRoute, screenRef } from './assistant/model';
import BrowserRail from './BrowserRail';
import { LeaveGroup, type BrowserGroup } from './BrowserGroup';
import Toast from './Toast';
import { useResizablePane } from './useResizablePane';
import ChatsPage, { useOpenChat } from './chat/ChatsPage';
import { CHAT_ROUTE } from './chat/model';
import { placeLabel, RailPlaces, RailTools, railPlaces } from './RailPlaces';
import FindBar from './FindBar';
import { FocusBreakProvider } from './focus/FocusBreakProvider';
import { JiraTicketLayer } from './jira/JiraScreen';
import { GmailScreen } from './integrations/google';
import { useGoogle, type GoogleSubject } from '@shifting/google/renderer';
import { JIRA_CHANGED, anyJiraConnected, type JiraConnection } from './jira/contracts';
import { AskTicket, askTicket } from './jira/askTicket';
import HomePage from './home/HomePage';
import WorkPage from './home/WorkPage';
import { MyWorkWatch } from './home/useMyWork';
import { showDecide } from './home/UpFront';
import ReviewRun from './reviews/ReviewRun';
import { SHOW_GROUP_PAGE } from './browserGroups';
import TeamsPage from './teams/TeamsPage';
import { GITHUB_ACCOUNT_CHANGED } from './teams/useTeams';
import { reloadHandled } from './home/attention';
import { loadPinned } from './home/pinned';
import { openArtifact } from './artifacts/ArtifactsPage';
import { openPullRequestLink, pullRequestFromRoute, pullRequestRoute, zoomReference, ZOOM_REFERENCE, type ZoomedReference } from './githubReference';
import InAppBrowser from './InAppBrowser';
import { BesideEdge, besideFits, besideWidth, readBeside, readBesideWidth, saveBeside, useWindowWidth } from './PageBeside';
import LogoLoading from './LogoLoading';
import { navigationShortcutDirection, type NavigationMode } from './navigationHistory';
import HostingOnboarding from './hosting/HostingOnboarding';
import SetupFlow from './onboarding/SetupFlow';
import { OPEN_SETUP, SETUP_CHANGED } from './onboarding/setup';
import { AgentAvailabilityProvider, useAgentAvailability } from './agents/availability';
import { useTaskAttention } from './agents/attention';
import { TaskResultReader } from './agents/RunningTasks';
import TaskOverview from './agents/TaskOverview';
import PullsScreen from './pulls/PullsScreen';
import CalendarPage from './calendar/CalendarPage';
import { useCalendarScreen } from './calendar/offers';
import { openCalendarDay } from './calendar/report';
import RecentPage from './recent/RecentPage';
import { useScreenTimeFocus } from './resources/useScreenTimeFocus';
import RecentPalette, { scrollToWrittenText } from './recent/RecentPalette';
import { STARRED_FULL } from './starred/StarButton';
import StarredBox from './starred/StarredBox';
import { starKey } from './starred/model';
import { useStarredPages } from './starred/useStarredPages';
import { recentItemTarget } from './recent/routes';
import { noteOpened, taskIdOf } from './recent/focus';
import SettingsWindow from './settings/SettingsWindow';
import {
  isWorkspaceSection,
  readLastSection,
  rememberSection,
  settingsLocationFromRoute,
  settingsRoute,
  type SettingsSection,
} from './settings/routes';
import type { InAppBrowserState, PullRequestDto, RecentRowDto, RecentWordHitDto, SetupPreferencesDto, StarCard, WindowState, WorkspaceDto } from './types';
import { applyAttentionUpdate } from './attentionUpdates';
import { AccountPullRequestScope, PullRequestWorkspaceProvider } from './pulls/PullRequestWorkspace';
import WorkspaceIssuesScreen from './workspaces/WorkspaceIssuesScreen';
import WorkspacesPage from './workspaces/WorkspacesPage';
import WorkspaceShell from './workspaces/WorkspaceShell';
import WorkspaceBar from './workspaces/WorkspaceBar';
import WorkspaceItemLayer from './workspaces/WorkspaceItemLayer';
import { LayerCovered, LEAVE_PAGE, PageView, ZoomAsPage } from './Zoom';
import { OPEN_AS_PAGE, openFromWorkList, type PageTarget } from './workListOpening';
import { AGENDA_CHANGED } from './home/useTodayAgenda';
import type { AppNotice, NoticeSnapshot } from './notices/contracts';
import type { About } from './ContextChip';
import WorkItemsPage from './workitems/WorkItemsPage';
import { prepareAgentInput, prepareNewTaskInput } from './agents/preparedInput';
import { holdAttentionPrs, readAttentionPrs } from './home/attentionPrs';
import {
  workspaceIssueRoute,
  workspaceAgentTaskRoute,
  workspaceLocationFromRoute,
  workspacePullRequestRoute,
  workspaceReviewTaskRoute,
  workspaceRoute,
  type WorkspaceTab,
} from './workspaces/model';

type Status = 'checking' | 'needs-pat' | 'needs-setup' | 'ready';

function layerKey(layer: ZoomedReference): string {
  if (layer.kind === 'work') return `work:${layer.workspaceId}:${layer.itemId}`;
  if (layer.kind === 'task') return `task:${layer.workspaceId}:${layer.taskId}`;
  if (layer.kind === 'review') return `review:${layer.workspaceId}:${layer.reviewId}`;
  if (layer.kind === 'cherry-pick') return `cherry:${layer.workspaceId}:${layer.executionId}`;
  return layer.kind === 'jira'
    ? `jira:${layer.connectionId}/${layer.cloudId}/${layer.issueId}`
    : `${layer.kind}:${layer.workspaceId ?? (layer.kind === 'pull' && layer.accountId !== undefined ? `account:${layer.accountId}` : '')}:${layer.repo}#${layer.number}`;
}

function pageFromRoute(hash: string): AppPage {
  // Jira is a tab of My work, and a ticket's link opens it there.
  if (/^#\/(work|jira)(\?|$)/.test(hash)) return 'work';
  if (hash.startsWith('#/teams?')) return 'teams';
  if (settingsLocationFromRoute(hash) !== null) return 'settings';
  if (conversationFromRoute(hash) !== undefined) return 'assistant';
  if (CHAT_ROUTE.test(hash)) return 'chats';
  if (/^#\/reviews(\/|$)/.test(hash)) return 'reviews';
  const match = /^#\/(home|work-items|recent|calendar|pulls|workspaces|teams|gmail)$/.exec(hash);
  return match ? match[1] as AppPage : 'home';
}

const LAST_WORKSPACE = 'shifting.last-workspace';
const rememberWorkspace = (id: string) => { try { localStorage.setItem(LAST_WORKSPACE, id); } catch { /* remembering is a convenience */ } };
const lastWorkspace = () => { try { return localStorage.getItem(LAST_WORKSPACE); } catch { return null; } };

/** The column of places and web pages at the window's left. */
const RAIL_WIDTH = 40;
const TASK_COMPOSER = 'textarea[aria-label="Describe a task"]';
// A page's own composer, never one in a layer over the page or the Assistant's.
const PAGE_COMPOSER = '.app-shell .agt-compose__input';

function composer(selector: string): HTMLTextAreaElement | undefined {
  return [...document.querySelectorAll<HTMLTextAreaElement>(selector)]
    .find(input => input.checkVisibility() && !input.disabled && !input.closest('[inert]:not(.app-surfaces)'));
}

export default function App() {
  return <AgentAvailabilityProvider><SmallCards><AppContent /></SmallCards></AgentAvailabilityProvider>;
}

function AppContent() {
  const [status, setStatus] = useState<Status>('checking');
  useOpenChat();
  const [setup, setSetup] = useState<SetupPreferencesDto | null>(null);
  const [hostingConnected, setHostingConnected] = useState(false);
  const [githubConnected, setGithubConnected] = useState(false);
  const [revisitSetup, setRevisitSetup] = useState(false);
  const [startupError, setStartupError] = useState<string | null>(null);
  const availability = useAgentAvailability();
  const [page, setPage] = useState<AppPage>('home');
  // What the Calendar shows, which a message sent from it names.
  const calendarScreen = useCalendarScreen();
  useScreenTimeFocus();
  const [settingsSection, setSettingsSection] = useState<SettingsSection | null>(null);
  const [settingsWorkspaceId, setSettingsWorkspaceId] = useState<string | null>(null);
  const [settingsWorkspaces, setSettingsWorkspaces] = useState<WorkspaceDto[]>([]);
  const [workspace, setWorkspace] = useState<WorkspaceDto | null>(null);
  const [workspaceTab, setWorkspaceTab] = useState<WorkspaceTab>('home');
  const [relatedWorkspaceId, setRelatedWorkspaceId] = useState<string | null>(null);
  const [jiraConnections, setJiraConnections] = useState<JiraConnection[]>([]);
  const jiraConnected = anyJiraConnected(jiraConnections);
  const { status: googleStatus } = useGoogle(window.bridge);
  const googleConnected = (googleStatus?.accounts.length ?? 0) > 0;
  const placeFlags = useMemo(() => ({ githubConnected, jiraConnected, googleConnected }),
    [githubConnected, jiraConnected, googleConnected]);
  const [initialPr, setInitialPr] = useState<{ repo: string; number: number } | undefined>();
  const [initialWorkspacePrNumber, setInitialWorkspacePrNumber] = useState<number | null>(null);
  const [initialIssueNumber, setInitialIssueNumber] = useState<number | null>(null);
  const [sourceIssueNumber, setSourceIssueNumber] = useState<number | null>(null);
  const [initialAgentTaskId, setInitialAgentTaskId] = useState<string | null>(null);
  const [initialCherryPickId, setInitialCherryPickId] = useState<string | null>(null);
  const [initialAgentReviewId, setInitialAgentReviewId] = useState<string | null>(null);
  const [browser, setBrowser] = useState<InAppBrowserState>({ tabs: [], activeTabId: null, spaces: [{ id: 'default', name: 'Work' }], linksSpace: null });
  const [browserError, setBrowserError] = useState<string | null>(null);
  const [workListHidden, setWorkListHidden] = useState(() => {
    try { return localStorage.getItem('shifting.work-list-hidden') === 'true'; }
    catch { return false; }
  });
  const workListPane = useResizablePane(360, 240, 520);
  // Settings shows its own nav whether or not the work list is hidden; hiding it there lasts until settings closes.
  const [settingsNavHidden, setSettingsNavHidden] = useState(false);
  const toggleWorkList = useCallback(() => setWorkListHidden(value => {
    try { localStorage.setItem('shifting.work-list-hidden', String(!value)); } catch { /* preference is optional */ }
    return !value;
  }), []);
  // The column of places never widens; its foot pops its names out over the page instead, until the pointer leaves.
  const [railPeek, setRailPeek] = useState(false);
  const [notices, setNotices] = useState<AppNotice[]>([]);
  // Home's Decide tells a decision that arrives from the ones already waiting once the first read is in.
  const [noticesRead, setNoticesRead] = useState(false);
  const assistantEnabled = setup?.assistantEnabled === true;
  const assistantAvailable = assistantEnabled && availability.development;
  const browserTab = browser.tabs.find(tab => tab.id === browser.activeTabId) ?? null;
  const browserOpen = browserTab !== null;
  // Groups are spaces with a type; the column, the toolbar and Settings show them apart from the sign-in spaces.
  const browserSpaces = useMemo(() => browser.spaces.filter(space => !space.group), [browser.spaces]);
  const browserGroups = useMemo(() => browser.spaces.flatMap((space): BrowserGroup[] => {
    if (!space.group) return [];
    const tabs = browser.tabs.filter(tab => tab.spaceId === space.id && !tab.private);
    return [{ space, pages: tabs.filter(tab => tab.pinned), loose: tabs.filter(tab => !tab.pinned) }];
  }), [browser.spaces, browser.tabs]);
  const railBrowser = useMemo(() => ({ ...browser, spaces: browserSpaces }), [browser, browserSpaces]);
  const tabGroup = browserGroups.find(group => group.space.id === browserTab?.spaceId) ?? null;
  // Opening a group goes back to the page used last in it.
  const lastGroupPage = useRef<Record<string, string>>({});
  if (tabGroup && browserTab) lastGroupPage.current[tabGroup.space.id] = browserTab.id;
  const [groupNotice, setGroupNotice] = useState<{ id: string; text: string } | null>(null);
  // A page shows over the app, or beside it when chosen and both sides fit right of the rail and the work list.
  const [beside, setBeside] = useState(readBeside);
  const [wantedBesideWidth, setWantedBesideWidth] = useState(readBesideWidth);
  const room = useWindowWidth() - (page === 'settings' ? 0 : RAIL_WIDTH) - ((page === 'settings' ? settingsNavHidden : workListHidden) ? 0 : workListPane.width);
  const besideShown = browserOpen && beside && besideFits(room);
  const pageBesideWidth = besideWidth(wantedBesideWidth, room);
  /** A page over the app covers it; one beside it leaves the app live. */
  const appCovered = browserOpen && !besideShown;
  const besideNow = useRef(besideShown);
  besideNow.current = besideShown;
  const browserAction = useCallback((action: Promise<void>) => {
    setBrowserError(null);
    void action.catch(cause => setBrowserError(cause instanceof Error ? cause.message : 'Unable to update web pages.'));
  }, []);
  // A pull request link from a page or another app opens Shifting's pull request page when it can.
  useEffect(() => window.bridge.onInAppBrowserPull(({ url, tabId }) => browserAction(openPullRequestLink(url,
    () => tabId === null ? window.bridge.openInAppBrowser(url, undefined, true) : window.bridge.inAppNavigate(tabId, url, true), besideNow.current))), [browserAction]);
  // An empty group opens a New page in it, to find the first page to add.
  const openGroup = useCallback((groupId: string) => {
    const group = browserGroups.find(found => found.space.id === groupId);
    const pages = group === undefined ? [] : [...group.pages, ...group.loose];
    const page = pages.find(tab => tab.id === lastGroupPage.current[groupId]) ?? pages[0];
    setRailPeek(false);
    browserAction(page ? window.bridge.selectInAppBrowserTab(page.id) : window.bridge.newInAppBrowserPage(groupId));
  }, [browserAction, browserGroups]);
  // A Slack card's Open in Slack shows its Slack page beside the app.
  useEffect(() => {
    const show = (event: Event) => {
      const tabId = (event as CustomEvent<unknown>).detail;
      if (typeof tabId !== 'string') return;
      setBeside(true);
      saveBeside(true);
      browserAction(window.bridge.selectInAppBrowserTab(tabId));
    };
    window.addEventListener(SHOW_GROUP_PAGE, show);
    return () => window.removeEventListener(SHOW_GROUP_PAGE, show);
  }, [browserAction]);
  const backToApp = useCallback(() => {
    // The first time a group is hidden, say that its pages go on running.
    if (tabGroup && !groupLeaveTold()) {
      setGroupNotice({ id: tabGroup.space.id, text: `${tabGroup.space.name} is hidden. Its pages keep running.` });
      tellGroupLeave();
    }
    browserAction(window.bridge.hideInAppBrowser());
  }, [browserAction, tabGroup]);
  /** Issues, pull requests and Jira tickets shown over the page, the one opened last on top. */
  const [layers, setLayers] = useState<ZoomedReference[]>([]);
  // What the work list opened as the page beside it, over the route's page; navigating leaves it as it leaves layers.
  const [pageLayer, setPageLayer] = useState<PageTarget | null>(null);
  // Back first returns to the page under it, which is still the route's.
  const goBack = useCallback(() => {
    if (pageLayer !== null) {
      const close = () => setPageLayer(null);
      if (window.dispatchEvent(new CustomEvent(LEAVE_PAGE, { cancelable: true, detail: close }))) close();
    }
    else if (window.navigation.canGoBack) window.history.back();
  }, [pageLayer]);
  // Coming back from an item or a web page is when a pick may have finished: Today, Lately and Growth read again.
  const over = layers.length + (pageLayer === null ? 0 : 1) + (browserOpen ? 1 : 0);
  const wasOver = useRef(over);
  useEffect(() => {
    if (over < wasOver.current) window.dispatchEvent(new Event(AGENDA_CHANGED));
    wasOver.current = over;
  }, [over]);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [starredOpen, setStarredOpen] = useState(false);
  // A page starred while all eight slots were taken waits in the box for one to be removed.
  const [starredPending, setStarredPending] = useState<StarCard | null>(null);
  const starred = useStarredPages();
  // A null workspace is every workspace's tasks, from a page outside one.
  const [taskSwitcher, setTaskSwitcher] = useState<{ workspaceId: string | null; activeTaskId: string | null } | null>(null);
  // A task composer opened from elsewhere: Google Workspace's "Ask about this" picks the account's MCP server and names an email or event.
  const [mcpLaunch, setMcpLaunch] = useState<{ workspaceId: string; serverId: string | null; draft?: string; about?: About } | null>(null);
  const [googleWorkspaceIds, setGoogleWorkspaceIds] = useState<string[] | null>(null);
  const takeMcpLaunch = useCallback(() => setMcpLaunch(null), []);
  const [composerFocus, setComposerFocus] = useState<{ route: string; workspaceId?: string } | null>(null);
  const [pageComposerFocus, setPageComposerFocus] = useState(false);
  // The Assistant's bar with the caret or an answer, or a task pill's popover, is drawn above every page and layer, so their modals give way.
  const [askActive, setAskActive] = useState(false);
  const [pillsActive, setPillsActive] = useState(false);
  // Where a run of reviews draws its list: the left column, while it shows.
  const [runColumn, setRunColumn] = useState<HTMLElement | null>(null);
  const workspaceRef = useRef(workspace);
  const [navigation, setNavigation] = useState({ canGoBack: false, canGoForward: false });
  const [windowState, setWindowState] = useState<WindowState>({ fullScreen: false, focused: true });
  const shell = useRef<HTMLDivElement>(null);

  const updateWorkspace = useCallback((next: WorkspaceDto | null) => {
    workspaceRef.current = next;
    setWorkspace(next);
    if (next !== null) rememberWorkspace(next.id);
  }, []);

  const replaceCurrentRoute = useCallback((hash: string) => {
    if (window.location.hash === hash) return;
    window.history.replaceState(window.history.state, '', hash);
  }, []);

  const navigateTo = useCallback((hash: string, mode: NavigationMode) => {
    if (mode === 'replace') replaceCurrentRoute(hash);
    else if (window.location.hash !== hash) window.location.hash = hash;
  }, [replaceCurrentRoute]);

  // Opening the page already under a layer fires no hashchange, so what covers it closes here.
  const openPage = useCallback((hash: string) => {
    setLayers([]);
    setPageLayer(null);
    setTaskSwitcher(null);
    navigateTo(hash, 'push');
  }, [navigateTo]);

  useEffect(() => {
    const hash = window.location.hash || '#/home';
    window.history.replaceState(window.history.state, '', hash);
    const updateNavigation = () => setNavigation({ canGoBack: window.navigation.canGoBack, canGoForward: window.navigation.canGoForward });
    updateNavigation();
    window.navigation.addEventListener('currententrychange', updateNavigation);
    return () => window.navigation.removeEventListener('currententrychange', updateNavigation);
  }, []);

  const initialize = useCallback(async () => {
    setStartupError(null);
    try {
      const [hasPat, saved, accounts] = await Promise.all([
        window.bridge.hasPat(),
        window.bridge.getSetupPreferences?.() ?? Promise.resolve({ step: 'COMPLETE' as const, assistantEnabled: true }),
        window.bridge.listHostingAccounts(),
      ]);
      const connected = hasPat || accounts.some(account => account.connected);
      setHostingConnected(connected);
      setGithubConnected(hasPat);
      setSetup(saved);
      setStatus(saved.step !== 'COMPLETE' ? 'needs-setup' : connected ? 'ready' : 'needs-pat');
    }
    catch (failure) { setStartupError(failure instanceof Error ? failure.message : 'Unable to load setup.'); }
  }, []);

  useEffect(() => { void initialize(); }, [initialize]);

  // A GitHub sign-in added or removed in Settings brings Home back or takes it away without a restart.
  useEffect(() => {
    const changed = () => { void window.bridge.hasPat().then(setGithubConnected).catch(() => {}); };
    window.addEventListener(GITHUB_ACCOUNT_CHANGED, changed);
    return () => window.removeEventListener(GITHUB_ACCOUNT_CHANGED, changed);
  }, []);

  useEffect(() => {
    const changed = () => { void window.bridge.getSetupPreferences?.().then(setSetup).catch(() => {}); };
    const reopen = () => { setRevisitSetup(true); setStatus('needs-setup'); };
    window.addEventListener(SETUP_CHANGED, changed);
    window.addEventListener(OPEN_SETUP, reopen);
    return () => { window.removeEventListener(SETUP_CHANGED, changed); window.removeEventListener(OPEN_SETUP, reopen); };
  }, []);

  useEffect(() => {
    let receivedState = false;
    const stopBrowser = window.bridge.onInAppBrowserState(next => {
      receivedState = true;
      setBrowser(next);
      if (next.activeTabId !== null) {
        setPaletteOpen(false);
        setTaskSwitcher(null);
      }
    });
    void window.bridge.getInAppBrowserState().then(next => {
      if (!receivedState) setBrowser(next);
    }).catch(cause => setBrowserError(cause instanceof Error ? cause.message : 'Unable to load web pages.'));
    const stopWindowState = window.bridge.onWindowState(setWindowState);
    void window.bridge.getWindowState().then(setWindowState);
    return () => {
      receivedState = true;
      stopBrowser();
      stopWindowState();
    };
  }, []);

  // What turns or shines for as long as work runs holds still behind another app, where it would only keep the window drawing.
  useEffect(() => {
    const root = shell.current;
    if (status !== 'ready' || windowState.focused || root === null) return;
    const endless = () => root.getAnimations({ subtree: true }).filter(each => each.effect?.getComputedTiming().iterations === Infinity);
    const hold = () => endless().forEach(each => each.pause());
    hold();
    root.addEventListener('animationstart', hold);
    return () => {
      root.removeEventListener('animationstart', hold);
      endless().forEach(each => each.play());
    };
  }, [status, windowState.focused]);

  useEffect(() => {
    // A backend that cannot answer yet leaves the lists unmarked; the next mark or read fills them in.
    void reloadHandled().catch(() => {});
    void window.bridge.setPrAttentionPinned?.(loadPinned().map(item => item.key)).catch(() => {});
    // Main sends only the rows that changed; pages still receive the whole list, with unchanged rows kept as they were.
    let shown: ReadonlyMap<number, PullRequestDto> = new Map();
    let reading = 0;
    const publish = (prs: PullRequestDto[]) => {
      shown = new Map(prs.map(pr => [pr.id, pr]));
      window.dispatchEvent(new CustomEvent('shifting:pr-attention-updated', { detail: prs }));
    };
    const stopAttention = window.bridge.onPrAttentionUpdated(update => {
      const read = ++reading;
      const prs = applyAttentionUpdate(shown, update);
      if (prs !== null) {
        holdAttentionPrs(prs, update.etag);
        publish(prs);
        return;
      }
      // An update sent before this page listened, such as before a reload, is missing here: read the whole list once.
      void readAttentionPrs().then(rows => { if (read === reading) publish(rows); }).catch(() => {});
    });
    const stopNotification = window.bridge.onPrNotificationOpen(reference => {
      if (reference.repo.indexOf('/') < 1) return;
      zoomReference({ kind: 'pull', repo: reference.repo, number: reference.number, ...(reference.workspaceId === undefined ? {} : { workspaceId: reference.workspaceId }),
        ...(reference.accountId === undefined ? {} : { accountId: reference.accountId }) });
    });
    return () => { stopAttention(); stopNotification(); };
  }, []);

  useEffect(() => window.bridge.onAssistantToggle?.(open => focusAskBar(open === true)), []);

  // An alert's card is answered in Home's Decide, never in the Assistant: Home shows with nothing over it, that card first.
  useEffect(() => window.bridge.onAssistantOpenCard?.(id => {
    backToApp();
    setPaletteOpen(false);
    openPage('#/home');
    showDecide(id);
  }), [backToApp, openPage]);

  // ⌘L's box is one floating box among the others: it closes theirs and goes back to the app from a web page, as ⌘J does, and steps aside for them.
  useEffect(() => window.bridge.onStarredToggle?.(() => {
    setStarredPending(null);
    setStarredOpen(open => !open);
  }), []);
  useEffect(() => {
    const full = (event: Event) => {
      setStarredPending((event as CustomEvent<StarCard>).detail);
      setStarredOpen(true);
    };
    window.addEventListener(STARRED_FULL, full);
    return () => window.removeEventListener(STARRED_FULL, full);
  }, []);
  useEffect(() => {
    if (!starredOpen) return;
    setPaletteOpen(false);
    backToApp();
  }, [starredOpen, backToApp]);
  useEffect(() => { if (paletteOpen || browserOpen) setStarredOpen(false); }, [paletteOpen, browserOpen]);
  const openStarred = useCallback((link: ZoomedReference | string) => {
    setStarredOpen(false);
    if (typeof link === 'string') openPage(link);
    else zoomReference(link);
  }, [openPage]);

  useEffect(() => {
    let received = false;
    const show = (state: NoticeSnapshot) => { setNotices(state.notices); setNoticesRead(true); };
    const stop = window.bridge.onAppNotices?.(state => { received = true; show(state); });
    void window.bridge.readAppNotices?.().then(state => { if (!received) show(state); }).catch(() => {});
    return () => { received = true; stop?.(); };
  }, []);

  // A reminder's alert opens the Calendar on its day.
  useEffect(() => window.bridge.onCalendarOpenDay?.(openCalendarDay), []);

  useEffect(() => window.bridge.onAppNoticeOpen?.(target => {
    if (target.workItemId) {
      zoomReference({ kind: 'work', workspaceId: target.workspaceId, itemId: target.workItemId });
      return;
    }
    if (target.reviewId === null && !target.artifact) {
      zoomReference({ kind: 'task', taskId: target.taskId, workspaceId: target.workspaceId });
      return;
    }
    backToApp();
    setLayers([]);
    setPageLayer(null);
    setPaletteOpen(false);
    if (target.artifact) openArtifact(target.workspaceId, target.taskId);
    else if (target.reviewId !== null) navigateTo(workspaceReviewTaskRoute(target.workspaceId, target.reviewId), 'push');
  }), [backToApp, navigateTo]);

  useEffect(() => {
    if (status !== 'ready') return;
    let request = 0;
    const reload = () => {
      const current = ++request;
      void window.bridge.listJiraConnections().then(connections => {
        if (current === request) setJiraConnections(connections.filter(connection => connection.state === 'connected'));
      }).catch(() => {});
    };
    reload();
    window.addEventListener(JIRA_CHANGED, reload);
    window.addEventListener('focus', reload);
    return () => {
      request++;
      window.removeEventListener(JIRA_CHANGED, reload);
      window.removeEventListener('focus', reload);
    };
  }, [status]);

  useEffect(() => {
    const open = (event: Event) => {
      // A page beside the app stays; the layer opens on the app's side.
      if (!besideNow.current) backToApp();
      setPaletteOpen(false);
      const target = (event as CustomEvent<ZoomedReference>).detail;
      // A link back to the task under the layers returns to it instead of stacking a second copy on top.
      if (target.kind === 'task' && pageLayer !== null && layerKey(pageLayer) === layerKey(target)) {
        setLayers([]);
        return;
      }
      if (target.kind === 'task' && window.location.hash === workspaceAgentTaskRoute(target.workspaceId, target.taskId)) {
        setLayers([]);
        setPageLayer(null);
        return;
      }
      // A reference that is already open comes back to the top, as it was, instead of opening twice; a start, such as an Epic's Run,
      // still opens its composer.
      setLayers(current => [
        ...current.filter(layer => layerKey(layer) !== layerKey(target)),
        ((target.kind === 'jira' && target.start) || (target.kind === 'pull' && target.reviewId !== undefined)
          ? undefined : current.find(layer => layerKey(layer) === layerKey(target))) ?? target,
      ]);
    };
    const openAsPage = (event: Event) => {
      if (!besideNow.current) backToApp();
      setPaletteOpen(false);
      setLayers([]);
      setPageLayer((event as CustomEvent<PageTarget>).detail);
    };
    window.addEventListener(ZOOM_REFERENCE, open);
    window.addEventListener(OPEN_AS_PAGE, openAsPage);
    return () => {
      window.removeEventListener(ZOOM_REFERENCE, open);
      window.removeEventListener(OPEN_AS_PAGE, openAsPage);
    };
  }, [backToApp, pageLayer]);

  useEffect(() => {
    if (status !== 'ready') return;
    let request = 0;
    const leaveWorkspace = () => {
      updateWorkspace(null);
      setInitialWorkspacePrNumber(null);
      setInitialIssueNumber(null);
      setSourceIssueNumber(null);
      setInitialAgentTaskId(null);
      setInitialAgentReviewId(null);
      setInitialCherryPickId(null);
    };
    const applyRoute = () => {
      const settingsLocation = settingsLocationFromRoute(window.location.hash);
      setSettingsSection(settingsLocation?.section ?? null);
      setSettingsWorkspaceId(settingsLocation?.workspaceId ?? null);
      const workspaceLocation = workspaceLocationFromRoute(window.location.hash);
      setRelatedWorkspaceId(workspaceLocation?.relatedWorkspaceId ?? null);
      if (!workspaceLocation) {
        request++;
        leaveWorkspace();
        const pullRequest = pullRequestFromRoute(window.location.hash);
        setInitialPr(pullRequest ?? undefined);
        setPage(pullRequest ? 'pulls' : pageFromRoute(window.location.hash));
        return;
      }
      const current = ++request;
      setPage('workspaces');
      setInitialPr(undefined);
      setWorkspaceTab(workspaceLocation.tab ?? 'home');
      setInitialWorkspacePrNumber(workspaceLocation.pullRequestNumber);
      setInitialIssueNumber(workspaceLocation.issueNumber);
      setSourceIssueNumber(workspaceLocation.sourceIssueNumber ?? null);
      setInitialAgentTaskId(workspaceLocation.agentTaskId);
      setInitialAgentReviewId(workspaceLocation.reviewId ?? null);
      setInitialCherryPickId(workspaceLocation.cherryPickId ?? null);
      if (workspaceRef.current?.id === workspaceLocation.workspaceId) return;
      updateWorkspace(null);
      void window.bridge.getWorkspace(workspaceLocation.workspaceId)
        .then(summary => {
          if (request === current) updateWorkspace(summary);
        })
        .catch(() => {
          if (request === current) {
            leaveWorkspace();
            setWorkspaceTab('home');
            replaceCurrentRoute('#/workspaces');
          }
        });
    };
    const applyHistoryRoute = () => {
      // Navigating leaves every open layer; the first route of the session must not, or it
      // races the pull request a notification asked to show while the app was still starting.
      setLayers([]);
      setPageLayer(null);
      setTaskSwitcher(null);
      applyRoute();
    };
    applyRoute();
    window.addEventListener('hashchange', applyHistoryRoute);
    return () => {
      request++;
      window.removeEventListener('hashchange', applyHistoryRoute);
    };
  }, [replaceCurrentRoute, status, updateWorkspace]);

  useEffect(() => {
    if (status !== 'ready' || appCovered) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.metaKey && !event.ctrlKey && !event.altKey && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setPaletteOpen(open => !open);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [status, appCovered]);

  useEffect(() => {
    if (status !== 'ready' || appCovered) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      const direction = navigationShortcutDirection(event);
      // Inside a code editor or terminal these keys belong to it (indent, outdent).
      if (direction === 0 || (event.target instanceof Element && event.target.closest('.cm-editor, .xterm') !== null)) return;
      event.preventDefault();
      if (direction < 0) goBack();
      if (direction > 0 && window.navigation.canGoForward) window.history.forward();
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [appCovered, goBack, status]);

  const selectGlobalPullRequest = useCallback((reference: { repo: string; number: number }, mode: NavigationMode) => {
    const slash = reference.repo.indexOf('/');
    if (slash < 1) return;
    navigateTo(pullRequestRoute({
      owner: reference.repo.slice(0, slash),
      repo: reference.repo.slice(slash + 1),
      number: reference.number,
    }), mode);
  }, [navigateTo]);

  const selectWorkspacePullRequest = useCallback((number: number, mode: NavigationMode) => {
    const current = workspaceRef.current;
    if (current) navigateTo(workspacePullRequestRoute(current.id, number), mode);
  }, [navigateTo]);

  const closeLayer = (key: string) => setLayers(current => current.filter(layer => layerKey(layer) !== key));

  const selectAgentTask = useCallback((taskId: string | null, mode: NavigationMode) => {
    const current = workspaceRef.current;
    if (!current) return;
    navigateTo(taskId === null
      ? workspaceRoute(current.id, 'tasks')
      : workspaceAgentTaskRoute(current.id, taskId), mode);
  }, [navigateTo]);

  // The phone's Open on Mac lands on its task, whichever page is open.
  useEffect(() => window.bridge.onCompanionOpenTask(task => navigateTo(workspaceAgentTaskRoute(task.workspaceId, task.taskId), 'push')), [navigateTo]);

  const selectWorkspaceIssue = useCallback((number: number, mode: NavigationMode) => {
    const current = workspaceRef.current;
    if (current) navigateTo(workspaceIssueRoute(current.id, number), mode);
  }, [navigateTo]);

  const openRecentItem = async (item: Pick<RecentRowDto, 'type' | 'itemKey' | 'workspaceId' | 'htmlUrl' | 'repo' | 'number'>, textId: string | null,
    fromWorkList = false) => {
    setPaletteOpen(false);
    const connections = item.type === 'JIRA' ? await window.bridge.listJiraConnections().catch((): JiraConnection[] => []) : [];
    const target = recentItemTarget(item, connections);
    if (target === null) {
      if (item.type === 'JIRA' && item.htmlUrl) await window.bridge.openInAppBrowser(item.htmlUrl);
      return;
    }
    const taskId = fromWorkList ? taskIdOf(item) : undefined;
    if (taskId !== undefined && item.workspaceId !== null) openFromWorkList({ kind: 'task', workspaceId: item.workspaceId, taskId });
    else if (typeof target === 'string') window.location.hash = target;
    else if (fromWorkList) openFromWorkList(target);
    else zoomReference(target);
    if (item.type === 'PULL_REQUEST') scrollToWrittenText(textId);
  };
  // Whatever opens from ⌘K or a list joins the work list's Focus at once; a row already there keeps its place.
  const openRecentRow = (row: RecentRowDto, fromWorkList = false) => {
    noteOpened(row);
    void openRecentItem(row, row.textId, fromWorkList);
  };
  const openRecentWordHit = (hit: RecentWordHitDto) => {
    noteOpened({ id: hit.id, type: hit.type, itemKey: hit.itemKey, number: hit.number, title: hit.title ?? hit.sentence, repo: hit.repo, workspaceId: hit.workspaceId,
      mine: true, touchedAt: new Date().toISOString(), actedAt: new Date().toISOString(), reason: 'READ', reasonLabel: 'Opened', htmlUrl: hit.htmlUrl, subtitle: null, snippet: null, textId: hit.id, pullRequest: null });
    void openRecentItem(hit, hit.id);
  };

  // A bare `#/settings` reopens whichever page was last open.
  const settingsPage = page === 'settings' ? settingsSection ?? readLastSection() : null;
  const settingsWorkspace = settingsWorkspaces.find(candidate => candidate.id === settingsWorkspaceId)
    ?? settingsWorkspaces[0]
    ?? null;

  useEffect(() => {
    if (settingsPage === null) {
      setSettingsNavHidden(false);
      return;
    }
    rememberSection(settingsPage);
  }, [settingsPage]);

  // Settings takes the whole left side: its nav in place of the work list, and no column of places beside it.
  const inSettings = settingsPage !== null;
  const listHidden = inSettings ? settingsNavHidden : workListHidden;
  const toggleList = useCallback(() => {
    // Keep the divider where it is. Folding gives the space back to the app,
    // even when the browser's preferred width was clamped to fit.
    if (besideShown && !listHidden) setWantedBesideWidth(pageBesideWidth);
    if (inSettings) setSettingsNavHidden(value => !value);
    else toggleWorkList();
  }, [besideShown, listHidden, pageBesideWidth, inSettings, toggleWorkList]);

  const loadSettingsWorkspaces = useCallback(() => {
    void window.bridge.listWorkspaces().then(setSettingsWorkspaces).catch(() => {});
  }, []);

  useEffect(() => {
    if (page !== 'settings') return;
    loadSettingsWorkspaces();
  }, [loadSettingsWorkspaces, page]);

  const goToSettings = useCallback((section: SettingsSection, workspaceId?: string | null) => {
    window.location.hash = settingsRoute(
      section,
      isWorkspaceSection(section) ? (workspaceId ?? settingsWorkspaceId ?? settingsWorkspace?.id ?? null) : null,
    );
  }, [settingsWorkspace, settingsWorkspaceId]);

  const navigatePage = useCallback((next: AppPage) => {
    // Settings inside a workspace edits that workspace, from either the sidebar or the menu.
    if (next === 'settings' && workspace !== null) {
      setSettingsWorkspaceId(workspace.id);
      updateWorkspace(null);
      navigateTo(settingsRoute('ws-repository', workspace.id), 'push');
      return;
    }
    if (next === page && workspace === null) return;
    setPage(next);
    updateWorkspace(null);
    navigateTo(`#/${next}`, 'push');
  }, [navigateTo, page, updateWorkspace, workspace]);

  // Replaced, not pushed: a pushed redirect leaves the Home entry behind, so Back lands on it and bounces again.
  useEffect(() => {
    if (status === 'ready' && !githubConnected && page === 'home') {
      setPage('workspaces');
      replaceCurrentRoute('#/workspaces');
    }
  }, [githubConnected, page, replaceCurrentRoute, status]);

  // "Ask about this" runs in a repository workspace: the one used last, else the first. Read when Gmail or the Calendar opens.
  useEffect(() => {
    if (page !== 'gmail' && page !== 'calendar') return;
    let current = true;
    void window.bridge.listWorkspaces().then(list => { if (current) setGoogleWorkspaceIds(list.map(item => item.id)); }).catch(() => {});
    return () => { current = false; };
  }, [page]);
  const askAboutGoogle = useCallback(async (subject: GoogleSubject) => {
    const ids = await window.bridge.listWorkspaces().then(list => list.map(item => item.id)).catch((): string[] => []);
    const workspaceId = ids.find(id => id === lastWorkspace()) ?? ids[0];
    if (workspaceId === undefined) return;
    // Without its server the composer still opens with the question; Settings → MCP servers says why the server is missing.
    const server = await window.bridge.getGoogleAgentServer(subject.profile).catch(() => null);
    const name = subject.title || (subject.kind === 'mail' ? '(no subject)' : '(no title)');
    const what = subject.kind === 'mail' ? `the email "${name}" ${subject.detail} (Gmail message ${subject.id})`
      : `the event "${name}", ${subject.detail} (Google Calendar event ${subject.id})`;
    const route = workspaceRoute(workspaceId, 'tasks');
    setMcpLaunch({ workspaceId, serverId: server?.id ?? null, about: { kind: subject.kind, name, detail: subject.detail, words: `About ${what}: ` } });
    navigateTo(route, 'push');
    setComposerFocus({ route, workspaceId });
  }, [navigateTo]);

  // Ask about a web page as a task: the composer opens in the last workspace used with the question drafted.
  const startTaskWithDraft = useCallback(async (draft: string) => {
    const ids = await window.bridge.listWorkspaces().then(list => list.map(item => item.id)).catch((): string[] => []);
    const workspaceId = ids.find(id => id === lastWorkspace()) ?? ids[0];
    if (workspaceId === undefined) {
      setBrowserError('Add a workspace first to start a task.');
      return;
    }
    const route = workspaceRoute(workspaceId, 'tasks');
    setMcpLaunch({ workspaceId, serverId: null, draft });
    navigateTo(route, 'push');
    setComposerFocus({ route, workspaceId });
  }, [navigateTo]);

  // A web page attaches to the task you can see: the top layer's, the page's, or the one the route opened; with none, to a new task in the
  // workspace used last. The page menu names it before anything is taken.
  const topLayer = layers.at(-1);
  const taskLayer = topLayer?.kind === 'task' ? topLayer : pageLayer;
  const shownTask = taskLayer?.kind === 'task' ? { workspaceId: taskLayer.workspaceId, taskId: taskLayer.taskId }
    : page === 'workspaces' && workspace !== null && workspaceTab === 'tasks' && initialAgentTaskId !== null ? { workspaceId: workspace.id, taskId: initialAgentTaskId }
      : null;
  const shownTaskKey = shownTask === null ? '' : `${shownTask.workspaceId}/${shownTask.taskId}`;
  const [attachTarget, setAttachTarget] = useState<{ workspaceId: string; taskId: string | null; name: string } | null>(null);
  useEffect(() => {
    if (!browserOpen) return;
    let current = true;
    const [workspaceId, taskId] = shownTaskKey === '' ? [null, null] : shownTaskKey.split('/');
    const named = workspaceId !== null && taskId !== null
      ? window.bridge.getAgentTask(taskId, workspaceId).then(task => task.title || 'this task', () => 'this task').then(name => ({ workspaceId, taskId, name }))
      : window.bridge.listWorkspaces().then(list => {
        const last = list.find(item => item.id === lastWorkspace()) ?? list[0];
        return last === undefined ? null : { workspaceId: last.id, taskId: null, name: `a new task in ${last.monitoredOwner}/${last.monitoredRepo}` };
      }, () => null);
    void named.then(target => { if (current) setAttachTarget(target); });
    return () => { current = false; };
  }, [browserOpen, shownTaskKey]);
  const attachTargetRef = useRef(attachTarget);
  attachTargetRef.current = attachTarget;
  const attachPage = useCallback(async (kind: 'picture' | 'text') => {
    const target = attachTargetRef.current;
    if (target === null) throw new Error('Add a workspace first to attach a page to a task.');
    const { workspaceId, taskId } = target;
    if (taskId !== null) {
      if (kind === 'picture') {
        const taken = await window.bridge.attachPagePicture(taskId, workspaceId);
        if (taken !== null) prepareAgentInput(taskId, taken.line, taken.attachments);
      }
      else {
        const taken = await window.bridge.attachPageText(taskId, workspaceId);
        if (taken !== null) prepareAgentInput(taskId, taken.text);
      }
    }
    else {
      const taken = kind === 'picture'
        ? await window.bridge.attachPagePictureDraft().then(found => found && { text: found.line, images: found.attachments, pageIds: [] })
        : await window.bridge.attachPageTextDraft().then(found => found && { text: found.text, images: [], pageIds: found.pageId === undefined ? [] : [found.pageId] });
      if (taken === null) return;
      prepareNewTaskInput(workspaceId, taken);
      const route = workspaceRoute(workspaceId, 'tasks');
      navigateTo(route, 'push');
      setComposerFocus({ route, workspaceId });
    }
    // Over the app, the page steps aside so the composer shows; beside it, both stay.
    if (!besideNow.current) backToApp();
  }, [backToApp, navigateTo]);

  const openTaskComposer = useCallback((workspaceId: string | null) => {
    const activeTasks = [...document.querySelectorAll<HTMLButtonElement>('[data-task-list="active"]')]
      .find(button => button.checkVisibility() && !button.closest('[inert]:not(.app-surfaces)'));
    if (composer(TASK_COMPOSER) || activeTasks?.getAttribute('aria-selected') === 'false') {
      document.querySelector<HTMLButtonElement>('.agt-overview [aria-label="Close task switcher"]')?.click();
      if (activeTasks?.getAttribute('aria-selected') === 'false') activeTasks.click();
      setTaskSwitcher(null);
      setComposerFocus({ route: window.location.hash });
      return;
    }
    const overview = document.querySelector<HTMLButtonElement>('.agt-overview button[aria-label="New task"]');
    if (overview && taskSwitcher === null) {
      overview.click();
      setComposerFocus({ route: workspaceId === null ? window.location.hash : workspaceRoute(workspaceId, 'tasks') });
      return;
    }
    setTaskSwitcher(null);
    if (workspaceId === null) { navigatePage('workspaces'); return; }
    const route = workspaceRoute(workspaceId, 'tasks');
    setLayers([]);
    setPageLayer(null);
    navigateTo(route, 'push');
    setComposerFocus({ route, workspaceId });
  }, [navigatePage, navigateTo, taskSwitcher]);

  useEffect(() => {
    if (composerFocus === null) return;
    const focus = () => {
      if (composerFocus.workspaceId !== undefined && workspace?.id !== composerFocus.workspaceId) return;
      const input = composer(TASK_COMPOSER);
      if (window.location.hash !== composerFocus.route || !input) return;
      input.focus();
      if (document.activeElement === input) setComposerFocus(null);
    };
    const changed = () => {
      if (window.location.hash !== composerFocus.route) setComposerFocus(null);
      else focus();
    };
    focus();
    const observer = new MutationObserver(focus);
    observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['disabled', 'hidden', 'inert', 'style'] });
    window.addEventListener('hashchange', changed);
    return () => { observer.disconnect(); window.removeEventListener('hashchange', changed); };
  }, [composerFocus, workspace?.id]);

  // A page the Assistant opened is where the talk goes on: its composer takes focus as it draws, until the user clicks or types.
  useEffect(() => {
    if (!pageComposerFocus) return;
    const focus = () => {
      const active = document.activeElement;
      // From nowhere, or from a composer the page left behind hidden; whatever else holds focus keeps it.
      if (active !== null && active !== document.body && !(active.matches('.agt-compose__input') && !active.checkVisibility())) return;
      const input = composer(PAGE_COMPOSER);
      input?.focus();
      input?.setSelectionRange(input.value.length, input.value.length);
    };
    const done = () => setPageComposerFocus(false);
    focus();
    const observer = new MutationObserver(focus);
    observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['disabled', 'hidden', 'inert', 'style'] });
    window.addEventListener('keydown', done, true);
    window.addEventListener('pointerdown', done, true);
    return () => {
      observer.disconnect();
      window.removeEventListener('keydown', done, true);
      window.removeEventListener('pointerdown', done, true);
    };
  }, [pageComposerFocus]);

  // An invite to a Remote server, clicked in another app, opens Settings › Remote server, which takes it; one that launched Shifting
  // waits until the app is ready.
  const ready = status === 'ready';
  useEffect(() => {
    if (!ready) return;
    const open = () => navigateTo(settingsRoute('remote-server'), 'push');
    void window.bridge.remoteInviteWaiting?.().then(waiting => { if (waiting) open(); }).catch(() => undefined);
    return window.bridge.onRemoteInvite?.(open);
  }, [navigateTo, ready]);

  useEffect(() => window.bridge.onAppNavigation?.(shortcut => {
    if (status !== 'ready') return;
    const target = typeof shortcut === 'number' ? railPlaces(placeFlags)[shortcut - 1]?.page : shortcut;
    if (target === undefined) return;
    if (target === 'work-list') {
      toggleList();
      return;
    }
    // Native accelerators bypass dialog handlers; reference layers allow navigation, but their form dialogs do not.
    if ([...document.querySelectorAll('dialog[open], [aria-modal="true"]:not([data-navigation-layer])')].some(dialog => dialog.checkVisibility())) return;
    if (target === 'new-page') {
      browserAction(browserTab?.private ? window.bridge.newPrivateInAppBrowserPage() : window.bridge.newInAppBrowserPage(browserTab?.spaceId));
      return;
    }
    backToApp();
    setPaletteOpen(false);
    if (target === 'new-task' || target === 'switch-task') {
      const layer = layers.at(-1) ?? pageLayer ?? undefined;
      const workspaceId = layer ? ('workspaceId' in layer ? layer.workspaceId ?? null : null) : workspace?.id ?? null;
      if (target === 'new-task') openTaskComposer(workspaceId);
      else {
        const close = document.querySelector<HTMLButtonElement>('.agt-overview [aria-label="Close task switcher"]');
        if (close) close.click();
        else if (taskSwitcher !== null) setTaskSwitcher(null);
        else setTaskSwitcher({ workspaceId, activeTaskId: layer?.kind === 'task' ? layer.taskId : initialAgentTaskId });
      }
      return;
    }
    setLayers([]);
    setPageLayer(null);
    setTaskSwitcher(null);
    if (target === 'shortcuts') {
      navigateTo(settingsRoute('shortcuts'), 'push');
    }
    else navigatePage(target);
  }), [backToApp, browserAction, browserTab?.private, browserTab?.spaceId, initialAgentTaskId, layers, navigatePage, navigateTo, openTaskComposer, pageLayer, placeFlags, status, taskSwitcher, toggleList, workspace]);

  const inWorkspace = page === 'workspaces' && workspace !== null;
  // A run of reviews goes through the pull requests' own page.
  const currentPlace: AppPage | null = appCovered ? null : page === 'reviews' ? 'pulls' : page;
  const openPlace = (next: AppPage) => {
    if (appCovered) backToApp();
    // The place under a page may be the one picked, which navigates nowhere.
    setPageLayer(null);
    navigatePage(next);
  };
  const taskAttention = useTaskAttention(status === 'ready' && inWorkspace
    ? [{ id: workspace.id, name: '', repository: `${workspace.monitoredOwner}/${workspace.monitoredRepo}` }] : []);
  const tasksWaiting = Object.values(taskAttention.activity).filter(activity => activity.pendingApproval != null).length;
  const visibleLayer = topLayer ?? pageLayer ?? undefined;
  const onScreen = page === 'calendar' && visibleLayer === undefined ? calendarScreen
    : screenRef(visibleLayer, window.location.hash, inWorkspace ? `${workspace.monitoredOwner}/${workspace.monitoredRepo}` : null);
  const workScreen = visibleLayer?.kind === 'review' ? `review:${visibleLayer.reviewId}`
    : visibleLayer?.kind === 'cherry-pick' ? `cherry:${visibleLayer.executionId}`
    : visibleLayer === undefined && initialCherryPickId !== null ? `cherry:${initialCherryPickId}` : onScreen;

  if (status !== 'ready') {
    if (status === 'needs-setup' && setup !== null) return <SetupFlow initial={setup} connected={hostingConnected} revisit={revisitSetup}
      onSaved={setSetup} onConnected={() => setHostingConnected(true)} onFinish={() => {
        setRevisitSetup(false);
        void initialize();
        void availability.refresh();
      }} />;
    return (
      <div className="app-shell">
        <main className="app-content">
          {startupError !== null ? <div className="app-startup">
            <div className="setup-error" role="alert">{startupError}
              <button className="sh-button" type="button" onClick={() => { void initialize(); }}>Try again</button>
            </div>
          </div>
            : status === 'checking' ? <div className="app-startup"><LogoLoading /></div> : <HostingOnboarding onSaved={() => { void initialize(); }} />}
        </main>
      </div>
    );
  }

  // The server and capabilities a zoomed request's workspace selects.
  const workspacePresentation = (workspaceId: string) => {
    const found = workspace?.id === workspaceId ? workspace : settingsWorkspaces.find(item => item.id === workspaceId);
    return { server: found?.hostingServer, capabilities: found?.capabilities };
  };

  const openPr = (owner: string, repo: string, number?: number) => {
    if (number !== undefined) {
      zoomReference({ kind: 'pull', repo: `${owner}/${repo}`, number });
      return;
    }
    setInitialPr(undefined);
    updateWorkspace(null);
    setPage('pulls');
    window.location.hash = '#/pulls';
  };

  const openWorkspace = (workspaceId: string) => {
    window.location.hash = workspaceRoute(workspaceId);
  };

  /** Leaves whatever is over the app, a web page included, for a route. */
  const openRoute = (hash: string) => {
    if (appCovered) backToApp();
    openPage(hash);
  };

  const layersCovered = appCovered || askActive || pillsActive;
  // Only the tasks tab swaps its whole page for a route-owned task, so clicking that tab with
  // one open returns to the task list instead of doing nothing.
  const taskPageOpen = workspaceTab === 'tasks'
    && (initialAgentTaskId !== null || initialAgentReviewId !== null || sourceIssueNumber !== null);
  const selectWorkspaceTab = (next: WorkspaceTab) => {
    if (next === workspaceTab && !taskPageOpen && relatedWorkspaceId === null) return;
    setWorkspaceTab(next);
    setInitialWorkspacePrNumber(null);
    setInitialIssueNumber(null);
    setSourceIssueNumber(null);
    if (workspace) {
      window.location.hash = workspaceRoute(workspace.id, next);
    }
  };

  // One view per reference, whether it opens as a card in the stack or as the page beside the work list.
  const layerView = (layer: ZoomedReference, onClose: () => void) => <>
    {layer.kind === 'pull' && (
      <AccountPullRequestScope accountId={layer.workspaceId === undefined ? layer.accountId : undefined}>
      <PullsScreen
        initialPr={layer}
        initialReviewId={layer.reviewId}
        repositoryScope={layer.workspaceId === undefined
          ? undefined
          : { workspaceId: layer.workspaceId, repository: layer.repo, ...workspacePresentation(layer.workspaceId) }}
        browserOpen={appCovered}
        onClose={onClose}
      />
      </AccountPullRequestScope>
    )}
    {layer.kind === 'issue' && (
      <PullRequestWorkspaceProvider workspaceId={layer.workspaceId} repository={layer.repo}
        server={workspacePresentation(layer.workspaceId).server}>
      <WorkspaceIssuesScreen
        workspaceId={layer.workspaceId}
        repository={layer.repo}
        initialIssueNumber={layer.number}
        onClose={onClose}
      />
      </PullRequestWorkspaceProvider>
    )}
    {(layer.kind === 'work' || layer.kind === 'task' || layer.kind === 'review' || layer.kind === 'cherry-pick') && <WorkspaceItemLayer target={layer} onClose={onClose} />}
    {layer.kind === 'jira' && <JiraTicketLayer key={layer.browserNotes?.replyId} location={layer} start={layer.start} draft={layer.draft} replaces={layer.replaces} send={layer.send}
      browserNotes={layer.browserNotes} onClose={onClose} />}
  </>;

  return (
    <FocusBreakProvider>
    <div ref={shell} className={`browser-workspace${browserOpen ? ' is-browsing' : ''}${besideShown ? ' is-beside' : ''}${listHidden ? ' is-banded' : ''}${windowState.fullScreen ? ' is-full-screen' : ''}${windowState.focused ? '' : ' is-inactive'}`} style={{
      '--browser-rail-width': inSettings ? '0px' : `${RAIL_WIDTH}px`,
      '--page-beside-width': `${besideShown ? pageBesideWidth : 0}px`,
      '--work-list-width': listHidden ? '0px' : `${workListPane.width}px`,
    } as CSSProperties}>
      {!inSettings && <BrowserRail state={railBrowser} groups={browserGroups} onOpenGroup={openGroup}
        onGroupBeside={groupId => { setBeside(true); saveBeside(true); openGroup(groupId); }} onGroupError={setBrowserError}
        peek={railPeek} onPeek={setRailPeek} error={browserError}
        places={<RailPlaces current={currentPlace} onNavigate={openPlace} githubConnected={githubConnected} jiraConnected={jiraConnected}
          googleConnected={googleConnected} />}
        tools={<RailTools current={currentPlace} onNavigate={openPlace} githubConnected={githubConnected} />}
        onNewPage={space => browserAction(window.bridge.newInAppBrowserPage(space))}
        onClosePrivate={() => browserAction(window.bridge.closePrivateInAppBrowserPages())}
        onSelect={id => browserAction(window.bridge.selectInAppBrowserTab(id))}
        onPageMenu={id => browserAction(window.bridge.showInAppTabMenu(id))}
        onClose={id => browserAction(window.bridge.closeInAppBrowserTab(id))}
        onRename={(id, name) => browserAction(window.bridge.renameInAppBrowserTab(id, name))}
        onMove={(id, before, pinned) => browserAction(window.bridge.moveInAppBrowserTab(id, before, pinned))}
        onMoveToGroup={(id, groupId) => browserAction(window.bridge.movePageToGroup(id, groupId))}
        onMute={(id, muted) => browserAction(window.bridge.muteInAppBrowserTab(id, muted))} />}
      <div className="app-surfaces">
      {windowState.focused && !layersCovered && !paletteOpen && !starredOpen && taskSwitcher === null &&
        <TaskResultReader layer={visibleLayer} />}
    <PageView.Provider value={layerView}>
    <LayerCovered.Provider value={layersCovered || layers.length > 0}>
    <div className="app-shell">
        {/* A web page over the app sits beside the work list; a row picked there brings the app back first. */}
        {!listHidden && <div style={{ display: 'contents' }} onClickCapture={event => {
          if (appCovered && (event.target as Element).closest('.app-sidebar__item, .setw-menu-item, .slate-witem-main, .slate-wchip')) backToApp();
          // A row opens its own page in place of one opened from the list, even the route's page under it, which navigates nowhere.
          if ((event.target as Element).closest('.slate-witem-main, .slate-wchip')) {
            setLayers([]);
            setPageLayer(null);
          }
        }}><AppSidebar
          pane={workListPane}
          settings={settingsPage === null ? undefined : {
            section: settingsPage,
            github: githubConnected,
            workspaces: settingsWorkspaces,
            workspaceId: settingsWorkspace?.id ?? null,
            onSection: goToSettings,
            onWorkspace: id => { setSettingsWorkspaceId(id); goToSettings(settingsPage, id); },
            onExit: () => { window.location.hash = '#/home'; },
          }}
          workspace={inWorkspace ? workspace : null}
          run={page === 'reviews' ? setRunColumn : undefined}
          shown={workScreen}
          onOpenRecent={row => { if (appCovered) backToApp(); openRecentRow(row, true); }}
        /></div>}
        <LayerCovered.Provider value={layersCovered || visibleLayer !== undefined}>
        <main className="app-content" inert={appCovered || visibleLayer !== undefined}>
          {page === 'work' && <WorkPage github={githubConnected} />}
          {githubConnected && page !== 'home' && page !== 'work' && <MyWorkWatch />}
          {githubConnected && page === 'home' && (
            <HomePage
              assistantChat={assistantAvailable}
              notices={noticesRead ? notices : null}
              onSelectRepo={openPr}
            />
          )}
          {page === 'work-items' && <WorkItemsPage workspace={null} />}
          <RecentPage active={page === 'recent'} onOpenRow={row => openRecentRow(row)} />
          {page === 'calendar' && <CalendarPage assistantOn={assistantAvailable} />}
          {page === 'gmail' && <GmailScreen askAbout={askAboutGoogle} askBlocked={googleWorkspaceIds?.length === 0 ? 'Add a workspace first' : undefined} />}
          {page === 'teams' && <TeamsPage />}
          {page === 'chats' && <ChatsPage />}
          {page === 'assistant' && <AssistantPage notices={notices} chatEnabled={assistantAvailable} />}
          {page === 'reviews' && <ReviewRun notices={notices} prepares={assistantEnabled && availability.review} column={runColumn} onOpen={openRoute} />}
          {page === 'pulls' && (
            <PullsScreen
              initialPr={initialPr}
              browserOpen={appCovered}
              onSelectPullRequest={selectGlobalPullRequest}
            />
          )}
          {page === 'workspaces' && workspace === null && (
            <WorkspacesPage
              defaultProvider={githubConnected ? 'GITHUB' : 'GITLAB'}
              onOpen={openWorkspace}
            />
          )}
          {inWorkspace && workspace !== null && (
            <div className="ws-frame">
            <WorkspaceBar workspace={workspace} tab={workspaceTab} relatedWorkspaceId={relatedWorkspaceId} tasksWaiting={tasksWaiting}
              onSelectTab={selectWorkspaceTab} />
            <div className="ws-frame__body">
            <WorkspaceShell
              key={workspace.id}
              workspace={workspace}
              taskAttention={taskAttention}
              tab={workspaceTab}
              relatedWorkspaceId={relatedWorkspaceId}
              onSelectTab={selectWorkspaceTab}
              onWorkspaceChanged={updateWorkspace}
              initialPullRequestNumber={initialWorkspacePrNumber}
              initialIssueNumber={initialIssueNumber}
              sourceIssueNumber={sourceIssueNumber}
              initialAgentTaskId={initialAgentTaskId}
              initialAgentReviewId={initialAgentReviewId}
              initialCherryPickId={initialCherryPickId}
              mcpServerId={mcpLaunch?.workspaceId === workspace.id ? mcpLaunch.serverId ?? undefined : undefined}
              mcpDraft={mcpLaunch?.workspaceId === workspace.id ? mcpLaunch.draft : undefined}
              mcpAbout={mcpLaunch?.workspaceId === workspace.id ? mcpLaunch.about : undefined}
              onMcpLaunchTaken={takeMcpLaunch}
              browserOpen={appCovered}
              onSelectPullRequest={selectWorkspacePullRequest}
              onSelectAgentTask={selectAgentTask}
              onSelectIssue={selectWorkspaceIssue}
            />
            </div>
            </div>
          )}
          {settingsPage !== null && (
          <SettingsWindow
            section={settingsPage}
            workspace={settingsWorkspace} workspaces={settingsWorkspaces}
            onWorkspacesChanged={() => { setSettingsWorkspaceId(null); loadSettingsWorkspaces(); }}
          />
        )}
      </main>
      </LayerCovered.Provider>
      {pageLayer !== null && <ZoomAsPage.Provider value>
        <div key={layerKey(pageLayer)} style={{ display: 'contents' }} inert={appCovered || layers.length > 0}>{layerView(pageLayer, () => setPageLayer(null))}</div>
      </ZoomAsPage.Provider>}
    </div>
    </LayerCovered.Provider>
      {layers.map((layer, index) => {
        const key = layerKey(layer);
        const covered = index < layers.length - 1;
        return (
          <LayerCovered.Provider key={key} value={layersCovered || covered}>
            <div style={{ display: 'contents' }} inert={covered || appCovered}>
              {layerView(layer, () => closeLayer(key))}
            </div>
          </LayerCovered.Provider>
        );
      })}
      </PageView.Provider>
      {starredOpen && starred !== null && status === 'ready' && (
        <StarredBox key={starredPending === null ? 'starred' : starKey(starredPending.target)} list={starred} pending={starredPending} onOpen={openStarred}
          onClose={() => { setStarredOpen(false); setStarredPending(null); }} />
      )}
      {paletteOpen && (
        <RecentPalette
          onClose={() => setPaletteOpen(false)}
          onOpenRow={row => openRecentRow(row)}
          onOpenWordHit={openRecentWordHit}
        />
      )}
      {!appCovered && <FindBar />}
      {taskSwitcher !== null && !appCovered && <TaskOverview workspaceId={taskSwitcher.workspaceId} activeTaskId={taskSwitcher.activeTaskId}
        onOpenTask={(taskId, workspaceId) => {
          setTaskSwitcher(null);
          setLayers([]);
          setPageLayer(null);
          navigateTo(workspaceAgentTaskRoute(workspaceId, taskId), 'push');
        }}
        onNewTask={() => openTaskComposer(taskSwitcher.workspaceId)} onDismiss={() => setTaskSwitcher(null)} />}
      </div>
      {status === 'ready' && !inSettings && (
        <div className="ask-dock">
          <AskBar chatEnabled={assistantAvailable} onScreen={onScreen} notices={notices} onLeaveWebPage={backToApp} onPage={openPage}
            onOpened={() => setPageComposerFocus(true)} onActive={setAskActive} />
          <TaskPills notices={notices} onActive={setPillsActive} />
        </div>
      )}
      {besideShown && <BesideEdge width={pageBesideWidth} room={room} onWidth={setWantedBesideWidth} />}
      <LeaveGroup groups={browserGroups} shown={tabGroup?.space.id ?? null} onBack={openGroup} onError={setBrowserError} />
      {browserTab && <AskTicket value={askTicket(browserTab, jiraConnections)}>
        <InAppBrowser tab={browserTab} group={tabGroup} tabs={browser.tabs} spaces={browserSpaces} railPeek={railPeek && !inSettings} beside={besideShown}
          besideFits={besideFits(room)} onBeside={on => { setBeside(on); saveBeside(on); }}
          error={browserError} onError={setBrowserError} onBack={backToApp}
          backTo={placeLabel(page, placeFlags)} groups={browserGroups} onOpenGroup={openGroup}
          assistantOn={assistantEnabled} onStartTask={draft => void startTaskWithDraft(draft)}
          attachTo={attachTarget?.name ?? null} onAttach={attachPage} />
      </AskTicket>}
      {/* After the web page: Electron takes window drag areas in page order, not by what is drawn on top, so the page's toolbar, a drag
          area under the row, would turn clicks on the row's buttons into window drags. */}
      <WindowBar fullScreen={windowState.fullScreen} settings={inSettings} folded={listHidden} onToggleWorkList={toggleList} canGoBack={navigation.canGoBack || pageLayer !== null} canGoForward={navigation.canGoForward}
        onBack={goBack} onForward={() => window.history.forward()} />
      {groupNotice && <Toast key={groupNotice.id} text={groupNotice.text} actionLabel="Show" durationMs={8000}
        onUndo={() => { setGroupNotice(null); openGroup(groupNotice.id); }} onDismiss={() => setGroupNotice(null)} />}
    </div>
    </FocusBreakProvider>
  );
}

const GROUP_LEAVE_KEY = 'shifting.group-leave-told';

function groupLeaveTold(): boolean {
  try { return localStorage.getItem(GROUP_LEAVE_KEY) === '1'; }
  catch { return true; }
}

function tellGroupLeave(): void {
  try { localStorage.setItem(GROUP_LEAVE_KEY, '1'); }
  catch { /* said again next time */ }
}
