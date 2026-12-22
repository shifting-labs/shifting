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
import { ArrowRight, ArrowUpRight, Check, ChevronRight, RotateCcw, Target, ThumbsDown, ThumbsUp, Undo2, Video, X, type LucideIcon } from 'lucide-react';
import { useEffect, useId, useRef, useState, type CSSProperties, type MouseEvent, type ReactNode, type RefObject } from 'react';
import Avatar from '../Avatar';
import { areaFolder, pickKey } from '../home/today';
import { isoDay } from '../recent/model';
import { openTarget, usePickStep } from '../home/TodayList';
import type { PickMark, TodayAgenda } from '../home/useTodayAgenda';
import type { AgendaItemDto, AgendaTargetDto, CalendarEventDto, CalendarFinishedDto, CalendarMeetingDto, CalendarMeetingsDto, ReminderDto } from '../types';
import { HOUR, clock24, coversDay, dayCounts, hoursOf, meetingBlocks, nextMeeting, placeMeetings, startsIn, workMarkers } from './day';
import {
  EVENTS, KINDS, datedVerb, daysAfter, duration, estimate, pickRef, placePicks, planPicks, refShort, shortDate, weekdayDate, type CalendarData, type Dated,
  type Placed, type Tone,
} from './model';
import { ReminderPill, reminderKey, remindersOn } from './Reminders';
import { useGhosts } from './offers';
import { Spinner } from './ReportSheet';

export type DayViewProps = {
  day: string;
  data: CalendarData;
  now: Date;
  /** The shown calendars' meetings for the day, or null while they are read. */
  meetings: CalendarMeetingDto[] | null;
  problems: CalendarMeetingsDto['problems'];
  /** Whether the user's own work shows: the work lane, today's picks and what comes back. */
  showWork: boolean;
  /** The meeting whose popover is open, by id. */
  openMeeting: string | null;
  onPickMeeting: (meeting: CalendarMeetingDto, click: MouseEvent<HTMLElement>) => void;
  /** The span's reminders, none while Reminders is hidden. */
  reminders: ReminderDto[];
  /** The reminder whose card is open, by its key. */
  openReminder: string | null;
  onPickReminder: (reminder: ReminderDto, click: MouseEvent<HTMLElement>) => void;
  /** The grid, which the event popover is placed in. */
  gridRef?: RefObject<HTMLElement | null>;
  popover?: ReactNode;
  onMark: (ref: string, mark: PickMark | null) => void;
  onStart: TodayAgenda['start'];
  /** The report, open over the grid. */
  sheet?: ReactNode;
  /** The right column in place of the view's own, as the Summary is. */
  side?: ReactNode;
  /** Pinned under the right column. */
  foot?: ReactNode;
  /** The right column is folded away, leaving the grid the width. */
  folded?: boolean;
};

export const tint = (color: string): CSSProperties => ({ '--c': `var(--label-${color})` }) as CSSProperties;

/** One day on a time grid, with the day's work, counts and folds beside it. */
export function DayView(props: DayViewProps) {
  return <>
    <main className="cal-main"><DayGrid {...props} />{props.sheet}</main>
    {!props.folded && <div className="cal-col">{props.side ?? <DayPanel day={props.day} data={props.data} now={props.now} meetings={props.meetings} />}{props.foot}</div>}
  </>;
}

/**
 * Today's open picks, and those the user closed on this page, which keep their place with Undo; placed into the free time around the
 * meetings the user goes to, and a pick that fits nowhere keeps no time.
 */
function todayPicks(data: CalendarData, meetings: CalendarMeetingDto[]): Placed[] {
  if (data.agenda === null || data.agenda.day !== data.today) return [];
  const picks = planPicks(data.agenda).filter(item => item.status === 'open' || data.closedHere.has(item.ref));
  return placePicks(picks, meetingBlocks(meetings, data.today));
}

/** Where a finished row opens: its pull request, issue, task or work item; a lesson opens nothing. */
export function finishedTarget(row: CalendarFinishedDto): AgendaTargetDto | null {
  if (row.subject === null) return null;
  if (row.kind === 'task' || row.kind === 'work') {
    const id = row.subject.slice(row.subject.indexOf(':') + 1);
    return { kind: row.kind === 'task' ? 'TASK' : 'WORK', workspaceId: row.workspaceId, repo: null, number: null, id, connectionId: null, cloudId: null };
  }
  const hash = row.subject.lastIndexOf('#');
  if (hash < 0) return null;
  return { kind: row.kind === 'closed' ? 'ISSUE' : 'PULL', workspaceId: row.workspaceId, repo: row.subject.slice(0, hash), number: Number(row.subject.slice(hash + 1)),
    id: null, connectionId: null, cloudId: null };
}

