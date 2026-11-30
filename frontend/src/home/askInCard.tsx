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
import {
  ArrowUp, Asterisk, Bot, ChevronDown, ChevronRight, CornerLeftDown, CornerLeftUp, CornerRightDown, CornerRightUp, LoaderCircle,
  MessageCircleQuestion, MessagesSquare, Sparkles, type LucideIcon,
} from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import Composer from '../Composer';
import { renderMarkdown } from '../agents/markdown';
import { readRecentAgentHistory } from '../agents/model';
import { projectTranscript } from '../agents/transcript';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { plainLine } from '../assistant/Cards';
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
  composerFirst?: boolean;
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

/** Who answers in a card: the Assistant for decisions and picks, the reviewer for a finding, or an agent the user's words name first. */
export type Answerer = { name: string; icon: LucideIcon; tone: 'assistant' | 'reviewer' | 'dev' };

export const ASSISTANT: Answerer = { name: 'Assistant', icon: Sparkles, tone: 'assistant' };
export const REVIEWER: Answerer = { name: 'Reviewer', icon: Asterisk, tone: 'reviewer' };
export const DEV: Answerer = { name: 'Dev agent', icon: Bot, tone: 'dev' };

const MENTION = /^\s*@(dev|reviewer)\b/i;

/** Who words sent from a card go to: the agent they name first, else the card's own answerer. */
const addressee = (text: string, card: Answerer): Answerer => {
  const named = MENTION.exec(text)?.[1].toLowerCase();
  return named === 'dev' ? DEV : named === 'reviewer' ? REVIEWER : card;
};

/** An agent of the card that its Assistant composer offers as "@dev" or "@reviewer": words that name it first go to it, with no model between. */
export type CardAgent = { mention: 'dev' | 'reviewer'; who: Answerer; detail: string };

/** The questions a pick offers before anything is typed. */
export const PICK_QUESTIONS = ['What’s this item?', 'Why does it need me?', 'Why do you recommend it?'];

/** `from` is the agent that answered, where it was not the card's own answerer. */
export type ThreadMessage = { id: string; mine: boolean; text: string; at: string; failed: boolean; from?: Answerer };

/** A pick's questions until its thread has its first question. */
export const pickQuestions = (thread: { messages: ThreadMessage[]; running: boolean }): string[] =>
  thread.messages.length === 0 && !thread.running ? PICK_QUESTIONS : [];

/**
 * The turn that words sent straight to an agent began, under its receipt's id. The dev agent's receipt names the turn. The reviewer's
 * names only the review, where its words may wait behind a turn at work, so that turn is found by the words.
 */
type AgentTurn = { receipt: string } & ({ taskId: string; turnId: string } | { reviewId: string; words: string; since: string });

const agentOf = (turn: AgentTurn): Answerer => 'turnId' in turn ? DEV : REVIEWER;

/** What the agent said in such a turn once it ended; no text when its answer is out of the history's reach. */
export type AgentAnswer = { ended: boolean; text: string | null; at: string | null };

function agentTurn(item: AssistantItemDto): AgentTurn | null {
  const receipt = item.kind === 'RECEIPT' ? item.receipt : null;
  const target = receipt?.target;
  if (receipt == null || target?.id == null) return null;
  const who = addressee(receipt.words ?? '', ASSISTANT);
  if (who === DEV && target.kind === 'TASK' && receipt.turnId != null) return { receipt: item.id, taskId: target.id, turnId: receipt.turnId };
  // Words that started a review are its focus: the review itself answers them, as a card of its own.
  return who === REVIEWER && target.kind === 'REVIEW' && receipt.operation === 'REPLY_TO_TASK'
    ? { receipt: item.id, reviewId: target.id, words: (receipt.words ?? '').replace(MENTION, '').trim(), since: item.at } : null;
}

/**
 * The messages a card's thread shows: the user's words and the answers, in order. A receipt answers only words no reply answered, and
 * while the Assistant is still answering, its reply may yet come. Words sent straight to an agent show that agent's own answer, not the
 * receipt that they were sent: nothing until its turn ends, and the receipt only where the answer cannot be read.
 */
