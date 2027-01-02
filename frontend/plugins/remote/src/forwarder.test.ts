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
import { request as http } from 'node:http';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Forwarder } from './forwarder';

type Piece = { callID: string; to: string; part: number; request?: { method: string; path: string; headers: Record<string, string> }; body?: string; end: boolean;
  cancel?: boolean };

const host = 'A3A3A3A3-0000-4000-8000-000000000001';
const other = 'A3A3A3A3-0000-4000-8000-000000000002';

/** This Mac's helper: keeps each call piece the forwarder sends, and hands it the answers a test puts in. */
class Helper {
  readonly pieces: Piece[] = [];
  readonly waiting: object[] = [];
  online: string[] = [host];

  readonly call = async (operation: 'callBackend' | 'backendAnswers', payload?: object) => {
    if (operation === 'callBackend') {
      this.pieces.push(payload as Piece);
      return {};
    }
    return { answers: this.waiting.splice(0), computersOnline: this.online };
  };

  of(path: string): Piece[] {
    const first = this.pieces.find(piece => piece.request?.path === path);
    return first === undefined ? [] : this.pieces.filter(piece => piece.callID === first.callID);
  }
}

describe('a client’s forwarder', () => {
  it('calls no host before its account has one, then the one it names, as soon as it does', async () => {
    const helper = new Helper();
    const forwarder = new Forwarder(helper.call, '');
    const base = await forwarder.listen();
    const asked = () => fetch(`${base}/agent/tasks`, { headers: { 'X-Shifting-Session': forwarder.token } });
    expect((await asked()).status).toBe(503);
    expect(helper.pieces).toEqual([]);
    forwarder.host = host;
    void asked();
    await vi.waitFor(() => expect(helper.of('/agent/tasks')[0]).toMatchObject({ to: host, part: 0 }));
    // Its account's host left the account: nothing goes out again.
    forwarder.host = '';
    expect((await asked()).status).toBe(503);
    expect(helper.pieces.filter(piece => piece.part === 0)).toHaveLength(1);
    forwarder.close();
  });
});