function eventTarget(event: CalendarEventDto): AgendaTargetDto {
  const hash = event.subject.lastIndexOf('#');
  return { kind: event.issue ? 'ISSUE' : 'PULL', workspaceId: null, repo: event.subject.slice(0, hash), number: Number(event.subject.slice(hash + 1)), id: null,
    connectionId: null, cloudId: null };
}

function datedTarget(dated: Dated): AgendaTargetDto | null {
  if (dated.target !== null) return dated.target;
  if (dated.subject === null || !dated.subject.includes('#')) return null;
  const hash = dated.subject.lastIndexOf('#');
  return { kind: 'PULL', workspaceId: null, repo: dated.subject.slice(0, hash), number: Number(dated.subject.slice(hash + 1)), id: null, connectionId: null, cloudId: null };
}

/** One marker down the work lane: a single row opens itself; several of a kind in one half hour show their count and open a list of them. */
function WorkMark({ rows, top }: { rows: CalendarFinishedDto[]; top: number }) {
  const menu = useId();
  const kind = KINDS[rows[0].kind];
  const verb = kind.verb || 'Merged';
  const tip = rows.map(row => `${clock24(row.at as string)} · ${verb} · ${row.title}`).join('\n');
  const icon = <Ink icon={kind.icon} size={14} />;
  if (rows.length === 1) {
    const target = finishedTarget(rows[0]);
    return (
      <span className="cal-mark__host" style={{ top }}>
        <button type="button" className={`cal-mark is-${kind.tone}`} title={tip} aria-label={tip} disabled={target === null}
          onClick={() => { if (target !== null) openTarget(target); }}>{icon}</button>
      </span>
    );
  }
  return (
    <span className="cal-mark__host" style={{ top }}>
      <button type="button" className={`cal-mark is-${kind.tone}`} title={tip} aria-label={`${verb} × ${rows.length}`} aria-haspopup="menu" popoverTarget={menu}>
        {icon}<span className="cal-mark__n">{rows.length}</span>
      </button>
      <div id={menu} popover="auto" role="menu" aria-label={`${verb} × ${rows.length}`} className="tb-menu cal-mark__menu">
        {rows.map(row => {
          const target = finishedTarget(row);
          return (
            <button key={row.subject ?? row.title} type="button" role="menuitem" aria-disabled={target === null} title={row.title}
              onClick={click => {
                if (target === null) return;
                click.currentTarget.closest<HTMLElement>('[popover]')?.hidePopover();
                openTarget(target);
              }}>
              <span className="cal-small cal-muted">{clock24(row.at as string)}</span><span className="cal-cut">{row.title}</span>
            </button>
          );
        })}
      </div>
    </span>
  );
}

export type ColumnProps = Pick<DayViewProps, 'data' | 'now' | 'meetings' | 'showWork' | 'openMeeting' | 'onPickMeeting' | 'reminders' | 'openReminder' | 'onPickReminder'> & {
  day: string;
  onOpenPick: (ref: string, click: MouseEvent<HTMLElement>) => void;
};

