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
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BackendHttpError } from '../backendHttpError';
import { activityFollows, activityPhase, CompanionHost, hardwareModel, taskSnapshot } from './CompanionHost';
import { HelperFailure, type HelperReply, type HelperOperation } from './HelperClient';
import type { CompanionState, CompanionView } from './contracts';

const id = '11111111-1111-4111-8111-111111111111';
const state: CompanionState = { version: 1, enabled: true, macID: id, accountScope: 'a'.repeat(64), macName: 'Office Mac', macPublicKey: 'YQ==',
  revision: 1, invitation: null, pendingClaim: null, grants: [], flow: null };
const source = { epoch: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa', revision: 0 };
const sources = { version: 1, macID: id, accountScope: state.accountScope, current: source, pending: [],
  checkpoint: { version: 1, macID: id, accountScope: state.accountScope, source, recent: [] } };
const hosts: CompanionHost[] = [];
afterEach(() => { for (const host of hosts.splice(0)) host.stop(); vi.useRealTimers(); });

function fixture(random = () => 0) {
  let saved = { ...state };
  const calls: string[] = [];
  let view: CompanionView | undefined;
  const backend = vi.fn(async (path: string, _body?: object): Promise<unknown> => {
    calls.push(path);
    if (path === '/disable') saved = { ...saved, enabled: false, invitation: null, pendingClaim: null, grants: [] };
    return saved;
  });
  const helper = { available: true, stop: vi.fn(), request: vi.fn(async (_operation: HelperOperation, _payload?: object): Promise<HelperReply> => ({ id, status: 'ok', contentBytes: 0 })) };
  const sourceRequest = vi.fn(async (_payload?: object): Promise<HelperReply> => ({ id, status: 'ok', publishedSources: [] }));
  const transport = { ...helper, request: (operation: HelperOperation, payload?: object) => operation === 'publishSources' ? sourceRequest(payload) : helper.request(operation, payload) };
  const opened: string[] = [];
  // The backend's word on what changed; by default it never answers, as when nothing changes.
  const changes = vi.fn((_path: string): Promise<unknown> => new Promise(() => undefined));
  const host = new CompanionHost({ helper: transport, backend: (path, body) => path.startsWith('/changes') ? changes(path) : body === undefined ? backend(path) : backend(path, body),
    changed: value => { view = value; }, mac: async () => ({ model: 'Mac Studio', version: '0.6.0' }),
    openTask: (workspaceID, taskID) => { opened.push(`${workspaceID}/${taskID}`); } }, () => Date.now(), random);
  hosts.push(host);
  return { host, helper, sourceRequest, backend, changes, calls, opened, view: () => view };
}

it('reads the Mac model from the hardware report and leaves anything else unknown', () => {
  expect(hardwareModel(JSON.stringify({ SPHardwareDataType: [{ machine_name: 'MacBook Pro', machine_model: 'Mac15,7' }] }))).toBe('MacBook Pro');
  for (const report of ['', 'not json', '{}', JSON.stringify({ SPHardwareDataType: [{ machine_name: 7 }] }),
    JSON.stringify({ SPHardwareDataType: [{ machine_name: 'x'.repeat(65) }] })]) expect(hardwareModel(report)).toBeNull();
});

it('does not read or publish task summaries before a phone is approved', async () => {
  const { host, calls, helper } = fixture();
  await host.start();
  expect(calls).not.toContain('/snapshot');
  expect(calls).not.toContain('/sources');
  expect(helper.request).toHaveBeenCalledWith('synchronize', { state });
});

it('ignores a delayed claim after disable and revokes locally before cloud cleanup', async () => {
  const { host, helper, calls, view } = fixture();
  let resolve!: (value: HelperReply) => void;
  helper.request.mockImplementationOnce(() => new Promise<HelperReply>(done => { resolve = done; }));
  const started = host.start();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledOnce());
  const disabled = host.disable();
  await vi.waitFor(() => expect(calls).toContain('/disable'));
  resolve({ id, status: 'ok', claim: { payload: 'YQ==', signature: 'YQ==', authenticationCode: 'YQ==' } });
  await Promise.all([started, disabled]);
  expect(calls).not.toContain('/claim');
  expect(view()?.enabled).toBe(false);
  expect(helper.request).toHaveBeenLastCalledWith('synchronize', { state: { ...state, enabled: false } });
});

it('suspends after an account change even if durable disable temporarily fails', async () => {
  vi.useFakeTimers();
  const { host, backend, helper, view } = fixture();
  backend.mockImplementation(async path => { if (path === '/disable') throw new Error('offline'); return state; });
  helper.request.mockRejectedValueOnce(new HelperFailure('Account changed', 'accountChanged'));
  await host.start();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(helper.request).toHaveBeenCalledOnce();
  expect(view()?.availability).toBe('error');
  expect(backend.mock.calls.filter(([path]) => path === '/disable')).toHaveLength(4);
});

it('turns access off and asks to pair again when the helper identity changed', async () => {
  vi.useFakeTimers();
  const { host, backend, helper, view } = fixture();
  helper.request.mockRejectedValueOnce(new HelperFailure("This Mac's iPhone connection changed.", 'identityChanged'));
  await host.start();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(helper.request).toHaveBeenCalledOnce();
  expect(backend.mock.calls.filter(([path]) => path === '/disable')).toHaveLength(1);
  expect(view()?.enabled).toBe(false);
  expect(view()?.message).toBe("This Mac's iPhone connection changed. Enable iPhone access again and pair your phone.");
});

