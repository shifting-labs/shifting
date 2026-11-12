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
import { READ_BYTES, readProjection, readRequests, readRoute } from './readTransport';

const signed = { payload: 'YQ==', signature: 'YQ==' };
const conversation = { id: 'conversation-1', title: 'Current chat', updatedAt: 1, expiresAt: 86400000, runningReplyID: null };

it('keeps expired result identities without retaining their body and requires the source deadline', () => {
  const query = { kind: 'taskResults' as const, workspaceID: 'workspace' };
  const row = { taskID: 'task', title: 'Finished task', state: 'COMPLETED', turnID: null, text: null, updatedAt: 2,
    expiresAt: 1, cardExpiresAt: 1000, readyForDelivery: null, truncated: false };
  const data = { version: 1, generatedAt: 2, truncated: false, workspaceID: 'workspace', results: [row] };
  expect(JSON.parse(Buffer.from(readProjection(query, data), 'base64').toString())).toEqual(data);
  for (const expiresAt of [undefined, null, -1, 1.5, true]) {
    expect(() => readProjection(query, { ...data, results: [{ ...row, expiresAt }] })).toThrow();
  }
});

it('accepts only typed fixed reads and encodes opaque identifiers within their route', () => {
  const conversationID = 'd8d2cb88-1636-48bd-8221-e45d0d3fdf9e';
  expect(readRequests([{ request: { ...signed, secret: 'private' }, query: { kind: 'messages', conversationID, limit: 30, url: 'https://example.com' } }]))
    .toEqual([{ request: signed, query: { kind: 'messages', conversationID, limit: 30 } }]);
  expect(readRoute({ kind: 'messages', conversationID: 'folder/../id?x=1', limit: 30 })).toBe('/conversations/folder%2F..%2Fid%3Fx%3D1?limit=30');
  expect(readRoute({ kind: 'pullRequests', workspaceID: 'one&account=other', page: 2, pageSize: 20 })).toBe('/pull-requests?workspaceID=one%26account%3Dother&page=2&pageSize=20');
  expect(() => readRequests([{ request: signed, query: { kind: 'exec', path: '/shutdown' } }])).toThrow();
  expect(() => readRequests([{ request: signed, query: { kind: 'messages', conversationID: 'chat', limit: 51 } }])).toThrow();
  expect(() => readRequests(Array(2).fill({ request: signed, query: { kind: 'catalog' } }))).toThrow();
});

it('does not forward future backend fields, provider sessions, or local paths', () => {
  const projected = readProjection({ kind: 'messages', conversationID: conversation.id, limit: 30 }, { version: 1, generatedAt: 2, truncated: false,
    conversation: { ...conversation, session: 'private-session' }, messages: [{ id: 'reply', kind: 'REPLY', text: 'The current result', at: 2, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null,
      targets: { credentials: 'private' } }], worktreePath: '/private/worktree' });
  expect(JSON.parse(Buffer.from(projected, 'base64').toString())).toEqual({ version: 1, generatedAt: 2, truncated: false, conversation,
    messages: [{ id: 'reply', kind: 'REPLY', text: 'The current result', at: 2, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null }] });
  expect(Buffer.from(projected, 'base64').toString()).not.toContain('private');
});

it('rejects another workspace or conversation and measures escaped JSON against the signed-envelope budget', () => {
  expect(() => readProjection({ kind: 'workItems', workspaceID: 'selected' }, { version: 1, generatedAt: 1, truncated: false, workspaceID: 'other', workItems: [] })).toThrow();
  expect(() => readProjection({ kind: 'messages', conversationID: 'other', limit: 30 }, { version: 1, generatedAt: 1, truncated: false, conversation, messages: [] })).toThrow();
  const message = { id: 'reply', kind: 'REPLY', text: '\u0001'.repeat(16 * 1024), at: 1, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null };
  const oversized = { version: 1, generatedAt: 1, truncated: false, conversation, messages: [message, { ...message, id: 'second' }] };
  expect(Buffer.byteLength(JSON.stringify(oversized))).toBeGreaterThan(READ_BYTES);
  expect(() => readProjection({ kind: 'messages', conversationID: conversation.id, limit: 30 }, oversized)).toThrow();
});