/** One day on the hours: its meetings, today's picks in the free time, what comes back, its reminders, and the line at now. */
export function DayColumn({ day, data, now, meetings, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, onOpenPick, className = '' }: ColumnProps & {
  className?: string;
}) {
  const after = daysAfter(day, data.today);
  const isToday = after === 0;
  const placed = placeMeetings(meetings ?? [], day);
  const picks = isToday && showWork && meetings !== null ? todayPicks(data, meetings) : [];
  const dated = showWork && after >= 0 ? data.dated.get(day) ?? [] : [];
  const ghosts = useGhosts().filter(ghost => isoDay(new Date(ghost.start)) === day);
  return (
    <div className={`cal-day__plane${className}`}>
      {Array.from({ length: 24 }, (_, hour) => <div key={hour} className="cal-day__line" style={{ top: hour * HOUR }} />)}
      {placed.map(({ meeting, start, end, column, columns }) => {
        const height = Math.max(20, (end - start) * HOUR - 2);
        const label = `${meeting.title || '(no title)'}, ${clock24(meeting.start)}–${clock24(meeting.end)}${meeting.declined ? ', declined'
          : meeting.invited ? ', waiting for your reply' : ''}`;
        const past = isToday ? end <= hoursOf(now) : after < 0;
        return (
          <button key={`${meeting.calendarKey}|${meeting.id}`} type="button" aria-label={label} title={label}
            className={`cal-ev${meeting.declined ? ' is-declined' : meeting.invited ? ' is-invite' : ''}${past ? ' is-past' : ''}${openMeeting === meeting.id ? ' is-on' : ''}${height < 40 ? ' is-short' : ''}`}
            style={{ ...tint(meeting.color), top: start * HOUR + 1, height, left: `calc(${column * 100 / columns}% + 4px)`, width: `calc(${100 / columns}% - 8px)` }}
            onClick={click => onPickMeeting(meeting, click)}>
            <span className="cal-ev__title">{meeting.title || '(no title)'}</span>
            <span className="cal-ev__time">{clock24(meeting.start)}–{clock24(meeting.end)}</span>
          </button>
        );
      })}
      {picks.filter(placedPick => placedPick.start !== null && placedPick.end !== null).map(({ item, start, end }) => (
        <button key={item.ref} type="button" className="cal-pick" title={`${item.title}, today’s pick, about ${duration(estimate(item))}`}
          style={{ top: (start as number) * HOUR + 1, height: Math.max(24, ((end as number) - (start as number)) * HOUR - 2) }} onClick={click => onOpenPick(item.ref, click)}>
          <Target size={14} aria-hidden="true" /><span className="cal-pick__title">{item.title}</span>
          <span className="cal-pick__meta">{duration(estimate(item))} · today’s pick</span>
        </button>
      ))}
      {dated.filter(each => each.at !== null).map(each => (
        <button key={`${each.kind}:${each.subject ?? each.title}`} type="button" className={`cal-back${(each.at as number) <= now.getTime() ? ' is-past' : ''}`}
          style={{ top: hoursOf(each.at as number) * HOUR - 12 }} title={`${datedVerb(each)} · ${each.title}`}
          onClick={() => { const target = datedTarget(each); if (target !== null) openTarget(target); }}>
          <RotateCcw size={14} aria-hidden="true" /><span className="cal-back__title">Back: {each.title}</span><span className="cal-back__time">{clock24(each.at as number)}</span>
        </button>
      ))}
      {remindersOn(reminders, day).map(reminder => (
        <ReminderPill key={reminderKey(reminder)} reminder={reminder} now={now} open={openReminder === reminderKey(reminder)} onPick={click => onPickReminder(reminder, click)} />
      ))}
      {ghosts.map(ghost => (
        <div key={ghost.id} className="cal-ev is-ghost" aria-label={`Offered: ${ghost.title}, ${clock24(ghost.start)}–${clock24(ghost.end)}`}
          style={{ ...tint(ghost.color), top: hoursOf(ghost.start) * HOUR + 1, height: Math.max(20, (hoursOf(ghost.end) - hoursOf(ghost.start)) * HOUR - 2), left: 4, right: 4 }}>
          <span className="cal-ev__title">{ghost.title}</span>
          <span className="cal-ev__time">{clock24(ghost.start)}–{clock24(ghost.end)}</span>
        </div>
      ))}
      {isToday && <div className="cal-now" style={{ top: hoursOf(now) * HOUR }} aria-label={`Now, ${clock24(now)}`} />}
    </div>
  );
}

/** A day's things that have no hour: today's picks that fit no free time, and what comes back without a time. */
export function UntimedChips({ day, data, meetings, showWork, onOpenPick, style }: Pick<ColumnProps, 'day' | 'data' | 'meetings' | 'showWork' | 'onOpenPick'> & {
  style?: (index: number) => CSSProperties;
}) {
  const after = daysAfter(day, data.today);
  const picks = after === 0 && showWork && meetings !== null ? todayPicks(data, meetings).filter(placed => placed.start === null) : [];
  const dated = showWork && after >= 0 ? (data.dated.get(day) ?? []).filter(each => each.at === null) : [];
  return <>
    {picks.map(({ item }, index) => (
      <button key={item.ref} type="button" className="cal-allday is-pick" style={style?.(index)} title={`Today’s pick · ${duration(estimate(item))}`}
        onClick={click => onOpenPick(item.ref, click)}>
        <Target size={12} aria-hidden="true" />{item.title}
      </button>
    ))}
    {dated.map((each, index) => (
      <span key={`${each.kind}:${each.subject ?? each.title}`} className="cal-allday is-back" style={style?.(picks.length + index)} title={datedVerb(each)}>
        <RotateCcw size={12} aria-hidden="true" />{each.title}
      </span>
    ))}
  </>;
}