it('retries interrupted cleanup after a restart without re-enabling task uploads', async () => {
  vi.useFakeTimers();
  const { host, backend, helper } = fixture();
  backend.mockResolvedValue({ ...state, enabled: false });
  helper.request.mockRejectedValueOnce(new Error('Connection interrupted'));
  await host.start();
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  expect(helper.request).toHaveBeenLastCalledWith('synchronize', { state: { ...state, enabled: false } });
  await vi.advanceTimersByTimeAsync(40_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  expect(backend.mock.calls.some(([path]) => path === '/snapshot')).toBe(false);
});

it('does not launch native transport for a Mac that has never opted in', async () => {
  const { host, backend, helper } = fixture();
  backend.mockResolvedValue({ ...state, enabled: false, macID: null, accountScope: null, macName: null, macPublicKey: null });
  await host.start();
  expect(helper.request).not.toHaveBeenCalled();
});

it('reports a completed revocation while retrying stale cloud cleanup', async () => {
  vi.useFakeTimers();
  const { host, backend, helper, view } = fixture();
  backend.mockResolvedValue({ ...state, enabled: false });
  helper.request.mockResolvedValueOnce({ id, status: 'ok', contentBytes: 0, message: 'Sync completed. Stale cloud data cleanup will retry.' });
  await host.start();
  expect(view()?.enabled).toBe(false);
  expect(view()?.message).toContain('cleanup will retry');
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  expect(view()?.message).toBeNull();
});

it('waits for the CloudKit retry delay before polling the helper again', async () => {
  vi.useFakeTimers();
  const { host, helper, view } = fixture();
  helper.request.mockRejectedValueOnce(new HelperFailure('iCloud is temporarily unavailable. Try again later.', 'cloudUnavailable', 120.5));
  await host.start();
  await vi.advanceTimersByTimeAsync(120_000);
  expect(helper.request).toHaveBeenCalledOnce();
  expect(view()?.message).toContain('temporarily unavailable');
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
});

it('revokes locally during cooldown and defers cloud cleanup until retry is allowed', async () => {
  vi.useFakeTimers();
  const { host, helper, calls, view } = fixture();
  helper.request.mockRejectedValueOnce(new HelperFailure('Try again later.', 'cloudUnavailable', 120.5));
  await host.start();
  await host.disable();
  expect(calls).toContain('/disable');
  expect(view()?.enabled).toBe(false);
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(140_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  expect(helper.request).toHaveBeenLastCalledWith('synchronize', { state: { ...state, enabled: false } });
});

it('honors retry metadata even when the helper completed its main work', async () => {
  vi.useFakeTimers();
  const { host, helper } = fixture();
  helper.request.mockResolvedValueOnce({ id, status: 'ok', contentBytes: 0, retryAfterSeconds: 60.5 });
  await host.start();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
});

it('keeps a Swift invitation code visible when the backend canonicalizes UUID casing', async () => {
  const { host, backend, helper, view } = fixture();
  const invitationID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
  let saved = { ...state };
  backend.mockImplementation(async path => {
    if (path === '/invitation') saved = { ...state, invitation: { invitationID, issuedAt: 1, expiresAt: 300_001 } };
    return saved;
  });
  helper.request.mockImplementation(async operation => operation === 'createInvitation'
    ? { id, status: 'ok', invitation: { invitationID: invitationID.toUpperCase(), issuedAt: 1, expiresAt: 300_001, code: '123456' } }
    : { id, status: 'ok', contentBytes: 0 });
  await host.invite();
  expect(view()?.invitation).toEqual({ invitationID, issuedAt: 1, expiresAt: 300_001, code: '123456' });
});

it('settles old cleanup before enabling a freshly checked identity', async () => {
  const { host, backend, helper, view } = fixture();
  let saved = { ...state, enabled: false };
  backend.mockImplementation(async path => {
    if (path === '/enable') saved = { ...state, revision: 2 };
    return saved;
  });
  let finishCleanup!: (value: HelperReply) => void;
  helper.request.mockImplementationOnce(() => new Promise(resolve => { finishCleanup = resolve; }));
  helper.request.mockImplementation(async operation => operation === 'identity'
    ? { id, status: 'ok', identity: { macID: state.macID, accountScope: state.accountScope, macName: state.macName, macPublicKey: state.macPublicKey } }
    : { id, status: 'ok', contentBytes: 0 });
  const started = host.start();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledOnce());
  const enabled = host.enable('Office Mac');
  expect(helper.stop).toHaveBeenCalledOnce();
  finishCleanup({ id, status: 'ok', contentBytes: 0 });
  await Promise.all([started, enabled]);
  expect(view()?.enabled).toBe(true);
  expect(helper.request.mock.calls.map(([operation]) => operation)).toEqual(['synchronize', 'identity', 'synchronize']);
});

it('renames with access on by saving the backend state, then syncing it to the helper', async () => {
  const { host, backend, helper, view } = fixture();
  let saved = { ...state };
  backend.mockImplementation(async (path, body) => {
    if (path === '/rename') saved = { ...saved, macName: (body as { macName: string }).macName, revision: 2 };
    return saved;
  });
  await host.rename('Studio Mac');
  expect(backend).toHaveBeenCalledWith('/rename', { macName: 'Studio Mac' });
  expect(view()?.macName).toBe('Studio Mac');
  expect(helper.stop).not.toHaveBeenCalled();
  expect(helper.request).toHaveBeenLastCalledWith('synchronize', { state: { ...state, macName: 'Studio Mac', revision: 2 } });
  for (const name of [' Studio Mac', '', 'Studio\u200dMac']) expect(() => host.rename(name)).toThrow('Choose a Mac name');
});

it('does not enable local authority when native identity verification fails', async () => {
  const { host, helper, calls } = fixture();
  helper.request.mockRejectedValueOnce(new HelperFailure('Sign in to iCloud.', 'unavailable'));
  const view = await host.enable('Office Mac');
  expect(view.enabled).toBe(false);
  expect(view.availability).toBe('unavailable');
  expect(calls).not.toContain('/enable');
});

it('allowlists task fields and rejects unbounded snapshots', () => {
  const task = { id, workspaceID: id, title: 'Check the build', repository: 'sample/project', kind: 'development', targetID: id,
    status: 'RUNNING', startedAt: 1, expiresAt: null, pullRequestNumber: null, agent: 'Claude', logs: 'private tool trace' };
  expect(taskSnapshot({ version: 1, tasks: [task], truncated: false, attention: [], attentionTruncated: false })).toEqual({ version: 1, tasks: [{ ...task, logs: undefined }], truncated: false, attention: [], attentionTruncated: false });
  expect(JSON.stringify(taskSnapshot({ version: 1, tasks: [task], truncated: false, attention: [], attentionTruncated: false }))).not.toContain('private tool trace');
  expect(() => taskSnapshot({ version: 1, tasks: Array(201).fill(task), truncated: false, attention: [], attentionTruncated: false })).toThrow();
  expect(() => taskSnapshot({ version: 1, tasks: [{ ...task, agent: undefined }], truncated: false, attention: [], attentionTruncated: false })).toThrow();
});

it('passes ringing reminders on with their own words, and refuses one it cannot bound', () => {
  const empty = { version: 1, tasks: [], truncated: false, attention: [], attentionTruncated: false };
  const reminder = { id: id.toUpperCase(), title: 'Post standup notes', at: 1_800_000_600_000, ringsAt: 1_800_000_000_000, note: 'stays on the Mac' };
  expect(taskSnapshot({ ...empty, reminders: [] })).toEqual(empty);
  expect(taskSnapshot({ ...empty, reminders: [reminder] })).toEqual({ ...empty, reminders: [{ id, title: 'Post standup notes', at: 1_800_000_600_000, ringsAt: 1_800_000_000_000 }] });
  expect(() => taskSnapshot({ ...empty, reminders: [{ ...reminder, title: 'x'.repeat(257) }] })).toThrow('Invalid mobile reminder.');
  expect(() => taskSnapshot({ ...empty, reminders: [{ ...reminder, title: 'Two\nlines' }] })).toThrow('Invalid mobile reminder.');
  expect(() => taskSnapshot({ ...empty, reminders: [{ ...reminder, id: 'r1' }] })).toThrow();
  expect(() => taskSnapshot({ ...empty, reminders: Array(21).fill(reminder) })).toThrow('Invalid mobile reminders.');
});


const phoneID = '22222222-2222-4222-8222-222222222222';
const grantID = '33333333-3333-4333-8333-333333333333';
const requestID = '44444444-4444-4444-8444-444444444444';
const paired: CompanionState = { ...state, grants: [{ version: 1, grantID, claimID: requestID, macID: id, accountScope: 'a'.repeat(64), macName: 'Office Mac',
  macPublicKey: 'YQ==', phoneID, phoneName: 'My iPhone', phonePublicKey: 'YQ==', issuedAt: 1, expiresAt: 100_000_000, revision: 1, status: 'active' }] };
const signed = { payload: 'YQ==', signature: 'YQ==' };
const workspace = { id: 'workspace', name: 'sample/project', repository: 'sample/project', watched: true, hostingAccountID: 1, hostingRepositoryID: 1,
  provider: 'github', serverHost: 'github.com', lastMetadataSyncAt: null, hostingLogin: null };
const receipt = { version: 1, requestID, grantID, phoneID, macID: id, accountScope: state.accountScope, wireHash: 'b'.repeat(64), requestExpiresAt: 300_000,
  revision: 1, status: 'accepted', protectedOutcome: true, message: 'Accepted by the Mac', acceptedAt: 10, updatedAt: 10, expiresAt: 100_000_000, result: null };
const acknowledgement = { requestID, revision: receipt.revision, expiresAt: receipt.expiresAt, wireHash: receipt.wireHash };

function commandFixture(random?: () => number) {
  const base = fixture(random);
  let saved = paired;
  base.backend.mockImplementation(async path => {
    base.calls.push(path);
    if (path === '/disable') saved = { ...paired, enabled: false, grants: [], revision: 2 };
    if (path === '/sources') return sources;
    if (path === '/snapshot') return { version: 1, tasks: [], truncated: false, attention: [], attentionTruncated: false };
    if (path === '/receipts') return { version: 1, receipts: [receipt], truncated: false };
    if (path === '/receipts/ack') return { acknowledged: 1 };
    return saved;
  });
  base.helper.request.mockImplementation(async operation => operation === 'publishReceipts'
    ? { id, status: 'ok', publishedReceipts: [acknowledgement] }
    : { id, status: 'ok', requests: [signed], contentBytes: 0 });
  return base;
}

function catchUpFixture() {
  const base = fixture();
  let saved = paired;
  base.backend.mockImplementation(async path => {
    base.calls.push(path);
    if (path === '/disable') saved = { ...paired, enabled: false, grants: [], revision: 2 };
    if (path === '/sources') return sources;
    if (path === '/snapshot') return { version: 1, tasks: [], truncated: false, attention: [], attentionTruncated: false };
    if (path === '/receipts') return { version: 1, receipts: [], truncated: false };
    return saved;
  });
  return base;
}

it('yields between catch-up rounds and never overlaps an in-flight synchronization', async () => {
  vi.useFakeTimers();
  const { host, helper } = catchUpFixture();
  let finish!: (reply: HelperReply) => void;
  helper.request.mockResolvedValueOnce({ id, status: 'ok', moreChanges: true });
  helper.request.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  await host.start();
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(1);
  expect(helper.request).toHaveBeenCalledTimes(2);
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  finish({ id, status: 'ok', moreChanges: true });
  await vi.advanceTimersByTimeAsync(10);
  expect(helper.request).toHaveBeenCalledTimes(3);
  await vi.advanceTimersByTimeAsync(1_000);
  expect(helper.request).toHaveBeenCalledTimes(3);
});

it('returns to normal polling when a continuation round fails', async () => {
  vi.useFakeTimers();
  const { host, helper } = catchUpFixture();
  helper.request.mockResolvedValueOnce({ id, status: 'ok', moreChanges: true });
  helper.request.mockRejectedValueOnce(new Error('Connection interrupted'));
  await host.start();
  await vi.advanceTimersByTimeAsync(1_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  await vi.advanceTimersByTimeAsync(19_000);
  expect(helper.request).toHaveBeenCalledTimes(3);
});

it('stops queued catch-up after shutdown or local revocation', async () => {
  vi.useFakeTimers();
  const stopped = catchUpFixture();
  stopped.helper.request.mockResolvedValueOnce({ id, status: 'ok', moreChanges: true });
  await stopped.host.start();
  stopped.host.stop();
  await vi.advanceTimersByTimeAsync(1);
  expect(stopped.helper.request).toHaveBeenCalledOnce();
  const disabled = catchUpFixture();
  disabled.helper.request.mockResolvedValueOnce({ id, status: 'ok', moreChanges: true });
  await disabled.host.start();
  await disabled.host.disable();
  await vi.advanceTimersByTimeAsync(1);
  expect(disabled.helper.request).toHaveBeenCalledTimes(2);
  expect(disabled.helper.request.mock.calls[1]).toEqual(['synchronize', { state: { ...paired, enabled: false, grants: [], revision: 2 } }]);
});

it('defers catch-up while CloudKit requests a cooldown', async () => {
  vi.useFakeTimers();
  const { host, helper, view } = catchUpFixture();
  helper.request.mockResolvedValueOnce({ id, status: 'ok', moreChanges: true, retryAfterSeconds: 60.5 });
  await host.start();
  expect(view()?.message).toBe('iCloud is limiting requests from this Mac. Sync resumes in about 2 min.');
  await vi.advanceTimersByTimeAsync(60_000);
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request).toHaveBeenCalledTimes(2);
  expect(view()?.message).toBeNull();
});

it('ignores wake hints before startup and coalesces a burst into one refresh', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = catchUpFixture();
  host.refreshHint();
  await vi.advanceTimersByTimeAsync(1);
  expect(backend).not.toHaveBeenCalled();
  await host.start();
  for (let index = 0; index < 20; index += 1) host.refreshHint();
  expect(helper.request).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(1);
  expect(helper.request).toHaveBeenCalledTimes(2);
});

it('remembers one hint during synchronization and waits for the current round', async () => {
  vi.useFakeTimers();
  const { host, helper } = catchUpFixture();
  let finish!: (reply: HelperReply) => void;
  helper.request.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const started = host.start();
  await vi.advanceTimersByTimeAsync(1);
  for (let index = 0; index < 20; index += 1) host.refreshHint();
  await vi.advanceTimersByTimeAsync(1);
  expect(helper.request).toHaveBeenCalledOnce();
  finish({ id, status: 'ok' });
  await started;
  await vi.advanceTimersByTimeAsync(1);
  expect(helper.request).toHaveBeenCalledTimes(2);
});

it('does not turn pending hints into immediate retries after failure', async () => {
  vi.useFakeTimers();
  const { host, helper } = catchUpFixture();
  let fail!: (error: Error) => void;
  helper.request.mockImplementationOnce(() => new Promise((_resolve, reject) => { fail = reject; }));
  const started = host.start();
  await vi.advanceTimersByTimeAsync(1);
  host.refreshHint();
  fail(new Error('Connection interrupted'));
  await started;
  await vi.advanceTimersByTimeAsync(1_000);
  expect(helper.request).toHaveBeenCalledOnce();
});

it('does not let hints bypass throttling, disabled access, or shutdown', async () => {
  vi.useFakeTimers();
  const { host, helper } = catchUpFixture();
  helper.request.mockRejectedValueOnce(new HelperFailure('Try again later.', 'cloudUnavailable', 60));
  await host.start();
  host.refreshHint();
  await vi.advanceTimersByTimeAsync(1);
  expect(helper.request).toHaveBeenCalledOnce();
  await host.disable();
  host.refreshHint();
  host.stop();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(helper.request).toHaveBeenCalledOnce();
});

it('opens the task a fresh Open on Mac receipt names, once', async () => {
  const base = commandFixture();
  const done = { ...receipt, status: 'completed', updatedAt: Date.now(), expiresAt: Date.now() + 600_000, result: { kind: 'openTask', id: 'task-1', workspaceID: 'workspace' } };
  const stale = { ...done, requestID: '55555555-5555-4555-8555-555555555555', updatedAt: Date.now() - 120_000 };
  base.backend.mockImplementation(async path => {
    if (path === '/receipts') return { version: 1, receipts: [done, stale], truncated: false };
    if (path === '/receipts/ack') return { acknowledged: 1 };
    if (path === '/sources') return sources;
    if (path === '/snapshot') return { version: 1, tasks: [], truncated: false, attention: [], attentionTruncated: false };
    return paired;
  });
  await base.host.start();
  await base.host.start();
  expect(base.opened).toEqual(['workspace/task-1']);
});

it('forwards signed commands to the ledger and acknowledges only matching confirmed receipt publication', async () => {
  const { host, helper, backend, calls } = commandFixture();
  await host.start();
  expect(calls).toEqual(['/state', '/phones', '/state', '/sources', '/snapshot', '/requests', '/receipts', '/receipts/ack']);
  expect(backend).toHaveBeenCalledWith('/requests', signed);
  expect(helper.request).toHaveBeenLastCalledWith('publishReceipts', { state: paired, receipts: [receipt] });
  expect(backend).toHaveBeenCalledWith('/receipts/ack', { acknowledgements: [acknowledgement] });
});

