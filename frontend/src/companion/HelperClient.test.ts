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
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import type { spawn } from 'node:child_process';
import { afterEach, expect, it, vi } from 'vitest';
import { FRAME_BYTES, HelperClient, HelperFrames } from './HelperClient';

afterEach(() => { vi.useRealTimers(); });

it('bounds incomplete frames, accepts chunked Unicode, and rejects invalid JSON', () => {
  const frames = new HelperFrames();
  const receive = vi.fn();
  const bytes = Buffer.from('{"name":"手机"}\n{"done":true}\n');
  for (const byte of bytes) frames.receive(Buffer.from([byte]), receive);
  expect(receive.mock.calls).toEqual([[{ name: '手机' }], [{ done: true }]]);
  frames.receive(Buffer.alloc(FRAME_BYTES, 32), receive);
  expect(() => frames.receive(Buffer.from(' '), receive)).toThrow('too much');
  expect(() => new HelperFrames().receive(Buffer.from('broken\n'), receive)).toThrow();
});

function fixture() {
  const child = Object.assign(new EventEmitter(), { stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), kill: vi.fn() });
  const launch = vi.fn(() => child) as unknown as typeof spawn;
  const client = new HelperClient('/helper', launch, 100);
  return { child, launch, client };
}

it('correlates replies and never inherits provider or desktop session secrets', async () => {
  const { child, launch, client } = fixture();
  const pending = client.request('identity', { macName: 'Office Mac' });
  const request = JSON.parse(child.stdin.read().toString());
  expect(request).toMatchObject({ operation: 'identity', payload: { macName: 'Office Mac' } });
  // Swift's UUID encoder emits uppercase; Node's randomUUID uses lowercase.
  child.stdout.write(JSON.stringify({ id: request.id.toUpperCase(), status: 'ok', identity: {} }) + '\n');
  await expect(pending).resolves.toMatchObject({ id: request.id, status: 'ok' });
  expect(launch).toHaveBeenCalledWith('/helper', [], { stdio: 'pipe', env: { PATH: '/usr/bin:/bin', HOME: process.env.HOME, TMPDIR: process.env.TMPDIR } });
  client.stop();
});

it('times out and rejects all in-flight requests before killing the process', async () => {
  vi.useFakeTimers();
  const { child, client } = fixture();
  const result = expect(client.request('checkConnection')).rejects.toThrow('did not respond');
  await vi.advanceTimersByTimeAsync(101);
  await result;
  expect(child.kill).toHaveBeenCalledOnce();
});

it('fails closed on oversized stdout and refuses oversized control requests before launch', async () => {
  const { child, client, launch } = fixture();
  await expect(client.request('identity', { macName: 'x'.repeat(64 * 1024) })).rejects.toThrow('too large');
  expect(launch).not.toHaveBeenCalled();
  const result = expect(client.request('checkConnection')).rejects.toThrow('invalid response');
  child.stdout.write(Buffer.alloc(FRAME_BYTES + 1, 32));
  await result;
  expect(child.kill).toHaveBeenCalledOnce();
});

it('rejects pending work when the helper exits without retrying a mutation itself', async () => {
  const { child, client, launch } = fixture();
  const result = expect(client.request('createInvitation', { state: {} })).rejects.toThrow('disconnected');
  child.emit('exit', 1);
  await result;
  expect(launch).toHaveBeenCalledOnce();
});


it('allows bounded receipt publication frames above the control limit', async () => {
  const { child, client, launch } = fixture();
  const pending = client.request('publishReceipts', { receipts: [{ message: 'x'.repeat(70 * 1024) }] });
  const request = JSON.parse(child.stdin.read().toString());
  expect(request.operation).toBe('publishReceipts');
  child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', publishedReceipts: [] }) + '\n');
  await expect(pending).resolves.toMatchObject({ publishedReceipts: [] });
  expect(launch).toHaveBeenCalledOnce();
  await expect(client.request('publishReceipts', { receipts: [{ message: 'x'.repeat(FRAME_BYTES) }] })).rejects.toThrow('too large');
  client.stop();
});
