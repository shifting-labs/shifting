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
import { PrivateComments } from './PrivateComments';

const review = reviewFixture();
const lined = review.findings.filter(finding => finding.path !== null && finding.state === 'OPEN');
describe('A finished review’s private comments on Home', () => {
  const render = (current = review) => renderToStaticMarkup(
    <AskContext.Provider value={{ ...NO_ASK, viewer: { login: 'riley', avatarUrl: null } }}>
      <PrivateComments review={current} findings={lined} onReview={() => {}} />
    </AskContext.Provider>);

  it('draws each as the finding card Summary and Changes draw, under one head that counts them', () => {
    const html = render();
    expect(html.match(/<article class="fc" id="agent-review-finding-/g)).toHaveLength(lined.length);
    expect(html).toContain(`<span class="private-comments__dim">${lined.length}</span>`);
    expect(html).toContain('0 in your review');
    expect(html).toContain('<bdi>plugin/catalog/src/main/java/com/example/iceberg/<b>IcebergSortField.java</b></bdi>');
    expect(html.match(/>Ask<\/button>/g)).toHaveLength(lined.length);
    expect(html).not.toContain('In my review');
  });

  it('shows as many as its card asks for, each the same finding card, and the rest behind one link', () => {
    const html = renderToStaticMarkup(<AskContext.Provider value={{ ...NO_ASK, viewer: { login: 'riley', avatarUrl: null } }}>
      <PrivateComments review={review} findings={lined} onReview={() => {}} limit={2} />
    </AskContext.Provider>);
    expect(html.match(/<article class="fc" id="agent-review-finding-/g)).toHaveLength(2);
    expect(html).toContain(`<span class="private-comments__dim">${lined.length}</span>`);
    expect(html).toMatch(new RegExp(`class="slate-tl-link private-comments__more"><svg.*?</svg>${lined.length - 2} more comment</button>`));
  });

  it('counts and marks the ones in the user’s review', () => {
    const finding = lined[0];
    const lines = findingLines(finding);
    if (lines === null) throw new Error('The first finding needs a code anchor');
    const item = { id: 'item-1', source: 'AGENT_FINDING' as const, findingId: finding.id, findingRevision: finding.revision,
      commitId: finding.validatedHeadSha, path: lines.path, side: lines.side, line: lines.endLine, startLine: lines.startLine,
      body: 'Edited in another view', included: true, published: false, publication: null };
    const html = render({ ...review, draft: reviewDraftFixture({ items: [item] }) });
    expect(html).toContain('1 in your review');
    expect(html.match(/In my review<\/span>/g)).toHaveLength(1);
    expect(html).toContain('Edited in another view');
  });

  it('says under the talk about the whole review where its answer stands', () => {
    const asked = { id: 'q1', findingId: null, author: 'USER' as const, body: 'Is this ready?', targetRevision: 1, turnId: 't1', queuedInputId: null,
      createdAt: review.createdAt };
    const working = render({ ...review, state: 'OPEN', messages: [asked], activeTurn: { id: 't1', state: 'RUNNING', startedAt: review.createdAt, cancellationRequestedAt: null } });
    expect(working).toContain('<span class="private-reply__words">Preparing</span>');
    expect(working).toContain('aria-label="Talk about this review"');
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
