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
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { ArrowUp, Asterisk, ChevronDown, ChevronRight, CornerLeftUp, CornerRightDown, LoaderCircle, MessageCircleQuestion, MessagesSquare, Sparkles, type LucideIcon } from 'lucide-react';
import { relativeTime } from '@bytequay/ui/relativeTime';
import Avatar from '../Avatar';
import Composer from '../Composer';
import { renderMarkdown } from '../agents/markdown';
import { errorMessage } from '../errorMessage';
import { pollVisible } from '../ide/pollVisible';
import type { AssistantItemDto, AssistantViewDto } from '../types';

/**
 * Asking inside a card: Home's composer moves into the card the user asks about and back. One card holds it at a time; Esc, Leave,
 * the dashed bar where the composer was, or resolving the card brings it back. Losing focus does not.
 */
export type Ask = {
  /** The card holding the composer, or `card:finding` for a finding of a review card. */
  id: string | null;
  move: (event: AskEvent) => void;
  enter: (id: string) => void;
  leave: () => void;
  /** Whose words the thread shows as "You". */
  viewer: { login: string; avatarUrl: string | null } | null;
};

export const AskContext = createContext<Ask>({ id: null, move: () => {}, enter: () => {}, leave: () => {}, viewer: null });

/** What moves the composer: a card's Ask, a way back, the card being resolved, or another finding's header in the same review card. */
export type AskEvent = { type: 'enter'; id: string } | { type: 'leave' } | { type: 'resolve'; key: string } | { type: 'header'; card: string; finding: string };

/**
 * Where the composer is after an event: in the card asked about, or back on Home after Esc, Leave, the dashed bar, or the card being
 * resolved. A finding's header in the review card it is in carries it to that finding; nothing else moves it, not even losing focus.
 */
export function askAfter(current: string | null, event: AskEvent): string | null {
  switch (event.type) {
    case 'enter': return event.id;
    case 'leave': return null;
    case 'resolve': return current !== null && (current === event.key || current.startsWith(`${event.key}:`)) ? null : current;
    case 'header': return current !== null && current.startsWith(`${event.card}:`) ? `${event.card}:${event.finding}` : current;
  }
}

export const useAsk = (): Ask => useContext(AskContext);

/** Who answers in a card: the Assistant for decisions and picks, the reviewer for a finding. */
export type Answerer = { name: string; icon: LucideIcon; tone: 'assistant' | 'reviewer' };

export const ASSISTANT: Answerer = { name: 'Assistant', icon: Sparkles, tone: 'assistant' };
export const REVIEWER: Answerer = { name: 'Reviewer', icon: Asterisk, tone: 'reviewer' };

/** The questions a pick offers before anything is typed. */
export const PICK_QUESTIONS = ['What’s this item?', 'Why does it need me?', 'Why do you recommend it?'];

const THREADS_KEY = 'bytequay.home.cardThreads';
const THREAD_DAYS_MS = 7 * 24 * 60 * 60 * 1000;

type Threads = Record<string, { id: string; at: number }>;

function storedThreads(): Threads {
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(THREADS_KEY) ?? '{}');
    return parsed !== null && typeof parsed === 'object' ? parsed as Threads : {};
  }
  catch { return {}; }
}

/** The Assistant conversation a card's questions go to, kept on this Mac a week so the card shows its thread when it comes back. */
function threadOf(key: string, create: boolean): string | null {
  const threads = storedThreads();
  const known = threads[key]?.id ?? null;
  if (known !== null || !create) return known;
  const id = crypto.randomUUID();
  const now = Date.now();
  const kept = Object.fromEntries(Object.entries(threads).filter(([, thread]) => now - thread.at < THREAD_DAYS_MS));
  try { window.localStorage.setItem(THREADS_KEY, JSON.stringify({ ...kept, [key]: { id, at: now } })); }
  catch { /* The thread still holds for this visit. */ }
  return id;
}

export type ThreadMessage = { id: string; mine: boolean; text: string; at: string; failed: boolean };

