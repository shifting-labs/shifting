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
import { applyChat, CHAT_REPOSITORY, checkedChatAction, hiddenBy, NO_CHAT, receivedChat, type ChatAction, type ChatConversation, type ChatEvent, type ChatLink, type ChatMessage,
  type ChatOutgoing, type ChatSnapshot, type ChatState, type ChatUpdate } from './chat';

export type ChatFeedHost = {
  /** One operation on the helper that keeps the server connection. */
  helper: (operation: 'chatInbox' | 'chatSend', payload?: object) => Promise<{ chat?: unknown; moreChanges?: boolean }>;
  /** Tells the window, which may be closed. */
  changed: (update: ChatUpdate) => void;
  /** The window asks where chat stands, so its page hears what it's told from here on. */
  listening?: () => void;
  /** The public repositories this Mac works in on GitHub, as owner/name, which the server counts for "people who share a repository". */
  repositories: () => Promise<string[]>;
  /** A new message for this person, with what they let a notification show. */
  notify: (message: ChatMessage, conversation: ChatConversation, showText: boolean) => void;
};

/** How often chat is looked at without a hint, which a helper that stopped can't give; asking also starts it again. */
const LOOK_MS = 30_000;
/** A message the server hasn't sent back by now, while connected, didn't go: it gives no answer to one it won't take. */
const ECHO_MS = 20_000;
const MOST_REPOSITORIES = 1000;
const LINKS: readonly unknown[] = ['off', 'connecting', 'connected', 'unsupported', 'suspended'] satisfies ChatLink[];

/**
 * Chat on this Mac's main side, which keeps the conversations while the app runs, with its window open or not: it takes what the
 * helper holds, asks the server for what it missed after each connection, and sends again what the server never answered.
 */
export class ChatFeed {
  private state: ChatState = NO_CHAT;
  private number = 0;
  private run: string | null = null;
  /** The start of a frame whose end the next answer brings. */
  private partial = Buffer.alloc(0);
  /** It caught up once since chat came on, so what comes now is new to this Mac's person. */
  private caughtUp = false;
  private hinted = false;
  private draining: Promise<void> | null = null;
  /** Frames go out one at a time, in the order they were said. */
  private sent: Promise<unknown> = Promise.resolve();
  private readonly look: ReturnType<typeof setInterval>;

  constructor(private readonly host: ChatFeedHost) {
    this.look = setInterval(() => { if (this.state.link !== 'off') void this.hint(); }, LOOK_MS);
    this.look.unref?.();
  }

  close(): void {
    clearInterval(this.look);
  }

  snapshot(): ChatSnapshot {
    this.host.listening?.();
    return { number: this.number, state: this.state };
  }

  /** The helper says frames wait, or that chat connected or dropped; settles once they're taken. */
  hint(): Promise<void> {
    this.hinted = true;
    return this.draining ??= this.drain().finally(() => {
      this.draining = null;
      if (this.hinted) void this.hint();
    });
  }

  private async drain(): Promise<void> {
    while (this.hinted) {
      this.hinted = false;
      for (let more = true; more;) {
        const reply = await this.host.helper('chatInbox').catch(() => null);
        if (reply === null) {
          // No helper, or none that answers: chat shows as off until one says otherwise, and a chat that was on as connecting.
          this.apply([{ kind: 'link', link: this.state.link === 'unknown' || this.state.link === 'off' ? 'off' : 'connecting' }]);
          return;
        }
        more = reply.moreChanges === true;
        this.take(reply.chat);
      }
    }
  }

  private take(value: unknown): void {
    const chat = (value ?? {}) as { state?: unknown; run?: unknown; frames?: unknown };
    if (!LINKS.includes(chat.state)) return;
    const link = chat.state as ChatLink;
    const run = typeof chat.run === 'string' ? chat.run : null;
    const events: ChatEvent[] = [{ kind: 'link', link }];
    const starts = run !== null && run !== this.run && link === 'connected';
    if (run !== this.run) {
      this.partial = Buffer.alloc(0);
      if (run !== null) events.push({ kind: 'run' });
      // One that dropped before it was asked what this Mac missed starts over with the next connection.
      this.run = starts ? run : null;
    }
    if (typeof chat.frames === 'string') this.partial = Buffer.concat([this.partial, Buffer.from(chat.frames, 'base64')]);
    for (let end = this.partial.indexOf(10); end >= 0; end = this.partial.indexOf(10)) {
      const frame = readFrame(this.partial.subarray(0, end).toString('utf8'));
      this.partial = this.partial.subarray(end + 1);
      if (frame !== null) events.push(frame);
    }
    const unnamed = this.state.people === null;
    this.apply(events);
    // The server passes over someone it has no GitHub name for, so they ask again once an admin gives it.
    if (starts || unnamed && this.state.people !== null) void this.begin();
  }

