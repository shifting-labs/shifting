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
/**
 * Who may message a person, who may ask to be their friend, whether a search finds them, whether others see what they've read, and whether
 * offensive messages from people who aren't their friends are covered, which they are unless this says no.
 */
export type ChatPrivacy = { messages: ChatWho; requests: Exclude<ChatWho, 'friends'>; findable: boolean; receipts: boolean; cover?: boolean };
/** Direct messages; what reaches you in a group by naming or answering you, or in a thread you're in; every other message of groups you didn't mute. */
export type ChatNotifications = { direct: boolean; mentions: boolean; groups: boolean; showText: boolean };
/** Someone here, and how many repositories you share. */
export type ChatPerson = { github: RemoteGitHubUser; shared: number };
export type ChatRequest = { id: string; person: ChatPerson; note?: string; askedAt: number; offensive?: boolean };
export type ChatReason = 'spam' | 'insult' | 'sexual' | 'other';
/** A message you reported that's still there: an admin hasn't looked yet, left it, or suspended who wrote it. */
export type ChatReported = { message: string; standing: 'waiting' | 'left' | 'suspended' };
/**
 * What people reported, as the server's admins read it: a message, `deleted` since or not, someone's friend request, or just the person. `said`
 * is what it's about, last, after what came before it. `where` is for a message in a group.
 */
export type ChatReport = {
  id: string;
  about: RemoteGitHubUser;
  joinedAt: number;
  groups: number;
  suspended: boolean;
  subject: 'message' | 'deleted' | 'request' | 'person';
  where?: { group: string; topic: string };
  said: { from: RemoteGitHubUser; text: string; sentAt: number }[];
  by: { github: RemoteGitHubUser; reason: ChatReason; note?: string; at: number }[];
};
export type ChatVerdict = 'delete' | 'suspend' | 'dismiss';
export type ChatJudged = { id: string; about: RemoteGitHubUser; verdict: ChatVerdict; by: RemoteGitHubUser; at: number; suspended: boolean };
export type ChatMatch = ChatPerson & { askable: boolean };
export type ChatPeople = {
  privacy: ChatPrivacy;
  notifications: ChatNotifications;
  friends: ChatPerson[];
  incoming: ChatRequest[];
  outgoing: ChatRequest[];
  blocked: ChatPerson[];
  /** The GitHub user IDs of the server's admins, who judge what's reported. */
  admins?: number[];
  /** Where to email them. */
  contact?: string;
  reported?: ChatReported[];
  /** For an admin alone, the newest first. */
  reports?: { waiting: ChatReport[]; done: ChatJudged[] };
};
/** A message as it stands: its place in the conversation, and the conversation's change that last touched it. */
export type ChatMessage = {
  id: string;
  number: number;
  change: number;
  from: RemoteGitHubUser;
  text: string;
  /** Its words may be. */
  offensive?: boolean;
  replyTo?: string;
  /** The message whose thread it's in. */
  thread?: string;
  /** What its own thread holds, with whoever wrote the latest, last first. */
  replies?: { count: number; lastNumber: number; lastAt: number; people: RemoteGitHubUser[] };
  /** The GitHub user IDs of whom it names or answers, or who's in its thread. */
  reaches: number[];
  /** The review comment on GitHub its sender posted it as, too. */
  posted?: string;
  /** What `from` did instead of saying something: `text` is whose link they joined by, whom they added or removed, or the new name; `replyTo` is what they pinned. */
  event?: 'joined' | 'added' | 'left' | 'removed' | 'renamed' | 'pinned';
  sentAt: number;
  editedAt?: number;
  deleted: boolean;
  reactions: { emoji: string; people: RemoteGitHubUser[] }[];
};
/** A message pinned for everyone in its conversation, and who pinned it when. */
export type ChatPin = { message: ChatMessage; by: RemoteGitHubUser; at: number };
/** A message a search found, where it is, and for one in a thread the number of the message it's `under`. */
export type ChatHit = { conversation: string; message: ChatMessage; under?: number };
/** You come first of its members; the other's `read` is left out while they don't show it. A group's topic names only you. */
type ConversationFrame = {
  id: string;
  status: 'open' | 'request' | 'waiting' | 'hidden';
  members: { github: RemoteGitHubUser; read?: number }[];
  /** `last` is the number of its last message, in a thread or not. */
  topic?: { group: string; name: string; last: number };
  unread: number;
  /** The unread messages that reach you, which `unread` counts too. */
  mentions: number;
  /** A topic is muted and pinned as its group is. */
  muted: boolean;
  pinned: boolean;
};
/** A group you're in, with everyone in it, first come first. An admin also sees until when its link works, and for how many more people. */
type GroupFrame = {
  id: string;
  name: string;
  general: string;
  people: { github: RemoteGitHubUser; admin: boolean }[];
  muted: boolean;
  pinned: boolean;
  link?: { from: RemoteGitHubUser; expiresAt: number; uses?: number };
};
/** The group behind a link, and which of the people in it are your friends. */
export type ChatInvite = {
  group: string;
  name: string;
  people: number;
  friends: RemoteGitHubUser[];
  admins: RemoteGitHubUser[];
  from: RemoteGitHubUser;
  expiresAt: number;
  joined: boolean;
};

