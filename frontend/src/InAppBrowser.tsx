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
import { AppWindow, ArrowLeft, ArrowRight, Check, Ellipsis, Globe, KeyRound, Link, Maximize2, Minimize2, Pin, RotateCw, Sparkles, X } from 'lucide-react';
import { WindowControls } from './AppSidebar';
import { readBrowserDisplayMode } from './browserPreferences';
import type { BrowserSpace, InAppBrowserTab } from './types';
import { SpaceTile } from './BrowserRail';
import NewWebPage from './NewWebPage';
import WebHistory from './WebHistory';
import WebAddressForm from './WebAddressForm';
import FindBar from './FindBar';
import PageMenu from './PageMenu';
import { PermissionBar, SiteButton, SitePanel } from './SitePanel';
import { FillList, PasswordBar } from './WebPasswords';
import { CertificateWarning, PasskeyPicker, SiteSignIn } from './PageDialogs';
import { AskPanel } from './AskPanel';
import { DownloadsButton, DownloadsPanel, useWebDownloads } from './WebDownloads';
import { zoomLabel } from './zoomSteps';
import { useFocusBreakSurface } from './focus/background';

type Props = {
  tab: InAppBrowserTab;
  /** Every page, for the address bar's suggestions. */
  tabs: InAppBrowserTab[];
  spaces: BrowserSpace[];
  fullScreen: boolean;
  railExpanded: boolean;
  error: string | null;
  onError: (message: string | null) => void;
  onBack: () => void;
  /** Ask about this page: the Assistant answers the message, or a task starts with it drafted. */
  onAsk: { assistant: (message: string) => void; task: (draft: string) => void };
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

export default function InAppBrowser({ tab, tabs, spaces, fullScreen, railExpanded, error, onError, onBack, onAsk }: Props) {
  // One space needs no mark; with more, the page's own sign-ins are worth knowing.
  const space = spaces.length > 1 ? spaces.find(other => other.id === tab.spaceId) : undefined;
  useFocusBreakSurface(JSON.stringify([tab.id, tab.url, tab.loading]));
  const [displayMode, setDisplayMode] = useState(readBrowserDisplayMode);
  const zoomed = displayMode === 'zoom';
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
  const [asking, setAsking] = useState<{ quote: string; link: string | null } | null>(null);
  const closeAsk = useCallback(() => setAsking(null), []);
  const closeFill = useCallback(() => setFillOpen(false), []);
  const closeSite = useCallback(() => setSiteOpen(false), []);
  const closeDownloads = useCallback(() => setDownloadsOpen(false), []);
  const browserSettings = () => { onBack(); window.location.hash = '#/settings/personal/browser'; };
  const closeMenu = useCallback(() => setMenu(false), []);
  useEffect(() => { closeMenu(); closeSite(); closeFill(); closeAsk(); }, [tabId, closeMenu, closeSite, closeFill, closeAsk]);
  useEffect(() => window.bridge.onInAppBrowserAsk(ask => { if (ask.tabId === tabId) setAsking({ quote: ask.quote, link: ask.link }); }), [tabId]);
  const openAsk = () => { void window.bridge.getPageSelection(tabId).catch(() => '').then(quote => setAsking({ quote, link: null })); };
  useEffect(() => window.bridge.onInAppBrowserFill(id => { if (id === tabId) setFillOpen(true); }), [tabId]);
  const covered = menu || suggesting || downloadsOpen || siteOpen || fillOpen || asking !== null || Boolean(tab.passkeyPick) || Boolean(tab.loginPrompt);
  useEffect(() => {
    if (!covered) {
      setFrozen(null);
      return;
    }
    let current = true;
    void window.bridge.captureInAppPage(tabId).catch((): null => null).then(picture => { if (current) setFrozen(picture ?? ''); });
    return () => { current = false; };
  }, [covered, tabId]);

  useEffect(() => window.bridge.onInAppBrowserAddress(id => {
    if (id !== tabId) return;
    document.querySelector<HTMLInputElement>('.inapp-browser [aria-label="Web address"]')?.focus();
  }), [tabId]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented && !coveredByModal(slotRef.current)) {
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
    const isObscured = () => frozenRef.current !== null || coveredByModal(slot) || entrance() !== undefined;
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
  }, [tabId, pageError, railExpanded, displayMode, onError, isFrozen]);

  return (
    <div className={`inapp-browser-overlay${zoomed ? ' is-zoomed' : ''}`}>
      {zoomed && <button type="button" className="inapp-browser__backdrop" aria-label="Back to Shifting" onClick={onBack} />}
    <section className="inapp-browser" role="dialog" aria-label={tab.title || 'Web browser'}>
      <div className="inapp-browser__toolbar">
        {!zoomed && !fullScreen && <WindowControls />}
        <button type="button" className="inapp-browser__back-to-app" onClick={onBack} title="Return to Shifting and keep your pages open">
          <ArrowLeft size={16} aria-hidden="true" /> Back to app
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
        {space && <span className="inapp-browser__space" title={`This page uses the sign-ins of the ${space.name} space`}>
          <SpaceTile space={space} spaces={spaces} />{space.name}
        </span>}
        <WebAddressForm key={tab.id} url={tab.url} autoFocus={!tab.url && !tab.history} placeholder={tab.history ? 'History' : undefined}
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
            {fillOpen && <FillList tab={tab} run={run} onClose={closeFill} onManage={() => { onBack(); window.location.hash = '#/settings/personal/browser/passwords'; }} />}
          </span>}
          {tab.url && <CopyLink url={tab.url} />}
        </WebAddressForm>
        <button type="button" className={`inapp-browser__open-external${tab.pinned ? ' is-pinned' : ''}`}
          disabled={!tab.url}
          onClick={() => run(window.bridge.pinInAppBrowserTab(tab.id, !tab.pinned))}
          title={tab.pinned ? 'Unpin this page so you can close it permanently' : 'Pin this page to the left bar and keep it after restarting'}
          aria-pressed={tab.pinned} aria-label={tab.pinned ? 'Unpin page' : 'Pin page'}>
          <Pin size={15} />{tab.pinned ? 'Pinned' : 'Pin'}
        </button>
        {tab.url && <span className="inapp-browser__menu">
          <button type="button" className={`inapp-browser__ask${asking ? ' is-open' : ''}`} aria-label="Ask about this page" aria-expanded={asking !== null}
            title="Ask about this page" onClick={() => { if (asking) closeAsk(); else openAsk(); }}><Sparkles size={14} aria-hidden="true" /><span>Ask</span></button>
          {asking && <AskPanel tab={tab} quote={asking.quote} link={asking.link} onClose={closeAsk}
            onAssistant={message => { closeAsk(); onAsk.assistant(message); }} onTask={draft => { closeAsk(); onAsk.task(draft); }} />}
        </span>}
        {(downloads.length > 0 || downloadsOpen) && <span className="inapp-browser__menu">
          <DownloadsButton downloads={downloads} open={downloadsOpen} onToggle={() => setDownloadsOpen(open => !open)} />
          {downloadsOpen && <DownloadsPanel downloads={downloads} run={run} onClose={closeDownloads} onSettings={browserSettings} />}
        </span>}
        <span className="inapp-browser__menu">
          <button type="button" className={`inapp-browser__nav-btn${menu ? ' is-open' : ''}`} aria-label="Page menu" aria-haspopup="menu" aria-expanded={menu}
            title="Page menu" onClick={() => setMenu(open => !open)}><Ellipsis size={16} /></button>
          {menu && <PageMenu tab={tab} spaces={spaces} run={run} onClose={closeMenu} onFind={() => setFindRequest(count => count + 1)}
            onDownloads={() => setDownloadsOpen(true)} onSettings={browserSettings} />}
        </span>
        <button type="button" className="inapp-browser__nav-btn inapp-browser__size" onClick={() => setDisplayMode(zoomed ? 'fullscreen' : 'zoom')}
          title={zoomed ? 'Full screen' : 'Restore zoom view'} aria-label={zoomed ? 'Full screen' : 'Restore zoom view'}>
          {zoomed ? <Maximize2 size={16} /> : <Minimize2 size={16} />}
        </button>
        <button type="button" className="inapp-browser__nav-btn" onClick={() => run(window.bridge.closeInAppBrowserTab(tab.id))}
          title={tab.pinned ? 'Minimize page and keep pin' : 'Close page'} aria-label={tab.pinned ? 'Minimize page' : 'Close page'}><X size={16} /></button>
      </div>
      {tab.loading && <span className="inapp-browser__progress" aria-hidden="true" />}
      <PermissionBar tab={tab} run={run} />
      <PasswordBar tab={tab} run={run} />
      <FindBar key={`${tab.id}:${tab.url}`} browserTabId={tab.id} openRequest={findRequest} />
      {error && <div className="inapp-browser__error" role="alert">{error}</div>}
      <div className="inapp-browser__slot" ref={slotRef}>
        {frozen && <img className="inapp-browser__frozen" src={frozen} alt="" />}
        {!tab.url && !tab.history && <NewWebPage key={tab.id} tabId={tab.id} spaceId={tab.spaceId} spaces={spaces} run={run} />}
        {tab.history && <WebHistory key={tab.id} spaces={spaces} run={run} />}
        <PasskeyPicker tab={tab} run={run} />
        <SiteSignIn key={tab.loginPrompt?.host ?? ''} tab={tab} run={run} />
        <CertificateWarning tab={tab} run={run} onBack={onBack} />
        {tab.error && !tab.certError && <div className="inapp-browser__start" role="alert">
          <Globe size={30} /><h1>Unable to display this page</h1><p>{tab.error}</p>
          <button type="button" className="sh-button" onClick={() => run(window.bridge.inAppReload(tab.id))}>Try again</button>
        </div>}
      </div>
    </section>
    </div>
  );
}
