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
import fs from 'node:fs';
import type { WebContents } from 'electron';
import { pageTeam } from './browserGroups';
import { writePrivateJson } from './privateFile';

/**
 * Reads the Slack pages. A page Shifting reads is Slack's own web app, signed in by the user; Shifting listens to
 * the messages Slack sends that page (Electron's debugger, network events only), and asks Slack's API from inside a page
 * of the group, at the page's own origin with the token the page keeps, so the token never leaves the page. What it reads
 * goes to the backend, which decides what reaches Home.
 */

/** The only methods Shifting calls; each reads. Sending is a separate, explicit path. */
const READS = new Set(['client.counts', 'conversations.history', 'conversations.replies', 'conversations.info', 'team.info', 'usergroups.list', 'users.info', 'users.conversations']);
const TICK_MS = 60_000;
/** After a page's live connection opens again, as after the Mac wakes, what it missed is read once things settle. */
const RECONNECT_CATCH_UP_MS = 5_000;
/** A workspace never read before is read back this far. */
const FIRST_LOOK_S = 24 * 60 * 60;
/** After Slack says to slow down, a workspace waits this long. */
const BACK_OFF_MS = 10 * 60_000;
const HISTORY_PAGE = 100;
/** How many of a channel's last messages the backend gets when it asks for them. */
const LAST_MESSAGES = 50;
/** People looked up at once, so the names of a busy thread are here before the backend stops waiting. */
const NAMES_AT_ONCE = 10;
/** After the backend did not answer, it is asked again this much later. */
const ASK_AGAIN_MS = 5_000;
/** Slack's own words for a page that is not signed in to the workspace. */
const SIGNED_OUT = new Set(['not_signed_in', 'not_authed', 'invalid_auth', 'token_revoked', 'token_expired', 'account_inactive']);
/** With these Slack says no, and may have done it all the same. */
const PERHAPS_DONE = new Set(['fatal_error', 'internal_error']);

export type SlackEvent = Record<string, unknown> & { type: 'message'; channel: string };
type Answer = Record<string, unknown> & { ok?: boolean; error?: string };
type Workspace = { team: string; name: string; url: string; userId: string };
/** What the backend wants read: each workspace's schedule, the channels read whole, and the user's threads to watch. */
export type ReadingPlan = {
  quiet: boolean;
  workspaces: { team: string; everyMinutes: number }[];
  channels: { team: string; channel: string }[];
  threads: { team: string; channel: string; ts: string }[];
};
/** A message as the backend takes it: a new one, an edit or a deletion, named, with Slack's own structure as JSON. */
export type GroupEvent = {
  change: 'MESSAGE' | 'EDIT' | 'DELETE';
  channel: string;
  ts: string;
  bot: boolean;
  channelName?: string;
  channelType?: 'im' | 'mpim' | 'channel';
  threadTs?: string;
  /** Who started the thread a reply is in. */
  parentUser?: string;
  user?: string;
  userName?: string;
  text?: string;
  structure?: string;
};
/** One thing the backend asks of a Slack page. After `expiresAt` nobody waits for it any more. */
export type SlackRequest = { id: string; team: string; expiresAt: number } & (
  | { action: 'THREAD'; channel: string; ts: string }
  | { action: 'HISTORY'; channel: string }
  | { action: 'CHANNELS' }
  | { action: 'PLACE'; channel: string }
  | { action: 'POST'; channel: string; ts: string | null; text: string });
/** Why nothing came of it: no page could ask Slack, Slack said no, or nobody knows, and then a post may have landed. */
export type SlackFailure = 'UNREACHABLE' | 'REFUSED' | 'NO_ANSWER';
/** What became of a request, with Slack's own word for a no. */
export type SlackAnswer = {
  failure?: SlackFailure;
  reason?: string;
  thread?: GroupThread;
  channels?: { id: string; name: string }[];
  /** Slack's link to the message that it took. */
  posted?: string;
};
type Backend = {
  plan: () => Promise<ReadingPlan>;
  events: (team: string, userId: string, events: GroupEvent[]) => Promise<void>;
  checked: (team: string) => Promise<void>;
  workspaces: (workspaces: (Workspace & { live: boolean; mentions: { id: string; handle: string }[] })[]) => Promise<void>;
  /** What the backend asks for, once that is more than it was at version `after`. */
  requests: (after: number) => Promise<{ version: number; requests: SlackRequest[] }>;
  answer: (id: string, answer: SlackAnswer) => Promise<void>;
};
type Page = { contents: WebContents; groupId: string };
/** A thread read from a group's page: its first message, then each reply, with Slack's structure. A channel's last messages have the same shape. */
export type GroupThread = { channelId: string; channelName: string | null; posts: { ts: string; authorId: string; authorName: string; text: string; blocks: string | null }[] };

/** Something Slack did not do, in words for the user. */
export class SlackError extends Error {
  constructor(message: string, readonly failure: SlackFailure, readonly reason?: string) { super(message); }
}

/** What an answer without `ok` means; none at all came when it is null. */
function slackError(answer: Answer | null, message: string): SlackError {
  const reason = typeof answer?.error === 'string' ? answer.error : '';
  if (SIGNED_OUT.has(reason)) return new SlackError(message, 'UNREACHABLE', reason);
  // What stands between Slack and the page answers with an HTTP error too, after Slack may have done it.
  return answer?.ok !== false || PERHAPS_DONE.has(reason) || reason.startsWith('http_5') ? new SlackError(message, 'NO_ANSWER') : new SlackError(message, 'REFUSED', reason);
}

