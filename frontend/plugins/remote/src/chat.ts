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
import type { RemoteGitHubUser } from './contracts';

// Chat as the Remote server speaks it (remote/protocol's ChatFrame), and what an app keeps of it. Main and the window each keep
// a ChatState and apply the same events to it, so both see the same conversations.

export type ChatWho = 'friends' | 'shared' | 'anyone';
/** Who may message a person, who may ask to be their friend, whether a search finds them, and whether others see what they've read. */
export type ChatPrivacy = { messages: ChatWho; requests: Exclude<ChatWho, 'friends'>; findable: boolean; receipts: boolean };
export type ChatNotifications = { direct: boolean; showText: boolean };
/** Someone here, and how many repositories you share. */
export type ChatPerson = { github: RemoteGitHubUser; shared: number };
export type ChatRequest = { id: string; person: ChatPerson; note?: string; askedAt: number };
export type ChatMatch = ChatPerson & { askable: boolean };
export type ChatPeople = {
  privacy: ChatPrivacy;
  notifications: ChatNotifications;
  friends: ChatPerson[];
  incoming: ChatRequest[];
  outgoing: ChatRequest[];
  blocked: ChatPerson[];
};
/** A message as it stands: its place in the conversation, and the conversation's change that last touched it. */
export type ChatMessage = {
  id: string;
  number: number;
  change: number;
  from: RemoteGitHubUser;
  text: string;
  replyTo?: string;
  sentAt: number;
  editedAt?: number;
  deleted: boolean;
  reactions: { emoji: string; people: RemoteGitHubUser[] }[];
};
/** You come first of its members; the other's `read` is left out while they don't show it. */
type ConversationFrame = {
  id: string;
  status: 'open' | 'request' | 'waiting' | 'hidden';
  members: { github: RemoteGitHubUser; read?: number }[];
  unread: number;
  muted: boolean;
};

/** What the window asks of the server; each change comes back to every device of the person as a frame. */
export type ChatAction =
  | { kind: 'settings'; privacy: ChatPrivacy; notifications: ChatNotifications }
  | { kind: 'find'; query: string }
  | { kind: 'ask'; githubID: number; note?: string }
  | { kind: 'answer'; request: string; choice: 'accept' | 'decline' }
  | { kind: 'cancel'; request: string }
  | { kind: 'unfriend' | 'block' | 'unblock'; githubID: number }
  /** To a conversation, or to a person you have none with yet. */
  | { kind: 'send'; id: string; conversation?: string; githubID?: number; text: string; replyTo?: string }
  | { kind: 'edit'; id: string; text: string }
  | { kind: 'delete'; id: string }
  | { kind: 'react'; id: string; emoji: string; on: boolean }
  | { kind: 'read'; conversation: string; number: number }
  | { kind: 'mute'; conversation: string; muted: boolean }
  | { kind: 'accept' | 'hide'; conversation: string }
  | { kind: 'older'; conversation: string; before: number };

/** What the server says. */
export type ChatFrame =
  | { kind: 'found'; query: string; people: ChatMatch[] }
  | ({ kind: 'state' } & ChatPeople)
  | ({ kind: 'conversation' } & ConversationFrame)
  | { kind: 'messages'; conversation: string; messages: ChatMessage[]; gap: boolean }
  | { kind: 'caughtUp' };

/** Words of yours the server hasn't sent back yet; `unsent` once it should have. */
export type ChatOutgoing = { id: string; conversation?: string; githubID?: number; text: string; replyTo?: string; sentAt: number; unsent: boolean };
export type ChatLink = 'unknown' | 'off' | 'connecting' | 'connected' | 'unsupported';

/** What happens to a chat: a frame, or this Mac's own part. A `run` starts with each connection, after which the server says what was missed. */
export type ChatEvent = ChatFrame
  | { kind: 'link'; link: ChatLink }
  | { kind: 'run' }
  | { kind: 'loading'; conversation: string }
  | { kind: 'sending'; message: Omit<ChatOutgoing, 'unsent'> }
  | { kind: 'unsent'; id: string }
  | { kind: 'discard'; id: string };

export type ChatConversation = ConversationFrame & {
  /** In order; older ones wait on the server until they're asked for. */
  messages: ChatMessage[];
  /** The conversation starts with the first message held. */
  whole: boolean;
  loading: boolean;
  /** Every change up to here is held, so a catch-up asks for what's after it. */
  change: number;
  /** The latest change heard, which may come before earlier ones while catching up. */
  heard: number;
  /** The server listed it since this run started. */
  listed: boolean;
};
export type ChatState = {
  link: ChatLink;
  /** Until the first run's frames are all in. */
  catching: boolean;
  /** Null until the server says; it never does to someone without a GitHub username on their account. */
  people: ChatPeople | null;
  conversations: Record<string, ChatConversation>;
  outbox: ChatOutgoing[];
  found: { query: string; people: ChatMatch[] } | null;
};
/** What main tells the window, numbered so the window drops what the state it started from already has. */
export type ChatUpdate = { number: number; events: ChatEvent[] };
export type ChatSnapshot = { number: number; state: ChatState };