it('publishes receipts in small batches and keeps each finished batch when a later one fails', async () => {
  const { host, helper, backend } = commandFixture();
  const many = [0, 1, 2, 3, 4, 5].map(index => ({ ...receipt, requestID: `44444444-4444-4444-8444-44444444444${index}` }));
  const confirm = (values: typeof many) => values.map(value => ({ requestID: value.requestID, revision: value.revision, expiresAt: value.expiresAt, wireHash: value.wireHash }));
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async path => path === '/receipts' ? { version: 1, receipts: many, truncated: false } : normal(path));
  helper.request.mockImplementation(async (operation, payload) => {
    if (operation !== 'publishReceipts') return { id, status: 'ok', requests: [] };
    const sent = (payload as { receipts: typeof many }).receipts;
    if (sent.length < 4) throw new Error('The companion helper did not respond. Try again.');
    return { id, status: 'ok', publishedReceipts: confirm(sent) };
  });
  await host.start();
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'publishReceipts')
    .map(([, payload]) => (payload as { receipts: unknown[] }).receipts.length)).toEqual([4, 2]);
  expect(backend.mock.calls.filter(([path]) => path === '/receipts/ack')).toEqual([['/receipts/ack', { acknowledgements: confirm(many.slice(0, 4)) }]]);
});

it('does not forward a delayed signed command after access is disabled', async () => {
  const { host, helper, calls } = commandFixture();
  let finish!: (value: HelperReply) => void;
  helper.request.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const started = host.start();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledOnce());
  const disabled = host.disable();
  await vi.waitFor(() => expect(calls).toContain('/disable'));
  finish({ id, status: 'ok', requests: [signed] });
  await Promise.all([started, disabled]);
  expect(calls).not.toContain('/requests');
  expect(calls).not.toContain('/receipts/ack');
});

it('does not acknowledge a receipt publication that finishes after disable', async () => {
  const { host, helper, calls } = commandFixture();
  let published!: (value: HelperReply) => void;
  helper.request.mockImplementation(async operation => operation === 'publishReceipts'
    ? new Promise(resolve => { published = resolve; }) : { id, status: 'ok', requests: [] });
  const started = host.start();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledWith('publishReceipts', expect.anything()));
  const disabled = host.disable();
  await vi.waitFor(() => expect(calls).toContain('/disable'));
  published({ id, status: 'ok', publishedReceipts: [acknowledgement] });
  await Promise.all([started, disabled]);
  expect(calls).not.toContain('/receipts/ack');
});

it('rejects a mismatched publication confirmation instead of clearing the pending receipt', async () => {
  const { host, helper, calls, view } = commandFixture();
  helper.request.mockImplementation(async operation => operation === 'publishReceipts'
    ? { id, status: 'ok', publishedReceipts: [{ ...acknowledgement, revision: 2 }] } : { id, status: 'ok', requests: [] });
  await host.start();
  expect(calls).not.toContain('/receipts/ack');
  expect(view()?.availability).toBe('error');
});

it('retries the same receipt after an acknowledgement is lost without retrying command dispatch in the helper', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let lost = true;
  backend.mockImplementation(async path => {
    if (path === '/receipts/ack' && lost) { lost = false; throw new Error('Lost acknowledgement'); }
    return normal(path);
  });
  await host.start();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'publishReceipts')).toEqual([
    ['publishReceipts', { state: paired, receipts: [receipt] }], ['publishReceipts', { state: paired, receipts: [receipt] }],
  ]);
  expect(backend.mock.calls.filter(([path]) => path === '/requests')).toHaveLength(2);
  expect(backend).toHaveBeenLastCalledWith('/receipts/ack', { acknowledgements: [acknowledgement] });
});

it('never publishes receipts from another Mac or a revoked grant', async () => {
  const { host, backend, helper } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async path => path === '/receipts'
    ? { version: 1, receipts: [{ ...receipt, macID: phoneID }], truncated: false } : normal(path));
  await host.start();
  expect(helper.request.mock.calls.some(([operation]) => operation === 'publishReceipts')).toBe(false);
  expect(backend.mock.calls.some(([path]) => path === '/receipts/ack')).toBe(false);
});


function readFixture() {
  const base = commandFixture();
  const normal = base.backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  base.backend.mockImplementation(async path => {
    if (path === '/receipts') return { version: 1, receipts: [], truncated: false };
    if (path === '/catalog') return { version: 1, generatedAt: 1, workspaces: [], circles: [], truncated: false, privateField: 'private' };
    return normal(path);
  });
  let pending = true;
  base.helper.request.mockImplementation(async operation => {
    if (operation !== 'synchronize' || !pending) return { id, status: 'ok' };
    pending = false;
    return { id, status: 'ok', readRequests: [{ request: signed, query: { kind: 'catalog' } }] };
  });
  return base;
}

it('drains pending reads in yielded rounds after the cloud cursor is caught up', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = readFixture();
  const pending = [signed, { payload: 'Yg==', signature: 'YQ==' }];
  let finish!: (reply: HelperReply) => void;
  helper.request.mockImplementation(async operation => {
    if (operation === 'synchronize') return { id, status: 'ok', moreChanges: false, requests: [signed],
      readRequests: pending.length === 0 ? [] : [{ request: pending[0], query: { kind: 'catalog' } }] };
    pending.shift();
    if (pending.length === 1) return new Promise(resolve => { finish = resolve; });
    return { id, status: 'ok' };
  });
  const started = host.start();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(helper.request.mock.calls.map(([operation]) => operation)).toEqual(['synchronize', 'publishReadResult']);
  expect(backend.mock.calls.findIndex(([path]) => path === '/requests'))
    .toBeLessThan(backend.mock.calls.findIndex(([path]) => path === '/catalog'));
  finish({ id, status: 'ok' });
  await started;
  expect(helper.request).toHaveBeenCalledTimes(2);
  await vi.advanceTimersByTimeAsync(10);
  expect(helper.request.mock.calls.map(([operation]) => operation))
    .toEqual(['synchronize', 'publishReadResult', 'synchronize', 'publishReadResult', 'synchronize']);
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'publishReadResult').map(([, payload]) => payload))
    .toEqual([expect.objectContaining({ request: signed }), expect.objectContaining({ request: { payload: 'Yg==', signature: 'YQ==' } })]);
  await vi.advanceTimersByTimeAsync(1_000);
  expect(helper.request).toHaveBeenCalledTimes(5);
});

it('answers one sync\'s reads side by side against one source check', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = readFixture();
  const reads = [signed, { payload: 'Yg==', signature: 'YQ==' }, { payload: 'Yw==', signature: 'YQ==' }];
  const publishing: Array<() => void> = [];
  let synchronized = false;
  helper.request.mockImplementation(async operation => {
    if (operation === 'publishReadResult') return new Promise<HelperReply>(resolve => { publishing.push(() => resolve({ id, status: 'ok' })); });
    if (operation !== 'synchronize' || synchronized) return { id, status: 'ok' };
    synchronized = true;
    return { id, status: 'ok', readRequests: reads.map(request => ({ request, query: { kind: 'catalog' } })) };
  });
  const started = host.start();
  await vi.advanceTimersByTimeAsync(10);
  // Every read is out before the first one's publication finishes.
  expect(publishing).toHaveLength(3);
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'publishReadResult').map(([, payload]) => payload))
    .toEqual(reads.map(request => expect.objectContaining({ request, status: 'ok', source })));
  expect(backend.mock.calls.filter(([path]) => path === '/catalog')).toHaveLength(3);
  // The sync's own source check, then one for its reads rather than one per read.
  expect(backend.mock.calls.filter(([path]) => path === '/sources')).toHaveLength(2);
  publishing.forEach(finish => finish());
  await started;
});

it('returns to normal polling after read publication fails', async () => {
  vi.useFakeTimers();
  const { host, helper } = readFixture();
  const normal = helper.request.getMockImplementation();
  if (!normal) throw new Error('Missing helper fixture.');
  helper.request.mockImplementation(async (operation, payload) => {
    if (operation === 'publishReadResult') throw new Error('Connection interrupted');
    return normal(operation, payload);
  });
  // The fast iCloud checks a phone read starts have their own tests; this one is about the turns.
  const turns = () => helper.request.mock.calls.filter(([operation]) => operation !== 'cloudCheck').length;
  await host.start();
  await vi.advanceTimersByTimeAsync(1_000);
  expect(turns()).toBe(2);
  await vi.advanceTimersByTimeAsync(19_000);
  expect(turns()).toBe(3);
});

it('defers pending read catch-up for a publication cooldown', async () => {
  vi.useFakeTimers();
  const { host, helper } = readFixture();
  const normal = helper.request.getMockImplementation();
  if (!normal) throw new Error('Missing helper fixture.');
  helper.request.mockImplementation(async (operation, payload) => operation === 'publishReadResult'
    ? { id, status: 'ok', retryAfterSeconds: 60.5 } : normal(operation, payload));
  const turns = () => helper.request.mock.calls.filter(([operation]) => operation !== 'cloudCheck').length;
  await host.start();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(turns()).toBe(2);
  // The cooldown holds the fast checks too.
  expect(helper.request.mock.calls.some(([operation]) => operation === 'cloudCheck')).toBe(false);
  // After it, the next look reads iCloud again, and brings back any read still waiting there.
  await vi.advanceTimersByTimeAsync(20_000);
  expect(turns()).toBe(2);
  expect(helper.request.mock.calls.some(([operation]) => operation === 'cloudCheck')).toBe(true);
});

it('publishes only the bounded selected read without consuming a durable action slot', async () => {
  const { host, helper, backend } = readFixture();
  await host.start();
  expect(backend).toHaveBeenCalledWith('/catalog');
  expect(backend.mock.calls.some(([path]) => path === '/requests')).toBe(false);
  const publication = helper.request.mock.calls.find(([operation]) => operation === 'publishReadResult')?.[1];
  expect(publication).toEqual({ state: paired, source, request: signed, status: 'ok', data: Buffer.from(JSON.stringify({ version: 1, generatedAt: 1, truncated: false,
    workspaces: [], circles: [], mac: { model: 'Mac Studio', version: '0.6.0' } })).toString('base64') });
});

it('invalidates a selected view only for the explicit local unavailable classification', async () => {
  const { host, helper, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async path => { if (path === '/catalog') throw new BackendHttpError('private database details', 409, 'COMPANION_READ_UNAVAILABLE'); return normal(path); });
  await host.start();
  expect(helper.request).toHaveBeenLastCalledWith('publishReadResult', { state: paired, source, request: signed, status: 'unavailable',
    message: 'This view is unavailable in its current Mac and repository scope.' });
});

it.each([new Error('private database details'), new BackendHttpError('Provider not found', 404),
  new BackendHttpError('Provider conflict', 409), new BackendHttpError('Service unavailable', 503),
  new BackendHttpError('Wrong classification', 500, 'COMPANION_READ_UNAVAILABLE')])('keeps generic read failures distinct from invalidated scope', async failure => {
  const { host, helper, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async path => { if (path === '/catalog') throw failure; return normal(path); });
  await host.start();
  expect(helper.request).toHaveBeenLastCalledWith('publishReadResult', { state: paired, source, request: signed, status: 'failed',
    message: 'This view could not be refreshed. The last received data may still be available.' });
});

it('treats malformed read data as a failed refresh without publishing the invalid content', async () => {
  const { host, helper, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async path => path === '/catalog' ? { private: 'invalid projection' } : normal(path));
  await host.start();
  expect(helper.request).toHaveBeenLastCalledWith('publishReadResult', { state: paired, source, request: signed, status: 'failed',
    message: 'This view could not be refreshed. The last received data may still be available.' });
});

