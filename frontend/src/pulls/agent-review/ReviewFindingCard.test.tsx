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
import ReviewFindingCard, { type FindingPlace } from './ReviewFindingCard';
import { reviewDraftFixture, reviewFixture } from './fixtures/review';
import type { AgentReviewDto, ReviewDraftItemDto, ReviewFindingDto, ReviewMessageDto } from './contracts';

const body = 'Guard the empty value.\n\n```suggestion\n    return input.orElseThrow();\n```';
const finding: ReviewFindingDto = { ...reviewFixture().findings[0], startLine: 118, endLine: 119, range: 'R118–R119', body,
  excerpt: ['    Value result = input.get();', '    return result;'] };
if (finding.path === null || finding.endLine === null) throw new Error('Fixture requires a file and line');
const draftItem: ReviewDraftItemDto = { id: 'draft-suggestion', source: 'AGENT_FINDING', findingId: finding.id,
  findingRevision: finding.revision, commitId: finding.validatedHeadSha, path: finding.path, side: 'RIGHT', line: finding.endLine, startLine: finding.startLine,
  body, included: true, published: false, publication: null };

const actions = {
  onAsk: async () => {}, onResolve: async () => {}, onReopen: async () => {}, onAddToReview: async () => {},
  onPostNow: async () => {}, onEditDraft: async () => {}, onRemoveFromReview: async () => {}, onNavigate: () => {},
};

function render(value = finding, item?: ReviewDraftItemDto, place: FindingPlace = 'summary', messages: ReviewMessageDto[] = [], overrides: Partial<AgentReviewDto> = {}) {
  const review: AgentReviewDto = reviewFixture({ findings: [value], messages, draft: item === undefined ? null : reviewDraftFixture({ items: [item], updatedAt: value.updatedAt }), ...overrides });
  return renderToStaticMarkup(<ReviewFindingCard review={review} finding={value} place={place} viewerLogin="reviewer" viewerAvatarUrl={null} actions={actions} />);
}