/** What the window asks of the server; each change comes back to every device of the person as a frame. */
export type ChatAction =
  | { kind: 'settings'; privacy: ChatPrivacy; notifications: ChatNotifications }
  | { kind: 'find'; query: string }
  | { kind: 'ask'; githubID: number; note?: string }
  | { kind: 'answer'; request: string; choice: 'accept' | 'decline' }
  | { kind: 'cancel'; request: string }
  | { kind: 'unfriend' | 'block' | 'unblock'; githubID: number }
  /** A message, or a person, to the server's admins. */
  | { kind: 'report'; message?: string; githubID?: number; reason: ChatReason; note?: string; block: boolean }
  /** An admin's word on a report; `letIn` ends a suspension. */
  | { kind: 'judge'; report: string; verdict: ChatVerdict | 'letIn' }
  /** To a conversation, or to a person you have none with yet. */
  | { kind: 'send'; id: string; conversation?: string; githubID?: number; text: string; replyTo?: string; thread?: string }
  | { kind: 'edit'; id: string; text: string }
  | { kind: 'delete'; id: string }
  | { kind: 'react'; id: string; emoji: string; on: boolean }
  | { kind: 'read'; conversation: string; number: number }
  /** A direct conversation, or a whole group by its ID. */
  | { kind: 'mute'; conversation: string; muted: boolean }
  /** The same, to the top of your own list. */
  | { kind: 'pinChat'; conversation: string; pinned: boolean }
  /** A message, for everyone in its conversation. */
  | { kind: 'pin'; id: string; pinned: boolean }
  /** Everywhere, or `in` one conversation or all of a group's topics. */
  | { kind: 'search'; query: string; in?: string; page: number }
  | { kind: 'accept' | 'hide'; conversation: string }
  | { kind: 'older'; conversation: string; thread?: string; before: number }
  /** Your message in a thread also went to GitHub, as this review comment. */
  | { kind: 'posted'; id: string; url: string }
  | { kind: 'newGroup'; id: string; name: string; githubIDs: number[] }
  | { kind: 'newTopic'; id: string; group: string; name: string }
  /** A group, or one of its topics. */
  | { kind: 'rename'; id: string; name: string }
  | { kind: 'addPeople'; group: string; githubIDs: number[] }
  /** Yourself, to leave. */
  | { kind: 'removePerson'; group: string; githubID: number }
  | { kind: 'admin'; group: string; githubID: number; on: boolean }
  | { kind: 'link'; group: string; days: number; uses?: number }
  | { kind: 'unlink'; group: string }
  | { kind: 'look' | 'join'; code: string };

/** What the server says. */
export type ChatFrame =
  | { kind: 'found'; query: string; people: ChatMatch[] }
  | ({ kind: 'state' } & ChatPeople)
  | ({ kind: 'conversation' } & ConversationFrame)
  /** A `thread` names whose older messages these are; news of a thread comes with the topic's. `skipped` is how many more came that this version can't read. */
  | { kind: 'messages'; conversation: string; thread?: string; messages: ChatMessage[]; gap: boolean; /** The older page asked for with it. */ before?: number; skipped?: number }
  /** All of them, the last pinned first. */
  | { kind: 'pins'; conversation: string; pins: ChatPin[] }
  | ({ kind: 'searched' } & ChatSearched)
  | { kind: 'caughtUp' }
  | ({ kind: 'group' } & GroupFrame)
  | { kind: 'gone'; group: string }
  | { kind: 'linked'; group: string; code: string }
  /** No invite where a link doesn't work. */
  | { kind: 'looked'; code: string; invite?: ChatInvite };

