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
import type { BriefDto, BriefRulesDto } from '../../artifacts/contracts';
import type { AgentReviewDto, ReviewDraftItemDto, ReviewFindingDto, ReviewMessageDto, ReviewRunDto } from '../agent-review/contracts';
import { reviewDraftFixture, reviewFixture } from '../agent-review/fixtures/review';

/** One invented pull request, drawn in every state its Summary has; nothing here is a real review. */
export const SAMPLE_HEAD = 'f9e8d7c0a1b2c3d4e5f60718293a4b5c6d7e8f90';
const BRIEF_HEAD = 'a1b2c3d0a1b2c3d4e5f60718293a4b5c6d7e8f91';
const TODAY = '2026-11-29T14:32:00Z';

export const SAMPLE_RULES: BriefRulesDto = {
  everywhere: 'Network calls that retry must rebuild their request body.\nEvery network call has a timeout.\nNew config has one source of truth.',
  repository: 'Uploads never report success before the checksum matches.\nA change to the public upload API comes with a docs change.',
  builtIn: [],
};

export const NO_BRIEF: BriefDto = { artifactId: null, writingSince: null, failure: null, pages: [] };
export const SAMPLE_BRIEF: BriefDto = { artifactId: 'artifact-1', writingSince: null, failure: null, pages: [
  { id: 'v1', key: 'p1', version: 1, title: 'Uploads retry failed chunks', commit: '9f8e7d60a1b2c3d4e5f60718293a4b5c6d7e8f92', writtenAt: '2026-11-29T10:00:00Z', turnId: null,
    verdict: 'GOOD' },
  { id: 'v2', key: 'p1', version: 2, title: 'Uploads retry failed chunks up to three times, and resume interrupted multipart sessions', commit: BRIEF_HEAD,
    writtenAt: '2026-11-29T14:05:00Z', turnId: null, verdict: 'NOT_GOOD' },
] };

const UPLOAD = 'src/main/java/com/example/storage/upload/';
const F1_CODE = [
  '  public UploadResult upload(Chunk chunk) throws IOException {',
  '    InputStream body = chunk.source().open();',
  '    boolean verify = true;',
  '    for (int attempt = 1; attempt <= policy.maxAttempts(); attempt++) {',
  '      try {',
  '        Response response = transport.put(chunk.url(), body, chunk.length());',
  '        if (verify) {',
  '          checksums.verify(chunk, response.etag());',
  '        }',
  '        return UploadResult.stored(chunk, response);',
  '      } catch (TransientUploadException e) {',
  '        verify = false;',
  '        listener.retrying(chunk, attempt, e);',
  '        sleeper.sleep(policy.backoff(attempt));',
  '      }',
  '    }',
  '    throw new UploadFailedException(chunk, policy.maxAttempts());',
  '  }',
  '',
  '  private void release(Chunk chunk) {',
];

type Sample = Partial<ReviewFindingDto> & { n: number; severity: string; body: string; at?: [string, number, number]; code?: string[]; added?: number[] };