/** The message events in one frame of Slack's live stream; anything else in it is left out. */
export function frameMessages(payload: string): SlackEvent[] {
  let data: unknown;
  try { data = JSON.parse(payload); }
  catch { return []; }
  return (Array.isArray(data) ? data : [data]).filter((item): item is SlackEvent =>
    item !== null && typeof item === 'object' && (item as Record<string, unknown>).type === 'message' && typeof (item as Record<string, unknown>).channel === 'string');
}

/**
 * A call made inside Slack's page, to the page's own origin: a call to the workspace's own host is refused by the browser
 * after Slack has run it, so a second address would run a call twice. Only Slack's answer comes back. Status 429 is how Slack
 * says to slow down.
 *
 * @param until when it must have been made, or else is not made at all
 */
export function pageCall(team: string, method: string, params: Record<string, string | number | boolean>, until?: number): string {
  return `(async () => {
  const left = ${until === undefined ? 'null' : `${until} - Date.now()`};
  if (left !== null && left <= 0) return null;
  const team = (JSON.parse(localStorage.getItem('localConfig_v2') || '{}').teams || {})[${JSON.stringify(team)}];
  if (!team || !team.token) return { ok: false, error: 'not_signed_in' };
  const form = new FormData();
  form.append('token', team.token);
  for (const [key, value] of Object.entries(${JSON.stringify(params)})) form.append(key, String(value));
  const response = await fetch('https://app.slack.com/api/' + ${JSON.stringify(method)}, { method: 'POST', body: form, credentials: 'include',
    ...(left === null ? {} : { signal: AbortSignal.timeout(left) }) });
  return response.ok ? response.json() : { ok: false, error: response.status === 429 ? 'ratelimited' : 'http_' + response.status };
})()`;
}

const PICTURE_BYTES = 25 * 1024 * 1024;
const BOX_WAIT_MS = 15_000;
const BOX_POLL_MS = 250;

/** Where Slack's web app shows a conversation; a thread opens in its side pane. */
export function conversationAddress(team: string, channel: string, threadTs: string | null): string {
  return `https://app.slack.com/client/${team}/${channel}${threadTs === null ? '' : `/thread/${channel}-${threadTs}`}`;
}

/**
 * Puts the user's words in Slack's own message box, as typing, replacing what was there; Slack's own Send is left to the user.
 * A thread's box is the one labeled "Reply…", a conversation's "Message…".
 */
export async function fillSlackBox(contents: WebContents, text: string, thread: boolean, wait = (ms: number) => new Promise(resolve => setTimeout(resolve, ms))): Promise<void> {
  const focus = `(() => {
  const box = [...document.querySelectorAll('.ql-editor[data-qa="texty_input"]')].find(found => (found.getAttribute('aria-label') || '').startsWith(${JSON.stringify(thread ? 'Reply' : 'Message')}));
  if (!box) return false;
  box.focus();
  return document.activeElement === box;
})()`;
  for (let waited = 0; ; waited += BOX_POLL_MS) {
    if (await contents.executeJavaScript(focus).catch(() => false) === true) break;
    if (waited >= BOX_WAIT_MS) throw new Error('Slack\'s message box didn\'t open. Type your words in Slack.');
    await wait(BOX_POLL_MS);
  }
  contents.focus();
  contents.selectAll();
  await contents.insertText(text);
}

/** Kinds of message that are words someone wrote; joins, topic changes and the like are left out. */
const WRITTEN = new Set([undefined, 'thread_broadcast', 'file_share', 'me_message']);
/** What a thread or a channel shows: an integration's message brings no card to Home, but a thread can begin with one. */
const SHOWN = new Set([...WRITTEN, 'bot_message']);

/** Slack's own structure of a message, as the backend keeps it, with the names of the people it mentions. */
function structure(message: Record<string, unknown>): string | undefined {
  const parts = Object.fromEntries(['blocks', 'files', 'attachments', 'mention_names'].filter(key => message[key] !== undefined)
    .map(key => [key === 'mention_names' ? 'names' : key, message[key]]));
  return Object.keys(parts).length > 0 ? JSON.stringify(parts) : undefined;
}

function messagesOf(answer: Answer): Record<string, unknown>[] {
  return Array.isArray(answer.messages) ? answer.messages as Record<string, unknown>[] : [];
}

/** The people a message mentions, in its words and its structure. */
export function mentionedUsers(message: Record<string, unknown>): string[] {
  const found = JSON.stringify([message.text, message.blocks, message.attachments]).matchAll(/<@([UW][A-Z0-9]+)|"user_id":"([UW][A-Z0-9]+)"/g);
  return [...new Set([...found].map(match => match[1] ?? match[2]))];
}

