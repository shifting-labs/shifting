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

import { AlarmClock, ArrowRight, CalendarClock, Check, ChevronRight, GitMerge, RotateCcw } from 'lucide-react';
import { useState, type CSSProperties, type MouseEvent, type ReactNode, type RefObject } from 'react';
import { openTarget } from '../home/TodayList';
import { shiftDay } from '../recent/model';
import type { AgendaTargetDto, CalendarFinishedDto, CalendarMeetingDto, ReminderDto } from '../types';
import { clock24, coversDay, meetingOnDay, monthItems, spanCounts, type MonthItem } from './day';
import { Problems, tint, type DayViewProps } from './DayView';
import { reminderKey, remindersOn } from './Reminders';
import { KINDS, WEEKDAY_SHORT, daysAfter, sameMonth, shade, shortDate, viewSpan, viewTitle, weekday, weekdayDate, type CalendarData, type Dated } from './model';

export type MonthViewProps = DayViewProps & {
  onSelect: (day: string) => void;
  onOpenDay: (day: string) => void;
};

const SHOWN_IN_CELL = 3;

/** The month, each day shaded by what it finished and showing its first things, with the month's counts and the picked day beside it. */
export function MonthView(props: MonthViewProps) {
  return <>
    <main className="cal-main"><MonthGrid {...props} />{props.sheet}</main>
    {!props.folded && <div className="cal-col">{props.side ?? <MonthPanel {...props} />}{props.foot}</div>}
  </>;
}

/** The days a month's grid draws: every week the month touches, Monday first. */
function monthCells(cursor: string): string[] {
  const { from } = viewSpan('month', cursor);
  const cells: string[] = [];
  for (let day = from; cells.length < 42 && (sameMonth(day, cursor) || daysAfter(day, cursor) < 0 || weekday(day) !== 0); day = shiftDay(day, 1)) cells.push(day);
  return cells;
}

function MonthGrid({ day: cursor, data, now, meetings, problems, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, gridRef, popover, onSelect,
  onOpenDay }: MonthViewProps) {
  const cells = monthCells(cursor);
  const shown = meetings ?? [];
  return (
    <section ref={gridRef as RefObject<HTMLElement>} className="cal-day cal-month" aria-label={viewTitle('month', cursor)}>
      <Problems problems={problems} />
      <div className="cal-month__weekdays" aria-hidden="true">{WEEKDAY_SHORT.map(name => <span key={name}>{name}</span>)}</div>
      <div className="cal-month__cells" style={{ '--weeks': cells.length / 7 } as CSSProperties}>
        {cells.map(day => {
          const after = daysAfter(day, data.today);
          const read = showWork && after <= 0 ? data.days.get(day) : undefined;
          const merged = read?.finished.filter(row => row.kind === 'merged').length ?? 0;
          const items = monthItems(day, shown, showWork && after >= 0 ? data.dated.get(day) ?? [] : [], reminders, now);
          const more = items.length - SHOWN_IN_CELL;
          return (
            <div key={day} className={`cal-mcell is-h${read === undefined ? 0 : shade(read.finished.length)}${sameMonth(day, cursor) ? '' : ' is-outside'}${day === cursor ? ' is-picked' : ''}`}>
              <button type="button" className="cal-mcell__day" aria-label={weekdayDate(day)} aria-pressed={day === cursor} title="Double-click to open the day"
                onClick={() => onSelect(day)} onDoubleClick={() => onOpenDay(day)}>
                <span className={`cal-mcell__number${day === data.today ? ' is-today' : ''}`}>{Number(day.slice(8))}</span>
                {merged > 0 && (
                  <span className="cal-mcell__merged" title={`${merged} merged, ${read?.commits ?? 0} commits`}><GitMerge size={12} aria-hidden="true" />{merged}</span>
                )}
              </button>
              {items.slice(0, SHOWN_IN_CELL).map(item => (
                <Chip key={item.key} item={item}
                  open={item.meeting !== null ? openMeeting === item.meeting.id : item.reminder !== null && openReminder === reminderKey(item.reminder)}
                  onClick={click => item.meeting !== null ? onPickMeeting(item.meeting, click) : item.reminder !== null ? onPickReminder(item.reminder, click) : onSelect(day)} />
              ))}
              {more > 0 && <button type="button" className="cal-mcell__more" onClick={() => onSelect(day)}>+{more} more</button>}
            </div>
          );
        })}
      </div>
      {popover}
    </section>
  );
}

