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
import type { ResourceDiskDto, ResourceTaskDto, ResourceTasksDto } from './contracts';
import { bytes, cleanups, cost, diskSegments, groupRows, minutes, percent, relativeDays, share, tokens } from './model';
import type { ResourceNow } from './sampler';

const GB = 1024 ** 3;

function task(id: string, state: ResourceTaskDto['state'], extra: Partial<ResourceTaskDto> = {}): ResourceTaskDto {
  return {
    id, workspaceId: 'ws', title: `Task ${id}`, repository: 'acme/payments', agent: 'Claude', kind: 'TASK', state, worktree: `/w/${id}`, worktreeOwnerId: null,
    finishedAt: null, deleteAfter: null, workedMillis: 0, inputTokens: 0, cachedInputTokens: 0, outputTokens: 0, cost: null, unpriced: false,
    pageSeconds: 0, editorSeconds: 0, terminalSeconds: 0, uncommitted: false, unpushed: 0, ...extra,
  };
}

const TASKS: ResourceTasksDto = {
  tasks: [
    task('a', 'OPEN', { workedMillis: 3_600_000, inputTokens: 900, outputTokens: 100, cost: 2 }),
    task('b', 'RUNNING', { workedMillis: 60_000, pageSeconds: 30, editorSeconds: 30 }),
    task('c', 'FINISHED', { finishedAt: new Date(Date.now() - 3 * 86_400_000).toISOString() }),
    task('d', 'WAITING'),
  ],
  days: [],
};

const DISK: ResourceDiskDto = {
  measuring: false, measuredAt: null,
  tasks: [
    { taskId: 'a', worktreeBytes: 2 * GB, buildBytes: GB, editorBytes: 0.1 * GB, staleEditorBytes: 0, clearableEditorBytes: 0.05 * GB, runtimeBytes: 0 },
    { taskId: 'c', worktreeBytes: 1 * GB, buildBytes: 0, editorBytes: 0, staleEditorBytes: 0, clearableEditorBytes: 0, runtimeBytes: 0 },
  ],
  repositoryBytes: 9 * GB, databaseBytes: 0.4 * GB, appDataBytes: 0.2 * GB, oldFolders: 2, oldFolderBytes: 5 * GB, freeBytes: 100 * GB, volumeBytes: 500 * GB,
  webCacheBytes: 0.5 * GB, editorStorageBytes: { a: 0.05 * GB },
};

const NOW: ResourceNow = {
  cores: 10, memoryBytes: 32 * GB, cpu: 30, usedBytes: 8 * GB,
  tasks: { b: { cpu: 20, memoryBytes: 3 * GB, processes: [{ name: 'Claude Code', cpu: 2, memoryBytes: GB }] } },
  app: { backend: { name: 'Backend', cpu: 4, memoryBytes: GB }, windows: { name: 'App windows', cpu: 2, memoryBytes: GB }, web: { name: 'Web pages', cpu: 1, memoryBytes: GB },
    groups: { name: 'Group pages', cpu: 0.5, memoryBytes: GB / 4 } },
};

describe('the resources model', () => {
  it('groups running, open, finished and Shifting rows, with sums', () => {
    const groups = groupRows(TASKS, NOW, DISK, null);
    expect(groups.map(group => [group.name, group.rows.map(row => row.id)])).toEqual([
      ['Running', ['b', 'd']], ['Open', ['a']], ['Finished', ['c']], ['Shifting', ['app:backend', 'app:windows', 'app:web', 'app:groups', 'app:repositories']],
    ]);
    const open = groups[1];
    expect(open.disk).toBeCloseTo(2.15 * GB);
    expect(open.tokens).toBe(1000);
    expect(groups[0].rows[0]).toMatchObject({ cpu: 20, memory: 3 * GB, yourTime: 60, diskBytes: 0 });
    expect(groups[0].rows[1].cpu).toBe(0);
    expect(groups[2].rows[0].sub).toBe('acme/payments · Claude · finished 3 days ago');
    expect(groups[3].rows[4]).toMatchObject({ cpu: null, memory: null, diskBytes: 9 * GB });
  });

  it('sorts inside each group and shows nothing measured as unknown', () => {
    const sorted = groupRows(TASKS, null, null, { key: 'worked', descending: true });
    expect(sorted[0].rows.map(row => row.id)).toEqual(['b', 'd']);
    expect(sorted[0].rows[0].cpu).toBeNull();
    expect(groupRows(TASKS, NOW, DISK, { key: 'cpu', descending: false })[0].rows.map(row => row.id)).toEqual(['d', 'b']);
  });

  it('offers what can be freed and splits the disk bar without counting it twice', () => {
    expect(cleanups(TASKS, DISK).map(item => [item.id, item.bytes])).toEqual([
      ['finished', GB], ['old', 5 * GB], ['editor', 0.05 * GB], ['web', 0.5 * GB],
    ]);
    const segments = diskSegments(TASKS, DISK);
    expect(segments.map(segment => segment.id)).toEqual(['tasks', 'repositories', 'app', 'free']);
    expect(segments[0].bytes).toBeCloseTo(2.15 * GB + GB - GB - 0.05 * GB);
    expect(segments[3].bytes).toBeCloseTo(6.55 * GB);
  });

  it('formats numbers briefly and hides zeros', () => {
    expect(bytes(0)).toBe('');
    expect(bytes(500 * 1024)).toBe('500 KB');
    expect(bytes(1000 * 1024 * 1024)).toBe('1.0 GB');
    expect(bytes(2.44 * GB)).toBe('2.4 GB');
    expect(bytes(112 * GB)).toBe('112 GB');
    expect(percent(0.25)).toBe('0.3%');
    expect(percent(0.02)).toBe('<0.1%');
    expect(percent(37.4)).toBe('37%');
    expect(minutes(134 * 60_000)).toBe('2h 14m');
    expect(minutes(20_000)).toBe('');
    expect(tokens(4_200_000)).toBe('4.2M');
    expect(tokens(820_000)).toBe('820K');
    expect(cost(12.4, false, true)).toBe('$12.40');
    expect(cost(null, true, true)).toBe('—');
    expect(cost(null, false, false)).toBe('');
    expect(share(5, 10)).toBe('50%');
    expect(share(0.01, 10)).toBe('4%');
    expect(relativeDays(new Date(Date.now() - 86_400_000).toISOString())).toBe('yesterday');
  });
});
