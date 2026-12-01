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
import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Asterisk, Bot, ChevronRight, LoaderCircle, MessagesSquare, Sparkles, type LucideIcon } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import { renderMarkdown } from '../agents/markdown';
import { readRecentAgentHistory } from '../agents/model';
import { projectTranscript } from '../agents/transcript';
import { plainLine } from '../assistant/Cards';
import { errorMessage } from '../errorMessage';
import { pollVisible } from '../ide/pollVisible';
import type { AssistantItemDto, AssistantViewDto } from '../types';
import { NEW_ASK, focusComposer, keepDraft, useAskTarget } from './askTarget';
import { suggestedWords, withCodeKept } from './commentWords';

/**
 * Asking on Home: its one composer asks about the card on screen. The card's conversation takes its middle's place once something is
 * asked, until Esc, Back to the card, another card or the card being resolved. Without the card, its words start a conversation, which
 * shows in place of the cards.
 */
export type Ask = {
  /** The Assistant can be messaged. When it cannot, only a review's comments can be asked about: their reviewer takes those itself. */
  enabled: boolean;
  /** The card whose conversation shows, or `card:finding` for the comment of a review card being asked about. */
  id: string | null;
  /** What the composer holds words for, typed or still being spoken. Their card stays on screen until they are sent or cleared. */
  writing: string | null;
  /** The composer leaves out the card on screen. */
  alone: boolean;
  /** A conversation shows in place of the cards. */
  chatting: boolean;
  move: (event: AskEvent) => void;
  /** Shows a card's conversation, or asks about a comment of it. */
  enter: (id: string) => void;
  /** Back to the card or the cards, or on to another: the composer is about the card on screen, unless it holds a new conversation's words. */
  leave: () => void;
  write: (id: string | null) => void;
  setAlone: (alone: boolean) => void;
  /** Asks about one line of a card. */
  quote: (id: string, line: string) => void;
  /** Shows a conversation in place of the cards. */
  chat: () => void;
  viewer: { login: string; avatarUrl: string | null } | null;
};

const nothing = () => {};

export const NO_ASK: Ask = { enabled: true, id: null, writing: null, alone: false, chatting: false, move: nothing, enter: nothing, leave: nothing, write: nothing,
  setAlone: nothing, quote: nothing, chat: nothing, viewer: null };

export const AskContext = createContext<Ask>(NO_ASK);

/** What moves the asking: a card's conversation or a comment, the way back, the card being resolved, or another comment's header in the same review card. */
export type AskEvent = { type: 'enter'; id: string } | { type: 'leave' } | { type: 'resolve'; key: string } | { type: 'header'; card: string; finding: string };

/**
 * What is asked about after an event: the card or comment entered, or nothing after Esc, Back to the card, or the card being resolved. A
 * comment's header in the review card it is in carries it to that comment; nothing else moves it, not even losing focus.
 */
export function askAfter(current: string | null, event: AskEvent): string | null {
  switch (event.type) {
    case 'enter': return event.id;
    case 'leave': return null;
    case 'resolve': return current !== null && (current === event.key || current.startsWith(`${event.key}:`)) ? null : current;
    case 'header': return current !== null && current.startsWith(`${event.card}:`) ? `${event.card}:${event.finding}` : current;
  }
}

/** Holds what Home asks about, for its cards and its composer. */
export function AskProvider({ enabled = true, viewer, children }: { enabled?: boolean; viewer: Ask['viewer']; children: ReactNode }) {
  const [id, setId] = useState<string | null>(null);
  const [writing, setWriting] = useState<string | null>(null);
  const written = useRef<string | null>(null);
  const [alone, setAlone] = useState(false);
  const [chatting, setChatting] = useState(false);
  const actions = useMemo(() => {
    const move = (event: AskEvent) => setId(current => askAfter(current, event));
    return {
      move, setAlone,
      leave: () => {
        setChatting(false);
        move({ type: 'leave' });
        if (written.current !== NEW_ASK) setAlone(false);
      },
      write: (next: string | null) => { written.current = next; setWriting(next); },
      enter: (next: string) => { setAlone(false); move({ type: 'enter', id: next }); },
      quote: (card: string, line: string) => { keepDraft(card, { line }); setAlone(false); focusComposer(); },
      chat: () => { move({ type: 'leave' }); setChatting(true); },
    };
  }, []);
  const ask = useMemo<Ask>(() => ({ enabled, id, writing, alone, chatting, viewer, ...actions }), [enabled, id, writing, alone, chatting, viewer, actions]);
  // Esc goes back to the card or the cards, unless a layer over Home answers it first.
  const away = id !== null || chatting;
  useEffect(() => {
    if (!away) return;
    const back = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented || document.querySelector('[role="dialog"][aria-modal="true"], .zoom-card') !== null) return;
      event.preventDefault();
      actions.leave();
    };
    window.addEventListener('keydown', back);
    return () => window.removeEventListener('keydown', back);
  }, [away, actions]);
  return <AskContext.Provider value={ask}>{children}</AskContext.Provider>;
}