export function threadMessages(items: AssistantItemDto[], running = false, answers: Record<string, AgentAnswer> = {}): ThreadMessage[] {
  const said = items.filter(item => item.kind === 'USER' || item.kind === 'REPLY' || item.kind === 'FAILURE' || item.kind === 'RECEIPT');
  return said.filter((item, index) => {
    if (item.kind !== 'RECEIPT') return true;
    const next = said.slice(index + 1).find(each => each.kind !== 'RECEIPT');
    return next === undefined ? !running : next.kind === 'USER';
  })
    .flatMap(item => {
      const turn = agentTurn(item);
      const answer = turn === null ? undefined : answers[turn.receipt];
      if (turn !== null && answer?.text != null) return [{ id: item.id, mine: false, text: answer.text, at: answer.at ?? item.at, failed: false, from: agentOf(turn) }];
      return turn !== null && answer?.ended !== true ? [] : [{ id: item.id, mine: item.kind === 'USER', text: item.text, at: item.at, failed: item.kind === 'FAILURE' }];
    });
}

/** The reviewer's turn starts just before its receipt is written. */
const SENT_SLACK_MS = 60_000;

/** Where an agent's turn stands, and what it said once it ended. */
export async function readAnswer(turn: AgentTurn): Promise<AgentAnswer> {
  if ('turnId' in turn) {
    const { endedAt } = await window.bridge.getAgentTurn(turn.turnId);
    const read = endedAt === null ? undefined : projectTranscript((await window.bridge.readAgentHistory(turn.taskId)).events).find(each => each.turnId === turn.turnId);
    return { ended: endedAt !== null, text: read?.answer?.text ?? null, at: endedAt };
  }
  const review = await window.bridge.getAgentReview(turn.reviewId);
  // At work, the reviewer is on these words or on what they wait behind; its history is read once it rests.
  if (review.activeTurn !== null) return { ended: false, text: null, at: null };
  const { page, earlier } = await readRecentAgentHistory(window.bridge, review.task.id);
  const from = Date.parse(turn.since) - SENT_SLACK_MS;
  const read = projectTranscript([...earlier, page].flatMap(each => each.events))
    .find(each => each.startedAt !== null && Date.parse(each.startedAt) >= from && each.users.some(user => user.text.trim() === turn.words));
  // Not found with nothing queued, the turn is older than the history read here.
  if (read === undefined) return { ended: review.queuedInputIds.length === 0, text: null, at: null };
  return { ended: read.endedAt !== null, text: read.answer?.text ?? null, at: read.endedAt };
}

/** Follows the agents' turns until each ends, then keeps its answer, read from the agent's own transcript. */
function useAgentAnswers(turns: AgentTurn[]): Record<string, AgentAnswer> {
  const [answers, setAnswers] = useState<Record<string, AgentAnswer>>({});
  const open = JSON.stringify(turns.filter(turn => answers[turn.receipt]?.ended !== true));
  useEffect(() => open === '[]' ? undefined : pollVisible(async () => {
    for (const turn of JSON.parse(open) as AgentTurn[]) {
      try {
        const answer = await readAnswer(turn);
        setAnswers(current => ({ ...current, [turn.receipt]: answer }));
      }
      catch { /* The thread waits for a read that answers. */ }
    }
  }, 3000), [open]);
  return answers;
}

/**
 * The Assistant conversation about what a card is about, kept under that ref (`pr:owner/repo#7`, `task:…`), so every card about it shows
 * the same thread: the words sent from a pull request's card, and the dev agent's answer, are still there on the card its answer raises.
 * The Mac keeps it a week and its phones share it; it is read when the card shows a thread, followed while it answers, and begun by the
 * first question.
 */
