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
import { Asterisk, Bot, ChevronRight, CornerDownRight, LoaderCircle, MessagesSquare, Sparkle, type LucideIcon } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import { SharedCount } from '../agents/SharedTalk';
import type { TalkAgent, TalkShareDto } from '../agents/discussions/contracts';
import { plainLine, renderMarkdown } from '../agents/markdown';
import { FileChips, sentFiles, type MessageFile } from '../assistant/MessageFiles';
import { errorMessage } from '../errorMessage';
import { pollVisible } from '../ide/pollVisible';
import type { AssistantItemDto, AssistantViewDto, CardTalkDto } from '../types';
import { focusComposer, keepDraft, useAskTarget } from './askTarget';
import { suggestedWords, withCodeKept } from './commentWords';
import { usePutAway } from './useTodayAgenda';

/**
 * Asking on Home: its one composer asks about the card on screen. The card's conversation takes its middle's place once something is
 * asked, until Esc, Back to the card, another card or the card being resolved. Without the card, its words start a conversation, which
 * shows in place of the cards.
 */
export type Ask = {
  /** The Assistant can be messaged. A thread's private question goes to its own agent, so it never needs this. */
  enabled: boolean;
  /** The card whose conversation shows, or `card:finding` for the comment of a review card being asked about. */
  id: string | null;
  /** What the composer holds words for, typed or still being spoken. Their card stays on screen until they are sent or cleared. */
  writing: string | null;
  move: (event: AskEvent) => void;
  /** Shows a card's conversation, or asks about a comment of it. */
  enter: (id: string) => void;
  /** Back to the card or the cards, or on to another: the composer is about the card on screen. */
  leave: () => void;
  write: (id: string | null) => void;
  /** Asks about one line of a card. */
  quote: (id: string, line: string) => void;
  viewer: { login: string; avatarUrl: string | null } | null;
};

const nothing = () => {};

export const NO_ASK: Ask = { enabled: true, id: null, writing: null, move: nothing, enter: nothing, leave: nothing, write: nothing, quote: nothing, viewer: null };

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
  const actions = useMemo(() => {
    const move = (event: AskEvent) => setId(current => askAfter(current, event));
    return {
      move,
      leave: () => move({ type: 'leave' }),
      write: setWriting,
      enter: (next: string) => move({ type: 'enter', id: next }),
      quote: (card: string, line: string) => { keepDraft(card, { line }); focusComposer(); },
    };
  }, []);
  const ask = useMemo<Ask>(() => ({ enabled, id, writing, viewer, ...actions }), [enabled, id, writing, viewer, actions]);
  // Esc goes back to the card or the cards, unless a layer over Home answers it first.
  const away = id !== null;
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

export const ASSISTANT: Answerer = { name: 'Assistant', icon: Sparkle, tone: 'assistant' };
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

/** Who to ask, with the one who answers pressed. */
export function AskPeople<T extends { who: Answerer; detail: string }>({ people, who, onPick }: { people: readonly T[]; who: Answerer; onPick: (person: T) => void }) {
  return (
    <div className="home-ask__people" role="group" aria-label="Who to ask">
      {people.map(person => (
        <button key={person.who.name} type="button" className={`agt-compose__chip is-${person.who.tone}`} aria-pressed={person.who === who} title={person.detail}
          onClick={() => onPick(person)}>
          <person.who.icon size={16} aria-hidden="true" />{person.who.name}
        </button>
      ))}
    </div>
  );
}

/** The agents that share a talk, as a conversation shows them. */
export const TALK_AGENTS: Record<TalkAgent, Answerer> = { DEVELOPER: DEV, REVIEWER };
export const talkAgentOf = (who: Answerer): TalkAgent | null => who === DEV ? 'DEVELOPER' : who === REVIEWER ? 'REVIEWER' : null;

/** `from` is the agent that answered, where it was not the card's own answerer. */
export type ThreadMessage = { id: string; mine: boolean; text: string; at: string; failed: boolean; from?: Answerer;
  /** What the user's words shared of the talk with the other agent. */
  shared?: TalkShareDto;
  /** The files that went with the user's words. */
  files?: readonly MessageFile[] };

/** The agent that words went straight to, where its answer takes their receipt's place. A review that they started answers as a card of its own. */
function sentTo(item: AssistantItemDto): TalkAgent | null {
  const receipt = item.kind === 'RECEIPT' ? item.receipt : null;
  const named = receipt == null ? null : namedFirst(receipt.words ?? '');
  return named === 'dev' && receipt?.target?.kind === 'TASK' ? 'DEVELOPER'
    : named === 'reviewer' && receipt?.target?.kind === 'REVIEW' && receipt.operation === 'REPLY_TO_TASK' ? 'REVIEWER' : null;
}

type Said = Pick<CardTalkDto, 'answers' | 'shares'>;

