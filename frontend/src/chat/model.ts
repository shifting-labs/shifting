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
import { hiddenBy, type ChatConversation, type ChatGroup, type ChatMessage, type ChatOutgoing, type ChatPeople, type ChatPerson, type ChatState, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { clock, plural, shortDate } from '@shifting/ui/displayText';
import { topicAbout, withNumbers } from './links';
import type { ReviewLine } from './reviewLines';

export const CHAT_ROUTE = /^#\/chats(?:\/(requests|reports|[1-9]\d*|topic\/[0-9a-f-]{36}|join\/[A-Za-z0-9_-]{22}))?$/;
export const REQUESTS_ROUTE = '#/chats/requests';
export const REPORTS_ROUTE = '#/chats/reports';
/** A direct chat is named by who it's with, so one with no messages yet has an address too. */
export const chatRoute = (person: RemoteGitHubUser): string => `#/chats/${person.id}`;

/** A group's link, as an admin copies it, and the page that shows the group behind it. */
export const groupLink = (code: string): string => `shifting://group/${code}`;
const GROUP_LINK = /shifting:\/\/group\/([A-Za-z0-9_-]{22})(?![A-Za-z0-9_-])/i;
export const joinCode = (text: string): string | null => GROUP_LINK.exec(text)?.[1] ?? null;
export const joinRoute = (code: string): string => `#/chats/join/${code}`;

/** The conversations between two people; the others are a group's topics. */
const direct = (state: ChatState): ChatConversation[] => Object.values(state.conversations).filter(conversation => conversation.topic === undefined);
/** The other person of a direct conversation; you come first. */
export const other = (conversation: ChatConversation): RemoteGitHubUser => (conversation.members[1] ?? conversation.members[0]).github;
export const conversationWith = (state: ChatState, githubID: number): ChatConversation | undefined => direct(state).find(conversation => other(conversation).id === githubID);
export const routeOf = (conversation: ChatConversation): string => conversation.topic === undefined ? chatRoute(other(conversation)) : `#/chats/topic/${conversation.id}`;

/** A group's topics: General, then the one written in last; one nobody wrote in yet is new, so it comes before them. */
export const topicsOf = (state: ChatState, group: Pick<ChatGroup, 'id' | 'general'>): ChatConversation[] => Object.values(state.conversations)
  .filter(conversation => conversation.topic?.group === group.id).sort((one, next) => Number(next.id === group.general) - Number(one.id === group.general) || newestFirst(one, next));
/** What calls for you: every unread message, or in a muted chat those that reach you. */
export const calls = (conversation: ChatConversation): number => conversation.muted ? conversation.mentions : conversation.unread;

/** Someone you may be writing to: from the people the server told you of, or from your conversation, which doesn't say what you share. */
export function person(state: ChatState, githubID: number): { github: RemoteGitHubUser; shared?: number } | null {
  const known = [...state.people?.friends ?? [], ...state.found?.people ?? [], ...(state.people?.incoming ?? []).map(request => request.person),
    ...(state.people?.outgoing ?? []).map(request => request.person), ...state.people?.blocked ?? []].find(each => each.github.id === githubID)
    ?? Object.values(state.groups).flatMap(group => group.people).find(each => each.github.id === githubID);
  if (known !== undefined) return { github: known.github, ...('shared' in known ? { shared: known.shared } : {}) };
  const conversation = conversationWith(state, githubID);
  return conversation === undefined ? null : { github: other(conversation) };
}

export const inCommon = (shared: number): string => shared === 0 ? 'No repositories in common' : `${plural(shared, 'repository', 'repositories')} in common`;

/** Message requests, which wait with the friend requests instead of in the list. */
export const messageRequests = (state: ChatState): ChatConversation[] =>
  Object.values(state.conversations).filter(conversation => conversation.status === 'request').sort(newestFirst);

/** What waits for you: what calls for you in each chat, each request, and for an admin each report. */
export function waitingCount(state: ChatState): number {
  return Object.values(state.conversations).reduce((sum, conversation) => sum + (conversation.status === 'request' ? 1 : calls(conversation)),
    (state.people?.incoming.length ?? 0) + (state.people?.reports?.waiting.length ?? 0));
}

const lastAt = (conversation: ChatConversation): number => conversation.messages.at(-1)?.sentAt ?? (conversation.topic === undefined ? 0 : Infinity);
// Two without a message are equal, which Infinity - Infinity doesn't say.
const newestFirst = (one: ChatConversation, next: ChatConversation): number => lastAt(one) === lastAt(next) ? 0 : lastAt(next) - lastAt(one);

/**
 * A person or a group in the list. A group opens at General, and stands for all its topics: the one written in last, and what's unread
 * in any. `named` is the topic the name typed is of, when it isn't the group's.
 */
export type ListedChat = { conversation: ChatConversation; name: string; group?: ChatGroup; latest: ChatConversation; unread: number; named?: ChatConversation };
export type ListFilter = 'all' | 'unread' | 'people' | 'groups';

/** The chats a list shows, newest first, by the name typed; a group also goes by its topics' names. */
export function chatList(state: ChatState, show: ListFilter, typed: string): ListedChat[] {
  const name = typed.trim().toLowerCase();
  const people = direct(state).filter(conversation => conversation.status !== 'request').map((conversation): ListedChat =>
    ({ conversation, name: other(conversation).login, latest: conversation, unread: conversation.unread }));
  const groups = Object.values(state.groups).flatMap((group): ListedChat[] => {
    const topics = topicsOf(state, group);
    return topics[0]?.id !== group.general ? [] : [{ conversation: topics[0], name: group.name, group, unread: topics.reduce((sum, topic) => sum + calls(topic), 0),
      latest: [...topics].sort((one, next) => Number(one.messages.length === 0) - Number(next.messages.length === 0) || newestFirst(one, next))[0] }];
  });
  return [...show === 'groups' ? [] : people, ...show === 'people' ? [] : groups].flatMap((chat): ListedChat[] => {
    if (show === 'unread' && chat.unread === 0) return [];
    if (chat.name.toLowerCase().includes(name)) return [chat];
    const named = chat.group && topicsOf(state, chat.group).find(topic => topic.topic?.name.toLowerCase().includes(name));
    return named === undefined ? [] : [{ ...chat, named }];
  }).sort((one, next) => newestFirst(one.latest, next.latest));
}

/** A topic as short as it goes: a pull request's or an issue's number, or its own words. */
export function topicShort(name: string): string {
  const about = topicAbout(name);
  return about === null ? name : `#${about.reference.number}`;
}

/** The chat a message is in: whom it's with, or the group and the topic. */
export const placeOf = (state: ChatState, conversation: ChatConversation): string => conversation.topic === undefined ? other(conversation).login
  : `${state.groups[conversation.topic.group]?.name ?? 'Group'} · ${topicShort(conversation.topic.name)}`;

/** Friends you have no chat with yet, by the name typed. */
export function friendsWithout(state: ChatState, typed: string): ChatPerson[] {
  const name = typed.trim().toLowerCase();
  const chats = new Set(direct(state).map(conversation => other(conversation).id));
  return (state.people?.friends ?? []).filter(friend => !chats.has(friend.github.id) && friend.github.login.toLowerCase().includes(name));
}

/**
 * People here a typed username could mean: the ones the server found, and the ones you know here already, whom it leaves out when they
 * can't be searched for. ponytail: someone it leaves out counts no shared repositories unless they're a friend or a request.
 */
export function peopleHere(state: ChatState, login: string): { github: RemoteGitHubUser; shared?: number; askable?: boolean }[] {
  const name = login.toLowerCase();
  const people = new Map<number, { github: RemoteGitHubUser; shared?: number; askable?: boolean }>();
  const known = [...state.people?.incoming ?? [], ...state.people?.outgoing ?? []].map(request => request.person);
  for (const each of [...state.found?.people ?? [], ...state.people?.friends ?? [], ...known, ...direct(state).map(conversation => ({ github: other(conversation) }))]) {
    if (each.github.login.toLowerCase().includes(name) && !people.has(each.github.id)) people.set(each.github.id, each);
  }
  return [...people.values()];
}

const KEPT = {
  waiting: 'You reported this message. An admin will look at it.',
  left: 'You reported this message. An admin looked and left it.',
  suspended: 'You reported this message. An admin suspended their account.',
  blocked: 'You blocked them.',
  offensive: 'This may be offensive.',
};

/** What stands in the place of a message that's kept from you, or null: you see it as it is. */
export function keptWords(people: ChatPeople | null, conversation: Pick<ChatConversation, 'topic' | 'members'>, message: LogRow['message']): string | null {
  const why = hiddenBy(people, conversation, message);
  return why === null ? null : KEPT[why];
}

/** Whether you can report someone, or that message of theirs: to an admin who isn't them, and once. */
export const canReport = (people: ChatPeople | null, { id }: RemoteGitHubUser, message?: string): boolean =>
  people?.admins?.some(admin => admin !== id) === true && !people.reported?.some(each => each.message === message);

/** That someone came to the server with your invite, where their name stands beside it. */
export const CAME = 'Joined with your invite';

/** A chat's last words on one line, in a group with who said them. */
export function preview(people: ChatPeople | null, conversation: ChatConversation): string {
  const last = conversation.messages.at(-1);
  if (last === undefined) return conversation.topic === undefined ? '' : 'No messages yet';
  const you = conversation.members[0]?.github;
  if (last.event === 'joined' && conversation.topic === undefined && last.from.id !== you?.id) return CAME;
  if (last.event !== undefined) return eventText(last, you, conversation.topic === undefined);
  const words = keptWords(people, conversation, last) ?? wordsOf(last);
  return last.from.id === you?.id ? `You: ${words}` : conversation.topic === undefined ? words : `${last.from.login}: ${words}`;
}

/**
 * What a message says on one line, without Markdown's marks. ponytail: the common ones, found by pattern, since the message itself is
 * drawn in full; a real parse once a line reads wrong.
 */
export const wordsOf = ({ text, deleted }: Pick<ChatMessage, 'text'> & Partial<ChatMessage>): string => deleted === true ? 'Message deleted' : withNumbers(text
  .replace(/^ {0,3}(?:`{3,}|~{3,}).*$/gm, ' ')
  .replace(/!?\[([^[\]\n]+)\]\([^()\s]*\)/g, '$1')
  .replace(/^[ \t]*(?:#{1,6}|>|[-*+])(?=\s)/gm, '')
  .replace(/(\*\*|__|~~|(?<!`)`+(?!`))(?=\S)((?:(?!\1)[^])*\S)\1/g, '$2')
  .replace(/(?<![\p{L}\p{N}*_])([*_])(?=\S)([^*_\n]*\S)\1(?![\p{L}\p{N}*_])/gu, '$2'))
  .replace(/\s+/g, ' ').trim();