it('drops a pending read response after access is disabled', async () => {
  const { host, helper, backend, calls } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let resolve!: (value: unknown) => void;
  backend.mockImplementation(async path => path === '/catalog' ? new Promise(done => { resolve = done; }) : normal(path));
  const started = host.start();
  await vi.waitFor(() => expect(backend).toHaveBeenCalledWith('/catalog'));
  const disabled = host.disable();
  await vi.waitFor(() => expect(calls).toContain('/disable'));
  resolve({ version: 1, generatedAt: 1, workspaces: [], circles: [], truncated: false });
  await Promise.all([started, disabled]);
  expect(helper.request.mock.calls.some(([operation]) => operation === 'publishReadResult')).toBe(false);
});


it('attention snapshot strips bodies and distinguishes result and decision source namespaces', () => {
  const id = '11111111-1111-4111-8111-111111111111';
  const taskID = '22222222-2222-4222-8222-222222222222';
  const result = { id, kind: 'result', workspaceID: 'workspace', taskID, turnID: id, decisionID: null,
    title: 'Result ready', occurredAt: 1000, revision: 0, status: 'available', expiresAt: 900000000, deadline: null, ask: null, body: 'private result' };
  const decision = { ...result, kind: 'decision', decisionID: id, status: 'pending', deadline: 301000, expiresAt: 301000 + 7 * 86400000, ask: 'question' };
  const snapshot = { version: 1, tasks: [], truncated: false, attention: [result, decision], attentionTruncated: true };
  const encoded = JSON.stringify(taskSnapshot(snapshot));
  expect(encoded).not.toContain('private result');
  expect(encoded).toContain('attentionTruncated');
  expect(() => taskSnapshot({ ...snapshot, attention: [decision, decision] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...decision, deadline: 302000 }] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...result, taskID: 'invalid' }] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...result, title: '🧭'.repeat(65) }] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...decision, ask: null }] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...decision, ask: 'Allow npm install?' }] })).toThrow();
  expect(() => taskSnapshot({ ...snapshot, attention: [{ ...result, ask: 'approval' }] })).toThrow();
});

it('attention snapshot carries the Home verdict only on a pending decision or a result', () => {
  const id = '11111111-1111-4111-8111-111111111111';
  const result = { id, kind: 'result', workspaceID: 'workspace', taskID: '22222222-2222-4222-8222-222222222222', turnID: id, decisionID: null,
    title: 'Result ready', occurredAt: 1000, revision: 0, status: 'available', expiresAt: 900000000, deadline: null, ask: null,
    verdict: 'Draft PR owner/repo#58 is ready: checks pass.' };
  const decision = { ...result, kind: 'decision', decisionID: id, status: 'pending', deadline: 301000, expiresAt: 301000 + 7 * 86400000, ask: 'approval',
    verdict: 'Claude wants to run the catalog tests.' };
  const snapshot = { version: 1, tasks: [], truncated: false, attention: [result, decision], attentionTruncated: false };
  expect((taskSnapshot(snapshot) as { attention: object[] }).attention.map(entry => (entry as { verdict?: string }).verdict))
    .toEqual([result.verdict, decision.verdict]);
  expect((taskSnapshot({ ...snapshot, attention: [{ ...result, verdict: null }] }) as { attention: object[] }).attention[0]).not.toHaveProperty('verdict');
  const resolved = { ...decision, status: 'resolved', revision: 2000, expiresAt: 2000 + 7 * 86400000, ask: null };
  for (const invalid of [{ ...result, verdict: ' ' }, { ...result, verdict: 'x'.repeat(401) }, { ...result, verdict: 7 }, resolved]) {
    expect(() => taskSnapshot({ ...snapshot, attention: [invalid] })).toThrow();
  }
});

it('attention snapshot carries when Home cleared a result, and only on a result', () => {
  const id = '11111111-1111-4111-8111-111111111111';
  const result = { id, kind: 'result', workspaceID: 'workspace', taskID: '22222222-2222-4222-8222-222222222222', turnID: id, decisionID: null,
    title: 'Result ready', occurredAt: 1000, revision: 0, status: 'available', expiresAt: 900000000, deadline: null, ask: null, clearedAt: 5000 };
  const snapshot = { version: 1, tasks: [], truncated: false, attention: [result], attentionTruncated: false };
  expect((taskSnapshot(snapshot) as { attention: object[] }).attention[0]).toHaveProperty('clearedAt', 5000);
  expect((taskSnapshot({ ...snapshot, attention: [{ ...result, clearedAt: undefined }] }) as { attention: object[] }).attention[0]).not.toHaveProperty('clearedAt');
  const decision = { ...result, kind: 'decision', decisionID: id, status: 'pending', deadline: 301000, expiresAt: 301000 + 7 * 86400000, ask: 'approval' };
  for (const invalid of [{ ...result, clearedAt: 999 }, { ...result, clearedAt: '5000' }, decision]) {
    expect(() => taskSnapshot({ ...snapshot, attention: [invalid] })).toThrow();
  }
});

it('attention snapshot carries a lone pending question only on a question decision', () => {
  const id = '11111111-1111-4111-8111-111111111111';
  const taskID = '22222222-2222-4222-8222-222222222222';
  const question = { id: '33333333-3333-4333-8333-333333333333', text: 'Which color?', options: ['Red', 'Blue'] };
  const decision = { id, kind: 'decision', workspaceID: 'workspace', taskID, turnID: id, decisionID: id, title: 'Question', occurredAt: 1000, revision: 0,
    status: 'pending', expiresAt: 301000 + 7 * 86400000, deadline: 301000, ask: 'question', question };
  const snapshot = { version: 1, tasks: [], truncated: false, attention: [decision], attentionTruncated: false };
  expect((taskSnapshot(snapshot) as { attention: unknown[] }).attention[0]).toMatchObject({ question });
  expect((taskSnapshot({ ...snapshot, attention: [{ ...decision, question: null }] }) as { attention: object[] }).attention[0]).not.toHaveProperty('question');
  for (const invalid of [{ ...decision, ask: 'approval' }, { ...decision, question: { ...question, options: ['Red', 'Red'] } },
    { ...decision, question: { ...question, options: Array.from({ length: 17 }, (_, index) => `Option ${index}`) } },
    { ...decision, question: { ...question, text: ' ' } }, { ...decision, question: { ...question, id: 'not an id' } }]) {
    expect(() => taskSnapshot({ ...snapshot, attention: [invalid] })).toThrow();
  }
});

it('attention snapshot carries a pending approval command only on an approval decision', () => {
  const id = '11111111-1111-4111-8111-111111111111';
  const taskID = '22222222-2222-4222-8222-222222222222';
  const approval = { command: 'npm install', repository: 'owner/repo', hosts: ['example.com'] };
  const decision = { id, kind: 'decision', workspaceID: 'workspace', taskID, turnID: id, decisionID: id, title: 'Approval', occurredAt: 1000, revision: 0,
    status: 'pending', expiresAt: 301000 + 7 * 86400000, deadline: 301000, ask: 'approval', approval };
  const snapshot = { version: 1, tasks: [], truncated: false, attention: [decision], attentionTruncated: false };
  expect((taskSnapshot(snapshot) as { attention: unknown[] }).attention[0]).toMatchObject({ approval });
  expect((taskSnapshot({ ...snapshot, attention: [{ ...decision, approval: { command: null, repository: null, hosts: [] } }] }) as { attention: unknown[] })
    .attention[0]).toMatchObject({ approval: { command: null, repository: null, hosts: [] } });
  expect((taskSnapshot({ ...snapshot, attention: [{ ...decision, approval: null }] }) as { attention: object[] }).attention[0]).not.toHaveProperty('approval');
  for (const invalid of [{ ...decision, ask: 'question' }, { ...decision, approval: { ...approval, command: ' ' } },
    { ...decision, approval: { ...approval, command: 'x'.repeat(2049) } }, { ...decision, approval: { ...approval, command: 7 } },
    { ...decision, approval: { ...approval, hosts: Array.from({ length: 33 }, (_, index) => `host${index}.example.com`) } },
    { ...decision, approval: { ...approval, hosts: 'example.com' } }, { ...decision, approval: { ...approval, repository: 'x'.repeat(257) } }]) {
    expect(() => taskSnapshot({ ...snapshot, attention: [invalid] })).toThrow();
  }
});

const deletion = { version: 1, macID: id, accountScope: state.accountScope, deletionID: requestID, source: { ...source, revision: 1 },
  kind: 'task', sourceID: phoneID, workspaceID: 'workspace', deletedAt: 1, issuedAt: 10, expiresAt: 10 + 30 * 86_400_000 };
const sourcePublication = { deletionID: requestID, revision: 1, issuedAt: deletion.issuedAt, expiresAt: deletion.expiresAt };
const pendingSources = { ...sources, current: deletion.source, pending: [deletion], checkpoint: null };
const confirmedSources = { ...sources, current: deletion.source, checkpoint: { ...sources.checkpoint, source: deletion.source,
  recent: [{ deletionID: requestID, revision: 1 }] } };

it('publishes and confirms deletion markers before capturing the snapshot source', async () => {
  const { host, helper, sourceRequest, backend, calls } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let confirmed = false;
  backend.mockImplementation(async (path, body) => {
    if (path === '/sources') { calls.push(path); return confirmed ? confirmedSources : pendingSources; }
    if (path === '/sources/ack') { calls.push(path); confirmed = true; return { acknowledged: 1 }; }
    return normal(path, body);
  });
  sourceRequest.mockImplementation(async () => ({ id, status: 'ok', publishedSources: confirmed ? [] : [sourcePublication] }));
  await host.start();
  expect(sourceRequest.mock.calls).toEqual([[{ state: paired, sources: pendingSources }], [{ state: paired, sources: confirmedSources }]]);
  expect(backend).toHaveBeenCalledWith('/sources/ack', { macID: id, accountScope: state.accountScope, publications: [sourcePublication] });
  expect(calls.indexOf('/sources/ack')).toBeLessThan(calls.indexOf('/snapshot'));
  expect(helper.request).toHaveBeenCalledWith('synchronize', { state: paired, source: deletion.source,
    snapshot: { version: 1, tasks: [], truncated: false, attention: [], attentionTruncated: false } });
});

it.each([
  { ...sources, checkpoint: null },
  { ...confirmedSources, current: { ...source, revision: 2 } },
  pendingSources,
])('continues commands and receipts while a source backlog prevents new display data', async feed => {
  const { host, helper, sourceRequest, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? feed : path === '/sources/ack' ? { acknowledged: 0 } : normal(path, body));
  sourceRequest.mockResolvedValue({ id, status: 'ok', publishedSources: [sourcePublication] });
  await host.start();
  expect(backend).not.toHaveBeenCalledWith('/snapshot');
  expect(helper.request).toHaveBeenCalledWith('synchronize', { state: paired });
  expect(backend).toHaveBeenCalledWith('/requests', signed);
  expect(backend).toHaveBeenCalledWith('/receipts/ack', { acknowledgements: [acknowledgement] });
});

it('does not fetch or publish a read while its source checkpoint is unavailable', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? { ...sources, checkpoint: null } : normal(path, body));
  await host.start();
  expect(backend).not.toHaveBeenCalledWith('/catalog');
  expect(helper.request.mock.calls.some(([operation]) => operation === 'publishReadResult')).toBe(false);
  await vi.advanceTimersByTimeAsync(1_000);
  expect(helper.request).toHaveBeenCalledOnce();
});

