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
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppWindow, ArrowLeft, ArrowRight, Check, ChevronLeft, Columns2, Ellipsis, EyeOff, Globe, KeyRound, Link, Maximize2, Minimize2, Pin, RotateCw, Sparkles, Star, X } from 'lucide-react';
import { readBrowserDisplayMode } from './browserPreferences';
import type { BrowserSpace, InAppBrowserTab } from './types';
import { SpaceTile } from './BrowserTiles';
import NewWebPage from './NewWebPage';
import WebHistory from './WebHistory';
import WebAddressForm from './WebAddressForm';
import FindBar from './FindBar';
import PageMenu from './PageMenu';
import { PermissionBar, SiteButton, SitePanel } from './SitePanel';
import { FillList, PasswordBar, PasswordWarningBar } from './WebPasswords';
import { PASSWORDS_ROUTE } from './settings/PasswordsPages';
import { settingsRoute } from './settings/routes';
import WebBookmarksPage, { BookmarkBox } from './WebBookmarks';
import { useAppOverPage } from './PageBeside';
import { CertificateWarning, PasskeyPicker, SiteSignIn } from './PageDialogs';
import AskColumn, { ASK_MIN_WIDTH, PAGE_MIN_WIDTH, clampAskWidth, readAskWidth } from './AskColumn';
import { DownloadsButton, DownloadsPanel, useWebDownloads } from './WebDownloads';
import { zoomLabel } from './zoomSteps';
import { useFocusBreakSurface } from './focus/background';
import PictureArea, { type Area, type HeldPicture } from './PictureArea';
import { AddPageButton, GroupRail, TypeChip, type BrowserGroup } from './BrowserGroup';

type Props = {
  tab: InAppBrowserTab;
  /** The group the page is in: its tabs take the address bar's place. */
  group?: BrowserGroup | null;
  /** Every page, for the address bar's suggestions. */
  tabs: InAppBrowserTab[];
  spaces: BrowserSpace[];
  /** The column of places is popped out over the page, so the live page gives way to its picture. */
  railPeek: boolean;
  /** The page shows beside the app, which stays live on its left; otherwise it shows over the app. */
  beside: boolean;
  /** The window is wide enough for the page beside the app. */
  besideFits: boolean;
  onBeside: (beside: boolean) => void;
  error: string | null;
  onError: (message: string | null) => void;
  onBack: () => void;
  /** The place under the page, which the way back names: Pull requests, say. */
  backTo?: string;
  /** Every group, for the web home, and how one opens. */
  groups?: BrowserGroup[];
  onOpenGroup?: (id: string) => void;
  /** Whether the Assistant is on, which answers Ask. */
  assistantOn: boolean;
  /** Starts a task with this text drafted, from an answer in Ask. */
  onStartTask: (draft: string) => void;
  /** The task an attached page goes to, as the page menu names it; null, or left out, with nowhere to attach it. */
  attachTo?: string | null;
  /** Hands what the page attached, held in main, to that task's composer. */
  onAttach?: (kind: 'picture' | 'text') => Promise<void>;
};

function CopyLink({ url }: { url: string }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = setTimeout(() => setCopied(false), 1_500);
    return () => clearTimeout(timer);
  }, [copied]);
  return <button type="button" className="web-address__tool" aria-label={copied ? 'Link copied' : 'Copy link'} title="Copy link (⇧⌘C)"
    onClick={() => void navigator.clipboard.writeText(url).then(() => setCopied(true), () => {})}>
    {copied ? <Check size={14} /> : <Link size={14} />}
  </button>;
}

function coveredByModal(slot: HTMLElement | null): boolean {
  const browser = slot?.closest('.inapp-browser');
  return [...document.querySelectorAll('dialog:modal, [aria-modal="true"]:not(dialog):not([data-navigation-layer])')]
    .some(dialog => !dialog.contains(slot) && !browser?.contains(dialog) && dialog.checkVisibility());
}

