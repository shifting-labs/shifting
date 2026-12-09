import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtemp, readFile, rm, stat } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { options, review, task } from './atkit-reviewer.mjs';

const START = 'a'.repeat(40);
const BASE = 'b'.repeat(40);
const TOKENS = { input: 1500, cachedInput: 900, output: 35 };

/** A backend that answers as Shifting's does: its workspaces, a side it starts, then the side's states in turn, and Stop. */
async function backend(states, { workspaces = [{ id: 'workspace-1', monitoredOwner: 'Owner', monitoredRepo: 'Repository' }], busyFirst = false } = {}) {
  const seen = { requests: [], started: [], stopped: [] };
  let busy = busyFirst;
  const server = createServer(async (request, response) => {
    let body = '';
    for await (const chunk of request) body += chunk;
    seen.requests.push({ method: request.method, url: request.url, headers: request.headers });
    const reply = (status, value) => {
      response.writeHead(status, { 'Content-Type': 'application/json' });
      response.end(value === undefined ? '' : JSON.stringify(value));
    };
    if (busy) {
      busy = false;
      return reply(503, { message: 'Agent startup recovery is not complete' });
    }
    if (request.method === 'GET' && request.url === '/api/workspaces') return reply(200, workspaces);
    if (request.method === 'POST' && request.url === '/api/agent-review/replays/sides') {
      seen.started.push(JSON.parse(body));
      return reply(200, side({ state: 'RUNNING' }));
    }
    if (request.method === 'GET' && request.url.startsWith('/api/agent-review/replays/sides/review-1?workspaceId=')) return reply(200, side(states.shift() ?? { state: 'RUNNING' }));
    if (request.method === 'POST' && request.url === '/api/agent-review/review-1/stop') {
      seen.stopped.push(request.url);
      return reply(200, {});
    }
    reply(404, { message: 'No such route' });
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  return { url: `http://127.0.0.1:${server.address().port}`, seen, close: () => new Promise(resolve => server.close(resolve)) };
}

function side({ state, waiting = false, findings = [] }) {
  return { side: { memory: false, reviewId: 'review-1', state, outcome: null, waiting, findings }, tokens: TOKENS, lane: 'claude', model: 'model', effort: 'high' };
}

function finding(path, side, startLine, endLine, body) {
  return { id: `finding-${startLine}`, label: 'F-1', title: 'Title', severity: 'medium', path, side, startLine, endLine, body };
}

async function folder() {
  return mkdtemp(join(tmpdir(), 'shifting-atkit-reviewer-'));
}

function environment(url, out) {
  return { ATKIT_REPOSITORY: 'owner/repository', ATKIT_PULL: '7', ATKIT_BASE: BASE, ATKIT_START: START, ATKIT_CUTOFF: '2026-10-02T10:00:00Z', ATKIT_OUT: out,
    SHIFTING_BACKEND_URL: url, SHIFTING_DESKTOP_SESSION_TOKEN: 'session-token' };
}

const quick = { pollMs: 1, retryMs: 1, signals: new EventEmitter(), log: () => {} };

test('lets go of its signal listeners once the review ends', async () => {
  const server = await backend([{ state: 'FAILED' }]);
  const place = await folder();
  try {
    assert.equal(await review(environment(server.url, join(place, 'review.json')), ['--minutes', '5'], quick), 1);
    assert.equal(quick.signals.listenerCount('SIGTERM') + quick.signals.listenerCount('SIGINT'), 0);
  } finally {
    await server.close();
    await rm(place, { recursive: true, force: true });
  }
});

test('writes the selected findings as GitHub takes a review, with the review\'s tokens', async () => {
  const found = [
    finding('src/Cache.java', 'RIGHT', 42, 42, ' This drops the last entry. '),
    finding('src/Cache.java', 'RIGHT', 10, 14, 'These lines repeat the lookup.'),
    finding('src/Old.java', 'LEFT', 3, 3, 'The removed check still matters.'),
    finding(null, null, null, null, 'The change needs a test of eviction.'),
    finding(null, null, null, null, 'Its commit message names the wrong class.'),
  ];
  const server = await backend([{ state: 'RUNNING' }, { state: 'DONE', findings: found }], { busyFirst: true });
  const place = await folder();
  try {
    const out = join(place, '.atkit', 'review.json');

    assert.equal(await review(environment(server.url, out), ['--minutes', '5'], quick), 0);

    assert.deepEqual(JSON.parse(await readFile(out, 'utf8')), {
      commit_id: START,
      body: 'The change needs a test of eviction.\n\nIts commit message names the wrong class.',
      comments: [
        { path: 'src/Cache.java', line: 42, side: 'RIGHT', body: 'This drops the last entry.' },
        { path: 'src/Cache.java', line: 14, start_line: 10, side: 'RIGHT', body: 'These lines repeat the lookup.' },
        { path: 'src/Old.java', line: 3, side: 'LEFT', body: 'The removed check still matters.' },
      ],
      usage: { input: 1500, output: 35 },
    });
    assert.deepEqual(server.seen.started,
      [{ workspaceId: 'workspace-1', repo: 'owner/repository', number: 7, head: START, mergeBase: BASE, cutoff: '2026-10-02T10:00:00Z', memory: false }]);
    for (const { headers } of server.seen.requests) {
      assert.equal(headers['x-shifting-session'], 'session-token');
      // The backend refuses a request that carries a browser's Origin.
      assert.equal(headers.origin, undefined);
    }
    assert.deepEqual(server.seen.stopped, []);
  } finally {
    await server.close();
    await rm(place, { recursive: true, force: true });
  }
});

test('writes nothing and fails when the review does not finish', async () => {
  for (const state of ['FAILED', 'INCOMPLETE', 'STOPPED', 'GONE']) {
    const server = await backend([{ state }]);
    const place = await folder();
    try {
      const out = join(place, 'review.json');
      assert.equal(await review(environment(server.url, out), ['--minutes', '5'], quick), 1);
      await assert.rejects(stat(out), { code: 'ENOENT' });
    } finally {
      await server.close();
      await rm(place, { recursive: true, force: true });
    }
  }
});

test('stops the review when it waits for an approval, runs past its minutes, or a signal comes', async () => {
  const runs = [
    [[{ state: 'RUNNING', waiting: true }], ['--minutes', '5'], quick],
    [[], ['--minutes', '0.000001'], quick],
    [[], ['--minutes', '5'], { ...quick, pollMs: 60_000, signals: Object.assign(new EventEmitter(), { delay: true }) }],
  ];
  for (const [states, argv, settings] of runs) {
    const server = await backend(states);
    const place = await folder();
    try {
      const out = join(place, 'review.json');
      const running = review(environment(server.url, out), argv, settings);
      if (settings.signals.delay) {
        while (server.seen.started.length === 0) await new Promise(resolve => setTimeout(resolve, 5));
        settings.signals.emit('SIGTERM');
      }
      assert.equal(await running, 1);
      assert.deepEqual(server.seen.stopped, ['/api/agent-review/review-1/stop']);
      await assert.rejects(stat(out), { code: 'ENOENT' });
    } finally {
      await server.close();
      await rm(place, { recursive: true, force: true });
    }
  }
});

test('finds the workspace whatever its case, and needs one named when two watch the repository', async () => {
  const two = [{ id: 'workspace-1', monitoredOwner: 'owner', monitoredRepo: 'repository' }, { id: 'workspace-2', monitoredOwner: 'OWNER', monitoredRepo: 'Repository' }];
  const server = await backend([{ state: 'DONE' }], { workspaces: two });
  const place = await folder();
  try {
    const out = join(place, 'review.json');
    await assert.rejects(review(environment(server.url, out), ['--minutes', '5'], quick), /2 Shifting workspaces watch owner\/repository; name one with --workspace/);
    assert.equal(await review(environment(server.url, out), ['--minutes', '5', '--workspace', 'workspace-2'], quick), 0);
    assert.equal(server.seen.started.at(-1).workspaceId, 'workspace-2');
  } finally {
    await server.close();
    await rm(place, { recursive: true, force: true });
  }
});

test('refuses what AtKit never gives, and runs only with a time of its own', () => {
  const given = environment('http://127.0.0.1:9', '/tmp/review.json');
  assert.deepEqual(task(given), { repository: 'owner/repository', pull: 7, base: BASE, start: START, cutoff: '2026-10-02T10:00:00Z', out: '/tmp/review.json' });
  assert.throws(() => task({ ...given, ATKIT_OUT: undefined }), /ATKIT_OUT must be an absolute path/);
  assert.throws(() => task({ ...given, ATKIT_START: 'abc1234' }), /ATKIT_BASE and ATKIT_START must be full commit ids/);
  assert.throws(() => task({ ...given, ATKIT_PULL: '0' }), /ATKIT_PULL/);
  assert.throws(() => options([]), /--minutes is required/);
  assert.deepEqual(options(['--minutes', '40', '--memory']), { memory: true, minutes: 40, workspace: undefined });
});