export const MOST_NOTE = 280;
export const MOST_TEXT = 8000;
export const CHAT_PAGE = 50;
export const CHAT_QUERY = /^[A-Za-z0-9-]{1,39}$/;
export const CHAT_REPOSITORY = /^[a-z0-9_.-]{1,100}\/[a-z0-9_.-]{1,100}$/;
export const NO_CHAT: ChatState = { link: 'unknown', catching: false, people: null, conversations: {}, outbox: [], found: null };

export function applyChat(state: ChatState, event: ChatEvent): ChatState {
  switch (event.kind) {
    case 'link':
      return event.link === 'off' ? { ...NO_CHAT, link: 'off' } : { ...state, link: event.link };
    case 'run':
      return { ...state, catching: true, conversations: each(state.conversations, held => ({ ...held, listed: false, loading: false })) };
    case 'state': {
      const { kind: _kind, ...people } = event;
      return { ...state, people };
    }
    case 'found':
      return { ...state, found: { query: event.query, people: event.people } };
    case 'conversation': {
      const { kind: _kind, ...stands } = event;
      if (stands.status === 'hidden') {
        const { [stands.id]: _hidden, ...others } = state.conversations;
        return { ...state, conversations: others };
      }
      const held = state.conversations[stands.id] ?? { messages: [], whole: false, loading: false, change: 0, heard: 0 };
      return put(state, { ...held, ...stands, listed: true });
    }
    case 'messages': {
      const held = state.conversations[event.conversation];
      const outbox = state.outbox.filter(waiting => !event.messages.some(message => message.id === waiting.id));
      const next = outbox.length === state.outbox.length ? state : { ...state, outbox };
      return held === undefined ? next : put(next, received(held, event.messages, event.gap, state.catching));
    }
    case 'caughtUp':
      return { ...state, catching: false, conversations: each(state.conversations, held => held.listed ? { ...held, change: held.heard } : null) };
    case 'loading': {
      const held = state.conversations[event.conversation];
      return held === undefined ? state : put(state, { ...held, loading: true });
    }
    case 'sending':
      return { ...state, outbox: [...state.outbox.filter(waiting => waiting.id !== event.message.id), { ...event.message, unsent: false }] };
    case 'unsent':
      return { ...state, outbox: state.outbox.map(waiting => waiting.id === event.id ? { ...waiting, unsent: true } : waiting) };
    case 'discard':
      return { ...state, outbox: state.outbox.filter(waiting => waiting.id !== event.id) };
  }
}

function each(conversations: ChatState['conversations'], change: (held: ChatConversation) => ChatConversation | null): ChatState['conversations'] {
  return Object.fromEntries(Object.values(conversations).flatMap(held => {
    const next = change(held);
    return next === null ? [] : [[held.id, next]];
  }));
}

function put(state: ChatState, conversation: ChatConversation): ChatState {
  return { ...state, conversations: { ...state.conversations, [conversation.id]: conversation } };
}

/**
 * Messages of a conversation: news, or an older page this Mac asked for, whose changes were all heard before. News of a message
 * older than the first held is left out, since the ones between aren't held; its page comes as it stands then.
 */
function received(held: ChatConversation, messages: ChatMessage[], gap: boolean, catching: boolean): ChatConversation {
  const latest = Math.max(held.heard, ...messages.map(message => message.change));
  const heard = { ...held, heard: latest, change: catching ? held.change : latest };
  if (gap) return { ...heard, messages: merged(held.messages.filter(message => message.number >= (messages[0]?.number ?? 0)), messages), whole: messages.length < CHAT_PAGE };
  const first = held.messages[0]?.number ?? 0;
  if (catching || latest > held.heard) return { ...heard, messages: merged(held.messages, messages.filter(message => message.number >= first)) };
  if (messages.some(message => message.number >= first)) return { ...heard, messages: merged(held.messages, messages) };
  return { ...heard, messages: merged(held.messages, messages), whole: messages.length < CHAT_PAGE, loading: false };
}

/** Each message once, as its latest change left it, by its number; numbers may skip. */
function merged(held: ChatMessage[], messages: ChatMessage[]): ChatMessage[] {
  const byID = new Map(held.map(message => [message.id, message]));
  for (const message of messages) {
    if ((byID.get(message.id)?.change ?? 0) <= message.change) byID.set(message.id, message);
  }
  return [...byID.values()].sort((one, other) => one.number - other.number);
}

// The server closes a device that says anything else, so what the window sends is checked by the same rules first; what the server
// says is checked for the fields read here, and may have more.

