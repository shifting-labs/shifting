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
import { ReviewFindings } from './ReviewFindings';

const review = reviewFixture();
const lined = review.findings.filter(finding => finding.path !== null && finding.state === 'OPEN');
describe('A review card’s findings on Home', () => {
  const render = (current = review, id: string | null = null) => renderToStaticMarkup(
    <AskContext.Provider value={{ ...NO_ASK, id, viewer: { login: 'riley', avatarUrl: null } }}>
      <ReviewFindings cardKey="card" review={current} findings={lined} onReview={() => {}} />
    </AskContext.Provider>);

  it('draws a row for each, with its words, where it is, how severe, and a tick for whether it goes out with the review', () => {
    const html = render();
    expect(html.match(/class="comment-row"/g)).toHaveLength(lined.length);
    expect(html).toContain(`<span>Your comments</span><span title="How many of these comments go out with your review">0 of ${lined.length} in your review</span>`);
    expect(html).toContain('>Read one by one</button>');
    expect(html.match(/aria-pressed="false"[^>]*title="Left out\. Click to add it to your review\."/g)).toHaveLength(lined.length);
    expect(html.match(/class="comment-desk__level is-critical">Critical</g)).toHaveLength(1);
    expect(html).toContain('<code title="plugin/catalog/src/main/java/com/example/iceberg/IcebergSortField.java">IcebergSortField.java</code><span>Lines 118–131</span>');
    expect(html).not.toContain('Post');
  });

  it('shows the words that post: what the review has, whatever else a comment says', () => {
    const finding = lined[0];
    const lines = findingLines(finding);
    if (lines === null) throw new Error('The first finding needs a code anchor');
    const item = { id: 'item-1', source: 'AGENT_FINDING' as const, findingId: finding.id, findingRevision: finding.revision,
      commitId: finding.validatedHeadSha, path: lines.path, side: lines.side, line: lines.endLine, startLine: lines.startLine,
      body: 'Edited in another view', included: true, published: false, publication: null };
    const html = render({ ...review, draft: reviewDraftFixture({ items: [item] }) }, `card:${lined[1].id}`);
    expect(html.match(/aria-pressed="true"[^>]*title="In my review\. Click to leave it out\."/g)).toHaveLength(1);
    expect(html).toContain(`1 of ${lined.length} in your review`);
    expect(html).toContain('<span class="comment-row__text">Edited in another view</span>');
    // On its way or posted, it can be neither left out nor added again.
    for (const [change, state] of [[{ published: true }, 'Posted'],
      [{ publication: { state: 'RESERVED' as const, remoteCommentId: null, remoteReviewId: null, url: null, at: review.createdAt } }, 'Sending']] as const) {
      const sent = render({ ...review, draft: reviewDraftFixture({ items: [{ ...item, ...change }] }) });
      expect(sent).toContain(`<span>${state}</span>`);
      expect(sent.match(/class="[^"]*review-tick[^"]*"[^>]*disabled=""|disabled=""[^>]*class="[^"]*review-tick/g)).toHaveLength(1);
    }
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
