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
import MergeVerdict from './MergeVerdict';
import { parseAgentReview } from './contracts';
import { reviewFixture } from './fixtures/review';

function parsed(mergeVerdict: unknown) {
  return parseAgentReview(JSON.parse(JSON.stringify({ ...reviewFixture(), mergeVerdict })));
}

function verdictOf(value: unknown) {
  const verdict = parsed(value).mergeVerdict;
  if (verdict === null) throw new Error('No verdict');
  return verdict;
}

describe('MergeVerdict', () => {
  it('shows the verdict folded to what blocks it first', () => {
    const verdict = verdictOf({ verdict: 'NOT_YET', reasons: ['1 High finding open', 'Checks failing'], judgment: 'The lock order changed.' });
    expect(verdict).toEqual({ verdict: 'NOT_YET', reasons: ['1 High finding open', 'Checks failing'], judgment: 'The lock order changed.' });

    const html = renderToStaticMarkup(<MergeVerdict verdict={verdict} />);

    expect(html).toContain('Not yet');
    expect(html).toContain('1 High finding open · 2 more');
    expect(html).toContain('aria-label="Show the reasons"');
    expect(html).not.toContain('Checks failing');
  });

  it('shows Ready with the reviewer’s own sentence', () => {
    const html = renderToStaticMarkup(<MergeVerdict verdict={verdictOf({ verdict: 'READY', reasons: [], judgment: 'Both paths are tested.' })} />);
    expect(html).toContain('Ready');
    expect(html).toContain('Both paths are tested.');
    expect(html).not.toContain('more');
  });

  it('has none before a findings run has finished', () => {
    expect(parsed(null).mergeVerdict).toBeNull();
    expect(parseAgentReview(JSON.parse(JSON.stringify(reviewFixture()))).mergeVerdict).toBeNull();
    expect(() => parsed({ verdict: 'MAYBE', reasons: [] })).toThrow('merge verdict');
  });
});
