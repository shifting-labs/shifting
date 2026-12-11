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
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { BackendCalls, PIECE_BYTES } from './calls';

type Answer = { callID: string; to: string; part: number; response?: { status: number; headers: Record<string, string> }; body?: string; end: boolean;
  failed?: boolean };

const mac = '11111111-1111-4111-8111-111111111111';
const big = Buffer.from(Array.from({ length: 1024 * 1024 }, (_, index) => index % 251));

/** The host's link helper: hands over call pieces two at a time, and keeps each answer piece the host part sends. */
class Helper {
  readonly waiting: object[] = [];
  readonly answers: Answer[] = [];
  refusing = false;

  async request(operation: 'linkCalls' | 'linkAnswer', payload?: object): Promise<{ id: string; status: 'ok'; calls?: unknown; moreChanges?: boolean }> {
    if (operation === 'linkCalls') {
      const calls = this.waiting.splice(0, 2);
      return { id: 'reply', status: 'ok', calls, moreChanges: this.waiting.length > 0 };
    }
    if (this.refusing) throw new Error('The computer that called can’t be reached now.');
    this.answers.push(payload as Answer);
    return { id: 'reply', status: 'ok' };
  }

  of(callID: string): Answer[] {
    return this.answers.filter(answer => answer.callID === callID);
  }
}

function piece(callID: string, part: number, fields: { method?: string; path?: string; headers?: Record<string, string>; body?: Buffer; end?: boolean;
  cancel?: boolean } = {}): object {
  return { version: 1, callID, from: mac, to: '22222222-2222-4222-8222-222222222222', part,
    ...(part === 0 ? { request: { method: fields.method ?? 'GET', path: fields.path ?? '/json', headers: fields.headers ?? {} } } : {}),
    ...(fields.body ? { body: fields.body.toString('base64') } : {}), end: fields.end ?? true, cancel: fields.cancel ?? false };
}

function body(answers: Answer[]): Buffer {
  return Buffer.concat(answers.map(answer => Buffer.from(answer.body ?? '', 'base64')));
}

