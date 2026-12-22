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
import { ArrowUpRight, ArrowUpToLine, Clock, CornerDownRight, Crosshair, FileText, Globe, LoaderCircle, MessageSquare, MessageSquareText, PanelTop, Play, Sparkle, SquarePen, X } from 'lucide-react';
import { IconButton } from '../cards/Card';
import Composer, { StopButton } from '../Composer';
import { AboutChip, ContextChip, withAbout, type About } from '../ContextChip';
import AddWork, { AttachButton } from '../agents/AddWork';
import RepositoryPicker from '../agents/RepositoryPicker';
import RoleModel from '../agents/RoleModel';
import { usePickedDraft } from '../agents/usePickedDraft';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { reloadHandled } from '../home/attention';
import { openTarget } from '../home/TodayList';
import { AGENDA_CHANGED } from '../home/useTodayAgenda';
import type { AppNotice } from '../notices/contracts';
import { settingsRoute } from '../settings/routes';
import type { AgendaTargetDto, AssistantIntent, AssistantItemDto, AssistantReceiptDto, AssistantSummaryDto, AssistantTargetDto } from '../types';
import { CONVERSATIONS_ROUTE, SUGGESTION, arrivedOpen, conversationRoute, conversationWhen, intentChoices, matchingConversations, onOpenAssistant, refLabel,
  takesSuggestion } from './model';
import { dropFiles, useMessageFiles, type MessageFile } from './MessageFiles';
import { openReceipt } from './openReceipt';
import PointOverlay from './PointOverlay';
import { MAXIMUM_EXCERPT, VERBS, pointable, pointableAt, verbText, type PointTarget, type Verb } from './pointTargets';
import type { CardHost } from './ResultCards';
import Transcript, { Digests, Working } from './Transcript';
import { useDigests } from './useDigests';
import { useAssistant } from './useAssistant';
import '../css/assistant.css';

const FOCUS_EVENT = 'shifting:ask-bar-focus';
const REDUCED_MOTION = '(prefers-reduced-motion: reduce)';
// About how long the island in assistant.css takes to fold and return to its spot.
const FOLD_MS = 360;
const NO_ITEMS: AssistantItemDto[] = [];

/** ⌘J: the bar takes the caret, or gives it back when it has it with nothing typed. `only`, for ⌥Space from another app, only takes it. */
export const focusAskBar = (only = false): void => { window.dispatchEvent(new CustomEvent<boolean>(FOCUS_EVENT, { detail: only })); };

type Outgoing = { conversation: string; text: string; screen: string | null; from: 'bar' | 'reply'; intent?: AssistantIntent; target?: AssistantTargetDto; files: readonly MessageFile[] };

/** A row under the bar: something to do with what it points at, or a conversation to go on with. */
type Choice = { kind: 'verb'; verb: Verb } | { kind: 'conversation'; summary: AssistantSummaryDto };

/** What a selection made on the page before ⌘J is about, when it is inside something the bar can point at; code keeps the words selected. */
function selectedTarget(): PointTarget | null {
  const selection = window.getSelection();
  const words = selection?.toString().trim() ?? '';
  if (selection === null || selection.anchorNode === null || words === '') return null;
  const at = pointableAt(selection.anchorNode);
  if (at === null) return null;
  return at.target.kind === 'file' || at.target.kind === 'lines'
    ? { ...at.target, kind: 'lines', label: `${at.target.label} · selection`, excerpt: words.slice(0, MAXIMUM_EXCERPT) } : at.target;
}

/** What the bar's words can do, each a button in its box; the one Enter would press is lit. */
const INTENTS: Record<AssistantIntent, { name: string; icon: typeof Play; title: string; key?: string }> = {
  THIS_TASK: { name: 'This task', icon: CornerDownRight, title: 'Your words go into this task’s next turn' },
  TASK: { name: 'New task', icon: Play, title: 'Starts a task on your words' },
  BRIEF: { name: 'Draft first', icon: FileText, title: 'Drafts the task for you to check before it starts', key: 'Tab' },
  ANSWER: { name: 'Just answer', icon: MessageSquareText, title: 'No task; the answer shows here', key: '⌘↵' },
};