it('keeps Circle scope, recipients, and actual review requester separate', () => {
  const row = { id: 42, number: 7, repository: 'example/project', title: 'Change', author: 'alice', state: 'open', draft: false, updatedAt: 1, expiresAt: null, origin: 'REVIEW_REQUESTED',
    requestedReviewers: ['bob'], reviewRequester: 'carol', ciStatus: null, expectedHead: null, truncated: false };
  const data = { version: 1, generatedAt: 1, truncated: false, workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, provider: 'GITHUB',
    serverHost: 'github.com', lastMetadataSyncAt: 1, page: 1, pageSize: 40, pullRequests: [row], hasNext: false };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'pullRequests', workspaceID: 'workspace', page: 1, pageSize: 40 }, data), 'base64').toString())).toEqual(data);
});

const expectedHead = 'a'.repeat(40);
const section = { version: 1, generatedAt: 2, truncated: false, workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70,
  number: 7, expectedHead, validatedAt: 1, stale: false };

it('binds selected file reads to the exact provider path and displayed head', () => {
  const query = { kind: 'pullRequestPatch' as const, workspaceID: 'workspace', number: 7, expectedHead, path: 'folder/../file name.java' };
  const patch = { ...section, path: query.path, patch: '+changed', unavailableReason: null, fullFile: 'private source', investigation: 'private' };
  const encoded = readProjection(query, patch);
  expect(JSON.parse(Buffer.from(encoded, 'base64').toString())).toEqual({ ...section, path: query.path, patch: '+changed', unavailableReason: null });
  expect(readRoute(query)).toContain('path=folder%2F..%2Ffile+name.java');
  expect(() => readProjection(query, { ...patch, path: 'file name.java' })).toThrow();
  expect(() => readProjection(query, { ...patch, expectedHead: 'b'.repeat(40) })).toThrow();
  expect(() => readRequests([{ request: signed, query: { ...query, path: 'file\u0000name' } }])).toThrow();
});

it('bounds PR section pagination and never includes private review investigation fields', () => {
  const query = { kind: 'pullRequestReview' as const, workspaceID: 'workspace', number: 7, expectedHead, page: 2, pageSize: 1 };
  const finding = { id: 'finding', title: 'Check retry', body: 'A bounded finding', severity: 'P2', state: 'OPEN', validatedHead: expectedHead,
    outdated: false, path: null, side: null, startLine: null, endLine: null, truncated: false, walkthrough: 'private', memories: ['private'] };
  const value = { ...section, page: 2, pageSize: 1, hasNext: false, review: { id: 'review', state: 'OPEN', taskID: 'task', updatedAt: 1,
    observedHead: expectedHead, active: false, runState: 'COMPLETED' }, findings: [finding] };
  expect(Buffer.from(readProjection(query, value), 'base64').toString()).not.toContain('private');
  expect(() => readProjection(query, { ...value, page: 1 })).toThrow();
  expect(() => readProjection(query, { ...value, findings: [finding, { ...finding, id: 'second' }] })).toThrow();
  expect(() => readRequests([{ request: signed, query: { ...query, pageSize: 51 } }])).toThrow();
});


it('preserves only a recipient-bound typed Open target without arbitrary routes', () => {
  const uuid = 'd8d2cb88-1636-48bd-8221-e45d0d3fdf9e';
  const target = { kind: 'pullRequest', page: null, workspaceID: 'workspace', section: null, taskID: null, hostingAccountID: 8, hostingRepositoryID: 70, number: 7 };
  const navigation = { requestID: uuid, grantID: uuid, phoneID: uuid, macID: uuid, accountScope: 'a'.repeat(64), target };
  const message = { id: 'receipt', kind: 'RECEIPT', text: 'Open change', at: 2, truncated: false, navigation, references: [], proposal: null, result: null, report: null };
  const data = { version: 1, generatedAt: 2, truncated: false, conversation, messages: [message] };
  const query = { kind: 'messages' as const, conversationID: conversation.id, limit: 30 };
  expect(JSON.parse(Buffer.from(readProjection(query, data), 'base64').toString()).messages[0].navigation).toEqual(navigation);
  expect(() => readProjection(query, { ...data, messages: [{ ...message, navigation: { ...navigation, target: { ...target, kind: 'url', url: 'https://example.com' } } }] })).toThrow();
  expect(() => readProjection(query, { ...data, messages: [{ ...message, navigation: { ...navigation, phoneID: 'invalid' } }] })).toThrow();
  expect(() => readProjection(query, { ...data, messages: [{ ...message, kind: 'USER' }] })).toThrow();
  expect(() => readProjection(query, { ...data, messages: [{ ...message, navigation: { ...navigation, target: { ...target, page: '/private/path' } } }] })).toThrow();
});

