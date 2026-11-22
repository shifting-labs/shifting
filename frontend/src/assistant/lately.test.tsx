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
import type { AgendaDto, AgendaItemDto, LatelyAreaDto, LatelyDto, RecapLineDto, RecapWeekDto } from '../types';
import AssistantDoors, { reviewsWaiting, shareStrip } from '../home/AssistantDoors';
import { LatelyBlock, type Thread } from './Lately';

const area = (key: string, share: number, extra: Partial<LatelyAreaDto> = {}): LatelyAreaDto => ({
  key, folder: key.slice(key.indexOf(':') + 1), name: null, share, trend: 'steady', opened: 0, reviewed: 0, merged: 0, level: 'new', before: 0, added: 0, next: 10,
  ...extra,
});

const pick = (ref: string, status: AgendaItemDto['status'], action: AgendaItemDto['action']): AgendaItemDto => ({
  ref, reason: 'asked', action, title: ref, why: '', at: null, workspaceId: null, where: null, area: null, size: null, upNextOf: null, explore: null, status, byYou: false,
  doneText: null, doneAt: null, finish: null, target: { kind: 'PULL', workspaceId: null, repo: 'owner/repo', number: 1, id: null, connectionId: null, cloudId: null },
});

const agenda = (items: AgendaItemDto[]): AgendaDto => ({ day: '2026-11-13', generatedAt: '2026-11-13T09:00:00Z', items, calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {} });

describe('the doors on Home', () => {
  it('draws the three largest areas in shades of blue and the rest grey', () => {
    expect(shareStrip({ summary: null, cold: false, since: null, areas: [area('a:x', 42), area('a:y', 21), area('a:z', 12), area('a:w', 5)] }).map(segment => segment.flex)).toEqual([42, 21, 12, 25]);
    expect(shareStrip({ summary: null, cold: false, since: null, areas: [area('a:x', 60), area('a:y', 40)] })).toHaveLength(2);
    expect(shareStrip(null)).toEqual([{ flex: 100, color: 'var(--assistant-line)' }]);
  });

  it('counts only the open reviews among today\'s picks', () => {
    expect(reviewsWaiting(agenda([pick('a', 'open', 'review'), pick('b', 'open', 're_review'), pick('c', 'done', 'review'), pick('d', 'open', 'reply')]))).toBe(2);
    expect(reviewsWaiting(null)).toBe(0);
  });

  it('shows today as squares with closed over all, set aside included, and All caught up when nothing was picked', () => {
    const html = renderToStaticMarkup(<AssistantDoors lately={null} agenda={agenda([pick('a', 'done', 'merge'), pick('b', 'open', 'review'), pick('c', 'tomorrow', 'review')])} work={[]}
      recap={null} />);
    expect(html).toContain('<span class="is-done"></span><span class="is-open"></span><span class="is-tomorrow"></span>');
    expect(html).toContain('Today<span class="assistant-door__count">2/3</span>');
    expect(html).not.toContain('My work');
    expect(renderToStaticMarkup(<AssistantDoors lately={null} agenda={agenda([])} work={[]} recap={null} />)).toContain('All caught up');
  });

  it('opens the week from a door of bars, one per finished item and taller with effort: last week on its first look, else this week', () => {
    const line = (effort: number): RecapLineDto => ({ kind: 'shipped', title: 'Title', subject: 'owner/repo#1', effort, facts: null });
    const week: RecapWeekDto = { from: '2026-11-16', to: '2026-11-20', shipped: 3, unblocked: 0, closed: 0, milestones: [], lesson: null,
      areas: [{ area: 'owner/repo:plugin/storage', level: 'regular', finished: [line(2), line(12)] }, { area: 'owner/repo:plugin/catalog', level: 'new', finished: [line(5)] }] };
    const doors = (recap: Parameters<typeof AssistantDoors>[0]['recap']) => renderToStaticMarkup(<AssistantDoors lately={null} agenda={null} work={[]} recap={recap} />);
    const html = doors({ day: null, week: null, thisWeek: week, stories: {} });
    expect(html).toContain('<span class="assistant-door__bars" aria-hidden="true"><span style="height:12px"></span><span style="height:9px"></span><span style="height:6px"></span></span>This week');
    expect(doors({ day: null, week, thisWeek: week, stories: {} })).toContain('Last week');
    expect(doors({ day: null, week: null, thisWeek: null, stories: {} })).not.toContain('assistant-door__bars');
  });
});

describe('Lately', () => {
  const lately: LatelyDto = { summary: 'Reviewing storage plugins.', cold: false, since: null, areas: [
    area('owner/repo:plugin/storage', 42, { trend: 'rising', opened: 3, reviewed: 6, merged: 2, level: 'regular', before: 48, added: 12, next: 120 }),
    area('owner/gateway', 12, { trend: 'fading' }),
  ] };
  const threads: Thread[] = [{ kind: 'reviews', count: 2, onOpen: () => {} }, { kind: 'running', count: 0, onOpen: () => {} }, { kind: 'questions', count: 1, onOpen: () => {} }];

  it('draws each area with its level rings, counts, trend and what 14 days grew', () => {
    const html = renderToStaticMarkup(<LatelyBlock lately={lately} threads={threads} />);
    expect(html).toContain('Reviewing storage plugins.');
    expect(html.match(/level-rings__ring/g)).toHaveLength(2);
    expect(html).toContain('title="Opened 3 in 14 days"');
    // Where the area stood 14 days ago, then what they added, on a track that ends at the next level; the share moves to the hover.
    expect(html).toContain('<span class="lately-area__before" style="width:40%"></span><span class="lately-area__added" style="width:10%"></span>');
    expect(html).toContain('<span class="lately-area__pct is-grown">+12</span>');
    expect(html).toContain('+12 effort in 14 days, 60 more to Go-to · 42% of your recent work');
    expect(html).toContain('nothing finished here in 14 days, 10 more to Contributor · 12% of your recent work');
    expect(html).not.toContain('42%</span>');
    expect(html).toContain('class="lately-area is-fading"');
    // A count of zero is left out, as is a thread with nothing waiting.
    expect(html.match(/title="(Opened|Reviewed|Merged) \d/g)).toHaveLength(3);
    expect(html).toContain('2</span><span class="lately-thread__label">reviews');
    expect(html).not.toContain('is-running');
    expect(html).not.toContain('<b>');
  });

  it('says nothing waits, and what comes before any finished work', () => {
    const quiet = renderToStaticMarkup(<LatelyBlock lately={lately} threads={[]} />);
    expect(quiet).toContain('Nothing needs you right now.');
    const empty = renderToStaticMarkup(<LatelyBlock lately={{ summary: null, areas: [], cold: true, since: null }} threads={[]} />);
    expect(empty).toContain('Nothing finished yet.');
    expect(empty).toContain('<span class="today-head__date">nothing yet</span>');
    // A cold start dates Lately from its first action.
    expect(renderToStaticMarkup(<LatelyBlock lately={{ ...lately, cold: true, since: '2026-11-10T09:00:00Z' }} threads={[]} />))
      .toContain('<span class="today-head__date">since 10 Nov</span>');
    expect(quiet).toContain('<span class="today-head__date">14 days</span>');
  });
});