/**
 * The messages a card's thread shows: the user's words and the answers, in order. A receipt answers only words no reply answered, and
 * while the Assistant is still answering, its reply may yet come. Words sent straight to an agent show that agent's own answer, not the
 * receipt that they were sent: nothing until its turn ends, and the receipt only where the answer cannot be read. `complete` says that
 * the talk was read with all of these items, so one without an answer, such as a deleted task's, will not get one.
 */
export function threadMessages(items: AssistantItemDto[], running = false, { answers, shares }: Said = { answers: [], shares: [] }, complete = false): ThreadMessage[] {
  const said = items.filter(item => item.kind === 'USER' || item.kind === 'REPLY' || item.kind === 'FAILURE' || item.kind === 'RECEIPT');
  return said.filter((item, index) => {
    if (item.kind !== 'RECEIPT') return true;
    const next = said.slice(index + 1).find(each => each.kind !== 'RECEIPT');
    return next === undefined ? !running : next.kind === 'USER';
  })
    .flatMap((item): ThreadMessage[] => {
      const answer = sentTo(item) === null ? undefined : answers.find(each => each.receiptId === item.id);
      if (answer != null && answer.ended && answer.text !== null && answer.text !== '') {
        return [{ id: item.id, mine: false, text: answer.text, at: answer.at ?? item.at, failed: false, from: TALK_AGENTS[answer.agent] }];
      }
      if (sentTo(item) !== null && !(answer?.ended ?? complete)) return [];
      const share = shares.find(each => each.itemId === item.id);
      return [{ id: item.id, mine: item.kind === 'USER', text: item.text, at: item.at, failed: item.kind === 'FAILURE',
        ...item.files === undefined || item.files.length === 0 ? {} : { files: sentFiles(item.files) },
        ...share === undefined ? {} : { shared: { from: share.from, messages: share.messages } } }];
    });
}

const NO_TALK: CardTalkDto = { answers: [], shares: [], offers: [], startsReview: false };

