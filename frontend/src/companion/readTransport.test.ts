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
  expect(readRoute({ kind: 'workItems', workspaceID: 'one&account=other' })).toBe('/work-items?workspaceID=one%26account%3Dother');
  expect(() => readRequests([{ request: signed, query: { kind: 'exec', path: '/shutdown' } }])).toThrow();
  expect(() => readRequests([{ request: signed, query: { kind: 'messages', conversationID: 'chat', limit: 51 } }])).toThrow();
  expect(readRequests(Array(4).fill({ request: signed, query: { kind: 'catalog' } }))).toHaveLength(4);
  expect(() => readRequests(Array(5).fill({ request: signed, query: { kind: 'catalog' } }))).toThrow();
});

it('does not forward future backend fields, provider sessions, or local paths', () => {
  const projected = readProjection({ kind: 'messages', conversationID: conversation.id, limit: 30 }, { version: 1, generatedAt: 2, truncated: false,
    conversation: { ...conversation, session: 'private-session' }, messages: [{ id: 'reply', kind: 'REPLY', text: 'The current result', at: 2, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null,
      targets: { credentials: 'private' } }], worktreePath: '/private/worktree' });
  expect(JSON.parse(Buffer.from(projected, 'base64').toString())).toEqual({ version: 1, generatedAt: 2, truncated: false, conversation,
    messages: [{ id: 'reply', kind: 'REPLY', text: 'The current result', at: 2, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null }] });
  expect(Buffer.from(projected, 'base64').toString()).not.toContain('private');
});

it('names each work item row by its source, reference, author and labels', () => {
  const row = { id: 'work', title: 'Work', kind: 'DEVELOP', state: 'PLANNED', priority: 'NORMAL', revision: 1, updatedAt: 1, taskIDs: [], truncated: false,
    source: 'github', ref: '#160', author: 'jules', labels: ['feature'], comments: 3, pullRequests: 3, pullRequestsMerged: 2, repositories: 2, closeStage: 'READY' };
  const page = { version: 1, generatedAt: 1, truncated: false, workspaceID: 'selected', workItems: [row, { ...row, id: 'local', source: 'local', ref: null, author: null, labels: [], comments: null }] };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'workItems', workspaceID: 'selected' }, page), 'base64').toString())).toEqual(page);
  expect(() => readProjection({ kind: 'workItems', workspaceID: 'selected' }, { ...page, workItems: [{ ...row, source: 'bitbucket' }] })).toThrow();
});

it('rejects another workspace or conversation and measures escaped JSON against the signed-envelope budget', () => {
  expect(() => readProjection({ kind: 'workItems', workspaceID: 'selected' }, { version: 1, generatedAt: 1, truncated: false, workspaceID: 'other', workItems: [] })).toThrow();
  expect(() => readProjection({ kind: 'messages', conversationID: 'other', limit: 30 }, { version: 1, generatedAt: 1, truncated: false, conversation, messages: [] })).toThrow();
  const message = { id: 'reply', kind: 'REPLY', text: '\u0001'.repeat(16 * 1024), at: 1, truncated: false, navigation: null, references: [], proposal: null, result: null, report: null };
  const oversized = { version: 1, generatedAt: 1, truncated: false, conversation, messages: [message, { ...message, id: 'second' }] };
  expect(Buffer.byteLength(JSON.stringify(oversized))).toBeGreaterThan(READ_BYTES);
  expect(() => readProjection({ kind: 'messages', conversationID: conversation.id, limit: 30 }, oversized)).toThrow();
});

const expectedHead = 'a'.repeat(40);
const section = { version: 1, generatedAt: 2, truncated: false, workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70,
  number: 7, expectedHead, validatedAt: 1, stale: false };