const comment = (html: string) => html.match(/<div class="fc__comment[^>]*>([\s\S]*?)<\/div><\/div>/)?.[1];

describe('the finding card', () => {
  it.each(['summary', 'inline'] as const)('shows unconfirmed delivery without a success message in %s', place => {
    const html = render(finding, { ...draftItem, publication: {
      state: 'UNCERTAIN', remoteReviewId: null, remoteCommentId: null, url: null, at: finding.updatedAt,
    } }, place);
    expect(html).toContain('Unconfirmed</span>');
    expect(html).toContain('GitHub did not confirm this comment');
    expect(html).toContain('Submit review</strong> to check delivery');
    expect(html).toContain('won’t resend it automatically');
    expect(html).not.toContain('pull request in your browser');
    expect(html).toContain('Guard the empty value.');
    expect(html).not.toContain('Posted</span>');
    expect(html).not.toContain('View on GitHub');
    expect(html).not.toContain('>Add to review<');
    expect(html).not.toContain('>Remove<');
    expect(html).not.toContain('Resolved</span>');
  });

  it.each(['summary', 'inline'] as const)('folds a resolved finding to one row and still says it was posted in %s', place => {
    const html = render({ ...finding, state: 'RESOLVED' }, { ...draftItem, published: true, publication: {
      state: 'PUBLISHED', remoteReviewId: 1, remoteCommentId: 2, url: 'https://github.com/owner/repository/pull/30304#discussion_r2', at: finding.updatedAt,
    } }, place);
    expect(html).toContain('data-review-closed="true"');
    expect(html).not.toContain('<details open');
    expect(html).toContain('<span class="fc__line1 is-folded">Resolved by you.</span>');
    expect(html).toContain('class="sm-chip is-posted is-open"');
    expect(html).toContain('class="sm-chip is-resolved is-folded"');
    expect(html).toContain('>Reopen</button>');
    expect(html).toContain('<a class="fc-act is-main" href="https://github.com/owner/repository/pull/30304#discussion_r2">View on GitHub</a>');
    expect(html).not.toContain('>Add to review<');
    // A posted finding is no longer only local.
    expect(html).toContain('title="Posted on GitHub"');
  });

  it('marks a finding posted when a submitted review carried its text', () => {
    const whole: ReviewFindingDto = { ...finding, state: 'RESOLVED', path: null, side: null, startLine: null, endLine: null, range: null, excerpt: [] };
    const html = render(whole, undefined, 'summary', [], { draft: reviewDraftFixture({ postedSummaryFindingIds: [whole.id], version: 2, updatedAt: whole.updatedAt }) });
    expect(html).toContain('Posted</span>');
    expect(html).toContain('Whole change');
  });

  it('does not say Posted while a comment is pending or sending, or when only resolved locally', () => {
    const sending: ReviewDraftItemDto = { ...draftItem, publication: {
      state: 'RESERVED', remoteReviewId: null, remoteCommentId: null, url: null, at: finding.updatedAt,
    } };
    for (const html of [render(finding, draftItem), render(finding, sending), render({ ...finding, state: 'RESOLVED' })]) {
      expect(html).not.toContain('Posted</span>');
    }
    expect(render(finding, draftItem)).toContain('In my review</span>');
    expect(render(finding, sending)).toContain('Sending</span>');
  });

  it.each(['summary', 'inline', 'file', 'outside'] as const)('shows the reviewed lines once in %s: in a suggested change, or as an excerpt without one', place => {
    const html = render(finding, undefined, place);
    // The suggested change shows the reviewed lines as the ones it replaces, so no excerpt repeats them under it.
    expect(html).not.toContain('is-excerpt');
    const plain = render({ ...finding, body: 'Guard the empty value.' }, undefined, place);
    if (place === 'inline') {
      // The diff rows above show the code, as for GitHub threads there.
      expect(plain).not.toContain('is-excerpt');
    }
    else {
      expect(plain).toContain('<td class="is-line">118</td>');
      expect(plain).toContain('<td class="is-line">119</td>');
      expect(plain).toContain('<code class="hljs">    <span class="hljs-keyword">return</span> result;</code>');
    }
    // The path names the finding in Summary and off the diff; under its own file in Changes only the lines do. No surface gives it a heading.
    if (place === 'summary' || place === 'outside') expect(html).toContain(`<span class="fc__where is-open" title="${finding.path}:118–119">`);
    else expect(html).toContain('<span class="fc__range">Lines 118–119</span>');
    expect(html).not.toContain(`>${finding.title}<`);
    expect(html.match(/class="md-suggestion"/g)).toHaveLength(1);
    expect(html).toContain('<td class="md-suggestion__number">118</td><td class="md-suggestion__code"><span>−</span>    Value result = input.get();</td>');
    expect(html).toContain('<td class="md-suggestion__number">119</td><td class="md-suggestion__code"><span>−</span>    return result;</td>');
    expect(html).toContain('<td class="md-suggestion__number">118</td><td class="md-suggestion__code"><span>+</span>    return input.orElseThrow();</td>');
    expect(html).not.toContain('<span>suggestion</span>');
  });

  it("names a development agent's reply apart from the reviewer's own", () => {
    const message: Omit<ReviewMessageDto, 'id' | 'body' | 'createdAt'> = { findingId: finding.id, author: 'AGENT', targetRevision: finding.revision, turnId: null, queuedInputId: null };
    const html = render(finding, undefined, 'summary', [
      { ...message, id: 'answer', body: 'The value can be empty.', createdAt: '2026-09-06T16:19:00Z' },
      { ...message, id: 'reply', body: 'Fixed in abc1234.', createdAt: '2026-09-06T16:20:00Z', developerTaskId: 'developer-task' },
    ]);
    expect(html).toContain('data-review-comment-label="Reviewer" data-review-comment-preview="The value can be empty."');
    expect(html).toContain('data-review-comment-label="Developer" data-review-comment-preview="Fixed in abc1234."');
    expect(html).toContain('<span>Developer</span>');
    // Both are agents, drawn as the robot; only the reviewer's own answer carries the reviewer's logo, not the developer's reply.
    expect(html.match(/slate-agentav"/g)).toHaveLength(2);
    expect(html.match(/data-brand="openai"/g)).toHaveLength(1);
  });

  it('folds the middle of a long discussion, keeping the first question and the latest exchange', () => {
    const message: Omit<ReviewMessageDto, 'id' | 'body' | 'author'> = { findingId: finding.id, targetRevision: finding.revision, turnId: null, queuedInputId: null,
      createdAt: '2026-09-06T16:19:00Z' };
    const rounds = [1, 2, 3].flatMap(round => [{ ...message, id: `q${round}`, author: 'USER' as const, body: `Question ${round}` },
      { ...message, id: `a${round}`, author: 'AGENT' as const, body: `Answer ${round}` }]);
    const html = render(finding, undefined, 'summary', rounds);
    expect(html).toContain('Question 1');
    expect(html).toContain('Show 3 more replies');
    expect(html).not.toContain('Answer 1');
    expect(html).not.toContain('Question 2');
    expect(html).not.toContain('Answer 2');
    expect(html.indexOf('Show 3 more replies')).toBeLessThan(html.indexOf('Question 3'));
    expect(html).toContain('Answer 3');
    expect(render(finding, undefined, 'summary', rounds.slice(0, 4))).not.toContain('more replies');
  });

  it.each(['summary', 'inline'] as const)('renders reviewer file citations in %s without exposing Markdown delimiters', place => {
    const path = '/Users/me/Library/Application Support/Shifting/worktree/BaseIcebergConnectorTest.java:4436';
    const html = render(finding, undefined, place, [{ ...reviewFixture().messages[1], findingId: finding.id,
      body: `In [BaseIcebergConnectorTest.java:4436](<${path}>), the limit is **100**:\n\n\`\`\`java\nassertUpdate("CREATE TABLE example");\n\`\`\``,
    }]);
    expect(html).toContain(`<p>In <code title="${path}">BaseIcebergConnectorTest.java:4436</code>, the limit is <strong>100</strong>:</p>`);
    expect(html).toContain('class="hljs" data-language="java"');
    expect(html).not.toContain('href="https://github.com/Users/');
  });

  it('says why a finding is resolved, in its one row and above its comment, and keeps Reopen', () => {
    const mine = render({ ...finding, state: 'RESOLVED', stateReason: 'Handled elsewhere' });
    expect(mine).toContain('<span class="fc__line1 is-folded">Handled elsewhere</span>');
    expect(mine).toContain('title="Resolved by you"');
    const developer = render({ ...finding, state: 'RESOLVED', stateReason: null, resolvedByTaskId: 'developer-task' });
    expect(developer).toContain('Resolved by the developer.');
    expect(developer).not.toContain('Resolved by you');
    for (const html of [mine, developer]) {
      expect(html).toContain('>Reopen</button>');
      expect(html).toContain('class="fc can-fold"');
    }
  });

  it('says why the reviewer withdrew a finding and offers no way to post it', () => {
    const html = render({ ...finding, state: 'WITHDRAWN', stateReason: 'The lock is released in finally.' });
    expect(html).toContain('<span class="fc__line1 is-folded">The lock is released in finally.</span>');
    expect(html).toContain('>Ask why</button>');
    expect(html).not.toContain('>Add to review<');
    // Its conversation can still be copied from the menu.
    expect(html).toContain('aria-label="More actions"');
  });

  it('keeps the walkthrough, the evidence and the memory rules folded behind counts', () => {
    const plain = render({ ...finding, evidence: [] });
    for (const label of ['Walkthrough', 'Evidence ·', 'from repository memory']) expect(plain).not.toContain(label);
    const html = render({ ...finding, walkthrough: 'Input: `parse(null)`.\n\n```java\nreturn reader.read(input);\n```',
      memories: [{ id: 'm12', line: 'Document every new table property. (PR #31188 @alice)' }] });
    expect(html).toContain('title="Step by step, with code. Never posted."');
    expect(html).not.toContain('reader.read(input)');
    expect(html).toContain('title="Evidence · 2 references"');
    expect(html).not.toContain(finding.evidence[0].explanation);
    expect(html).toContain('title="1 rule from repository memory"');
    expect(html).not.toContain('Document every new table property');
  });

  it('keeps an outdated finding postable at the code and commit it was found on', () => {
    const [run] = reviewFixture().runs;
    const html = render({ ...finding, outdated: true }, undefined, 'summary', [], { runs: [run, { ...run, id: 'run-2', ordinal: 2, headSha: 'e'.repeat(40) }] });
    expect(html).toContain('Outdated</span>');
    expect(html).toContain('md-suggestion__row is-del');
    expect(html).toContain('>Add to review</button>');
    expect(html).toContain('>Resolve</button>');
  });

  it('does not say the code changed when a newer review of the same commit has not looked at a finding again', () => {
    const html = render({ ...finding, outdated: true });
    expect(html).toContain('Not rechecked</span>');
    expect(html).not.toContain('Outdated');
    expect(html).not.toContain('The code changed');
  });

  it('names the file wherever the diff around the card does not', () => {
    const where = (place: FindingPlace) => render(finding, undefined, place).match(/<span class="fc__where is-open"[^>]*>(.*?)<\/span><span class="fc__short/)?.[1].replace(/<[^>]+>/g, '');
    expect(where('inline')).toBe('Lines 118–119');
    expect(where('file')).toBe('Lines 118–119');
    expect(where('outside')).toBe(`${finding.path}:118–119`);
    expect(where('summary')).toBe(where('outside'));
  });

  it('ticks a comment into the review or out of it in place of its severity, and keeps the severity where it cannot be', () => {
    const box = (html: string) => html.match(/<input type="checkbox" class="fc__pick"[^>]*>/)?.[0] ?? null;
    expect(box(render(finding))).not.toContain('checked');
    expect(box(render(finding))).toContain('title="Critical severity · Tick to add it to your draft review. Nothing posts until you submit it."');
    expect(box(render(finding, draftItem))).toContain('checked=""');
    expect(box(render(finding, draftItem))).not.toContain('disabled');
    const posted = render(finding, { ...draftItem, published: true, publication: {
      state: 'PUBLISHED', remoteReviewId: 1, remoteCommentId: 2, url: 'https://github.com/owner/repository/pull/30304#discussion_r2', at: finding.updatedAt } });
    for (const html of [posted, render({ ...finding, state: 'RESOLVED' }), render({ ...finding, state: 'WITHDRAWN' })]) {
      expect(box(html)).toBeNull();
      expect(html).toContain('title="Critical severity"');
    }
  });

  it('offers a provisional finding for questions only, and says why it cannot be added yet', () => {
    const review = reviewFixture();
    const html = render(finding, undefined, 'summary', [], { runs: [{ ...review.runs[0], state: 'RUNNING', endedAt: null, coverage: null }] });
    expect(html).toContain('Provisional</span>');
    expect(html).toContain('<button type="button" class="fc-act is-main" disabled="" title="Wait for the review to finish. Provisional findings can change.">Add to review</button>');
    expect(html).toContain('>Ask</button>');
    expect(html).toMatch(/<input type="checkbox" class="fc__pick" disabled=""[^>]*title="Critical severity · Wait for the review to finish\. Provisional findings can change\."/);
  });

  it('tints the lines the change added and leaves context plain, as Changes does', () => {
    const html = render({ ...finding, body: 'Guard the empty value.', addedLines: [119] });
    expect(html.match(/<tr class="is-context">/g)).toHaveLength(1);
    expect(html.match(/<tr class="is-add">/g)).toHaveLength(1);
    expect(html.indexOf('<tr class="is-context">')).toBeLessThan(html.indexOf('<tr class="is-add">'));
  });

  it('shows its code above its words, led by up to five lines of the diff above the commented ones', () => {
    const row = (kind: 'context' | 'add' | 'del', oldLine: number | null, newLine: number | null) => ({ kind, oldLine, newLine, content: `line ${oldLine ?? newLine}` });
    const rows = [row('context', 111, 111), row('context', 112, 112), row('del', 113, null), row('add', null, 113), row('context', 114, 114), row('context', 115, 115),
      row('context', 116, 116), row('context', 117, 117), row('context', 118, 118), row('add', null, 119)];
    const html = render({ ...finding, body: 'Guard the empty value.', rows });
    const numbers = [...html.matchAll(/<td class="is-line">(\d*)<\/td>/g)].map(match => match[1]);
    expect(numbers).toEqual(['113', '114', '115', '116', '117', '118', '119']);
    expect(html.indexOf('class="cx')).toBeLessThan(html.indexOf('class="fc__comment'));
    // A range that folds keeps its own lines in view instead.
    const long = render({ ...finding, endLine: 125, range: 'R118–R125', excerpt: Array.from({ length: 8 }, (_, index) => `step${index}();`), body: 'Eight lines.', rows });
    expect(long.match(/<td class="is-line">/g)).toHaveLength(8);
  });

  it('folds a long excerpt to eight lines, and to six in a narrow card', () => {
    const lines = Array.from({ length: 20 }, (_, index) => `    step${index}();`);
    const html = render({ ...finding, endLine: 137, range: 'R118–R137', excerpt: lines, body: 'Twenty lines.' });
    expect(html.match(/<td class="is-line">/g)).toHaveLength(8);
    expect(html).toContain('<span class="is-wide-only">12 more lines</span><span class="is-narrow-only">14 more lines</span>');
    const short = render({ ...finding, endLine: 124, range: 'R118–R124', excerpt: lines.slice(0, 7), body: 'Seven lines.' });
    expect(short.match(/<td class="is-line">/g)).toHaveLength(7);
    expect(short).toContain('<button type="button" class="cx__more is-narrow-only">');
  });

  it('keeps suggestions on deleted lines as ordinary code, like GitHub review comments', () => {
    const html = render({ ...finding, side: 'LEFT', range: 'L118–L119' });
    expect(html.match(/<tr class="is-del">/g)).toHaveLength(2);
    expect(html).toContain('<span>suggestion</span>');
    expect(html).not.toContain('md-suggestion');
  });

  it('does not invent line numbers when a saved deletion excerpt has gaps', () => {
    const html = render({ ...finding, side: 'LEFT', endLine: 123, range: 'L118–L123' });
    expect(html).toContain('<span class="fc__range">:118–123</span>');
    expect(html.match(/<td class="is-line"><\/td>/g)).toHaveLength(2);
    expect(html).toContain('<span class="hljs-keyword">return</span> result;');
  });

  it('shows a finding about the whole pull request without code, and offers only the review summary', () => {
    const whole: ReviewFindingDto = { ...finding, title: 'Nit: the commit subject names the file', severity: null,
      body: 'Commit message: name the behavior. Proposed subject: Reject null widget input',
      path: null, side: null, startLine: null, endLine: null, range: null, excerpt: [] };
    const html = render(whole);
    expect(html).toContain('Whole change');
    expect(html).not.toContain('is-excerpt');
    expect(html).toContain('title="Adds this text to your review summary, which you can edit before submitting">Add to review</button>');
    expect(html).not.toContain('View in Changes');
    // A finding with no severity is drawn as the lowest.
    expect(html).toContain('title="Low severity · Tick to add it to your draft review.');

    const inSummary = renderToStaticMarkup(<ReviewFindingCard viewerLogin="reviewer" viewerAvatarUrl={null} finding={whole}
      review={reviewFixture({ findings: [whole], draft: reviewDraftFixture({ body: `Thanks.\n\n${whole.body}`, version: 2, updatedAt: whole.updatedAt }) })} actions={actions} />);
    expect(inSummary).toContain('In my review</span>');
    expect(inSummary).toContain('title="Remove this finding’s text from your review summary">Remove</button>');
    expect(inSummary).toContain('<p>Thanks.</p>');
    expect(inSummary).not.toContain('>Add to review<');
  });

  it('renders the saved outgoing text independently of later finding revisions and resolution', () => {
    const original = comment(render(finding, draftItem));
    expect(original).toContain('Guard the empty value.');
    expect(original).toContain('orElseThrow');
    for (const state of ['OPEN', 'RESOLVED', 'WITHDRAWN'] as const) {
      const changed = { ...finding, state, revision: 2, body: 'The agent changed its conclusion',
        path: 'src/Other.java', startLine: 1, endLine: 1, range: 'R1', excerpt: ['Different code'] };
      const html = render(changed, draftItem);
      expect(html).toContain('Guard the empty value.');
      expect(comment(html)).not.toContain('The agent changed its conclusion');
      if (state !== 'OPEN') expect(html).toContain('Your saved review is unchanged.');
    }
  });
});