export const useAsk = (): Ask => useContext(AskContext);

/** Who answers in a card: the Assistant for decisions and picks, the reviewer for a finding, or an agent the user's words name first. */
export type Answerer = { name: string; icon: LucideIcon; tone: 'assistant' | 'reviewer' | 'dev' };

export const ASSISTANT: Answerer = { name: 'Assistant', icon: Sparkles, tone: 'assistant' };
export const REVIEWER: Answerer = { name: 'Reviewer', icon: Asterisk, tone: 'reviewer' };
export const DEV: Answerer = { name: 'Dev agent', icon: Bot, tone: 'dev' };

/** An agent named first, alone or before a space, exactly as the backend reads it: words that only start like a name go to the Assistant. */
const MENTION = /^\s*@(dev|reviewer)(?:\s+|$)/i;

/** Who words sent from a card go to: the agent they name first, else the card's own answerer. */
const addressee = (text: string, card: Answerer): Answerer => {
  const named = namedFirst(text);
  return named === 'dev' ? DEV : named === 'reviewer' ? REVIEWER : card;
};

/** An agent of the card that the composer offers, and takes as "@dev" or "@reviewer": words that name it first go to it, with no model between. */
export type CardAgent = { mention: 'dev' | 'reviewer'; who: Answerer; detail: string };

/** The agent the words name first. */
export const namedFirst = (text: string): CardAgent['mention'] | null => {
  const named = MENTION.exec(text)?.[1].toLowerCase();
  return named === 'dev' || named === 'reviewer' ? named : null;
};

/** The words without the agent they name first. */
export const withoutName = (text: string): string => text.replace(MENTION, '');

/**
 * Words as they are sent. Only a name at the very start sends them to an agent, so it leads, then the line they are about, then the words.
 * A name typed first wins over the agent picked.
 */
export function askText(text: string, picked: CardAgent['mention'] | null, line: string): string {
  const name = namedFirst(text) ?? picked;
  const words = withoutName(text).trim();
  return [name === null ? '' : `@${name} `, line === '' ? '' : `${line.split('\n').map(each => `> ${each}`).join('\n')}\n\n`, words].join('').trim();
}

/** What words quote before anything else, and the words. */
function quotedFirst(text: string): { line: string; words: string } {
  const lines = text.split('\n');
  const end = lines.findIndex(each => !each.startsWith('> '));
  const words = lines.slice(Math.max(end, 0)).join('\n').trim();
  return end < 1 || words === '' ? { line: '', words: lines.join('\n').trim() }
    : { line: lines.slice(0, end).map(each => each.slice(2)).join('\n'), words };
}

/** Words as a conversation shows them: who they went to, the line they are about, and what was said. */
export const askedWords = (text: string): { to: Answerer; line: string; words: string } => ({ to: addressee(text, ASSISTANT), ...quotedFirst(withoutName(text)) });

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
    ? { receipt: item.id, reviewId: target.id, words: withoutName(receipt.words ?? '').trim(), since: item.at } : null;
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

/** Leaves a card's conversation for the card, or a conversation shown in their place for the cards. */
export function AskBack({ label = 'Back to the card' }: { label?: string }) {
  const ask = useAsk();
  return <Button variant="ghost" size="sm" type="button" className="ask-back" title={`${label} (Esc)`} onClick={ask.leave}>{label}</Button>;
}

/** A card's conversation on one line, which opens it: who is answering, or how many messages and the last one. */
export function ThreadLine({ id, messages, waiting }: { id: string; messages: ThreadMessage[]; waiting: Answerer | null }) {
  const ask = useAsk();
  const last = messages.at(-1);
  if (last === undefined && waiting === null) return null;
  return (
    <button type="button" className="card-thread__fold" title="Show the conversation" onClick={() => ask.enter(id)}>
      {waiting === null ? <MessagesSquare size={14} className="card-thread__icon" aria-hidden="true" />
        : <LoaderCircle size={14} className="card-thread__icon card-thread__spin" aria-hidden="true" />}
      <span className="card-thread__count">{messages.length} {messages.length === 1 ? 'message' : 'messages'}</span>
      <span className="card-thread__last">{waiting !== null ? `${waiting.name} is working on it` : last === undefined ? ''
        : last.mine ? `You: ${askedWords(last.text).words}` : `${(last.from ?? ASSISTANT).name}: ${plainLine(last.text)}`}</span>
      <ChevronRight size={14} className="card-thread__icon" aria-hidden="true" />
    </button>
  );
}