it('bounds private review pagination and never includes investigation fields', () => {
  const query = { kind: 'pullRequestReview' as const, workspaceID: 'workspace', number: 7, expectedHead, page: 2, pageSize: 1 };
  const finding = { id: 'finding', title: 'Check retry', body: 'A bounded finding', severity: 'P2', state: 'OPEN', validatedHead: expectedHead,
    outdated: false, path: 'src/retry.ts', side: 'RIGHT', startLine: 4, endLine: 4, code: 'retry(3)', truncated: false, walkthrough: 'private', memories: ['private'] };
  const value = { ...section, page: 2, pageSize: 1, hasNext: false, review: { id: 'review', state: 'OPEN', taskID: 'task', updatedAt: 1,
    observedHead: expectedHead, active: false, runState: 'COMPLETED' }, findings: [finding] };
  expect(Buffer.from(readProjection(query, value), 'base64').toString()).not.toContain('private');
  // The finding card shows its code line.
  expect(Buffer.from(readProjection(query, value), 'base64').toString()).toContain('"code":"retry(3)"');
  // Its actions on the phone get what they act on: the revision and version, its place in the draft and its questions.
  const acting = { ...finding, revision: 3, version: 5, draft: 'included', messages: [{ mine: true, text: 'Why?', at: 1 }], replying: true };
  const sent = JSON.parse(Buffer.from(readProjection(query, { ...value, findings: [acting] }), 'base64').toString());
  expect(sent.findings[0]).toMatchObject({ revision: 3, version: 5, draft: 'included', messages: [{ mine: true, text: 'Why?', at: 1 }], replying: true });
  expect(() => readProjection(query, { ...value, findings: [{ ...acting, messages: Array(7).fill(acting.messages[0]) }] })).toThrow();
  expect(() => readProjection(query, { ...value, page: 1 })).toThrow();
  expect(() => readProjection(query, { ...value, findings: [finding, { ...finding, id: 'second' }] })).toThrow();
  expect(() => readRequests([{ request: signed, query: { ...query, pageSize: 51 } }])).toThrow();
});

it('routes a task host\u2019s pull request sections at the head the phone shows', () => {
  const scope = { version: 1, generatedAt: 2, truncated: false, workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, number: 7, expectedHead,
    validatedAt: 2, stale: false };
  const discussion = { kind: 'pullRequestDiscussion' as const, workspaceID: 'workspace', number: 7, expectedHead, page: 1, pageSize: 2 };
  expect(readRequests([{ request: signed, query: discussion }])).toEqual([{ request: signed, query: discussion }]);
  expect(readRoute(discussion)).toBe(`/pull-requests/7/discussion?workspaceID=workspace&expectedHead=${expectedHead}&page=1&pageSize=2`);
  const thread = { path: 'src/app.ts', line: 12, side: 'RIGHT', resolved: false, outdated: false, truncated: false, hunk: '@@ -10,3 +10,3 @@', originalLine: null,
    originalStartLine: null, comments: [{ id: 501, actor: 'bob', at: 1, body: 'Rename this', truncated: false, bot: null }] };
  const event = { id: 1, event: 'review_comment', actor: 'bob', at: 1, body: '', thread, truncated: false, subject: null, review: null, bot: null, url: null };
  const answer = { ...scope, page: 1, pageSize: 2, events: [event], hasNext: false, threads: [thread] };
  expect(JSON.parse(Buffer.from(readProjection(discussion, { ...answer, events: [{ ...event, avatar: 'x' }] }), 'base64').toString())).toEqual(answer);
  expect(() => readProjection(discussion, { ...answer, events: [event, { ...event, id: 2 }, { ...event, id: 3 }] })).toThrow();
  expect(() => readProjection(discussion, { ...answer, threads: [{ ...thread, side: 'MIDDLE' }] })).toThrow();

  const files = { kind: 'pullRequestFiles' as const, workspaceID: 'workspace', number: 7, expectedHead, page: 1, pageSize: 30 };
  expect(readRoute(files)).toBe(`/pull-requests/7/files?workspaceID=workspace&expectedHead=${expectedHead}&page=1&pageSize=30`);
  const changed = { ...scope, page: 1, pageSize: 30, hasNext: false, files: [{ path: 'src/app.ts', status: 'modified', additions: 3, deletions: 1, patchAvailable: true }] };
  expect(JSON.parse(Buffer.from(readProjection(files, changed), 'base64').toString())).toEqual(changed);
  expect(() => readProjection(files, { ...changed, expectedHead: 'b'.repeat(40) })).toThrow();

  const patch = { kind: 'pullRequestPatch' as const, workspaceID: 'workspace', number: 7, expectedHead, path: 'src/app.ts' };
  expect(readRoute(patch)).toBe(`/pull-requests/7/patch?workspaceID=workspace&expectedHead=${expectedHead}&path=src%2Fapp.ts`);
  const diff = { ...scope, path: 'src/app.ts', patch: '@@ -10,3 +10,3 @@', unavailableReason: null };
  expect(JSON.parse(Buffer.from(readProjection(patch, diff), 'base64').toString())).toEqual(diff);
  expect(() => readProjection(patch, { ...diff, path: 'src/other.ts' })).toThrow();
  expect(() => readRequests([{ request: signed, query: { ...patch, path: 'a\u0000b' } }])).toThrow();
});

