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
import type { RunningTask } from '../agents/runningTaskModel';
import { TaskPill, clockLength } from './TaskPills';

const task: RunningTask = { id: 't41', workspaceId: 'w1', title: 'Parallelize manifest reads', repository: 'owner/repo', kind: 'TASK', targetId: 't41',
  status: 'RUNNING', startedAt: new Date(Date.now() - 65_000).toISOString(), expiresAt: null, pullRequestNumber: null, branch: null };

describe('A task pill under the composer', () => {
  it('counts time as a clock does', () => {
    expect(clockLength(65_000)).toBe('1:05');
    expect(clockLength(3_725_000)).toBe('1:02:05');
    expect(clockLength(-5)).toBe('0:00');
  });

  it.each([
    ['REVIEW', 'Review', 'eye'],
    ['TASK', 'Development', 'code-xml'],
    ['CHERRY_PICK', 'Development', 'code-xml'],
    ['CI_FIX', 'Development', 'code-xml'],
  ] as const)('shows the %s kind as %s', (kind, label, glyph) => {
    const html = renderToStaticMarkup(<TaskPill task={{ ...task, kind }} fresh={false} />);
    expect(html).toContain(`class="task-pill__type" role="img" aria-label="${label}"`);
    expect(html).toContain(`lucide-${glyph}`);
  });

  it('names the task and its step, keeps a clock and a moving line, and says what a click does', () => {
    const html = renderToStaticMarkup(<TaskPill task={task} fresh={false} />);
    expect(html).toContain('role="listitem"');
    expect(html).toContain('class="task-pill__title">Parallelize manifest reads<');
    expect(html).toContain('class="task-pill__now">Working<');
    expect(html).toMatch(/role="timer" class="task-pill__clock">1:0\d</);
    expect(html).toContain('class="task-pill__bar"');
    expect(html).toContain('title="Parallelize manifest reads · owner/repo · Working. Click for details."');
    expect(renderToStaticMarkup(<TaskPill task={task} fresh />)).toContain('class="task-pill is-new"');
  });
});