type Check = (value: unknown) => unknown;
class Refused extends Error {}
const kept = (value: unknown, holds: boolean): unknown => {
  if (!holds) throw new Refused();
  return value;
};
const pattern = (expression: RegExp): Check => value => kept(value, typeof value === 'string' && expression.test(value));
const oneOf = (...values: string[]): Check => value => kept(value, typeof value === 'string' && values.includes(value));
const whole = (least: number): Check => value => kept(value, Number.isSafeInteger(value) && (value as number) >= least);
const flag: Check = value => kept(value, typeof value === 'boolean');
const uuid: Check = value => (pattern(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i)(value) as string).toLowerCase();
/** Words a person wrote: not blank, and no control characters but line breaks and tabs. */
const words = (most: number): Check => value => kept(value, typeof value === 'string' && value.length <= most && value.trim() !== '' && !/[^\P{Cc}\n\t]|\p{Cs}/u.test(value));
const list = (check: Check, most = Infinity): Check => value => (kept(value, Array.isArray(value) && value.length <= most) as unknown[]).map(check);
const maybe = (check: Check): Check => value => value === undefined ? undefined : check(value);
const fields = (shape: Record<string, Check>, strict = false): Check => value => {
  const given = kept(value, typeof value === 'object' && value !== null && !Array.isArray(value)) as Record<string, unknown>;
  kept(given, !strict || Object.keys(given).every(key => key in shape));
  return Object.fromEntries(Object.entries(shape).map(([key, check]) => [key, check(given[key])]).filter(([, field]) => field !== undefined));
};

const emoji = pattern(/^[^\p{Cc}\p{Z}]{1,32}$/u);
const privacy = { messages: oneOf('friends', 'shared', 'anyone'), requests: oneOf('shared', 'anyone'), findable: flag, receipts: flag };
const notifications = { direct: flag, showText: flag };
const person = { githubID: whole(1) };
const conversation = { conversation: uuid };
const ACTIONS: Record<ChatAction['kind'], Record<string, Check>> = {
  settings: { privacy: fields(privacy, true), notifications: fields(notifications, true) },
  find: { query: pattern(CHAT_QUERY) },
  ask: { ...person, note: maybe(words(MOST_NOTE)) },
  answer: { request: uuid, choice: oneOf('accept', 'decline') },
  cancel: { request: uuid },
  unfriend: person,
  block: person,
  unblock: person,
  send: { id: uuid, conversation: maybe(uuid), githubID: maybe(whole(1)), text: words(MOST_TEXT), replyTo: maybe(uuid) },
  edit: { id: uuid, text: words(MOST_TEXT) },
  delete: { id: uuid },
  react: { id: uuid, emoji, on: flag },
  read: { ...conversation, number: whole(1) },
  mute: { ...conversation, muted: flag },
  accept: conversation,
  hide: conversation,
  older: { ...conversation, before: whole(1) },
};

const user = fields({ id: whole(1), login: pattern(/^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/) });
const someone = { github: user, shared: whole(0) };
const requests = list(fields({ id: uuid, person: fields(someone), note: maybe(words(MOST_NOTE)), askedAt: whole(0) }));
const FRAMES: Record<ChatFrame['kind'], Record<string, Check>> = {
  found: { query: pattern(CHAT_QUERY), people: list(fields({ ...someone, askable: flag })) },
  state: { privacy: fields(privacy), notifications: fields(notifications), friends: list(fields(someone)), incoming: requests, outgoing: requests, blocked: list(fields(someone)) },
  conversation: { id: uuid, status: oneOf('open', 'request', 'waiting', 'hidden'), members: list(fields({ github: user, read: maybe(whole(0)) })), unread: whole(0), muted: flag },
  messages: { ...conversation, gap: flag, messages: list(fields({ id: uuid, number: whole(1), change: whole(1), from: user,
    text: value => value === '' ? value : words(MOST_TEXT)(value), replyTo: maybe(uuid), sentAt: whole(0), editedAt: maybe(whole(0)), deleted: flag,
    reactions: list(fields({ emoji, people: list(user) })) })) },
  caughtUp: {},
};

function checked<T>(shapes: Record<string, Record<string, Check>>, value: unknown, strict: boolean): T | null {
  const kind = (value as { kind?: unknown } | null)?.kind;
  if (typeof kind !== 'string' || !Object.hasOwn(shapes, kind)) return null;
  try { return fields({ kind: oneOf(kind), ...shapes[kind] }, strict)(value) as T; }
  catch (failure) {
    if (failure instanceof Refused) return null;
    throw failure;
  }
}

/** One thing the window asks for, or null when the server would turn it away. */
export function checkedChatAction(value: unknown): ChatAction | null {
  const action = checked<ChatAction>(ACTIONS, value, true);
  return action?.kind === 'send' && (action.conversation === undefined) === (action.githubID === undefined) ? null : action;
}

/** One frame the server says, or null for one this version doesn't read. */
export function receivedChat(value: unknown): ChatFrame | null {
  return checked<ChatFrame>(FRAMES, value, false);
}