it('routes a task host\u2019s pull request list and page and keeps the task that opened it in its own pull request', () => {
  const list = { kind: 'pullRequests' as const, workspaceID: 'workspace', page: 1, pageSize: 2 };
  expect(readRequests([{ request: signed, query: list }])).toEqual([{ request: signed, query: list }]);
  expect(readRoute(list)).toBe('/pull-requests?workspaceID=workspace&page=1&pageSize=2');
  expect(() => readRequests([{ request: signed, query: { ...list, pageSize: 101 } }])).toThrow();
  const scope = { workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70 };
  const row = { id: 7, number: 7, repository: 'owner/project', title: 'Fix uploads', author: 'alice', state: 'open', draft: false, updatedAt: 1, expiresAt: null,
    origin: 'AUTHORED', requestedReviewers: ['bob'], ciStatus: 'Checks passing', expectedHead, truncated: false, comments: 2, labels: ['bug'], reviewDecision: null };
  const rows = { version: 1, generatedAt: 2, truncated: false, ...scope, provider: 'GITHUB', serverHost: 'github.com', lastMetadataSyncAt: null, page: 1, pageSize: 2,
    pullRequests: [row], hasNext: false };
  expect(JSON.parse(Buffer.from(readProjection(list, { ...rows, pullRequests: [{ ...row, avatarUrl: 'https://example.com/a.png' }] }), 'base64').toString())).toEqual(rows);
  expect(() => readProjection(list, { ...rows, pullRequests: [row, { ...row, id: 8 }, { ...row, id: 9 }] })).toThrow();

  const page = { kind: 'pullRequest' as const, workspaceID: 'workspace', number: 7 };
  expect(readRoute(page)).toBe('/pull-requests/7?workspaceID=workspace');
  const task = { ...scope, number: 7, taskID: '00000000-0000-4000-8000-000000000007', title: 'Fix uploads', state: 'OPEN',
    computerID: '11111111-1111-4111-8111-111111111111' };
  const detail = { version: 1, generatedAt: 2, truncated: false, ...scope, provider: 'GITHUB', serverHost: 'github.com', id: 7, number: 7, title: 'Fix uploads',
    author: 'alice', state: 'open', draft: false, body: 'Body', expectedHead, requestedReviewers: ['bob'], requestedReviewersComplete: true, viewerCanWrite: true,
    validatedAt: 2, permissionsValidatedAt: 2, checksValidatedAt: 2, checks: [{ id: 77, name: 'build', status: 'completed', conclusion: 'failure', startedAt: 1, completedAt: 2 }],
    checksComplete: true, stale: false, headRef: 'feature', baseRef: 'main', linkedTask: task, linksComplete: true, cardExpiresAt: null,
    facts: { additions: 3, deletions: 1, approvals: 1, labels: ['bug'], url: 'https://github.com/owner/project/pull/7', merge: 'queue', mergePending: false,
      mergeState: 'blocked', assignees: ['alice'], milestone: null } };
  expect(JSON.parse(Buffer.from(readProjection(page, { ...detail, htmlBody: '<p>' }), 'base64').toString())).toEqual(detail);
  expect(() => readProjection(page, { ...detail, linkedTask: { ...task, number: 8 } })).toThrow();
  expect(() => readProjection(page, { ...detail, number: 8 })).toThrow();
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

it('forwards each catalog entry hosting login for the phone to match its own sign-in', () => {
  const workspace = { id: 'workspace', name: 'Project', repository: 'example/project', watched: true, hostingAccountID: 7, hostingRepositoryID: 70,
    provider: 'GITHUB', serverHost: 'github.com', lastMetadataSyncAt: null, hostingLogin: 'example-user' };
  const circle = { id: 'circle', hostingAccountID: 7, provider: 'GITHUB', serverHost: 'github.com', name: 'Reviewers', repositories: ['example/project'],
    memberLogins: ['example-user'], hostingLogin: null };
  const data = { version: 1, generatedAt: 1, truncated: false, workspaces: [workspace], circles: [circle], mac: { model: 'MacBook Pro', version: '0.6.0' } };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'catalog' }, data), 'base64').toString())).toEqual(data);
  expect(() => readProjection({ kind: 'catalog' }, { ...data, workspaces: [{ ...workspace, hostingLogin: 'two words' }] })).toThrow();
});