/** What someone did in a chat instead of saying something, as a line in it. Between two people, whoever joined came to the server with the other's invite. */
export function eventText({ event, from, text }: Pick<ChatMessage, 'event' | 'from' | 'text'>, you: RemoteGitHubUser | undefined, between: boolean): string {
  const who = from.id === you?.id ? 'You' : from.login;
  switch (event) {
    case 'joined': if (between) return who === 'You' ? `You joined with ${text}’s invite` : `${who} joined with your invite`;
      return text === '' ? `${who} joined with a link` : `${who} joined with a link from ${text}`;
    case 'added': return `${who} added ${text.split(', ').map(login => login === you?.login ? 'you' : login).join(', ')}`;
    case 'removed': return `${who} removed ${text}`;
    case 'renamed': return `${who} changed the name to ${text}`;
    case 'pinned': return `${who} pinned a message`;
    default: return `${who} left`;
  }
}

const dayOf = (at: number): number => new Date(at).setHours(0, 0, 0, 0);
const daysAgo = (at: number, now: number): number => Math.round((dayOf(now) - dayOf(at)) / 86_400_000);

/** The day a message came, over the first of that day. */
export function dayLabel(at: number, now: number): string {
  const ago = daysAgo(at, now);
  if (ago <= 0) return 'Today';
  if (ago === 1) return 'Yesterday';
  if (ago < 7) return new Date(at).toLocaleDateString('en-US', { weekday: 'long' });
  return shortDate(at, new Date(at).getFullYear() !== new Date(now).getFullYear());
}

