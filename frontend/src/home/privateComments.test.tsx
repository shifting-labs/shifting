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
import { PendingReviewCards } from '../pulls/PullChanges';
import { findingLines } from '../pulls/agent-review/contracts';
import { reviewDraftFixture, reviewFixture } from '../pulls/agent-review/fixtures/review';
import { AskContext, NO_ASK } from './askInCard';
import { PrivateComments, commentNumber } from './PrivateComments';

const review = reviewFixture();
const lined = review.findings.filter(finding => finding.path !== null && finding.state === 'OPEN');
describe('A finished review’s private comments on Home', () => {
  const render = (current = review, id: string | null = null) => renderToStaticMarkup(
    <AskContext.Provider value={{ ...NO_ASK, id, viewer: { login: 'riley', avatarUrl: null } }}>
      <PrivateComments cardKey="card" review={current} findings={lined} onReview={() => {}} />
    </AskContext.Provider>);

  it('draws a box for each, with its number, where it is, how severe, its words and what can be done with it', () => {
    const html = render();
    expect(html.match(/<article class="private-comment"/g)).toHaveLength(lined.length);
    expect(html).toContain(`<span class="private-comments__dim">${lined.length}</span>`);
    expect(html).toContain('0 in your review');
    expect(html).toContain('>Fold all</button>');
    expect(html).toContain('<code class="private-comment__file" title="plugin/catalog/src/main/java/com/example/iceberg/IcebergSortField.java">IcebergSortField.java</code>'
      + '<span class="private-comment__range">Lines 118–131</span>');
    expect(html.match(/<span class="private-comment__dot is-critical"><\/span>Critical/g)).toHaveLength(1);
    expect(html.match(/>Add to my review<\/button>/g)).toHaveLength(lined.length);
    expect(html.match(/>Reply<\/button>/g)).toHaveLength(lined.length);
    expect(html.match(/>View in Changes/g)).toHaveLength(lined.length);
    expect(html).not.toContain('In my review');
    // A comment goes by its label's number, which never moves.
    expect(commentNumber({ ...lined[0], label: 'F-12' })).toBe('12');
  });

  it('shows the words that post and where each comment stands with the review', () => {
    const finding = lined[0];
    const lines = findingLines(finding);
    if (lines === null) throw new Error('The first finding needs a code anchor');
    const item = { id: 'item-1', source: 'AGENT_FINDING' as const, findingId: finding.id, findingRevision: finding.revision,
      commitId: finding.validatedHeadSha, path: lines.path, side: lines.side, line: lines.endLine, startLine: lines.startLine,
      body: 'Edited in another view', included: true, published: false, publication: null };
    const html = render({ ...review, draft: reviewDraftFixture({ items: [item] }) }, `card:${lined[1].id}`);
    expect(html).toContain('1 in your review');
    expect(html.match(/>In my review<\/span>/g)).toHaveLength(1);
    expect(html.match(/>Remove from my review<\/button>/g)).toHaveLength(1);
    expect(html).toContain('Edited in another view');
    // The comment the composer asks about is marked.
    expect(html).toContain(`<article class="private-comment is-here" data-finding-id="${lined[1].id}"`);
    // On its way or posted, it can be neither removed nor added again.
    for (const [change, state] of [[{ published: true }, 'Posted'],
      [{ publication: { state: 'RESERVED' as const, remoteCommentId: null, remoteReviewId: null, url: null, at: review.createdAt } }, 'Sending']] as const) {
      const sent = render({ ...review, draft: reviewDraftFixture({ items: [{ ...item, ...change }] }) });
      expect(sent).toContain(`${state}</span>`);
      expect(sent.match(/>Remove from my review<\/button>/g)).toBeNull();
      expect(sent.match(/>Add to my review<\/button>/g)).toHaveLength(lined.length - 1);
    }
  });

  it('says under a comment’s talk where the answer to its question stands', () => {
    const finding = lined[0];
    const asked = { id: 'q1', findingId: finding.id, author: 'USER' as const, body: 'Are you sure?', targetRevision: finding.revision, turnId: 't1', queuedInputId: null,
      createdAt: review.createdAt };
    const working = render({ ...review, state: 'OPEN', messages: [asked], activeTurn: { id: 't1', state: 'RUNNING', startedAt: review.createdAt, cancellationRequestedAt: null } });
    expect(working).toContain('<span class="private-reply__words">Preparing</span>');
    expect(working).toContain(`aria-label="Private talk about comment ${commentNumber(finding)}"`);
    // While its answer is worked on, the talk stays open, whatever its fold.
    expect(working).not.toContain('private-comment__fold is-talk');
    const ended = render({ ...review, state: 'OPEN', messages: [asked], activeTurn: null });
    expect(ended).toContain('No answer: its turn ended without one');
    expect(ended).toContain('>Try again</button>');
    const answered = render({ ...review, state: 'OPEN', messages: [asked, { ...asked, id: 'a1', author: 'AGENT', body: 'Yes.' }], activeTurn: null });
    expect(answered).not.toContain('private-reply');
  });
});

it.each([['RESERVED', 'Sending…'], ['UNCERTAIN', 'Delivery unconfirmed']] as const)(
  'shows the text of a manual comment with %s delivery and keeps it locked',
  (state, label) => {
    const html = renderToStaticMarkup(<PendingReviewCards repository={review.repo} onChange={() => {}}
      items={[{ id: 'manual-1', source: 'MANUAL', findingId: null, findingRevision: null, commitId: review.observedHeadSha, path: 'src/cache.ts',
        line: 12, startLine: null, side: 'RIGHT', body: 'My pending comment', included: true, published: false,
        publication: { state, remoteCommentId: null, remoteReviewId: null, url: null, at: review.createdAt } }]} />);
    expect(html).toContain(label);
    expect(html).toContain('My pending comment');
    expect(html).not.toContain('>Edit<');
    expect(html).not.toContain('>Discard<');
  },
);
