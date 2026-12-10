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
import { readProjection, readRequests, readRoute } from './readTransport';

const taskID = 'd8d2cb88-1636-48bd-8221-e45d0d3fdf9e';
const reference = { kind: 'task', workspaceID: 'workspace', hostingAccountID: 8, hostingRepositoryID: 70, taskID, workItemID: null,
  number: null, title: 'Check the retry behavior', state: 'RUNNING' };
const subject = { kind: 'pullRequest', state: 'open', ref: 'owner/repo#41', title: 'Retry storage reads', author: 'riley', workspaceID: 'workspace', number: 41,
  taskID: null, workItemID: null, ticket: null, url: null };
const ticket = { ...subject, kind: 'jira', ref: 'STOR-88', title: 'Manifest stats are missing', author: null, number: null, ticket: { cloudID: 'cloud', issueID: '10088' } };
const option = { id: 'allowOnce', label: 'Allow once', done: 'Allowed once', confirm: null, opens: false };
const dismiss = { id: 'dismiss', label: 'Dismiss', done: 'Dismissed', confirm: null, opens: false };
const finding = { id: 'finding', label: 'F-1', severity: 'high', title: 'Backoff passes the lock timeout', body: 'Cap it.', place: 'commit.py:212',
  anchor: { path: 'plugin/storage/commit.py', side: 'RIGHT', line: 212, head: 'a'.repeat(40) }, suggestion: 'delay = min(delay, 19)', revision: 1, version: 3, resolved: false, postable: true, messages: [{ mine: true, text: 'Everywhere?', at: 1 }], replying: true };
const card = { id: `decision:${taskID}`, kind: 'approval', subject, links: [ticket], taskID, deadline: 300001, since: 1, verdict: 'Claude wants to run the catalog tests.',
  command: './mvnw test -pl :catalog', facts: [{ icon: 'globe', text: 'network access', tone: 'warn', mono: false }], options: [option], dismiss, context: [],
  asked: 'Claude · your task', draft: null, reviewID: null, findings: [], thread: null, pull: { commits: null, files: 6, additions: 420, deletions: 30 },
  group: null, size: null, by: null, later: [], parts: [] };
const queued = { ...card, id: 'pick:pr:owner/repo#41', kind: 'reviewAgain', taskID: null, deadline: null, command: null, facts: [], asked: null,
  options: [{ ...option, id: 'review', label: 'Re-review', done: 'Re-review started' }], dismiss: null, group: 'people', size: 'M', by: 'riley',
  later: [{ id: 'later:push', label: 'Next push', hint: 'when new commits are pushed', done: 'Set aside until the next push' },
    { id: 'less', label: 'Not interested', hint: 'out for a year', done: 'Not interested' }],
  parts: [{ kind: 'summary', label: null, text: 'Retries reads.', people: [], place: null },
    { kind: 'quote', label: null, text: 'Capped at 30 s now.', people: ['riley'], place: 'RetryingReader.java:57' },
    { kind: 'commit', label: 'a1b2c3d', text: 'Cap the backoff', people: [], place: null }, { kind: 'check', label: null, text: 'lint', people: [], place: null },
    { kind: 'row', label: 'Approved by', text: '', people: ['sam', 'jordan.k'], place: null }] };
const pick = { id: 'pick:pr:owner/repo#44', reason: 'asked', upNext: false, subject, links: [], size: 'M', since: 1, title: 'Retry storage reads', why: 'riley pushed fixes',
  primary: { ...option, id: 'review', label: 'Re-review', done: 'Re-review started' }, less: true, thread: taskID };
