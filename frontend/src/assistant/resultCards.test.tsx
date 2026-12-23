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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { HoldContext } from '../home/hold';
import type { AppNotice } from '../notices/contracts';
import { ResultCard, commentsAsk, withNote } from './ResultCards';
import type { DigestFinding, DigestPull, ResultDigest } from './results';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();

const notice = (fields: Partial<AppNotice> = {}): AppNotice => ({
  delivery: 'INTERRUPT', deliveryReason: 'A result you have not seen.', report: null, id: 'finished:turn', kind: 'TURN_FINISHED', taskId: 'task', workspaceId: 'ws',
  turnId: 'turn', reviewId: null, title: 'Cache parsed manifests between builds', pullRequest: 'owner/repo#479', pullRequestTitle: null, changes: null,
  message: 'Opened #479 as a draft.', repository: 'owner/repo', laneId: 'claude', occurredAt: '2026-12-18T18:20:00Z', ...fields,
});

const pull = (fields: Partial<DigestPull> = {}): DigestPull => ({
  number: 479, title: 'Cache parsed manifests between builds', url: 'https://example.com/owner/repo/pull/479', state: 'open', draft: true, mine: true, author: 'you',
  head: 'head', base: 'main', additions: 42, deletions: 7, files: 2, checks: [{ name: 'test', state: 'successful', url: null }], approvers: [], youApproved: false,
  mergeBlocked: false, mergeable: true, canMerge: true, ...fields,
});

const digest = (fields: Partial<ResultDigest> = {}): ResultDigest => ({ noticeId: 'finished:turn', host: 'GitHub', pull: null, review: null, report: null, options: [],
  asked: null, answer: null, ...fields });

const finding = (id: string, severity: string | null): DigestFinding => ({ id, label: `F${id}`, title: `Finding ${id}`, body: 'Why it matters.', severity, path: 'src/a.ts',
  line: 3, outdated: false, version: 1, revision: 1, ran: null });

/** The filled button with these words, after its icon. */
const primary = (label: string) => new RegExp(`assistant-button is-primary"[^>]*>(?:<svg.*?</svg>)?${label}</button>`);

const onHome = (card: AppNotice, result: ResultDigest, lane: 'next' | 'decide' | 'fyi' = 'next') => renderToStaticMarkup(
  <HoldContext.Provider value={{ hold: () => {}, holdButton: <button type="button">Later</button> }}>
    <ResultCard notice={card} lane={lane} digest={result} host={{ show: () => {}, openNotice: () => {}, openUrl: () => {} }} />
  </HoldContext.Provider>);

describe('A finished review’s ask on Home', () => {
  it('counts its comments on the pull request, and how many are high or worse', () => {
    expect(commentsAsk([finding('1', 'high'), finding('2', 'low'), finding('3', null)], 468)).toBe('Reviewer left 3 comments on #468; one is high.');
    expect(commentsAsk([finding('1', 'critical'), finding('2', 'critical')], 468)).toBe('Reviewer left 2 comments on #468; all are critical.');
    expect(commentsAsk([finding('1', 'medium')], undefined)).toBe('Reviewer left 1 comment.');
  });

  it('adds the note after the words the review already holds', () => {
    expect(withNote('', 'Looks good once F1 is fixed.')).toBe('Looks good once F1 is fixed.');
    expect(withNote('Thanks!\n', 'One more thing.')).toBe('Thanks!\n\nOne more thing.');
  });
});