/** One Slack event as the backend takes it, or null for one that isn't someone's words, an edit or a deletion. */
export function groupEvent(event: SlackEvent): GroupEvent | null {
  const text = (value: unknown) => typeof value === 'string' ? value : '';
  if (event.subtype === 'message_deleted') return typeof event.deleted_ts === 'string' ? { change: 'DELETE', channel: event.channel, ts: event.deleted_ts, bot: false } : null;
  if (event.subtype === 'message_changed') {
    const message = event.message as Record<string, unknown> | undefined;
    return typeof message?.ts === 'string' ? { change: 'EDIT', channel: event.channel, ts: message.ts, text: text(message.text), structure: structure(message), bot: false } : null;
  }
  if (!WRITTEN.has(event.subtype as string | undefined) || typeof event.ts !== 'string') return null;
  return {
    change: 'MESSAGE', channel: event.channel, ts: event.ts, bot: typeof event.bot_id === 'string',
    ...(typeof event.thread_ts === 'string' ? { threadTs: event.thread_ts } : {}), ...(typeof event.parent_user_id === 'string' ? { parentUser: event.parent_user_id } : {}),
    ...(typeof event.user === 'string' ? { user: event.user } : {}),
    ...(typeof event.user_name === 'string' ? { userName: event.user_name } : {}), ...(typeof event.channel_name === 'string' ? { channelName: event.channel_name } : {}),
    ...(typeof event.channel_type === 'string' ? { channelType: event.channel_type as GroupEvent['channelType'] } : {}),
    text: text(event.text), structure: structure(event),
  };
}

/** The 88px icon covers the 40px tile on a Retina display. Keep the workspace letter for Slack's generic image. */
function workspaceIcon(answer: Answer, team: string): string | undefined {
  const info = answer.team as { id?: string; icon?: Record<string, unknown> } | undefined;
  if (info?.id !== team || !info.icon || info.icon.image_default) return;
  for (const size of [88, 102, 132, 68, 44, 34]) {
    const image = info.icon[`image_${size}`];
    const url = typeof image === 'string' ? URL.parse(image) : null;
    if (url?.protocol === 'https:' && !url.username && !url.password && url.hostname.endsWith('.slack-edge.com')) return url.href;
  }
}

/** The workspaces the page's Slack is signed in to, without their tokens. */
const SIGNED_IN = `(() => Object.values(JSON.parse(localStorage.getItem('localConfig_v2') || '{}').teams || {})
  .filter(team => team && team.token).map(team => ({ team: team.id, name: team.name, url: team.url, userId: team.user_id })))()`;

export class SlackGroupReader {
  private readonly pages = new Map<number, Page>();
  /** The newest message read in each conversation, by workspace and channel; a thread's replies by channel and thread. */
  private cursors: Record<string, Record<string, string>> | null = null;
  private readonly checkedAt = new Map<string, number>();
  private readonly pausedUntil = new Map<string, number>();
  private readonly checking = new Map<string, Promise<void>>();
  private readonly names = new Map<string, string>();
  /** Who started each thread a reply came in, by workspace, channel and thread. */
  // ponytail: kept until the app quits; one short entry per thread replied in.
  private readonly starters = new Map<string, string>();
  private readonly faces = new Map<string, Map<string, string>>();
  private readonly conversations = new Map<string, { name: string; type: 'im' | 'mpim' | 'channel' }>();
  private reported = '';
  /** Who the user is in each signed-in workspace, as the pages last said. */
  private readonly known = new Map<string, Workspace>();
  private timer: ReturnType<typeof setInterval> | null = null;
  private following = false;
  /** Every request that was begun, so that none is done twice. */
  // ponytail: kept until the app quits; one id for each request.
  private readonly begun = new Set<string>();

  constructor(private readonly backend: Backend, private readonly cursorsFile: () => string,
    private readonly now: () => number = Date.now, private readonly jitter: () => number = Math.random) {}

  start(): void {
    this.timer ??= setInterval(() => void this.tick().catch(error => console.warn('Unable to check Slack', error)), TICK_MS);
    this.timer.unref?.();
    void this.follow();
  }

  /**
   * While there is a Slack page, asks the backend what it wants of Slack, which it cannot reach itself, does each thing once and says what became
   * of it. The backend holds its answer until there is something, so what it asks for is done at once.
   *
   * It begins with the first page that has loaded: Electron holds back what is to run in one that still loads, and a message that waits there
   * until its time is over would count as one that may have been sent.
   */
  private async follow(): Promise<void> {
    const loaded = [...this.pages.values()].some(({ contents }) => !contents.isDestroyed() && !contents.isLoadingMainFrame());
    if (this.following || !loaded) return;
    this.following = true;
    let version = -1;
    while (this.timer !== null && this.pages.size > 0) {
      try {
        const asked = await this.backend.requests(version);
        version = asked.version;
        for (const request of asked.requests.filter(({ id }) => !this.begun.has(id))) {
          this.begun.add(request.id);
          void this.answer(request);
        }
      }
      catch { await new Promise<void>(resolve => { setTimeout(resolve, ASK_AGAIN_MS).unref?.(); }); }
    }
    this.following = false;
  }

  private async answer(request: SlackRequest): Promise<void> {
    const answer = await this.serve(request).catch((error: unknown): SlackAnswer =>
      error instanceof SlackError ? { failure: error.failure, ...(error.reason === undefined ? {} : { reason: error.reason }) } : { failure: 'NO_ANSWER' });
    await this.backend.answer(request.id, answer).catch(error => console.warn('Unable to hand over what Slack answered', error));
  }

