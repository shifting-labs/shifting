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
import type { AgendaTargetDto } from '../types';
import { split } from '../agents/fixtures/splitLink';
import { chainRows } from './MyWorkCard';

const pull = (number: number): AgendaTargetDto => ({ kind: 'PULL', repo: 'owner/repository', number, workspaceId: 'ws', id: null, connectionId: null, cloudId: null });
const row = (number: number) => ({ key: `pr:${number}`, target: pull(number), label: `repository#${number}`, title: `Pull request ${number}`, pull: null,
  next: 'Waiting on review', entry: null });

describe('My work', () => {
  it('puts a fix on the line under the pull request it unblocks, which says what it waits on', () => {
    const chained = chainRows({ progress: [], review: [row(812), row(500)], needs: [], ready: [row(915)] }, [split]);
    expect(chained.review.map(each => [each.key, each.sub ?? false, each.next])).toEqual([
      ['pr:812', false, 'Waits on #915; continues when it merges'],
      ['pr:915', true, 'Waiting on review'],
      ['pr:500', false, 'Waiting on review'],
    ]);
    expect(chained.ready).toEqual([]);
  });

  it('leaves the lines alone without a split, or when the fix is not listed', () => {
    const rows = { progress: [], review: [row(812)], needs: [], ready: [] };
    expect(chainRows(rows, [])).toEqual(rows);
    expect(chainRows(rows, [split]).review[0].next).toBe('Waits on #915; continues when it merges');
  });
});