/** What became of the words sent straight to a card's agents, read when there are new ones and until each has its answer. */
function useCardTalk(conversation: string | null, onScreen: string, items: readonly AssistantItemDto[]): { talk: CardTalkDto; complete: boolean; reread: () => void } {
  const card = JSON.stringify([conversation, onScreen]);
  const sent = items.flatMap(item => sentTo(item) === null ? [] : [item.id]).join();
  const [read, setRead] = useState<{ card: string; sent: string | null; talk: CardTalkDto } | null>(null);
  // What another card's agents said never shows here.
  const known = read?.card === card ? read : null;
  const settled = known?.sent === sent && known.talk.answers.every(answer => answer.ended);
  useEffect(() => conversation === null || sent === '' || settled ? undefined : pollVisible(async () => {
    try {
      const talk = await window.bridge.cardTalk(conversation, onScreen);
      setRead({ card, sent, talk });
    }
    catch { /* The thread waits for a read that answers. */ }
  }, 3000), [conversation, onScreen, card, sent, settled]);
  return { talk: known?.talk ?? NO_TALK, complete: known?.sent === sent, reread: () => setRead(now => now === null ? null : { ...now, sent: null }) };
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
  const [sending, setSending] = useState<{ text: string; at: string; files: readonly MessageFile[] } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(async () => {
    if (id === null) return;
    try { setView(await window.bridge.getAssistantConversation(id)); }
    catch { /* The thread on screen stays until the next read. */ }
  }, [id]);
  useEffect(() => { void load(); }, [load]);
  const running = view?.running === true;
  useEffect(() => id !== null && (running || active) ? pollVisible(load, running ? 1000 : 5000) : undefined, [id, load, running, active]);
  // A card put away leaves with its thread, so only once the answer is whole.
  usePutAway(running || view === null ? [] : view.items);
  const { talk, complete, reread } = useCardTalk(id, key, view?.items ?? []);
  const rereadTalk = useRef(reread);
  useEffect(() => { rereadTalk.current = reread; });
  const send = useCallback(async (text: string, visible: string[], onScreen: string | null, shared: string[], files: readonly MessageFile[] = []): Promise<boolean> => {
    setSending({ text, at: new Date().toISOString(), files });
    setError(null);
    try {
      const conversation = id ?? await window.bridge.cardThread(key, true);
      if (conversation === null) return false;
      if (id === null) setId(conversation);
      const message = [conversation, text, visible, onScreen, crypto.randomUUID()] as const;
      await (files.length > 0 ? window.bridge.sendAssistantMessage(...message, shared, undefined, undefined, undefined, files.map(({ id, title }) => ({ id, title })))
        : window.bridge.sendAssistantMessage(...message, ...shared.length === 0 ? [] : [shared]));
      setView(await window.bridge.getAssistantConversation(conversation));
      return true;
    }
    catch (cause) {
      setError(errorMessage(cause));
      // What it would have shared may have changed.
      rereadTalk.current();
      return false;
    }
    finally { setSending(null); }
  }, [id, key]);
  const messages = view === null ? [] : threadMessages(view.items, running, talk, complete);
  const working = talk.answers.find(answer => !answer.ended);
  return {
    messages: sending === null ? messages : [...messages, { id: 'sending', mine: true, text: sending.text, at: sending.at, failed: false, files: sending.files }],
    running: running || sending !== null,
    /** Who the thread waits on: whom the words on their way name, the Assistant while it answers, or the agent at work. */
    waiting: sending !== null ? addressee(sending.text, ASSISTANT) : running ? ASSISTANT : working !== undefined ? TALK_AGENTS[working.agent] : null,
    /** A new review is only worth a word where there is a talk to leave out of it. */
    sharing: { offers: talk.offers, startsReview: talk.startsReview && talk.answers.some(answer => answer.agent === 'DEVELOPER') },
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

/** Takes the words an agent suggests for the reply in the box, which holds `text`. Nothing is posted. */
export type UseWords = { text: string; onUse: (words: string, by: string) => void };

/** A card's conversation: the user's words across from the answers, each answer under its agent's name. It shows the newest from its start. */
export function CardThread({ messages, waiting, only, label = 'Conversation', use }: {
  messages: ThreadMessage[];
  /** Who is answering now, if anyone. */
  waiting: Answerer | null;
  /** Every word goes to an agent as it is, so a name in it is the user's own: this one, unless a message says which. */
  only?: Answerer;
  label?: string;
  use?: UseWords;
}) {
  const log = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const box = log.current;
    const newest = box?.lastElementChild;
    if (box === null || !(newest instanceof HTMLElement)) return;
    // One as tall as what it holds moves with its page instead, which brings the newest into view above what stays pinned under it.
    if (box.scrollHeight > box.clientHeight) box.scrollTop = newest.offsetTop;
    else newest.scrollIntoView({ block: 'nearest' });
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
                  <Button variant="outline" size="sm" type="button" disabled={used} title={`Puts these words in your reply${next === each ? '' : ' and keeps its code'}. Nothing is posted.`}
                    onClick={() => use.onUse(next, who.name)}><CornerDownRight aria-hidden="true" />{used ? 'In your reply' : 'Use these words'}</Button>
                </div>
              );
            })}
          </Said>;
        }
        const { to, line, words } = only === undefined ? askedWords(message.text) : { to: message.from ?? only, ...quotedFirst(message.text) };
        return (
          <div key={message.id} className="card-thread__asked">
            {line !== '' && <span className="card-thread__quoted" title={line}>{line}</span>}
            <span className="card-thread__bubble" title={`To the ${to.name} · ${when}`}><span className="sr-only">You, to the {to.name}: </span>{words}</span>
            {message.files !== undefined && <FileChips files={message.files} />}
            {message.shared !== undefined && <SharedCount share={message.shared} />}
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
export type CardAsk = {
  messages: ThreadMessage[];
  active: boolean;
  line: ReactNode;
  thread: ReactNode;
  back: ReactNode;
  quote?: (line: string) => void;
  /** The conversation as a card's Conversations fold shows it: how many messages, who spoke last, the messages, and the way in. */
  talk: { count: number; last: string | null; messages: ReactNode; open: () => void };
};

/** Makes a card on screen what Home's composer asks about. Every card about `itemRef` shows its one conversation. */
export function useCardAsk({ id, itemRef, about, agents, visible, reviewer }: {
  id: string;
  itemRef: string;
  about: { label: string; tip: string };
  agents: CardAgent[];
  /** The card as the Assistant knows it. */
  visible: string;
  /** A review's card: words for the reviewer go to the review itself, and its answer lands in the card's talk about the review. */
  reviewer?: (words: string) => Promise<boolean>;
}): CardAsk {
  const ask = useAsk();
  const active = ask.id === id;
  const thread = useCardThread(itemRef, active);
  useAskTarget({ id, about, answerer: ASSISTANT, agents, busy: thread.running,
    sharing: agents.length > 1 ? thread.sharing : undefined,
    error: thread.error, onSend: (text, shared, files) => reviewer !== undefined && namedFirst(text) === 'reviewer' ? reviewer(withoutName(text).trim())
      : thread.send(text, [visible], itemRef, shared, files) });
  return {
    messages: thread.messages,
    active,
    line: active ? null : <ThreadLine id={id} messages={thread.messages} waiting={thread.waiting} />,
    thread: active ? <CardThread messages={thread.messages} waiting={thread.waiting} /> : null,
    back: active ? <AskBack /> : null,
    quote: ask.enabled ? line => ask.quote(id, line) : undefined,
    talk: {
      count: thread.messages.length,
      last: thread.waiting !== null ? thread.waiting.name : lastSpeaker(thread.messages),
      messages: <CardThread messages={thread.messages} waiting={thread.waiting} />,
      open: () => ask.enter(id),
    },
  };
}

/** Who said the last words of a conversation, as a fold names it. */
function lastSpeaker(messages: ThreadMessage[]): string | null {
  const last = messages.at(-1);
  return last === undefined ? null : last.mine ? 'You' : (last.from ?? ASSISTANT).name;
}