  private async serve(request: SlackRequest): Promise<SlackAnswer> {
    const { team } = request;
    if (request.action === 'POST') return { posted: (await this.post(team, request.channel, request.ts, request.text, request.expiresAt)).permalink };
    if ((this.pausedUntil.get(team) ?? 0) > this.now()) throw new SlackError('Slack asked to wait.', 'REFUSED', 'ratelimited');
    if (request.action === 'CHANNELS') return { channels: await this.channels(team) };
    if (request.action === 'PLACE') return { channels: [{ id: request.channel, name: await this.place(team, request.channel) }] };
    return { thread: request.action === 'THREAD' ? await this.thread(team, request.channel, request.ts) : await this.history(team, request.channel) };
  }

  dispose(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
  }

  /** Slack switches both channels and workspaces in place. Only a new workspace needs a new icon. */
  private watchIcon(page: Page, setIcon: (icon: string | undefined) => void): void {
    const { contents } = page;
    let iconTeam: string | null = null;
    const clearIcon = () => {
      iconTeam = null;
      setIcon(undefined);
    };
    const refreshIcon = () => {
      const team = pageTeam(contents.getURL());
      if (team === iconTeam) return;
      clearIcon();
      if (team === null || (this.pausedUntil.get(team) ?? 0) > this.now()) return;
      iconTeam = team;
      void this.call(page, team, 'team.info', { team }).then(answer => {
        if (contents.isDestroyed() || iconTeam !== team) return;
        if (answer === null) iconTeam = null;
        else setIcon(workspaceIcon(answer, team));
      });
    };
    contents.on('did-navigate', clearIcon);
    contents.on('did-finish-load', refreshIcon);
    contents.on('did-navigate-in-page', refreshIcon);
  }

  /** A page Shifting reads was made: its stream is listened to once it has loaded, since the debugger answers only a page. */
  watch(contents: WebContents, groupId: string, setIcon?: (icon: string | undefined) => void): void {
    const page = { contents, groupId };
    this.pages.set(contents.id, page);
    contents.once('destroyed', () => this.pages.delete(contents.id));
    // At did-finish-load Electron still holds back what is to run in the page.
    contents.on('did-stop-loading', () => void this.follow());
    if (setIcon) this.watchIcon(page, setIcon);
    const listen = () => {
      if (contents.isDestroyed() || contents.debugger.isAttached()) return;
      try { contents.debugger.attach('1.3'); }
      catch (error) {
        // DevTools on the page holds the debugger; reading resumes the next time the page loads.
        console.warn('Unable to read a Slack page', error);
        return;
      }
      contents.debugger.on('message', (_event, method, params: Record<string, unknown>) => {
        const team = pageTeam(contents.getURL());
        if (team === null) return;
        if (method === 'Network.webSocketCreated') {
          setTimeout(() => void this.check(team).catch(error => console.warn('Unable to catch up on Slack', error)), RECONNECT_CATCH_UP_MS).unref?.();
        }
        else if (method === 'Network.webSocketFrameReceived') {
          const response = params.response as { opcode?: number; payloadData?: string } | undefined;
          if (response?.opcode !== 1 || typeof response.payloadData !== 'string') return;
          const events = frameMessages(response.payloadData);
          if (events.length > 0) void this.send(team, events, contents).catch(error => console.warn('Unable to keep Slack messages', error));
        }
      });
      void contents.debugger.sendCommand('Network.enable').catch(error => console.warn('Unable to read a Slack page', error));
    };
    contents.on('did-navigate', listen);
  }

  /**
   * One pass: tell the backend which workspaces are signed in, then check each one that is due. A page brings its own workspace's messages as
   * they come, so that one is due only after Slack asked to wait: what came as the page connected again meanwhile was not read.
   */
  async tick(): Promise<void> {
    // Without a Slack page there is nothing to read and nothing to ask the backend.
    if (this.pages.size === 0) return;
    const signedIn = await this.signedIn();
    const live = new Set([...this.pages.values()].flatMap(page => pageTeam(page.contents.getURL()) ?? []));
    await this.report(signedIn, live);
    const plan = await this.backend.plan();
    if (plan.quiet) return;
    for (const { workspace } of signedIn) {
      const every = plan.workspaces.find(entry => entry.team === workspace.team)?.everyMinutes ?? 15;
      const last = this.checkedAt.get(workspace.team) ?? 0;
      const due = live.has(workspace.team) ? (this.pausedUntil.get(workspace.team) ?? 0) > last
        // A little spread, so checks don't land on the minute every time.
        : every > 0 && this.now() - last >= every * 60_000 * (0.9 + 0.2 * this.jitter());
      if (due) await this.check(workspace.team, plan);
    }
  }

  /** A thread, read through a page signed in to its workspace; Shifting's other features read it from the backend next. */
  async thread(team: string, channel: string, ts: string): Promise<GroupThread> {
    // Slack's most at once: it lists the oldest first, so a smaller page of a long thread leaves out its newest messages.
    const { page, answer } = await this.asked(team, 'conversations.replies', { channel, ts, limit: 1000 }, 'Slack didn\'t return the thread. Try again.');
    return this.told(page, team, channel, messagesOf(answer));
  }

  /** The last messages of a channel, oldest first, without the answers in their threads. */
  private async history(team: string, channel: string): Promise<GroupThread> {
    const { page, answer } = await this.asked(team, 'conversations.history', { channel, limit: LAST_MESSAGES }, 'Slack didn\'t return the messages. Try again.');
    return this.told(page, team, channel, messagesOf(answer).reverse());
  }