/** What a search found so far, the newest first, up to its `page`. */
export type ChatSearched = { query: string; in?: string; page: number; hits: ChatHit[]; more: boolean };
/** Words of yours the server hasn't sent back yet; `unsent` once it should have. */
export type ChatOutgoing = { id: string; conversation?: string; githubID?: number; text: string; replyTo?: string; thread?: string; sentAt: number; unsent: boolean };
export type ChatLink = 'unknown' | 'off' | 'connecting' | 'connected' | 'unsupported' | 'suspended';

/** What happens to a chat: a frame, or this Mac's own part. A `run` starts with each connection, after which the server says what was missed. */
export type ChatEvent = ChatFrame
  | { kind: 'link'; link: ChatLink }
  | { kind: 'run' }
  | { kind: 'loading'; conversation: string; thread?: string }
  | { kind: 'sending'; message: Omit<ChatOutgoing, 'unsent'> }
  | { kind: 'unsent'; id: string }
  | { kind: 'discard'; id: string };

export type ChatConversation = ConversationFrame & {
  /** In order; older ones wait on the server until they're asked for. */
  messages: ChatMessage[];
  /** The conversation starts with the first message held. */
  whole: boolean;
  loading: boolean;
  /** Messages around one jumped to, further back than `messages` goes. */
  past: ChatPast | null;
  pins: ChatPin[];
  /** The threads opened here, by the message each is under; `messages` leaves out what's in a thread. */
  threads: Record<string, ChatThread>;
  /** The highest message number heard, in a thread or not. */
  latest: number;
  /** Every change up to here is held, so a catch-up asks for what's after it. */
  change: number;
  /** The latest change heard, which may come before earlier ones while catching up. */
  heard: number;
  /** The server listed it since this run started. */
  listed: boolean;
};
export type ChatThread = Pick<ChatConversation, 'messages' | 'whole' | 'loading'>;
/** Every message from its first one up to number `end`, which isn't in it. */
export type ChatPast = Pick<ChatConversation, 'messages' | 'whole'> & { end: number };
export type ChatGroup = GroupFrame & { listed: boolean };
export type ChatState = {
  link: ChatLink;
  /** Until the first run's frames are all in. */
  catching: boolean;
  /** Null until the server says; it never does to someone without a GitHub username on their account. */
  people: ChatPeople | null;
  conversations: Record<string, ChatConversation>;
  groups: Record<string, ChatGroup>;
  outbox: ChatOutgoing[];
  found: { query: string; people: ChatMatch[] } | null;
  /** The last search in every chat, and the last one in one of them. */
  searched: { everywhere: ChatSearched | null; within: ChatSearched | null };
  /** The last link looked at, and the last one made here, whose code the server doesn't tell again. */
  looked: { code: string; invite?: ChatInvite } | null;
  linked: { group: string; code: string } | null;
};
/** What main tells the window, numbered so the window drops what the state it started from already has. */
export type ChatUpdate = { number: number; events: ChatEvent[] };
export type ChatSnapshot = { number: number; state: ChatState };

export const MOST_NOTE = 280;
export const MOST_TEXT = 8000;
export const MOST_NAME = 100;
/** In a group. */
export const MOST_PEOPLE = 200;
export const CHAT_PAGE = 50;
export const MOST_SEARCH = 100;
/** In one conversation. */
export const MOST_PINS = 50;
export const CHAT_CODE = /^[A-Za-z0-9_-]{22}$/;
/** Messages in no thread come after every one asked for from here. */
export const NEWEST = Number.MAX_SAFE_INTEGER;
export const CHAT_QUERY = /^[A-Za-z0-9-]{1,39}$/;
export const CHAT_REPOSITORY = /^[a-z0-9_.-]{1,100}\/[a-z0-9_.-]{1,100}$/;
export const NO_CHAT: ChatState = { link: 'unknown', catching: false, people: null, conversations: {}, groups: {}, outbox: [], found: null, searched: { everywhere: null, within: null }, looked: null, linked: null };