function Chip({ item, open, onClick }: { item: MonthItem; open: boolean; onClick: (click: MouseEvent<HTMLElement>) => void }) {
  return (
    <button type="button" className={`cal-mchip${item.dated !== null ? ' is-back' : ''}${item.reminder?.doneAt != null ? ' is-done' : ''}${open ? ' is-on' : ''}`}
      style={tint(item.color)} title={`${item.time} · ${item.reminder !== null ? 'Reminder: ' : ''}${item.title}`} onClick={onClick}>
      {item.dated !== null && <RotateCcw size={12} aria-hidden="true" />}
      {item.reminder !== null && <AlarmClock size={12} aria-hidden="true" />}
      <span className="cal-cut">{item.title}</span>
    </button>
  );
}

type Row = { key: string; at: number; time: string; title: string; mark: ReactNode; meeting: boolean; open: () => void };

function finishedTarget(row: CalendarFinishedDto): AgendaTargetDto | null {
  if (row.subject === null || !row.subject.includes('#')) return null;
  const hash = row.subject.lastIndexOf('#');
  return { kind: row.kind === 'closed' ? 'ISSUE' : 'PULL', workspaceId: row.workspaceId, repo: row.subject.slice(0, hash), number: Number(row.subject.slice(hash + 1)),
    id: null, connectionId: null, cloudId: null };
}

/** The picked day in time order: its meetings, reminders, what it finished and what comes back. */
function dayRows(day: string, data: CalendarData, meetings: CalendarMeetingDto[], reminders: ReminderDto[], showWork: boolean, onOpenDay: () => void): Row[] {
  const start = new Date(`${day}T00:00:00`).getTime();
  const dot = (color: string) => <span className="cal-dot" style={tint(color)} aria-hidden="true" />;
  const after = daysAfter(day, data.today);
  const rows: Row[] = [
    ...meetings.filter(meeting => coversDay(meeting, day)).map(meeting => ({ key: `m:${meeting.calendarKey}|${meeting.id}`, at: start, time: 'All day',
      title: meeting.title || '(no title)', mark: dot(meeting.color), meeting: true, open: onOpenDay })),
    ...meetings.filter(meeting => meetingOnDay(meeting, day) && !meeting.declined).map(meeting => ({ key: `m:${meeting.calendarKey}|${meeting.id}`,
      at: Date.parse(meeting.start), time: clock24(meeting.start), title: meeting.title || '(no title)', mark: dot(meeting.color), meeting: true, open: onOpenDay })),
    ...remindersOn(reminders, day).map(reminder => ({ key: `r:${reminderKey(reminder)}`, at: Date.parse(reminder.at), time: clock24(reminder.at), title: reminder.title,
      mark: <AlarmClock size={14} className="cal-ink is-yellow" aria-hidden="true" />, meeting: false, open: onOpenDay })),
  ];
  if (showWork && after <= 0) {
    (data.days.get(day)?.finished ?? []).filter(row => row.at !== null).forEach((row, index) => {
      const Icon = KINDS[row.kind].icon;
      const target = finishedTarget(row);
      rows.push({ key: `f:${index}`, at: Date.parse(row.at as string), time: clock24(row.at as string), title: row.title, meeting: false,
        mark: <span className={`cal-ink is-${KINDS[row.kind].tone}`}><Icon size={14} aria-hidden="true" /></span>, open: target === null ? onOpenDay : () => openTarget(target) });
    });
  }
  if (showWork && after >= 0) {
    (data.dated.get(day) ?? []).forEach((each: Dated, index) => rows.push({ key: `d:${index}`, at: each.at ?? start, time: each.at === null ? 'Kept' : clock24(each.at),
      title: `Back: ${each.title}`, meeting: false, mark: <RotateCcw size={14} className="cal-muted" aria-hidden="true" />, open: onOpenDay }));
  }
  return rows.sort((a, b) => a.at - b.at);
}

/** What comes after today in the month: all-day events and reminders, once each, and what comes back. */
function laterInMonth(cursor: string, data: CalendarData, meetings: CalendarMeetingDto[], reminders: ReminderDto[], showWork: boolean): {
  key: string; when: string; title: string; mark: ReactNode;
}[] {
  const days = monthCells(cursor).filter(day => sameMonth(day, cursor) && daysAfter(day, data.today) > 0);
  const seen = new Set<string>();
  const later: { key: string; when: string; title: string; mark: ReactNode }[] = [];
  days.forEach(day => {
    meetings.filter(meeting => coversDay(meeting, day) && !seen.has(meeting.id)).forEach(meeting => {
      seen.add(meeting.id);
      const last = shiftDay(meeting.end, -1);
      later.push({ key: `m:${meeting.id}`, when: last === meeting.start ? weekdayDate(day) : `${shortDate(meeting.start)} – ${Number(last.slice(8))}`,
        title: meeting.title || '(no title)', mark: <span className="cal-dot" style={tint(meeting.color)} aria-hidden="true" /> });
    });
    remindersOn(reminders, day).filter(reminder => reminder.doneAt === null && !seen.has(reminder.id)).forEach(reminder => {
      seen.add(reminder.id);
      later.push({ key: `r:${reminder.id}`, when: weekdayDate(day), title: reminder.title, mark: <AlarmClock size={14} className="cal-ink is-yellow" aria-hidden="true" /> });
    });
    if (showWork) (data.dated.get(day) ?? []).forEach((each, index) => later.push({ key: `d:${day}:${index}`, when: weekdayDate(day), title: `Back: ${each.title}`,
      mark: <RotateCcw size={14} className="cal-muted" aria-hidden="true" /> }));
  });
  return later.slice(0, 5);
}