  /** What Slack calls a place to write in: "#release", the person a DM is with, or the people of a group DM. An id it does not know has no name. */
  private async place(team: string, id: string): Promise<string> {
    const failed = 'Slack didn\'t say where this goes. Try again.';
    let user = id;
    if (!/^[UW]/.test(id)) {
      const { answer } = await this.asked(team, 'conversations.info', { channel: id }, failed);
      const info = answer.channel as { name?: string; is_im?: boolean; is_mpim?: boolean; user?: string } | undefined;
      if (!info?.is_im) {
        if (!info?.name) throw new SlackError(failed, 'NO_ANSWER');
        // Slack names a group DM "mpdm-ana--ben--cara-1".
        return info.is_mpim ? info.name.replace(/^mpdm-|-\d+$/g, '').split('--').join(', ') : `#${info.name}`;
      }
      user = info.user ?? '';
    }
    const { answer } = await this.asked(team, 'users.info', { user }, failed);
    const found = answer.user as { name?: string; real_name?: string; profile?: { display_name?: string } } | undefined;
    const name = found?.profile?.display_name || found?.real_name || found?.name;
    if (!name) throw new SlackError(failed, 'NO_ANSWER');
    return name;
  }

  /** What Slack answers to a read that somebody waits for. */
  private async asked(team: string, method: string, params: Record<string, string | number | boolean>, message: string): Promise<{ page: Page; answer: Answer }> {
    const page = await this.pageFor(team);
    if (!page) throw new SlackError('Open a Slack page first.', 'UNREACHABLE');
    const answer = await this.ask(page, team, method, params);
    if (!answer?.ok) throw slackError(answer, message);
    return { page, answer };
  }

  /** Messages that someone wrote or an integration posted, with the people and the conversation named. */
  private async told(page: Page, team: string, channel: string, messages: Record<string, unknown>[]): Promise<GroupThread> {
    const written = messages.filter(message => typeof message.ts === 'string' && SHOWN.has(message.subtype as string | undefined));
    const people = [...new Set(written.flatMap(message => [...(typeof message.user === 'string' ? [message.user] : []), ...mentionedUsers(message)]))];
    for (let from = 0; from < people.length; from += NAMES_AT_ONCE) {
      await Promise.all(people.slice(from, from + NAMES_AT_ONCE).map(user => this.userName(page, team, user)));
    }
    const posts = [];
    for (const message of written) {
      const user = typeof message.user === 'string' ? message.user : null;
      const bot = (message.bot_profile as { name?: string } | undefined)?.name ?? (typeof message.username === 'string' ? message.username : null);
      posts.push({ ts: String(message.ts), authorId: user ?? String(message.bot_id ?? ''), authorName: user ? await this.userName(page, team, user) : bot ?? 'Slack',
        text: typeof message.text === 'string' ? message.text : '', blocks: structure({ ...message, ...await this.mentionNames(page, team, message) }) ?? null });
    }
    return { channelId: channel, channelName: (await this.conversation(page, team, channel))?.name ?? null, posts };
  }

  /** A picture or file from a message, opened with the group's own sign-in; Slack's token stays in its page. */
  async picture(url: string): Promise<{ type: string; bytes: Uint8Array<ArrayBuffer> }> {
    const address = new URL(url);
    if (address.protocol !== 'https:' || address.hostname !== 'files.slack.com') throw new Error('That isn\'t a Slack picture.');
    const page = [...this.pages.values()].find(found => !found.contents.isDestroyed());
    if (!page) throw new Error('Open a Slack page first.');
    const response = await page.contents.session.fetch(address.href, { credentials: 'include' });
    const type = response.headers.get('content-type') ?? '';
    // Without the sign-in Slack answers with its sign-in page, not the picture.
    if (!response.ok || !type.startsWith('image/')) throw new Error('Slack didn\'t send the picture.');
    const bytes = new Uint8Array(await response.arrayBuffer());
    if (bytes.length > PICTURE_BYTES) throw new Error('The picture is too large to show here.');
    return { type, bytes };
  }

  /**
   * Posts the user's words as them, once, on their click or when a step they planned is due. A post whose answer is lost may still have
   * landed, as Slack runs a call the browser refuses to answer, so it is never sent again here: the user checks Slack first.
   *
   * @param until when nobody waits for it any more; it does not go out after that, for whoever asked has said that nobody knows about it
   */
  async post(team: string, channel: string, threadTs: string | null, text: string, until?: number, pictures: { name: string; bytes: Uint8Array }[] = []):
    Promise<{ permalink: string; ts: string | null }> {
    const page = await this.pageFor(team);
    if (!page) throw new SlackError('Open a Slack page first.', 'UNREACHABLE');
    if (pictures.length > 0) return this.postPictures(page, team, channel, threadTs, text, pictures);
    const params = { channel, text, ...(threadTs === null ? {} : { thread_ts: threadTs }) };
    const answer = await page.contents.executeJavaScript(pageCall(team, 'chat.postMessage', params, until)).catch(() => null) as Answer | null;
    if (!answer?.ok || typeof answer.ts !== 'string') {
      throw slackError(answer, answer?.error === 'not_signed_in' ? 'Sign in to this workspace in its Slack page first.'
        : 'Slack didn\'t confirm the message. Check Slack before you send it again.');
    }
    const posted = typeof answer.channel === 'string' ? answer.channel : channel;
    if (!this.known.has(team)) await this.signedIn().catch(() => []);
    const workspace = this.known.get(team);
    // The post counts as the user's at once, so its card leaves Home; the stream brings the same message again later, kept once.
    if (workspace) {
      await this.backend.events(team, workspace.userId, [{ change: 'MESSAGE', channel: posted, ts: answer.ts, bot: false, user: workspace.userId, text,
        ...(threadTs === null ? {} : { threadTs }) }]).catch(() => {});
    }
    return { permalink: this.link(team, posted, threadTs, answer.ts), ts: answer.ts };
  }

