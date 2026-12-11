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
import type { HelperReply } from '../../../src/companion/HelperClient';

// A task host's answers to its account's computers: each call a computer sends through the server goes to this host's backend
// as that computer's screens call their own, and its answer goes back in pieces as it comes, an event stream's as each event does.
// The helper has checked who sent each piece and what it names.

type Helper = { request(operation: 'linkCalls' | 'linkAnswer', payload?: object): Promise<HelperReply> };
type Request = { method: string; path: string; headers: Record<string, string> };
type Piece = { callID: string; from: string; part: number; request: Request | undefined; body: Buffer | undefined; end: boolean; cancel: boolean };
type Call = { from: string; request: Request; next: number; chunks: Buffer[]; bytes: number; abort: AbortController };

/** A piece's body, as the helper's own limit. */
export const PIECE_BYTES = 160 * 1024;
/** One call's body, past what the backend takes itself: eight images and their message. */
const MOST_CALL_BYTES = 96 * 1024 * 1024;
/** One answer that isn't an event stream, which goes on as long as it runs. */
const MOST_ANSWER_BYTES = 256 * 1024 * 1024;
const MOST_CALLS = 32;
/** Answer pieces on their way to the helper at once, which leaves the phone part room for its own requests. */
const MOST_SENDING = 4;
/** The headers a caller reads. */
const ANSWER_HEADERS = ['content-type', 'etag'];

function pieces(value: unknown): Piece[] {
  if (!Array.isArray(value)) return [];
  const taken: Piece[] = [];
  for (const item of value.slice(0, 64)) {
    const piece = item as Record<string, unknown>;
    const request = piece.request as Record<string, unknown> | undefined;
    if (typeof piece.callID !== 'string' || typeof piece.from !== 'string' || !Number.isSafeInteger(piece.part) || typeof piece.end !== 'boolean'
      || typeof piece.cancel !== 'boolean' || piece.body !== undefined && typeof piece.body !== 'string'
      || request !== undefined && (typeof request.method !== 'string' || typeof request.path !== 'string' || typeof request.headers !== 'object'
        || request.headers === null)) continue;
    taken.push({ callID: piece.callID, from: piece.from, part: piece.part as number, end: piece.end, cancel: piece.cancel,
      request: request as Request | undefined, body: typeof piece.body === 'string' ? Buffer.from(piece.body, 'base64') : undefined });
  }
  return taken;
}

export class BackendCalls {
  private readonly open = new Map<string, Call>();
  /** Calls answered lately: the server sends a piece again after a dropped connection, and a call never runs twice. */
  private readonly done = new Set<string>();
  private draining: Promise<void> | null = null;
  private hinted = false;
  private sending = 0;
  private readonly waiting: Array<() => void> = [];

  /** `backend` is this host's backend, as `http://127.0.0.1:9527`, which takes this host's own session token. */
  constructor(private readonly helper: Helper, private readonly backend: string, private readonly session: () => string) {}