/**
 * The Assistant's bar, resting at the window's top right on every page. ⌘J or a click lifts it to the top middle as an island holding its
 * field, its list and its answer, which its grip drags anywhere over the page; Esc folds it back into its spot. ⌘J puts the caret in it,
 * with what the page shows as a chip, and Enter asks in a new conversation. Its answer opens under the field, with a box for a follow-up
 * and the way to the conversation's own page.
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
  // The row ↑ and ↓ are on; none until one is pressed, so nothing under the field looks like where words go.
  const [chosen, setChosen] = useState(-1);
  // What the user picked for words still to come, in place of the guess.
  const [picked, setPicked] = useState<AssistantIntent | null>(null);
  // The repository a task starts in, when it isn't the one on screen.
  const [runsIn, setRunsIn] = useState<string | null>(null);
  // Each ask for the caret, which the field takes once it is drawn.
  const [caret, setCaret] = useState(0);
  const [open, setOpen] = useState(false);
  // Folding back: the island keeps what it showed while it returns to its spot, then rests.
  const [closing, setClosing] = useState(false);
  const folding = useRef(0);
  // Where the pointer holds the island by its grip. The place it is dragged to is kept on the island alone, so a drag draws nothing again.
  const grabbed = useRef<{ x: number; y: number } | null>(null);
  const [conversation, setConversation] = useState<string>(() => crypto.randomUUID());
  const [draft, setDraft] = useState('');
  const [reply, setReply] = useState('');
  const [files, setFiles] = useState<readonly MessageFile[]>([]);
  const [replyFiles, setReplyFiles] = useState<readonly MessageFile[]>([]);
  const [about, setAbout] = useState<About | null>(null);
  const [hiddenScreen, setHiddenScreen] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [answered, setAnswered] = useState<ReadonlySet<string>>(() => new Set());
  const [outgoing, setOutgoing] = useState<Outgoing | null>(null);
  // ⌘J again shows letters over what the page lets the bar point at; what is picked goes with the words as a ref.
  const [pointing, setPointing] = useState(false);
  const [target, setTarget] = useState<PointTarget | null>(null);
  // Read while the bar has the caret too, so its list has the newest conversations.
  const { view: chat, conversations, error, sending, busy, send, stop, retry, refresh } = useAssistant(focused || open, conversation);
  const root = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const replyInput = useRef<HTMLTextAreaElement>(null);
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
  const added = useMessageFiles({ files, change: setFiles, inputRef: input });
  const replyAdded = useMessageFiles({ files: replyFiles, change: setReplyFiles, inputRef: replyInput });
  const repository = screen === null ? null : /^(?:pr|issue):([^#]+)#/.exec(screen)?.[1] ?? (screen.startsWith('ws:') ? screen.slice(3) : null);
  const onScreenRepo = repository?.includes('/') === true ? repository : null;
  // A task command's repository list leads with the repository on screen.
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, onPick: picks.pick, inputRef: input, disabled: !chatEnabled, backport: false,
    artifacts: false, repository: { preferred: repository } });
  const typed = picks.text.trim();
  // Commands and words for an agent go where they say, so there is nothing to guess or offer.
  const commanded = (suggestions.list !== null && suggestions.list !== false) || /^[@/]/.test(typed);
  const intents: AssistantIntent[] = [...screen?.startsWith('task:') === true ? ['THIS_TASK' as const] : [], 'TASK', 'BRIEF', 'ANSWER'];
  const guess = commanded ? null : picked !== null && intents.includes(picked) ? picked : typed === '' ? null : intentChoices(typed, screen)[0];
  // What to do with the thing pointed at, the newest conversations, or the ones typed words match. While letters show, the list gives way, so
  // nothing on the page is under it. Unfolded with no answer, it stays while the caret is elsewhere in the island, and while it folds.
  const choices: Choice[] = pointing || commanded || open || !(focused || closing) ? []
    : target !== null ? VERBS[target.kind].map(verb => ({ kind: 'verb' as const, verb }))
      : (typed === '' ? conversations : matchingConversations(typed, conversations)).slice(0, 3).map(summary => ({ kind: 'conversation' as const, summary }));
  useEffect(() => setChosen(-1), [typed, open, target, focused]);
  // Something pointed at on one page is not what words on the next are about.
  useEffect(() => setTarget(null), [onScreen]);

  const takeFocus = useCallback(() => {
    window.clearTimeout(folding.current);
    setClosing(false);
    if (!(root.current?.contains(document.activeElement) ?? false)) returnFocus.current = document.activeElement;
    setFocused(true);
    setCaret(count => count + 1);
    onLeaveWebPage();
  }, [onLeaveWebPage]);
  useEffect(() => {
    if (caret === 0) return;
    // A task later: over a modal the bar is inert until what is under it has given way.
    const timer = window.setTimeout(() => (input.current ?? replyInput.current)?.focus());
    return () => window.clearTimeout(timer);
  }, [caret]);
  // An answer takes the field's place and the caret into its follow-up; New question, or Esc there, brings the field back to ask anew.
  useEffect(() => {
    if (!open) return;
    const timer = window.setTimeout(() => replyInput.current?.focus());
    return () => window.clearTimeout(timer);
  }, [open, conversation]);
  // Away, the bar rests and the answer folds; the conversation is kept.
  const putAway = useCallback((giveBack: boolean) => {
    setPointing(false);
    setFailure(null);
    const rest = () => {
      setClosing(false);
      setOpen(false);
      setFocused(false);
      setPicked(null);
      // It opens at the top middle again next time.
      root.current?.removeAttribute('data-moved');
    };
    window.clearTimeout(folding.current);
    if (window.matchMedia(REDUCED_MOTION).matches) rest();
    else {
      setClosing(true);
      folding.current = window.setTimeout(rest, FOLD_MS);
    }
    const previous = returnFocus.current;
    returnFocus.current = null;
    if (!giveBack) return;
    if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    else if (root.current?.contains(document.activeElement) === true && document.activeElement instanceof HTMLElement) document.activeElement.blur();
  }, []);
  useEffect(() => () => window.clearTimeout(folding.current), []);
  const drop = () => { grabbed.current = null; };
  const placeBack = () => root.current?.removeAttribute('data-moved');

  useEffect(() => {
    const toggle = (event: Event) => {
      const only = (event as CustomEvent<boolean>).detail;
      // ⌘J again, with the caret already in the bar, points at something on the page.
      if (!only && document.activeElement === input.current) {
        setPointing(true);
        return;
      }
      // From an answer's follow-up it goes back to the field, to ask anew.
      if (!only && document.activeElement !== null && document.activeElement === replyInput.current) setOpen(false);
      // So do lines picked in a diff, which hold no page selection.
      const selected = only ? null : selectedTarget() ?? pointable().find(each => each.target.kind === 'lines')?.target ?? null;
      if (selected !== null) setTarget(selected);
      takeFocus();
    };
    window.addEventListener(FOCUS_EVENT, toggle);
    return () => window.removeEventListener(FOCUS_EVENT, toggle);
  }, [takeFocus]);
  const pick = useCallback((picked: PointTarget) => {
    setTarget(picked);
    setPointing(false);
    input.current?.focus();
  }, []);
  const stopPointing = useCallback(() => {
    setPointing(false);
    input.current?.focus();
  }, []);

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
    void send(outgoing.text, [], outgoing.screen, undefined, outgoing.intent, outgoing.target, outgoing.files).then(sent => {
      if (!sent) {
        // The field comes back with the words, over the reason they did not go.
        if (outgoing.from === 'bar') {
          setOpen(false);
          setCaret(count => count + 1);
        }
        return;
      }
      dropFiles(outgoing.files);
      if (outgoing.from === 'reply') {
        setReply('');
        setReplyFiles([]);
      }
      else {
        setDraft('');
        setFiles([]);
        setAbout(null);
        setHiddenScreen(null);
        setTarget(null);
        setPicked(null);
      }
    });
  }, [conversation, outgoing, send]);

  // The bar asks anew unless a conversation is picked to go on with; a follow-up goes from the answer's own box.
  const ask = (intent?: AssistantIntent, into: string = crypto.randomUUID(), words?: string) => {
    // The stored words, which keep each pick's link; the field shows only their titles. A verb sends its own words, then the typed ones.
    const said = (words ?? draft).trim();
    // The Assistant starts a task in the repository the words or the page name, so one picked here is said in front of them.
    const text = said !== '' && runsIn !== null && runsIn !== onScreenRepo && (intent === 'TASK' || intent === 'BRIEF') ? `In ${runsIn}: ${said}` : said;
    if (!chatEnabled || text === '' || sending) return;
    setConversation(into);
    setOpen(true);
    setFailure(null);
    openedAt.current = Date.now();
    // The backend takes what the target is and shows, not the bar's own kind for it.
    setOutgoing({ conversation: into, text: withAbout(about, text), screen, from: 'bar', intent, files,
      target: target === null ? undefined : { ref: target.ref, label: target.label, excerpt: target.excerpt } });
  };
  const followUp = () => {
    const text = reply.trim();
    if (text === '' || sending) return;
    setOutgoing({ conversation, text, screen, from: 'reply', files: replyFiles });
  };

  // An open the Assistant made while the user watched goes there once; read later, its receipt only offers Open.
  const leave = useCallback((go: () => void) => {
    putAway(false);
    go();
    onOpened();
  }, [onOpened, putAway]);
  const askNew = () => {
    setOpen(false);
    setCaret(count => count + 1);
  };
  const choose = (choice: Choice) => {
    if (choice.kind === 'verb') ask(choice.verb.intent, undefined, verbText(choice.verb, draft));
    else if (typed !== '') ask(undefined, choice.summary.id);
    else {
      setConversation(choice.summary.id);
      setOpen(true);
      openedAt.current = Date.now();
    }
  };
  useEffect(() => {
    if (!open) return;
    const arrived = arrivedOpen(items, openedAt.current, followed.current);
    if (arrived === null || arrived.receipt === null) return;
    followed.current.add(arrived.id);
    const receipt = arrived.receipt;
    leave(() => openReceipt(receipt, onPage));
  }, [items, leave, onPage, open]);

  // The lists read marks once at start, and Decide now and then, so what the Assistant put away leaves both when its receipt arrives.
  const marked = items.filter(item => item.receipt?.outcome === 'DONE' && (item.receipt.operation === 'ACKNOWLEDGE' || item.receipt.operation === 'SNOOZE')).length;
  useEffect(() => {
    if (marked === 0) return;
    void reloadHandled().catch(() => {});
    window.dispatchEvent(new Event(AGENDA_CHANGED));
  }, [marked]);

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
    // While letters show, a click picks what it lands on instead.
    if ((!focused && !open) || pointing) return;
    const outside = (event: PointerEvent) => {
      if (event.target instanceof Node && root.current?.contains(event.target) !== true) putAway(false);
    };
    window.addEventListener('pointerdown', outside, true);
    return () => window.removeEventListener('pointerdown', outside, true);
  }, [focused, open, pointing, putAway]);

  if (!chatEnabled) {
    return (
      <div className="ask-bar">
        <div className="ask-bar__island">
          <a className="ask-bar__field is-resting" href={settingsRoute('features')} title="Turn on the Assistant in Settings">
            <Sparkle size={16} className="ask-bar__mark" aria-hidden="true" /><span className="ask-bar__hint">Set up the Assistant</span>
          </a>
        </div>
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
  const screenChip = screen !== null && <ContextChip icon={<PanelTop size={14} aria-hidden="true" />} name={refLabel(screen)} removeLabel="Leave what's on screen out"
    onRemove={() => setHiddenScreen(screen)} title="Sent with your words: what this page shows. Remove it to ask without it." />;
  return (
    // Its spot on the top bar, which the island leaves for the top middle while it is used.
    <div className={`ask-bar${active ? ' is-focused' : ''}${closing ? ' is-closing' : ''}${pointing ? ' is-pointing' : ''}`}>
      <div ref={root} className="ask-bar__island" onKeyDown={event => {
        if (event.defaultPrevented || event.key !== 'Escape') return;
        // A list open from one of its buttons closes first; that list hears the key after this.
        if (root.current?.querySelector('[aria-haspopup][aria-expanded="true"]') != null) return;
        event.preventDefault();
        if (event.target === replyInput.current) askNew();
        else putAway(true);
      }}>
        {!active ? (
          <button type="button" className="ask-bar__field is-resting" title="Ask the Assistant (⌘J)" onClick={takeFocus}>
            <Sparkle size={16} className="ask-bar__mark" aria-hidden="true" /><span className="ask-bar__hint">Ask or start a task</span><kbd>⌘J</kbd>
          </button>
        ) : (<>
          <div className="ask-bar__grip" title="Drag to move it · double-click to put it back at the top middle"
            onMouseDown={event => event.preventDefault()}
            onPointerDown={event => {
              const box = root.current?.getBoundingClientRect();
              if (event.button !== 0 || box === undefined || (event.target instanceof Element && event.target.closest('button') !== null)) return;
              grabbed.current = { x: event.clientX - box.left, y: event.clientY - box.top };
              event.currentTarget.setPointerCapture(event.pointerId);
            }}
            onPointerMove={event => {
              const from = grabbed.current;
              const island = root.current;
              if (from === null || island === null) return;
              island.setAttribute('data-moved', '');
              island.style.setProperty('--island-x', `${event.clientX - from.x}px`);
              island.style.setProperty('--island-y', `${event.clientY - from.y}px`);
            }}
            onPointerUp={drop} onLostPointerCapture={drop}
            onDoubleClick={event => { if (!(event.target instanceof Element && event.target.closest('button') !== null)) placeBack(); }}>
            <span className="ask-bar__handle" aria-hidden="true" />
            <IconButton label="Back to the top middle" onClick={event => {
              placeBack();
              // Hidden once back, it gives the caret to the field rather than to nothing.
              if (document.activeElement === event.currentTarget) input.current?.focus();
            }}><ArrowUpToLine size={14} aria-hidden="true" /></IconButton>
          </div>
          {!open && <div className="ask-bar__field">
            <Composer {...suggestions.inputProps} variant="fat" inputRef={input} aria-label="Ask the Assistant" placeholder="Ask a question, or say what needs doing"
              value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024}
              onFocus={event => {
                setFocused(true);
                suggestions.inputProps.onFocus?.(event);
              }}
              onSubmit={() => ask(guess ?? undefined)} submitEnabled={typed !== '' && !sending} submitLabel="Ask the Assistant" submitTitle="Send (Enter)"
              header={<>
                {(target !== null || (screen !== null && about === null)) && <div className="ctx-chips">
                  {target !== null
                    ? <ContextChip icon={<Crosshair size={14} aria-hidden="true" />} name={target.label} removeLabel="Leave what you pointed at out" onRemove={() => setTarget(null)}
                      title="What your words are about. The Assistant reads it as data; only your words ask for anything." />
                    : screenChip}
                </div>}
                <AboutChip about={about} onRemove={() => setAbout(null)} />
                {added.chips}
              </>}
              onPaste={added.paste}
              notice={(added.error ?? error ?? failure) !== null && <p className="assistant-error" role="alert">{added.error ?? error ?? failure}</p>}
              under={<>
                <button type="button" className="agt-compose__chip" title="Shows a letter over each thing on the page you can ask about" onClick={() => {
                  input.current?.focus();
                  setPointing(true);
                }}><Crosshair size={16} aria-hidden="true" />Point at the page<span className="agt-compose__key">⌘J</span></button>
                <RepositoryPicker selected={runsIn ?? onScreenRepo} none="Any repository" onSelect={choice => setRunsIn(choice?.name ?? null)} />
              </>}
              end={<RoleModel type="DEVELOPMENT" />}
              onKeyDown={event => {
                if (picks.keyDown(event)) return;
                suggestions.inputProps.onKeyDown?.(event);
                if (event.defaultPrevented || event.nativeEvent.isComposing) return;
                if (takesSuggestion(event, picks.text)) {
                  event.preventDefault();
                  setDraft(SUGGESTION);
                }
                // Backspace at the start takes the chip next to the caret; held down to clear the words, it stops there.
                else if (event.key === 'Backspace' && !event.repeat && event.currentTarget.selectionStart === 0 && event.currentTarget.selectionEnd === 0
                  && (files.length > 0 || (about ?? target ?? screen) !== null)) {
                  event.preventDefault();
                  const last = files.at(-1);
                  if (last !== undefined) {
                    dropFiles([last]);
                    setFiles(files.slice(0, -1));
                  }
                  else if (about !== null) setAbout(null);
                  else if (target !== null) setTarget(null);
                  else setHiddenScreen(screen);
                }
                else if (event.key === 'Enter' && event.metaKey && typed !== '') {
                  event.preventDefault();
                  ask('ANSWER');
                }
                // With words in the bar, Tab asks for the task as a draft first: the Assistant's notes, which the user looks over and starts.
                else if (event.key === 'Tab' && !event.shiftKey && !event.altKey && !event.ctrlKey && !event.metaKey && typed !== '') {
                  event.preventDefault();
                  ask('BRIEF');
                }
                // Up from the first row is back in the field, where Enter sends the words.
                else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && choices.length > 0) {
                  event.preventDefault();
                  setChosen(at => event.key === 'ArrowDown' ? Math.min(at + 1, choices.length - 1) : Math.max(at - 1, -1));
                }
                else if (event.key === 'Enter' && !event.shiftKey && choices[chosen] !== undefined) {
                  event.preventDefault();
                  choose(choices[chosen]);
                }
              }}>
              <AddWork draft={picks.text} inputRef={input} onDraftChange={picks.change} onAttach={added.attach} />
              {intents.map(intent => {
                const { name, icon: Icon, title: what, key } = INTENTS[intent];
                return <button key={intent} type="button" className="agt-compose__chip" aria-pressed={guess === intent} title={what} disabled={sending || commanded} onClick={() => {
                  if (typed !== '') { ask(intent); return; }
                  setPicked(now => now === intent ? null : intent);
                  input.current?.focus();
                }}><Icon size={16} aria-hidden="true" />{name}{key !== undefined && <span className="agt-compose__key">{key}</span>}</button>;
              })}
            </Composer>
          </div>}
        </>)}
        {suggestions.list !== null && suggestions.list !== false && <div className="ask-bar__suggestions">{suggestions.list}</div>}
        {active && !open && !pointing && !commanded && (choices.length > 0 || typed === '') && (
          <section className="ask-bar__choices" aria-label="Suggestions">
            <div className="ask-bar__section"><span>{target !== null ? `Do with ${target.label}` : typed === '' ? 'Recent' : 'Continue a conversation'}</span>
              {target === null && <button type="button" onClick={() => leave(() => onPage(CONVERSATIONS_ROUTE))}>All conversations</button>}</div>
            {choices.map((choice, index) => {
              const Icon = choice.kind === 'verb' ? INTENTS[choice.verb.intent].icon : choice.summary.running ? LoaderCircle : MessageSquare;
              return (
                <button key={choice.kind === 'verb' ? choice.verb.words : choice.summary.id} type="button" className={`ask-bar__choice${index === chosen ? ' is-chosen' : ''}`}
                  aria-current={index === chosen} onMouseDown={event => event.preventDefault()} onClick={() => choose(choice)}>
                  <Icon size={16} className={choice.kind === 'conversation' && choice.summary.running ? 'is-spinning' : undefined} aria-hidden="true" />
                  <span className="ask-bar__choice-title">{choice.kind === 'verb' ? verbText(choice.verb, typed) : choice.summary.title}</span>
                  <span className="ask-bar__choice-meta">{choice.kind === 'verb' ? INTENTS[choice.verb.intent].name
                    : `${choice.summary.running ? 'Working · ' : ''}${conversationWhen(choice.summary.updatedAt)}`}</span>
                </button>
              );
            })}
          </section>
        )}
        {pointing && <PointOverlay onPick={pick} onLeave={stopPointing} />}
        {open && (
          <section className="ask-bar__panel" aria-label="Answer">
            <header className="ask-bar__head">
              <Sparkle size={14} className="ask-bar__mark" aria-hidden="true" />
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
                  : <Working label="Sending" />}
              </div>
            </div>
            {notes.map((note, index) => <div key={index} className="assistant-waiting-line">{note}</div>)}
            {(replyAdded.error ?? error ?? failure) !== null && <p className="assistant-error" role="alert">{replyAdded.error ?? error ?? failure}</p>}
            <Composer variant="thin" inputRef={replyInput} header={replyAdded.chips} onPaste={replyAdded.paste}
              add={<AttachButton title="Add files or photos (⌘U)" enabled={!sending} onAttach={replyAdded.attach} />}
              aria-label="Ask a follow-up" placeholder="Ask a follow-up" value={reply} maxLength={16 * 1024} busy={sending}
              onChange={event => setReply(event.target.value)} onSubmit={followUp} submitEnabled={reply.trim() !== '' && !sending} showSubmit={!stopping}
              submitLabel={busy ? 'Send after the current reply' : 'Send the follow-up'} submitTitle={busy ? 'Answers after the current reply (Enter)' : 'Send (Enter)'}
              trailingActions={stopping && <StopButton variant="thin" label="Stop this reply" onStop={stop} />}
              end={<>
                {screenChip}
                {items.length > 0 && <button type="button" className="agt-compose__chip" onClick={() => leave(() => onPage(conversationRoute(conversation)))}>
                  Open conversation<ArrowUpRight size={16} aria-hidden="true" /></button>}
              </>}>
              <button type="button" className="agt-compose__chip" title="Ask something new (Esc); this one is kept" onClick={askNew}><SquarePen size={16} aria-hidden="true" />New question</button>
            </Composer>
          </section>
        )}
      </div>
    </div>
  );
}