const SAMPLES: Sample[] = [
  { n: 1, severity: 'Critical', at: [`${UPLOAD}Uploader.java`, 88, 107], code: F1_CODE, added: [90, 93, 94, 95, 96, 99, 100, 101], revision: 2,
    body: '`upload()` retries every failed chunk, but the retry loop reuses the same `InputStream` after the first attempt has already read from it. On the second try the '
      + 'request body starts mid-chunk, so the server stores a shorter chunk, and the checksum check on line 95 is skipped because `verify` is only true on the first attempt. '
      + 'The result is a file that reports success and is silently corrupt.\n\nCould we reopen the stream from `chunk.source()` on each attempt, or buffer the chunk once and '
      + 'send the buffer? Either way, please add a test where the first attempt fails after writing half the body, and assert that the stored checksum matches the original.',
    walkthrough: '1. `upload()` opens the chunk’s stream once, before the loop.\n2. `transport.put()` reads from `body` until the server stops accepting bytes. A timeout '
      + 'mid-write leaves the stream positioned after the bytes already sent.\n3. The catch block sets `verify = false` and sleeps. Nothing resets or reopens `body`.\n'
      + '4. Attempt 2 sends only the rest of the chunk.\n5. Because `verify` is false, `checksums.verify()` never runs, and `UploadResult.stored()` reports success.',
    evidence: [
      { ref: 'E1', source: 'Uploader.java:89', provenance: 'source read from the frozen head', excerpt: '89      InputStream body = chunk.source().open();', explanation: 'the stream is opened once, outside the loop' },
      { ref: 'E2', source: 'HttpTransport.java:212', provenance: 'source read from the frozen head', excerpt: '212     throw new WriteTimeoutException(sent, length);', explanation: 'write timeout fires after partial writes' },
      { ref: 'E3', source: 'ChunkSource.java:18', provenance: 'source read from the frozen head', excerpt: '18    InputStream open() throws IOException;', explanation: 'open() returns a fresh stream each call' },
      { ref: 'E4', source: 'UploaderTest.java:140', provenance: 'source read from the frozen head', excerpt: '140   when(transport.put(any(), any(), anyLong())).thenThrow(timeout).thenReturn(ok);', explanation: 'the retry test never fails mid-body' },
    ],
    memories: [{ id: 'M-12', line: 'Retries must rebuild the request body on every attempt.' }, { id: 'M-31', line: 'Tests for network code use FakeTransport, not mocks.' }] },
  { n: 2, severity: 'High', at: ['src/upload/retry/RetryPolicy.java', 41, 47], code: ['  public Duration backoff(int attempt) {', '    return Duration.ofMillis(base * (1L << (attempt - 1)));', '  }'], added: [42],
    body: '`backoff()` doubles the delay with no ceiling, so attempt 6 waits 64 s and attempt 9 waits over eight minutes. Cap it (the old code used 30 s) and add jitter so '
      + 'parallel chunks don’t retry in lockstep.' },
  { n: 3, severity: 'High', at: [`${UPLOAD}internal/multipart/MultipartSessionRegistry.java`, 212, 219],
    code: ['  Optional<Session> resume(Path source) {', '    return Optional.ofNullable(sessions.get(source.getFileName().toString()));', '  }'], added: [213],
    body: 'Resumed sessions are looked up by file name only. Two uploads of `report.csv` from different folders will resume each other’s parts. Key the registry by the source '
      + 'path and size, or by a content hash.' },
  { n: 4, severity: 'High', at: ['src/upload/http/HttpTransport.java', 198, 204], code: ['        .connectTimeout(10, SECONDS)'], added: [198],
    body: 'The write timeout was removed with the old client. A stalled connection now blocks the upload thread forever; restore `writeTimeout(30, SECONDS)`.' },
  { n: 5, severity: 'Medium',
    body: 'Nothing tells the user that a chunk is being retried. `UploadProgressListener.retrying()` is called but no listener implements it, so the progress bar freezes for up '
      + 'to a minute with no message.' },
  { n: 6, severity: 'Medium', at: ['src/upload/ChunkWriter.java', 57, 60],
    code: ['    while ((read = in.read(buffer)) != -1) {', '      out.write(buffer, 0, read);', '      out.flush();', '    }'], added: [59],
    body: '`flush()` is called inside the loop for every 8 KB buffer. On large chunks this triples the number of writes; flush once after the loop.' },
  { n: 7, severity: 'Medium', at: ['config/upload-defaults.yaml', 12, 14], code: ['upload:', '  max-attempts: 3', '  chunk-size: 8MiB'], added: [13],
    body: '`max-attempts: 3` here and `MAX_ATTEMPTS = 5` in `RetryPolicy` disagree. Read one from the other so the brief’s “three times” stays true.' },
  { n: 8, severity: 'Medium', at: ['src/test/java/com/example/storage/upload/UploaderTest.java', 140, 152],
    body: 'The new retry test uses `Mockito.mock(Transport.class)` and only checks the call count. Repository memory says network tests use `FakeTransport`; it can fail mid-body, '
      + 'which is the case that matters here.' },
  { n: 9, severity: 'Low', at: ['src/upload/UploadProgressListener.java', 22, 22],
    body: 'The Javadoc for `retrying()` says “before each attempt”; it is called after a failure, before the wait.' },
  { n: 10, severity: 'Medium', at: ['src/upload/Uploader.java', 131, 131], state: 'RESOLVED', stateReason: 'Handled in #491.', body: 'The checksum mismatch is logged at debug level.' },
  { n: 11, severity: 'Low', at: ['docs/uploads.md', 30, 34], state: 'RESOLVED', stateReason: 'Docs follow in a later pull request.', body: 'The docs still say uploads never retry.' },
  { n: 12, severity: 'Low', at: ['src/upload/retry/RetryPolicy.java', 12, 12], state: 'RESOLVED', stateReason: 'Not worth it here.', body: 'Make `RetryPolicy` a record.' },
  { n: 13, severity: 'Medium', at: ['src/upload/Uploader.java', 64, 64], state: 'WITHDRAWN', stateReason: 'The lock is released in finally on line 79.',
    body: 'The upload lock may never be released when `open()` throws.' },
];

