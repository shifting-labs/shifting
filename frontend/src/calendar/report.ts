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

import type { ReportSpan, WeeklyReportDto, WeeklyReportMarkDto } from '../types';

/** What the report button says for a week: write one, the Assistant writing it, or the saved one. */
export type ReportButton = { label: string; icon: 'sparkles' | 'file-text' | null; busy: boolean; title: string };

export function reportButton(mark: WeeklyReportMarkDto | undefined): ReportButton {
  if (mark === undefined) return { label: 'Write report', icon: 'sparkles', busy: false, title: 'The Assistant drafts a status update for your team from this week' };
  if (mark.drafting) return { label: 'Writing…', icon: null, busy: true, title: 'The Assistant is writing this week’s report' };
  return { label: 'Report', icon: 'file-text', busy: false, title: 'This week’s report, saved' };
}

export type Segment = { kind: 'text' | 'muted' | 'link' | 'person'; text: string; href?: string };

export type Block =
  | { kind: 'h1'; text: string }
  | { kind: 'note'; text: string }
  | { kind: 'drafting' }
  | { kind: 'no-model' }
  | { kind: 'failed' }
  | { kind: 'summary'; lines: Segment[][]; bullets: boolean; drafted: boolean; changed: boolean }
  | { kind: 'p'; segments: Segment[] }
  | { kind: 'h2'; text: string; count: number }
  | { kind: 'li'; segments: Segment[] };

// The states a list line starts with, shown quieter than the work they name.
const LEADS = new Set(['Approved', 'Commented', 'Requested changes', 'Checks failing', 'Draft', 'Working on', 'In review', 'Changes requested']);

/** A line's links, people and leading state, in order. */
export function segments(line: string, people: readonly string[], item: boolean): Segment[] {
  const out: Segment[] = [];
  let text = line;
  const lead = item ? /^([A-Z][a-z]+(?: [a-z]+)?): /.exec(text) : null;
  if (lead !== null && LEADS.has(lead[1])) {
    out.push({ kind: 'muted', text: lead[0] });
    text = text.slice(lead[0].length);
  }
  // The longest login first, so one that begins another never takes its place.
  const names = [...people].sort((a, b) => b.length - a.length).map(name => name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  const pattern = new RegExp(`\\[([^\\]]+)\\]\\(([^)]+)\\)${names.length === 0 ? '' : `|(?<![\\w-])(${names.join('|')})(?![\\w-])`}`, 'g');
  let last = 0;
  for (let match = pattern.exec(text); match !== null; match = pattern.exec(text)) {
    if (match.index > last) out.push({ kind: 'text', text: text.slice(last, match.index) });
    out.push(match[1] !== undefined ? { kind: 'link', text: match[1], href: match[2] } : { kind: 'person', text: match[3] });
    last = pattern.lastIndex;
  }
  if (last < text.length) out.push({ kind: 'text', text: text.slice(last) });
  return out;
}

/** The lines between a report's title and its first list heading, without their bullet marks: the summary as it reads now. */
export function summaryLines(text: string): string[] {
  const lines = text.split('\n');
  const end = lines.findIndex(line => line.startsWith('## '));
  return lines.slice(1, end < 0 ? lines.length : end).map(line => line.replace(/^- /, '').trim()).filter(line => line !== '');
}

/** The report's Markdown as the preview draws it, with where the summary stands under its title. */
export function reportBlocks(report: WeeklyReportDto, text: string): Block[] {
  const blocks: Block[] = [];
  let section: { kind: 'h2'; text: string; count: number } | null = null;
  let summary: { kind: 'summary'; lines: Segment[][]; bullets: boolean; drafted: boolean; changed: boolean } | null = null;
  for (const line of text.split('\n')) {
    if (line.startsWith('# ')) {
      blocks.push({ kind: 'h1', text: line.slice(2) });
      if (report.past && report.span !== 'day') blocks.push({ kind: 'note', text: `Written ${writtenAt(report.draftedAt)}. In progress and Next are as they stood then.` });
      if (report.drafting) blocks.push({ kind: 'drafting' });
      if (report.issue === 'NO_MODEL') blocks.push({ kind: 'no-model' });
      if (report.issue === 'FAILED') blocks.push({ kind: 'failed' });
    }
    else if (line.startsWith('## ')) {
      section = { kind: 'h2', text: line.slice(3), count: 0 };
      blocks.push(section);
    }
    else if (line.trim() === '') continue;
    // Under the title and before the lists: the summary, as bullet points or, in a week's report from before, a paragraph.
    else if (section === null) {
      if (summary === null) {
        summary = { kind: 'summary', lines: [], bullets: line.startsWith('- '), drafted: report.summary !== null, changed: summaryChanged(report, text) === true };
        blocks.push(summary);
      }
      summary.lines.push(segments(line.replace(/^- /, ''), report.people, false));
    }
    else if (line.startsWith('- ')) {
      section.count++;
      blocks.push({ kind: 'li', segments: segments(line.slice(2), report.people, true) });
    }
    else blocks.push({ kind: 'p', segments: segments(line, report.people, false) });
  }
  return blocks;
}

/** Whether the summary under the title is still the Assistant's own sentences; null when it drafted none. */
export function summaryChanged(report: WeeklyReportDto, text: string): boolean | null {
  if (report.summary === null) return null;
  return summaryLines(text).join('\n') !== summaryLines(`#\n${report.summary}`).join('\n');
}

const WEEKDAY = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const MONTH = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const time = (date: Date): string => `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
const dayMonth = (date: Date): string => `${date.getDate()} ${MONTH[date.getMonth()]}`;

/** When a report was drafted, such as "Fri 16 Oct, 17:20". */
export function writtenAt(at: string): string {
  const date = new Date(at);
  return `${WEEKDAY[date.getDay()]} ${dayMonth(date)}, ${time(date)}`;
}

/** When the shown text was saved: a weekday and time within the week, then the day. */
export function savedAt(at: string, now: Date): string {
  const date = new Date(at);
  return now.getTime() - date.getTime() < 6 * 86_400_000 ? `${WEEKDAY[date.getDay()]} ${time(date)}` : dayMonth(date);
}

const OPEN_CALENDAR = 'shifting:open-calendar';
/** A span with its Summary, or a day, the Calendar is asked to open on. */
export type CalendarAsk = { day: string; report: boolean; span?: ReportSpan };
let asked: CalendarAsk | null = null;

function ask(value: CalendarAsk): void {
  asked = value;
  window.dispatchEvent(new Event(OPEN_CALENDAR));
  window.location.hash = '#/calendar';
}

/** Opens the Calendar at a week, with its Summary beside it. */
export function openWeekReport(week: string): void {
  openSummary('week', week);
}

/** Opens the Calendar on a day, a week or a month, with its Summary beside it, as the Assistant's summary receipt does. */
export function openSummary(span: ReportSpan, start: string): void {
  ask({ day: start, report: true, span });
}

/** Opens the Calendar on a day, as a reminder's alert does. */
export function openCalendarDay(day: string): void {
  ask({ day, report: false });
}

/** What the Calendar was opened for, until the page takes it with {@link takeCalendarAsk}. */
export const calendarAsk = (): CalendarAsk | null => asked;

export function takeCalendarAsk(): void {
  asked = null;
}

/** Runs {@code opened} when a week or a day is asked for while the Calendar is already open. */
export function onCalendarAsk(opened: () => void): () => void {
  window.addEventListener(OPEN_CALENDAR, opened);
  return () => window.removeEventListener(OPEN_CALENDAR, opened);
}