const home = { version: 2, generatedAt: 2, day: '2026-01-02', cards: [card, { ...card, id: 'result:review', kind: 'review', reviewID: 'review', findings: [finding] }],
  picks: [pick], done: 1, tomorrow: 1,
  yourDay: { id: 'day:2026-01-02', day: '2026-01-02', verdict: '1 finished.', finished: [{ kind: 'shipped', text: 'Merged Cache manifest lists', key: 'owner/repo#36' }],
    open: [{ kind: 'tomorrow', text: 'Add Parquet stats', key: null }], worth: null },
  rows: [{ id: `row:${taskID}`, taskID, workspaceID: 'workspace', title: 'Add retry budget', step: 'Editing StorageClient.java', startedAt: 1,
    stuck: { since: 1, action: { ...option, id: 'stop', label: 'Stop this turn', done: 'Stopped' } }, links: [subject] }],
  work: [{ id: 'pick:pr:owner/repo#36', kind: 'done', outcome: 'Merged', subject, title: 'Cache manifest lists', at: 1, where: 'phone' }],
  decisions: [{ id: 'd-1', card: 'approval:a1', outcome: 'Approved', option: null, tone: 'success', verdict: 'Run the migration?', key: 'repo#41', options: ['Approve', 'Deny'],
    chosen: 0, where: 'mac', at: 1, failed: null }] };
const conversation = { id: taskID, title: 'Current chat', updatedAt: 1, expiresAt: 86400000, runningReplyID: null };
const message = { id: 'message', kind: 'REPLY', text: 'A bounded reply', at: 1, truncated: false, navigation: null, references: [reference],
  proposal: null, result: null, report: null };
const messagesQuery = { kind: 'messages' as const, conversationID: conversation.id, limit: 30 };
const projectMessages = (messages: unknown[]) => JSON.parse(Buffer.from(readProjection(messagesQuery,
  { version: 1, generatedAt: 2, truncated: false, conversation, messages }), 'base64').toString()).messages;

it('routes Home through one fixed read and strips what an option does and future private fields', () => {
  const signed = { payload: 'YQ==', signature: 'YQ==' };
  expect(readRequests([{ request: signed, query: { kind: 'assistantHome', url: '/execute' } }])).toEqual([{ request: signed, query: { kind: 'assistantHome' } }]);
  expect(readRoute({ kind: 'assistantHome' })).toBe('/assistant/home');
  const encoded = readProjection({ kind: 'assistantHome' }, { ...home, providerSession: 'private',
    cards: [{ ...card, approvalToken: 'private', options: [{ ...option, reason: 'dropped', act: { approvalId: 'private' } }], answer: { id: 'answer' },
      findings: [{ ...finding, anchor: { ...finding.anchor, excerpt: ['private'] } }], pull: { ...card.pull, body: 'private' } }] });
  expect(JSON.parse(Buffer.from(encoded, 'base64').toString())).toEqual({ ...home, cards: [{ ...card, findings: [finding] }] });
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, home), 'base64').toString())).toEqual(home);
});

it('passes every Decide kind through, an ask with no known time, and a card with a full pull request size or none, and a finding on no line', () => {
  for (const passed of [{ ...home, cards: [{ ...card, kind: 'outdated' }] }, { ...home, cards: [{ ...card, kind: 'fyi', since: null }] },
    { ...home, cards: [{ ...card, kind: 'close' }] },
    { ...home, cards: [{ ...card, pull: { ...card.pull, commits: 3, files: null } }, { ...card, pull: null }] },
    { ...home, cards: [{ ...card, findings: [{ ...finding, place: null, anchor: null }, { ...finding, anchor: { ...finding.anchor, side: 'LEFT' } }] }] }]) {
    expect(JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, passed), 'base64').toString())).toEqual(passed);
  }
});

it('passes the whole waiting queue: each kind, its people, Later and its Context, with no Dismiss on the user’s own work', () => {
  const kinds = ['reviewRequest', 'reviewAgain', 'mention', 'reply', 'changesRequested', 'checkFailed', 'markReady', 'readyToMerge', 'yourPull', 'assigned'];
  const passed = { ...home, cards: Array.from({ length: 30 }, (_, index) => ({ ...queued, id: `pick:pr:owner/repo#${index}`, kind: kinds[index % kinds.length],
    group: index % 2 === 0 ? 'people' : 'work' })) };
  expect(JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, passed), 'base64').toString())).toEqual(passed);
});