/** Which pick's card is open, and where in the grid it sits; it closes when the grid moves to another span. */
export function usePickPopover(gridRef: RefObject<HTMLElement | null> | undefined, span: string) {
  const [pick, setPick] = useState<{ ref: string; top: number; left: number } | null>(null);
  useEffect(() => setPick(null), [span]);
  const open = (ref: string, click: MouseEvent<HTMLElement>) => {
    const host = gridRef?.current?.getBoundingClientRect();
    const rect = click.currentTarget.getBoundingClientRect();
    if (host === undefined) return;
    setPick({ ref, top: Math.max(12, Math.min(rect.top - host.top, host.height - 260)), left: Math.max(8, Math.min(rect.left - host.left + 24, host.width - 360)) });
  };
  return { pick, open, close: () => setPick(null) };
}

/** An open pick's card: its next step, or what became of it with Undo. */
export function PickPopover({ pick, data, onClose, onMark, onStart }: {
  pick: { ref: string; top: number; left: number } | null; data: CalendarData; onClose: () => void;
} & Pick<DayViewProps, 'onMark' | 'onStart'>) {
  const picked = pick === null ? undefined : data.agenda?.items.find(item => item.ref === pick.ref);
  if (pick === null || picked === undefined) return null;
  return (
    <div className="cal-pickpop" role="dialog" aria-label={picked.title} style={{ top: pick.top, left: pick.left }}>
      <button type="button" className="cal-pickpop__close" aria-label="Close" title="Close" onClick={onClose}><X size={14} aria-hidden="true" /></button>
      <PlanPick item={picked} viewer={data.viewer} onMark={onMark} onStart={onStart} />
    </div>
  );
}

/** The hour labels down the grid's left edge. */
export function Hours() {
  return (
    <div className="cal-day__hours" aria-hidden="true">
      {Array.from({ length: 23 }, (_, index) => index + 1).map(hour => <span key={hour} style={{ top: hour * HOUR }}>{`${String(hour).padStart(2, '0')}:00`}</span>)}
    </div>
  );
}

/** The meetings and calendars that could not be read, above the grid. */
export function Problems({ problems }: { problems: CalendarMeetingsDto['problems'] }) {
  return <>
    {problems.map(problem => (
      <p key={`${problem.email}:${problem.calendar ?? ''}`} className="cal-day__problem" role="status" title={problem.message}>
        {problem.calendar ?? problem.email} could not be read: {problem.message}
      </p>
    ))}
  </>;
}

function DayGrid({ day, data, now, meetings, problems, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, gridRef, popover, onMark, onStart }: DayViewProps) {
  const scroller = useRef<HTMLDivElement>(null);
  const pick = usePickPopover(gridRef, day);
  // The working day starts in view; earlier and later hours are a scroll away.
  useEffect(() => { if (scroller.current) scroller.current.scrollTop = 8 * HOUR - 8; }, [day]);
  const after = daysAfter(day, data.today);
  const allDay = (meetings ?? []).filter(meeting => coversDay(meeting, day));
  const markers = showWork && after <= 0 ? workMarkers(data.days.get(day)?.finished ?? []) : [];
  const column = { day, data, now, meetings, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, onOpenPick: pick.open };
  return (
    <section ref={gridRef as RefObject<HTMLElement>} className="cal-day" aria-label={weekdayDate(day)}>
      <Problems problems={problems} />
      <div className="cal-day__allday">
        <span className="cal-day__label">All day</span>
        <div className="cal-day__chips">
          {allDay.map(meeting => (
            <button key={`${meeting.calendarKey}|${meeting.id}`} type="button" className={`cal-allday${openMeeting === meeting.id ? ' is-on' : ''}`} style={tint(meeting.color)}
              title={meeting.title} onClick={click => onPickMeeting(meeting, click)}>{meeting.title || '(no title)'}</button>
          ))}
          <UntimedChips {...column} />
        </div>
        {markers.length > 0 && <span className="cal-day__worklabel">Work</span>}
      </div>
      <div ref={scroller} className="cal-day__scroll">
        <div className="cal-day__grid" style={{ height: 24 * HOUR }}>
          <Hours />
          <DayColumn {...column} />
          {markers.length > 0 && (
            <div className="cal-day__lane" aria-label="Work finished">
              {markers.map(({ rows, top }) => <WorkMark key={`${rows[0].kind}:${rows[0].subject ?? rows[0].title}`} rows={rows} top={top} />)}
            </div>
          )}
        </div>
      </div>
      <PickPopover pick={pick.pick} data={data} onClose={pick.close} onMark={onMark} onStart={onStart} />
      {popover}
    </section>
  );
}