/** The messages a card's thread shows: the user's words and the answers, in order. */
export function threadMessages(items: AssistantItemDto[]): ThreadMessage[] {
  return items.filter(item => item.kind === 'USER' || item.kind === 'REPLY' || item.kind === 'FAILURE')
    .map(item => ({ id: item.id, mine: item.kind === 'USER', text: item.text, at: item.at, failed: item.kind === 'FAILURE' }));
}

/** A card's own Assistant conversation: read when the card shows a thread, followed while it answers, and begun by the first question. */
export function useCardThread(key: string, active: boolean) {
  const [id, setId] = useState<string | null>(() => threadOf(key, false));
  const [view, setView] = useState<AssistantViewDto | null>(null);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(async () => {
    if (id === null) return;
    try { setView(await window.bridge.getAssistantConversation(id)); }
    catch { /* The thread on screen stays until the next read. */ }
  }, [id]);
  useEffect(() => { void load(); }, [load]);
  const running = view?.running === true;
  useEffect(() => id !== null && (running || active) ? pollVisible(load, running ? 1000 : 5000) : undefined, [id, load, running, active]);
  const send = useCallback(async (text: string, visible: string[], onScreen: string | null): Promise<boolean> => {
    const conversation = id ?? threadOf(key, true);
    if (conversation === null) return false;
    if (id === null) setId(conversation);
    setSending(true);
    setError(null);
    try {
      await window.bridge.sendAssistantMessage(conversation, text, visible, onScreen, crypto.randomUUID());
      setView(await window.bridge.getAssistantConversation(conversation));
      return true;
    }
    catch (cause) {
      setError(errorMessage(cause));
      return false;
    }
    finally { setSending(false); }
  }, [id, key]);
  return { messages: view === null ? [] : threadMessages(view.items), running: running || sending, error, send };
}

/** The Ask pill a card's footer starts with; a click moves the composer into the card. */
export function AskPill({ id, placeholder, tip }: { id: string; placeholder: string; tip?: string }) {
  const ask = useAsk();
  return (
    <button type="button" className="upfront-ask" title={tip ?? `${placeholder} The composer moves into this card.`} onClick={() => ask.enter(id)}>
      <MessageCircleQuestion size={14} aria-hidden="true" /><span>{placeholder}</span>
    </button>
  );
}

/**
 * A card's thread: while the composer is here, or once opened, every message; otherwise one line with how many and the last, which
 * opens without moving the composer.
 */
export function CardThread({ messages, active, running, answerer }: { messages: ThreadMessage[]; active: boolean; running: boolean; answerer: Answerer }) {
  const [open, setOpen] = useState(false);
  const { viewer } = useAsk();
  if (messages.length === 0 && !running) return null;
  const last = messages.at(-1);
  const shown = active || open || running;
  return (
    <div className="card-thread">
      {!active && messages.length > 0 && (
        <button type="button" className="card-thread__fold" aria-expanded={open} title={open ? 'Fold the conversation' : 'Show the conversation'} onClick={() => setOpen(value => !value)}>
          {open ? <ChevronDown size={14} className="card-thread__chevron" aria-hidden="true" /> : <ChevronRight size={14} className="card-thread__chevron" aria-hidden="true" />}
          <MessagesSquare size={14} className="card-thread__icon" aria-hidden="true" />
          <span className="card-thread__count">{messages.length} {messages.length === 1 ? 'message' : 'messages'}</span>
          {last !== undefined && <span className="card-thread__last">{last.mine ? 'You' : answerer.name}: {last.text}</span>}
        </button>
      )}
      {shown && (
        <div className="card-thread__log" role="log" aria-label={`Conversation with ${answerer.name}`}>
          {messages.map(message => (
            <div key={message.id} className={`card-thread__message${message.failed ? ' is-failed' : ''}`}>
              {message.mine
                ? <Avatar login={viewer?.login ?? 'you'} avatarUrl={viewer?.avatarUrl} size={22} className="card-thread__avatar" />
                : <span className={`card-thread__tile is-${answerer.tone}`} aria-hidden="true"><answerer.icon size={13} /></span>}
              <span className="card-thread__who"><span>{message.mine ? 'You' : answerer.name}</span><span className="card-thread__when">{relativeTime(message.at, { suffix: false })}</span></span>
              <div className="card-thread__text">{message.mine || message.failed ? message.text : renderMarkdown(message.text)}</div>
            </div>
          ))}
          {running && <div className="card-thread__typing"><LoaderCircle size={13} className="card-thread__spin" aria-hidden="true" />{answerer.name} is replying…</div>}
        </div>
      )}
    </div>
  );
}

