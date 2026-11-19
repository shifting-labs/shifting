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
import type { DoneItemDto } from '../types';
import { DoneBar, DoneList, doneSubject, spanDays, type Done } from './DoneView';

const item = (kind: DoneItemDto['kind'], title: string, number: number, at: string, author: string | null = null): DoneItemDto =>
  ({ kind, title, repo: 'owner/repo', number, workspaceId: null, id: null, author, at });

function done(items: DoneItemDto[], copied = false, picked: string[] = []): Done {
  return {
    span: 'week', items, summary: 'This week:\nMerged:\n\n* Expose snapshot id [repo#12](https://github.com/owner/repo/pull/12)', today: '2026-11-18',
    copied, loading: false, error: null, complete: true, setSpan: () => {}, copy: () => {}, closeCopied: () => {},
    picked: new Set(picked), making: false, storyError: null, pick: () => {}, makeStory: () => {},
  };
}

describe('Done in Recent', () => {
  it('spans today, yesterday, or this week from its Monday', () => {
    expect(spanDays('today', '2026-11-18')).toEqual({ from: '2026-11-18', to: '2026-11-18' });
    expect(spanDays('yesterday', '2026-11-18')).toEqual({ from: '2026-11-17', to: '2026-11-17' });
    expect(spanDays('week', '2026-11-18')).toEqual({ from: '2026-11-16', to: '2026-11-18' });
    expect(spanDays('week', '2026-11-16')).toEqual({ from: '2026-11-16', to: '2026-11-16' });
  });

  it('counts each kind it holds and leaves out the rest', () => {
    const bar = renderToStaticMarkup(<DoneBar done={done([
      item('MERGED', 'Expose snapshot id', 12, '2026-11-18T09:15:00'),
      item('APPROVED', 'Evict stale snapshot entries', 34, '2026-11-18T10:42:00', 'riley'),
      item('CHANGES_REQUESTED', 'Cache tag lookups', 618, '2026-11-17T16:20:00', 'sam'),
    ])} />);
    expect(bar).toContain('title="1 pull request merged"');
    expect(bar).toContain('title="2 pull requests reviewed"');
    expect(bar).not.toContain('closed');
    expect(bar).toContain('Copy summary');
    expect(renderToStaticMarkup(<DoneBar done={done([])} />)).toMatch(/<button[^>]*class="rc-primary" disabled=""/);
    expect(bar).not.toContain('Make a story');
  });

  it('offers a story for the rows picked, each row keeping its own box', () => {
    const items = [item('MERGED', 'Expose snapshot id', 12, '2026-11-18T09:15:00'), item('APPROVED', 'Evict stale snapshot entries', 34, '2026-11-18T10:42:00', 'riley')];
    expect(doneSubject(items[0])).toBe('owner/repo#12');
    expect(doneSubject({ ...items[0], kind: 'TASK_DONE', repo: null, number: null, id: 't1' })).toBe('task:t1');
    expect(renderToStaticMarkup(<DoneBar done={done(items, false, ['owner/repo#12', 'owner/repo#34'])} />)).toContain('Make a story (2)');
    const list = renderToStaticMarkup(<DoneList done={done(items, false, ['owner/repo#12'])} />);
    expect(list.match(/type="checkbox"/g)).toHaveLength(2);
    expect(list.match(/checked=""/g)).toHaveLength(1);
  });

  it('lists each day newest first, each row led by what you did, and shows what was copied', () => {
    const list = renderToStaticMarkup(<DoneList done={done([
      item('APPROVED', 'Evict stale snapshot entries', 34, '2026-11-18T10:42:00', 'riley'),
      item('MERGED', 'Expose snapshot id', 12, '2026-11-18T09:15:00'),
      item('CHANGES_REQUESTED', 'Cache tag lookups', 618, '2026-11-17T16:20:00', 'sam'),
    ], true)} />);
    expect(list.indexOf('aria-label="Today"')).toBeLessThan(list.indexOf('aria-label="Yesterday"'));
    expect(list).toContain('<span class="rc-row__verb">Approved</span><span class="rc-row__text">Evict stale snapshot entries</span><span class="rc-row__key">repo#34</span>');
    expect(list).toContain('<span class="rc-row__who">riley</span>');
    // A pull request you merged yourself needs no verb and names nobody.
    expect(list).toMatch(/<span class="rc-row__title"><span class="rc-row__text">Expose snapshot id<\/span>/);
    expect(list).toContain('<span class="rc-row__verb">Requested changes on</span>');
    expect(list).toContain('aria-label="Copied summary"');
    expect(list).toContain('[repo#12](https://github.com/owner/repo/pull/12)');
    expect(renderToStaticMarkup(<DoneList done={done([])} />)).toContain('Nothing finished in this span.');
  });
});