  private apply(events: ChatEvent[]): void {
    const changes = events.filter(event => event.kind !== 'link' || event.link !== this.state.link);
    for (const event of changes) {
      const before = this.state;
      this.state = applyChat(before, event);
      if (event.kind === 'messages') this.announce(before, event.conversation, event.messages);
      if (event.kind === 'link' && event.link === 'off') this.caughtUp = false;
      if (event.kind === 'caughtUp') {
        this.caughtUp = true;
        for (const waiting of this.state.outbox) if (!waiting.unsent) this.deliver(waiting);
      }
    }
    if (changes.length > 0) this.host.changed({ number: ++this.number, events: changes });
  }

  /**
   * The newest message to tell of: from the other in a direct conversation that isn't muted, or that they came with this person's invite;
   * in a group, one that reaches this person, muted or not, or any other outside its threads when they asked for every message, but none of
   * someone they blocked. What waited before this Mac first caught up only counts as unread.
   */
  private announce(before: ChatState, id: string, messages: ChatMessage[]): void {
    const { people, conversations } = this.state;
    const conversation = conversations[id];
    if (!this.caughtUp || conversation === undefined || people === null || conversation.status !== 'open') return;
    const [me] = conversation.members;
    const { direct, mentions, groups } = people.notifications;
    const wanted = (each: ChatMessage) => (each.event === undefined || each.event === 'joined' && conversation.topic === undefined) && hiddenBy(people, conversation, each) !== 'blocked' && (conversation.topic === undefined ? direct && !conversation.muted
      : me !== undefined && each.reaches.includes(me.github.id) ? mentions : groups && !conversation.muted && each.thread === undefined);
    const seen = Math.max(before.conversations[id]?.latest ?? 0, me?.read ?? 0);
    const message = messages.findLast(each => each.number > seen && !each.deleted && each.from.id !== me?.github.id && wanted(each));
    if (message !== undefined) this.host.notify(message, conversation, people.notifications.showText && hiddenBy(people, conversation, message) === null);
  }

  /** A connection asks for what this Mac missed, and says what it works in once that's known: GitHub may take its time. */
  private async begin(): Promise<void> {
    void this.host.repositories().then(repositories => {
      const names = [...new Set(repositories.map(name => name.toLowerCase()))].filter(name => CHAT_REPOSITORY.test(name)).slice(0, MOST_REPOSITORIES);
      return this.send({ kind: 'repositories', repositories: names });
    }).catch(() => undefined);
    const seen = Object.values(this.state.conversations).filter(held => held.change > 0).map(held => ({ conversation: held.id, change: held.change }));
    await this.send({ kind: 'catchUp', seen }).catch(() => undefined);
  }

  /** One thing the window asks for. A message goes to the outbox first, and stays there until the server sends it back. */
  async act(value: unknown): Promise<void> {
    const action = checkedChatAction(value);
    if (action === null) throw new Error('Chat can’t send that.');
    if (action.kind === 'send') {
      const { kind: _kind, ...message } = action;
      this.apply([{ kind: 'sending', message: { ...message, sentAt: Date.now() } }]);
      this.deliver(message);
      return;
    }
    if (action.kind === 'older') this.apply([{ kind: 'loading', conversation: action.conversation, thread: action.thread }]);
    await this.send(action);
  }

  /** Takes a message that didn't go off the outbox. */
  discard(id: unknown): void {
    if (typeof id === 'string') this.apply([{ kind: 'discard', id }]);
  }

  private deliver({ id, conversation, githubID, text, replyTo, thread }: Omit<ChatOutgoing, 'sentAt' | 'unsent'>): void {
    void this.send({ kind: 'send', id, conversation, githubID, text, replyTo, thread }).then(() => {
      setTimeout(() => {
        if (this.state.link === 'connected' && this.state.outbox.some(waiting => waiting.id === id)) this.apply([{ kind: 'unsent', id }]);
      }, ECHO_MS).unref?.();
    // Not connected: it goes once this Mac caught up.
    }, () => undefined);
  }

  private send(frame: ChatAction | { kind: 'repositories'; repositories: string[] } | { kind: 'catchUp'; seen: { conversation: string; change: number }[] }): Promise<void> {
    const next = this.sent.then(() => this.host.helper('chatSend', { frame: JSON.stringify({ type: 'chat', frame }) }));
    this.sent = next.catch(() => undefined);
    return next.then(() => undefined);
  }
}

function readFrame(line: string): ChatEvent | null {
  let frame: ReturnType<typeof receivedChat> = null;
  try { frame = receivedChat((JSON.parse(line) as { frame?: unknown } | null)?.frame); }
  catch { /* not JSON */ }
  if (frame === null) console.warn('Chat left out a frame it can’t read.');
  return frame;
}
