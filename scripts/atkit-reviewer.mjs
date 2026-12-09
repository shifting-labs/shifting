import { readFileSync } from 'node:fs';
import { mkdir, rename, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { dirname, isAbsolute, join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';

const SHA = /^(?:[0-9a-f]{40}|[0-9a-f]{64})$/;
const ENDED = new Set(['DONE', 'INCOMPLETE', 'STOPPED', 'FAILED', 'GONE']);
const TOKEN_FILE = join(homedir(), 'Library', 'Application Support', 'Shifting', 'desktop-session-token');

/** What AtKit tells a command reviewer through its environment, refused when it is not what AtKit gives. */
export function task(env) {
  const { ATKIT_REPOSITORY: repository = '', ATKIT_BASE: base = '', ATKIT_START: start = '', ATKIT_CUTOFF: cutoff = '', ATKIT_OUT: out = '' } = env;
  const pull = Number(env.ATKIT_PULL);
  if (!/^[^/\s]+\/[^/\s]+$/.test(repository)) throw new Error('ATKIT_REPOSITORY must be owner/name');
  if (!Number.isInteger(pull) || pull <= 0) throw new Error('ATKIT_PULL must be a pull request number');
  if (!SHA.test(base) || !SHA.test(start)) throw new Error('ATKIT_BASE and ATKIT_START must be full commit ids');
  if (Number.isNaN(Date.parse(cutoff))) throw new Error('ATKIT_CUTOFF must be a time');
  if (!isAbsolute(out)) throw new Error('ATKIT_OUT must be an absolute path');
  return { repository, pull, base, start, cutoff, out };
}

/** The command line: memory on or off, the minutes it gives the review, and the workspace when more than one watches the repository. */
export function options(argv) {
  const { values } = parseArgs({ args: argv, options: { memory: { type: 'boolean', default: false }, minutes: { type: 'string' }, workspace: { type: 'string' } } });
  const minutes = Number(values.minutes);
  // AtKit kills this command's whole process group at the experiment's limit, which no handler can catch, and it does not say the limit.
  if (!(minutes > 0)) throw new Error('--minutes is required: a time under the experiment\'s limit, after which the review is stopped');
  return { memory: values.memory, minutes, workspace: values.workspace };
}

/** The selected findings in the shape GitHub takes to create a review, each as Shifting would post it. */
export function githubReview(start, result) {
  const placed = finding => finding.path && finding.endLine;
  return {
    commit_id: start,
    body: result.side.findings.filter(finding => !placed(finding)).map(finding => finding.body.trim()).join('\n\n'),
    comments: result.side.findings.filter(placed).map(finding => ({
      path: finding.path,
      line: finding.endLine,
      ...(finding.startLine !== finding.endLine ? { start_line: finding.startLine } : {}),
      side: finding.side,
      body: finding.body.trim(),
    })),
    usage: { input: result.tokens.input, output: result.tokens.output },
  };
}

/**
 * Reviews the change AtKit names with one replay side of the running Shifting backend, waits for it, and writes the review to ATKIT_OUT.
 * Returns the exit code: 0 once a finished review is written, 1 when the review did not finish, and nothing is written then.
 */
export async function review(env, argv, { readToken = readTokenFile, pollMs = 10_000, retryMs = 2_000, signals = process, log = console.log } = {}) {
  const asked = task(env);
  const { memory, minutes, workspace } = options(argv);
  const api = { url: (env.SHIFTING_BACKEND_URL || `http://127.0.0.1:${env.SHIFTING_BACKEND_PORT || '9527'}`).replace(/\/$/, ''),
    token: env.SHIFTING_DESKTOP_SESSION_TOKEN || readToken(), retryMs };
  if (!api.token) throw new Error('No desktop session token found; start the backend with ./dev.sh or set SHIFTING_DESKTOP_SESSION_TOKEN');
  const deadline = Date.now() + minutes * 60_000;
  let interrupted;
  const wake = new AbortController();
  const listeners = ['SIGINT', 'SIGTERM'].map(name => [name, () => {
    interrupted = name;
    wake.abort();
  }]);
  listeners.forEach(([name, listener]) => signals.once(name, listener));
  try {
    const workspaceId = workspace ?? await findWorkspace(api, asked.repository);
    let result = await call(api, 'POST', '/api/agent-review/replays/sides',
      { workspaceId, repo: asked.repository, number: asked.pull, head: asked.start, mergeBase: asked.base, cutoff: asked.cutoff, memory });
    const reviewId = result.side.reviewId;
    log(`Review ${reviewId} runs on ${[result.lane, result.model, result.effort && `${result.effort} effort`].filter(Boolean).join(', ')}, memory ${memory ? 'on' : 'off'}.`);
    const stop = async why => {
      log(`${why} Stopping review ${reviewId}.`);
      await call(api, 'POST', `/api/agent-review/${encodeURIComponent(reviewId)}/stop`).catch(failure => log(`It could not be stopped: ${failure.message}`));
      return 1;
    };
    try {
      while (!ENDED.has(result.side.state)) {
        if (interrupted) return await stop(`${interrupted} came.`);
        // No person helps a reviewer during an experiment, so a review that needs an answer cannot go on.
        if (result.side.waiting) return await stop('The review waits for an approval.');
        if (Date.now() >= deadline) return await stop(`The review ran past ${minutes} minutes.`);
        await sleep(pollMs, undefined, { signal: wake.signal }).catch(() => {});
        if (!interrupted) {
          result = await call(api, 'GET', `/api/agent-review/replays/sides/${encodeURIComponent(reviewId)}?workspaceId=${encodeURIComponent(workspaceId)}`);
        }
      }
    } catch (failure) {
      await stop(`Reading the review failed: ${failure.message}.`);
      throw failure;
    }
    const { input, cachedInput, output } = result.tokens;
    log(`The review ended ${result.side.state}${result.side.outcome ? `: ${result.side.outcome}` : ''}. It used ${input} input tokens, ${cachedInput} of them cached, and ${output} output tokens.`);
    if (result.side.state !== 'DONE') return 1;
    await mkdir(dirname(asked.out), { recursive: true });
    const written = `${asked.out}.${process.pid}.tmp`;
    await writeFile(written, JSON.stringify(githubReview(asked.start, result), null, 2) + '\n');
    await rename(written, asked.out);
    return 0;
  } finally {
    listeners.forEach(([name, listener]) => signals.off(name, listener));
  }
}

async function findWorkspace(api, repository) {
  const matching = (await call(api, 'GET', '/api/workspaces'))
    .filter(one => `${one.monitoredOwner}/${one.monitoredRepo}`.toLowerCase() === repository.toLowerCase());
  if (matching.length === 1) return matching[0].id;
  throw new Error(matching.length === 0 ? `No Shifting workspace watches ${repository}`
    : `${matching.length} Shifting workspaces watch ${repository}; name one with --workspace: ${matching.map(one => one.id).join(', ')}`);
}

/** One request to the backend; a refused connection or a 503, as while the backend starts, is tried again for up to a minute. */
async function call(api, method, path, body) {
  const until = Date.now() + 60_000;
  for (;;) {
    let response;
    try {
      response = await fetch(api.url + path, { method, headers: { 'X-Shifting-Session': api.token, 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body) });
    } catch (failure) {
      if (Date.now() < until) {
        await sleep(api.retryMs);
        continue;
      }
      throw new Error(`Shifting's backend at ${api.url} did not answer: ${failure.message}`);
    }
    if (response.status === 503 && Date.now() < until) {
      await sleep(api.retryMs);
      continue;
    }
    const text = await response.text();
    if (!response.ok) throw new Error(`${method} ${path} answered ${response.status}: ${text}`);
    return text ? JSON.parse(text) : undefined;
  }
}

function readTokenFile() {
  try {
    return readFileSync(TOKEN_FILE, 'utf8').trim();
  } catch {
    return '';
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    process.exitCode = await review(process.env, process.argv.slice(2));
  } catch (failure) {
    console.error(failure.message);
    process.exitCode = 1;
  }
}
