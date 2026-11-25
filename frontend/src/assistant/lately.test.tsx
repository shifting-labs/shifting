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
import type { AgendaDto, AgendaItemDto, LatelyAreaDto, LatelyDto } from '../types';
import { PanelTabRow, reviewsWaiting, shareStrip } from '../home/AssistantDoors';
import type { WorkItem } from '../home/work';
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

  const row = (props: Partial<Parameters<typeof PanelTabRow>[0]> = {}) => renderToStaticMarkup(
    <PanelTabRow shown="mywork" pinned={false} running={0} lately={null} agenda={null} work={[]} onPick={() => {}} onPin={() => {}} {...props} />);
  const item = (lane: WorkItem['lane']) => ({ lane }) as WorkItem;

  it('leads with My work, with no Today (it stays in Up front): a dot for each lane that holds work and the count, or an inbox', () => {
    const html = row({ work: [item('needs'), item('needs'), item('review')], agenda: agenda([pick('a', 'open', 'review')]) });
    expect(html).not.toContain('data-door="today"');
    expect(html).toContain('<span class="mw-dot is-review"></span><span class="mw-dot is-needs"></span></span>My work<span class="assistant-door__count">3</span>');
    expect(html).toContain('title="My work: In review · Needs you. The panel’s default view."');
    expect(row()).toContain('title="My work: nothing open"');
    expect(row()).toContain('lucide-inbox');
  });

  it('shows Running only while tasks run, with how many, then Lately with the reviews waiting, then Growth', () => {
    expect(row()).not.toContain('data-door="running"');
    const html = row({ running: 2, agenda: agenda([pick('a', 'open', 'review')]) });
    expect(html.indexOf('data-door="mywork"')).toBeLessThan(html.indexOf('data-door="running"'));
    expect(html).toContain('Running<span class="assistant-door__count">2</span>');
    expect(html).toContain('title="This week, then your areas over 14 days; 1 review waits on you"');
    expect(html).toContain('Growth</button>');
    expect(html).toContain('role="tablist" aria-label="Assistant panel views"');
  });

  it('marks the tab the panel shows, and says when the pin fixes it there', () => {
    const html = row({ shown: 'lately', pinned: true });
    expect(html).toMatch(/aria-selected="true" class="assistant-door is-on" data-door="lately" title="[^"]* · fixed"/);
    expect(html.match(/aria-selected="true"/g)).toHaveLength(1);
    expect(html).toContain('aria-pressed="true" aria-label="Unfix the panel tab"');
    expect(row()).toContain('aria-pressed="false" aria-label="Fix the panel tab"');
  });

  it('ends with the fold button after the pin, only while the panel can show', () => {
    expect(row()).not.toContain('assistant-doors__panel');
    const open = row({ panelOpen: true, onTogglePanel: () => {} });
    expect(open.indexOf('assistant-doors__pin')).toBeLessThan(open.indexOf('assistant-doors__panel'));
    expect(open).toContain('aria-expanded="true" aria-label="Fold the panel"');
    expect(open).toContain('lucide-panel-right-close');
    const folded = row({ onTogglePanel: () => {} });
    expect(folded).toContain('aria-expanded="false" aria-label="Unfold the panel"');
    expect(folded).toContain('lucide-panel-right-open');
  });
});

describe('Lately', () => {
  const lately: LatelyDto = { summary: 'Reviewing storage plugins.', cold: false, since: null, areas: [
    area('owner/repo:plugin/storage', 42, { trend: 'rising', opened: 3, reviewed: 6, merged: 2, level: 'regular', before: 48, added: 12, next: 120 }),
    area('owner/gateway', 12, { trend: 'fading' }),
  ] };
  const threads: Thread[] = [{ kind: 'reviews', count: 2, onOpen: () => {} }, { kind: 'running', count: 0, onOpen: () => {} }, { kind: 'decisions', count: 1, onOpen: () => {} }];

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
