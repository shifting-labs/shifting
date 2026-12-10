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
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { ArrowUp, Clock, Globe, LoaderCircle, Sparkles, X } from 'lucide-react';
import { IconButton } from '../cards/Card';
import Composer from '../Composer';
import { AboutChip, withAbout, type About } from '../ContextChip';
import { usePickedDraft } from '../agents/usePickedDraft';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { reloadHandled } from '../home/attention';
import { openTarget } from '../home/TodayList';
import type { AppNotice } from '../notices/contracts';
import { settingsRoute } from '../settings/routes';
import type { AgendaTargetDto, AssistantItemDto, AssistantReceiptDto } from '../types';
import { SUGGESTION, arrivedOpen, conversationRoute, onOpenAssistant, refLabel, takesSuggestion } from './model';
import { openReceipt } from './openReceipt';
import type { CardHost } from './ResultCards';
import Transcript, { Digests } from './Transcript';
import { useDigests } from './useDigests';
import { useAssistant } from './useAssistant';
import '../css/assistant.css';

const FOCUS_EVENT = 'shifting:ask-bar-focus';
const NO_ITEMS: AssistantItemDto[] = [];

/** ⌘J: the bar takes the caret, or gives it back when it has it with nothing typed. `only`, for ⌥Space from another app, only takes it. */
export const focusAskBar = (only = false): void => { window.dispatchEvent(new CustomEvent<boolean>(FOCUS_EVENT, { detail: only })); };

type Outgoing = { conversation: string; text: string; screen: string | null; from: 'bar' | 'reply' };

/**
 * The Assistant's bar at the window's top right, on every page. ⌘J puts the caret in it, with what the page shows as a chip, and Enter
 * asks in a new conversation. Its answer opens under the bar, with a box for a follow-up and the way to the conversation's own page.
 */