function MonthPanel({ day, data, now, meetings, reminders, showWork, onOpenDay }: MonthViewProps) {
  const [earlier, setEarlier] = useState(false);
  const shown = meetings ?? [];
  const isToday = day === data.today;
  const inMonth = [...data.days.values()].filter(each => sameMonth(each.day, day) && daysAfter(each.day, data.today) <= 0);
  const counts = showWork ? spanCounts(inMonth, shown.filter(meeting => sameMonth(meeting.start.slice(0, 10), day)), now) : [];
  const rows = dayRows(day, data, shown, reminders, showWork, () => onOpenDay(day));
  const before = isToday ? rows.filter(row => row.at < now.getTime()) : [];
  const after = isToday ? rows.filter(row => row.at >= now.getTime()) : rows;
  const later = laterInMonth(day, data, shown, reminders, showWork);
  const month = viewTitle('month', day).split(' ')[0];
  return (
    <aside className="cal-side" aria-label={month}>
      <div className="cal-side__head">
        <h2>{month}</h2>
        {sameMonth(day, data.today) && <span className="cal-muted">so far</span>}
      </div>
      {counts.length > 0 && (
        <div className="cal-counts is-wide">
          {counts.map(count => {
            const Icon = count.icon;
            return (
              <div key={count.key} className="cal-counts__cell" title={count.tip}>
                <span className={`cal-ink is-${count.tone}`}><Icon size={14} aria-hidden="true" /></span>
                <span className="cal-counts__n">{count.n}</span>
                <span className="cal-muted cal-small">{count.word}</span>
              </div>
            );
          })}
        </div>
      )}
      <section aria-label={weekdayDate(day)}>
        <div className="cal-side__head is-day">
          <h3>{weekdayDate(day)}{isToday && <span className="cal-muted"> · today</span>}</h3>
          <button type="button" className="cal-side__open" onClick={() => onOpenDay(day)}>Open day<ArrowRight size={14} aria-hidden="true" /></button>
        </div>
        {before.length > 0 && (
          <button type="button" className="cal-fold__head" aria-expanded={earlier} onClick={() => setEarlier(value => !value)}>
            <ChevronRight size={14} className="cal-fold__chev" aria-hidden="true" />
            <span className="cal-fold__title">Earlier</span>
            {before.some(row => row.meeting) && (
              <span className="cal-fold__count" title="Meetings earlier today"><CalendarClock size={12} aria-hidden="true" />{before.filter(row => row.meeting).length}</span>
            )}
            {before.some(row => !row.meeting) && (
              <span className="cal-fold__count" title="Finished earlier today"><Check size={12} aria-hidden="true" />{before.filter(row => !row.meeting).length}</span>
            )}
          </button>
        )}
        {earlier && before.map(row => <PeekRow key={row.key} row={row} />)}
        {isToday && <div className="cal-side__now" aria-label={`Now, ${clock24(now)}`}><span>{clock24(now)}</span></div>}
        {after.length === 0 && !isToday && <p className="cal-side__empty">Nothing on this day</p>}
        {after.map(row => <PeekRow key={row.key} row={row} />)}
      </section>
      {later.length > 0 && (
        <section aria-label="Later this month">
          <h3 className="cal-side__title">Later this month</h3>
          {later.map(each => (
            <div key={each.key} className="cal-peekrow">
              <span className="cal-peekrow__time is-when">{each.when}</span>{each.mark}<span className="cal-cut">{each.title}</span>
            </div>
          ))}
        </section>
      )}
    </aside>
  );
}

function PeekRow({ row }: { row: Row }) {
  return (
    <button type="button" className="cal-peekrow" title={row.title} onClick={row.open}>
      <span className="cal-peekrow__time">{row.time}</span>{row.mark}<span className="cal-cut">{row.title}</span>
    </button>
  );
}
