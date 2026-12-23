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
import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { companionID } from './contracts';

export const FRAME_BYTES = 512 * 1024;
export type HelperOperation = 'checkConnection' | 'identity' | 'createInvitation' | 'synchronize' | 'publishStatus' | 'publishReceipts' | 'publishReadResult'
  | 'publishSources' | 'cloudCheck' | 'linkInbox' | 'linkReceipts' | 'linkReadResult' | 'linkStatus' | 'activityUpdates'
  | 'configureServer' | 'checkServerCode' | 'serverStatus' | 'serverRetry' | 'serverCompare' | 'serverConfirm' | 'serverDecide' | 'serverManage' | 'serverInviteCodes'
  | 'serverConnectGitHub' | 'serverSignIn' | 'serverStartOver' | 'serverDeleteAccount' | 'accountPhones' | 'linkCalls' | 'linkAnswer' | 'callBackend' | 'backendAnswers' | 'serverChat' | 'chatInbox' | 'chatSend';
// The same-Wi-Fi link and the Remote server never call iCloud, so an iCloud cooldown doesn't hold them.
const LINK_OPERATIONS: readonly HelperOperation[] = ['linkInbox', 'linkReceipts', 'linkReadResult', 'linkStatus', 'activityUpdates', 'configureServer', 'checkServerCode',
  'serverStatus', 'serverRetry', 'serverCompare', 'serverConfirm', 'serverDecide', 'serverManage', 'serverInviteCodes', 'serverConnectGitHub', 'serverSignIn', 'serverStartOver', 'serverDeleteAccount',
  'accountPhones', 'linkCalls', 'linkAnswer', 'callBackend', 'backendAnswers', 'serverChat', 'chatInbox', 'chatSend'];
export type HelperReply = { id: string; status: 'ok' | 'error' | 'unavailable' | 'invalidRequest' | 'requestTooLarge';
  message?: string; code?: string; identity?: unknown; invitation?: unknown; check?: unknown; claim?: unknown; contentBytes?: number;
  requests?: unknown; publishedReceipts?: unknown; publishedSources?: unknown; readRequests?: unknown; retryAfterSeconds?: number; moreChanges?: boolean;
  linkedPhones?: unknown; reachedPhones?: unknown; localNetworkDenied?: boolean; changed?: boolean;
  /** Phones connected to this Mac's Remote server now. */
  serverPhones?: unknown;
  /** Paired phones someone took off this Mac's server account, and when. */
  removedPhones?: unknown;
  /** Reads phones watch now, each answered again when it changes. */
  watchedReads?: unknown;
  /** Live Activities phones follow this Mac's tasks with now, through its Remote server. */
  activityFollows?: unknown;
  /** Phones whose app is open, by their session marks in this Mac's inbox. */
  sessions?: number;
  /** The Remote server this Mac uses, as `@shifting/remote` reads it. */
  server?: unknown;
  /** What a Remote server's setup line or invite code is for, before joining with it. */
  serverInvitation?: unknown;
  /** The hash of this Mac's key, for a Remote server's sign-in page. */
  signInKey?: unknown;
  /** Who a Remote server took this Mac's person to be on GitHub. */
  gitHub?: unknown;
  /** A task host's phones, once its account's list is checked. */
  accountPhones?: unknown;
  /** Pieces of backend calls from a task host's fellow computers, checked. */
  calls?: unknown;
  /** Pieces of the answers to this computer's backend calls, checked. */
  answers?: unknown;
  /** The account's other computers on the server now. */
  computersOnline?: unknown;
  /** Where chat stands, and what of it arrived, as `@shifting/remote` reads it. */
  chat?: unknown };

export class HelperFailure extends Error {
  constructor(message: string, readonly code?: string, readonly retryAfterSeconds?: number) { super(message); }
}

export class HelperCooldown {
  private started = 0;
  private seconds = 0;

  constructor(private readonly now: () => number = () => performance.now()) {}

  defer(seconds: number | undefined): void {
    if (seconds === undefined) return;
    if (!Number.isFinite(seconds) || seconds < 0) throw new Error('Invalid companion retry delay.');
    this.seconds = Math.max(this.remainingSeconds() ?? 0, seconds, 1);
    this.started = this.now();
  }

  remainingSeconds(): number | undefined {
    const remaining = this.seconds - (this.now() - this.started) / 1000;
    return remaining > 0 ? Math.ceil(remaining) : undefined;
  }
}

/** Bounds bytes before decoding; readline would retain an unlimited unfinished line. */
export class HelperFrames {
  private held = Buffer.alloc(0);

  receive(chunk: Buffer, line: (value: unknown) => void): void {
    let offset = 0;
    while (offset < chunk.length) {
      const newline = chunk.indexOf(10, offset);
      const end = newline < 0 ? chunk.length : newline;
      if (this.held.length + end - offset > FRAME_BYTES) throw new Error('The companion helper sent too much data.');
      this.held = Buffer.concat([this.held, chunk.subarray(offset, end)]);
      if (newline < 0) return;
      const text = this.held.toString('utf8');
      this.held = Buffer.alloc(0);
      line(JSON.parse(text));
      offset = newline + 1;
    }
  }
}

