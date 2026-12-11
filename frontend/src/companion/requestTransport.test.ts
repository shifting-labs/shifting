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
import { expect, it } from 'vitest';
import { publishedReceipts, requestReceipts, signedRequests } from './requestTransport';
import type { CompanionState } from './contracts';

const macID = '11111111-1111-4111-8111-111111111111';
const phoneID = '22222222-2222-4222-8222-222222222222';
const grantID = '33333333-3333-4333-8333-333333333333';
const requestID = '44444444-4444-4444-8444-444444444444';
const state: CompanionState = { version: 1, enabled: true, macID, accountScope: 'a'.repeat(64), macName: 'Mac', macPublicKey: 'YQ==', revision: 1,
  invitation: null, pendingClaim: null, grants: [{ version: 1, grantID, claimID: requestID, phoneID, phoneName: 'iPhone', phonePublicKey: 'YQ==', macID,
    accountScope: 'a'.repeat(64), macName: 'Mac', macPublicKey: 'YQ==', issuedAt: 1, expiresAt: 1000, revision: 1, status: 'active' }], flow: null };
const receipt = { version: 1, requestID, grantID, phoneID, macID, accountScope: state.accountScope, wireHash: 'b'.repeat(64), requestExpiresAt: 1000,
  revision: 1, status: 'completed', protectedOutcome: false, message: 'Task started', acceptedAt: 1, updatedAt: 2, expiresAt: 2000,
  result: { kind: 'task', id: 'task-1', workspaceID: 'workspace-1' } };
const feed = (receipts: object[]) => ({ version: 1, receipts, truncated: false });

it('bounds signed requests before decoding and keeps only the exact signed bytes', () => {
  expect(signedRequests([{ payload: 'YQ==', signature: 'YQ==', token: 'private' }])).toEqual([{ payload: 'YQ==', signature: 'YQ==' }]);
  expect(() => signedRequests(Array(3).fill({ payload: 'YQ==', signature: 'YQ==' }))).toThrow();
  expect(() => signedRequests([{ payload: Buffer.alloc(96 * 1024 + 1).toString('base64'), signature: 'YQ==' }])).toThrow();
  expect(() => signedRequests([{ payload: 'YR==', signature: 'YQ==' }])).toThrow();
});

it('allowlists receipt and result fields without uploading local command authority or credentials', () => {
  const selected = requestReceipts(feed([{ ...receipt, request: 'private prompt', actions: { token: 'private' },
    result: { ...receipt.result, providerSession: 'private' } }]), state);
  expect(selected).toEqual([receipt]);
  expect(JSON.stringify(selected)).not.toContain('private');
});

it('rejects duplicate, oversized, wrong-account, revoked, or unprotected pending receipts', () => {
  expect(() => requestReceipts(feed([receipt, receipt]), state)).toThrow();
  expect(() => requestReceipts(feed(Array(33).fill(receipt)), state)).toThrow();
  expect(() => requestReceipts(feed([{ ...receipt, accountScope: 'c'.repeat(64) }]), state)).toThrow();
  expect(() => requestReceipts(feed([receipt]), { ...state, grants: state.grants.map(grant => ({ ...grant, status: 'revoked' })) })).toThrow();
  expect(() => requestReceipts(feed([{ ...receipt, status: 'accepted' }]), state)).toThrow();
  expect(() => requestReceipts(feed([{ ...receipt, status: 'working' }]), state)).toThrow();
  // Started work passes on as itself while its outcome is still open.
  expect(requestReceipts(feed([{ ...receipt, status: 'working', protectedOutcome: true }]), state)[0].status).toBe('working');
  expect(() => requestReceipts(feed([{ ...receipt, message: '🧭'.repeat(513) }]), state)).toThrow();
});

it('acknowledges only the exact confirmed revision, lease, and wire hash, once', () => {
  const receipts = requestReceipts(feed([receipt]), state);
  const ack = { requestID, revision: receipt.revision, expiresAt: receipt.expiresAt, wireHash: receipt.wireHash };
  expect(publishedReceipts([{ ...ack, requestID: requestID.toUpperCase(), internal: 'private' }], receipts)).toEqual([ack]);
  for (const wrong of [{ ...ack, revision: 2 }, { ...ack, expiresAt: 3000 }, { ...ack, wireHash: 'c'.repeat(64) }, { ...ack, requestID: phoneID }]) {
    expect(() => publishedReceipts([wrong], receipts)).toThrow();
  }
  expect(() => publishedReceipts([ack, ack], receipts)).toThrow();
  expect(() => publishedReceipts(undefined, receipts)).toThrow();
});

it('relays a completed result as the backend sends it, without a pull request outcome', () => {
  // The phone approves, merges and closes on GitHub or GitLab itself, so no receipt names a pull request.
  expect(requestReceipts(feed([receipt]), state)[0].result).toEqual({ kind: 'task', id: 'task-1', workspaceID: 'workspace-1' });
  expect(requestReceipts(feed([{ ...receipt, result: { kind: 'review', id: 'review-1', workspaceID: null } }]), state)[0].result?.workspaceID).toBeNull();
  expect(requestReceipts(feed([{ ...receipt, result: { kind: 'homeAction', id: 'pick:pr:sample/app#142', workspaceID: null } }]), state)[0].result?.kind).toBe('homeAction');
  expect(requestReceipts(feed([{ ...receipt, result: { kind: 'change', id: 'mergeQueued', workspaceID: 'workspace-1' } }]), state)[0].result?.id).toBe('mergeQueued');
  expect(requestReceipts(feed([{ ...receipt, result: { kind: 'flow', id: 'server', workspaceID: null } }]), state)[0].result?.id).toBe('server');
  expect(() => requestReceipts(feed([{ ...receipt, result: { kind: 'agendaItem', id: 'pr:sample/app#142', workspaceID: null } }]), state)).toThrow();
  expect(() => requestReceipts(feed([{ ...receipt, result: { kind: 'pullRequest', id: '42', workspaceID: 'workspace-1' } }]), state)).toThrow();
  const signIn = { kind: 'signIn', id: 'accounts', workspaceID: null, sealed: 'c2VhbGVk' };
  expect(requestReceipts(feed([{ ...receipt, result: signIn }]), state)[0].result).toEqual(signIn);
  expect(() => requestReceipts(feed([{ ...receipt, result: { ...signIn, sealed: undefined } }]), state)).toThrow();
  expect(() => requestReceipts(feed([{ ...receipt, result: { kind: 'task', id: 'task-1', workspaceID: null, sealed: 'c2VhbGVk' } }]), state)).toThrow();
});