it('never acknowledges a mismatched marker lease or publishes a snapshot after it, and still delivers commands', async () => {
  const { host, sourceRequest, backend, view } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? pendingSources : normal(path, body));
  sourceRequest.mockResolvedValue({ id, status: 'ok', publishedSources: [{ ...sourcePublication, expiresAt: deletion.expiresAt + 1 }] });
  await host.start();
  expect(backend.mock.calls.some(([path]) => path === '/sources/ack' || path === '/snapshot')).toBe(false);
  expect(backend).toHaveBeenCalledWith('/requests', signed);
  expect(view()?.message).toBe('Task status could not be published. It will retry.');
});

it('stops the whole sync when the iCloud account changes while publishing sources', async () => {
  const { host, sourceRequest, backend, calls, view } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? pendingSources : normal(path, body));
  sourceRequest.mockRejectedValue(new HelperFailure('The iCloud account changed.', 'accountChanged'));
  await host.start();
  expect(calls).not.toContain('/requests');
  expect(calls).toContain('/disable');
  expect(view()?.message).toBe('The iCloud account changed. Enable iPhone access again and pair your phone.');
});

it('retries the same deletion lease after a lost acknowledgement', async () => {
  vi.useFakeTimers();
  const { host, sourceRequest, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let attempts = 0;
  backend.mockImplementation(async (path, body) => {
    if (path === '/sources') return attempts > 1 ? confirmedSources : pendingSources;
    if (path === '/sources/ack') { if (++attempts === 1) throw new Error('Acknowledgement lost'); return { acknowledged: 1 }; }
    return normal(path, body);
  });
  sourceRequest.mockImplementation(async () => ({ id, status: 'ok', publishedSources: attempts > 1 ? [] : [sourcePublication] }));
  await host.start();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(sourceRequest.mock.calls.slice(0, 2)).toEqual([[{ state: paired, sources: pendingSources }], [{ state: paired, sources: pendingSources }]]);
  expect(backend.mock.calls.filter(([path]) => path === '/sources/ack')).toEqual([
    ['/sources/ack', { macID: id, accountScope: state.accountScope, publications: [sourcePublication] }],
    ['/sources/ack', { macID: id, accountScope: state.accountScope, publications: [sourcePublication] }],
  ]);
  expect(backend).toHaveBeenCalledWith('/snapshot');
});

it('does not acknowledge a source publication that finishes after disable', async () => {
  const { host, sourceRequest, backend, helper, calls } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? pendingSources : normal(path, body));
  let finish!: (value: HelperReply) => void;
  sourceRequest.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const started = host.start();
  await vi.waitFor(() => expect(sourceRequest).toHaveBeenCalledOnce());
  const disabled = host.disable();
  await vi.waitFor(() => expect(calls).toContain('/disable'));
  finish({ id, status: 'ok', publishedSources: [sourcePublication] });
  await Promise.all([started, disabled]);
  expect(backend.mock.calls.some(([path]) => path === '/sources/ack' || path === '/snapshot')).toBe(false);
  expect(helper.request).toHaveBeenLastCalledWith('synchronize', { state: { ...paired, enabled: false, grants: [], revision: 2 } });
});

it('captures source before each read and never labels an older response with a later revision', async () => {
  const { host, helper, sourceRequest, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let changed = false;
  backend.mockImplementation(async (path, body) => {
    if (path === '/sources') return changed ? confirmedSources : sources;
    if (path === '/catalog') changed = true;
    return normal(path, body);
  });
  await host.start();
  expect(sourceRequest.mock.calls).toEqual([[{ state: paired, sources }], [{ state: paired, sources }]]);
  expect(helper.request).toHaveBeenLastCalledWith('publishReadResult', expect.objectContaining({ source }));
});

it('rechecks source after command processing before serving a read', async () => {
  const { host, helper, sourceRequest, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let changed = false;
  backend.mockImplementation(async (path, body) => {
    if (path === '/sources') return changed ? confirmedSources : sources;
    if (path === '/requests') { changed = true; return paired; }
    return normal(path, body);
  });
  helper.request.mockImplementation(async () => ({ id, status: 'ok', requests: [signed], readRequests: [{ request: signed, query: { kind: 'catalog' } }] }));
  await host.start();
  expect(sourceRequest.mock.calls).toEqual([[{ state: paired, sources }], [{ state: paired, sources: confirmedSources }]]);
  expect(helper.request).toHaveBeenLastCalledWith('publishReadResult', expect.objectContaining({ source: deletion.source }));
});


it('never bundles a raced checkpoint with a pending marker publication', async () => {
  const { host, sourceRequest, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/sources' ? { ...pendingSources, checkpoint: confirmedSources.checkpoint }
    : path === '/sources/ack' ? { acknowledged: 0 } : normal(path, body));
  sourceRequest.mockResolvedValue({ id, status: 'ok', publishedSources: [sourcePublication] });
  await host.start();
  expect(sourceRequest.mock.calls).toEqual([[{ state: paired, sources: pendingSources }]]);
  expect(backend).not.toHaveBeenCalledWith('/snapshot');
});

it('takes a link request at once, beside an iCloud cooldown, and sends its receipt to the linked phone before iCloud', async () => {
  const { host, helper, backend, calls } = commandFixture();
  helper.request.mockImplementation(async operation => {
    if (operation === 'synchronize') return { id, status: 'ok', requests: [], contentBytes: 0, retryAfterSeconds: 600 };
    if (operation === 'linkInbox') return { id, status: 'ok', requests: [signed], readRequests: [] };
    return { id, status: 'ok', publishedReceipts: [acknowledgement] };
  });
  await host.start();
  helper.request.mockClear();
  calls.length = 0;
  host.linkHint();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledWith('linkReceipts', { state: paired, receipts: [receipt] }));
  await vi.waitFor(() => expect(calls).toEqual(['/state', '/requests', '/receipts']));
  expect(backend).toHaveBeenCalledWith('/requests', signed);
  // The cooldown holds the iCloud turn that publishes the receipt; the link already delivered it.
  expect(helper.request.mock.calls.map(([operation]) => operation)).toEqual(['linkInbox', 'linkReceipts']);
});

it('sends a request that arrives by both the link and iCloud to the ledger as the same signed bytes, which it admits once', async () => {
  const { host, helper, backend } = commandFixture();
  helper.request.mockImplementation(async operation => operation === 'linkInbox' ? { id, status: 'ok', requests: [signed] }
    : operation === 'publishReceipts' ? { id, status: 'ok', publishedReceipts: [acknowledgement] } : { id, status: 'ok', requests: [signed], contentBytes: 0 });
  await host.start();
  host.linkHint();
  // The iCloud sync before it and the link turn; the receipt then goes to iCloud without another turn.
  await vi.waitFor(() => expect(backend.mock.calls.filter(([path]) => path === '/requests')).toEqual([['/requests', signed], ['/requests', signed]]));
  // Every receipt goes to the link first, then iCloud; the helper sends a receipt to the phone again only when it changes.
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'linkReceipts').length).toBeGreaterThanOrEqual(2);
});

it('answers a link read against the source iCloud already holds and leaves a newer source to the iCloud turn', async () => {
  const { host, helper, backend } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  helper.request.mockImplementation(async operation => operation === 'linkInbox'
    ? { id, status: 'ok', requests: [], readRequests: [{ request: signed, query: { kind: 'catalog' } }] } : { id, status: 'ok' });
  await host.start();
  helper.request.mockClear();
  host.linkHint();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledWith('linkReadResult', expect.objectContaining({ state: paired, request: signed, status: 'ok', source })));
  expect(helper.request.mock.calls.some(([operation]) => operation === 'publishReadResult')).toBe(false);
  backend.mockImplementation(async path => path === '/sources' ? { ...sources, current: { ...source, revision: 1 } } : normal(path));
  helper.request.mockClear();
  host.linkHint();
  await vi.waitFor(() => expect(helper.request).toHaveBeenCalledWith('synchronize', expect.anything()));
  expect(helper.request.mock.calls.some(([operation]) => operation === 'linkReadResult')).toBe(false);
});

it('answers a watched read again as its task changes: at once, at most every 250 ms, one run at a time, only when changed, until it ends', async () => {
  vi.useFakeTimers({ now: 1_800_000_000_000 });
  const { host, helper, backend, changes } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let workspaces: object[] = [];
  let held: Promise<void> | null = null;
  let reads = 0;
  backend.mockImplementation(async path => {
    if (path !== '/catalog') return normal(path);
    reads += 1;
    if (held !== null) await held;
    // The answer's own time moves on every read, which shows nothing new.
    return { version: 1, generatedAt: Date.now(), workspaces, circles: [], truncated: false };
  });
  const until = Date.now() + 120_000;
  helper.request.mockImplementation(async operation => operation === 'linkInbox'
    ? { id, status: 'ok', requests: [], readRequests: [], watchedReads: [{ request: signed, query: { kind: 'catalog' }, phoneID, until }] } : { id, status: 'ok' });
  const announce = announcer(changes);
  let version = 0;
  const taskChanged = () => announce({ version: ++version, tasks: version, requests: 0 });
  const sent = () => helper.request.mock.calls.filter(([operation]) => operation === 'linkReadResult').length;
  await host.start();
  await taskChanged();
  // A new watch runs at once, so its phone hears this Mac answers watches.
  host.linkHint();
  await vi.waitFor(() => expect(sent()).toBe(1));
  expect(helper.request).toHaveBeenCalledWith('linkReadResult', expect.objectContaining({ request: signed, status: 'ok', source }));
  // A task change runs it again; the same answer isn't sent.
  await vi.advanceTimersByTimeAsync(300);
  const before = reads;
  await taskChanged();
  await vi.advanceTimersByTimeAsync(300);
  expect([reads, sent()]).toEqual([before + 1, 1]);

  // Changes while a run is under way make one more run after it, not one each.
  let release!: () => void;
  held = new Promise(resolve => { release = resolve; });
  workspaces = [workspace];
  await taskChanged();
  await taskChanged();
  await taskChanged();
  expect(reads).toBe(before + 2);
  held = null;
  release();
  await vi.advanceTimersByTimeAsync(600);
  expect(reads).toBe(before + 3);
  expect(sent()).toBe(2);

  // Two minutes on, unrenewed, it ends.
  await vi.advanceTimersByTimeAsync(120_000);
  await taskChanged();
  await vi.advanceTimersByTimeAsync(600);
  expect(reads).toBe(before + 3);
});