it('names this Mac in the catalog and keeps an unknown model empty', () => {
  const data = { version: 1, generatedAt: 1, truncated: false, workspaces: [], circles: [], mac: { model: null, version: '0.6.0' } };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'catalog' }, data), 'base64').toString())).toEqual(data);
  expect(() => readProjection({ kind: 'catalog' }, { ...data, mac: { model: 'x'.repeat(65), version: '0.6.0' } })).toThrow();
  expect(() => readProjection({ kind: 'catalog' }, { ...data, mac: undefined })).toThrow();
});

it('routes the conversation reads of a task to their fixed backend paths', () => {
  const task = '0b4e4d7c-0d5c-4c5e-9d0a-3b1a2f6e7d81';
  const turn = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b';
  const [turns, earlier, step] = readRequests([
    { request: signed, query: { kind: 'taskTurns', workspaceID: 'workspace', taskID: task } },
    { request: signed, query: { kind: 'taskTurns', workspaceID: 'workspace', taskID: task, before: turn } },
    { request: signed, query: { kind: 'taskStep', workspaceID: 'workspace', taskID: task, turnID: turn, step: 42 } },
  ]);
  expect(readRoute(turns.query)).toBe(`/read/workspaces/workspace/tasks/${task}/turns`);
  expect(readRoute(earlier.query)).toBe(`/read/workspaces/workspace/tasks/${task}/turns?before=${turn}`);
  expect(readRoute(step.query)).toBe(`/read/workspaces/workspace/tasks/${task}/turns/${turn}/steps/42`);
  expect(() => readRequests([{ request: signed, query: { kind: 'taskStep', workspaceID: 'workspace', taskID: task, turnID: turn, step: 0 } }])).toThrow();
  expect(() => readRequests([{ request: signed, query: { kind: 'taskTurns', workspaceID: 'workspace', taskID: task, before: '../x' } }])).toThrow();
  const [file] = readRequests([{ request: signed, query: { kind: 'taskTurnFile', workspaceID: 'workspace', taskID: task, turnID: turn, path: 'src/Cache Reader.java' } }]);
  expect(readRoute(file.query)).toBe(`/read/workspaces/workspace/tasks/${task}/turns/${turn}/file?path=src%2FCache+Reader.java`);
  for (const path of ['', '/etc/hosts', 'src/../../secret', 'a\u0000b']) {
    expect(() => readRequests([{ request: signed, query: { kind: 'taskTurnFile', workspaceID: 'workspace', taskID: task, turnID: turn, path } }])).toThrow();
  }
});

