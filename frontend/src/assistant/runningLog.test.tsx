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
import { RunningLine, clockLength } from './RunningLog';

const task: RunningTask = { id: 't41', workspaceId: 'w1', title: 'Parallelize manifest reads', repository: 'owner/repo', kind: 'TASK', targetId: 't41',
  status: 'RUNNING', startedAt: new Date(Date.now() - 65_000).toISOString(), expiresAt: null, pullRequestNumber: null, branch: null, parentId: null, endedAt: null, model: null, issueNumber: null, jiraKey: null, waiting: false };

describe('A running task under the composer', () => {
  it('counts time as a clock does', () => {
    expect(clockLength(65_000)).toBe('1:05');
    expect(clockLength(3_725_000)).toBe('1:02:05');
    expect(clockLength(-5)).toBe('0:00');
  });

  it.each([['REVIEW', 'Review'], ['TASK', 'Development'], ['CI_FIX', 'Development']] as const)('names the %s kind as %s', (kind, label) => {
    expect(renderToStaticMarkup(<RunningLine task={{ ...task, kind }} open={false} onToggle={() => {}} />)).toContain(`role="img" aria-label="${label}, running"`);
  });

  it('is one line with its title, step and clock, and opens to its steps and Open', () => {
    const shut = renderToStaticMarkup(<RunningLine task={task} open={false} onToggle={() => {}} />);
    expect(shut).toContain('aria-expanded="false"');
    expect(shut).toContain('class="run-log__title">Parallelize manifest reads<');
    expect(shut).toContain('class="run-log__now">Working<');
    expect(shut).toMatch(/role="timer" class="run-log__clock">1:0\d</);
    expect(shut).not.toContain('run-log__steps');
    const open = renderToStaticMarkup(<RunningLine task={task} open onToggle={() => {}} />);
    expect(open).toContain('aria-expanded="true"');
    expect(open).toContain('class="run-log__now"></span>');
    expect(open).toMatch(/<ol class="run-log__steps" aria-label="Newest steps"><li class="is-live" title="Working">/);
    expect(open).toContain('>Open</button>');
  });
});
