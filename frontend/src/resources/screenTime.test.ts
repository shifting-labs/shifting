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
import { localDay, ScreenTimeTracker, type ScreenTimeEntry, type TrackerHost } from './screenTime';

function host(overrides: Partial<TrackerHost> = {}) {
  const sent: ScreenTimeEntry[][] = [];
  const state = { now: new Date(2026, 11, 7, 23, 59, 50), idle: 0, focused: true, editor: null as string | null, fail: false };
  const value: TrackerHost = {
    now: () => state.now,
    idleSeconds: () => state.idle,
    windowFocused: () => state.focused,
    visibleEditorTask: () => state.editor,
    send: async entries => {
      if (state.fail) throw new Error('backend away');
      sent.push(entries);
    },
    ...overrides,
  };
  return { value, sent, state };
}

describe('the your-time tracker', () => {
  it('counts the task in front while Shifting is active and the user is here', async () => {
    const { value, sent, state } = host();
    const tracker = new ScreenTimeTracker(value);
    tracker.tick();
    tracker.setFocus({ taskId: 't1', surface: 'PAGE' });
    tracker.tick();
    tracker.tick();
    state.idle = 61;
    tracker.tick();
    state.idle = 0;
    state.focused = false;
    tracker.tick();
    await tracker.flush();
    expect(sent).toEqual([[{ taskId: 't1', day: '2026-12-07', surface: 'PAGE', seconds: 30 }]]);
  });

  it('gives time to a showing editor, then to the terminal, and splits days', async () => {
    const { value, sent, state } = host();
    const tracker = new ScreenTimeTracker(value);
    tracker.setFocus({ taskId: 't1', surface: 'TERMINAL' });
    tracker.tick();
    state.editor = 't2';
    tracker.tick();
    state.editor = null;
    state.now = new Date(2026, 11, 8, 0, 0, 5);
    tracker.tick();
    await tracker.flush();
    expect(sent[0]).toEqual([
      { taskId: 't1', day: '2026-12-07', surface: 'TERMINAL', seconds: 15 },
      { taskId: 't2', day: '2026-12-07', surface: 'EDITOR', seconds: 15 },
      { taskId: 't1', day: '2026-12-08', surface: 'TERMINAL', seconds: 15 },
    ]);
  });

  it('keeps the time when the backend is away and sends it later', async () => {
    const { value, sent, state } = host();
    const tracker = new ScreenTimeTracker(value);
    tracker.setFocus({ taskId: 't1', surface: 'PAGE' });
    tracker.tick();
    state.fail = true;
    await tracker.flush();
    tracker.tick();
    state.fail = false;
    await tracker.flush();
    await tracker.flush();
    expect(sent).toEqual([[{ taskId: 't1', day: '2026-12-07', surface: 'PAGE', seconds: 30 }]]);
  });

  it('names local days', () => {
    expect(localDay(new Date(2026, 0, 5, 1, 2))).toBe('2026-01-05');
  });
});