it('sends a workspace by the same id in Home and in the catalog, which the phone matches exactly', () => {
  const workspace = { name: 'Repository', repository: 'owner/repo', watched: true, hostingAccountID: 8, hostingRepositoryID: 70, provider: 'GITHUB',
    serverHost: 'github.com', lastMetadataSyncAt: null, hostingLogin: 'riley' };
  for (const id of ['workspace', '7C9E6679-7425-40DE-944B-E07FC1F90AE7', '7c9e6679-7425-40de-944b-e07fc1f90ae7', 'Owner.Repo:1']) {
    const catalog = { version: 1, generatedAt: 1, truncated: false, workspaces: [{ ...workspace, id }], circles: [], mac: { model: null, version: '0.6.0' } };
    const listed = JSON.parse(Buffer.from(readProjection({ kind: 'catalog' }, catalog), 'base64').toString()).workspaces[0].id;
    const passed = JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, { ...home, picks: [{ ...pick, subject: { ...subject, workspaceID: id } }] }), 'base64').toString());
    expect([listed, passed.picks[0].subject.workspaceID]).toEqual([id, id]);
  }
});

it('passes the page of a pull request outside the watched repositories, and leaves out any other address without losing Home', () => {
  const shown = (url: unknown) => {
    const sent = { ...subject, workspaceID: null, url };
    const passed = JSON.parse(Buffer.from(readProjection({ kind: 'assistantHome' }, { ...home, picks: [{ ...pick, subject: sent, links: [sent] }] }), 'base64').toString());
    expect(passed.picks[0].links[0].url).toBe(passed.picks[0].subject.url);
    expect(passed.cards).toHaveLength(2);
    return passed.picks[0].subject.url;
  };
  for (const url of ['https://github.com/other/repo/pull/41', 'https://github.example.com:8443/other/repo/pull/41', 'https://gitlab.example.com/git/group/app/-/merge_requests/9']) {
    expect(shown(url)).toBe(url);
  }
  for (const url of [undefined, null, 41, '', 'other/repo#41', 'http://github.com/other/repo/pull/41', 'javascript:alert(1)', 'https://', 'https://sam:secret@github.com/other/repo/pull/41',
    'https://github.com/other/repo/pull/41?next=https://example.com', 'https://github.com/other/repo/pull/41#top', 'https://github.com/other/repo/pull/41\nx',
    'https://github.com\\@example.com/pull/41', `https://github.com/${'r'.repeat(1024)}/pull/41`]) {
    expect(shown(url), String(url)).toBeNull();
  }
});

it('rejects excessive cards, unknown kinds and tones, unsafe option ids and over-long text', () => {
  for (const patch of [{ cards: Array(101).fill(card) }, { picks: Array(13).fill(home.picks[0]) }, { rows: Array(21).fill(home.rows[0]) },
    { cards: [{ ...queued, group: 'team' }] }, { cards: [{ ...queued, size: 'XXL' }] }, { cards: [{ ...queued, by: 'riley smith' }] }, { cards: [{ ...queued, later: Array(6).fill(queued.later[0]) }] },
    { cards: [{ ...queued, later: [{ ...queued.later[0], id: 'later push' }] }] }, { cards: [{ ...queued, parts: [{ ...queued.parts[0], kind: 'guess' }] }] },
    { cards: [{ ...queued, parts: [{ ...queued.parts[1], people: ['-riley'] }] }] }, { cards: [{ ...queued, parts: Array(13).fill(queued.parts[0]) }] },
    { cards: [{ ...queued, parts: [{ ...queued.parts[0], text: 'x'.repeat(1001) }] }] }, { cards: [{ ...queued, later: undefined }] },
    { cards: [{ ...card, kind: 'guess' }] }, { cards: [{ ...card, facts: [{ ...card.facts[0], tone: 'loud' }] }] },
    { cards: [{ ...card, options: [option, option, option, option] }] }, { cards: [{ ...card, options: [{ ...option, id: 'allow once' }] }] },
    { cards: [{ ...card, verdict: 'x'.repeat(401) }] }, { cards: [{ ...card, subject: { ...subject, state: 'stale' } }] },
    { cards: [{ ...card, subject: { ...subject, title: 'x'.repeat(401) } }] }, { cards: [{ ...card, subject: { ...subject, title: undefined } }] },
    { cards: [{ ...card, taskID: 'not-a-task' }] }, { cards: [{ ...card, kind: 'rereview' }] }, { cards: [{ ...card, links: Array(7).fill(subject) }] },
    ...[{ path: '' }, { path: `${'d/'.repeat(1100)}commit.py` }, { path: 'plugin/\ncommit.py' }, { side: 'BOTH' }, { line: 0 }, { head: 'main' }]
      .map(bad => ({ cards: [{ ...card, findings: [{ ...finding, anchor: { ...finding.anchor, ...bad } }] }] })),
    { cards: [{ ...card, findings: Array(11).fill(finding) }] }, { cards: [{ ...card, pull: undefined }] }, { cards: [{ ...card, pull: { ...card.pull, additions: -1 } }] },
    { cards: [{ ...card, pull: { ...card.pull, files: undefined } }] }, { picks: [{ ...pick, reason: 'guess' }] }, { picks: [{ ...pick, size: 'XXL' }] }, { picks: [{ ...pick, less: 'yes' }] },
    { decisions: [{ ...home.decisions[0], where: 'cloud' }] }, { decisions: Array(41).fill(home.decisions[0]) },
    { day: 'yesterday' }, { version: 1 }]) {
    expect(() => readProjection({ kind: 'assistantHome' }, { ...home, ...patch })).toThrow();
  }
});