it('routes a linked Jira ticket by its cloud and id and keeps only its display fields', () => {
  const query = { kind: 'jiraTicket' as const, cloudID: 'cloud', issueID: '10088' };
  const signed = { payload: 'YQ==', signature: 'YQ==' };
  expect(readRequests([{ request: signed, query: { ...query, url: '/execute' } }])).toEqual([{ request: signed, query }]);
  expect(readRoute(query)).toBe('/jira-tickets/cloud/10088');
  const ticket = { version: 1, generatedAt: 2, cloudID: 'cloud', issueID: '10088', key: 'STOR-88', url: 'https://example.atlassian.net/browse/STOR-88',
    title: 'Manifest stats are missing', status: 'In progress', category: 'indeterminate', reporter: { name: 'riley' }, assignee: null, priority: 'High',
    description: 'Old tables have no column stats.', comments: [{ author: 'riley', body: 'Seen on the archive tables too.', at: 1 }], updatedAt: 1 };
  expect(JSON.parse(Buffer.from(readProjection(query, { ...ticket, token: 'private' }), 'base64').toString())).toEqual(ticket);
  expect(() => readProjection(query, { ...ticket, issueID: '10089' })).toThrow();
  expect(() => readProjection(query, { ...ticket, comments: Array(11).fill(ticket.comments[0]) })).toThrow();
});

it('routes usage with the phone\u2019s time zone and keeps only what the Usage page shows', () => {
  const query = { kind: 'usage' as const, zone: 'America/Argentina/Buenos_Aires' };
  expect(readRequests([{ request: signed, query: { ...query, workspaceID: 'ignored' } }])).toEqual([{ request: signed, query }]);
  expect(readRoute(query)).toBe('/usage?zone=America%2FArgentina%2FBuenos_Aires');
  for (const zone of ['', '../etc', 'UTC&x=1', 'Asia Shanghai', 'x'.repeat(65)]) {
    expect(() => readRequests([{ request: signed, query: { ...query, zone } }])).toThrow();
  }
  const window = { id: 'seven_day', label: 'Weekly · all models', usedPercent: 89.5, startsAt: '2026-11-30T10:00:00Z', resetsAt: '2026-12-07T10:00:00Z', amount: null,
    readings: [{ at: '2026-12-06T09:00:00Z', usedPercent: 88 }] };
  const account = { id: 'claude', label: 'Claude', usage: { plan: 'max', windows: [window], balances: [], checkedAt: '2026-12-06T10:00:00Z', message: null } };
  const key = { id: 'api-key-1', label: 'DeepSeek · ds-001', usage: { plan: null, windows: [], balances: [{ amount: -0.01, currency: 'USD' }],
    checkedAt: '2026-12-06T10:00:00Z', message: 'Insufficient balance for API calls. Top up your DeepSeek account.' } };
  const tokens = { models: ['opus'], days: [{ date: '2026-12-06', tokens: [5, 1] }], hours: [{ date: '2026-12-06', tokens: new Array(24).fill(0) }] };
  const answer = { version: 1, generatedAt: 2, truncated: false, accounts: [account, key], tokens, modelNames: ['Opus 5.5'] };
  const projected = readProjection(query, { ...answer, accounts: [{ ...account, usage: { ...account.usage, accountId: 'claude', debug: 'private' } }, key] });
  // Times reach the phone as epoch milliseconds; a limit's money amount isn't shown there, so it isn't sent.
  const ms = (text: string) => Date.parse(text);
  expect(JSON.parse(Buffer.from(projected, 'base64').toString())).toEqual({ ...answer, accounts: [
    { ...account, usage: { ...account.usage, checkedAt: ms(account.usage.checkedAt), windows: [{ id: window.id, label: window.label, usedPercent: window.usedPercent,
      startsAt: ms(window.startsAt), resetsAt: ms(window.resetsAt), readings: [{ at: ms(window.readings[0].at), usedPercent: 88 }] }] } },
    { ...key, usage: { ...key.usage, checkedAt: ms(key.usage.checkedAt) } }] });
  expect(() => readProjection(query, { ...answer, accounts: [{ ...account, usage: { ...account.usage, checkedAt: 'yesterday' } }] })).toThrow();
  expect(() => readProjection(query, { ...answer, accounts: [{ ...account, usage: { ...account.usage, windows: [{ ...window, usedPercent: -1 }] } }] })).toThrow();
  expect(() => readProjection(query, { ...answer, tokens: { ...tokens, hours: [{ date: '2026-12-06', tokens: [1] }] } })).toThrow();
  expect(() => readProjection(query, { ...answer, accounts: [{ ...account, usage: { ...account.usage, windows: [{ ...window, readings: Array(97).fill(window.readings[0]) }] } }] }))
    .toThrow();
});