export function applyChat(state: ChatState, event: ChatEvent): ChatState {
  switch (event.kind) {
    case 'link':
      return event.link === 'off' ? { ...NO_CHAT, link: 'off' } : { ...state, link: event.link };
    case 'run':
      return { ...state, catching: true, groups: each(state.groups, group => ({ ...group, listed: false })), conversations: each(state.conversations, held =>
        // A thread whose page the last connection didn't bring is asked for again.
        ({ ...held, listed: false, loading: false, threads: Object.fromEntries(Object.entries(held.threads).filter(([, thread]) => !thread.loading)) })) };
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
        // Without members it's over: who left the server isn't to be found there any more either.
        return { ...state, conversations: others, found: stands.members.length === 0 ? null : state.found };
      }
      const held = state.conversations[stands.id] ?? { messages: [], whole: false, loading: false, past: null, pins: [], threads: {}, latest: 0, change: 0, heard: 0 };
      return put(state, { ...held, ...stands, listed: true });
    }
    case 'messages': {
      const held = state.conversations[event.conversation];
      const outbox = state.outbox.filter(waiting => !event.messages.some(message => message.id === waiting.id));
      const next = outbox.length === state.outbox.length ? state : { ...state, outbox };
      return held === undefined ? next : put(next, received(held, event, state.catching));
    }
    case 'pins': {
      const held = state.conversations[event.conversation];
      return held === undefined ? state : put(state, { ...held, pins: event.pins });
    }
    case 'searched': {
      const { kind: _kind, ...page } = event;
      const where = page.in === undefined ? 'everywhere' : 'within';
      const held = state.searched[where];
      if (page.page === 0) return { ...state, searched: { ...state.searched, [where]: page } };
      // A page of words typed before these. A message that came meanwhile moves the rest on, so one can come twice.
      if (held === null || held.query !== page.query || held.in !== page.in || held.page + 1 !== page.page) return state;
      const known = new Set(held.hits.map(hit => hit.message.id));
      return { ...state, searched: { ...state.searched, [where]: { ...page, hits: [...held.hits, ...page.hits.filter(hit => !known.has(hit.message.id))] } } };
    }
    case 'caughtUp':
      return { ...state, catching: false, groups: each(state.groups, group => group.listed ? group : null), conversations: each(state.conversations, held =>
        held.listed ? { ...held, change: held.heard, latest: Math.max(held.latest, held.topic?.last ?? 0) } : null) };
    case 'group': {
      const { kind: _kind, ...group } = event;
      return { ...state, groups: { ...state.groups, [group.id]: { ...group, listed: true } } };
    }
    case 'gone': {
      const { [event.group]: _gone, ...groups } = state.groups;
      return { ...state, groups, conversations: each(state.conversations, held => held.topic?.group === event.group ? null : held) };
    }
    case 'linked':
      return { ...state, linked: { group: event.group, code: event.code } };
    case 'looked':
      return { ...state, looked: { code: event.code, invite: event.invite } };
    case 'loading': {
      const held = state.conversations[event.conversation];
      if (held === undefined) return state;
      if (event.thread === undefined) return put(state, { ...held, loading: true });
      return put(state, { ...held, threads: { ...held.threads, [event.thread]: { ...(held.threads[event.thread] ?? { messages: [], whole: false }), loading: true } } });
    }
    case 'sending':
      return { ...state, outbox: [...state.outbox.filter(waiting => waiting.id !== event.message.id), { ...event.message, unsent: false }] };
    case 'unsent':
      return { ...state, outbox: state.outbox.map(waiting => waiting.id === event.id ? { ...waiting, unsent: true } : waiting) };
    case 'discard':
      return { ...state, outbox: state.outbox.filter(waiting => waiting.id !== event.id) };
  }
}

/** Why a message is kept from this person until they ask to see it: what became of their report of it, their block of someone in a group, or its words. */
export function hiddenBy(people: ChatPeople | null, { topic, members }: Pick<ConversationFrame, 'topic' | 'members'>, message: Pick<ChatMessage, 'id' | 'from'> & Partial<ChatMessage>):
  ChatReported['standing'] | 'blocked' | 'offensive' | null {
  const { id } = message.from;
  if (people === null || message.deleted === true || message.event !== undefined || id === members[0]?.github.id) return null;
  const is = (each: ChatPerson) => each.github.id === id;
  return people.reported?.find(each => each.message === message.id)?.standing ?? (topic !== undefined && people.blocked.some(is) ? 'blocked'
    : message.offensive === true && people.privacy.cover !== false && !people.friends.some(is) ? 'offensive' : null);
}