  /** Slack's own link to a message, or to the conversation or thread it is in. */
  private link(team: string, channel: string, threadTs: string | null, ts = threadTs): string {
    const url = this.known.get(team)?.url, base = url?.startsWith('https://') ? url.replace(/\/?$/, '/') : `https://app.slack.com/client/${team}/`;
    const link = `${base}archives/${channel}${ts === null ? '' : `/p${ts.replace('.', '')}`}`;
    return threadTs === null ? link : `${link}?thread_ts=${threadTs}&cid=${channel}`;
  }

  /**
   * Posts words with pictures: Slack keeps each one first, where nobody sees it, and then shows them with the words as one message. Its answer
   * does not say which message that is, so the page's live stream brings it, as it brings everybody else's.
   */
  private async postPictures(page: Page, team: string, channel: string, threadTs: string | null, text: string, pictures: { name: string; bytes: Uint8Array }[]):
    Promise<{ permalink: string; ts: null }> {
    const ask = (method: string, params: Record<string, string | number>) =>
      page.contents.executeJavaScript(pageCall(team, method, params)).catch(() => null) as Promise<Answer | null>;
    const files: { id: string; title: string }[] = [];
    for (const { name, bytes } of pictures) {
      const place = await ask('files.getUploadURLExternal', { filename: name, length: bytes.length });
      if (place?.error === 'not_signed_in') throw new SlackError('Sign in to this workspace in its Slack page first.', 'UNREACHABLE', place.error);
      const address = place?.ok && typeof place.upload_url === 'string' ? URL.parse(place.upload_url) : null;
      const kept = address?.protocol === 'https:' && address.hostname.endsWith('.slack.com')
        && await page.contents.session.fetch(address.href, { method: 'POST', body: new Uint8Array(bytes) }).then(response => response.ok, () => false);
      if (!kept || typeof place?.file_id !== 'string') throw new SlackError('Slack did not take the picture, so nothing was sent.', 'REFUSED', place?.error);
      files.push({ id: place.file_id, title: name });
    }
    const answer = await ask('files.completeUploadExternal', { files: JSON.stringify(files), channel_id: channel, ...(text.trim() === '' ? {} : { initial_comment: text }),
      ...(threadTs === null ? {} : { thread_ts: threadTs }) });
    if (!answer?.ok) throw slackError(answer, 'Slack didn\'t confirm the message. Check Slack before you send it again.');
    if (!this.known.has(team)) await this.signedIn().catch(() => []);
    return { permalink: this.link(team, channel, threadTs), ts: null };
  }

  /**
   * The pictures of the people the group named, by workspace. People a window shows who were not met since the app started, as
   * on cards read before it, are looked up in their workspace's page first.
   */
  async pictures(shown: { serverId: string; userId: string }[] = []): Promise<{ serverId: string; pictures: Record<string, string> }[]> {
    const pages = new Map<string, Page | null>();
    for (const { serverId: team, userId: user } of shown) {
      if (this.names.has(`${team}/${user}`)) continue;
      if (!pages.has(team)) pages.set(team, await this.pageFor(team));
      const page = pages.get(team);
      if (page) await this.userName(page, team, user);
    }
    return [...this.faces].map(([team, pictures]) => ({ serverId: team, pictures: Object.fromEntries(pictures) }));
  }

  /** The channels the user is in, for the group's settings, by name. */
  async channels(team: string): Promise<{ id: string; name: string; private: boolean }[]> {
    const { answer } = await this.asked(team, 'users.conversations', { types: 'public_channel,private_channel', exclude_archived: true, limit: 1000 },
      'Slack didn\'t list the channels. Try again.');
    return (Array.isArray(answer.channels) ? answer.channels as { id: string; name?: string; is_private?: boolean }[] : [])
      .map(channel => ({ id: channel.id, name: channel.name ?? channel.id, private: channel.is_private === true }))
      .sort((left, right) => left.name.localeCompare(right.name));
  }

  /** Check now: every signed-in workspace, live ones too, as after a wake. */
  async checkAll(): Promise<void> {
    for (const { workspace } of await this.signedIn()) await this.check(workspace.team);
  }

  /**
   * Reads what changed in one workspace since the last look: its unread DMs, channels that mention the user, channels read
   * whole, and replies in the user's threads. One check at a time per workspace.
   */
  check(team: string, known?: ReadingPlan): Promise<void> {
    const running = this.checking.get(team);
    if (running) return running;
    const work = this.read(team, known).finally(() => this.checking.delete(team));
    this.checking.set(team, work);
    return work;
  }