function Ink({ icon: Icon, size = 15 }: { icon: LucideIcon; size?: number }) {
  return <Icon size={size} aria-hidden="true" />;
}

const STATUS_TEXT: Partial<Record<AgendaItemDto['status'], string>> = { done: 'Done', tomorrow: 'Moved to tomorrow', less: 'You’ll see fewer like this' };

export function PlanPick({ item, viewer, onMark, onStart }: { item: AgendaItemDto; viewer: string | null } & Pick<DayViewProps, 'onMark' | 'onStart'>) {
  const open = item.status === 'open';
  const key = pickKey(item.target, 'global', item.where);
  const step = usePickStep(item, key, openTarget, onStart);
  const opensPull = item.target.kind === 'PULL' && step.opens && !step.opensReview && step.action !== 'reply';
  const Primary = opensPull ? ArrowUpRight : step.icon;
  return (
    <div className={`cal-plan__pick${open ? '' : ' is-closed'}`}>
      {step.dialog}
      <div className="cal-plan__ref">
        <Target size={14} className="cal-ink is-blue" aria-hidden="true" />
        {pickRef(item) !== '' && <span>{pickRef(item)}</span>}
        <span className="cal-plan__est">· {duration(estimate(item))}</span>
      </div>
      {open ? <button type="button" className="cal-plan__title" onClick={step.open}>{item.title}</button>
        : <div className={`cal-plan__title${item.status === 'done' ? ' is-done' : ''}`}>{item.title}</div>}
      {item.author != null && item.author.toLowerCase() !== viewer?.toLowerCase() && (
        <div className="cal-plan__who"><Avatar login={item.author} size={16} className="cal-avatar" /><span>{item.author}</span></div>
      )}
      {open ? (
        <div className="cal-plan__actions">
          <Button size="sm" type="button" title={opensPull ? `Open ${key}` : step.title} disabled={step.starting || step.rerunning} onClick={step.run}>
            {step.starting || step.rerunning ? <Spinner /> : <Primary size={14} aria-hidden="true" />}
            {step.rerunning ? 'Rerunning checks' : opensPull ? 'Open PR' : step.label}
          </Button>
          <Button size="sm" variant="outline" type="button" onClick={() => onMark(item.ref, 'DONE')}><Check size={14} aria-hidden="true" />Done</Button>
          <Button size="sm" variant="ghost" type="button" onClick={() => onMark(item.ref, 'TOMORROW')}>Tomorrow</Button>
          <Button size="sm" variant="ghost" type="button" onClick={() => onMark(item.ref, 'LESS')}>Less like this</Button>
        </div>
      ) : (
        <div className="cal-plan__status">
          <span>{STATUS_TEXT[item.status] ?? item.doneText ?? 'Done'}</span>
          {item.byYou && <button type="button" className="cal-plan__undo" onClick={() => onMark(item.ref, null)}><Undo2 size={12} aria-hidden="true" />Undo</button>}
        </div>
      )}
      {open && step.refusal !== null && <div className="cal-note" role="alert">{step.refusal}</div>}
    </div>
  );
}

/** "Yesterday", "Tomorrow", or the day's date. */
const nearName = (day: string, today: string): string => {
  const after = daysAfter(day, today);
  return after === -1 ? 'Yesterday' : after === 1 ? 'Tomorrow' : shortDate(day);
};

const FINISHED_SHOWN = 6;