describe('a task host answering its computers', () => {
  let server: Server;
  let origin: string;
  let helper: Helper;
  let calls: BackendCalls;
  const seen: Array<{ path: string; session: string | undefined; headers: IncomingMessage['headers']; body: Buffer }> = [];
  let streams: ServerResponse[] = [];
  let closed = 0;

  beforeEach(async () => {
    seen.length = 0;
    streams = [];
    closed = 0;
    server = createServer((request, response) => {
      const chunks: Buffer[] = [];
      request.on('data', (chunk: Buffer) => chunks.push(chunk));
      request.on('end', () => {
        seen.push({ path: request.url ?? '', session: request.headers['x-shifting-session'] as string | undefined, headers: request.headers, body: Buffer.concat(chunks) });
        if (request.url === '/json') response.writeHead(200, { 'Content-Type': 'application/json', ETag: '"7"', 'Set-Cookie': 'a=b' }).end('{"ready":true}');
        else if (request.url === '/upload') response.writeHead(201, { 'Content-Type': 'text/plain' }).end(String(Buffer.concat(chunks).length));
        else if (request.url === '/big') response.writeHead(200, { 'Content-Type': 'application/octet-stream' }).end(big);
        else if (request.url === '/stream') {
          response.writeHead(200, { 'Content-Type': 'text/event-stream' });
          response.write('data: first\n\n');
          response.on('close', () => { closed += 1; });
          streams.push(response);
        }
        else if (request.url === '/broken') {
          response.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Content-Length': String(big.length) });
          response.write(big.subarray(0, PIECE_BYTES * 2));
          setTimeout(() => response.destroy(), 50);
        }
        else response.writeHead(404).end();
      });
    });
    await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve));
    origin = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    helper = new Helper();
    calls = new BackendCalls(helper, origin, () => 'host-session');
  });

  afterEach(async () => {
    streams.forEach(stream => stream.destroy());
    await new Promise<void>(resolve => server.close(() => resolve()));
  });

  function deliver(...pieces: object[]): void {
    helper.waiting.push(...pieces);
    calls.hint();
  }

  it('answers with the backend’s status, the headers a caller reads and the body, calling with this host’s own session', async () => {
    deliver(piece('call-1', 0, { headers: { accept: 'application/json', 'if-none-match': '"6"', 'x-shifting-computer': 'someone-else', 'X-SHIFTING-SESSION': 'theirs' } }));
    await vi.waitFor(() => expect(helper.of('call-1').at(-1)?.end).toBe(true));
    const [answer] = helper.of('call-1');
    expect(answer).toMatchObject({ to: mac, part: 0, response: { status: 200, headers: { 'content-type': 'application/json', etag: '"7"' } }, end: true });
    expect(Object.keys(answer.response?.headers ?? {})).toEqual(['content-type', 'etag']);
    expect(body(helper.of('call-1')).toString()).toBe('{"ready":true}');
    expect(seen[0]).toMatchObject({ path: '/json', session: 'host-session' });
    expect(seen[0].headers['if-none-match']).toBe('"6"');
    // Who called, as the helper checked it, whatever the caller sent as that header.
    expect(seen[0].headers['x-shifting-computer']).toBe(mac);
    expect(seen[0].session).toBe('host-session');
  });

  it('takes a body in its pieces and calls once it’s whole', async () => {
    const parts = [Buffer.alloc(PIECE_BYTES, 1), Buffer.alloc(PIECE_BYTES, 2), Buffer.alloc(1000, 3)];
    deliver(piece('upload', 0, { method: 'POST', path: '/upload', headers: { 'content-type': 'application/octet-stream' }, body: parts[0], end: false }));
    await vi.waitFor(() => expect(helper.waiting).toHaveLength(0));
    expect(seen).toHaveLength(0);
    deliver(piece('upload', 1, { body: parts[1], end: false }), piece('upload', 2, { body: parts[2] }));
    await vi.waitFor(() => expect(helper.of('upload').at(-1)?.end).toBe(true));
    expect(seen[0].body.equals(Buffer.concat(parts))).toBe(true);
    expect(helper.of('upload')[0].response?.status).toBe(201);
  });

  it('sends a big answer in whole pieces, in order', async () => {
    deliver(piece('big', 0, { path: '/big' }));
    await vi.waitFor(() => expect(helper.of('big').at(-1)?.end).toBe(true));
    const answers = helper.of('big');
    expect(answers.map(answer => answer.part)).toEqual([...answers.keys()]);
    expect(answers.every(answer => Buffer.from(answer.body ?? '', 'base64').length <= PIECE_BYTES)).toBe(true);
    expect(answers).toHaveLength(Math.ceil(big.length / PIECE_BYTES));
    expect(body(answers).equals(big)).toBe(true);
  });

  it('sends an event stream as it comes, and stops calling once the caller cancels', async () => {
    deliver(piece('stream', 0, { path: '/stream', headers: { accept: 'text/event-stream' } }));
    await vi.waitFor(() => expect(body(helper.of('stream')).toString()).toBe('data: first\n\n'));
    expect(helper.of('stream').some(answer => answer.end)).toBe(false);
    streams[0].write('data: second\n\n');
    await vi.waitFor(() => expect(body(helper.of('stream')).toString()).toBe('data: first\n\ndata: second\n\n'));
    deliver(piece('stream', 1, { cancel: true }));
    await vi.waitFor(() => expect(closed).toBe(1));
    expect(helper.of('stream').some(answer => answer.end)).toBe(false);
  });

  it('says why when its backend can’t be reached, and when an answer broke off', async () => {
    const down = new BackendCalls(helper, 'http://127.0.0.1:1', () => 'host-session');
    helper.waiting.push(piece('down', 0));
    down.hint();
    await vi.waitFor(() => expect(helper.of('down')).toHaveLength(1));
    expect(helper.of('down')[0]).toMatchObject({ part: 0, response: { status: 502 }, end: true });
    expect(body(helper.of('down')).toString()).toMatch(/^This host couldn't reach its backend/);

    deliver(piece('broken', 0, { path: '/broken' }));
    await vi.waitFor(() => expect(helper.of('broken').at(-1)?.end).toBe(true));
    expect(helper.of('broken').at(-1)?.failed).toBe(true);
  });

  it('fails a call that lost a piece, and never runs a call twice', async () => {
    deliver(piece('gap', 0, { method: 'POST', path: '/upload', body: Buffer.from('a'), end: false }), piece('gap', 2, { body: Buffer.from('c') }));
    await vi.waitFor(() => expect(helper.of('gap')).toHaveLength(1));
    expect(helper.of('gap')[0].response?.status).toBe(502);
    expect(seen).toHaveLength(0);

    deliver(piece('once', 0));
    await vi.waitFor(() => expect(helper.of('once').at(-1)?.end).toBe(true));
    // The server sends a piece again after a dropped connection.
    deliver(piece('once', 0));
    await new Promise(resolve => setTimeout(resolve, 100));
    expect(seen.filter(request => request.path === '/json')).toHaveLength(1);
  });

  it('stops calling once the caller can’t be reached', async () => {
    helper.refusing = true;
    deliver(piece('gone', 0, { path: '/stream' }));
    await vi.waitFor(() => expect(closed).toBe(1));
  });
});