function each<T extends { id: string }>(all: Record<string, T>, change: (held: T) => T | null): Record<string, T> {
  return Object.fromEntries(Object.values(all).flatMap(held => {
    const next = change(held);
    return next === null ? [] : [[held.id, next]];
  }));
}

function put(state: ChatState, conversation: ChatConversation): ChatState {
  return { ...state, conversations: { ...state.conversations, [conversation.id]: conversation } };
}

/**
 * Messages of a conversation: the older page this Mac asked for, or news. A page says nothing about what was heard, since it can hold
 * changes whose news never came or is still on its way. News of a message older than the first held is left out, since the ones between
 * aren't held; its page comes as it stands then.
 */
function received(held: ChatConversation, { thread, messages: all, gap, before, skipped = 0 }: Extract<ChatFrame, { kind: 'messages' }>, catching: boolean): ChatConversation {
  // A page that isn't full is the first one there is.
  const starts = (page: ChatMessage[]) => page.length + skipped < CHAT_PAGE;
  if (before !== undefined) {
    if (thread === undefined) return paged(held, { messages: all, whole: starts(all), end: before });
    const asked = held.threads[thread];
    return asked === undefined ? held : { ...held, threads: { ...held.threads, [thread]: { messages: merged(asked.messages, all), whole: starts(all), loading: false } } };
  }
  const latest = Math.max(held.heard, ...all.map(message => message.change));
  const heard = { ...held, heard: latest, change: catching ? held.change : latest, latest: Math.max(held.latest, ...all.map(message => message.number)), pins: held.pins.flatMap(pin => {
    const now = all.find(message => message.id === pin.message.id && message.change >= pin.message.change);
    return now === undefined ? [pin] : now.deleted ? [] : [{ ...pin, message: now }];
  }), threads: gap ? {} : threaded(held.threads, all) };
  const messages = all.filter(message => message.thread === undefined);
  if (gap) return { ...heard, messages: merged(held.messages.filter(message => message.number >= (messages[0]?.number ?? 0)), messages), whole: starts(messages), past: null };
  const { past } = held;
  return { ...heard, messages: merged(held.messages, messages.filter(message => message.number >= startOf(held))),
    past: past && { ...past, messages: merged(past.messages, messages.filter(message => message.number >= startOf(past) && message.number < past.end)) } };
}

/** The first number a run of messages covers. */
const startOf = ({ messages, whole }: Pick<ChatConversation, 'messages' | 'whole'>): number => whole ? 0 : messages[0]?.number ?? 0;

/** An older page joins the newest messages where it reaches them, or the ones around a message jumped to, or it takes the place of those. */
function paged(held: ChatConversation, page: ChatPast): ChatConversation {
  const { past } = held;
  const run = past === null || page.end < startOf(past) || startOf(page) > past.end ? page
    : { messages: merged(past.messages, page.messages), whole: past.whole || page.whole, end: Math.max(past.end, page.end) };
  return run.end < startOf(held) ? { ...held, past: run, loading: false }
    : { ...held, messages: merged(held.messages, run.messages), whole: held.whole || run.whole, past: null, loading: false };
}