  /** The helper says calls came: taken at once, beside the phone part's own turn. */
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
        const reply = await this.helper.request('linkCalls').catch(() => null);
        if (reply === null) return;
        more = reply.moreChanges === true;
        for (const piece of pieces(reply.calls)) this.take(piece);
      }
    }
  }

  private take(piece: Piece): void {
    // Before its body is in or while the backend answers: either way the call ends here.
    if (piece.cancel) {
      if (this.open.has(piece.callID)) this.close(piece.callID);
      return;
    }
    if (piece.part === 0) {
      if (this.open.has(piece.callID) || this.done.has(piece.callID) || piece.request === undefined) return;
      if (this.open.size >= MOST_CALLS) {
        void this.refuse(piece.callID, piece.from, 503, 'This host is answering too many calls. Try again.');
        return;
      }
      this.open.set(piece.callID, { from: piece.from, request: piece.request, next: 0, chunks: [], bytes: 0, abort: new AbortController() });
    }
    const call = this.open.get(piece.callID);
    if (call === undefined || piece.part < call.next) return;
    if (piece.part > call.next) {
      this.close(piece.callID);
      void this.refuse(piece.callID, call.from, 502, 'Part of the call went missing on the way. Try again.');
      return;
    }
    call.next += 1;
    if (piece.body !== undefined) {
      call.bytes += piece.body.length;
      call.chunks.push(piece.body);
    }
    if (call.bytes > MOST_CALL_BYTES) {
      this.close(piece.callID);
      void this.refuse(piece.callID, call.from, 413, 'The call is too large.');
    }
    else if (piece.end) void this.run(piece.callID, call);
  }

  private async run(id: string, call: Call): Promise<void> {
    const answer = new Answer(id, call.from, piece => this.send(piece));
    try {
      const { method, path, headers } = call.request;
      const response = await fetch(`${this.backend}${path}`, {
        method,
        // Who called, as the helper checked it against the account: the backend keeps a Mac's status by it. A caller's own
        // X-Shifting headers, in any case, never reach the backend beside these.
        headers: { ...Object.fromEntries(Object.entries(headers).filter(([name]) => !name.toLowerCase().startsWith('x-shifting-'))),
          'X-Shifting-Session': this.session(), 'X-Shifting-Computer': call.from },
        body: call.chunks.length === 0 || method === 'GET' ? undefined : Buffer.concat(call.chunks),
        signal: call.abort.signal,
      });
      answer.respond(response.status, Object.fromEntries(ANSWER_HEADERS.flatMap(name => {
        const value = response.headers.get(name);
        return value === null ? [] : [[name, value]];
      })));
      // An event stream goes as each event comes; anything else in whole pieces.
      const streaming = (response.headers.get('content-type') ?? '').startsWith('text/event-stream');
      const reader = response.body?.getReader();
      let total = 0;
      for (;;) {
        const read = await reader?.read();
        if (read === undefined || read.done) break;
        total += read.value.length;
        if (!streaming && total > MOST_ANSWER_BYTES) throw new Error('The answer is too large.');
        await answer.add(Buffer.from(read.value), streaming);
      }
      await answer.end(false);
    }
    catch (failure) {
      // A caller that stopped waiting hears nothing more; one that waits hears why, or that the answer broke off.
      if (!call.abort.signal.aborted) {
        if (answer.started) await answer.end(true).catch(() => undefined);
        else await this.refuse(id, call.from, 502, `This host couldn't reach its backend: ${failure instanceof Error ? failure.message : String(failure)}`);
      }
    }
    finally {
      this.close(id);
    }
  }

  private close(id: string): void {
    const call = this.open.get(id);
    this.open.delete(id);
    call?.abort.abort();
    this.done.add(id);
    // ponytail: the newest thousand answered calls; a piece the server sends again comes within a minute, well inside them.
    if (this.done.size > 1000) this.done.delete(this.done.values().next().value as string);
  }

  private async refuse(id: string, to: string, status: number, message: string): Promise<void> {
    this.done.add(id);
    await this.send({ callID: id, to, part: 0, response: { status, headers: { 'content-type': 'text/plain; charset=utf-8' } },
      body: Buffer.from(message.slice(0, 1024)).toString('base64'), end: true }).catch(() => undefined);
  }

  /** One piece to the helper, which answers once the call has room for it; a failed send stops the call. */
  private async send(piece: object): Promise<void> {
    while (this.sending >= MOST_SENDING) await new Promise<void>(resolve => this.waiting.push(resolve));
    this.sending += 1;
    try {
      await this.helper.request('linkAnswer', piece);
    }
    finally {
      this.sending -= 1;
      this.waiting.shift()?.();
    }
  }
}

/** An answer's pieces in order: the first has the status, whole pieces go as they fill, and the last one says it's the end. */
class Answer {
  private held = Buffer.alloc(0);
  private part = 0;
  private response: { status: number; headers: Record<string, string> } | null = null;

  constructor(private readonly id: string, private readonly to: string, private readonly sent: (piece: object) => Promise<void>) {}

  get started(): boolean { return this.part > 0; }

  respond(status: number, headers: Record<string, string>): void {
    this.response = { status, headers };
  }

  /** `now` sends what came at once, as an event stream needs. */
  async add(bytes: Buffer, now: boolean): Promise<void> {
    this.held = Buffer.concat([this.held, bytes]);
    while (this.held.length >= PIECE_BYTES) await this.put(PIECE_BYTES, false, false);
    if (now && this.held.length > 0) await this.put(this.held.length, false, false);
  }

  async end(failed: boolean): Promise<void> {
    while (this.held.length > PIECE_BYTES) await this.put(PIECE_BYTES, false, false);
    await this.put(this.held.length, true, failed);
  }

  private async put(bytes: number, end: boolean, failed: boolean): Promise<void> {
    const body = this.held.subarray(0, bytes);
    this.held = this.held.subarray(bytes);
    const first = this.part === 0 && this.response !== null ? { response: this.response } : {};
    await this.sent({ callID: this.id, to: this.to, part: this.part, ...first, ...(body.length > 0 ? { body: body.toString('base64') } : {}), end,
      ...(failed ? { failed: true } : {}) });
    this.part += 1;
  }
}
