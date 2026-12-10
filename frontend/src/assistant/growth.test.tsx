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
import type { GrowthDto } from '../types';
import { GrowthBlock, HomeGrowth } from './Growth';
import { Medal } from './Medal';
import { newMedals } from './useGrowth';

const growth: GrowthDto = {
  weeks: ['2026-10-26', '2026-11-02', '2026-11-09', '2026-11-16'],
  areas: [
    { key: 'owner/repo:plugin/storage', level: 'regular', mastery: 48, trend: 'rising', effort: [0, 10, 39, 48],
      milestones: [{ kind: 'first-merge', at: '2026-11-03T10:00:00Z', subject: 'owner/repo#5' }, { kind: 'regular', at: '2026-11-17T10:00:00Z', subject: 'owner/repo#12' }] },
    { key: 'owner/repo:plugin/catalog', level: 'new', mastery: 4, trend: null, effort: [0, 0, 4, 4], milestones: [] },
  ],
  medals: [
    { kind: 'regular', earned: [{ area: 'owner/repo:plugin/storage', at: '2026-11-17T10:00:00Z', subject: 'owner/repo#12', title: null, target: null }] },
    { kind: 'first', earned: [{ area: 'owner/repo:plugin/storage', at: '2026-11-03T10:00:00Z', subject: 'owner/repo#5', title: 'Evict stale snapshots',
      target: { kind: 'PULL', workspaceId: 'ws1', repo: 'owner/repo', number: 5, id: '5', connectionId: null, cloudId: null } },
    { area: 'owner/repo:plugin/catalog', at: '2026-11-10T10:00:00Z', subject: 'owner/repo#34', title: null, target: null }] },
  ],
  seen: '2026-11-16T00:00:00Z',
  stories: { 'owner/repo#34': { workspaceId: 'ws1', artifactId: 'a1' } },
};

describe('Growth', () => {
  it('draws each area as weekly columns colored by the level it had, with a diamond on milestone weeks', () => {
    const html = renderToStaticMarkup(<GrowthBlock back="Back to Week" growth={growth} opened={null} onOpenMedal={() => {}} onBack={() => {}} next={null} />);
    expect(html).toContain('since Oct · weekly');
    // 48 is the top, 34 px in a 44 px row; 39 is still Contributor, 48 Regular.
    expect(html).toContain('class="growth-bar is-regular" style="height:34px"');
    expect(html).toContain('class="growth-bar is-contributor" style="height:28px"');
    expect(html.match(/growth-diamond/g)).toHaveLength(2);
    expect(html).toContain('Regular · effort 48 · Regular');
    expect(html).toContain('3 earned');
    expect(html).toContain('<span class="medal-card__new">New</span>');
    expect(html.match(/medal-card__new/g)).toHaveLength(1);
    expect(html).not.toContain('<b>');
  });

  it('colors a week Go-to only once people asked, as the area\'s level and its Go-to milestone record', () => {
    const weeks = ['2026-11-09', '2026-11-16'];
    const area = { key: 'owner/repo:plugin/storage', level: 'regular' as const, mastery: 130, trend: null, effort: [120, 130], milestones: [] };
    const html = renderToStaticMarkup(<GrowthBlock back="Back to Week" growth={{ ...growth, weeks, areas: [area] }} opened={null} onOpenMedal={() => {}} onBack={() => {}} next={null} />);
    expect(html).not.toContain('is-go_to');
    expect(html).toContain('effort 130 · Regular');
    const asked = { ...area, level: 'go_to' as const, milestones: [{ kind: 'go-to', at: '2026-11-17T10:00:00Z', subject: 'owner/repo#12' }] };
    const reached = renderToStaticMarkup(<GrowthBlock back="Back to Week" growth={{ ...growth, weeks, areas: [asked] }} opened={null} onOpenMedal={() => {}} onBack={() => {}} next={null} />);
    expect(reached.match(/growth-bar is-go_to/g)).toHaveLength(1);
  });

  it('lists a cold start\'s milestones, the newest first, in the medals\' place and with no Grow next', () => {
    const html = renderToStaticMarkup(<GrowthBlock back="Back to Week" growth={growth} since="2026-11-03T09:00:00Z" opened={null} onOpenMedal={() => {}} onBack={() => {}}
      next={<span className="grow-next" />} />);
    expect(html).toContain('<span class="today-head__date">since 3 Nov</span>');
    expect(html).toContain('<span class="today-head__title">Milestones</span>');
    expect(html).not.toContain('medal-card');
    expect(html).not.toContain('grow-next');
    expect(html.indexOf('<span class="recap-milestone__name">Regular</span>')).toBeLessThan(html.indexOf('<span class="recap-milestone__name">First merge</span>'));
  });

  it('opens a medal on where and when it was earned, the newest first', () => {
    const html = renderToStaticMarkup(<GrowthBlock back="Back to Week" growth={growth} opened="first" onOpenMedal={() => {}} onBack={() => {}} next={null} />);
    expect(html).toContain('Your first finished work in an area.');
    expect(html.indexOf('plugin/catalog</span><span class="medal-open__key">#34')).toBeLessThan(
      html.indexOf('plugin/storage</span><span class="medal-open__title">Evict stale snapshots</span><span class="medal-open__key">#5'));
    // A row whose item opens in the app is a button that says what it opens; one that does not stays a plain row.
    expect(html).toContain('class="medal-open__row is-link" title="Open #5 Evict stale snapshots"');
    expect(html.match(/medal-open__row is-link/g)).toHaveLength(1);
    // A row whose item has a story gets the story's own button beside it.
    expect(html.match(/class="medal-open__line"/g)).toHaveLength(1);
    expect(html).toMatch(/class="medal-open__line"><div class="medal-open__row" title="[^"]*#34[^"]*">.*?<\/div><button type="button" class="assistant-text-button story-button"/);
  });

  it('puts each medal on Home in a slot it can fly to, hiding one still in flight', () => {
    const html = renderToStaticMarkup(<HomeGrowth growth={growth} next={undefined} pending={['regular']} popped={[]} onOpen={() => {}} />);
    expect(html).toContain('data-medal-slot="regular"');
    expect(html).toContain('class="home-growth__slot is-pending"');
    expect(html).toContain('×2</span>');
    // A medal in flight shows no New dot until it lands.
    expect(html).not.toContain('home-growth__new');
  });

  it('counts only medals earned after the last acknowledgment as new', () => {
    expect(newMedals(growth).map(medal => medal.kind)).toEqual(['regular']);
    expect(newMedals({ ...growth, seen: '2026-11-18T00:00:00Z' })).toEqual([]);
    expect(newMedals(null)).toEqual([]);
  });

  it('draws each kind in its own shape', () => {
    expect(renderToStaticMarkup(<Medal kind="first" />)).toContain('medal is-coin');
    expect(renderToStaticMarkup(<Medal kind="regular" />).match(/medal__ring/g)).toHaveLength(2);
    expect(renderToStaticMarkup(<Medal kind="story" size={40} />)).toContain('medal is-shield');
  });
});