it('routes a repository search and keeps only what the Add sheet shows', () => {
  const query = { kind: 'repositorySearch' as const, search: 'owner/site' };
  expect(readRequests([{ request: signed, query: { ...query, page: 1 } }])).toEqual([{ request: signed, query }]);
  expect(readRoute(query)).toBe('/repository-search?search=owner%2Fsite');
  expect(readRequests([{ request: signed, query: { ...query, search: '' } }])).toEqual([{ request: signed, query: { ...query, search: '' } }]);
  for (const search of [' padded ', 'a\nb', 'x'.repeat(201), null]) {
    expect(() => readRequests([{ request: signed, query: { ...query, search } }])).toThrow();
  }
  const row = { repositoryID: 7, fullName: 'owner/site-notes', owner: 'owner', description: null, visibility: 'private', yours: true, workspaceID: null, pushedAt: 9 };
  const answer = { version: 1, generatedAt: 2, truncated: false, search: query.search, repositories: [row] };
  const projected = readProjection(query, { ...answer, repositories: [{ ...row, cloneUrl: 'https://github.com/owner/site-notes.git' }] });
  expect(JSON.parse(Buffer.from(projected, 'base64').toString())).toEqual(answer);
  expect(() => readProjection(query, { ...answer, search: 'other' })).toThrow();
  expect(() => readProjection(query, { ...answer, repositories: [{ ...row, visibility: 'secret' }] })).toThrow();
  expect(() => readProjection(query, { ...answer, repositories: Array(21).fill(row) })).toThrow();
});

it('routes a repository preview and the repositories a host has', () => {
  const preview = { kind: 'repositoryPreview' as const, repositoryID: 9 };
  expect(readRequests([{ request: signed, query: preview }])).toEqual([{ request: signed, query: preview }]);
  expect(readRoute(preview)).toBe('/repository-preview?repositoryID=9');
  expect(() => readRequests([{ request: signed, query: { ...preview, repositoryID: 0 } }])).toThrow();
  const answer = { version: 1, generatedAt: 2, repositoryID: 9, fullName: 'example-org/site-docs', owner: 'example-org', visibility: 'public', yours: false,
    fork: 'owner/site-docs', forkRequired: true, workspaceID: null };
  expect(JSON.parse(Buffer.from(readProjection(preview, { ...answer, fingerprint: 'x' }), 'base64').toString())).toEqual(answer);
  expect(() => readProjection(preview, { ...answer, repositoryID: 8 })).toThrow();
  const list = { kind: 'repositories' as const };
  expect(readRoute(list)).toBe('/repositories');
  const host = { workspaceID: 'workspace-1', fullName: 'owner/website', owner: 'owner', yours: true, visibility: 'unknown', tasks: 3, running: 1 };
  const page = { version: 1, generatedAt: 2, truncated: false, repositories: [host] };
  expect(JSON.parse(Buffer.from(readProjection(list, page), 'base64').toString())).toEqual(page);
  expect(() => readProjection(list, { ...page, repositories: [{ ...host, visibility: 'secret' }] })).toThrow();
});

