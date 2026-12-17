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

import { Button } from '@shifting/ui/slate';
import { useId, useState, type CSSProperties, type ReactNode, type RefObject } from 'react';
import { BookOpen, ChevronLeft, ChevronRight, FileText, Sparkles } from 'lucide-react';
import { openTarget } from '../home/TodayList';
import { isoDay } from '../recent/model';
import { moveTab } from '../tabNavigation';
import type { CalendarDayDto, CalendarFinishedDto, CalendarMeetingDto, ReminderDto, ReportSpan, WeeklyReportDto } from '../types';
import { clock24, spanCounts } from './day';
import { finishedTarget } from './DayView';
import { duration, topAreas, weekdayDate } from './model';
import { summaryLines } from './report';
import { BlockView, ReportCopyButton } from './ReportSheet';
import '../css/calendar.css';

const SPANS: { span: ReportSpan; label: string }[] = [{ span: 'day', label: 'Day' }, { span: 'week', label: 'Week' }, { span: 'month', label: 'Month' }];
const REVIEWS = ['approved', 'changes', 'reviewed'];
const SHOWN = 3;

/** Under the day's column: asks the Assistant to summarize today, this week or this month. */
export function SummarizeChips({ onSummarize }: { onSummarize: (span: ReportSpan) => void }) {
  return (
    <div className="cal-summarize">
      <span className="cal-muted cal-small">Summarize</span>
      <button type="button" className="cal-chip" onClick={() => onSummarize('day')}><Sparkles size={12} className="cal-ai" aria-hidden="true" />Today</button>
      <button type="button" className="cal-chip" onClick={() => onSummarize('week')}>This week</button>
      <button type="button" className="cal-chip" onClick={() => onSummarize('month')}>This month</button>
    </div>
  );
}

export type SummaryProps = {
  span: ReportSpan;
  /** The span's first and last days. */
  from: string;
  to: string;
  /** What the card names the span by, such as "Nov 16 – 22". */
  label: string;
  today: string;
  now: Date;
  /** The span's report: null when it has none, undefined while it is read. */
  report: WeeklyReportDto | null | undefined;
  days: CalendarDayDto[];
  meetings: CalendarMeetingDto[];
  reminders: ReminderDto[];
  /** What a story of the span is told from; none leaves Make a story off. */
  subjects: string[];
  making: boolean;
  onBack: () => void;
  spanTab: RefObject<HTMLButtonElement | null>;
  onSpan: (span: ReportSpan) => void;
  /** Drafts the span's report on the user's click. */
  onWrite: () => void;
  onOpenReport: () => void;
  onMakeStory: () => void;
};

/** The Calendar's right column for a day, a week or a month: the Assistant's bullet points over the span's counts, areas and lists. */
export function SummaryPanel(props: SummaryProps) {
  const panelId = useId();
  const { span, from, to, label, today, now, report, days, meetings, reminders, subjects, making } = props;
  const inSpan = (day: string) => day >= from && day <= to;
  const done = days.filter(day => inSpan(day.day) && day.day <= today);
  const mine = meetings.filter(meeting => !meeting.allDay && inSpan(isoDay(new Date(meeting.start))));
  const held = mine.filter(meeting => !meeting.declined && new Date(meeting.start) <= now);
  const hours = held.reduce((sum, meeting) => sum + (Date.parse(meeting.end) - Date.parse(meeting.start)) / 3_600_000, 0);
  const rows = done.flatMap(day => day.finished);
  const merged = once(rows.filter(row => row.kind === 'merged'));
  const reviewed = once(rows.filter(row => REVIEWS.includes(row.kind)));
  const open = reminders.filter(reminder => reminder.doneAt === null && inSpan(isoDay(new Date(reminder.at))));
  const counts = spanCounts(done, mine, now);
  const areas = topAreas(done, today);
  const when = (at: string) => span === 'day' ? clock24(at) : `${weekdayDate(isoDay(new Date(at)))} · ${clock24(at)}`;
  return (
    <section className="cal-sum" aria-label="Summary">
      <div className="cal-sum__head">
        <button type="button" className="cal-step" title="Back" aria-label="Back" onClick={props.onBack}><ChevronLeft size={16} aria-hidden="true" /></button>
        <h2>Summary</h2>
        <div className="cal-seg" role="tablist" aria-label="Summary span" onKeyDown={moveTab}>
          {SPANS.map(each => (
            <button key={each.span} type="button" role="tab" id={`${panelId}-${each.span}`} aria-controls={panelId} aria-selected={span === each.span}
              ref={span === each.span ? props.spanTab : undefined} tabIndex={span === each.span ? 0 : -1} className="cal-seg__item" onClick={() => props.onSpan(each.span)}>
              {each.label}
            </button>
          ))}
        </div>
      </div>
      <div className="cal-sum__body" id={panelId} role="tabpanel" aria-labelledby={`${panelId}-${span}`}>
        <div className="cal-sum__card" key={`${span}:${from}`}>
          <div className="cal-sum__top">
            <Sparkles size={14} className="cal-ai" aria-hidden="true" /><span className="cal-small cal-ai">AI summary</span>
            <span className="cal-sum__grow" /><span className="cal-small cal-muted">{label}</span>
          </div>
          <Bullets span={span} started={from <= today} report={report} onWrite={props.onWrite} />
          {counts.length > 0 && (
            <div className="cal-sum__counts" style={{ '--n': counts.length } as CSSProperties}>
              {counts.map(count => {
                const Icon = count.icon;
                return <div key={count.key} title={count.tip}><Icon size={14} className={`cal-ink is-${count.tone}`} aria-hidden="true" /><span>{count.n}</span></div>;
              })}
            </div>
          )}
          {areas.length > 0 && (
            <div className="cal-sum__areas">
              <span className="cal-small cal-muted">Most work in</span>
              {areas.map(area => <span key={area.area} className="cal-area-chip" title={`+${area.added.toLocaleString('en-US')} effort`}>{area.name}</span>)}
            </div>
          )}
          <div>
            {merged.length > 0 && <Fold title="Merged" note={String(merged.length)} open><Finished rows={merged} /></Fold>}
            {reviewed.length > 0 && <Fold title="Reviewed" note={String(reviewed.length)}><Finished rows={reviewed} /></Fold>}
            {held.length > 0 && (
              <Fold title="Meetings" note={`${held.length} · ${duration(hours)}`}>
                {held.map(meeting => <Item key={`${meeting.calendarKey}|${meeting.id}|${meeting.start}`} title={meeting.title || '(no title)'} sub={when(meeting.start)} />)}
              </Fold>
            )}
            {open.length > 0 && (
              <Fold title="Open reminders" note={String(open.length)}>
                {open.map(reminder => <Item key={`${reminder.id}|${reminder.at}`} title={reminder.title} sub={when(reminder.at)} />)}
              </Fold>
            )}
          </div>
          <Actions report={report} subjects={subjects} making={making} onOpenReport={props.onOpenReport} onMakeStory={props.onMakeStory} />
        </div>
      </div>
    </section>
  );
}