function Said({ who, children }: { who: Answerer; children: ReactNode }) {
  const Icon = who.icon;
  return (
    <div className="card-thread__answer">
      <span className={`card-thread__mark is-${who.tone}`} aria-hidden="true"><Icon size={16} /></span>
      <div className="card-thread__said"><span className="card-thread__who">{who.name}</span>{children}</div>
    </div>
  );
}

/** A card's conversation: the user's words across from the answers, each answer under its agent's name. It shows the newest from its start. */
export function CardThread({ messages, waiting, only, label = 'Conversation', use }: {
  messages: ThreadMessage[];
  /** Who is answering now, if anyone. */
  waiting: Answerer | null;
  /** The one agent every word goes to as it is, so a name in it is the user's own. */
  only?: Answerer;
  label?: string;
  /** Offers the words an agent suggests for the comment in the box, which holds `text`. Nothing is posted. */
  use?: { text: string; locked: boolean; onUse: (words: string, by: string) => void };
}) {
  const log = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const newest = log.current?.lastElementChild;
    if (log.current !== null && newest instanceof HTMLElement) log.current.scrollTop = newest.offsetTop;
  }, [messages.length, waiting]);
  return (
    <div ref={log} className="card-thread" role="log" aria-label={label} tabIndex={0}>
      {messages.map(message => {
        const when = relativeTime(message.at);
        if (!message.mine) {
          const who = message.from ?? only ?? ASSISTANT;
          const { said, words } = use === undefined || message.failed ? { said: message.text, words: [] } : suggestedWords(message.text);
          return <Said key={message.id} who={who}>
            {said !== '' && <div className={`card-thread__text${message.failed ? ' is-failed' : ''}`} title={when}>{message.failed ? said : renderMarkdown(said)}</div>}
            {use !== undefined && words.map((each, index) => {
              const next = withCodeKept(each, use.text);
              const used = next.trim() === use.text.trim();
              return (
                <div key={index} className="card-thread__words">
                  <p>{each}</p>
                  <Button variant="ghost" size="sm" type="button" disabled={use.locked || used} title={`Puts these words in the box${next === each ? '' : ' and keeps its code'}. Nothing is posted.`}
                    onClick={() => use.onUse(next, who.name)}>{used ? 'Used' : 'Use'}</Button>
                </div>
              );
            })}
          </Said>;
        }
        const { to, line, words } = only === undefined ? askedWords(message.text) : { to: only, ...quotedFirst(message.text) };
        return (
          <div key={message.id} className="card-thread__asked">
            {line !== '' && <span className="card-thread__quoted" title={line}>{line}</span>}
            <span className="card-thread__bubble" title={`To the ${to.name} · ${when}`}><span className="sr-only">You, to the {to.name}: </span>{words}</span>
          </div>
        );
      })}
      {waiting !== null && <Said who={waiting}>
        <span className="card-thread__typing"><LoaderCircle size={16} className="card-thread__spin" aria-hidden="true" />Working on it</span>
      </Said>}
    </div>
  );
}

/** What a card shows of asking about it: its conversation with the way back, or the line that opens it, and what asks about one line of it. */
export type CardAsk = { active: boolean; line: ReactNode; thread: ReactNode; back: ReactNode; quote?: (line: string) => void };

/** Makes a card on screen what Home's composer asks about. Every card about `itemRef` shows its one conversation. */
export function useCardAsk({ id, itemRef, about, agents, visible, quick = false }: {
  id: string;
  itemRef: string;
  about: { label: string; tip: string };
  agents: CardAgent[];
  /** The card as the Assistant knows it. */
  visible: string;
  quick?: boolean;
}): CardAsk {
  const ask = useAsk();
  const active = ask.id === id;
  const thread = useCardThread(itemRef, active);
  useAskTarget({ id, about, answerer: ASSISTANT, agents, quick: quick ? pickQuestions(thread) : [], busy: thread.running,
    error: thread.error, onSend: text => thread.send(text, [visible], itemRef) });
  return {
    active,
    line: active ? null : <ThreadLine id={id} messages={thread.messages} waiting={thread.waiting} />,
    thread: active ? <CardThread messages={thread.messages} waiting={thread.waiting} /> : null,
    back: active ? <AskBack /> : null,
    quote: ask.enabled ? line => ask.quote(id, line) : undefined,
  };
}
