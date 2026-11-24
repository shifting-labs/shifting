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
import { Check } from 'lucide-react';
import { describe, expect, it } from 'vitest';
import { Choices, HoldStatus } from '../assistant/Cards';
import type { WaitingCard } from '../assistant/model';
import type { AppNotice } from '../notices/contracts';
import { BACK_MS, HOLD_MS, LINGER_MS, holdState, shownHold, undoSeconds, type Held } from './hold';
import { INITIAL_WINDOW, decideGroup, decideQueue, nextWindow, shownTab, type WindowState } from './UpFront';

const notice = (id: string, fields: Partial<AppNotice> = {}): AppNotice => ({
  delivery: 'INTERRUPT', deliveryReason: 'Waits on you.', report: null, id, kind: 'QUESTION', taskId: `task-${id}`, workspaceId: 'ws', turnId: 'turn',
  reviewId: null, title: 'Cache table statistics', pullRequest: null, pullRequestTitle: null, changes: null, message: 'Which tables?', repository: 'owner/repo',
  laneId: 'claude', occurredAt: '2026-11-24T08:00:00Z', ...fields,
});

const decision = (id: string, at: number, fields: Partial<AppNotice> = {}): WaitingCard => ({ key: id, group: 'decision', at, notice: notice(id, fields) });
const result = (id: string, at: number, lane: 'decide' | 'next' | 'fyi' | 'done', fields: Partial<AppNotice> = {}): WaitingCard =>
  ({ key: id, group: 'finished', at, lane, notice: notice(id, { kind: 'TURN_FINISHED', ...fields }) });

describe('Decide queue', () => {
  it('asks questions first, the soonest deadline first, then results to decide, next steps and news', () => {
    const cards: WaitingCard[] = [
      result('fyi', 1, 'fyi'),
      result('merge', 2, 'next'),
      result('findings', 3, 'decide', { reviewId: 'r1' }),
      decision('later', 4, { expiresAt: '2026-11-24T09:30:00Z' }),
      decision('sooner', 5, { expiresAt: '2026-11-24T09:00:00Z' }),
      result('stale-review', 6, 'next', { reviewId: 'r2' }),
    ];
    expect(decideQueue(cards).map(card => card.key)).toEqual(['sooner', 'later', 'findings', 'stale-review', 'merge', 'fyi']);
  });

  it('leaves done work and running tasks out', () => {
    expect(decideGroup(result('merged', 1, 'done'))).toBeNull();
    expect(decideGroup({ key: 'running:t', group: 'running', at: 1, task: {} as never })).toBeNull();
    expect(decideQueue([result('merged', 1, 'done')])).toEqual([]);
  });
});

describe('A new decision while Today is open', () => {
  const onToday: WindowState = { ...INITIAL_WINDOW, tab: 'today' };

  it('waits ten seconds on Today instead of switching, then Decide shows', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    expect(counting.back).toEqual({ at: 1_000, paused: false });
    expect(shownTab(counting, 1)).toBe('today');
    expect(nextWindow(counting, 1, 1, false, 1_000 + BACK_MS - 1)).toBe(counting);
    const after = nextWindow(counting, 1, 1, false, 1_000 + BACK_MS);
    expect(after.back).toBeNull();
    expect(shownTab(after, 1)).toBe('decide');
  });

  it('pauses while the user asks about a pick and starts over once they leave it', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    const paused = nextWindow(counting, 1, 1, true, 5_000);
    expect(paused.back).toEqual({ at: 1_000, paused: true });
    // Asking keeps it paused well past the countdown.
    expect(nextWindow(paused, 1, 1, true, 60_000)).toBe(paused);
    const restarted = nextWindow(paused, 1, 1, false, 60_000);
    expect(restarted.back).toEqual({ at: 60_000, paused: false });
    expect(shownTab(restarted, 1)).toBe('today');
  });

  it('stops counting when the decision goes away, and does not start on Decide or with decisions already waiting', () => {
    const counting = nextWindow(onToday, 0, 1, false, 1_000);
    expect(nextWindow(counting, 1, 0, false, 2_000).back).toBeNull();
    expect(nextWindow({ ...INITIAL_WINDOW, tab: 'decide' }, 0, 1, false, 1_000).back).toBeNull();
    // Shown by default because one already waits: the next one simply joins Decide's queue.
    expect(nextWindow(INITIAL_WINDOW, 1, 2, false, 1_000).back).toBeNull();
  });

  it('marks Decide while new decisions arrive unseen on Today', () => {
    const seen = nextWindow(INITIAL_WINDOW, 2, 2, false, 1_000);
    expect(seen.seen).toBe(2);
    const today = nextWindow({ ...seen, tab: 'today' }, 2, 3, false, 2_000);
    expect(today.seen).toBe(2);
    expect(shownTab(today, 3)).toBe('today');
  });
});