export default function InAppBrowser({ tab, group = null, tabs, spaces, railPeek, beside, besideFits, onBeside, error, onError, onBack, backTo = 'Shifting', groups = [], onOpenGroup, assistantOn, onStartTask, attachTo = null, onAttach = async () => {} }: Props) {
  // One space needs no mark; with more, the page's own sign-ins are worth knowing.
  const space = spaces.length > 1 ? spaces.find(other => other.id === tab.spaceId) : undefined;
  useFocusBreakSurface(JSON.stringify([tab.id, tab.url, tab.loading]));
  const [displayMode, setDisplayMode] = useState(readBrowserDisplayMode);
  const zoomed = displayMode === 'zoom' && !beside;
  const overlayRef = useRef<HTMLDivElement>(null);
  /** Beside the app, ⌘F, ⌘[, ⌘] and ⇧⌘A belong to the side that has focus. */
  const pageHasFocus = useCallback(() => !beside || overlayRef.current?.contains(document.activeElement) === true, [beside]);
  useEffect(() => {
    const tell = () => void window.bridge.setInAppBrowserAppFocus(!pageHasFocus()).catch(() => {});
    tell();
    if (!beside) return;
    document.addEventListener('focusin', tell);
    return () => {
      document.removeEventListener('focusin', tell);
      void window.bridge.setInAppBrowserAppFocus(false).catch(() => {});
    };
  }, [beside, pageHasFocus]);
  const slotRef = useRef<HTMLDivElement>(null);
  const keepDomFocus = useRef<string | null>(null);
  const [menu, setMenu] = useState(false);
  // A picture of the page, shown while a panel covers it: the live page draws above everything Shifting draws.
  const [frozen, setFrozen] = useState<string | null>(null);
  const frozenRef = useRef(frozen);
  frozenRef.current = frozen;
  const [findRequest, setFindRequest] = useState(0);
  const isFrozen = frozen !== null;
  const tabId = tab.id;
  const pageError = tab.error;
  const run = useCallback((action: Promise<void>) => {
    onError(null);
    void action.catch(cause => onError(cause instanceof Error ? cause.message : 'Unable to update this page.'));
  }, [onError]);
  const [suggesting, setSuggesting] = useState(false);
  const downloads = useWebDownloads();
  const [downloadsOpen, setDownloadsOpen] = useState(false);
  const [siteOpen, setSiteOpen] = useState(false);
  const [fillOpen, setFillOpen] = useState(false);
  const [markOpen, setMarkOpen] = useState(false);
  const [railMenu, setRailMenu] = useState<string | null>(null);
  const [railRemoving, setRailRemoving] = useState<InAppBrowserTab | null>(null);
  const [typeOpen, setTypeOpen] = useState(false);
  // Ask is a column beside the page, so it covers nothing; it stays open from page to page.
  const [askOpen, setAskOpen] = useState(false);
  const [askQuote, setAskQuote] = useState<{ text: string } | null>(null);
  const [askWidth, setAskWidth] = useState(readAskWidth);
  const bodyRef = useRef<HTMLDivElement>(null);
  const [bodyWidth, setBodyWidth] = useState(0);
  // Too narrow for the page and Ask side by side: Ask takes the page area, and the page view comes off until it closes.
  // A private page has no Ask: its conversation would be kept.
  const askShown = askOpen && !tab.private;
  const takeover = askShown && bodyWidth > 0 && bodyWidth < PAGE_MIN_WIDTH + ASK_MIN_WIDTH;
  const takeoverRef = useRef(takeover);
  takeoverRef.current = takeover;
  const shownAskWidth = bodyWidth > 0 ? clampAskWidth(Math.min(askWidth, bodyWidth - PAGE_MIN_WIDTH)) : askWidth;
  const openAsk = useCallback((quote?: string) => {
    setAskOpen(true);
    if (quote !== undefined) setAskQuote({ text: quote });
    else void window.bridge.getPageSelection(tabId).catch(() => '').then(text => setAskQuote({ text }));
  }, [tabId]);
  const toggleAsk = useCallback(() => {
    if (askOpen) setAskOpen(false);
    else if (!tab.private) openAsk();
  }, [askOpen, openAsk, tab.private]);
  const closeFill = useCallback(() => setFillOpen(false), []);
  const closeMark = useCallback(() => setMarkOpen(false), []);
  const closeSite = useCallback(() => setSiteOpen(false), []);
  const closeDownloads = useCallback(() => setDownloadsOpen(false), []);
  const browserSettings = () => { onBack(); window.location.hash = settingsRoute('browser'); };
  // Closing a page opened in a group stays in the group, on another of its pages, rather than leaving it.
  const closePage = async () => {
    const next = group === null ? undefined : [...group.pages, ...group.loose].find(other => other.id !== tab.id);
    if (next !== undefined) await window.bridge.selectInAppBrowserTab(next.id);
    await window.bridge.closeInAppBrowserTab(tab.id);
  };
  const closeMenu = useCallback(() => setMenu(false), []);
  // Attaching to a task: the page holds still as a picture while the user picks the part to attach.
  const [picking, setPicking] = useState<HeldPicture | null>(null);
  const pickingRef = useRef(picking);
  pickingRef.current = picking;
  const stopPicking = useCallback(() => {
    setPicking(null);
    void window.bridge.dropInAppPicture().catch(() => {});
  }, []);
  const attachPicture = useCallback(() => {
    if (attachTo === null) onError('Add a workspace first to attach a page to a task.');
    else run(window.bridge.holdInAppPicture(tabId).then(setPicking));
  }, [attachTo, onError, run, tabId]);
  const attachText = useCallback(() => {
    if (attachTo === null) onError('Add a workspace first to attach a page to a task.');
    else run(window.bridge.readInAppPageText(tabId).then(() => onAttach('text')));
  }, [attachTo, onAttach, onError, run, tabId]);
  const attachArea = (area: Area) => run(window.bridge.pictureInAppArea(tabId, area).then(() => {
    setPicking(null);
    return onAttach('picture');
  }));
  useEffect(() => window.bridge.onInAppBrowserAttach(attach => {
    if (attach.tabId !== tabId) return;
    if (attach.kind === 'picture') attachPicture();
    else attachText();
  }), [tabId, attachPicture, attachText]);
  useEffect(() => {
    closeMenu(); closeSite(); closeFill(); closeMark();
    if (pickingRef.current !== null) stopPicking();
  }, [tabId, closeMenu, closeSite, closeFill, closeMark, stopPicking]);
  useEffect(() => window.bridge.onInAppBrowserAsk(ask => {
    if (ask.tabId !== tabId) return;
    if (ask.toggle) toggleAsk();
    else openAsk(ask.link ?? ask.quote);
  }), [tabId, toggleAsk, openAsk]);
  useEffect(() => {
    const body = bodyRef.current;
    if (!body) return;
    const observer = new ResizeObserver(() => setBodyWidth(body.getBoundingClientRect().width));
    observer.observe(body);
    return () => observer.disconnect();
  }, []);
  // ⇧⌘A in Shifting's own window; in the page, main sends it as an ask that toggles.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (!event.metaKey || !event.shiftKey || event.altKey || event.ctrlKey || event.code !== 'KeyA' || !pageHasFocus()) return;
      event.preventDefault();
      toggleAsk();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [toggleAsk, pageHasFocus]);
  useEffect(() => window.bridge.onInAppBrowserFill(id => { if (id === tabId) setFillOpen(true); }), [tabId]);
  useEffect(() => window.bridge.onInAppBrowserBookmark(id => { if (id === tabId) setMarkOpen(true); }), [tabId]);
  const appOver = useAppOverPage(beside, slotRef);
  const covered = menu || suggesting || downloadsOpen || siteOpen || fillOpen || markOpen || railMenu !== null || railRemoving !== null || typeOpen || railPeek || appOver || picking !== null
    || Boolean(tab.passkeyPick) || Boolean(tab.loginPrompt);
  useEffect(() => {
    if (!covered) {
      setFrozen(null);
      return;
    }
    let current = true;
    void window.bridge.captureInAppPage(tabId).catch((): null => null).then(picture => { if (current) setFrozen(picture ?? ''); });
    return () => { current = false; };
  }, [covered, tabId]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      // While picking part of the page, Escape cancels the picking instead.
      if (event.key === 'Escape' && !event.defaultPrevented && pickingRef.current === null && !coveredByModal(slotRef.current)) {
        event.preventDefault();
        onBack();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onBack]);

  useEffect(() => {
    const slot = slotRef.current;
    if (!slot || !tabId) return;
    const bounds = () => {
      const rect = slot.getBoundingClientRect();
      return { x: rect.x, y: rect.y, width: rect.width, height: rect.height };
    };
    const report = (cause: unknown) => onError(cause instanceof Error ? cause.message : 'Unable to display this page.');
    const entrance = () => [...document.querySelectorAll('[data-focus-break-entrance]')].find(entrance => entrance.checkVisibility());
    const isObscured = () => frozenRef.current !== null || takeoverRef.current || coveredByModal(slot) || entrance() !== undefined;
    let mounted = false;
    let obscured = false;
    let focusBeforeDetach: Element | null = null;
    const isDomChoice = (focused: EventTarget | null, entering: Element) => focused instanceof HTMLElement
      && focused !== document.body && focused !== document.documentElement && !entering.contains(focused);
    const push = () => {
      // Native pages sit above DOM content, including the companion's nonmodal entrance.
      obscured = isObscured();
      if (obscured) {
        if (mounted) {
          const entering = entrance();
          focusBeforeDetach = document.activeElement;
          if (entering && document.hasFocus() && isDomChoice(focusBeforeDetach, entering)) keepDomFocus.current = tabId;
          void window.bridge.unmountInAppBrowser(tabId).catch(report);
        }
        mounted = false;
        return;
      }
      void (mounted ? window.bridge.setInAppBrowserBounds(tabId, bounds()) : window.bridge.mountInAppBrowser(tabId, bounds(), keepDomFocus.current !== tabId)).catch(report);
      keepDomFocus.current = null;
      focusBeforeDetach = null;
      mounted = true;
    };
    const focus = (event: FocusEvent) => {
      const entering = entrance();
      // Detaching native content itself reactivates the app's last DOM focus; only a new choice overrides it.
      if (event.isTrusted && entering && event.target !== focusBeforeDetach && isDomChoice(event.target, entering)) keepDomFocus.current = tabId;
    };
    const observer = new ResizeObserver(push);
    observer.observe(slot);
    const dialogs = new MutationObserver(() => { if (isObscured() !== obscured) push(); });
    dialogs.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'hidden', 'open', 'style', 'aria-modal', 'data-focus-break-entrance'] });
    window.addEventListener('resize', push);
    document.addEventListener('focusin', focus);
    push();
    return () => {
      observer.disconnect();
      dialogs.disconnect();
      window.removeEventListener('resize', push);
      document.removeEventListener('focusin', focus);
      // Detach the native surface; its live page belongs to the tab, not this component.
      void window.bridge.unmountInAppBrowser(tabId).catch(() => {});
    };
  }, [tabId, pageError, displayMode, onError, isFrozen, takeover]);

  return (
    <div ref={overlayRef} className={`inapp-browser-overlay${zoomed ? ' is-zoomed' : ''}${beside ? ' is-beside' : ''}`}>
      {zoomed && <button type="button" className="inapp-browser__backdrop" aria-label="Back to Shifting" onClick={onBack} />}
    <section className="inapp-browser" role="dialog" aria-label={tab.title || 'Web browser'}>
      <div className="inapp-browser__toolbar">
        <button type="button" className="inapp-browser__back-to-app" onClick={onBack} aria-label={`Back to ${backTo}`}
          title={`Back to ${backTo} (Esc). ${group === null ? 'Your pages stay open.' : `${group.space.name} keeps running.`}`}>
          <ChevronLeft size={16} aria-hidden="true" /><span className="inapp-browser__label">{backTo}</span>
        </button>
        <div className="inapp-browser__nav" role="group" aria-label="In-app browser navigation">
          <button type="button" className="inapp-browser__nav-btn" onClick={() => run(window.bridge.inAppGoBack(tab.id))}
            disabled={!tab.canGoBack} title="Back" aria-label="Back"><ArrowLeft size={16} /></button>
          <button type="button" className="inapp-browser__nav-btn" onClick={() => run(window.bridge.inAppGoForward(tab.id))}
            disabled={!tab.canGoForward} title="Forward" aria-label="Forward"><ArrowRight size={16} /></button>
          {tab.loading
            ? <button type="button" className="inapp-browser__nav-btn" onClick={() => run(window.bridge.inAppStop(tab.id))}
              title="Stop loading" aria-label="Stop loading"><X size={16} /></button>
            : <button type="button" className="inapp-browser__nav-btn" onClick={() => run(window.bridge.inAppReload(tab.id))}
              disabled={!tab.url} title="Reload (⌘R)" aria-label="Reload"><RotateCw size={16} /></button>}
        </div>
        {group === null && (tab.private
          ? <span className="inapp-browser__space is-private" title="A private page: its sign-ins and site data go when the last private page closes">
            <EyeOff size={14} aria-hidden="true" /><span className="inapp-browser__label">Private</span>
          </span>
          : space && <span className="inapp-browser__space" title={`This page uses the sign-ins of the ${space.name} space`}>
            <SpaceTile space={space} spaces={spaces} /><span className="inapp-browser__label">{space.name}</span>
          </span>)}
        <WebAddressForm key={tab.id} url={tab.url} autoFocus={!tab.url && !tab.history && !tab.bookmarks}
          placeholder={tab.history ? 'History' : tab.bookmarks ? 'Bookmarks' : undefined}
          onNavigate={url => window.bridge.inAppNavigate(tab.id, url)} onSuggesting={setSuggesting}
          pages={{ tabs, currentId: tab.id, onSelect: id => run(window.bridge.selectInAppBrowserTab(id)) }}
          lead={tab.url ? <>
            <SiteButton tab={tab} open={siteOpen} onToggle={() => setSiteOpen(open => !open)} />
            {siteOpen && <SitePanel tab={tab} spaces={spaces} run={run} onClose={closeSite} onSettings={browserSettings} />}
          </> : undefined}>
          {tab.blockedPopup && <button type="button" className="web-address__tool web-address__blocked" title={`Pop-up blocked: ${tab.blockedPopup}. Click to open it as a new page.`}
            onClick={() => run(window.bridge.openBlockedPopup(tab.id))}><AppWindow size={14} aria-hidden="true" />Pop-up blocked</button>}
          {tab.url && tab.zoom !== 1 && <button type="button" className="web-address__zoom" title={`Zoom ${zoomLabel(tab.zoom)}. Click to reset.`}
            aria-label={`Zoom ${zoomLabel(tab.zoom)}, reset`} onClick={() => run(window.bridge.zoomInAppPage(tab.id, 'reset'))}>{zoomLabel(tab.zoom)}</button>}
          {(tab.logins ?? 0) > 0 && <span className="web-address__fill">
            <button type="button" className={`web-address__tool${fillOpen ? ' is-open' : ''}`} aria-label="Fill a saved password" aria-expanded={fillOpen}
              title="Fill a saved password (⌥⌘\\)" onClick={() => setFillOpen(open => !open)}><KeyRound size={14} /></button>
            {fillOpen && <FillList tab={tab} run={run} onClose={closeFill} onManage={() => { onBack(); window.location.hash = PASSWORDS_ROUTE; }} />}
          </span>}
          {tab.url && <span className="web-address__fill">
            <button type="button" className={`web-address__tool${markOpen ? ' is-open' : ''}${tab.bookmarked ? ' is-marked' : ''}`} aria-expanded={markOpen}
              aria-label={tab.bookmarked ? 'Edit bookmark' : 'Bookmark this page'} title={tab.bookmarked ? 'Edit bookmark (⌘D)' : 'Bookmark this page (⌘D)'}
              onClick={() => markOpen ? closeMark() : tab.bookmarked ? setMarkOpen(true) : run(window.bridge.bookmarkInAppPage(tab.id).then(() => setMarkOpen(true)))}>
              <Star size={14} fill={tab.bookmarked ? 'currentColor' : 'none'} /></button>
            {markOpen && <BookmarkBox tab={tab} run={run} onClose={closeMark} />}
          </span>}
          {tab.type === 'slack' && tab.url && <TypeChip tab={tab} open={typeOpen} onOpen={setTypeOpen} run={run} />}
          {tab.url && <CopyLink url={tab.url} />}
        </WebAddressForm>
        {group !== null && !tab.pinned && <AddPageButton tab={tab} group={group} run={run} />}
        {group === null && <button type="button" className={`inapp-browser__open-external${tab.pinned ? ' is-pinned' : ''}`}
          disabled={!tab.url || tab.private}
          onClick={() => run(window.bridge.pinInAppBrowserTab(tab.id, !tab.pinned))}
          title={tab.private ? 'A private page can\'t be pinned' : tab.pinned ? 'Unpin this page so you can close it permanently' : 'Pin this page to the left bar and keep it after restarting'}
          aria-pressed={tab.pinned} aria-label={tab.pinned ? 'Unpin page' : 'Pin page'}>
          <Pin size={16} /><span className="inapp-browser__label">{tab.pinned ? 'Pinned' : 'Pin'}</span>
        </button>}
        {!tab.private && <button type="button" className={`inapp-browser__ask${askOpen ? ' is-open' : ''}`} aria-label="Ask about this page" aria-pressed={askOpen}
          title="Ask about this page (⇧⌘A)" onClick={toggleAsk}><Sparkles size={14} aria-hidden="true" /><span className="inapp-browser__label">Ask</span></button>}
        {(downloads.length > 0 || downloadsOpen) && <span className="inapp-browser__menu">
          <DownloadsButton downloads={downloads} open={downloadsOpen} onToggle={() => setDownloadsOpen(open => !open)} />
          {downloadsOpen && <DownloadsPanel downloads={downloads} run={run} onClose={closeDownloads} onSettings={browserSettings} />}
        </span>}
        <span className="inapp-browser__menu">
          <button type="button" className={`inapp-browser__nav-btn${menu ? ' is-open' : ''}`} aria-label="Page menu" aria-haspopup="menu" aria-expanded={menu}
            title="Page menu" onClick={() => setMenu(open => !open)}><Ellipsis size={16} /></button>
          {menu && <PageMenu tab={tab} spaces={spaces} run={run} onClose={closeMenu} onFind={() => setFindRequest(count => count + 1)}
            onDownloads={() => setDownloadsOpen(true)} onSettings={browserSettings} beside={beside} besideFits={besideFits} onBeside={onBeside}
            attachTo={attachTo} onAttachPicture={attachPicture} onAttachText={attachText} />}
        </span>
        <button type="button" className={`inapp-browser__nav-btn${beside ? ' is-on' : ''}`} aria-pressed={beside} disabled={!beside && !besideFits}
          title={beside ? 'Show over the app' : besideFits ? 'Show beside the app' : 'Showing beside the app needs a wider window'}
          aria-label={beside ? 'Show over the app' : 'Show beside the app'} onClick={() => onBeside(!beside)}><Columns2 size={16} /></button>
        {!beside && <button type="button" className="inapp-browser__nav-btn inapp-browser__size" onClick={() => setDisplayMode(zoomed ? 'fullscreen' : 'zoom')}
          title={zoomed ? 'Full screen' : 'Restore zoom view'} aria-label={zoomed ? 'Full screen' : 'Restore zoom view'}>
          {zoomed ? <Maximize2 size={16} /> : <Minimize2 size={16} />}
        </button>}
        {(group === null || !tab.pinned) && <button type="button" className="inapp-browser__nav-btn" onClick={() => run(closePage())}
          title={tab.pinned ? 'Minimize page and keep pin' : 'Close page'} aria-label={tab.pinned ? 'Minimize page' : 'Close page'}><X size={16} /></button>}
      </div>
      {tab.loading && <span className="inapp-browser__progress" aria-hidden="true" />}
      <div className={`inapp-browser__body${takeover ? ' is-ask-takeover' : ''}`} ref={bodyRef}>
      {group !== null && <GroupRail group={group} activeId={tab.id} menuOf={railMenu} onMenuOf={setRailMenu} removing={railRemoving} onRemoving={setRailRemoving}
        run={run} onError={message => onError(message)} />}
      <div className="inapp-browser__page">
      <PermissionBar tab={tab} run={run} />
      <PasswordBar tab={tab} run={run} />
      <PasswordWarningBar tab={tab} run={run} />
      <FindBar key={`${tab.id}:${tab.url}`} browserTabId={tab.id} openRequest={findRequest} shortcutHere={pageHasFocus} />
      {error && <div className="inapp-browser__error" role="alert">{error}</div>}
      <div className="inapp-browser__slot" ref={slotRef}>
        {frozen && <img className="inapp-browser__frozen" src={frozen} alt="" />}
        {picking !== null && attachTo !== null && <PictureArea held={picking} target={attachTo} onAttach={attachArea} onCancel={stopPicking}
          onText={() => { stopPicking(); attachText(); }} />}
        {!tab.url && !tab.history && !tab.bookmarks && <NewWebPage key={tab.id} tabId={tab.id} spaceId={tab.spaceId} spaces={spaces} groups={groups} onOpenGroup={onOpenGroup} run={run} privately={tab.private === true} />}
        {tab.history && <WebHistory key={tab.id} spaces={spaces} run={run} />}
        {tab.bookmarks && <WebBookmarksPage key={tab.id} spaces={spaces} spaceId={tab.spaceId} run={run} />}
        <PasskeyPicker tab={tab} run={run} />
        {/* Each box starts empty, so a password typed for one never goes to another that took its place. */}
        <SiteSignIn key={JSON.stringify([tab.loginPrompt?.host, tab.loginPrompt?.realm, tab.loginPrompt?.proxy, tab.loginPrompt?.secure])} tab={tab} run={run} />
        <CertificateWarning tab={tab} run={run} onBack={onBack} />
        {tab.error && !tab.certError && <div className="inapp-browser__start" role="alert">
          <Globe size={30} /><h1>Unable to display this page</h1><p>{tab.error}</p>
          <button type="button" className="sh-button" onClick={() => run(window.bridge.inAppReload(tab.id))}>Try again</button>
        </div>}
      </div>
      </div>
      {askShown && <AskColumn tab={tab} tabs={tabs} spaces={spaces} width={shownAskWidth} onWidth={setAskWidth} takeover={takeover} assistantOn={assistantOn}
        quote={askQuote} onClose={() => setAskOpen(false)} onLeave={go => { onBack(); go(); }} onStartTask={draft => { onBack(); onStartTask(draft); }} />}
      </div>
    </section>
    </div>
  );
}
