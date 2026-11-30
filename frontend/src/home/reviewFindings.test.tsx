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
import { AskContext, type Ask } from './askInCard';
import { ReviewFindings } from './ReviewFindings';

const review = reviewFixture();
const lined = review.findings.filter(finding => finding.path !== null && finding.state === 'OPEN');
describe('A review card’s findings on Home', () => {
  const ask: Ask = { id: null, move: () => {}, enter: () => {}, leave: () => {}, viewer: { login: 'riley', avatarUrl: null } };
  const render = (current = review, id: string | null = null) => renderToStaticMarkup(
    <AskContext.Provider value={{ ...ask, id }}>
      <ReviewFindings cardKey="card" review={current} findings={lined} onReview={() => {}} />
    </AskContext.Provider>);

  it('draws private findings as their own cards under their count, the first open, each with its tick and Home’s Ask box', () => {
    const html = render();
    expect(html.match(/<article class="fc is-narrow can-fold"/g)).toHaveLength(lined.length);
    expect(html.match(/<details[^>]* open=""/g)).toHaveLength(1);
    expect(html).toContain(`<span class="upfront-findings__label">Your comments</span><span title="How many of these comments go out with your review">0 of ${lined.length} in your review</span>`);
    expect(html).toContain('>Open all</button>');
    expect(html).toContain('>Fold all</button>');
    expect(html.match(/aria-pressed="false"[^>]*>(?:<span[^>]*><\/span>)Left out<\/button>/g)).toHaveLength(lined.length);
    expect(html.match(/>Post comment<\/button>/g)).toHaveLength(lined.length);
    expect(html).not.toContain('>Add to review<');
    expect(html.match(/<span>Ask the reviewer about this comment…<\/span>/g)).toHaveLength(lined.length);
    expect(html).not.toContain('>Ask</button>');
  });

  it('uses saved outgoing text from the shared draft and puts Ask in the selected finding', () => {
    const finding = lined[0];
    const lines = findingLines(finding);
    if (lines === null) throw new Error('The first finding needs a code anchor');
    const draft = reviewDraftFixture({ items: [{ id: 'item-1', source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision,
      commitId: finding.validatedHeadSha, path: lines.path, side: lines.side, line: lines.endLine, startLine: lines.startLine,
      body: 'Edited in another view', included: true, published: false, publication: null }] });
    const html = render({ ...review, draft }, `card:${lined[1].id}`);
    expect(html.match(/aria-pressed="true"[^>]*>.*?In my review<\/button>/g)).toHaveLength(1);
    expect(html).toContain(`1 of ${lined.length} in your review`);
    expect(html).toContain('>Remove</button>');
    expect(html).toContain('Edited in another view');
    expect(html).toContain('class="upfront-finding is-asking"');
    expect(html).toContain('Reviewer');
    expect(html).toContain('Leave<kbd>Esc</kbd>');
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
