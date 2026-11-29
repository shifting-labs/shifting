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
import { describe, expect, it } from 'vitest';
import { parseBriefRules, parsePullBrief } from '../artifacts/contracts';
import { ruleCount } from './PullBrief';

describe('a pull request brief', () => {
  it('counts each rule once across both lists', () => {
    expect(ruleCount(null)).toBe(0);
    expect(ruleCount({ everywhere: '', repository: ' \n' })).toBe(0);
    expect(ruleCount({ everywhere: 'No copied code\n\n  No new behaviour without a test ', repository: 'No copied code\nChanges under storage/ need a maintainer' })).toBe(3);
  });

  it('reads a brief before and after its first page', () => {
    expect(parsePullBrief({ artifactId: null, writingSince: '2026-11-29T10:00:00Z', failure: null, versions: [] }))
      .toEqual({ artifactId: null, writingSince: '2026-11-29T10:00:00Z', failure: null, pages: [] });
    const page = { id: 'v1', artifactId: 'a1', key: 'p1', version: 1, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null };
    expect(parsePullBrief({ artifactId: 'a1', writingSince: null, failure: 'Stopped', versions: [{ page, verdict: 'NOT_GOOD' }, { page: { ...page, id: 'v2', version: 2 }, verdict: null }] })).toEqual({
      artifactId: 'a1', writingSince: null, failure: 'Stopped',
      pages: [{ id: 'v1', key: 'p1', version: 1, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null, verdict: 'NOT_GOOD' },
        { id: 'v2', key: 'p1', version: 2, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null, verdict: null }],
    });
    expect(() => parsePullBrief({ artifactId: 'a1', writingSince: null, failure: null, versions: [{ page, verdict: 'MAYBE' }] })).toThrow('Malformed brief verdict');
    expect(parseBriefRules({ everywhere: 'No copied code', repository: '' })).toEqual({ everywhere: 'No copied code', repository: '' });
  });
});
