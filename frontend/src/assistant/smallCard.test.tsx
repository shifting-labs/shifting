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
import { holdOver, type Held } from '../home/hold';
import type { AppNotice } from '../notices/contracts';
import { NoticeCard } from './Cards';
import type { ResultDigest } from './results';
import { SmallCard, SmallCards } from './SmallCard';

const notice = (message: string, assessment: string | null = null): AppNotice => ({
  delivery: 'INTERRUPT', deliveryReason: '', id: 'question:turn-1', kind: 'QUESTION', taskId: 'task-1', workspaceId: 'ws1', turnId: 'turn-1', reviewId: null, title: 'Cap the retry delay',
  pullRequest: 'owner/repository#47', pullRequestTitle: null, changes: null, laneId: 'claude', occurredAt: '2026-12-18T18:38:00Z', repository: 'owner/repository', message, report: { assessment, options: [] },
} as unknown as AppNotice);

const card = (asks: AppNotice, options: string[], answer: string | null = null, place: 'panel' | 'corner' = 'panel') => {
  const digest: ResultDigest = { noticeId: asks.id, host: 'GitHub', pull: null, review: null, report: null, options, asked: null, answer };
  const html = renderToStaticMarkup(<SmallCards><SmallCard notice={asks} place={place}><NoticeCard notice={asks} digest={digest} onOpen={() => {}} onClear={() => {}} /></SmallCard></SmallCards>);
  return { html, words: [...html.matchAll(/<p(?: class="small-card__why")?>(.*?)<\/p>/g)].map(match => match[1]) };
};

describe('A small question card', () => {
  it('asks a report’s one next step, and keeps what the report said', () => {
    expect(card(notice('The wait stops at 30 seconds.'), ['Ask riley to review again.']).words).toEqual(['Ask riley to review again?', 'The wait stops at 30 seconds.']);
    const read = card(notice('The wait stops at 30 seconds.', 'Riley’s comment is fixed.'), ['Ask riley to review again.']);
    expect(read.words).toEqual(['Ask riley to review again?', 'Riley’s comment is fixed.']);
    // What the read took the place of is still one click away.
    expect(read.html).toContain('Its answer');
  });

  it('leads with the agent’s own question, and shows what Go ahead agrees to', () => {
    const { html, words } = card(notice('Keep the old name for one more release?'), ['Keep it']);
    expect(words[0]).toBe('Keep the old name for one more release?');
    expect(html).toMatch(/decision-proposal__words"><span>Keep it<\/span>/);
    expect(html).toContain('Go ahead');
  });

  it('opens the task from the details, and leaves that to the arrow in the corner', () => {
    expect(card(notice('Which key?'), ['One', 'Two']).html).toContain('Open task');
    expect(card(notice('Which key?'), ['One', 'Two'], null, 'corner').html).not.toContain('Open task');
  });
});

it('lets a done action stand for its work only until that work asks again', () => {
  const held = { phase: 'done', doneAt: Date.now() } as Held;
  expect(holdOver(held, new Date(Date.now() - 60_000).toISOString())).toBe(false);
  expect(holdOver(held, new Date(Date.now() + 1_000).toISOString())).toBe(true);
  expect(holdOver({ ...held, doneAt: Date.now() - 61_000 }, '2026-12-18T18:38:00Z')).toBe(true);
  expect(holdOver({ ...held, phase: 'failed' }, new Date(Date.now() + 1_000).toISOString())).toBe(false);
});