function finding({ n, at, code, added, ...sample }: Sample, runId: string, headSha: string): ReviewFindingDto {
  return {
    id: `finding-${n}`, label: `F-${n}`, runId, origin: 'DISCUSSION', title: sample.body.replace(/`/g, '').split('. ')[0], walkthrough: null,
    path: at?.[0] ?? null, side: at === undefined ? null : 'RIGHT', startLine: at?.[1] ?? null, endLine: at?.[2] ?? null, range: at === undefined ? null : `R${at[1]}–R${at[2]}`,
    excerpt: code ?? [], addedLines: added, evidence: [], revision: 1, state: 'OPEN', stateReason: null, outdated: false, validatedHeadSha: headSha, version: 0,
    updatedAt: TODAY, memories: [], ...sample,
  };
}

function run(ordinal: number, headSha: string, overrides: Partial<ReviewRunDto> = {}): ReviewRunDto {
  const base = reviewFixture().runs[0];
  return { ...base, id: `run-${ordinal}`, ordinal, headSha, changedFiles: 41, turnIds: [`turn-${ordinal}`],
    commits: [{ sha: 'b7c41e20a1b2c3d4e5f60718293a4b5c6d7e8f93', message: 'Resume multipart sessions from the last confirmed part', author: 'sam' },
      { sha: headSha, message: 'Cap backoff and add jitter', author: 'sam' }],
    coverage: { complete: true, omissions: [], warnings: [], recordedAt: TODAY }, steps: [], createdAt: '2026-11-29T14:26:00Z', endedAt: TODAY, ...overrides };
}

const question = (id: string, findingId: string | null, author: 'USER' | 'AGENT', body: string, queuedInputId: string | null = null): ReviewMessageDto => ({
  id, findingId, author, body, targetRevision: 1, turnId: 'turn-ask', queuedInputId, createdAt: '2026-11-29T14:58:00Z' });

const draftItem = (source: ReviewFindingDto, overrides: Partial<ReviewDraftItemDto> = {}): ReviewDraftItemDto => ({
  id: `item-${source.id}`, source: 'AGENT_FINDING', findingId: source.id, findingRevision: source.revision, commitId: source.validatedHeadSha,
  path: source.path ?? '', side: 'RIGHT', line: source.endLine ?? 1, startLine: source.startLine, body: source.body, included: true, published: false, publication: null, ...overrides });

export type SummaryState = 'start' | 'writing' | 'brief' | 'main' | 'running' | 'none' | 'behind' | 'norules' | 'briefFail' | 'reviewFail' | 'waiting' | 'unwatched' | 'rounds'
  | 'askQueued' | 'askAnswered';

export const SUMMARY_STATES: SummaryState[] = ['start', 'writing', 'brief', 'main', 'running', 'none', 'behind', 'norules', 'briefFail', 'reviewFail', 'waiting', 'unwatched', 'rounds',
  'askQueued', 'askAnswered'];

/** What the Summary reads in one state: the review, the brief, the rules, and whether the repository is watched. */
export function summarySample(state: SummaryState): { review: AgentReviewDto | null; brief: BriefDto; rules: BriefRulesDto; watched: boolean } {
  const base = reviewFixture({ repo: 'owner/repo', number: 482, messages: [], observedHeadSha: SAMPLE_HEAD, latestCompletedRunId: 'run-1',
    task: { ...reviewFixture().task, laneId: 'claude', laneLabel: 'Claude' } });
  const accepted = run(1, SAMPLE_HEAD);
  const all = SAMPLES.map(sample => finding(sample, 'run-1', SAMPLE_HEAD));
  const f = (n: number) => all[n - 1];
  const full: AgentReviewDto = { ...base, runs: [{ ...accepted, coverage: { complete: true, omissions: [], warnings: ['A claim about `upload-defaults.yaml` could not be checked.'], recordedAt: TODAY },
    evidence: f(1).evidence }], findings: all,
  draft: reviewDraftFixture({ repo: 'owner/repo', number: 482, items: [draftItem(f(2)),
    draftItem(f(4), { published: true, publication: { state: 'PUBLISHED', url: 'https://github.com/owner/repo/pull/482#discussion_r1' } as ReviewDraftItemDto['publication'] })] }) };
  const live: AgentReviewDto = { ...base, latestCompletedRunId: null,
    runs: [run(1, SAMPLE_HEAD, { state: 'RUNNING', endedAt: null, coverage: null, steps: [{ number: 2, kind: 'COLLECT_EVIDENCE', repair: false, investigation: null, validation: null }] })],
    findings: [f(1), f(3), f(6)].map(each => ({ ...each, origin: 'AUTOMATIC' as const })),
    activeTurn: { id: 'turn-1', state: 'RUNNING', startedAt: '2026-11-29T14:26:00Z', cancellationRequestedAt: null }, task: { ...base.task, mutationClaim: 'TURN' } };
  const asked = [question('q1', null, 'USER', 'Of the twelve findings, which would you fix before merging, and which can wait for a follow-up?')];
  const reviews: Partial<Record<SummaryState, AgentReviewDto | null>> = {
    start: null, writing: null, brief: null, unwatched: null,
    running: live,
    none: { ...base, runs: [accepted], findings: [f(13)] },
    behind: { ...full, observedHeadSha: 'c3d4e5f0a1b2c3d4e5f60718293a4b5c6d7e8f94', findings: all.map(each => each.id === 'finding-1' ? { ...each, outdated: true } : each) },
    reviewFail: { ...base, latestCompletedRunId: null, findings: [], runs: [run(1, SAMPLE_HEAD, { state: 'FAILED', coverage: null, outcome: 'The model returned an error (overloaded).' })] },
    waiting: { ...live, findings: live.findings.slice(0, 2), pendingApprovals: 1 },
    rounds: { ...full, runs: [run(1, '2d3e4f50a1b2c3d4e5f60718293a4b5c6d7e8f95', { createdAt: '2026-11-26T09:00:00Z', endedAt: '2026-11-26T09:06:00Z' }),
      run(2, '8a9b0c10a1b2c3d4e5f60718293a4b5c6d7e8f96', { createdAt: '2026-11-28T11:00:00Z', endedAt: '2026-11-28T11:05:00Z' }),
      run(3, 'c3d4e5f0a1b2c3d4e5f60718293a4b5c6d7e8f94', { createdAt: '2026-11-29T11:00:00Z', endedAt: '2026-11-29T11:05:00Z' }), { ...accepted, id: 'run-4', ordinal: 4 }],
    latestCompletedRunId: 'run-4', draft: null,
    findings: all.slice(0, 9).map((each, index) => ({ ...each, runId: `run-${4 - (index % 4)}`, validatedHeadSha: SAMPLE_HEAD })) },
    askQueued: { ...live, messages: [{ ...asked[0], queuedInputId: 'queued-1' }], queuedInputIds: ['queued-1'] },
    askAnswered: { ...full, messages: [...asked, question('a1', null, 'AGENT', 'Fix F-1 and F-3 first: both lose or mix up data without any error. F-2 and F-4 can block a thread but don’t corrupt '
      + 'anything; fix them in this pull request if it’s cheap. The rest can wait. F-7 is the only one the brief depends on, because it states “three times” from `upload-defaults.yaml:13`.')] },
  };
  const withThread: AgentReviewDto = { ...full, messages: [question('q2', 'finding-1', 'USER', 'Does this also happen when the server returns 503 before reading anything?'),
    question('a2', 'finding-1', 'AGENT', 'No. A 503 before the body is read leaves the stream untouched, so the retry is correct there. It only breaks when the failure comes after bytes were sent; see '
      + '`HttpTransport.java:212`, where the timeout fires mid-write.')] };
  const briefs: Partial<Record<SummaryState, BriefDto>> = {
    start: NO_BRIEF, unwatched: NO_BRIEF, none: NO_BRIEF, writing: { ...NO_BRIEF, writingSince: new Date(Date.now() - 42_000).toISOString() },
    norules: { ...SAMPLE_BRIEF, pages: SAMPLE_BRIEF.pages.map(page => ({ ...page, verdict: null })) },
    behind: SAMPLE_BRIEF,
    briefFail: { ...SAMPLE_BRIEF, failure: 'the agent stopped after 2 min without a page.' },
    reviewFail: { ...NO_BRIEF, failure: 'The agent stopped after 2 min without writing a page.' },
  };
  const current: BriefDto = { ...SAMPLE_BRIEF, pages: SAMPLE_BRIEF.pages.map(page => page.id === 'v2' ? { ...page, commit: SAMPLE_HEAD } : page) };
  return {
    review: state in reviews ? reviews[state] ?? null : withThread,
    brief: briefs[state] ?? current,
    rules: state === 'norules' ? { everywhere: '', repository: '', builtIn: [] } : SAMPLE_RULES,
    watched: state !== 'unwatched',
  };
}
