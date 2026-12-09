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
import type { WeeklyReportDto } from '../types';
import { reportBlocks, reportButton, savedAt, segments, summaryChanged, summaryLines, writtenAt } from './report';

const SUMMARY = '- Shipped the storage layout.\n- Reviewed two changes for sam and riley.';
const DRAFTED = [
  '# Week of 16–20 Nov, so far',
  '',
  SUMMARY,
  '',
  '## Shipped',
  '- Move blob storage to a content-addressed layout ([owner/repo#2184](https://github.com/owner/repo/pull/2184))',
  '',
  '## Reviewed for others',
  '- Approved: Rename StorageBackend.put to write ([owner/repo#2190](https://github.com/owner/repo/pull/2190), sam)',
  '- Requested changes: Cache the dependency graph (owner/ci-workflows#77, riley)',
  '',
].join('\n');

const report = (extra: Partial<WeeklyReportDto> = {}): WeeklyReportDto => ({
  span: 'week', start: '2026-11-16', text: DRAFTED, drafted: DRAFTED, summary: SUMMARY, issue: null, drafting: false, people: ['sam', 'riley'],
  draftedAt: '2026-11-19T09:12:00', savedAt: '2026-11-19T09:12:00', past: false, ...extra,
});

describe('the weekly report', () => {
  it('says on its button whether the week has one, or the Assistant is writing it', () => {
    expect(reportButton(undefined).label).toBe('Write report');
    expect(reportButton({ week: '2026-11-16', drafting: true })).toMatchObject({ label: 'Writing…', busy: true });
    expect(reportButton({ week: '2026-11-16', drafting: false })).toMatchObject({ label: 'Report', icon: 'file-text' });
  });

  it('reads its Markdown as the preview draws it', () => {
    const blocks = reportBlocks(report(), DRAFTED);
    expect(blocks.map(block => block.kind)).toEqual(['h1', 'summary', 'h2', 'li', 'h2', 'li', 'li']);
    expect(blocks[1]).toMatchObject({ kind: 'summary', bullets: true, drafted: true, changed: false });
    expect(blocks[1].kind === 'summary' && blocks[1].lines.map(line => line.map(part => part.text).join(''))).toEqual(['Shipped the storage layout.',
      'Reviewed two changes for sam and riley.']);
    // A section counts its lines; one line shows no count.
    expect(blocks[2]).toMatchObject({ kind: 'h2', text: 'Shipped', count: 1 });
    expect(blocks[4]).toMatchObject({ kind: 'h2', text: 'Reviewed for others', count: 2 });
    expect(segments('Approved: Rename it ([owner/repo#2190](https://github.com/owner/repo/pull/2190), sam)', ['sam', 'riley'], true)).toEqual([
      { kind: 'muted', text: 'Approved: ' },
      { kind: 'text', text: 'Rename it (' },
      { kind: 'link', text: 'owner/repo#2190', href: 'https://github.com/owner/repo/pull/2190' },
      { kind: 'text', text: ', ' },
      { kind: 'person', text: 'sam' },
      { kind: 'text', text: ')' },
    ]);
    // A login inside another word, or a longer login that starts with it, is not that person.
    expect(segments('samples for sam-r', ['sam', 'sam-r'], false)).toEqual([{ kind: 'text', text: 'samples for ' }, { kind: 'person', text: 'sam-r' }]);
  });

  it('marks the summary the Assistant drafted, and when the user changed it', () => {
    const changed = DRAFTED.replace('riley.', 'riley.\n- Most of next week goes to the migration.');
    expect(summaryLines(DRAFTED)).toEqual(['Shipped the storage layout.', 'Reviewed two changes for sam and riley.']);
    expect(summaryChanged(report(), DRAFTED)).toBe(false);
    expect(summaryChanged(report(), changed)).toBe(true);
    expect(reportBlocks(report(), changed)[1]).toMatchObject({ kind: 'summary', drafted: true, changed: true });
    expect(summaryChanged(report({ summary: null }), DRAFTED)).toBeNull();
    expect(reportBlocks(report({ summary: null }), DRAFTED)[1]).toMatchObject({ kind: 'summary', drafted: false });
    // A week's report from before has a paragraph under its title, which still reads as its summary.
    const paragraph = DRAFTED.replace(`${SUMMARY}\n`, 'Shipped the storage layout.\n');
    expect(reportBlocks(report({ summary: 'Shipped the storage layout.' }), paragraph)[1]).toMatchObject({ kind: 'summary', bullets: false, changed: false });
  });

  it('shows under its title what the summary waits on, and when an older week was written', () => {
    const lists = DRAFTED.replace(`${SUMMARY}\n\n`, '');
    expect(reportBlocks(report({ text: lists, summary: null, drafting: true }), lists).map(block => block.kind).slice(0, 2)).toEqual(['h1', 'drafting']);
    expect(reportBlocks(report({ text: lists, summary: null, issue: 'NO_MODEL' }), lists)[1].kind).toBe('no-model');
    expect(reportBlocks(report({ text: lists, summary: null, issue: 'FAILED' }), lists)[1].kind).toBe('failed');
    expect(reportBlocks(report({ past: true, draftedAt: '2026-10-16T17:20:00' }), DRAFTED)[1])
      .toEqual({ kind: 'note', text: 'Written Fri 16 Oct, 17:20. In progress and Next are as they stood then.' });
    // A day's report lists neither, so it has nothing to say about them.
    expect(reportBlocks(report({ span: 'day', past: true }), DRAFTED)[1].kind).toBe('summary');
    expect(writtenAt('2026-10-16T17:20:00')).toBe('Fri 16 Oct, 17:20');
  });

  it('says when it was saved: a weekday and time within the week, then the day', () => {
    expect(savedAt('2026-11-19T10:12:00', new Date('2026-11-19T15:00:00'))).toBe('Thu 10:12');
    expect(savedAt('2026-10-16T17:20:00', new Date('2026-11-19T15:00:00'))).toBe('16 Oct');
  });
});