it('routes a page of open tasks with its search and keeps only their row fields', () => {
  const query = { kind: 'openTasks' as const, page: 2, pageSize: 20, search: 'plugin/storage & more' };
  expect(readRequests([{ request: signed, query: { ...query, workspaceID: 'ignored' } }])).toEqual([{ request: signed, query }]);
  expect(readRoute(query)).toBe('/open-tasks?page=2&pageSize=20&search=plugin%2Fstorage+%26+more');
  expect(readRoute({ ...query, search: null })).toBe('/open-tasks?page=2&pageSize=20');
  for (const search of ['', ' padded ', 'a\nb', 'x'.repeat(201)]) {
    expect(() => readRequests([{ request: signed, query: { ...query, search } }])).toThrow();
  }
  expect(() => readRequests([{ request: signed, query: { ...query, pageSize: 51 } }])).toThrow();
  const row = { workspaceID: 'app', taskID: 'd8d2cb88-1636-48bd-8221-e45d0d3fdf9e', title: 'Add Parquet stats to plugin/storage', repository: 'plugin/storage',
    agent: 'Codex', line: 'Stopped after 2 of 3 steps', at: 1 };
  const page = { version: 1, generatedAt: 2, truncated: false, page: 2, pageSize: 20, search: query.search, tasks: [row], total: 21, hasNext: false };
  const projected = readProjection(query, { ...page, tasks: [{ ...row, worktreePath: '/private/worktree' }], session: 'private' });
  expect(JSON.parse(Buffer.from(projected, 'base64').toString())).toEqual(page);
  expect(() => readProjection(query, { ...page, search: null })).toThrow();
  expect(() => readProjection(query, { ...page, page: 1 })).toThrow();
  expect(() => readProjection(query, { ...page, tasks: [{ ...row, taskID: 'task' }] })).toThrow();
  expect(() => readProjection({ ...query, pageSize: 1 }, { ...page, pageSize: 1, tasks: [row, row] })).toThrow();
});


it('routes a pull request’s commits, a check’s job and a link’s lines to a Cloud host and checks what it answers', () => {
  const commits = { kind: 'pullRequestCommits' as const, repository: 'owner/app', number: 7 };
  const job = { kind: 'checkJob' as const, repository: 'owner/app', number: 7, job: 99 };
  const lines = { kind: 'codeLines' as const, repository: 'owner/app', path: 'src/Upload.java', ref: '4f50ae6', first: 141, last: 144 };
  expect(readRoute(readRequests([{ request: signed, query: commits }])[0].query)).toBe('/github/pull-requests/7/commits?repository=owner%2Fapp');
  expect(readRoute(readRequests([{ request: signed, query: job }])[0].query)).toBe('/github/pull-requests/7/jobs/99?repository=owner%2Fapp');
  expect(readRoute(readRequests([{ request: signed, query: lines }])[0].query))
    .toBe('/github/code-lines?repository=owner%2Fapp&path=src%2FUpload.java&ref=4f50ae6&first=141&last=144');
  for (const unsafe of [{ ...commits, repository: '../app' }, { ...job, job: 0 }, { ...lines, path: '../secrets' }, { ...lines, path: 'src//a' },
    { ...lines, ref: 'main\n' }, { ...lines, last: 140 }]) {
    expect(() => readRequests([{ request: signed, query: unsafe }])).toThrow();
  }

  const envelope = { version: 1, generatedAt: 2, truncated: false };
  const list = { ...envelope, repository: 'owner/app', number: 7, commits: [{ sha: 'abc', title: 'Fix the upload', author: 'sam', at: 3 }] };
  expect(JSON.parse(Buffer.from(readProjection(commits, list), 'base64').toString())).toEqual(list);
  expect(() => readProjection(commits, { ...list, number: 8 })).toThrow();
  const sheet = { ...envelope, repository: 'owner/app', number: 7, job: 99, log: 'error: tests failed',
    steps: [{ name: 'Test', status: 'completed', conclusion: 'failure', startedAt: 3, completedAt: null }] };
  expect(JSON.parse(Buffer.from(readProjection(job, sheet), 'base64').toString())).toEqual(sheet);
  expect(() => readProjection(job, { ...sheet, job: 98 })).toThrow();
  expect(() => readProjection(job, { ...sheet, log: 'x'.repeat(8193) })).toThrow();
  const code = { ...envelope, repository: 'owner/app', path: 'src/Upload.java', ref: '4f50ae6', first: 141, lines: ['a', 'b'] };
  expect(JSON.parse(Buffer.from(readProjection(lines, code), 'base64').toString())).toEqual(code);
  expect(() => readProjection(lines, { ...code, ref: 'main' })).toThrow();
  expect(() => readProjection(lines, { ...code, lines: ['a', 'b', 'c', 'd', 'e'] })).toThrow();
});

