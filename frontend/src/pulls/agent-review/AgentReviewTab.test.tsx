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
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import AgentReviewTab, { type SummaryBrief } from './AgentReviewTab';
import SetAsidePoint from './SetAsidePoint';
import { setAside } from './model';
import { candidateFixture, explanationRunFixture, reviewFixture, runningReviewFixture } from './fixtures/review';
import type { AgentReviewDto, ReviewCandidateValidationDto, ReviewFindingDto, ReviewInvestigationDto, ReviewStepDto } from './contracts';
import { parseAgentReview } from './contracts';
import type { PullRequestDetailDto, UserProfileDto } from '../../types';

const detail = {
  id: 1, repo: 'owner/repository', number: 30304, title: 'Support sorted by nested fields in Iceberg',
  htmlUrl: null, state: 'open', draft: false, mergeable: true, mergeableState: 'clean',
  author: 'ezra-b', authorAvatarUrl: null, createdAt: null, updatedAt: null, mergedAt: null,
  baseRef: 'master', headRef: 'iceberg-nested-sort-fields', body: null, labels: [], assignees: [],
  milestone: null, reviewers: [], additions: 4366, deletions: 82, changedFiles: 30, approvalCount: 0,
  ciStatus: 'FAILING', recentActivity: [], checkRuns: [], unavailableSections: [], viewerCanWrite: true,
} as unknown as PullRequestDetailDto;

const viewer = { login: 'riley', name: 'Riley', avatarUrl: null } as unknown as UserProfileDto;

const NO_WORKSPACE = Symbol('no workspace');

function tab(review: AgentReviewDto | null, workspaceId: string | typeof NO_WORKSPACE = 'workspace-1', extra: Partial<Parameters<typeof AgentReviewTab>[0]> = {}): string {
  return renderToStaticMarkup(
    <AgentReviewTab
      detail={detail}
      workspaceId={workspaceId === NO_WORKSPACE ? undefined : workspaceId}
      viewer={viewer}
      review={review}
      onReviewChange={() => {}}
      onOpenWorkspace={() => {}}
      onNavigateToChanges={() => {}}
      focusFindingId={null}
      {...extra} />);
}