/** Each pull request once, at its last row. */
const once = (rows: CalendarFinishedDto[]): CalendarFinishedDto[] => [...new Map(rows.map(row => [row.subject ?? row.title, row])).values()];

/** The summary as it reads in the report now, or where it stands while there is none to read. */
function Bullets({ span, started, report, onWrite }: { span: ReportSpan; started: boolean; report: WeeklyReportDto | null | undefined; onWrite: () => void }) {
  if (report === undefined) return <div className="cal-report__skel"><span style={{ width: '92%' }} /><span style={{ width: '70%' }} /></div>;
  if (report === null) {
    return started ? (
      <div className="cal-sum__none">
        <span className="cal-small cal-muted">No summary of this {span} yet.</span>
        <Button size="sm" variant="outline" type="button" onClick={onWrite}><Sparkles aria-hidden="true" />Summarize</Button>
      </div>
    ) : <span className="cal-small cal-muted">This {span} hasn’t started yet.</span>;
  }
  if (report.drafting) return <BlockView block={{ kind: 'drafting' }} onTryAgain={onWrite} />;
  if (report.issue === 'NO_MODEL') return <BlockView block={{ kind: 'no-model' }} onTryAgain={onWrite} />;
  if (report.issue === 'FAILED') return <BlockView block={{ kind: 'failed' }} onTryAgain={onWrite} />;
  return <ul className="cal-sum__bullets">{summaryLines(report.text).map((line, index) => <li key={index}>{line}</li>)}</ul>;
}

function Actions({ report, subjects, making, onOpenReport, onMakeStory }: Pick<SummaryProps, 'report' | 'subjects' | 'making' | 'onOpenReport' | 'onMakeStory'>) {
  const ready = report !== null && report !== undefined && !report.drafting;
  return (
    <div className="cal-sum__actions">
      {ready && <Button size="sm" type="button" title="Read the report, change it, or write it again" onClick={onOpenReport}><FileText aria-hidden="true" />Open report</Button>}
      {ready && <ReportCopyButton text={report.text} quiet />}
      <Button size="sm" variant="ghost" type="button" className="cal-quiet" disabled={making || subjects.length === 0}
        title={subjects.length === 0 ? 'Nothing finished here to tell yet'
          : 'Draft a story page in Artifacts from this work: its timeline, what you asked and decided, and what you learned'} onClick={onMakeStory}>
        <BookOpen aria-hidden="true" />{making ? 'Writing the story…' : 'Make a story'}
      </Button>
    </div>
  );
}

function Fold({ title, note, open: initially = false, children }: { title: string; note: string; open?: boolean; children: ReactNode }) {
  const [open, setOpen] = useState(initially);
  return (
    <section>
      <button type="button" className="cal-fold__head" aria-expanded={open} onClick={() => setOpen(value => !value)}>
        <ChevronRight size={14} className="cal-fold__chev" aria-hidden="true" />
        <span className="cal-fold__title">{title}</span>
        <span className="cal-small cal-muted">{note}</span>
      </button>
      {open && <ul className="cal-sum__list">{children}</ul>}
    </section>
  );
}

function Finished({ rows }: { rows: CalendarFinishedDto[] }) {
  const [all, setAll] = useState(false);
  return <>
    {(all ? rows : rows.slice(0, SHOWN)).map(row => {
      const target = finishedTarget(row);
      return <Item key={row.subject ?? row.title} title={row.title} sub={row.subject ?? ''} onOpen={target === null ? undefined : () => openTarget(target)} />;
    })}
    {!all && rows.length > SHOWN && <li><button type="button" className="cal-side__more cal-sum__more" onClick={() => setAll(true)}>{rows.length - SHOWN} more</button></li>}
  </>;
}

function Item({ title, sub, onOpen }: { title: string; sub: string; onOpen?: () => void }) {
  const body = <><span className="cal-cut">{title}</span>{sub !== '' && <span className="cal-row__where">{sub}</span>}</>;
  return <li>{onOpen === undefined ? <div className="cal-sum__item">{body}</div> : <button type="button" className="cal-sum__item is-link" onClick={onOpen}>{body}</button>}</li>;
}