/**
 * The composer inside a card: who answers and what about, Leave to send it back to Home, the quick questions a pick offers, then the
 * draft. Enter sends; Esc leaves.
 */
export function CardComposer({ id, answerer, about, placeholder, quick = [], error, busy, onSend }: {
  id: string;
  answerer: Answerer;
  about: string;
  placeholder: string;
  quick?: string[];
  error: string | null;
  busy: boolean;
  onSend: (text: string) => Promise<boolean>;
}) {
  const ask = useAsk();
  const [draft, setDraft] = useState('');
  const input = useRef<HTMLTextAreaElement>(null);
  useEffect(() => { input.current?.focus(); }, [id]);
  const send = (text: string) => {
    const words = text.trim();
    if (words === '' || busy) return;
    void onSend(words).then(sent => { if (sent) setDraft(current => current.trim() === words ? '' : current); });
  };
  const Icon = answerer.icon;
  return (
    <div className="card-composer" data-ask={id}>
      <div className="card-composer__head">
        <span className="card-composer__to">To</span>
        <span className={`card-composer__who is-${answerer.tone}`}><Icon size={12} aria-hidden="true" />{answerer.name}</span>
        <span className="card-composer__about" title={about}>{about}</span>
        <span className="upfront__spacer" />
        <button type="button" className="card-composer__leave" title="Move the composer back to Home (Esc)" onMouseDown={event => event.preventDefault()} onClick={ask.leave}>
          <CornerRightDown size={13} aria-hidden="true" />Leave<kbd>Esc</kbd>
        </button>
      </div>
      {quick.length > 0 && (
        <div className="card-composer__quick">
          {quick.map(question => <button key={question} type="button" disabled={busy} onMouseDown={event => event.preventDefault()} onClick={() => send(question)}>{question}</button>)}
        </div>
      )}
      <Composer className="card-composer__box" inputRef={input} aria-label={placeholder} placeholder={placeholder} rows={2} value={draft} maxLength={16 * 1024}
        busy={busy} onChange={event => setDraft(event.target.value)} onSubmit={() => send(draft)} submitEnabled={draft.trim() !== '' && !busy}
        submitLabel={`Send to the ${answerer.name}`} submitTitle="Send (Enter)" submitContent={<ArrowUp size={15} aria-hidden="true" />}
        onKeyDown={event => {
          if (event.key !== 'Escape' || event.defaultPrevented) return;
          event.preventDefault();
          event.stopPropagation();
          ask.leave();
        }}>
        <span className="card-composer__hint">Enter to send · Shift+Enter for a new line</span>
        <span className="upfront__spacer" />
      </Composer>
      {error !== null && <p className="card-composer__error" role="alert">{error}</p>}
    </div>
  );
}

/** Where Home's composer was while it is in a card: a click brings it back, as Esc does. */
export function AskAwayBar({ onBack }: { onBack: () => void }) {
  return (
    <button type="button" className="ask-away" title="Bring the composer back here (Esc)" onClick={onBack}>
      <CornerLeftUp size={14} aria-hidden="true" /><span className="ask-away__text">The composer is in the card above</span>
      <span className="upfront__spacer" /><span className="ask-away__hint">Click or Esc to bring it back</span>
    </button>
  );
}

/** What a card adds while asking: the pill, its thread, and the composer once it holds it. */
export type CardAsk = { pill: ReactNode; thread: ReactNode; composer: ReactNode | null; active: boolean };