function reply(value: unknown): HelperReply {
  if (value === null || typeof value !== 'object') throw new Error('Invalid companion helper response.');
  const result = value as Record<string, unknown>;
  if (typeof result.id !== 'string' || typeof result.status !== 'string'
    || !['ok', 'error', 'unavailable', 'invalidRequest', 'requestTooLarge'].includes(result.status)
    || result.message !== undefined && (typeof result.message !== 'string' || result.message.length > 1024)
    || result.code !== undefined && (typeof result.code !== 'string' || result.code.length > 64)
    || result.moreChanges !== undefined && typeof result.moreChanges !== 'boolean'
    || result.localNetworkDenied !== undefined && typeof result.localNetworkDenied !== 'boolean'
    || result.changed !== undefined && typeof result.changed !== 'boolean'
    || result.sessions !== undefined && (!Number.isSafeInteger(result.sessions) || (result.sessions as number) < 0)
    || result.retryAfterSeconds !== undefined && (typeof result.retryAfterSeconds !== 'number' || !Number.isFinite(result.retryAfterSeconds)
      || result.retryAfterSeconds < 0)) throw new Error('Invalid companion helper response.');
  return { ...result, id: companionID(result.id).toLowerCase() } as HelperReply;
}

export class HelperClient {
  onCloudChange: (() => void) | null = null;
  onLinkChange: (() => void) | null = null;
  /** Pieces of backend calls wait, on a task host, or pieces of their answers, on the computer that called. */
  onCallsChange: (() => void) | null = null;
  /** Chat frames wait, or chat connected or dropped. */
  onChatChange: (() => void) | null = null;
  private child: ChildProcessWithoutNullStreams | null = null;
  private cooldown: HelperCooldown;
  private pending = new Map<string, { resolve: (value: HelperReply) => void; reject: (failure: Error) => void; timer: ReturnType<typeof setTimeout> }>();

  /** `environment` is what the helper gets beside its own few variables, such as where a task host keeps its keys. */
  constructor(private readonly executable: string | null, private readonly launch = spawn, private readonly timeout = 60_000,
    now: () => number = () => performance.now(), private readonly environment: Readonly<Record<string, string>> = {}) { this.cooldown = new HelperCooldown(now); }

  get available(): boolean { return this.executable !== null; }

  request(operation: HelperOperation, payload?: object): Promise<HelperReply> {
    if (this.executable === null) return Promise.reject(new HelperFailure('This build does not include the iPhone connection helper.', 'unavailable'));
    const retryAfterSeconds = LINK_OPERATIONS.includes(operation) ? undefined : this.cooldown.remainingSeconds();
    if (retryAfterSeconds !== undefined) return Promise.reject(new HelperFailure('iCloud is temporarily unavailable. Try again later.', 'cloudUnavailable', retryAfterSeconds));
    const id = randomUUID();
    const encoded = Buffer.from(JSON.stringify({ id, operation, ...(payload === undefined ? {} : { payload }) }) + '\n');
    if (encoded.length > FRAME_BYTES || !['synchronize', 'publishStatus', 'publishReceipts', 'publishReadResult', 'publishSources', 'cloudCheck', ...LINK_OPERATIONS].includes(operation) && encoded.length > 64 * 1024) {
      return Promise.reject(new Error('The companion request is too large.'));
    }
    // Room for one sync's four read results beside a request from the Mac app, and on a task host the pieces of its backend's answers.
    if (this.pending.size >= 16) return Promise.reject(new Error('The companion helper is busy.'));
    try { this.start(); }
    catch { return Promise.reject(new HelperFailure('The companion helper could not start.')); }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => this.stop(new Error('The companion helper did not respond. Try again.')), this.timeout);
      timer.unref();
      this.pending.set(id, { resolve, reject, timer });
      const child = this.child;
      child?.stdin.write(encoded, error => { if (error && this.child === child) this.stop(new Error('The companion helper disconnected.')); });
    });
  }

  stop(reason = new Error('The companion helper stopped.')): void {
    const child = this.child;
    this.child = null;
    for (const request of this.pending.values()) { clearTimeout(request.timer); request.reject(reason); }
    this.pending.clear();
    if (child !== null) { child.stdin.end(); child.kill(); }
  }

  private start(): void {
    if (this.child !== null || this.executable === null) return;
    // Only the native transport gets iCloud access. No desktop secret, provider token, or user shell environment crosses this boundary.
    const child = this.launch(this.executable, [], { stdio: 'pipe', env: { ...this.environment, PATH: '/usr/bin:/bin', HOME: process.env.HOME, TMPDIR: process.env.TMPDIR } });
    this.child = child;
    const frames = new HelperFrames();
    const failed = () => { if (this.child === child) this.stop(new Error('The companion helper disconnected. Try again.')); };
    child.once('error', failed);
    child.once('exit', failed);
    child.stdin.on('error', failed);
    child.stderr.resume();
    child.stdout.on('data', (chunk: Buffer) => {
      if (this.child !== child) return;
      try {
        frames.receive(chunk, value => {
          if (value !== null && typeof value === 'object' && 'event' in value) {
            const hint = value as Record<string, unknown>;
            if (Object.keys(hint).length !== 2 || hint.version !== 1 || !['cloudChanged', 'linkChanged', 'callsChanged', 'chatChanged'].includes(String(hint.event))) {
              throw new Error('Invalid companion change hint.');
            }
            if (hint.event === 'linkChanged') this.onLinkChange?.();
            else if (hint.event === 'callsChanged') this.onCallsChange?.();
            else if (hint.event === 'chatChanged') this.onChatChange?.();
            else this.onCloudChange?.();
            return;
          }
          const received = reply(value);
          const request = this.pending.get(received.id);
          if (request === undefined) throw new Error('Unexpected companion response.');
          this.cooldown.defer(received.retryAfterSeconds);
          this.pending.delete(received.id);
          clearTimeout(request.timer);
          if (received.status === 'ok') request.resolve(received);
          else request.reject(new HelperFailure(received.message ?? 'The iPhone connection is unavailable. Try again.', received.code ?? received.status, received.retryAfterSeconds));
        });
      }
      catch { this.stop(new Error('The companion helper sent an invalid response.')); }
    });
  }
}
