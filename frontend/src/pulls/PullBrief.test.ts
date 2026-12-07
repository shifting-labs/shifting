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
import { parseBriefRules, parseBrief } from '../artifacts/contracts';
import { ruleCount } from './PullBrief';

describe('a pull request brief', () => {
  it('counts each rule once across both lists and the built-in rules that are on', () => {
    const checks = { id: 'builtin-checks-pass', text: 'All CI checks pass', on: true };
    expect(ruleCount(null)).toBe(0);
    expect(ruleCount({ everywhere: '', repository: ' \n', builtIn: [] })).toBe(0);
    expect(ruleCount({ everywhere: 'No copied code\n\n  No new behaviour without a test ', repository: 'No copied code\nChanges under storage/ need a maintainer', builtIn: [] }))
      .toBe(3);
    expect(ruleCount({ everywhere: 'All CI checks pass', repository: '', builtIn: [checks, { id: 'builtin-no-secrets', text: 'No secrets', on: false }] })).toBe(1);
    expect(ruleCount({ everywhere: 'No copied code', repository: '', builtIn: [checks] })).toBe(2);
  });

  it('reads a brief before and after its first page', () => {
    expect(parseBrief({ artifactId: null, writingSince: '2026-11-29T10:00:00Z', failure: null, versions: [] }))
      .toEqual({ artifactId: null, writingSince: '2026-11-29T10:00:00Z', failure: null, pages: [] });
    const page = { id: 'v1', artifactId: 'a1', key: 'p1', version: 1, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null };
    expect(parseBrief({ artifactId: 'a1', writingSince: null, failure: 'Stopped', versions: [{ page, verdict: 'NOT_GOOD' }, { page: { ...page, id: 'v2', version: 2 }, verdict: null }] })).toEqual({
      artifactId: 'a1', writingSince: null, failure: 'Stopped',
      pages: [{ id: 'v1', key: 'p1', version: 1, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null, verdict: 'NOT_GOOD' },
        { id: 'v2', key: 'p1', version: 2, title: 'Uploads retry', commit: 'abc1234', writtenAt: '2026-11-29T10:00:00Z', turnId: null, verdict: null }],
    });
    expect(() => parseBrief({ artifactId: 'a1', writingSince: null, failure: null, versions: [{ page, verdict: 'MAYBE' }] })).toThrow('Malformed brief verdict');
    const builtIn = [{ id: 'builtin-checks-pass', text: 'All CI checks pass', on: false }];
    expect(parseBriefRules({ everywhere: 'No copied code', repository: '', builtIn })).toEqual({ everywhere: 'No copied code', repository: '', builtIn });
    expect(() => parseBriefRules({ everywhere: '', repository: '', builtIn: [{ id: 'builtin-checks-pass', text: 'All CI checks pass' }] })).toThrow();
  });
});