describe('A finished task on Home', () => {
  it('asks from its result, ends its activity in the finish with its last message, and answers with its step', () => {
    const html = onHome(notice(), digest({ pull: pull(), report: 'Opened #479 as a draft. Manifests are now cached by a hash of their contents.' }));
    expect(html).toContain('class="assistant-card is-sheet is-request"');
    expect(html).toContain('role="img" aria-label="Task" title="Task"');
    expect(html).toContain('<h2 class="decision-card__name" title="Cache parsed manifests between builds · owner/repo · PR #479"><button type="button" class="decision-card__open"');
    expect(html).toContain('>Cache parsed manifests between builds</button></h2>');
    expect(words(html)).toContain('Opened #479 as a draft. Mark it ready, so reviewers see it.');
    expect(words(html)).toMatch(/Dev agent finished .* waiting/);
    expect(html).toContain('Manifests are now cached by a hash of their contents.');
    // The step leads, then going on with the work, Later and Dismiss, ⋯ with the pull request, and Open task at the row's end.
    const at = (text: string) => html.indexOf(text);
    const order = [at('Mark PR #479 ready</button>'), at('Continue this work</button>'), at('>Later</button>'), at('Dismiss</button>'), at('aria-label="More"'),
      at('assistant-spacer'), at('>Open task<svg')];
    expect(order.every(index => index > -1)).toBe(true);
    expect(order).toEqual(order.toSorted((left, right) => left - right));
    expect(html).not.toMatch(/font-weight|<b>|<strong>/);
  });

  it('says the user asked to hear of it, and takes Got it or Stop telling me for an answer', () => {
    const told = notice({ delivery: 'ANNOUNCE', deliveryReason: 'You asked to be told.', pullRequest: null, message: 'All ten runs passed.' });
    const html = onHome(told, digest(), 'fyi');
    expect(html).toMatch(primary('Got it'));
    expect(words(html)).toContain('You asked to be told.');
    expect(words(html)).toContain('Stop telling me');
    expect(words(html)).not.toContain('Dismiss');
    // Any other news has no such answer.
    expect(words(onHome({ ...told, deliveryReason: 'Quiet finishes are off.' }, digest(), 'fyi'))).not.toContain('Stop telling me');
  });

  it('says which checks failed, and asks to let Shifting fix them', () => {
    const failing = pull({ draft: false, checks: [{ name: 'lint', state: 'failing', url: null }, { name: 'test', state: 'successful', url: null }] });
    const html = onHome(notice(), digest({ pull: failing }));
    expect(words(html)).toContain('1 check failed on #479. Its failing checks need a fix.');
    expect(html).toContain('aria-label="Failed checks"');
    expect(html).toMatch(primary('Let Shifting fix CI'));
  });
});

describe('Stopped work on Home', () => {
  it('says why it stopped, shows the error in its event, and offers Retry', () => {
    const html = onHome(notice({ id: 'failed:turn', kind: 'FAILURE', message: 'No space left on device while writing target/debug/deps.',
      report: { delivery: 'INTERRUPT', deliveryReason: '', state: 'FAILED', noticeId: 'failed:turn', target: null, sourceTurnId: 'turn', outcome: null, evidence: [],
        ruleActions: [], assessment: 'The build ran out of disk space. A retry needs room first.' } as unknown as AppNotice['report'] }), digest());
    expect(words(html)).toContain('Dev agent stopped: the build ran out of disk space. Retry it, or open the task to see why.');
    expect(html).toContain('<div class="request-alert" role="alert">');
    expect(words(html)).toContain('No space left on device while writing target/debug/deps.');
    expect(html).toMatch(primary('Retry'));
  });
});

describe('A finished review on Home', () => {
  it('asks about its comments and offers a note for the review it submits', () => {
    const card = notice({ id: 'finished:review', reviewId: 'r1', title: 'Review', pullRequest: 'owner/repo#468', pullRequestTitle: 'Speed up the file tree',
      message: '2 open findings' });
    const html = onHome(card, digest({ noticeId: card.id, pull: pull({ number: 468, title: 'Speed up the file tree', mine: false, author: 'jordan', draft: false }),
      review: { reviewedHead: 'head', currentHead: 'head', filesRead: 7, filesChanged: 7, complete: true, omissions: [], warnings: [], commands: [],
        findings: [finding('1', 'high'), finding('2', 'low')], handled: 0, fixTask: null } }), 'decide');
    expect(html).toContain('role="img" aria-label="Review" title="Review"');
    expect(html).toContain('>Speed up the file tree</button></h2>');
    expect(words(html)).toContain('Reviewer left 2 comments on #468; one is high. Submit them as your review.');
    expect(words(html)).toMatch(/Reviewer reviewed it, 2 comments only you can see .* waiting/);
    expect(html).toContain('aria-label="Add a note to your review (optional)"');
    expect(html).toMatch(primary('Submit review'));
    expect(html.indexOf('Add a note to your review')).toBeLessThan(html.indexOf('Submit review</button>'));
    expect(html).toContain('>Open review<svg');
  });
});