/** When a chat's last message came: its time today, else its day. */
export function listTime(at: number, now: number): string {
  const ago = daysAgo(at, now);
  if (ago <= 0) return clock(at);
  if (ago === 1) return 'Yesterday';
  return ago < 7 ? new Date(at).toLocaleDateString('en-US', { weekday: 'short' }) : shortDate(at, new Date(at).getFullYear() !== new Date(now).getFullYear());
}

/** Its day and time, where nothing around it says the day. */
export const dayAndTime = (at: number, now: number): string => `${dayLabel(at, now)}, ${clock(at)}`;

/** A message, or what happened on GitHub, in the order it's drawn, under the dividers that come before it. */
export type LogRow = {
  message: Pick<ChatMessage, 'id' | 'from' | 'text' | 'replyTo' | 'sentAt'> & Partial<ChatMessage>;
  /** The day changed since the message before. */
  day?: string;
  /** The first one you hadn't read as you opened the chat. */
  isNew: boolean;
  /** From the same person soon after their last, so it goes without its head. */
  continued: boolean;
  outgoing?: ChatOutgoing;
  /** What happened on GitHub at this time, in a message's place. */
  line?: ReviewLine;
};

const SAME_BREATH_MS = 5 * 60_000;

/** `lines` come in order of time, each before the first message after it. */
export function logRows(messages: ChatMessage[], outbox: ChatOutgoing[], me: RemoteGitHubUser, readTo: number, now: number, lines: ReviewLine[] = []): LogRow[] {
  type Row = Omit<LogRow, 'day' | 'isNew' | 'continued'>;
  const happened = lines.map((line): Row => ({ message: { id: line.id, from: { id: 0, login: line.who }, text: '', sentAt: line.at }, line }));
  const all: Row[] = [...messages.flatMap((message): Row[] => {
    const later = happened.findIndex(row => row.message.sentAt >= message.sentAt);
    return [...happened.splice(0, later < 0 ? happened.length : later), { message }];
  }), ...happened, ...outbox.map((outgoing): Row =>
    ({ message: { id: outgoing.id, from: me, text: outgoing.text, replyTo: outgoing.replyTo, sentAt: outgoing.sentAt }, outgoing }))];
  const said = (row: Row | undefined) => row !== undefined && row.line === undefined && row.message.event === undefined;
  let marked = false;
  return all.map((row, index) => {
    const before = all[index - 1]?.message;
    const { message } = row;
    const day = before === undefined || dayOf(before.sentAt) !== dayOf(message.sentAt) ? dayLabel(message.sentAt, now) : undefined;
    const isNew = !marked && message.number !== undefined && message.number > readTo && message.from.id !== me.id && message.event === undefined;
    marked ||= isNew;
    return { ...row, day, isNew, continued: day === undefined && !isNew && before?.from.id === message.from.id && message.replyTo === undefined
      && said(row) && said(all[index - 1]) && message.sentAt - before.sentAt < SAME_BREATH_MS };
  });
}

/** What a paste may carry that the server turns away: control characters, but line breaks and tabs. */
export const cleaned = (text: string): string => text.replace(/[^\P{Cc}\n\t]|\p{Cs}/gu, '').trim();

/** A GitHub username, as typed or from a profile's address. */
export function typedLogin(typed: string): string | null {
  const name = typed.trim().replace(/^(?:https?:\/\/)?(?:www\.)?github\.com\//i, '').replace(/^@/, '').replace(/\/$/, '');
  return /^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/.test(name) ? name : null;
}