it.each([['serverPhones', 3], ['linkedPhones', 21]])('sends a 30 KB page that changes every second to a phone in %s %i times in 20 seconds', async (route, times) => {
  vi.useFakeTimers({ now: 1_800_000_000_000 });
  const { host, helper, backend, changes } = readFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let step = 0;
  backend.mockImplementation(async path => path !== '/catalog' ? normal(path) : { version: 1, generatedAt: Date.now(), circles: [], truncated: false,
    workspaces: Array.from({ length: 15 }, (_, index) => ({ ...workspace, id: `workspace-${index}`, name: `${step} ${'x'.repeat(1_900)}` })) });
  const until = Date.now() + 120_000;
  helper.request.mockImplementation(async operation => operation === 'linkInbox' ? { id, status: 'ok', requests: [], readRequests: [], [route]: [phoneID],
    watchedReads: [{ request: signed, query: { kind: 'catalog' }, phoneID, until }] } : { id, status: 'ok' });
  const announce = announcer(changes);
  const sent = () => helper.request.mock.calls.filter(([operation]) => operation === 'linkReadResult').map(([, body]) => body as { status: string; data: string });
  await host.start();
  await announce({ version: 1, tasks: 1, requests: 0 });
  host.linkHint();
  await vi.waitFor(() => expect(sent().length).toBe(1));
  while (step < 20) {
    step += 1;
    await announce({ version: step + 1, tasks: step + 1, requests: 0 });
    await vi.advanceTimersByTimeAsync(980);
  }
  expect([sent().length, new Set(sent().map(answer => answer.status))]).toEqual([times, new Set(['ok'])]);

  // The page as it ends up still goes, once its turn comes.
  await vi.advanceTimersByTimeAsync(10_000);
  expect(Buffer.from(sent().at(-1)?.data ?? '', 'base64').toString()).toContain('"name":"20 x');
});

/** The backend's word on what changed, answered by the test one call at a time. */
function announcer(changes: ReturnType<typeof fixture>['changes']) {
  const answers: ((value: unknown) => void)[] = [];
  changes.mockImplementation(() => new Promise(resolve => { answers.push(resolve); }));
  return async (value: { version: number; tasks: number; requests: number }) => {
    for (let wait = 0; answers.length === 0 && wait < 50; wait += 1) await vi.advanceTimersByTimeAsync(1);
    answers.shift()?.(value);
    await vi.advanceTimersByTimeAsync(10);
  };
}

it('sends a request\'s receipt as soon as the backend says it changed, without a sync', async () => {
  vi.useFakeTimers();
  const { host, helper, changes } = commandFixture();
  const announce = announcer(changes);
  const count = (operation: HelperOperation) => helper.request.mock.calls.filter(([name]) => name === operation).length;
  await host.start();
  // The first answer is the backend's state as it stands; the next names what changed since.
  await announce({ version: 4, tasks: 3, requests: 4 });
  expect(changes).toHaveBeenLastCalledWith('/changes?after=4');
  const published = count('publishReceipts');
  await announce({ version: 5, tasks: 3, requests: 5 });
  expect(count('publishReceipts')).toBe(published + 1);
  expect(count('synchronize')).toBe(1);
});

it.each(['linkedPhones', 'serverPhones'])('sends a task change to a phone in %s at once and to iCloud ten seconds after the last save, and a new result at once', async (route) => {
  vi.useFakeTimers();
  const { host, helper, backend, changes } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  const task = { id, workspaceID: id, title: 'Check the build', repository: 'sample/project', kind: 'development', targetID: id,
    status: 'RUNNING', startedAt: 1, expiresAt: null, pullRequestNumber: null, agent: 'Claude' };
  const result = { id, kind: 'result', workspaceID: 'workspace', taskID: requestID, turnID: id, decisionID: null, title: 'Result ready',
    occurredAt: 1000, revision: 0, status: 'available', expiresAt: 900_000_000, deadline: null, ask: null };
  let tasks: object[] = [];
  let attention: object[] = [];
  backend.mockImplementation(async path => path === '/snapshot' ? { version: 1, tasks, truncated: false, attention, attentionTruncated: false }
    : path === '/receipts' ? { version: 1, receipts: [], truncated: false } : normal(path));
  helper.request.mockImplementation(async operation => operation === 'synchronize'
    ? { id, status: 'ok', requests: [], contentBytes: 0, [route]: [phoneID] } : { id, status: 'ok' });
  const announce = announcer(changes);
  let version = 0;
  const taskChanged = () => announce({ version: ++version, tasks: version, requests: 0 });
  const count = (operation: HelperOperation) => helper.request.mock.calls.filter(([name]) => name === operation).length;
  await host.start();
  // The sync just published this status, so the first answer sends nothing.
  await taskChanged();
  expect([count('linkStatus'), count('publishStatus')]).toEqual([0, 0]);
  // A new step: the phone on the link or the server has it now, and iCloud once ten seconds have passed since the sync's save.
  tasks = [task];
  await vi.advanceTimersByTimeAsync(2_000);
  await taskChanged();
  expect([count('linkStatus'), count('publishStatus')]).toEqual([1, 0]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(count('publishStatus')).toBe(1);
  // A new result goes to iCloud at once, since its alert is saved with it.
  attention = [result];
  await vi.advanceTimersByTimeAsync(2_000);
  await taskChanged();
  expect(count('publishStatus')).toBe(2);
  expect(count('synchronize')).toBe(1);
});

it('sends a followed task\'s activity its phase at once, its step count once 30 seconds have passed, and one end', async () => {
  vi.useFakeTimers({ now: 1_800_000_000_000 });
  const { host, helper, backend, changes } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  const activityID = '55555555-5555-4555-8555-555555555555';
  const taskID = '66666666-6666-4666-8666-666666666666';
  let status = 'RUNNING';
  let steps = 3;
  let reads = 0;
  const task = () => ({ id: taskID, workspaceID: 'workspace', title: 'Check the build', repository: 'sample/project', kind: 'TASK', targetID: taskID,
    status, startedAt: 1000, expiresAt: null, pullRequestNumber: null, agent: 'Claude' });
  backend.mockImplementation(async path => {
    if (path === '/snapshot') return { version: 1, tasks: [task()], truncated: false, attention: [], attentionTruncated: false };
    if (path === `/read/workspaces/workspace/tasks/${taskID}/turns`) {
      reads += 1;
      return { turns: [{ stepCount: 1 }, { stepCount: steps }] };
    }
    if (path === '/receipts') return { version: 1, receipts: [], truncated: false };
    return normal(path);
  });
  const follow = { phoneID, macID: id, activityID, taskID, issuedAt: Date.now(), expiresAt: Date.now() + 3_600_000 };
  helper.request.mockImplementation(async operation => operation === 'synchronize'
    ? { id, status: 'ok', requests: [], contentBytes: 0, serverPhones: [phoneID], activityFollows: [follow] } : { id, status: 'ok' });
  const announce = announcer(changes);
  let version = 0;
  const taskChanged = () => announce({ version: ++version, tasks: version, requests: 0 });
  const updates = () => helper.request.mock.calls.filter(([operation]) => operation === 'activityUpdates').flatMap(([, payload]) =>
    (payload as { updates: { phoneID: string; activityID: string; state: object; priority: string }[] }).updates
      .map(update => ({ ...update.state, priority: update.priority, to: `${update.phoneID}/${update.activityID}` })));
  const to = `${phoneID}/${activityID}`;
  await host.start();
  // A new follow gets its first state at once, at high priority.
  await vi.waitFor(() => expect(updates()).toEqual([{ phase: 'working', steps: 3, startedAt: 1000, priority: 'high', to }]));

  // Steps within 30 seconds wait, with no read of the task; the newest goes once they're over, at low priority.
  const before = reads;
  steps = 5;
  await vi.advanceTimersByTimeAsync(5_000);
  await taskChanged();
  steps = 7;
  await vi.advanceTimersByTimeAsync(5_000);
  await taskChanged();
  expect([updates().length, reads]).toEqual([1, before]);
  await vi.advanceTimersByTimeAsync(25_000);
  expect(updates().at(-1)).toEqual({ phase: 'working', steps: 7, startedAt: 1000, priority: 'low', to });
  expect(reads).toBe(before + 1);

  // A new phase goes at once, at high priority.
  status = 'WAITING';
  await vi.advanceTimersByTimeAsync(2_000);
  await taskChanged();
  expect(updates().at(-1)).toEqual({ phase: 'needsYou', steps: 7, startedAt: 1000, priority: 'high', to });

  // Done ends it, once, with the turn's final count: a later turn of the same task sends nothing.
  status = 'COMPLETED';
  steps = 9;
  await vi.advanceTimersByTimeAsync(2_000);
  await taskChanged();
  expect(updates().at(-1)).toEqual({ phase: 'done', steps: 9, startedAt: 1000, priority: 'high', to });
  const sent = updates().length;
  status = 'RUNNING';
  await vi.advanceTimersByTimeAsync(40_000);
  await taskChanged();
  await vi.advanceTimersByTimeAsync(40_000);
  expect(updates()).toHaveLength(sent);
});

it('reads only well-formed activity follows and maps task status as the phone does', () => {
  const follow = { phoneID, activityID: id, taskID: 'task-41', expiresAt: 2_000 };
  expect(activityFollows([{ ...follow, macID: id, issuedAt: 1_000 }])).toEqual([follow]);
  for (const bad of [{ ...follow, taskID: '' }, { ...follow, activityID: 'activity' }, { ...follow, expiresAt: 1.5 }]) {
    expect(() => activityFollows([bad])).toThrow();
  }
  expect(['RUNNING', 'WAITING', 'BLOCKED', 'COMPLETED', 'FAILED', 'STOPPED'].map(activityPhase))
    .toEqual(['working', 'needsYou', 'needsYou', 'done', 'failed', 'stopped']);
});

it('saves fresh status at once when a phone opens the app, and looks at the inbox every 5 seconds while it stays open', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  const task = { id, workspaceID: id, title: 'Check the build', repository: 'sample/project', kind: 'development', targetID: id,
    status: 'RUNNING', startedAt: 1, expiresAt: null, pullRequestNumber: null, agent: 'Claude' };
  let tasks: object[] = [];
  backend.mockImplementation(async path => path === '/snapshot' ? { version: 1, tasks, truncated: false, attention: [], attentionTruncated: false }
    : path === '/receipts' ? { version: 1, receipts: [], truncated: false } : normal(path));
  let sessions = 0;
  helper.request.mockImplementation(async operation => operation === 'synchronize' ? { id, status: 'ok', requests: [], contentBytes: 0 }
    : operation === 'cloudCheck' ? { id, status: 'ok', changed: false, sessions } : { id, status: 'ok' });
  const count = (operation: HelperOperation) => helper.request.mock.calls.filter(([name]) => name === operation).length;
  await host.start();
  // Status changed while no app was open: nothing goes to iCloud for it yet.
  tasks = [task];
  await vi.advanceTimersByTimeAsync(20_000);
  expect([count('cloudCheck'), count('publishStatus')]).toEqual([1, 0]);
  // The phone opened the app: its mark brings the status at once, and looks come every 5 seconds.
  sessions = 1;
  await vi.advanceTimersByTimeAsync(21_000);
  expect([count('cloudCheck'), count('publishStatus')]).toEqual([2, 1]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(count('cloudCheck')).toBe(4);
});

it('shows which phone is on the link or the server and when each last reached this Mac, saving the time at most once a minute', async () => {
  vi.useFakeTimers({ now: 1_800_000_000_000 });
  const { host, helper, backend, view } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  backend.mockImplementation(async (path, body) => path === '/phones' ? [{ grantID, pairedAt: 1_700_000_000_000, reachedAt: 1_799_000_000_000 }]
    : path === '/phones/reached' ? [] : normal(path, body));
  let reply: object = { linkedPhones: [phoneID.toUpperCase()], reachedPhones: [], localNetworkDenied: true };
  helper.request.mockImplementation(async operation => operation === 'synchronize' ? { id, status: 'ok', requests: [], contentBytes: 0, ...reply } : { id, status: 'ok' });
  await host.start();
  expect(view()?.phones).toEqual([{ grantID, name: 'My iPhone', pairedAt: 1_700_000_000_000, reachedAt: 1_800_000_000_000, linked: true, onServer: false }]);
  expect(view()?.localNetworkDenied).toBe(true);
  expect(backend).toHaveBeenCalledWith('/phones/reached', { grantID, reachedAt: 1_800_000_000_000 });
  backend.mockClear();
  reply = { linkedPhones: [], reachedPhones: [phoneID], localNetworkDenied: false };
  await vi.advanceTimersByTimeAsync(20_000);
  expect(view()?.phones[0]).toMatchObject({ reachedAt: 1_800_000_020_000, linked: false });
  expect(view()?.localNetworkDenied).toBe(false);
  expect(backend.mock.calls.some(([path]) => path === '/phones/reached')).toBe(false);
  reply = { linkedPhones: [], reachedPhones: [], localNetworkDenied: false };
  await vi.advanceTimersByTimeAsync(60_000);
  expect(view()?.phones[0]).toMatchObject({ reachedAt: 1_800_000_020_000 });
  // A phone on the server is reached too.
  reply = { linkedPhones: [], reachedPhones: [], serverPhones: [phoneID.toUpperCase()], localNetworkDenied: false };
  await vi.advanceTimersByTimeAsync(20_000);
  expect(view()?.phones[0]).toMatchObject({ linked: false, onServer: true });
  expect(view()?.phones[0].reachedAt).toBeGreaterThan(1_800_000_060_000);
});

it.each([
  ['loses this Mac too', 1_700_000_000_000, true], ['with no pairing time known loses it as well', null, true],
  ['paired again since is let back in on the server', 1_700_000_000_002, false],
])('a phone taken off the server account %s', async (_words, pairedAt, ends) => {
  vi.useFakeTimers({ now: 1_800_000_000_000 });
  const { host, helper, backend, view } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let removed: object[] = [{ phoneID: phoneID.toUpperCase(), removedAt: 1_700_000_000_001 }];
  backend.mockImplementation(async (path, body) => {
    if (path === '/revoke') removed = [];
    return path === '/phones' ? [{ grantID, pairedAt, reachedAt: null }]
      : path === '/revoke' ? { ...paired, grants: [], revision: 2 } : normal(path, body);
  });
  helper.request.mockImplementation(async (operation, payload) => {
    if (operation === 'serverDecide' && (payload as { choice: string }).choice === 'readmit') removed = [];
    return operation === 'synchronize' ? { id, status: 'ok', requests: [], contentBytes: 0, removedPhones: removed } : { id, status: 'ok' };
  });
  await host.start();
  await vi.advanceTimersByTimeAsync(20_000);
  expect(backend.mock.calls.filter(([path]) => path === '/revoke')).toEqual(ends ? [['/revoke', { grantID }]] : []);
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'serverDecide')).toEqual(ends ? [] : [['serverDecide', { deviceID: phoneID, choice: 'readmit' }]]);
  expect(view()?.phones).toHaveLength(ends ? 0 : 1);
});

