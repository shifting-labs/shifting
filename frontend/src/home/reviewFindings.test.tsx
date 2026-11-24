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
import { reviewDraftFixture, reviewFixture } from '../pulls/agent-review/fixtures/review';
import { findingPublication } from '../pulls/agent-review/model';
import { AskContext, type Ask } from './askInCard';
import { ReviewFindings, inReview, withPending } from './ReviewFindings';

const review = reviewFixture();
const lined = review.findings.filter(finding => finding.path !== null && finding.state === 'OPEN');
const none: ReadonlySet<string> = new Set();

describe('What a review card posts', () => {
  it('starts with every finding on a line in the review, until the user takes one out', () => {
    expect(lined.length).toBeGreaterThan(1);
    expect(lined.every(finding => inReview(review, finding, none))).toBe(true);
    expect(inReview(review, lined[0], new Set([lined[0].id]))).toBe(false);
  });

  it('draws a finding still in the review as its pending comment, without writing anything', () => {
    const shown = withPending(review, lined[0], none);
    expect(findingPublication(review, lined[0]).kind).toBe('publishable');
    expect(findingPublication(shown, lined[0]).kind).toBe('draft');
    expect(shown.draft?.items.filter(item => item.findingId === lined[0].id)).toHaveLength(1);
    expect(review.draft).toBeNull();
    expect(withPending(review, lined[0], new Set([lined[0].id]))).toBe(review);
  });

  it('counts a comment already saved in the pull request’s review once', () => {
    const pending = withPending(review, lined[0], none).draft?.items[0];
    expect(pending).toBeDefined();
    const saved = reviewFixture({ draft: reviewDraftFixture({ items: pending === undefined ? [] : [{ ...pending, id: 'item-1' }] }) });
    expect(inReview(saved, lined[0], none)).toBe(true);
    expect(withPending(saved, lined[0], none)).toBe(saved);
  });
});

describe('A review card’s findings on Home', () => {
  const ask: Ask = { id: null, move: () => {}, enter: () => {}, leave: () => {}, viewer: { login: 'riley', avatarUrl: null } };
  const render = (excluded: ReadonlySet<string>, id: string | null = null) => renderToStaticMarkup(
    <AskContext.Provider value={{ ...ask, id }}>
      <ReviewFindings cardKey="card" review={review} findings={lined} excluded={excluded} onReview={() => {}} onExclude={() => {}} />
    </AskContext.Provider>);

  it('draws each as the review’s own finding card, the first open, each starting in the review, with Home’s Ask', () => {
    const html = render(none);
    expect(html.match(/<article class="agr-finding/g)).toHaveLength(lined.length);
    expect(html.match(/<details[^>]* open=""/g)).toHaveLength(1);
    expect(html.match(/>✓ In my review</g)).toHaveLength(lined.length);
    expect(html.match(/<span>Ask the reviewer about this finding…<\/span>/g)).toHaveLength(lined.length);
    expect(html).not.toContain('>Ask reviewer<');
  });

  it('offers Add to my review for a finding taken out, and puts the composer in the finding asked about', () => {
    const html = render(new Set([lined[1].id]), `card:${lined[0].id}`);
    expect(html.match(/>✓ In my review</g)).toHaveLength(lined.length - 2);
    expect(html).toContain('Add to my review');
    expect(html).toContain('class="upfront-finding is-asking"');
    expect(html).toContain('Reviewer');
    expect(html).toContain('Leave<kbd>Esc</kbd>');
  });
});