/** The head's state: its label, and the words beside it. */
const state = (label: string, sub = '') => `<span class="sm-ell">${label}</span>${sub === '' ? '' : `<span class="sm-dim sm-small sm-ell">${sub}</span>`}`;
const primary = (html: string) => html.match(/<button data-slot="button"[^>]*\bsm-btn"[^>]*>(?:<svg[^>]*>.*?<\/svg>)?([^<]*)<\/button>/)?.[1];
const failedRun = (overrides: Partial<AgentReviewDto['runs'][number]> = {}) => ({ ...reviewFixture().runs[0], state: 'FAILED' as const, coverage: null, ...overrides });

describe('starting a review', () => {
  it('offers review of an already prepared working copy without claiming a review is running', () => {
    const html = tab(reviewFixture({ runs: [], followUpPaused: true, activeTurn: null }));
    expect(html).toContain(state('Not started', 'working copy ready'));
    expect(primary(html)).toBe('Start review');
    expect(html).toContain('Your working copy is ready in Tears of time.');
    expect(html).not.toContain('Review again');
    expect(html).not.toContain(state('Reviewing'));
  });

  it('offers Start review as one row, with its scope and nothing to read first', () => {
    const html = tab(null);
    expect(html).toContain('<div class="sm-start__name"><span>Review</span><span class="sm-muted sm-small">30 files</span></div>');
    expect(html).toContain('Start review');
    expect(html).toContain('<span class="sm-local__more"> · never posted</span>');
    expect(html).not.toContain('class="rh"');
  });

  it('offers to watch the repository in one line, before any brief or review', () => {
    const html = tab(null, NO_WORKSPACE);
    expect(html).toContain('<span>Watch owner/repository to write briefs and run reviews here.</span>');
    expect(html).toContain('Watch repository</button>');
    expect(html).not.toContain('Start review');
  });
});

describe('a pull request brief beside the review', () => {
  const brief = (overrides: Partial<SummaryBrief> = {}): SummaryBrief => ({
    row: start => <div className="sm-row" data-brief={start ? 'start' : 'row'}>Write brief</div>, beside: false, folded: false, onUnfold: () => {}, ...overrides });

  it('shares one block with Start review until either exists', () => {
    const html = tab(null, 'workspace-1', { brief: brief() });
    expect(html).toMatch(/<div class="sm-center"><div class="sm-start"><div class="sm-rows"><div class="sm-row" data-brief="start">Write brief<\/div><div class="sm-row is-start">/);
  });

  it('is offered in one row above the findings while only the review exists', () => {
    const html = tab(reviewFixture(), 'workspace-1', { brief: brief() });
    expect(html).toContain('<div class="sm-rows"><div class="sm-row" data-brief="row">Write brief</div></div>');
    expect(html.indexOf('data-brief="row"')).toBeLessThan(html.indexOf('data-finding-id='));
    expect(html).toContain('class="agr-pane sm-review sm-col"');
  });

  it('leaves the review a column once its page is open, and a rail while the page is read', () => {
    const beside = tab(reviewFixture(), 'workspace-1', { brief: brief({ beside: true }) });
    expect(beside).toContain('class="agr-pane sm-review sm-col is-beside"');
    expect(beside).not.toContain('data-brief');
    expect(tab(null, 'workspace-1', { brief: brief({ beside: true }) })).toContain('<div class="agr-pane sm-review sm-col is-beside"><div class="sm-scroll">');
    const folded = tab(reviewFixture(), 'workspace-1', { brief: brief({ folded: true }) });
    expect(folded).toContain('<aside class="sm-rail is-left" aria-label="Review, folded">');
    expect(folded).toContain('aria-label="Show the review"');
    expect(folded).toMatch(/class="agr-pane sm-review sm-col" hidden=""/);
    // The rail keeps the state and the counts in view.
    expect(folded.match(/<aside[\s\S]*?<\/aside>/)?.[0].match(/class="sm-cnt"/g)).toHaveLength(3);
  });
});

describe('the review head', () => {
  it('shows the running pass beside the state, and its saved facts in the state tooltip', () => {
    const running = runningReviewFixture();
    const investigation: ReviewInvestigationDto = { changeMap: 'Trace the changed path.', reviewedFiles: ['src/A.java'],
      contextEvidenceRefs: [], perspectives: [], candidates: [candidateFixture('Check the boundary')], validations: [], answers: [] };
    const review: AgentReviewDto = { ...running, runs: [{ ...running.runs[0], investigation, steps: [
      { number: 1, kind: 'INVESTIGATE', repair: false, investigation, validation: null },
      { number: 2, kind: 'VALIDATE', repair: false, investigation: null, validation: null },
    ] }] };
    const html = tab(review);
    expect(html).toContain(state('Reviewing', 'pass 3 of 3'));
    expect(html).toContain('Current pass: Validation');
    expect(html).toContain('1 changed file reported assessed in this run');
    expect(html).toContain('1 candidate claim recorded');
    expect(html).not.toContain('100%');
  });

  it('offers Stop while running, and nothing that would start or end a review', () => {
    const html = tab(runningReviewFixture());
    expect(primary(html)).toBe('Stop');
    expect(html).not.toContain('Review again');
    expect(html).not.toContain('Recover runtime');
    expect(html).toContain('<span class="rh__prov" title="Provisional until the review finishes">1 provisional</span>');
  });

  it('keeps automatic continuation under Reviewing and Stop while no assignment turn is active', () => {
    const running = runningReviewFixture();
    const html = tab({ ...running, activeTurn: null, task: { ...running.task, mutationClaim: null } });
    expect(html).toContain(state('Reviewing', 'pass 3 of 3'));
    expect(primary(html)).toBe('Stop');
  });

  it('offers Review again once the run has settled, with the rest one menu away', () => {
    const html = tab(reviewFixture());
    expect(html).toMatch(new RegExp(state('Reviewed', '[^<]+')));
    expect(primary(html)).toBe('Review again');
    expect(html).toContain('aria-label="More review actions"');
    expect(html).not.toContain('Recover runtime');
  });

  it('offers Resume for a stopped review, including one stopped between two passes', () => {
    const stopped = reviewFixture({ followUpPaused: true, runs: [{ ...reviewFixture().runs[0], state: 'STOPPED', coverage: null }] });
    expect(tab(stopped)).toContain(state('Stopped'));
    expect(primary(tab(stopped))).toBe('Resume');
    expect(primary(tab(reviewFixture()))).not.toBe('Resume');
    const running = runningReviewFixture();
    const between = tab({ ...running, activeTurn: null, followUpPaused: true, task: { ...running.task, mutationClaim: null } });
    expect(between).toContain(state('Stopped', 'at pass 3 of 3'));
    expect(between).toMatch(/<button [^>]*\bsm-btn"[^>]* title="Goes on from the saved state"[^>]*>/);
    expect(primary(between)).toBe('Resume');
  });

  it('says why a review failed, keeps what it saved, and offers to try again', () => {
    const html = tab(reviewFixture({ followUpPaused: true, runs: [failedRun({ outcome: 'Cannot start the review turn' })] }));
    expect(html).toContain(state('Review failed'));
    expect(primary(html)).toBe('Try again');
    expect(html).toContain('<div>The reviewer could not finish</div>');
    expect(html).toContain('Cannot start the review turn Saved work from this attempt is provisional.');
    expect(html).toContain('See what happened</button>');
    expect(html).not.toContain('No findings');
    const incomplete = tab(reviewFixture({ findings: [], runs: [{ ...reviewFixture().runs[0], state: 'INCOMPLETE', coverage: null, outcome: 'coverage was not recorded' }] }));
    expect(incomplete).toContain('coverage was not recorded');
    expect(incomplete).not.toContain('No findings');
    // An accepted run that left part of its scope unreviewed did not finish either; Activity is marked for it.
    const omitted = tab(reviewFixture({ findings: [], runs: [{ ...reviewFixture().runs[0], coverage: {
      complete: false, omissions: ['Resource cleanup has not been reviewed'], warnings: [], recordedAt: '2026-09-06T16:15:00Z' } }] }));
    expect(omitted).toContain(state('Review failed'));
    expect(omitted).toContain('title="Activity · coverage incomplete"');
    expect(omitted).not.toContain('No findings');
  });

  it('blocks trying again while a local run holds the working copy, and offers nothing to a running or closed review', () => {
    const review = reviewFixture();
    const html = tab({ ...review, task: { ...review.task, mutationClaim: 'LOCAL_RUN' }, runs: [failedRun()] });
    const controls = html.match(/<button[^>]*>(?:<svg[^>]*>.*?<\/svg>)?Try again<\/button>/g);
    expect(controls).toHaveLength(2);
    expect(controls?.every(button => button.includes('disabled=""') && button.includes('A run is using this working copy'))).toBe(true);
    for (const value of [runningReviewFixture(), { ...review, state: 'CLOSED' as const, runs: [failedRun()] }]) expect(tab(value)).not.toMatch(/<button [^>]*\bsm-btn"[^>]*>(?:<svg[^>]*>.*?<\/svg>)?Try again/);
    expect(tab({ ...review, state: 'CLOSED' })).toMatch(new RegExp(state('Ended', '[^<]+')));
  });

  it('keeps an earlier completed review’s findings under the latest failure', () => {
    const review = reviewFixture();
    const html = tab({ ...review, runs: [...review.runs, failedRun({ id: 'failed-run', outcome: 'The review tools could not save the report' })] });
    expect(html).toContain('The review tools could not save the report Saved work from this attempt is provisional.');
    expect(html.match(/data-finding-id=/g)).toHaveLength(3);
    expect(html).not.toMatch(new RegExp(state('Reviewed', '[^<]+')));
  });

  it('shows recovery and blocks everything else while an interrupted turn retains its claim', () => {
    const html = tab({ ...runningReviewFixture(), activeTurn: null, followUpPaused: true });
    expect(html).toContain(state('Recovery required'));
    expect(html).toContain('Provider shutdown could not be verified');
    expect(primary(html)).toBe('Recover runtime');
    expect(html).not.toMatch(/disabled=""[^>]*>(?:<svg[^>]*>.*?<\/svg>)?Recover runtime<\/button>/);
    expect(html).toContain('<button type="button" class="fc-act" disabled="">Ask</button>');
    expect(html).not.toContain('preparing the review');
  });

  it('says the reviewer waits for an answer, in the head and above the findings', () => {
    const html = tab({ ...runningReviewFixture(), pendingApprovals: 1 });
    expect(html).toContain(state('Waiting for you'));
    expect(html).toContain('aria-label="The reviewer is waiting for your answer"');
    expect(html).toContain('Open the reviewer’s conversation</button>');
  });

  it('offers Review latest when new commits arrived, and keeps the reviewed finding postable', () => {
    const html = tab(reviewFixture({ observedHeadSha: '5e17b02a1b2c3d4e' }));
    expect(html).toMatch(new RegExp(state('New commits', 'since [^<]+')));
    expect(html).toContain('title="Reviewed d9a0c41. The pull request is now at 5e17b02."');
    expect(primary(html)).toBe('Review latest');
    expect(html).toContain('>Add to review</button>');
  });

  it.each([
    ['CURRENT', false, 'Working copy up to date', 'Review results still cover d9a0c41'],
    ['PENDING', false, 'Working copy waiting to sync', 'will sync when the review is idle'],
    ['BLOCKED', true, 'Working copy is stale', 'Saved local changes are preserved'],
    ['UNAVAILABLE', false, 'Working copy sync unavailable', 'Fetch failed'],
  ] as const)('explains %s worktree sync separately from the reviewed snapshot', (sync, dirty, label, message) => {
    const review = reviewFixture({ observedHeadSha: '5e17b02a1b2c3d4e', worktreeSync: {
      state: sync, dirty, headSha: sync === 'CURRENT' ? '5e17b02a1b2c3d4e' : 'd9a0c41a1b2c3d4e',
      targetHeadSha: '5e17b02a1b2c3d4e', reason: sync === 'UNAVAILABLE' ? 'Fetch failed' : null,
    } });
    const parsed = parseAgentReview(JSON.parse(JSON.stringify(review)));
    expect(parsed.worktreeSync).toEqual(review.worktreeSync);
    const html = tab(parsed);
    expect(html).toContain(`<div>${label}</div>`);
    expect(html).toContain(message);
    expect(primary(html)).toBe('Review latest');
    expect(parsed.runs[0].headSha).toBe(reviewFixture().runs[0].headSha);
  });

  it('rejects an unknown worktree sync state', () => {
    expect(() => parseAgentReview({ ...reviewFixture(), worktreeSync: { state: 'RESETTING' } })).toThrow('worktree sync state');
  });

  it('counts open findings by severity, hides zeros, and offers the panels beside them', () => {
    const html = tab(reviewFixture());
    for (const severity of ['Critical', 'Medium', 'Low']) expect(html).toContain(`title="1 ${severity} · open. Click to show only these."`);
    expect(html).not.toContain('High · open');
    expect(html).toContain('aria-label="Activity" aria-pressed="false" title="Activity"');
    // The whole review has one thread; its count is the questions asked.
    expect(html).toMatch(/aria-label="Ask the reviewer" aria-pressed="false" title="Ask the reviewer about the whole review">.*?<\/svg>1<\/button>/);
    expect(html).not.toContain('role="tab"');
    expect(html).not.toContain('aria-label="What changed"');
  });

  it('counts the evidence of the run shown, and marks Activity when a check could not be made', () => {
    const original = reviewFixture({ findings: [] });
    const review = parseAgentReview({ ...original, runs: [{ ...original.runs[0], coverage: { complete: true, omissions: [], warnings: ['The cleanup test could not run.'], recordedAt: '2026-09-06T16:15:00Z' },
      evidence: [{ ref: 'context-1', source: 'src/UnchangedCaller.java:14–28', provenance: 'Frozen source', excerpt: 'finally { provider.release(); }', explanation: 'The caller owns cleanup.' },
        { ref: 'E25', source: 'command output: ./mvnw test -Dtest=TestProviderCleanup', provenance: 'Command executed during validation', excerpt: 'Frozen head: PASS', explanation: '' }] }] });
    const html = tab(review);
    expect(html).toContain('title="Evidence · 2 references"');
    expect(html).toContain('title="Activity · 1 warning"');
    expect(html).toContain('<span class="sm-ib__dot"></span>');
    // The reviewer's working report and its evidence stay behind their panels.
    expect(html).not.toContain('finally { provider.release(); }');
    expect(html).not.toContain('agr-review-details');
  });

  it('picks rounds only when there is more than one, opening on the newest', () => {
    const base = reviewFixture();
    expect(tab(base)).not.toContain('rh__round');
    const runs = [1, 2].map(ordinal => ({ ...base.runs[0], id: `run-${ordinal}`, ordinal, headSha: String(ordinal).repeat(40) }));
    const review = { ...base, observedHeadSha: runs[1].headSha, runs, findings: [{ ...base.findings[0], runId: 'run-1' }, { ...base.findings[1], runId: 'run-2' }] };
    const html = tab(review);
    expect(html).toMatch(/class="rh__round"[^>]*>Round 2</);
    // A card outside the round shown stays mounted and hidden, so a question being written on it survives the switch.
    expect(html).toMatch(new RegExp(`<div hidden=""><article[^>]*data-finding-id="${base.findings[0].id}"`));
    expect(html).toMatch(new RegExp(`<div><article[^>]*data-finding-id="${base.findings[1].id}"`));
    // Round labels belong to All rounds only.
    expect(html).not.toContain('class="sm-group"');
    // A run that only explained the change, from a version that had one, is not a round.
    expect(tab({ ...base, runs: [...base.runs, explanationRunFixture()] })).not.toContain('rh__round');
  });
});

describe('the review body', () => {
  it('lists open findings, then the resolved ones as one row each, then what the reviewer withdrew', () => {
    const base = reviewFixture();
    const html = tab({ ...base, findings: [base.findings[0], { ...base.findings[1], state: 'RESOLVED', stateReason: 'Handled in #491.' },
      { ...base.findings[2], state: 'WITHDRAWN', stateReason: 'Covered by another test.' }] });
    expect(html).toContain('<div class="sm-group"><span class="sm-label">Resolved · 1</span></div>');
    expect(html.indexOf(`data-finding-id="${base.findings[0].id}"`)).toBeLessThan(html.indexOf('Resolved · 1'));
    expect(html).toContain('<span class="fc__line1 is-folded">Handled in #491.</span>');
    expect(html).toMatch(/<button type="button" class="sm-fold" aria-expanded="false"[^>]*>.*?<\/svg>1 withdrawn<\/button>/);
    // Withdrawn findings stay folded away until asked for.
    expect(html).toMatch(new RegExp(`<div hidden=""><article[^>]*data-finding-id="${base.findings[2].id}"`));
    expect(html).toContain('title="1 Critical · open. Click to show only these."');
    expect(html).not.toContain('Medium · open');
  });

  it('says No findings only for a finished review, and keeps what was left out one fold away', () => {
    const original = reviewFixture();
    const clean = tab({ ...original, findings: [] });
    expect(clean).toContain('>No findings</span>');
    expect(clean).toContain('<span class="sm-muted sm-small">30 files, round 1 · d9a0c41</span>');
    const source = original.runs[0];
    const unselected: AgentReviewDto = { ...original, runs: [{ ...source, steps: source.steps.map((step): ReviewStepDto => ({ ...step,
      validation: step.validation === null ? null : { ...step.validation, selectedFindingIds: [], selectionExplanation: 'Useful context, below the reporting threshold.' },
    })) }] };
    const html = tab(unselected);
    expect(html).toContain('>No findings</span>');
    expect(html).toMatch(/class="sm-fold is-centered"[^>]*>.*?<\/svg>3 left out<\/button>/);
    expect(html.match(/<div hidden=""><article/g)).toHaveLength(3);
    expect(html).not.toContain('<div><article');
    expect(tab(runningReviewFixture())).not.toContain('>No findings</span>');
  });

  it('folds the points the review set aside beside what it left out, each led by its comment', () => {
    const original = reviewFixture();
    const source = original.runs[0];
    const asideOf = (candidate: number, reason: string, line: number | null, comment: string) => ({ candidate, outcome: 'REJECTED', conclusion: 'Too small to post.',
      evidenceRefs: ['E1'], counterevidence: '', findingId: null, findingRevision: null, request: null, reason,
      aside: { anchor: line === null ? null : { path: 'src/main/java/IcebergMetadata.java', side: 'RIGHT', startLine: line, endLine: line, excerpt: [], addedLines: [] },
        comment, why: 'The number appears once.' } });
    const review = parseAgentReview(JSON.parse(JSON.stringify({ ...original, runs: [{ ...source, steps: source.steps.map(step => ({ ...step,
      validation: step.validation === null ? null : { ...step.validation, candidates: [...step.validation.candidates,
        asideOf(4, 'STYLE', 2405, 'Name the 3 in the nesting check, as MAX_SORT_DEPTH.'), asideOf(5, 'INTENDED', null, 'Say why in the commit message.')] },
    })) }] })));
    expect(tab(review)).toMatch(/class="sm-fold"[^>]*>.*?<\/svg>2 set aside<\/button>/);
    const [first, second] = setAside(review);
    expect(first).toMatchObject({ runId: source.id, candidate: 4, reason: 'STYLE', startLine: 2405 });
    const row = renderToStaticMarkup(<SetAsidePoint point={first} busy={false} onTake={() => {}} />);
    expect(row).toContain('<span class="sa__point">Name the 3 in the nesting check, as MAX_SORT_DEPTH.</span>');
    expect(row).toContain('IcebergMetadata.java:2405</span> · Only style</span>');
    expect(row).toContain('Why it was set aside: The number appears once.');
    expect(renderToStaticMarkup(<SetAsidePoint point={second} busy={false} onTake={() => {}} />)).toContain('>Whole change · Meant that way</span>');
    expect(row).toContain('>Drop</button>');
    expect(row).toContain('>Make it a comment</button>');
  });

  it('shows a running review’s saved finding as provisional, and never its working notes', () => {
    const running = runningReviewFixture();
    const investigation: ReviewInvestigationDto = { changeMap: 'Changed teardown responsibility.', reviewedFiles: ['src/Factory.java'],
      contextEvidenceRefs: [], candidates: [{ ...candidateFixture('The callback may outlive its owner'), attributedSource: 'PR discussion' }],
      perspectives: [
        { perspective: 'BEHAVIOR', question: 'Who owns teardown?', responsibilities: ['R1'], paths: ['src/Factory.java'], evidenceRefs: [], status: 'CHECKED', explanation: 'Inspected teardown.' },
        { perspective: 'INTERACTIONS', question: 'Can cancellation overlap?', responsibilities: ['R1'], paths: [], evidenceRefs: [], status: 'BLOCKED', explanation: 'Caller source unavailable.' },
      ], validations: [], answers: [] };
    const review = parseAgentReview({ ...running, runs: [{ ...running.runs[0], investigation,
      steps: [{ number: 1, kind: 'INVESTIGATE', repair: false, investigation: null, validation: null }] }] });
    expect(review.runs[0].investigation?.candidates[0]).toMatchObject({ originStep: 1, originTurnId: 'turn-1', attributedSource: 'PR discussion' });
    const html = tab(review);
    expect(html).toContain('Provisional</span>');
    expect(html).toContain('<div class="sm-row" role="status">');
    expect(html).not.toContain('left out');
    expect(html).not.toContain('The callback may outlive its owner');
    expect(html).not.toContain('Who owns teardown?');
    expect(() => parseAgentReview({ ...review, runs: [{ ...review.runs[0], investigation: { ...investigation, candidates: ['unstructured'] } }] })).toThrow('review candidate');
  });

  it('keeps a validation’s open requests out of the page and refuses a malformed one', () => {
    const original = reviewFixture({ findings: [] });
    const investigation: ReviewInvestigationDto = { changeMap: 'Trace provider ownership.', reviewedFiles: ['src/Factory.java'], contextEvidenceRefs: ['E1'],
      perspectives: [], candidates: [candidateFixture('Provider teardown may retain memory')], validations: [], answers: [] };
    const coverage = { complete: false, omissions: ['Cleanup could not be verified'], recordedAt: '2026-09-06T16:15:00Z' };
    const claim: ReviewCandidateValidationDto = { candidate: 1, outcome: 'NEEDS_EVIDENCE', conclusion: 'The final owner has not been established.', evidenceRefs: ['E1'],
      counterevidence: 'One caller releases its reference, but the factory also retains one.', findingId: null, findingRevision: null,
      request: { question: 'Who releases the last reference?', check: 'Trace factory teardown and run the cleanup test.',
        resolvesWhen: 'A final release is observed or a retained reference is reproduced.' }, aside: null };
    const review = parseAgentReview({ ...original, runs: [{ ...original.runs[0], state: 'INCOMPLETE', coverage, investigation, steps: [
      { number: 1, kind: 'INVESTIGATE', repair: false, investigation, validation: null },
      { number: 2, kind: 'VALIDATE', repair: false, investigation: null,
        validation: { investigationStep: 1, candidates: [claim], coverage, newCandidates: [], selectedFindingIds: [], selectionExplanation: '' } },
    ] }] });
    const html = tab(review);
    expect(html).toContain(state('Review failed'));
    expect(html).not.toContain('Who releases the last reference?');
    expect(html).not.toContain('data-finding-id=');
    const malformed: Partial<ReviewCandidateValidationDto> = { ...claim };
    delete malformed.outcome;
    expect(() => parseAgentReview({ ...review, runs: [{ ...review.runs[0], steps: [{ number: 1, kind: 'VALIDATE',
      validation: { investigationStep: 1, candidates: [malformed], coverage } }] }] })).toThrow('Malformed validation outcome');
  });

  it('folds the user’s own draft comments to one row above the findings, and hides the row when there are none', () => {
    const html = tab(reviewFixture(), 'workspace-1', { pending: { count: 3, cards: <p>pending cards</p> } });
    expect(html).toContain('<span>My draft review</span><span class="sm-muted sm-small">3 comments</span>');
    expect(html).toContain('aria-expanded="false" aria-label="Show my draft comments"');
    expect(html).not.toContain('pending cards');
    expect(html.indexOf('My draft review')).toBeLessThan(html.indexOf('data-finding-id='));
    expect(tab(reviewFixture(), 'workspace-1', { pending: { count: 0, cards: <p>pending cards</p> } })).not.toContain('My draft review');
  });
});

describe('a finding about the whole pull request', () => {
  it('parses a finding that has no lines, as the backend sends it', () => {
    const original = reviewFixture();
    const wire: ReviewFindingDto = { ...original.findings[0], path: null, side: null, startLine: null, endLine: null, range: null, excerpt: [] };
    const parsed = parseAgentReview(JSON.parse(JSON.stringify({ ...original, findings: [wire, original.findings[0]] }))).findings;
    expect(parsed[0]).toMatchObject({ path: null, side: null, startLine: null, endLine: null, range: null });
    expect(parsed[1].path).toBe(original.findings[0].path);
  });
});

describe('styles', () => {
  const css = readFileSync(resolve(process.cwd(), 'src/css/review-summary.css'), 'utf8');
  const shared = readFileSync(resolve(process.cwd(), 'src/css/agent-review.css'), 'utf8');

  function declarations(selector: string): string[] {
    const start = css.indexOf(`\n${selector} {`);
    expect(start, `${selector} is missing from review-summary.css`).toBeGreaterThan(-1);
    return css.slice(css.indexOf('{', start) + 1, css.indexOf('}', start))
      .split(';')
      .map(declaration => declaration.replace(/\/\*[^]*?\*\//g, '').trim())
      .filter(declaration => declaration !== '');
  }

  it('draws a finding as its own card, never the GitHub thread card', () => {
    const html = tab(reviewFixture());
    expect(html).not.toContain('pr-inline-thread');
    expect(html).not.toContain('pr-thread-comment');
    expect(html).not.toContain('class="lrc');
    expect(html).toContain('<article class="fc"');
  });

  it('marks a state with a tinted tile, never a coloured edge', () => {
    expect(css).not.toMatch(/border-(left|inline-start):\s*[2-9]px/);
    expect(declarations('.sm-tile.is-bad')).toEqual(['background: var(--destructive-subtle)', 'color: var(--destructive)']);
  });

  it('wraps code and long words instead of scrolling a card sideways', () => {
    expect(declarations('.fc__comment')).toContain('overflow-wrap: anywhere');
    expect(declarations('.fc__path')).toContain('text-overflow: ellipsis');
    expect(declarations('.sm-scroll')).toContain('overflow-x: hidden');
    expect(declarations('.fc__foot')).toContain('flex-wrap: wrap');
  });

  it('keeps the head’s menus inside the review column, so none reaches over the brief’s page', () => {
    expect(declarations('.rh .sm-menu')).toContain('max-width: calc(100% - 20px)');
    expect(declarations('.rh .sm-menu')).toContain('overflow-y: auto');
    expect(declarations('.rh .sm-menu-host')).toEqual(['position: static']);
  });

  it('rings every control it owns, since the app has no global focus style', () => {
    const ring = declarations(':is(.sm-review, .sm-brief, .sm-center, .sm-rail, .fc) :is(a, button, summary, textarea, input):focus-visible');
    expect(ring).toContain('outline: 2px solid var(--ring)');
    expect(ring).toContain('outline-offset: 2px');
  });

  it('stops the spinner for a reader who asked for less motion', () => {
    expect(shared).toContain('@media (prefers-reduced-motion: reduce) { .agr-spinner { animation: none; } }');
  });
});