it('names a paired phone on this Mac, showing that name in place of the one in its grant', async () => {
  const { host, backend, view } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let saved: string | null = null;
  backend.mockImplementation(async (path, body) => {
    if (path === '/phones/name') saved = (body as { name: string }).name;
    return path === '/phones' || path === '/phones/name' ? [{ grantID, pairedAt: null, reachedAt: null, name: saved }] : normal(path, body);
  });
  await host.read();
  expect(view()?.phones[0]?.name).toBe('My iPhone');
  await host.renamePhone(grantID, 'Work iPhone');
  expect(backend).toHaveBeenCalledWith('/phones/name', { grantID, name: 'Work iPhone' });
  expect(view()?.phones[0]?.name).toBe('Work iPhone');
  for (const name of ['', ' Work iPhone', 'Work\u200diPhone']) expect(() => host.renamePhone(grantID, name)).toThrow('Choose an iPhone name');
});

it('takes a burst of link requests turn after turn until the helper has none left', async () => {
  const { host, helper, backend } = commandFixture();
  const waiting = [signed, signed, signed, signed, signed];
  helper.request.mockImplementation(async operation => {
    if (operation === 'linkInbox') {
      const requests = waiting.splice(0, 2);
      return { id, status: 'ok', requests, readRequests: [], moreChanges: waiting.length > 0 };
    }
    return operation === 'publishReceipts' ? { id, status: 'ok', publishedReceipts: [acknowledgement] } : { id, status: 'ok', requests: [], contentBytes: 0 };
  });
  await host.start();
  backend.mockClear();
  host.linkHint();
  await vi.waitFor(() => expect(helper.request.mock.calls.filter(([operation]) => operation === 'linkInbox').length).toBe(3));
  await vi.waitFor(() => expect(backend.mock.calls.filter(([path]) => path === '/requests').length).toBeGreaterThanOrEqual(5));
});

it('runs iCloud turns back to back while requests wait past a turn, and stops when the Mac refuses one', async () => {
  vi.useFakeTimers();
  const { host, helper, backend } = commandFixture();
  const normal = backend.getMockImplementation();
  if (!normal) throw new Error('Missing backend fixture.');
  let waiting = 3;
  helper.request.mockImplementation(async operation => {
    if (operation === 'publishReceipts') return { id, status: 'ok', publishedReceipts: [acknowledgement] };
    if (operation !== 'synchronize') return { id, status: 'ok' };
    waiting -= 1;
    return { id, status: 'ok', requests: [signed], contentBytes: 0, moreChanges: waiting > 0 };
  });
  const syncs = () => helper.request.mock.calls.filter(([operation]) => operation === 'synchronize').length;
  await host.start();
  await vi.advanceTimersByTimeAsync(10);
  expect(syncs()).toBe(3);
  // A request the backend refuses ends the run of turns rather than retrying it in a loop; the 20-second look comes back to it.
  waiting = 5;
  backend.mockImplementation(async path => {
    if (path === '/requests') throw new Error('The Mac is busy.');
    return normal(path);
  });
  await vi.advanceTimersByTimeAsync(20_000);
  expect(syncs()).toBe(3);
  expect(helper.request.mock.calls.filter(([operation]) => operation === 'cloudCheck').length).toBeGreaterThanOrEqual(1);
  await vi.advanceTimersByTimeAsync(1_000);
  expect(syncs()).toBe(3);
});

it('after an hour without phone activity, looks at iCloud once a minute until the app opens or the Mac wakes', async () => {
  vi.useFakeTimers();
  const { host, helper } = commandFixture();
  helper.request.mockImplementation(async operation => operation === 'publishReceipts'
    ? { id, status: 'ok', publishedReceipts: [acknowledgement] } : { id, status: 'ok', requests: [], contentBytes: 0 });
  // A paired Mac's 20-second look is a check of the change feed; a full sync comes every ten minutes or when asked for.
  const syncs = () => helper.request.mock.calls.filter(([operation]) => operation === 'synchronize' || operation === 'cloudCheck').length;
  await host.start();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(syncs()).toBe(4);
  await vi.advanceTimersByTimeAsync(3_600_000);
  const quiet = syncs();
  await vi.advanceTimersByTimeAsync(120_000);
  expect(syncs() - quiet).toBe(2);
  host.refreshHint();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(syncs() - quiet).toBe(6);
});

it('reads a pairing every 2 seconds while its code waits for a phone, even after an idle hour, until a claim is here or the code expires', async () => {
  vi.useFakeTimers();
  const { host, backend, helper, view } = fixture();
  const claim = { claimID: requestID, phoneName: 'My iPhone', phonePublicKey: 'YQ==' };
  const claimed = { payload: Buffer.from(JSON.stringify(claim)).toString('base64'), signature: 'YQ==', authenticationCode: 'YQ==' };
  // The first phone: no grant yet. Only a turn reads a pairing's records, by name.
  let current: CompanionState = state;
  let claimArrives = false;
  backend.mockImplementation(async (path: string, body?: object) => {
    if (path === '/invitation') current = { ...current, revision: current.revision + 1, invitation: body as CompanionState['invitation'], pendingClaim: null };
    if (path === '/claim') current = { ...current, revision: current.revision + 1, pendingClaim: body as CompanionState['pendingClaim'] };
    return current;
  });
  helper.request.mockImplementation(async operation => operation === 'createInvitation'
    ? { id, status: 'ok', invitation: { invitationID: requestID, issuedAt: Date.now(), expiresAt: Date.now() + 60_000, code: '123456' } }
    : { id, status: 'ok', contentBytes: 0, ...(operation === 'synchronize' && claimArrives ? { claim: claimed } : {}) });
  const syncs = () => helper.request.mock.calls.filter(([operation]) => operation === 'synchronize').length;
  await host.start();
  // An hour without a phone: the Mac's turns come once a minute.
  await vi.advanceTimersByTimeAsync(3_700_000);
  await host.invite();
  let opened = syncs();
  await vi.advanceTimersByTimeAsync(10_000);
  expect(syncs() - opened).toBe(5);
  // The phone's claim: the Mac asks the user to approve it, and its turns go back to the idle pace.
  claimArrives = true;
  await vi.advanceTimersByTimeAsync(2_000);
  claimArrives = false;
  expect(view()?.pendingPhone?.name).toBe('My iPhone');
  opened = syncs();
  await vi.advanceTimersByTimeAsync(30_000);
  expect(syncs() - opened).toBe(0);
  // A new code no phone takes: the fast reads end when it expires.
  await host.invite();
  opened = syncs();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(syncs() - opened).toBe(29);
  opened = syncs();
  await vi.advanceTimersByTimeAsync(30_000);
  expect(syncs() - opened).toBe(0);
});