/** Beside the grid: the day's next meeting, its work as counts, and what it finished or brings back; the week view adds Open day. */
export function DayPanel({ day, data, now, meetings, onOpenDay }: {
  day: string; data: CalendarData; now: Date; meetings: CalendarMeetingDto[] | null; onOpenDay?: () => void;
}) {
  const after = daysAfter(day, data.today);
  const isToday = after === 0;
  const coming = after > 0;
  const read = data.days.get(day);
  const old = read?.old ?? false;
  const next = isToday && meetings !== null ? nextMeeting(meetings, now) : null;
  const [video, setVideo] = useState<{ id: string; url: string | null } | null>(null);
  const [all, setAll] = useState(false);
  useEffect(() => setAll(false), [day]);
  useEffect(() => {
    if (next === null) return;
    let live = true;
    // The day's read has no call link; the next meeting's details have it, read once it is next.
    void Promise.resolve().then(() => window.bridge.readGoogleEvent(next.profile, next.calendarId, next.id))
      .then(detail => { if (live) setVideo({ id: next.id, url: detail.video }); }, () => undefined);
    return () => { live = false; };
  }, [next?.profile, next?.calendarId, next?.id]); // eslint-disable-line react-hooks/exhaustive-deps -- read again only when another meeting is next
  const counts = read !== undefined && !coming ? dayCounts(read) : [];
  const finished = (read?.finished ?? []).toSorted((a, b) => (b.at === null ? 0 : Date.parse(b.at)) - (a.at === null ? 0 : Date.parse(a.at)));
  const dated = coming ? data.dated.get(day) ?? [] : [];
  const events = after < 0 && !old ? read?.events ?? [] : [];
  const recap = after < 0 && !old ? read?.recap ?? null : null;
  const join = next !== null && video?.id === next.id ? video.url : null;
  return (
    <aside className="cal-side" aria-label={isToday ? 'Today' : weekdayDate(day)}>
      <div className="cal-side__head">
        <h2>{isToday ? 'Today' : weekdayDate(day)}</h2>
        <span className="cal-muted">{isToday ? shortDate(day) : nearName(day, data.today)}</span>
        {onOpenDay !== undefined && (
          <button type="button" className="cal-side__open" onClick={onOpenDay}>Open day<ArrowRight size={14} aria-hidden="true" /></button>
        )}
      </div>
      {old && <p className="cal-side__note">Older than 90 days: only finished work with its size, and lessons, are kept.</p>}
      {next !== null && (
        <div className="cal-next">
          <span className="cal-tile" style={tint(next.color)}><Video size={16} aria-hidden="true" /></span>
          <div className="cal-next__main">
            <div className="cal-cut">{next.title || '(no title)'}</div>
            <div className="cal-muted cal-small">{clock24(next.start)} · {startsIn(next.start, now)}</div>
          </div>
          {join !== null && <Button variant="outline" size="sm" type="button" title={join.replace(/^https:\/\//, '')} onClick={() => { void window.bridge.openExternal(join); }}>Join</Button>}
        </div>
      )}
      {counts.length > 0 && (
        <div className="cal-counts">
          {counts.map(count => (
            <div key={count.key} className="cal-counts__cell" title={count.tip}>
              <span className={`cal-ink is-${count.tone}`}><Ink icon={count.icon} size={16} /></span>
              <span className="cal-counts__n">{count.total}</span>
              <span className="cal-muted cal-small">{count.word}</span>
            </div>
          ))}
        </div>
      )}
      {coming ? (
        <section aria-label="Coming back">
          <h3 className="cal-side__title">Coming back{dated.length > 0 ? ` · ${dated.length}` : ''}</h3>
          {dated.length === 0 ? <p className="cal-side__empty">Nothing dated</p> : dated.map(each => (
            <Row key={`${each.kind}:${each.subject ?? each.title}`} icon={KINDS[each.kind].icon} tone={KINDS[each.kind].tone} title={each.title}
              where={refShort(each.subject) || (each.repository ?? '')} time={datedVerb(each)} onOpen={() => { const target = datedTarget(each); if (target !== null) openTarget(target); }} />
          ))}
        </section>
      ) : (
        <section aria-label="Finished">
          <h3 className="cal-side__title">Finished{finished.length > 0 ? ` · ${finished.length}` : ''}</h3>
          {finished.length === 0 ? <p className="cal-side__empty">Nothing finished</p> : (all ? finished : finished.slice(0, FINISHED_SHOWN)).map((row, index) => {
            const target = finishedTarget(row);
            return <Row key={`${row.kind}:${row.subject ?? row.title}:${index}`} icon={KINDS[row.kind].icon} tone={KINDS[row.kind].tone} title={row.title}
              where={row.kind === 'finished' ? '' : refShort(row.subject) || (row.repository ?? '')} time={row.at === null ? '' : clock24(row.at)}
              tip={KINDS[row.kind].verb || 'Merged'} onOpen={target === null ? undefined : () => openTarget(target)} />;
          })}
          {!all && finished.length > FINISHED_SHOWN && (
            <button type="button" className="cal-side__more" onClick={() => setAll(true)}>{finished.length - FINISHED_SHOWN} more</button>
          )}
        </section>
      )}
      {events.length > 0 && (
        <Fold title="On my work" key={`work:${day}`} counts={eventCounts(events)}>
          {events.map(event => (
            <button key={`${event.kind}:${event.actor}:${event.subject}`} type="button" className="cal-other" title={`${EVENTS[event.kind].verb} ${event.title}`}
              onClick={() => openTarget(eventTarget(event))}>
              <Avatar login={event.actor} size={20} className="cal-avatar" />
              <span className="cal-cut"><span className="cal-muted">{EVENTS[event.kind].verb}</span> {refShort(event.subject)}</span>
              <span className="cal-muted cal-small">{clock24(event.at)}</span>
            </button>
          ))}
        </Fold>
      )}
      {recap !== null && (
        <Fold title="Recap" key={`recap:${day}`}>
          {recap.grew.length > 0 && (
            <div className="cal-recap__line">
              <span className="cal-muted cal-small">Grew</span>
              {recap.grew.map(area => <span key={area.area} className="cal-area-chip" title={`+${area.added.toLocaleString('en-US')} effort`}>{areaFolder(area.area)}</span>)}
            </div>
          )}
          {recap.lesson !== null && <p className="cal-recap__lesson">{recap.lesson}</p>}
          {recap.worth !== null && (
            <div className="cal-muted cal-small cal-recap__worth">
              {recap.worth ? <ThumbsUp size={14} aria-hidden="true" /> : <ThumbsDown size={14} aria-hidden="true" />}Worth it? {recap.worth ? 'Yes' : 'Not really'}
            </div>
          )}
        </Fold>
      )}
    </aside>
  );
}

/** Other people's reviews, comments and merges on the user's work, as icons and counts. */
function eventCounts(events: CalendarEventDto[]): { key: string; icon: LucideIcon; total: number; tip: string }[] {
  const kinds = [...new Set(events.map(event => event.kind))];
  return kinds.map(kind => {
    const total = events.filter(event => event.kind === kind).length;
    return { key: kind, icon: EVENTS[kind].icon, total, tip: `${total} × ${EVENTS[kind].verb.toLowerCase()}` };
  });
}

function Fold({ title, counts = [], children }: { title: string; counts?: { key: string; icon: LucideIcon; total: number; tip: string }[]; children: ReactNode }) {
  const [open, setOpen] = useState(false);
  return (
    <section className="cal-fold">
      <button type="button" className="cal-fold__head" aria-expanded={open} onClick={() => setOpen(value => !value)}>
        <ChevronRight size={14} className="cal-fold__chev" aria-hidden="true" />
        <span className="cal-fold__title">{title}</span>
        {counts.map(count => <span key={count.key} className="cal-fold__count" title={count.tip}><Ink icon={count.icon} size={12} />{count.total}</span>)}
      </button>
      {open && <div className="cal-fold__body">{children}</div>}
    </section>
  );
}

function Row({ icon, tone, title, where, time, tip, onOpen }: { icon: LucideIcon; tone: Tone; title: string; where: string; time: string; tip?: string; onOpen?: () => void }) {
  const parts = <>
    <span className={`cal-tile is-${tone}`}><Ink icon={icon} size={14} /></span>
    <span className="cal-row__main"><span className="cal-cut">{title}</span>{where !== '' && <span className="cal-row__where">{where}</span>}</span>
    <span className="cal-muted cal-small">{time}</span>
  </>;
  return onOpen === undefined ? <div className="cal-row" title={tip}>{parts}</div>
    : <button type="button" className="cal-row is-link" title={tip} onClick={onOpen}>{parts}</button>;
}