  private async read(team: string, known?: ReadingPlan): Promise<void> {
    if ((this.pausedUntil.get(team) ?? 0) > this.now()) return;
    const page = await this.pageFor(team);
    if (!page) return;
    const plan = known ?? await this.backend.plan();
    const counts = await this.call(page, team, 'client.counts', { thread_counts_by_channel: true });
    if (!counts) return;
    this.checkedAt.set(team, this.now());
    await this.backend.checked(team);
    const whole = new Set(plan.channels.filter(entry => entry.team === team).map(entry => entry.channel));
    const listed = (key: string) => (Array.isArray(counts[key]) ? counts[key] : []) as { id: string; has_unreads?: boolean; mention_count?: number; latest?: string }[];
    const due = [
      ...listed('ims'), ...listed('mpims'),
      ...listed('channels').filter(channel => (channel.mention_count ?? 0) > 0 || whole.has(channel.id)),
    ].filter(channel => channel.latest !== undefined && channel.latest > this.cursor(team, channel.id));
    for (const channel of due) {
      const answer = await this.call(page, team, 'conversations.history', { channel: channel.id, oldest: this.cursor(team, channel.id), limit: HISTORY_PAGE });
      const messages = Array.isArray(answer?.messages) ? answer.messages as Record<string, unknown>[] : [];
      // Slack lists the newest first, without the channel; the backend takes them oldest first.
      await this.send(team, messages.reverse().map(message => ({ ...message, type: 'message', channel: channel.id }) as SlackEvent), page.contents);
    }
    const unreadThreads = (counts.threads as { unread_count_by_channel?: Record<string, number> } | undefined)?.unread_count_by_channel ?? {};
    for (const thread of plan.threads.filter(entry => entry.team === team && (unreadThreads[entry.channel] ?? 0) > 0)) {
      const key = `${thread.channel}/${thread.ts}`;
      const answer = await this.call(page, team, 'conversations.replies', { channel: thread.channel, ts: thread.ts, oldest: this.cursor(team, key) });
      const replies = (Array.isArray(answer?.messages) ? answer.messages as Record<string, unknown>[] : []).filter(reply => reply.ts !== thread.ts);
      if (replies.length > 0) this.advance(team, key, String(replies.at(-1)?.ts));
      await this.send(team, replies.map(reply => ({ ...reply, type: 'message', channel: thread.channel }) as SlackEvent), page.contents);
    }
  }

  /** Names each event's author and conversation, then hands the events to the backend and moves the cursors past them. */
  private async send(team: string, events: SlackEvent[], contents: WebContents): Promise<void> {
    if (events.length === 0) return;
    const page = [...this.pages.values()].find(other => other.contents === contents) ?? await this.pageFor(team);
    const named = [];
    for (const event of events) {
      const author = typeof event.user === 'string' ? event.user : typeof (event.message as Record<string, unknown> | undefined)?.user === 'string'
        ? (event.message as Record<string, string>).user : null;
      const conversation = page ? await this.conversation(page, team, event.channel) : null;
      const shown = event.subtype === 'message_changed' ? event.message as Record<string, unknown> : event;
      if (page && shown) Object.assign(shown, await this.mentionNames(page, team, shown));
      const starter = page ? await this.threadStarter(page, team, event) : undefined;
      named.push({ ...event, ...(starter === undefined ? {} : { parent_user_id: starter }), ...(author && page ? { user_name: await this.userName(page, team, author) } : {}),
        ...(conversation ? { channel_name: conversation.name, channel_type: conversation.type } : {}) });
    }
    if (!this.known.has(team)) await this.signedIn();
    const userId = this.known.get(team)?.userId;
    // Without who the user is there, nothing can be told apart; the cursors stay, so the next check reads these again.
    if (userId === undefined) return;
    const posts = named.flatMap(event => groupEvent(event as SlackEvent) ?? []);
    if (posts.length > 0) await this.backend.events(team, userId, posts);
    // A thread's reply moves only its thread: a catch-up reads a channel's own messages from its cursor.
    for (const event of events) {
      if (typeof event.ts === 'string' && !event.subtype && (event.thread_ts === undefined || event.thread_ts === event.ts)) this.advance(team, event.channel, event.ts);
    }
  }

  private async call(page: Page, team: string, method: string, params: Record<string, string | number | boolean>): Promise<Answer | null> {
    const answer = await this.ask(page, team, method, params);
    return answer?.ok ? answer : null;
  }

  /** What Slack says, also when that is no; null when nothing came. */
  private async ask(page: Page, team: string, method: string, params: Record<string, string | number | boolean>): Promise<Answer | null> {
    if (!READS.has(method)) throw new Error(`Shifting doesn't call ${method}.`);
    // A page between two of its own loads has no answer to give; the next check asks again.
    const answer = await page.contents.executeJavaScript(pageCall(team, method, params)).catch(() => null) as Answer | null;
    if (answer?.error === 'ratelimited') this.pausedUntil.set(team, this.now() + BACK_OFF_MS);
    return answer;
  }

  private async mentionNames(page: Page, team: string, message: Record<string, unknown>): Promise<{ mention_names?: Record<string, string> }> {
    const users = mentionedUsers(message);
    if (users.length === 0) return {};
    const names: Record<string, string> = {};
    for (const user of users) names[user] = await this.userName(page, team, user);
    return { mention_names: names };
  }

