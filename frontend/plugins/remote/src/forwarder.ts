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
import { randomBytes, randomUUID } from 'node:crypto';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';

// A window onto a Cloud host has no backend of its own: its main side calls this address as it would call one, and each request
// goes to the host's backend as a backend call through the Remote server, by this Mac's helper, with its answer coming back as it
// arrives. Only the window's main side gets the token, as only Electron gets the backend's.

export type ForwarderHelper = (operation: 'callBackend' | 'backendAnswers', payload?: object) =>
  Promise<{ answers?: unknown; moreChanges?: boolean; computersOnline?: unknown }>;

type Answer = { callID: string; from: string; part: number; response?: { status: number; headers: Record<string, string> }; body?: string; end: boolean; failed?: boolean };
type Open = { response: ServerResponse; next: number; sent: number; timer: ReturnType<typeof setTimeout> };

/** A piece's body, as the helper's own limit. */
const PIECE_BYTES = 160 * 1024;
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];
/** The headers the backend reads besides its session, which the host adds itself. */
const CALL_HEADERS = ['accept', 'content-type', 'idempotency-key', 'if-none-match', 'x-attachment-name'];
/** A call whose first answer hasn't come by now gets 504: the host took it and never answered. */
const FIRST_ANSWER_MS = 60_000;
/** While calls are open, how often the forwarder looks whether its host is still on the server. */
const LOOK_MS = 10_000;
/** Pieces on their way to the helper at once, which leaves this Mac's phone companion room on the same helper. */
const MOST_SENDING = 8;

function answers(value: unknown): Answer[] {
  if (!Array.isArray(value)) return [];
  return value.filter((item): item is Answer => {
    const answer = item as Record<string, unknown>;
    return typeof answer.callID === 'string' && typeof answer.from === 'string' && Number.isSafeInteger(answer.part) && typeof answer.end === 'boolean'
      && (answer.body === undefined || typeof answer.body === 'string')
      && (answer.response === undefined || typeof (answer.response as Record<string, unknown>).status === 'number');
  });
}

/** The host adds its own session, so only what tells nothing may come without one: whether the host is up. */
function open(request: IncomingMessage): boolean {
  return (request.method === 'GET' || request.method === 'HEAD') && request.url === '/hello'
    && request.headers['transfer-encoding'] === undefined && (request.headers['content-length'] ?? '0') === '0';
}

export class Forwarder {
  /** What the window's main side sends as its session. */
  private server: Server | null = null;
  private readonly calls = new Map<string, Open>();
  private online: boolean;
  private target: string;
  private draining: Promise<void> | null = null;
  private hinted = false;
  private look: ReturnType<typeof setInterval> | undefined;
  private sending = 0;
  private readonly waiting: Array<() => void> = [];

  /**
   * `host` is the task host's device the calls go to, as the account names it; a client's forwarder follows its account's, and has
   * none until it's in. `token` is the session main calls it with: its own for a window the Mac app opens, a client's main's own.
   */
  constructor(private readonly helper: ForwarderHelper, host: string, readonly token = randomBytes(32).toString('hex')) {
    this.target = host;
    this.online = host !== '';
  }

  get host(): string {
    return this.target;
  }

  /** Another host, or none: calls go to it at once, and its presence is read again, since the last one's says nothing of it. */
  set host(id: string) {
    if (id === this.target) return;
    // An upload may still be arriving. Neither its remaining bytes nor its cancellation belong to the next host.
    for (const call of [...this.calls.keys()]) this.fail(call, 503, 'Your server changed.');
    this.target = id;
    this.online = id !== '';
    this.hint();
  }

