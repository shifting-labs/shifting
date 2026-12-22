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
import { FRAME_BYTES, HelperClient, HelperCooldown, HelperFrames } from './HelperClient';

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
  const client = new HelperClient('/helper', launch, 100, () => Date.now());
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

it("gives a host's helper its own environment, which can't replace the variables every helper gets", () => {
  const child = Object.assign(new EventEmitter(), { stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), kill: vi.fn() });
  const launch = vi.fn(() => child) as unknown as typeof spawn;
  const client = new HelperClient('/host-link', launch, 100, () => Date.now(), { SHIFTING_HOST_LINK_DIR: '/data/host-link', PATH: '/elsewhere' });
  void client.request('checkConnection').catch(() => undefined);
  expect(launch).toHaveBeenCalledWith('/host-link', [], { stdio: 'pipe',
    env: { SHIFTING_HOST_LINK_DIR: '/data/host-link', PATH: '/usr/bin:/bin', HOME: process.env.HOME, TMPDIR: process.env.TMPDIR } });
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


it.each(['publishReceipts', 'publishSources'] as const)('allows bounded %s frames above the control limit', async operation => {
  const { child, client, launch } = fixture();
  const pending = client.request(operation, { receipts: [{ message: 'x'.repeat(70 * 1024) }] });
  const request = JSON.parse(child.stdin.read().toString());
  expect(request.operation).toBe(operation);
  child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', publishedReceipts: [] }) + '\n');
  await expect(pending).resolves.toMatchObject({ publishedReceipts: [] });
  expect(launch).toHaveBeenCalledOnce();
  await expect(client.request(operation, { receipts: [{ message: 'x'.repeat(FRAME_BYTES) }] })).rejects.toThrow('too large');
  client.stop();
});

it('honors a helper retry delay before sending another command', async () => {
  vi.useFakeTimers();
  const { child, client } = fixture();
  const first = expect(client.request('checkConnection')).rejects.toMatchObject({ retryAfterSeconds: 120.5, code: 'cloudUnavailable' });
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: request.id, status: 'error', code: 'cloudUnavailable', retryAfterSeconds: 120.5 }) + '\n');
  await first;
  await vi.advanceTimersByTimeAsync(120_000);
  await expect(client.request('synchronize', { state: {} })).rejects.toMatchObject({ retryAfterSeconds: 1 });
  expect(child.stdin.read()).toBeNull();
  await vi.advanceTimersByTimeAsync(500);
  const next = client.request('checkConnection');
  const resumed = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: resumed.id, status: 'ok' }) + '\n');
  await expect(next).resolves.toMatchObject({ status: 'ok' });
  client.stop();
});

it('lets the same-Wi-Fi link through an iCloud cooldown, since it never calls iCloud', async () => {
  vi.useFakeTimers();
  const { child, client } = fixture();
  const first = expect(client.request('checkConnection')).rejects.toMatchObject({ code: 'cloudUnavailable' });
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: request.id, status: 'error', code: 'cloudUnavailable', retryAfterSeconds: 600 }) + '\n');
  await first;
  await expect(client.request('publishReceipts', { state: {}, receipts: [] })).rejects.toMatchObject({ code: 'cloudUnavailable' });
  const linked = client.request('linkInbox', { state: {} });
  const sent = JSON.parse(child.stdin.read().toString());
  expect(sent.operation).toBe('linkInbox');
  child.stdout.write(JSON.stringify({ id: sent.id, status: 'ok', requests: [] }) + '\n');
  await expect(linked).resolves.toMatchObject({ requests: [] });
  client.stop();
});

it('does not clear cooldown when the supervised helper is stopped', async () => {
  vi.useFakeTimers();
  const { child, launch, client } = fixture();
  const pending = client.request('checkConnection');
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', retryAfterSeconds: 300 }) + '\n');
  await pending;
  client.stop();
  await expect(client.request('identity', { macName: 'Office Mac' })).rejects.toThrow('temporarily unavailable');
  expect(launch).toHaveBeenCalledOnce();
});

it.each([-1, '60', null])('rejects malformed helper retry metadata %s', async retryAfterSeconds => {
  const { child, client } = fixture();
  const pending = expect(client.request('checkConnection')).rejects.toThrow('invalid response');
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: request.id, status: 'error', retryAfterSeconds }) + '\n');
  await pending;
  expect(child.kill).toHaveBeenCalledOnce();
});

it.each(['yes', 1, null])('rejects malformed helper continuation metadata %s', async moreChanges => {
  const { child, client } = fixture();
  const pending = expect(client.request('checkConnection')).rejects.toThrow('invalid response');
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', moreChanges }) + '\n');
  await pending;
  expect(child.kill).toHaveBeenCalledOnce();
});

it('keeps large and longer retry delays without overflowing a timer', () => {
  vi.useFakeTimers();
  const cooldown = new HelperCooldown();
  cooldown.defer(1e100);
  cooldown.defer(20);
  expect(cooldown.remainingSeconds()).toBe(1e100);
  for (const value of [-1, Infinity, NaN]) expect(() => cooldown.defer(value)).toThrow();
  expect(cooldown.remainingSeconds()).toBe(1e100);
});

it('accepts a data-free change hint without consuming the correlated response', async () => {
  const { child, client } = fixture();
  const changed = vi.fn();
  client.onCloudChange = changed;
  const pending = client.request('identity', { macName: 'Office Mac' });
  const request = JSON.parse(child.stdin.read().toString());
  child.stdout.write('{"version":1,"event":"cloudChanged"}\n');
  expect(changed.mock.calls).toEqual([[]]);
  child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', identity: {} }) + '\n');
  await expect(pending).resolves.toMatchObject({ id: request.id });
  client.stop();
  child.stdout.write('{"version":1,"event":"cloudChanged"}\n');
  expect(changed).toHaveBeenCalledOnce();
});

it('tells a link hint and a calls hint from an iCloud one', () => {
  const { child, client } = fixture();
  const cloud = vi.fn();
  const link = vi.fn();
  const calls = vi.fn();
  client.onCloudChange = cloud;
  client.onLinkChange = link;
  client.onCallsChange = calls;
  const chat = vi.fn();
  client.onChatChange = chat;
  void client.request('checkConnection').catch(() => undefined);
  child.stdin.read();
  child.stdout.write('{"version":1,"event":"linkChanged"}\n');
  expect(link).toHaveBeenCalledOnce();
  child.stdout.write('{"version":1,"event":"callsChanged"}\n');
  expect(calls).toHaveBeenCalledOnce();
  child.stdout.write('{"version":1,"event":"chatChanged"}\n');
  expect(chat).toHaveBeenCalledOnce();
  expect(link).toHaveBeenCalledOnce();
  expect(cloud).not.toHaveBeenCalled();
  client.stop();
});

it.each([
  { version: 2, event: 'cloudChanged' },
  { version: 1, event: 'linkChanged', requests: [] },
  { version: 1, event: 'runTask' },
  { version: 1, event: 'cloudChanged', payload: { prompt: 'untrusted' } },
])('rejects unknown or extended helper hints %j', async hint => {
  const { child, client } = fixture();
  const changed = vi.fn();
  client.onCloudChange = changed;
  const pending = expect(client.request('checkConnection')).rejects.toThrow('invalid response');
  child.stdin.read();
  child.stdout.write(JSON.stringify(hint) + '\n');
  await pending;
  expect(changed).not.toHaveBeenCalled();
});
