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
import { beforeEach, expect, it, vi } from 'vitest';
import { pr } from '../pulls/fixtures/pullRequest';
import type { PrAttentionRead } from '../types';

const fetchAttentionPrs = vi.fn<[(string | null)?], Promise<PrAttentionRead>>();

beforeEach(() => {
  vi.resetModules();
  fetchAttentionPrs.mockReset();
  vi.stubGlobal('window', { bridge: { fetchAttentionPrs } });
});

it('keeps one array while the list is unchanged and names the copy it holds', async () => {
  const { readAttentionPrs } = await import('./attentionPrs');
  fetchAttentionPrs.mockResolvedValueOnce({ etag: 'v1', prs: [pr({ id: 1 })] });
  const first = await readAttentionPrs();
  expect(fetchAttentionPrs).toHaveBeenLastCalledWith(null);

  fetchAttentionPrs.mockResolvedValueOnce({ etag: 'v1', prs: null });
  expect(await readAttentionPrs()).toBe(first);
  expect(fetchAttentionPrs).toHaveBeenLastCalledWith('v1');

  // A write that changed no row moves only the version.
  fetchAttentionPrs.mockResolvedValueOnce({ etag: 'v2', prs: [pr({ id: 1 })] });
  expect(await readAttentionPrs()).toBe(first);
  fetchAttentionPrs.mockResolvedValueOnce({ etag: 'v3', prs: [pr({ id: 2 })] });
  expect((await readAttentionPrs()).map(row => row.id)).toEqual([2]);
  expect(fetchAttentionPrs).toHaveBeenLastCalledWith('v2');
});

it('answers from an update main sent, and gives a slow read its own rows', async () => {
  const { holdAttentionPrs, readAttentionPrs } = await import('./attentionPrs');
  const old = [pr({ id: 1 })];
  holdAttentionPrs(old, 'v1');
  let answer: (read: PrAttentionRead) => void = () => {};
  fetchAttentionPrs.mockReturnValueOnce(new Promise(resolve => { answer = resolve; }));
  const slow = readAttentionPrs();
  const sent = [pr({ id: 1 }), pr({ id: 2 })];
  holdAttentionPrs(sent, 'v2');
  answer({ etag: 'v1', prs: null });
  expect(await slow).toBe(old);
});