describe('fast iCloud checks while the phone is active', () => {
  function quickFixture(check: () => HelperReply, requests: () => unknown[]) {
    const base = commandFixture();
    base.helper.request.mockImplementation(async operation => {
      if (operation === 'synchronize') return { id, status: 'ok', requests: requests(), contentBytes: 0 };
      if (operation === 'cloudCheck') return check();
      return { id, status: 'ok', publishedReceipts: [acknowledgement] };
    });
    const count = (operation: HelperOperation) => base.helper.request.mock.calls.filter(([name]) => name === operation).length;
    return { ...base, count };
  }

  it('checks every 5 seconds after the phone saved something, takes new phone work in the check, and drops to 20 seconds after 2 quiet minutes', async () => {
    vi.useFakeTimers();
    let first = true;
    let changed = false;
    const { host, backend, count } = quickFixture(() => ({ id, status: 'ok', changed, requests: changed ? [signed] : [] }), () => {
      const requests = first ? [signed] : [];
      first = false;
      return requests;
    });
    await host.start();
    await vi.advanceTimersByTimeAsync(15_000);
    expect(count('cloudCheck')).toBe(3);
    expect(count('synchronize')).toBe(1);
    // A check that finds phone work hands it to the Mac itself, with no full sync.
    await vi.advanceTimersByTimeAsync(6_000);
    changed = true;
    await vi.advanceTimersByTimeAsync(5_000);
    expect(count('synchronize')).toBe(1);
    expect(backend.mock.calls.filter(([path]) => path === '/requests').length).toBeGreaterThanOrEqual(2);
    changed = false;
    await vi.advanceTimersByTimeAsync(3 * 60_000);
    const checks = count('cloudCheck');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(count('cloudCheck') - checks).toBe(3);
  });

  it('looks every 30 seconds while pushes announce the phone work, and every 5 again once a look finds work no push did', async () => {
    vi.useFakeTimers();
    let changed = false;
    const { host, count } = quickFixture(() => ({ id, status: 'ok', changed, requests: changed ? [signed] : [] }), () => [signed]);
    await host.start();
    await vi.advanceTimersByTimeAsync(12_000);
    expect(count('cloudCheck')).toBe(2);
    // A push announces phone work, and the look it starts finds it.
    changed = true;
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(3_000);
    changed = false;
    let checks = count('cloudCheck');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(count('cloudCheck') - checks).toBe(2);
    // A timed look finds work no push announced: pushes aren't arriving, so looks are fast again.
    changed = true;
    await vi.advanceTimersByTimeAsync(30_000);
    changed = false;
    checks = count('cloudCheck');
    await vi.advanceTimersByTimeAsync(20_000);
    expect(count('cloudCheck') - checks).toBe(4);
  });

  it('spreads its looks by up to a fifth of their interval', async () => {
    vi.useFakeTimers();
    const { host, helper } = commandFixture(() => 0.99);
    helper.request.mockImplementation(async operation => operation === 'publishReceipts'
      ? { id, status: 'ok', publishedReceipts: [acknowledgement] } : { id, status: 'ok', requests: [], contentBytes: 0 });
    const looks = () => helper.request.mock.calls.filter(([operation]) => operation === 'cloudCheck').length;
    await host.start();
    // 20 seconds plus up to a fifth: this look comes after 23.96 seconds, not at 20.
    await vi.advanceTimersByTimeAsync(23_000);
    expect(looks()).toBe(0);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(looks()).toBe(1);
  });

  it('stops the fast checks for the rest of the window once iCloud asks the Mac to slow down', async () => {
    vi.useFakeTimers();
    const { host, count } = quickFixture(() => ({ id, status: 'ok', retryAfterSeconds: 1 }), () => [signed]);
    await host.start();
    await vi.advanceTimersByTimeAsync(100_000);
    // One fast check, then a look every 20 seconds after it, at 25, 45, 65 and 85, not one every 5 seconds.
    expect(count('cloudCheck')).toBe(5);
  });

  it.each(['linkedPhones', 'serverPhones'])('skips the fast checks while the phone is in %s, and checks again once it is not', async (route) => {
    vi.useFakeTimers();
    let linked = true;
    const { host, helper, count } = quickFixture(() => ({ id, status: 'ok', changed: false }), () => [signed]);
    const answer = helper.request.getMockImplementation();
    if (!answer) throw new Error('Missing helper fixture.');
    helper.request.mockImplementation(async (operation, body) => operation === 'synchronize' || operation === 'linkInbox'
      ? { ...await answer(operation, body), [route]: linked ? [phoneID] : [] } : answer(operation, body));
    await host.start();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(count('cloudCheck')).toBe(0);
    // The phone leaving tells the Mac, as the helper's link hint does.
    linked = false;
    host.linkHint();
    await vi.advanceTimersByTimeAsync(31_000);
    expect(count('cloudCheck')).toBeGreaterThanOrEqual(1);
  });

  it('runs no fast checks with iPhone access off', async () => {
    vi.useFakeTimers();
    const { host, count } = quickFixture(() => ({ id, status: 'ok', changed: false }), () => [signed]);
    await host.start();
    await vi.advanceTimersByTimeAsync(6_000);
    expect(count('cloudCheck')).toBe(1);
    await host.disable();
    const checks = count('cloudCheck');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(count('cloudCheck')).toBe(checks);
  });
});

describe('iCloud pushes', () => {
  /** A paired Mac whose helper answers each iCloud check with `check()`; `count` is how often an operation was asked for. */
  function pushFixture(check: () => HelperReply = () => ({ id, status: 'ok', changed: false })) {
    const base = catchUpFixture();
    base.helper.request.mockImplementation(async operation => operation === 'cloudCheck' ? check() : { id, status: 'ok', contentBytes: 0 });
    const count = (operation: HelperOperation) => base.helper.request.mock.calls.filter(([name]) => name === operation).length;
    return { ...base, count };
  }

  it('checks iCloud at once, saving nothing, and takes the phone work it finds without a full sync', async () => {
    vi.useFakeTimers();
    let changed = false;
    const { host, helper, sourceRequest, backend, count } = pushFixture(() => ({ id, status: 'ok', changed }));
    await host.start();
    await vi.advanceTimersByTimeAsync(6_000);
    for (const mock of [helper.request, sourceRequest, backend]) mock.mockClear();
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(1_000);
    // The check only reads the change feed: no status, marker, receipt or check-in goes out, so it can't cause another push.
    expect(helper.request.mock.calls).toEqual([['cloudCheck', { state: paired }]]);
    expect(sourceRequest).not.toHaveBeenCalled();
    expect(backend).not.toHaveBeenCalled();
    changed = true;
    await vi.advanceTimersByTimeAsync(6_000);
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(1_000);
    // The check brought the work back, and its receipts went out from there.
    expect([count('cloudCheck'), count('synchronize')]).toEqual([2, 0]);
    expect(backend).toHaveBeenCalledWith('/receipts');
  });

  it('holds pushes that come within 5 seconds of a check, then handles them together', async () => {
    vi.useFakeTimers();
    const { host, count } = pushFixture();
    await host.start();
    for (let second = 0; second < 4; second += 1) {
      // Two at a time, as when iCloud keeps both subscriptions and sends a push for each.
      host.cloudHint();
      host.cloudHint();
      await vi.advanceTimersByTimeAsync(1_000);
    }
    await vi.advanceTimersByTimeAsync(999);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([0, 1]);
    await vi.advanceTimersByTimeAsync(1);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([1, 1]);
    // The same limit follows a check that a push started, and nothing is left over once it has run.
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(4_999);
    expect(count('cloudCheck')).toBe(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(count('cloudCheck')).toBe(2);
    await vi.advanceTimersByTimeAsync(9_000);
    expect(count('cloudCheck')).toBe(2);
  });

  it('leaves a waiting push to a look that starts first', async () => {
    vi.useFakeTimers();
    const { host, count } = pushFixture();
    await host.start();
    await vi.advanceTimersByTimeAsync(16_000);
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(2_000);
    host.cloudHint();
    expect([count('cloudCheck'), count('synchronize')]).toEqual([1, 1]);
    // The 20-second look reads the change feed for the waiting push, so no third look follows.
    await vi.advanceTimersByTimeAsync(10_000);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([2, 1]);
  });

  it('checks again for a push that comes while a turn or a check runs', async () => {
    vi.useFakeTimers();
    const { host, helper, count } = pushFixture();
    const answers: ((reply: HelperReply) => void)[] = [];
    helper.request.mockImplementation(() => new Promise(resolve => { answers.push(resolve); }));
    const started = host.start();
    await vi.advanceTimersByTimeAsync(10_000);
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(1_000);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([0, 1]);
    answers[0]?.({ id, status: 'ok' });
    await started;
    await vi.advanceTimersByTimeAsync(4_999);
    expect(count('cloudCheck')).toBe(0);
    await vi.advanceTimersByTimeAsync(1);
    expect(count('cloudCheck')).toBe(1);
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(1_000);
    answers[1]?.({ id, status: 'ok', changed: false });
    await vi.advanceTimersByTimeAsync(5_000);
    // The 20-second turn started while that check still ran, so it read the change feed for the second push.
    expect(count('cloudCheck') + count('synchronize')).toBe(3);
  });

  it('asks iCloud nothing during a delay it asked for, then handles the pushes together', async () => {
    vi.useFakeTimers();
    let limited = true;
    const { host, count } = pushFixture(() => limited ? { id, status: 'ok', retryAfterSeconds: 7.5 } : { id, status: 'ok', changed: false });
    await host.start();
    await vi.advanceTimersByTimeAsync(6_000);
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(0);
    expect(count('cloudCheck')).toBe(1);
    limited = false;
    for (let second = 0; second < 7; second += 1) {
      host.cloudHint();
      await vi.advanceTimersByTimeAsync(1_000);
    }
    expect([count('cloudCheck'), count('synchronize')]).toEqual([1, 1]);
    await vi.advanceTimersByTimeAsync(1_000);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([2, 1]);
  });

  it('leaves pushes to the 20-second look until the fast checks iCloud slowed down are over', async () => {
    vi.useFakeTimers();
    const { host, helper, count } = pushFixture();
    let work = true;
    helper.request.mockImplementation(async operation => {
      if (operation === 'cloudCheck') return { id, status: 'ok', retryAfterSeconds: 1 };
      const requests = work && operation === 'synchronize' ? [signed] : [];
      work = false;
      return { id, status: 'ok', requests, contentBytes: 0 };
    });
    await host.start();
    await vi.advanceTimersByTimeAsync(5_000);
    expect(count('cloudCheck')).toBe(1);
    for (let second = 0; second < 110; second += 1) {
      host.cloudHint();
      await vi.advanceTimersByTimeAsync(1_000);
    }
    // One fast check, then only the looks at 20, 40, 60, 80 and 100 seconds: none of the 110 pushes started another.
    expect([count('cloudCheck'), count('synchronize')]).toEqual([6, 1]);
  });

  it('keeps a quiet Mac at two iCloud calls a minute at most when a push brings it no work, as a late one or another phone\'s does', async () => {
    vi.useFakeTimers();
    const { host, count } = pushFixture();
    await host.start();
    await vi.advanceTimersByTimeAsync(3_660_000);
    const calls = () => count('cloudCheck') + count('synchronize');
    const quiet = calls();
    for (let minute = 0; minute < 10; minute += 1) {
      host.cloudHint();
      await vi.advanceTimersByTimeAsync(60_000);
    }
    // The minute's own look and the push's, which waits 5 seconds after it in case the push came after the look began.
    expect(calls() - quiet).toBeGreaterThanOrEqual(10);
    expect(calls() - quiet).toBeLessThanOrEqual(20);
  });

  it('never lets two Macs that wake each other keep going', async () => {
    vi.useFakeTimers();
    const macs = [pushFixture(), pushFixture()];
    macs.forEach((mac, index) => mac.helper.request.mockImplementation(async operation => {
      await new Promise(resolve => setTimeout(resolve, 100));
      // Every turn saves a changed status, which iCloud tells the other Mac about.
      if (operation === 'synchronize') macs[1 - index]?.host.cloudHint();
      return { id, status: 'ok', changed: false };
    }));
    const started = Promise.all(macs.map(mac => mac.host.start()));
    await vi.advanceTimersByTimeAsync(59_000);
    await started;
    // Each Mac's one sync woke the other once; the rest are the looks at 20 and 40 seconds.
    for (const mac of macs) {
      expect(mac.count('synchronize')).toBe(1);
      expect(mac.count('cloudCheck')).toBeLessThanOrEqual(3);
    }
  });

  it('ignores pushes before startup, with no paired phone, with access off and after shutdown', async () => {
    vi.useFakeTimers();
    const unpaired = pushFixture();
    unpaired.backend.mockImplementation(async () => state);
    await unpaired.host.start();
    await vi.advanceTimersByTimeAsync(6_000);
    unpaired.host.cloudHint();
    const { host, backend, helper, count } = pushFixture();
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(backend).not.toHaveBeenCalled();
    await host.start();
    await vi.advanceTimersByTimeAsync(6_000);
    expect([count('cloudCheck'), count('synchronize')]).toEqual([0, 1]);
    expect([unpaired.count('cloudCheck'), unpaired.count('synchronize')]).toEqual([0, 1]);
    host.cloudHint();
    await host.disable();
    const asked = helper.request.mock.calls.length;
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(7_000);
    host.stop();
    host.cloudHint();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(helper.request).toHaveBeenCalledTimes(asked);
  });
});
