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
import type { ChatConversation, ChatMessage, ChatOutgoing, ChatPerson, ChatState, RemoteGitHubUser } from '@shifting/remote/contracts';
import { clock, plural, shortDate } from '@shifting/ui/displayText';

export const CHAT_ROUTE = /^#\/chats(?:\/(requests|[1-9]\d*))?$/;
export const REQUESTS_ROUTE = '#/chats/requests';
/** A direct chat is named by who it's with, so one with no messages yet has an address too. */
export const chatRoute = (person: RemoteGitHubUser): string => `#/chats/${person.id}`;

/** The other person of a direct conversation; you come first. */
export const other = (conversation: ChatConversation): RemoteGitHubUser => (conversation.members[1] ?? conversation.members[0]).github;
export const conversationWith = (state: ChatState, githubID: number): ChatConversation | undefined =>
  Object.values(state.conversations).find(conversation => other(conversation).id === githubID);

/** Someone you may be writing to: from the people the server told you of, or from your conversation, which doesn't say what you share. */
export function person(state: ChatState, githubID: number): { github: RemoteGitHubUser; shared?: number } | null {
  const known = [...state.people?.friends ?? [], ...state.found?.people ?? [], ...(state.people?.incoming ?? []).map(request => request.person),
    ...(state.people?.outgoing ?? []).map(request => request.person), ...state.people?.blocked ?? []].find(each => each.github.id === githubID);
  if (known !== undefined) return known;
  const conversation = conversationWith(state, githubID);
  return conversation === undefined ? null : { github: other(conversation) };
}

export const inCommon = (shared: number): string => shared === 0 ? 'No repositories in common' : `${plural(shared, 'repository', 'repositories')} in common`;

/** Message requests, which wait with the friend requests instead of in the list. */
export const messageRequests = (state: ChatState): ChatConversation[] =>
  Object.values(state.conversations).filter(conversation => conversation.status === 'request').sort(newestFirst);

/** What waits for you: unread messages of chats that aren't muted, and each request. */
export function waitingCount(state: ChatState): number {
  return Object.values(state.conversations).reduce((sum, conversation) => sum + (conversation.status === 'request' ? 1 : conversation.muted ? 0 : conversation.unread),
    state.people?.incoming.length ?? 0);
}

const lastAt = (conversation: ChatConversation): number => conversation.messages.at(-1)?.sentAt ?? 0;
const newestFirst = (one: ChatConversation, next: ChatConversation): number => lastAt(next) - lastAt(one);

/** The chats a list shows, newest first, by the name typed. */
export function chatList(state: ChatState, unreadOnly: boolean, typed: string): ChatConversation[] {
  const name = typed.trim().toLowerCase();
  return Object.values(state.conversations).filter(conversation => conversation.status !== 'request' && conversation.status !== 'hidden'
    && (!unreadOnly || conversation.unread > 0) && other(conversation).login.toLowerCase().includes(name)).sort(newestFirst);
}

/** Friends you have no chat with yet, by the name typed. */
export function friendsWithout(state: ChatState, typed: string): ChatPerson[] {
  const name = typed.trim().toLowerCase();
  const chats = new Set(Object.values(state.conversations).map(conversation => other(conversation).id));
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
  for (const each of [...state.found?.people ?? [], ...state.people?.friends ?? [], ...known, ...Object.values(state.conversations).map(conversation => ({ github: other(conversation) }))]) {
    if (each.github.login.toLowerCase().includes(name) && !people.has(each.github.id)) people.set(each.github.id, each);
  }
  return [...people.values()];
}

/** A chat's last words on one line. */
export function preview(conversation: ChatConversation): string {
  const last = conversation.messages.at(-1);
  if (last === undefined) return '';
  const words = last.deleted ? 'Message deleted' : last.text.replace(/\s+/g, ' ').trim();
  return last.from.id === conversation.members[0]?.github.id ? `You: ${words}` : words;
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

/** A message in the order it's drawn, under the dividers that come before it. */
export type LogRow = {
  message: Pick<ChatMessage, 'id' | 'from' | 'text' | 'replyTo' | 'sentAt'> & Partial<ChatMessage>;
  /** The day changed since the message before. */
  day?: string;
  /** The first one you hadn't read as you opened the chat. */
  isNew: boolean;
  /** From the same person soon after their last, so it goes without its head. */
  continued: boolean;
  outgoing?: ChatOutgoing;
};

const SAME_BREATH_MS = 5 * 60_000;

export function logRows(messages: ChatMessage[], outbox: ChatOutgoing[], me: RemoteGitHubUser, readTo: number, now: number): LogRow[] {
  const all: Omit<LogRow, 'day' | 'isNew' | 'continued'>[] = [...messages.map(message => ({ message })), ...outbox.map(outgoing =>
    ({ message: { id: outgoing.id, from: me, text: outgoing.text, replyTo: outgoing.replyTo, sentAt: outgoing.sentAt }, outgoing }))];
  let marked = false;
  return all.map((row, index) => {
    const before = all[index - 1]?.message;
    const { message } = row;
    const day = before === undefined || dayOf(before.sentAt) !== dayOf(message.sentAt) ? dayLabel(message.sentAt, now) : undefined;
    const isNew = !marked && message.number !== undefined && message.number > readTo && message.from.id !== me.id;
    marked ||= isNew;
    return { ...row, day, isNew, continued: day === undefined && !isNew && before?.from.id === message.from.id && message.replyTo === undefined
      && message.sentAt - (before?.sentAt ?? 0) < SAME_BREATH_MS };
  });
}

/** What a paste may carry that the server turns away: control characters, but line breaks and tabs. */
export const cleaned = (text: string): string => text.replace(/[^\P{Cc}\n\t]|\p{Cs}/gu, '').trim();

/** A GitHub username, as typed or from a profile's address. */
export function typedLogin(typed: string): string | null {
  const name = typed.trim().replace(/^(?:https?:\/\/)?(?:www\.)?github\.com\//i, '').replace(/^@/, '').replace(/\/$/, '');
  return /^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/.test(name) ? name : null;
}