const held = (fields: Partial<Held> = {}): Held => ({
  key: 'card', pending: 'Approving', done: 'Approved', icon: Check, verdict: 'Run the migration on staging?', itemKey: 'repo#12', by: 'Claude', at: 10_000,
  phase: 'held', doneAt: null, error: null, open: false, ...fields,
});

describe('Hold and linger', () => {
  it('counts Undo down from five seconds while held', () => {
    expect(undoSeconds(held(), 10_000)).toBe(5);
    expect(undoSeconds(held(), 10_000 + 4_100)).toBe(1);
    expect(undoSeconds(held(), 10_000 + HOLD_MS + 500)).toBe(1);
  });

  it('lingers in the past tense, then is gone; an open row stays until folded', () => {
    const ran = held({ phase: 'done', doneAt: 20_000 });
    expect(holdState(held(), 12_000)).toBe('held');
    expect(holdState(ran, 20_000 + LINGER_MS)).toBe('lingering');
    expect(holdState(ran, 20_000 + LINGER_MS + 1)).toBe('gone');
    expect(holdState({ ...ran, open: true }, 20_000 + 10 * LINGER_MS)).toBe('lingering');
  });

  it('rows only an action that ran, the newest first; a held one stays in its card', () => {
    const old = held({ key: 'old', at: 1_000, phase: 'done', doneAt: 6_000 });
    const fresh = held({ key: 'fresh', at: 8_000 });
    expect(shownHold([old, fresh], 9_000)?.key).toBe('old');
    expect(shownHold([old, held({ key: 'running', at: 2_000, phase: 'running' })], 9_000)?.key).toBe('old');
    expect(shownHold([old, held({ key: 'later', at: 3_000, phase: 'done', doneAt: 8_500 })], 9_000)?.key).toBe('later');
    expect(shownHold([old], 6_000 + LINGER_MS + 1)).toBeNull();
    expect(LINGER_MS).toBe(10_000);
  });

  it('says inside the card what it is about to do, the seconds left, and Undo, over a draining line', () => {
    const html = renderToStaticMarkup(<HoldStatus label="Sending: Only the recent tables" left={3} onUndo={() => {}} />);
    expect(html).toContain('role="status"');
    expect(html).toContain('title="Sending: Only the recent tables">Sending: Only the recent tables<');
    expect(html).toMatch(/ByteQuay acts in (<!-- -->)?3(<!-- -->)?s/);
    expect(html).toContain('title="Cancel it before ByteQuay acts"');
    expect(html).toMatch(/Undo (<!-- -->)?3(<!-- -->)?s/);
    expect(html).toContain('--left:60%');
  });
});

describe('A question’s options', () => {
  const options = [{ label: 'Only the recent tables' }, { label: 'All tables' }];

  it('fill the picked one, label the recommended one, and show ⌘↵ where a click sends', () => {
    const html = renderToStaticMarkup(<Choices options={options} label="Which tables?" value={0} recommended={0} disabled={false} onChange={() => {}} onSend={() => {}} />);
    expect(html).toContain('aria-checked="true"');
    expect(html.match(/Recommended/g)).toHaveLength(1);
    expect(html).toContain('<kbd>⌘</kbd><kbd>↵</kbd>');
  });

  it('show no keys where a click only picks', () => {
    const html = renderToStaticMarkup(<Choices options={options} label="Which tables?" value={1} recommended={0} disabled={false} onChange={() => {}} />);
    expect(html).not.toContain('<kbd>');
  });
});