const linkedTaskID = 'a1a1a1a1-1111-4111-8111-111111111111';
const prDetail = { version: 1, generatedAt: 2, workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, provider: 'GITHUB', serverHost: 'github.com',
  id: 42, number: 7, title: 'Change', author: 'alice', state: 'open', draft: false, body: 'Body', expectedHead, requestedReviewers: ['bob'],
  requestedReviewersComplete: true, viewerCanWrite: true, validatedAt: 2, permissionsValidatedAt: 2, checksValidatedAt: 2, checks: [], checksComplete: true,
  headRef: 'feature', baseRef: 'main', linkedTask: { workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, number: 7,
    taskID: linkedTaskID, title: 'Linked work', state: 'OPEN' },
  privateReview: { workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, number: 7, reviewID: 'private-review', taskID: linkedTaskID,
    state: 'OPEN', observedHead: expectedHead, updatedAt: 2 }, linksComplete: true, stale: false, truncated: false, cardExpiresAt: null };

it('exports bounded branch labels and only exact scoped task and private review navigation', () => {
  const query = { kind: 'pullRequest' as const, workspaceID: 'workspace', number: 7 };
  const extra = { ...prDetail, linkedTask: { ...prDetail.linkedTask, localPath: '/private/worktree' },
    privateReview: { ...prDetail.privateReview, findings: ['private finding'], investigation: 'private context' } };
  expect(JSON.parse(Buffer.from(readProjection(query, extra), 'base64').toString())).toEqual(prDetail);
  const closed = { ...prDetail, state: 'closed', cardExpiresAt: 86400000 };
  expect(JSON.parse(Buffer.from(readProjection(query, closed), 'base64').toString()).cardExpiresAt).toBe(closed.cardExpiresAt);
  for (const field of ['linkedTask', 'privateReview'] as const) {
    for (const altered of [{ workspaceID: 'other' }, { hostingAccountID: 9 }, { hostingRepositoryID: 71 }, { number: 8 }, { taskID: 'invalid' }]) {
      expect(() => readProjection(query, { ...prDetail, [field]: { ...prDetail[field], ...altered } })).toThrow();
    }
  }
  expect(() => readProjection(query, { ...prDetail, headRef: 'a'.repeat(1001) })).toThrow();
  expect(() => readProjection(query, { ...prDetail, privateReview: { ...prDetail.privateReview, observedHead: 'invalid' } })).toThrow();
});

it('preserves unavailable link disclosure and nullable branch metadata without inventing a target', () => {
  const unavailable = { ...prDetail, headRef: null, baseRef: null, linkedTask: null, privateReview: null, linksComplete: false };
  const query = { kind: 'pullRequest' as const, workspaceID: 'workspace', number: 7 };
  expect(JSON.parse(Buffer.from(readProjection(query, unavailable), 'base64').toString())).toEqual(unavailable);
  expect(() => readProjection(query, { ...unavailable, linksComplete: undefined })).toThrow();
});

it('forwards each catalog entry hosting login for the phone to match its own sign-in', () => {
  const workspace = { id: 'workspace', name: 'Project', repository: 'example/project', watched: true, hostingAccountID: 7, hostingRepositoryID: 70,
    provider: 'GITHUB', serverHost: 'github.com', lastMetadataSyncAt: null, hostingLogin: 'example-user' };
  const circle = { id: 'circle', hostingAccountID: 7, provider: 'GITHUB', serverHost: 'github.com', name: 'Reviewers', repositories: ['example/project'],
    memberLogins: ['example-user'], hostingLogin: null };
  const data = { version: 1, generatedAt: 1, truncated: false, workspaces: [workspace], circles: [circle] };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'catalog' }, data), 'base64').toString())).toEqual(data);
  expect(() => readProjection({ kind: 'catalog' }, { ...data, workspaces: [{ ...workspace, hostingLogin: 'two words' }] })).toThrow();
});