it('rejects mixed or incomplete reference scope', () => {
  for (const patch of [{ hostingAccountID: null }, { taskID: 'not-a-task' }, { workItemID: 'also-work' }, { kind: 'pullRequest', taskID: null, number: 7, hostingRepositoryID: null },
    { kind: 'workItem', taskID: null, workItemID: 'work', number: 7 }, { workspaceID: '' }]) {
    expect(() => projectMessages([{ ...message, references: [{ ...reference, ...patch }] }])).toThrow();
  }
});

it('preserves scoped task, work and PR references with structured proposal and outcome facts', () => {
  const work = { ...reference, kind: 'workItem', taskID: null, workItemID: 'work', hostingAccountID: null, hostingRepositoryID: null };
  const pr = { ...reference, kind: 'pullRequest', taskID: null, number: 7 };
  const proposal = { kind: 'DRAFT', body: 'The proposed work', repository: 'example/project', workspaceID: 'workspace', workItemID: 'work', truncated: false };
  const result = { operation: 'START_TASK', outcome: 'REFUSED', detail: 'The task requires a ready provider.' };
  const report = { state: 'RESULT_READY', assessment: 'The stored result is ready.', outcome: 'Ready to inspect.', offer: 'PUSH', sourceTurnID: 'turn' };
  const values = [{ ...message, kind: 'DRAFT', proposal, references: [work] }, { ...message, kind: 'RECEIPT', result, references: [pr] }, { ...message, kind: 'REPORT', report }];
  expect(projectMessages(values.map(value => ({ ...value, fullHistory: 'private' })))).toEqual(values);
});

it('keeps actions out of structured results and rejects mixed message kinds or over-limit references', () => {
  const result = { operation: 'START_TASK', outcome: 'DONE', detail: null, command: 'private', originalPrompt: 'private' };
  expect(projectMessages([{ ...message, kind: 'RECEIPT', result }])[0].result).toEqual({ operation: 'START_TASK', outcome: 'DONE', detail: null });
  expect(() => projectMessages([{ ...message, result }])).toThrow();
  expect(() => projectMessages([{ ...message, kind: 'RECEIPT', result: { ...result, outcome: 'ACCEPTED' } }])).toThrow();
  expect(() => projectMessages([{ ...message, references: Array(11).fill(reference) }])).toThrow();
  expect(() => projectMessages([{ ...message, kind: 'DRAFT', proposal: { kind: 'RULE', body: '', repository: null, workspaceID: null, workItemID: null, truncated: false } }])).toThrow();
});