describe('the forwarder for a window onto a Cloud host', () => {
  let helper: Helper;
  let forwarder: Forwarder;
  let base: string;

  beforeEach(async () => {
    helper = new Helper();
    forwarder = new Forwarder(helper.call, host);
    base = await forwarder.listen();
  });

  afterEach(() => forwarder.close());

  /** The host's answer to the call that asked for `path`, with the callID as Swift writes it. */
  function answer(path: string, pieces: Array<{ status?: number; headers?: Record<string, string>; body?: string; end: boolean; failed?: boolean }>): void {
    const callID = helper.of(path)[0].callID.toUpperCase();
    pieces.forEach((piece, part) => helper.waiting.push({ callID, from: host, part, ...(piece.status === undefined ? {} : { response: { status: piece.status, headers: piece.headers ?? {} } }),
      ...(piece.body === undefined ? {} : { body: Buffer.from(piece.body).toString('base64') }), end: piece.end, ...(piece.failed ? { failed: true } : {}) }));
    forwarder.hint();
  }

  it('hears a host that left, and one that came back, at the next request', async () => {
    const ask = (path: string) => fetch(`${base}${path}`, { headers: { 'X-Shifting-Session': forwarder.token } });
    helper.online = [];
    forwarder.hint();
    await new Promise(resolve => setTimeout(resolve, 50));
    expect((await ask('/agent/away')).status).toBe(503);
    expect(helper.of('/agent/away')).toEqual([]);
    helper.online = [host];
    void ask('/agent/back');
    await vi.waitFor(() => expect(helper.of('/agent/back')).toHaveLength(1));
  });

  it('carries a request to the host with the headers its backend reads, and the answer back', async () => {
    const asked = fetch(`${base}/agent/providers/status?fresh=1`, { headers: { 'X-Shifting-Session': forwarder.token, Accept: 'application/json', Cookie: 'a=b' } });
    await vi.waitFor(() => expect(helper.of('/agent/providers/status?fresh=1')).toHaveLength(1));
    expect(helper.pieces[0]).toMatchObject({ to: host, part: 0, request: { method: 'GET', headers: { accept: 'application/json' } }, end: true });
    expect(Object.keys(helper.pieces[0].request?.headers ?? {})).toEqual(['accept']);
    answer('/agent/providers/status?fresh=1', [{ status: 200, headers: { 'content-type': 'application/json', etag: '"7"' }, body: '[{"laneId"', end: false },
      { body: ':"codex"}]', end: true }]);
    const response = await asked;
    expect(response.status).toBe(200);
    expect(response.headers.get('etag')).toBe('"7"');
    expect(await response.json()).toEqual([{ laneId: 'codex' }]);
  });

  it('sends a body in pieces, the last one ending the call', async () => {
    const body = Buffer.alloc(400 * 1024, 7);
    const asked = fetch(`${base}/agent/tasks`, { method: 'POST', headers: { 'X-Shifting-Session': forwarder.token, 'Content-Type': 'application/octet-stream' }, body });
    await vi.waitFor(() => expect(helper.of('/agent/tasks').at(-1)?.end).toBe(true));
    const pieces = helper.of('/agent/tasks');
    expect(pieces.map(piece => piece.part)).toEqual([0, 1, 2]);
    expect(Buffer.concat(pieces.map(piece => Buffer.from(piece.body ?? '', 'base64'))).equals(body)).toBe(true);
    answer('/agent/tasks', [{ status: 201, end: true }]);
    expect((await asked).status).toBe(201);
  });

  it('passes a stream on as it comes, and tells the host to stop once the window stops reading', async () => {
    const stop = new AbortController();
    const asked = fetch(`${base}/agent/tasks/41/stream`, { headers: { 'X-Shifting-Session': forwarder.token, Accept: 'text/event-stream' }, signal: stop.signal });
    await vi.waitFor(() => expect(helper.of('/agent/tasks/41/stream')).toHaveLength(1));
    answer('/agent/tasks/41/stream', [{ status: 200, headers: { 'content-type': 'text/event-stream' }, body: 'data: 1\n\n', end: false }]);
    const reader = (await asked).body?.getReader();
    expect(Buffer.from((await reader?.read())?.value ?? []).toString()).toBe('data: 1\n\n');
    stop.abort();
    await vi.waitFor(() => expect(helper.of('/agent/tasks/41/stream').at(-1)).toMatchObject({ part: 1, cancel: true, end: true }));
  });

  it('requires the window’s session except for readiness', async () => {
    expect((await fetch(`${base}/agent/tasks`)).status).toBe(403);
    expect((await fetch(`${base}/agent/tasks`, { headers: { 'X-Shifting-Session': forwarder.token, Origin: 'https://evil.example' } })).status).toBe(403);
    const elsewhere = await new Promise<number>(resolve => http(`${base}/agent/tasks`, { headers: { host: 'evil.example', 'X-Shifting-Session': forwarder.token } },
      response => resolve(response.statusCode ?? 0)).end());
    expect(elsewhere).toBe(403);
    expect((await fetch(`${base}//evil.example/x`, { headers: { 'X-Shifting-Session': forwarder.token } })).status).toBe(400);
    expect((await fetch(`${base}/api/avatars/repositories/owner?refresh=true`)).status).toBe(403);
    expect((await fetch(`${base}/api/avatars/unknown`)).status).toBe(403);
    const path = `/api/avatars/${'a'.repeat(64)}`;
    expect((await fetch(`${base}${path}`)).status).toBe(403);
    expect(helper.pieces).toHaveLength(0);
    const avatar = fetch(`${base}${path}`, { headers: { 'X-Shifting-Session': forwarder.token } });
    await vi.waitFor(() => expect(helper.of(path)).toHaveLength(1));
    answer(path, [{ status: 200, headers: { 'content-type': 'image/png' }, body: 'png', end: true }]);
    expect((await avatar).status).toBe(200);
    const hello = fetch(`${base}/hello`);
    await vi.waitFor(() => expect(helper.of('/hello')).toHaveLength(1));
    answer('/hello', [{ status: 200, body: 'ready', end: true }]);
    expect(await (await hello).text()).toBe('ready');
  });

  it('takes an answer only from the host called and ends open calls when the host changes', async () => {
    const hello = fetch(`${base}/hello`);
    await vi.waitFor(() => expect(helper.of('/hello')).toHaveLength(1));
    helper.waiting.push({ callID: helper.of('/hello')[0].callID, from: other, part: 0, response: { status: 403, headers: {} }, end: true });
    answer('/hello', [{ status: 200, end: true }]);
    expect((await hello).status).toBe(200);

    const task = fetch(`${base}/agent/tasks`, { headers: { 'X-Shifting-Session': forwarder.token } });
    await vi.waitFor(() => expect(helper.of('/agent/tasks')).toHaveLength(1));
    helper.online.push(other);
    forwarder.host = other;
    expect((await task).status).toBe(503);
    expect(helper.of('/agent/tasks').at(-1)).toMatchObject({ to: host, cancel: true });
  });

  it('ends what waits once the host leaves the server, and says so at once after', async () => {
    const asked = fetch(`${base}/agent/tasks/41/stream`, { headers: { 'X-Shifting-Session': forwarder.token } });
    await vi.waitFor(() => expect(helper.of('/agent/tasks/41/stream')).toHaveLength(1));
    helper.online = [];
    forwarder.hint();
    const response = await asked;
    expect(response.status).toBe(503);
    expect(await response.text()).toBe('Your server is offline.');
    expect((await fetch(`${base}/hello`)).status).toBe(503);
  });

  it('breaks off an answer that lost a piece on the way', async () => {
    const asked = fetch(`${base}/agent/tasks/41/events`, { headers: { 'X-Shifting-Session': forwarder.token } });
    await vi.waitFor(() => expect(helper.of('/agent/tasks/41/events')).toHaveLength(1));
    const callID = helper.of('/agent/tasks/41/events')[0].callID;
    helper.waiting.push({ callID, from: host, part: 0, response: { status: 200, headers: {} }, body: Buffer.from('[').toString('base64'), end: false },
      { callID, from: host, part: 2, body: Buffer.from(']').toString('base64'), end: true });
    forwarder.hint();
    // Broken off before or after its headers reached the window: either way it never reads as whole.
    await expect(asked.then(response => response.text())).rejects.toThrow();
    await vi.waitFor(() => expect(helper.of('/agent/tasks/41/events').at(-1)?.cancel).toBe(true));
  });
});