it('routes a Cloud host’s GitHub.com searches and issue page and keeps only the rows the phone shows', () => {
  const search = { kind: 'pullRequestSearch' as const, repositories: ['owner/app', 'owner/site.io'], involvement: 'reviewRequested', closed: false,
    text: 'fix upload', requester: true, after: null };
  expect(readRequests([{ request: signed, query: search }])).toEqual([{ request: signed, query: search }]);
  expect(readRoute(search)).toBe('/github/pull-requests?repository=owner%2Fapp&repository=owner%2Fsite.io&involvement=reviewRequested&closed=false'
    + '&text=fix+upload&requester=true');
  const issues = { kind: 'issueSearch' as const, repositories: ['owner/app'], involvement: 'mentioned', closed: true, text: '', after: 'Y3Vyc29y' };
  expect(readRoute(readRequests([{ request: signed, query: issues }])[0].query)).toBe('/github/issues?repository=owner%2Fapp&involvement=mentioned&closed=true&text=&after=Y3Vyc29y');
  const page = { kind: 'issue' as const, repository: 'owner/app', number: 12 };
  expect(readRoute(readRequests([{ request: signed, query: page }])[0].query)).toBe('/github/issues/12?repository=owner%2Fapp');
  for (const unsafe of [{ ...search, repositories: [] }, { ...search, repositories: ['owner/..'] }, { ...search, repositories: ['owner'] },
    { ...search, involvement: 'everyone' }, { ...search, text: 'a\nb' }, { ...issues, after: '' }, { ...page, repository: '../app' }, { ...page, number: 0 }]) {
    expect(() => readRequests([{ request: signed, query: unsafe }])).toThrow();
  }

  const row = { repository: 'owner/app', number: 7, title: 'Fix the upload', author: 'sam', state: 'open', draft: false, updatedAt: 1, endedAt: null,
    headSha: 'abc', requestedReviewers: ['core'], viewerRequested: true, reviewRequester: 'lee', checks: 'failing', checkCounts: { passed: 5, failed: 1, pending: 2 },
    comments: 3, labels: ['bug'], reviewDecision: null };
  const found = { version: 1, generatedAt: 2, truncated: false, viewer: 'alex', pullRequests: [row], next: 'bmV4dA' };
  expect(JSON.parse(Buffer.from(readProjection(search, { ...found, pullRequests: [{ ...row, url: 'https://github.com/owner/app/pull/7' }] }), 'base64').toString()))
    .toEqual(found);
  expect(() => readProjection(search, { ...found, pullRequests: Array(26).fill(row) })).toThrow();
  expect(() => readProjection(search, { ...found, pullRequests: [{ ...row, state: 'draft' }] })).toThrow();

  const issue = { repository: 'owner/app', number: 12, title: 'Uploads fail', author: 'ghost', closed: true, updatedAt: 3, labels: [], comments: 2,
    linkedPullRequests: 1 };
  const detail = { version: 1, generatedAt: 4, truncated: false, repository: 'owner/app', number: 12, issue, body: 'Large files fail.',
    url: 'https://github.com/owner/app/issues/12', comments: [{ author: 'sam', at: 5, body: 'Same here.' }], assignees: ['alex'], milestone: null,
    linked: [{ number: 7, title: 'Fix the upload', closed: true }] };
  expect(JSON.parse(Buffer.from(readProjection(page, detail), 'base64').toString())).toEqual(detail);
  expect(() => readProjection(page, { ...detail, repository: 'owner/other' })).toThrow();
  expect(() => readProjection(page, { ...detail, number: 13 })).toThrow();
  expect(JSON.parse(Buffer.from(readProjection(issues, { version: 1, generatedAt: 2, truncated: false, issues: [issue], next: null }), 'base64').toString()).issues)
    .toEqual([issue]);
});