export default function AskBar({ chatEnabled, onScreen, notices, onLeaveWebPage, onPage, onOpened, onActive }: {
  chatEnabled: boolean;
  /** The ref of what the user is looking at, sent with a message unless they leave it out. */
  onScreen: string | null;
  /** The notices still waiting: a report shows its task's notice as that notice's own card while it lasts. */
  notices: AppNotice[];
  /** A web page over the app is a native view the bar can't cover, so taking the caret goes back to the app first. */
  onLeaveWebPage: () => void;
  /** Opens an app page, closing whatever covers the page it is on. */
  onPage: (hash: string) => void;
  /** After the answer opened a page or an item, where the user goes on. */
  onOpened: () => void;
  /** Whether the bar has the caret or shows an answer, so what is under it gives way: no modal over it, and Esc is the bar's. */
  onActive: (active: boolean) => void;
}) {
  const [focused, setFocused] = useState(false);
  // Each ask for the caret, which the field takes once it is drawn.
  const [caret, setCaret] = useState(0);
  const [open, setOpen] = useState(false);
  const [conversation, setConversation] = useState<string>(() => crypto.randomUUID());
  const [draft, setDraft] = useState('');
  const [reply, setReply] = useState('');
  const [about, setAbout] = useState<About | null>(null);
  const [hiddenScreen, setHiddenScreen] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [answered, setAnswered] = useState<ReadonlySet<string>>(() => new Set());
  const [outgoing, setOutgoing] = useState<Outgoing | null>(null);
  const { view: chat, conversations, error, sending, busy, send, stop, retry, refresh } = useAssistant(open, conversation);
  const root = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const scroller = useRef<HTMLDivElement>(null);
  const returnFocus = useRef<Element | null>(null);
  const openedAt = useRef(0);
  const followed = useRef(new Set<string>());
  const items = chat?.items ?? NO_ITEMS;
  const running = chat?.running ?? false;
  const screen = onScreen !== null && onScreen !== hiddenScreen ? onScreen : null;
  const waiting = useMemo(() => notices.filter(notice => !answered.has(notice.id)), [answered, notices]);
  // The results its reports name, read for their facts as Home's cards read them.
  const reported = useMemo(() => waiting.filter(notice => items.some(item => item.report?.noticeId === notice.id)), [items, waiting]);
  const { digests } = useDigests(reported);
  const waitingIds = chat?.waiting ?? [];
  const picks = usePickedDraft(draft, setDraft, input);
  // A task command's repository list leads with the repository on screen.
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, onPick: picks.pick, inputRef: input, disabled: !chatEnabled, backport: false,
    artifacts: false, repository: { preferred: screen === null ? null : /^(?:pr|issue):([^#]+)#/.exec(screen)?.[1] ?? (screen.startsWith('ws:') ? screen.slice(3) : null) } });

  const takeFocus = useCallback(() => {
    if (!(root.current?.contains(document.activeElement) ?? false)) returnFocus.current = document.activeElement;
    setFocused(true);
    setCaret(count => count + 1);
    onLeaveWebPage();
  }, [onLeaveWebPage]);
  useEffect(() => {
    if (caret === 0) return;
    // A task later: over a modal the bar is inert until what is under it has given way.
    const timer = window.setTimeout(() => input.current?.focus());
    return () => window.clearTimeout(timer);
  }, [caret]);
  // Away, the bar rests and the answer folds; the conversation is kept.
  const putAway = useCallback((giveBack: boolean) => {
    setOpen(false);
    setFocused(false);
    setFailure(null);
    const previous = returnFocus.current;
    returnFocus.current = null;
    if (!giveBack) return;
    if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    else if (root.current?.contains(document.activeElement) === true && document.activeElement instanceof HTMLElement) document.activeElement.blur();
  }, []);

  useEffect(() => {
    const toggle = (event: Event) => {
      if (!(event as CustomEvent<boolean>).detail && document.activeElement === input.current && draft.trim() === '' && !open) putAway(true);
      else takeFocus();
    };
    window.addEventListener(FOCUS_EVENT, toggle);
    return () => window.removeEventListener(FOCUS_EVENT, toggle);
  }, [draft, open, putAway, takeFocus]);

  // Other places ask here: a conversation to show, or words to put in the bar about something they name.
  useEffect(() => onOpenAssistant(request => {
    takeFocus();
    if (request.about !== undefined) setAbout(request.about);
    if (request.draft !== undefined) setDraft(request.draft);
    if (request.conversation !== undefined) {
      setConversation(request.conversation);
      setOpen(true);
      openedAt.current = Date.now();
    }
  }), [takeFocus]);

  // A message goes once the bar reads its conversation; its words leave their box only when they were taken.
  useEffect(() => {
    if (outgoing === null || outgoing.conversation !== conversation) return;
    setOutgoing(null);
    void send(outgoing.text, [], outgoing.screen).then(sent => {
      if (!sent) return;
      if (outgoing.from === 'reply') setReply('');
      else {
        setDraft('');
        setAbout(null);
        setHiddenScreen(null);
      }
    });
  }, [conversation, outgoing, send]);

  // The bar always asks anew; a follow-up goes from the answer's own box.
  const ask = () => {
    // The stored words, which keep each pick's link; the field shows only their titles.
    const text = draft.trim();
    if (!chatEnabled || text === '' || sending) return;
    const id = crypto.randomUUID();
    setConversation(id);
    setOpen(true);
    setFailure(null);
    openedAt.current = Date.now();
    setOutgoing({ conversation: id, text: withAbout(about, text), screen, from: 'bar' });
  };
  const followUp = () => {
    const text = reply.trim();
    if (text === '' || sending) return;
    setOutgoing({ conversation, text, screen, from: 'reply' });
  };

  // An open the Assistant made while the user watched goes there once; read later, its receipt only offers Open.
  const leave = useCallback((go: () => void) => {
    putAway(false);
    go();
    onOpened();
  }, [onOpened, putAway]);
  useEffect(() => {
    if (!open) return;
    const arrived = arrivedOpen(items, openedAt.current, followed.current);
    if (arrived === null || arrived.receipt === null) return;
    followed.current.add(arrived.id);
    const receipt = arrived.receipt;
    leave(() => openReceipt(receipt, onPage));
  }, [items, leave, onPage, open]);

  // The lists read marks once at start, so a mark the Assistant made reaches them when its receipt does.
  const marked = items.filter(item => item.receipt?.outcome === 'DONE' && (item.receipt.operation === 'ACKNOWLEDGE' || item.receipt.operation === 'SNOOZE')).length;
  useEffect(() => { if (marked > 0) void reloadHandled().catch(() => {}); }, [marked]);

  useEffect(() => setAnswered(current => {
    const live = new Set([...current].filter(each => notices.some(notice => notice.id === each)));
    return live.size === current.size ? current : live;
  }), [notices]);

  // The answer reads from its end, where the reply is written.
  useLayoutEffect(() => {
    const node = scroller.current;
    if (node !== null) node.scrollTop = node.scrollHeight;
  }, [open, conversation, items.length, running]);

  const active = focused || open;
  // Before anything paints, so a modal under the bar gives way in the same task.
  useLayoutEffect(() => onActive(active), [active, onActive]);

  // A click elsewhere puts the bar away, as Esc does.
  useEffect(() => {
    if (!focused && !open) return;
    const outside = (event: PointerEvent) => {
      if (event.target instanceof Node && root.current?.contains(event.target) !== true) putAway(false);
    };
    window.addEventListener('pointerdown', outside, true);
    return () => window.removeEventListener('pointerdown', outside, true);
  }, [focused, open, putAway]);

  if (!chatEnabled) {
    return (
      <div className="ask-bar">
        <a className="ask-bar__field is-resting" href={settingsRoute('features')} title="Turn on the Assistant in Settings">
          <Sparkles size={16} className="ask-bar__mark" aria-hidden="true" /><span className="ask-bar__hint">Set up the Assistant</span>
        </a>
      </div>
    );
  }

  const act = (action: Promise<void>, message: string) => {
    setFailure(null);
    void action.catch(() => setFailure(message));
  };
  const host: CardHost = { show: target => leave(() => openTarget(target)), openNotice: id => act(window.bridge.openAppNotice(id), 'Unable to open this task.'),
    openUrl: url => leave(() => void window.bridge.openInAppBrowser(url)) };
  const title = conversations.find(each => each.id === conversation)?.title ?? items.find(item => item.kind === 'USER')?.text ?? 'New conversation';
  const notes = [
    ...waitingIds.length > 0 ? [<><Clock size={12} aria-hidden="true" />{waitingIds.length} waiting · answers after the current reply</>] : [],
    ...(chat?.assessing ?? 0) > 0 ? [<>Reviewing {chat?.assessing} {chat?.assessing === 1 ? 'result' : 'results'} in the background</>] : [],
    ...chat?.readsPages === true ? [<><Globe size={12} aria-hidden="true" />A web page’s words are in this conversation, so the Assistant reads but doesn’t act here. Ask in the bar for one that can.</>] : [],
  ];
  const stopping = running && reply.trim() === '';
  return (
    <div ref={root} className={`ask-bar${focused || open ? ' is-focused' : ''}`}
      onKeyDown={event => {
        if (event.defaultPrevented || event.key !== 'Escape') return;
        event.preventDefault();
        putAway(true);
      }}>
      {!focused && !open ? (
        <button type="button" className="ask-bar__field is-resting" title="Ask the Assistant (⌘J)" onClick={takeFocus}>
          <Sparkles size={16} className="ask-bar__mark" aria-hidden="true" /><span className="ask-bar__hint">Ask, or say what to get done</span><kbd>⌘J</kbd>
        </button>
      ) : (
        <div className="ask-bar__field" onMouseDown={event => {
          if (event.target instanceof Element && event.target.closest('button, textarea, a') === null) {
            event.preventDefault();
            input.current?.focus();
          }
        }}>
          {/* The shared composer on one line: picks show blue, and words spoken into it ask as typed ones do. */}
          <Composer {...suggestions.inputProps} inputRef={input} aria-label="Ask the Assistant" placeholder="Ask, or say what to get done" wrap="off"
            value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024} rows={1}
            onFocus={event => {
              setFocused(true);
              suggestions.inputProps.onFocus?.(event);
            }}
            onSubmit={ask} submitEnabled={picks.text.trim() !== '' && !sending} showSubmit={picks.text.trim() !== ''}
            submitLabel="Ask the Assistant" submitTitle="Ask (Enter)" submitContent={<ArrowUp size={14} aria-hidden="true" />}
            header={<>
              <Sparkles size={16} className="ask-bar__mark" aria-hidden="true" />
              {screen !== null && about === null && (
                <span className="ask-bar__chip" title="Sent with your words: what this page shows. Remove it to ask without it.">
                  <span>{refLabel(screen)}</span>
                  <button type="button" aria-label="Leave what's on screen out" title="Leave it out" onClick={() => setHiddenScreen(screen)}><X size={12} aria-hidden="true" /></button>
                </span>
              )}
              <AboutChip about={about} onRemove={() => setAbout(null)} />
            </>}
            onKeyDown={event => {
              if (picks.keyDown(event)) return;
              suggestions.inputProps.onKeyDown?.(event);
              if (event.defaultPrevented || !takesSuggestion(event, picks.text)) return;
              event.preventDefault();
              setDraft(SUGGESTION);
            }} />
        </div>
      )}
      {suggestions.list !== null && suggestions.list !== false && <div className="ask-bar__suggestions">{suggestions.list}</div>}
      {open && (
        <section className="ask-bar__panel" aria-label="Answer">
          <header className="ask-bar__head">
            <Sparkles size={14} className="ask-bar__mark" aria-hidden="true" />
            <span className="ask-bar__title" title={title}>{title}</span>
            {busy && <span className="assistant-zoom__status"><LoaderCircle size={12} aria-hidden="true" />Running</span>}
            <IconButton label="Close the answer" title="Close (Esc)" onClick={() => putAway(true)}><X size={14} aria-hidden="true" /></IconButton>
          </header>
          <div ref={scroller} className="ask-bar__scroll">
            <div className="ask-bar__log" role="log" aria-label="Conversation">
              {items.length > 0
                ? <Digests.Provider value={{ digests, host }}><Transcript key={conversation} conversation={conversation} chat={chat} notices={waiting} chatEnabled turns typing
                  onShow={(target: AgendaTargetDto) => leave(() => openTarget(target))}
                  onOpenReceipt={(receipt: AssistantReceiptDto) => leave(() => openReceipt(receipt, onPage))}
                  onSettings={section => leave(() => onPage(settingsRoute(section)))} onRetry={retry} onRefresh={refresh}
                  onAnswered={id => { setAnswered(current => new Set(current).add(id)); refresh(); }}
                  onOpenNotice={id => act(window.bridge.openAppNotice(id), 'Unable to open this task.')}
                  onClearNotice={id => act(window.bridge.removeAppNotice(id), 'Unable to clear this notice.')} onFailure={setFailure} /></Digests.Provider>
                : <span className="assistant-typing" role="status" aria-label="Sending"><span /><span /><span /></span>}
            </div>
          </div>
          {items.length > 0 && (
            <div className="ask-bar__actions">
              <button type="button" className="ask-bar__open" onClick={() => leave(() => onPage(conversationRoute(conversation)))}>Open conversation</button>
            </div>
          )}
          {notes.map((note, index) => <div key={index} className="assistant-waiting-line">{note}</div>)}
          {(error ?? failure) !== null && <p className="assistant-error" role="alert">{error ?? failure}</p>}
          <div className="ask-bar__reply">
            <Composer aria-label="Ask a follow-up" placeholder="Ask a follow-up" value={reply} maxLength={16 * 1024} rows={1} busy={sending}
              onChange={event => setReply(event.target.value)} onSubmit={followUp} submitEnabled={reply.trim() !== '' && !sending} showSubmit={!stopping}
              submitLabel={busy ? 'Send after the current reply' : 'Send the follow-up'} submitTitle={busy ? 'Answers after the current reply (Enter)' : 'Send (Enter)'}
              submitContent={<ArrowUp size={16} aria-hidden="true" />}
              trailingActions={stopping && (
                <button type="button" className="agt-send is-stop" aria-label="Stop this reply" title="Stop this reply" onClick={stop}>
                  <span className="agt-stop-square" aria-hidden="true" />
                </button>
              )} />
          </div>
          <div className="ask-bar__foot">Kept in your conversations · esc closes</div>
        </section>
      )}
    </div>
  );
}