export function useCardThread(key: string, active: boolean) {
  const [id, setId] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    setId(null);
    window.bridge.cardThread(key, false).then(found => { if (live) setId(found); }, () => {});
    return () => { live = false; };
  }, [key]);
  const [view, setView] = useState<AssistantViewDto | null>(null);
  // The words on their way, shown in the thread until the conversation holds them.
  const [sending, setSending] = useState<{ text: string; at: string } | null>(null);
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
    setSending({ text, at: new Date().toISOString() });
    setError(null);
    try {
      const conversation = id ?? await window.bridge.cardThread(key, true);
      if (conversation === null) return false;
      if (id === null) setId(conversation);
      await window.bridge.sendAssistantMessage(conversation, text, visible, onScreen, crypto.randomUUID());
      setView(await window.bridge.getAssistantConversation(conversation));
      return true;
    }
    catch (cause) {
      setError(errorMessage(cause));
      return false;
    }
    finally { setSending(null); }
  }, [id, key]);
  const turns = (view?.items ?? []).flatMap(item => agentTurn(item) ?? []);
  const answers = useAgentAnswers(turns);
  const messages = view === null ? [] : threadMessages(view.items, running, answers);
  const working = turns.find(turn => answers[turn.receipt]?.ended === false);
  return {
    messages: sending === null ? messages : [...messages, { id: 'sending', mine: true, text: sending.text, at: sending.at, failed: false }],
    running: running || sending !== null,
    /** Who the thread waits on: whom the words on their way name, the Assistant while it answers, or the agent at work. */
    waiting: sending !== null ? addressee(sending.text, ASSISTANT) : running ? ASSISTANT : working !== undefined ? agentOf(working) : null,
    error,
    send,
  };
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
export function CardThread({ messages, active, waiting, answerer }: {
  messages: ThreadMessage[];
  active: boolean;
  /** Who is answering now, if anyone. */
  waiting: Answerer | null;
  answerer: Answerer;
}) {
  const [open, setOpen] = useState(false);
  const { viewer } = useAsk();
  if (messages.length === 0 && waiting === null) return null;
  const last = messages.at(-1);
  const shown = active || open || waiting !== null;
  return (
    <div className="card-thread">
      {!active && messages.length > 0 && (
        <button type="button" className="card-thread__fold" aria-expanded={open} title={open ? 'Fold the conversation' : 'Show the conversation'} onClick={() => setOpen(value => !value)}>
          {open ? <ChevronDown size={14} className="card-thread__chevron" aria-hidden="true" /> : <ChevronRight size={14} className="card-thread__chevron" aria-hidden="true" />}
          <MessagesSquare size={14} className="card-thread__icon" aria-hidden="true" />
          <span className="card-thread__count">{messages.length} {messages.length === 1 ? 'message' : 'messages'}</span>
          {last !== undefined && <span className="card-thread__last">{last.mine ? 'You' : (last.from ?? answerer).name}: {last.mine ? last.text : plainLine(last.text)}</span>}
        </button>
      )}
      {shown && (
        <div className="card-thread__log" role="log" aria-label={`Conversation with ${answerer.name}`}>
          {messages.map(message => {
            const who = message.from ?? answerer;
            return (
              <div key={message.id} className={`card-thread__message${message.failed ? ' is-failed' : ''}`}>
                {message.mine
                  ? <Avatar login={viewer?.login ?? 'you'} avatarUrl={viewer?.avatarUrl} size={22} className="card-thread__avatar" />
                  : <span className={`card-thread__tile is-${who.tone}`} aria-hidden="true"><who.icon size={13} /></span>}
                <span className="card-thread__who"><span>{message.mine ? 'You' : who.name}</span><span className="card-thread__when">{relativeTime(message.at, { suffix: false })}</span></span>
                <div className="card-thread__text">{message.mine || message.failed ? message.text : renderMarkdown(message.text)}</div>
              </div>
            );
          })}
          {waiting !== null && (
            <div className="card-thread__typing">
              <LoaderCircle size={13} className="card-thread__spin" aria-hidden="true" />{waiting.name} {waiting === ASSISTANT ? 'is replying…' : 'is working…'}
            </div>
          )}
        </div>
      )}
    </div>
  );
}

/**
 * The composer inside a card: who answers and what about, Leave to send it back to Home, the quick questions a pick offers, then the
 * draft. Enter sends; Esc leaves.
 */