/** News for the threads opened here; the rest of a thread is asked for as it opens. */
function threaded(held: ChatConversation['threads'], messages: ChatMessage[]): ChatConversation['threads'] {
  return Object.fromEntries(Object.entries(held).map(([id, thread]) => {
    const first = thread.messages[0]?.number ?? 0;
    return [id, { ...thread, messages: merged(thread.messages, messages.filter(message => message.thread === id && (thread.loading || message.number >= first))) }];
  }));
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
const atMost = (most: number): Check => value => kept(whole(1)(value), (value as number) <= most);
const flag: Check = value => kept(value, typeof value === 'boolean');
const uuid: Check = value => (pattern(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i)(value) as string).toLowerCase();
/** No control characters but line breaks and tabs. */
const text = (most: number): Check => value => kept(value, typeof value === 'string' && value.length <= most && !/[^\P{Cc}\n\t]|\p{Cs}/u.test(value));
/** Words a person wrote: text that isn't blank. */
const words = (most: number): Check => value => kept(text(most)(value), (value as string).trim() !== '');
const list = (check: Check, most = Infinity): Check => value => (kept(value, Array.isArray(value) && value.length <= most) as unknown[]).map(check);
/** What a check gives, or null where it refuses. */
const passed = (check: Check, value: unknown): unknown => {
  try { return check(value); }
  catch (failure) {
    if (failure instanceof Refused) return null;
    throw failure;
  }
};
/** A list of things that stand alone: one this version can't read is left out, and never costs the others that came with it. */
const readable = (check: Check): Check => value => (list(each => passed(check, each))(value) as unknown[]).filter(each => each !== null);
const maybe = (check: Check): Check => value => value === undefined ? undefined : check(value);
const fields = (shape: Record<string, Check>, strict = false): Check => value => {
  const given = kept(value, typeof value === 'object' && value !== null && !Array.isArray(value)) as Record<string, unknown>;
  kept(given, !strict || Object.keys(given).every(key => key in shape));
  return Object.fromEntries(Object.entries(shape).map(([key, check]) => [key, check(given[key])]).filter(([, field]) => field !== undefined));
};

const emoji = pattern(/^[^\p{Cc}\p{Z}]{1,32}$/u);
const privacy = { messages: oneOf('friends', 'shared', 'anyone'), requests: oneOf('shared', 'anyone'), findable: flag, receipts: flag, cover: maybe(flag) };
const notifications = { direct: flag, mentions: flag, groups: flag, showText: flag };
const person = { githubID: whole(1) };
const group = { group: uuid };
const people = list(whole(1), MOST_PEOPLE);
/** One line, without space at its ends. */
const name: Check = value => kept(words(MOST_NAME)(value), value === (value as string).trim() && !/[\n\t]/.test(value as string));
const code = { code: pattern(CHAT_CODE) };
const comment = pattern(/^https:\/\/github\.com\/[A-Za-z0-9_.-]{1,100}\/[A-Za-z0-9_.-]{1,100}\/pull\/[1-9]\d{0,9}#discussion_r[1-9]\d{0,18}$/);
const conversation = { conversation: uuid };
const reason = oneOf('spam', 'insult', 'sexual', 'other');
const ACTIONS: Record<ChatAction['kind'], Record<string, Check>> = {
  settings: { privacy: fields(privacy, true), notifications: fields(notifications, true) },
  find: { query: pattern(CHAT_QUERY) },
  ask: { ...person, note: maybe(words(MOST_NOTE)) },
  answer: { request: uuid, choice: oneOf('accept', 'decline') },
  cancel: { request: uuid },
  unfriend: person,
  block: person,
  unblock: person,
  report: { message: maybe(uuid), githubID: maybe(whole(1)), reason, note: maybe(words(MOST_NOTE)), block: flag },
  judge: { report: uuid, verdict: oneOf('delete', 'suspend', 'dismiss', 'letIn') },
  send: { id: uuid, conversation: maybe(uuid), githubID: maybe(whole(1)), text: words(MOST_TEXT), replyTo: maybe(uuid), thread: maybe(uuid) },
  edit: { id: uuid, text: words(MOST_TEXT) },
  delete: { id: uuid },
  react: { id: uuid, emoji, on: flag },
  read: { ...conversation, number: whole(1) },
  mute: { ...conversation, muted: flag },
  pinChat: { ...conversation, pinned: flag },
  pin: { id: uuid, pinned: flag },
  search: { query: words(MOST_SEARCH), in: maybe(uuid), page: whole(0) },
  accept: conversation,
  hide: conversation,
  older: { ...conversation, thread: maybe(uuid), before: whole(1) },
  posted: { id: uuid, url: comment },
  newGroup: { id: uuid, name, githubIDs: people },
  newTopic: { id: uuid, ...group, name },
  rename: { id: uuid, name },
  addPeople: { ...group, githubIDs: value => kept(people(value), (value as unknown[]).length > 0) },
  removePerson: { ...group, ...person },
  admin: { ...group, ...person, on: flag },
  link: { ...group, days: atMost(30), uses: maybe(atMost(MOST_PEOPLE)) },
  unlink: group,
  look: code,
  join: code,
};

const user = fields({ id: whole(1), login: pattern(/^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/) });
const someone = { github: user, shared: whole(0) };
// Blank text is fine here: what counts as blank is up to the server, and older messages are asked for from the first one read.
const message = fields({ id: uuid, number: whole(1), change: whole(1), from: user, text: text(MOST_TEXT), offensive: maybe(flag), replyTo: maybe(uuid), thread: maybe(uuid),
  replies: maybe(fields({ count: whole(1), lastNumber: whole(1), lastAt: whole(0), people: list(user) })), reaches: list(whole(1)), posted: maybe(comment),
  event: maybe(oneOf('joined', 'added', 'left', 'removed', 'renamed', 'pinned')), sentAt: whole(0), editedAt: maybe(whole(0)), deleted: flag,
  reactions: list(fields({ emoji, people: list(user) })) });
const listed = readable(fields(someone));
const requests = readable(fields({ id: uuid, person: fields(someone), note: maybe(words(MOST_NOTE)), askedAt: whole(0), offensive: maybe(flag) }));
// A report always has someone behind it.
const reporters: Check = value => {
  const read = readable(fields({ github: user, reason, note: maybe(text(MOST_NOTE)), at: whole(0) }))(value) as unknown[];
  return kept(read, read.length > 0);
};
const reports = fields({
  waiting: readable(fields({ id: uuid, about: user, joinedAt: whole(0), groups: whole(0), suspended: flag,
    subject: oneOf('message', 'deleted', 'request', 'person'), where: maybe(fields({ group: name, topic: name })),
    said: list(fields({ from: user, text: text(MOST_TEXT), sentAt: whole(0) })), by: reporters })),
  done: readable(fields({ id: uuid, about: user, verdict: oneOf('delete', 'suspend', 'dismiss'), by: user, at: whole(0), suspended: flag })),
});
const FRAMES: Record<ChatFrame['kind'], Record<string, Check>> = {
  found: { query: pattern(CHAT_QUERY), people: list(fields({ ...someone, askable: flag })) },
  state: { privacy: fields(privacy), notifications: fields(notifications), friends: listed, incoming: requests, outgoing: requests, blocked: listed,
    admins: maybe(list(whole(1))), contact: maybe(pattern(/^[^@\s]+@[^@\s]+$/)), reported: maybe(readable(fields({ message: uuid, standing: oneOf('waiting', 'left', 'suspended') }))), reports: maybe(reports) },
  conversation: { id: uuid, status: oneOf('open', 'request', 'waiting', 'hidden'), members: list(fields({ github: user, read: maybe(whole(0)) })),
    topic: maybe(fields({ ...group, name, last: whole(0) })), unread: whole(0), mentions: whole(0), muted: flag, pinned: flag },
  messages: { ...conversation, thread: maybe(uuid), gap: flag, before: maybe(whole(1)), messages: readable(message) },
  pins: { ...conversation, pins: readable(fields({ message, by: user, at: whole(0) })) },
  searched: { query: words(MOST_SEARCH), in: maybe(uuid), page: whole(0), hits: readable(fields({ ...conversation, message, under: maybe(whole(1)) })), more: flag },
  caughtUp: {},
  group: { id: uuid, name, general: uuid, people: list(fields({ github: user, admin: flag })), muted: flag, pinned: flag, link: maybe(fields({ from: user, expiresAt: whole(0), uses: maybe(whole(1)) })) },
  gone: group,
  linked: { ...group, ...code },
  looked: { ...code, invite: maybe(fields({ ...group, name, people: whole(1), friends: list(user), admins: list(user), from: user, expiresAt: whole(0), joined: flag })) },
};

function checked<T>(shapes: Record<string, Record<string, Check>>, value: unknown, strict: boolean): T | null {
  const kind = (value as { kind?: unknown } | null)?.kind;
  return typeof kind !== 'string' || !Object.hasOwn(shapes, kind) ? null : passed(fields({ kind: oneOf(kind), ...shapes[kind] }, strict), value) as T | null;
}

/** One thing the window asks for, or null when the server would turn it away. */
export function checkedChatAction(value: unknown): ChatAction | null {
  const action = checked<ChatAction>(ACTIONS, value, true);
  return action?.kind === 'send' && (action.conversation === undefined) === (action.githubID === undefined)
    || action?.kind === 'report' && (action.message === undefined) === (action.githubID === undefined) ? null : action;
}

/** One frame the server says, or null for one this version doesn't read. */
export function receivedChat(value: unknown): ChatFrame | null {
  const frame = checked<ChatFrame>(FRAMES, value, false);
  if (frame?.kind !== 'messages') return frame;
  const skipped = (value as typeof frame).messages.length - frame.messages.length;
  return skipped === 0 ? frame : { ...frame, skipped };
}