  /** Who started a reply's thread: Slack says so in a thread's history, but not in its live stream, so it's asked once per thread. */
  private async threadStarter(page: Page, team: string, event: SlackEvent): Promise<string | undefined> {
    if (typeof event.parent_user_id === 'string') return event.parent_user_id;
    if (typeof event.thread_ts !== 'string' || event.thread_ts === event.ts || event.subtype !== undefined && event.subtype !== 'thread_broadcast') return undefined;
    const key = `${team}/${event.channel}/${event.thread_ts}`;
    if (!this.starters.has(key)) {
      const answer = await this.call(page, team, 'conversations.replies', { channel: event.channel, ts: event.thread_ts, limit: 1 });
      const user = (Array.isArray(answer?.messages) ? answer.messages[0] as { user?: unknown } | undefined : undefined)?.user;
      if (typeof user !== 'string') return undefined;
      this.starters.set(key, user);
    }
    return this.starters.get(key);
  }

  private async userName(page: Page, team: string, user: string): Promise<string> {
    const key = `${team}/${user}`;
    const known = this.names.get(key);
    if (known !== undefined) return known;
    const answer = await this.call(page, team, 'users.info', { user });
    const profile = (answer?.user as { real_name?: string; name?: string; profile?: { display_name?: string; image_72?: string } } | undefined);
    const name = profile?.profile?.display_name || profile?.real_name || profile?.name || user;
    this.names.set(key, name);
    const picture = profile?.profile?.image_72;
    // Slack's pictures are on its public picture host, so they show without the session.
    if (picture?.startsWith('https://')) this.faces.set(team, (this.faces.get(team) ?? new Map<string, string>()).set(user, picture));
    return name;
  }

  private async conversation(page: Page, team: string, channel: string): Promise<{ name: string; type: 'im' | 'mpim' | 'channel' } | null> {
    const key = `${team}/${channel}`;
    const known = this.conversations.get(key);
    if (known) return known;
    const answer = await this.call(page, team, 'conversations.info', { channel });
    const info = answer?.channel as { name?: string; is_im?: boolean; is_mpim?: boolean } | undefined;
    if (!info) return null;
    const found = { name: info.is_im ? 'DM' : info.is_mpim ? 'Multi-person DM' : `#${info.name ?? channel}`, type: info.is_im ? 'im' as const : info.is_mpim ? 'mpim' as const : 'channel' as const };
    this.conversations.set(key, found);
    return found;
  }

  /** A page of the group that is signed in to the workspace: its page if live, else any page whose Slack holds its sign-in. */
  private async pageFor(team: string): Promise<Page | null> {
    const pages = [...this.pages.values()].filter(page => !page.contents.isDestroyed());
    const own = pages.find(page => pageTeam(page.contents.getURL()) === team);
    if (own) return own;
    for (const { page, workspace } of await this.signedIn()) if (workspace.team === team) return page;
    return null;
  }

  private async signedIn(): Promise<{ page: Page; workspace: Workspace }[]> {
    const found = new Map<string, { page: Page; workspace: Workspace }>();
    for (const page of this.pages.values()) {
      if (page.contents.isDestroyed() || !page.contents.getURL().startsWith('https://app.slack.com/')) continue;
      const workspaces = await page.contents.executeJavaScript(SIGNED_IN).catch(() => []) as Workspace[];
      for (const workspace of workspaces) {
        this.known.set(workspace.team, workspace);
        if (!found.has(workspace.team)) found.set(workspace.team, { page, workspace });
      }
    }
    return [...found.values()];
  }

  /** Tells the backend the signed-in workspaces when they or their live pages change: who the user is and which handles mean them. */
  private async report(signedIn: { page: Page; workspace: Workspace }[], live: Set<string>): Promise<void> {
    const key = JSON.stringify(signedIn.map(({ workspace }) => [workspace.team, workspace.name, live.has(workspace.team)]));
    if (key === this.reported) return;
    const workspaces = [];
    for (const { page, workspace } of signedIn) {
      const groups = await this.call(page, workspace.team, 'usergroups.list', { include_users: true });
      const mine = (Array.isArray(groups?.usergroups) ? groups.usergroups as { id: string; handle: string; users?: string[] }[] : [])
        .filter(group => group.users?.includes(workspace.userId)).map(group => ({ id: group.id, handle: group.handle }));
      workspaces.push({ ...workspace, live: live.has(workspace.team), mentions: mine });
    }
    await this.backend.workspaces(workspaces);
    this.reported = key;
  }

  private cursor(team: string, key: string): string {
    return this.readCursors()[team]?.[key] ?? String(Math.floor(this.now() / 1000) - FIRST_LOOK_S);
  }

  private advance(team: string, key: string, ts: string): void {
    const cursors = this.readCursors();
    if ((cursors[team]?.[key] ?? '') >= ts) return;
    cursors[team] = { ...cursors[team], [key]: ts };
    try { writePrivateJson(this.cursorsFile(), cursors); }
    catch (error) { console.warn('Unable to keep how far Slack was read', error); }
  }

  private readCursors(): Record<string, Record<string, string>> {
    if (this.cursors) return this.cursors;
    try { this.cursors = JSON.parse(fs.readFileSync(this.cursorsFile(), 'utf8')) as Record<string, Record<string, string>>; }
    catch { this.cursors = {}; }
    return this.cursors;
  }
}