export function CardComposer({ id, answerer: card, agents = [], about, placeholder, quick = [], error, busy, onSend }: {
  id: string;
  answerer: Answerer;
  /** The card's own agents, which "@" offers. */
  agents?: CardAgent[];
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
  const suggestions = useTaskSuggestions({ draft, onDraftChange: setDraft, inputRef: input, disabled: busy, backport: false, artifacts: false,
    agents: agents.map(agent => ({ name: agent.mention, detail: agent.detail, icon: agent.who.icon })) });
  // Words that name an agent first go to it, so the head and the send button name it in place of the card's own answerer.
  const named = /^\s*@(\S+)/.exec(draft)?.[1].toLowerCase();
  const answerer = agents.find(agent => agent.mention === named)?.who ?? card;
  const send = (text: string) => {
    const words = text.trim();
    if (words === '' || busy) return;
    // The words move to the thread at once; a failed send puts them back unless something new was typed meanwhile.
    setDraft('');
    void onSend(words).then(sent => { if (!sent) setDraft(current => current === '' ? words : current); });
  };
  const Icon = answerer.icon;
  const Back = ask.composerFirst ? CornerRightUp : CornerRightDown;
  return (
    <div className="card-composer" data-ask={id}>
      <div className="card-composer__head">
        <span className="card-composer__to">To</span>
        <span className={`card-composer__who is-${answerer.tone}`}><Icon size={12} aria-hidden="true" />{answerer.name}</span>
        <span className="card-composer__about" title={about}>{about}</span>
        <span className="upfront__spacer" />
        <button type="button" className="card-composer__leave" title="Move the composer back to Home (Esc)" onMouseDown={event => event.preventDefault()} onClick={ask.leave}>
          <Back size={13} aria-hidden="true" />Leave<kbd>Esc</kbd>
        </button>
      </div>
      {quick.length > 0 && draft === '' && (
        <div className="card-composer__quick">
          {quick.map(question => <button key={question} type="button" disabled={busy} onMouseDown={event => event.preventDefault()} onClick={() => send(question)}>{question}</button>)}
        </div>
      )}
      <Composer {...suggestions.inputProps} className="card-composer__box" inputRef={input} aria-label={placeholder} placeholder={placeholder} rows={2}
        value={draft} maxLength={16 * 1024} busy={busy} header={suggestions.list} onSubmit={() => send(draft)} submitEnabled={draft.trim() !== '' && !busy}
        submitLabel={`Send to the ${answerer.name}`} submitTitle="Send (Enter)" submitContent={<ArrowUp size={15} aria-hidden="true" />}
        onKeyDown={event => {
          // An open "@" list takes Esc first, to close.
          suggestions.inputProps.onKeyDown?.(event);
          if (event.key !== 'Escape' || event.defaultPrevented) return;
          event.preventDefault();
          event.stopPropagation();
          ask.leave();
        }}>
        <span className="card-composer__hint">{agents.length === 0 ? 'Enter to send · Shift+Enter for a new line'
          : `Type ${agents.map(agent => `@${agent.mention}`).join(' or ')} to send straight to it · Enter to send`}</span>
        <span className="upfront__spacer" />
      </Composer>
      {error !== null && <p className="card-composer__error" role="alert">{error}</p>}
    </div>
  );
}

/** Where Home's composer was while it is in a card: a click brings it back, as Esc does. */
export function AskAwayBar({ onBack }: { onBack: () => void }) {
  const { composerFirst } = useAsk();
  const Direction = composerFirst ? CornerLeftDown : CornerLeftUp;
  return (
    <button type="button" className="ask-away" title="Bring the composer back here (Esc)" onClick={onBack}>
      <Direction size={14} aria-hidden="true" /><span className="ask-away__text">The composer is in the card {composerFirst ? 'below' : 'above'}</span>
      <span className="upfront__spacer" /><span className="ask-away__hint">Click or Esc to bring it back</span>
    </button>
  );
}

/** What a card adds while asking: the pill, its thread, and the composer once it holds it. */
export type CardAsk = { pill: ReactNode; thread: ReactNode; composer: ReactNode | null; active: boolean };