  /** Answers at a port of its own on 127.0.0.1, which the window takes as its backend's address. */
  async listen(): Promise<string> {
    const server = createServer((request, response) => void this.call(request, response));
    await new Promise<void>((resolve, reject) => {
      server.once('error', reject);
      server.listen(0, '127.0.0.1', () => resolve());
    });
    this.server = server;
    this.hint();
    return `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  }

  close(): void {
    this.server?.close();
    this.server = null;
    clearInterval(this.look);
    for (const id of [...this.calls.keys()]) this.fail(id, 503, 'The window onto your server closed.');
  }

  /** The helper says answers wait: they go to their windows' requests at once. */
  hint(): void {
    this.hinted = true;
    if (this.draining !== null) return;
    this.draining = this.drain().finally(() => {
      this.draining = null;
      if (this.hinted) this.hint();
    });
  }

  private async drain(): Promise<void> {
    while (this.hinted) {
      this.hinted = false;
      for (let more = true; more;) {
        const reply = await this.helper('backendAnswers').catch(() => null);
        if (reply === null) return;
        more = reply.moreChanges === true;
        for (const answer of answers(reply.answers)) this.answer(answer);
        if (Array.isArray(reply.computersOnline)) this.seen(reply.computersOnline.map(id => String(id).toLowerCase()).includes(this.host.toLowerCase()));
      }
    }
  }

  /** A host that left the server answers nothing: what waits on it ends now, and the next request hears so at once. */
  private seen(online: boolean): void {
    this.online = online;
    if (!online) for (const id of [...this.calls.keys()]) this.fail(id, 503, 'Your server is offline.');
  }

  private async call(request: IncomingMessage, response: ServerResponse): Promise<void> {
    // Only loopback names, never a browser page.
    if (!/^(127\.0\.0\.1|localhost):\d+$/.test(request.headers.host ?? '') || request.headers.origin !== undefined
      || request.headers['x-shifting-session'] !== this.token && !open(request)) {
      response.writeHead(403).end();
      return;
    }
    const path = request.url ?? '';
    if (!METHODS.includes(request.method ?? '') && request.method !== 'HEAD' || !/^\/(?!\/)[\x21-\x5b\x5d-\x7e]{0,8191}$/.test(path)) {
      response.writeHead(400).end();
      return;
    }
    // Away when last heard: heard again first, since a host that came back says nothing until asked.
    const host = this.host;
    if (!this.online) {
      this.hint();
      await this.draining;
    }
    if (!this.online || this.host !== host) {
      response.writeHead(503, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Your server is offline.');
      return;
    }
    const id = randomUUID();
    const headers = Object.fromEntries(CALL_HEADERS.flatMap(name => {
      const value = request.headers[name];
      return typeof value === 'string' ? [[name, value]] : [];
    }));
    const call: Open = { response, next: 0, sent: 0, timer: setTimeout(() => this.fail(id, 504, 'Your server didn’t answer.'), FIRST_ANSWER_MS) };
    this.calls.set(id, call);
    if (this.look === undefined) {
      this.look = setInterval(() => this.calls.size > 0 ? this.hint() : undefined, LOOK_MS);
      this.look.unref();
    }
    // A request that stops waiting, as a closed task's stream, tells the host to stop too.
    response.on('close', () => {
      if (!this.calls.delete(id)) return;
      clearTimeout(call.timer);
      void this.cancel(id, call);
    });
    let held = Buffer.alloc(0);
    // HEAD is a GET whose body the window never reads.
    const method = request.method === 'HEAD' ? 'GET' : request.method;
    const send = async (end: boolean) => {
      const body = held.subarray(0, PIECE_BYTES);
      held = held.subarray(body.length);
      await this.send({ callID: id, to: host, part: call.sent, ...(call.sent === 0 ? { request: { method, path, headers } } : {}),
        ...(body.length > 0 ? { body: body.toString('base64') } : {}), end });
      call.sent += 1;
    };
    try {
      for await (const chunk of request) {
        if (!this.calls.has(id)) return;
        held = Buffer.concat([held, chunk as Buffer]);
        while (held.length > PIECE_BYTES && this.calls.has(id)) await send(false);
      }
      if (this.calls.has(id)) await send(true);
    }
    catch {
      this.fail(id, 503, 'Your server can’t be reached now.');
    }
  }

  private answer(answer: Answer): void {
    if (answer.from.toLowerCase() !== this.host.toLowerCase()) return;
    const id = answer.callID.toLowerCase();
    const call = this.calls.get(id);
    if (call === undefined) return;
    if (answer.part !== call.next) {
      this.fail(id, 502, 'Part of the answer went missing on the way.');
      return;
    }
    call.next += 1;
    if (answer.response !== undefined) {
      clearTimeout(call.timer);
      call.response.writeHead(answer.response.status, answer.response.headers);
    }
    if (answer.body !== undefined) call.response.write(Buffer.from(answer.body, 'base64'));
    if (!answer.end) return;
    this.calls.delete(id);
    if (answer.failed === true) call.response.destroy();
    else call.response.end();
  }

  /** Says why when nothing of the answer went yet; otherwise breaks it off, so the window doesn't take a part for the whole. */
  private fail(id: string, status: number, message: string): void {
    const call = this.calls.get(id);
    if (call === undefined) return;
    this.calls.delete(id);
    clearTimeout(call.timer);
    if (call.response.headersSent) call.response.destroy();
    else call.response.writeHead(status, { 'Content-Type': 'text/plain; charset=utf-8' }).end(message);
    void this.cancel(id, call);
  }

  /** The host hears to stop, once it has heard of the call at all. */
  private async cancel(id: string, call: Open): Promise<void> {
    if (call.sent === 0) return;
    await this.send({ callID: id, to: this.host, part: call.sent, end: true, cancel: true }).catch(() => undefined);
  }

  /** One piece to the helper, which answers once the call has room for it. */
  private async send(piece: object): Promise<void> {
    while (this.sending >= MOST_SENDING) await new Promise<void>(resolve => this.waiting.push(resolve));
    this.sending += 1;
    try {
      await this.helper('callBackend', piece);
    }
    finally {
      this.sending -= 1;
      this.waiting.shift()?.();
    }
  }
}
