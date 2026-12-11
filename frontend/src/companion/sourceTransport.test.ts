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
import { publishedSources, sourceFeed } from './sourceTransport';
import type { CompanionState } from './contracts';

const macID = '11111111-1111-4111-8111-111111111111';
const deletionID = '22222222-2222-4222-8222-222222222222';
const sourceID = '33333333-3333-4333-8333-333333333333';
const epoch = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const state: CompanionState = { version: 1, enabled: true, macID, accountScope: 'a'.repeat(64), macName: 'Office Mac', macPublicKey: 'YQ==',
  revision: 1, invitation: null, pendingClaim: null, grants: [], flow: null };
const source = { epoch, revision: 1 };
const marker = { version: 1, macID, accountScope: state.accountScope, deletionID, source, kind: 'task', sourceID, workspaceID: 'workspace',
  deletedAt: 1, issuedAt: 10, expiresAt: 10 + 30 * 86_400_000 };
const feed = { version: 1, macID, accountScope: state.accountScope, current: source, pending: [marker], checkpoint: null };
const publication = { deletionID, revision: 1, issuedAt: marker.issuedAt, expiresAt: marker.expiresAt };

it('allowlists compact source metadata and normalizes UUIDs without forwarding content', () => {
  const parsed = sourceFeed({ ...feed, privateToken: 'secret', current: { ...source, epoch: epoch.toUpperCase(), content: 'secret' },
    pending: [{ ...marker, content: 'secret', source: { ...source, epoch: epoch.toUpperCase() } }] }, state);
  expect(parsed).toEqual(feed);
  expect(JSON.stringify(parsed)).not.toContain('secret');
  expect(publishedSources([{ ...publication, privateField: 'secret' }], parsed.pending)).toEqual([publication]);
});

it.each([
  { pending: Array(33).fill(marker) }, { pending: [marker, marker] },
  { pending: [{ ...marker, macID: sourceID }] }, { pending: [{ ...marker, accountScope: 'b'.repeat(64) }] },
  { pending: [{ ...marker, source: { epoch: sourceID, revision: 1 } }] },
  { pending: [{ ...marker, source: { epoch, revision: 2 } }] },
  { pending: [{ ...marker, expiresAt: marker.expiresAt + 1 }] },
  { pending: [{ ...marker, kind: 'workspace', sourceID: 'other' }] },
  { pending: [{ ...marker, kind: 'conversation' }] },
  { pending: [{ ...marker, sourceID: 'not-a-task' }] },
  { pending: [{ ...marker, workspaceID: 'a'.repeat(257) }] },
  { current: { epoch, revision: Number.MAX_SAFE_INTEGER + 1 } },
])('rejects unbounded, inconsistent or mis-scoped source feeds', change => {
  expect(() => sourceFeed({ ...feed, ...change }, state)).toThrow();
});

it('validates ordered checkpoint references while preserving a raced current revision for the host to defer', () => {
  const checkpoint = { version: 1, macID, accountScope: state.accountScope, source, recent: [{ deletionID, revision: 1 }] };
  expect(sourceFeed({ ...feed, current: { epoch, revision: 2 }, pending: [], checkpoint }, state).checkpoint).toEqual(checkpoint);
  for (const recent of [[{ deletionID, revision: 2 }], [{ deletionID, revision: 1 }, { deletionID: sourceID, revision: 1 }]]) {
    expect(() => sourceFeed({ ...feed, pending: [], checkpoint: { ...checkpoint, recent } }, state)).toThrow();
  }
  expect(() => sourceFeed(feed, { ...state, enabled: false })).toThrow();
});

it.each([
  [], [publication, publication], [{ ...publication, deletionID: sourceID }], [{ ...publication, revision: 2 }],
  [{ ...publication, issuedAt: 11 }], [{ ...publication, expiresAt: marker.expiresAt + 1 }],
].map(value => ({ value })))('requires complete exact publication confirmations before acknowledging a deletion', ({ value }) => {
  expect(() => publishedSources(value, sourceFeed(feed, state).pending)).toThrow();
});
