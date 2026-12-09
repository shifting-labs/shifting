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
import { Fragment, useEffect, useMemo, useState, type ReactNode } from 'react';
import { ArrowRight, ArrowUpRight, Calendar1, CalendarDays, CalendarRange, Check, ChevronLeft, ChevronRight, Clapperboard, FileText, Sparkles, Target, ThumbsDown, ThumbsUp, Undo2, type LucideIcon } from 'lucide-react';
import Avatar from '../Avatar';
import { openArtifact } from '../artifacts/ArtifactsPage';
import { errorMessage } from '../errorMessage';
import { areaFolder, pickKey } from '../home/today';
import { openTarget, usePickStep } from '../home/TodayList';
import { useHandled } from '../home/useHandled';
import { useTodayAgenda, type PickMark, type TodayAgenda } from '../home/useTodayAgenda';
import { isoDay, shiftDay } from '../recent/model';
import { settingsRoute } from '../settings/routes';
import type {
  AgendaCalendarDto, AgendaDto, AgendaItemDto, AgendaTargetDto, CalendarDayDto, CalendarEventDto, CalendarFinishedDto, CalendarRangeDto, WeeklyReportDto, WeeklyReportMarkDto,
} from '../types';
import {
  DAY_END, DAY_START, EVENTS, KINDS, WEEKDAY_SHORT, busyBlocks, bySize, chips, clock12, datedDays, datedVerb, dayLabel, daysAfter, duration, estimate, hourText,
  peekLabel, placePicks, planPicks, planSegments, refShort, sameMonth, shade, shortDate, showsToday, stepCursor, trackAt, viewSpan, viewTitle, weekAreas,
  storySubjects, weekday, weekdayDate, type Block, type CalendarView, type Chip, type Dated, type Placed, type Tone,
} from './model';
import { askedReport, onReportAsked, reportButton, takeAskedReport, type ReportButton } from './report';
import ReportSheet, { Spinner } from './ReportSheet';
import '../css/calendar.css';

const VIEWS: { view: CalendarView; label: string; icon: LucideIcon }[] = [
  { view: 'day', label: 'Day', icon: Calendar1 },
  { view: 'week', label: 'Week', icon: CalendarRange },
  { view: 'month', label: 'Month', icon: CalendarDays },
];

/** The skeleton bars' widths for each weekday while a week loads. */
const SKELETON: [string, string][] = [['62%', '38%'], ['48%', '52%'], ['70%', '28%'], ['55%', '44%'], ['40%', '24%'], ['30%', '18%'], ['36%', '20%']];

/** What the page draws from, read for the view's span; null until that span's read is back. */
export type CalendarData = {
  today: string;
  days: Map<string, CalendarDayDto>;
  /** Each day's calendar from today on; empty for a span that ended before today. */
  busy: Record<string, AgendaCalendarDto>;
  dated: Map<string, Dated[]>;
  agenda: AgendaDto | null;
  viewer: string | null;
  /** Picks the user closed while on the page, which keep their place with Undo until they leave. */
  closedHere: ReadonlySet<string>;
};

function useCalendarRange(from: string, to: string): { range: CalendarRangeDto | null; busy: Record<string, AgendaCalendarDto> | null; error: string | null } {
  const key = `${from}:${to}`;
  const [range, setRange] = useState<{ key: string; value: CalendarRangeDto } | null>(null);
  const [busy, setBusy] = useState<{ key: string; value: Record<string, AgendaCalendarDto> } | null>(null);
  const [error, setError] = useState<{ key: string; message: string } | null>(null);
  useEffect(() => {
    let live = true;
    const read = () => {
      void Promise.resolve().then(() => window.bridge.getCalendarDays(from, to)).then(
        value => { if (live) setRange({ key, value }); },
        (failure: unknown) => { if (live) setError({ key, message: errorMessage(failure) }); });
      // The calendar read can take seconds; the days draw first and the busy times join them.
      void Promise.resolve().then(() => window.bridge.getCalendarBusy(from, to)).then(value => { if (live) setBusy({ key, value: value.days }); }, () => undefined);
    };
    read();
    window.addEventListener('focus', read);
    return () => {
      live = false;
      window.removeEventListener('focus', read);
    };
  }, [from, to, key]);
  return { range: range?.key === key ? range.value : null, busy: busy?.key === key ? busy.value : null, error: error?.key === key ? error.message : null };
}

/** The report marks of a span's weeks, and the open week's report, read again while the Assistant writes one. */
function useWeekReports(from: string, to: string, open: string | null) {
  const key = `${from}:${to}`;
  const [marks, setMarks] = useState<{ key: string; value: WeeklyReportMarkDto[] } | null>(null);
  const [reread, setReread] = useState(0);
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => window.bridge.getWeeklyReportMarks(from, to)).then(value => { if (live) setMarks({ key, value }); }, () => undefined);
    return () => { live = false; };
  }, [from, to, key, reread]);
  const shown = marks?.key === key ? marks.value : [];
  // A summary that is done turns Writing… into Report, whether or not its report is open.
  const waiting = shown.some(mark => mark.drafting);
  useEffect(() => {
    if (!waiting) return;
    const timer = window.setTimeout(() => setReread(count => count + 1), 2000);
    return () => window.clearTimeout(timer);
  }, [waiting, marks]);
  const [report, setReport] = useState<{ week: string; value: WeeklyReportDto | null } | null>(null);
  const current = open !== null && report?.week === open ? report.value : null;
  const drafting = current?.drafting ?? false;
  useEffect(() => {
    if (open === null) return;
    let live = true;
    const read = () => void Promise.resolve().then(() => window.bridge.getWeeklyReport(open)).then(value => { if (live) setReport({ week: open, value }); }, () => undefined);
    read();
    const timer = drafting ? window.setInterval(read, 2000) : undefined;
    return () => {
      live = false;
      window.clearInterval(timer);
    };
  }, [open, drafting]);
  const keep = (value: WeeklyReportDto) => {
    setReport({ week: value.week, value });
    setMarks(known => known === null ? known : { ...known, value: [...known.value.filter(mark => mark.week !== value.week), { week: value.week, drafting: value.drafting }] });
  };
  const markOf = (week: string): WeeklyReportMarkDto | undefined => current?.week === week ? { week, drafting: current.drafting } : shown.find(mark => mark.week === week);
  const write = (week: string) => window.bridge.writeWeeklyReport(week).then(written => { keep(written); return written; });
  return { marks: shown, report: current, markOf, write, keep };
}

function useViewer(): string | null {
  const [login, setLogin] = useState<string | null>(null);
  useEffect(() => {
    void Promise.resolve().then(() => window.bridge.getUserProfile()).then(profile => setLogin(profile.login), () => undefined);
  }, []);
  return login;
}

/** Any day, week or month of the user's work: what they finished, what happened on it, and what is already dated ahead. */
export default function CalendarPage() {
  // Home's Report opens the page at its week with the report beside it.
  const [view, setView] = useState<CalendarView>(() => askedReport() === null ? 'month' : 'week');
  const [cursor, setCursor] = useState(() => askedReport() ?? isoDay(new Date()));
  const [sheet, setSheet] = useState(() => askedReport() !== null);
  const [selected, setSelected] = useState<string | null>(null);
  const [making, setMaking] = useState(false);
  const [reportError, setReportError] = useState<string | null>(null);
  const [storyError, setStoryError] = useState<string | null>(null);
  const [closedHere, setClosedHere] = useState<ReadonlySet<string>>(new Set());
  const { from, to } = viewSpan(view, cursor);
  const { range, busy, error } = useCalendarRange(from, to);
  const { agenda, mark, start } = useTodayAgenda();
  const handled = useHandled();
  const viewer = useViewer();
  const today = range?.today ?? isoDay(new Date());
  useEffect(() => {
    takeAskedReport();
    return onReportAsked(() => {
      const week = askedReport();
      takeAskedReport();
      if (week === null) return;
      setView('week');
      setCursor(week);
      setSheet(true);
    });
  }, []);
  const reports = useWeekReports(from, to, view === 'week' && sheet ? from : null);
  const data = useMemo<CalendarData | null>(() => range === null ? null : {
    today: range.today,
    days: new Map(range.days.map(day => [day.day, day])),
    busy: busy ?? {},
    dated: datedDays(handled, agenda, range.today),
    agenda,
    viewer,
    closedHere,
  }, [range, busy, handled, agenda, viewer, closedHere]);
  const markPick = (ref: string, value: PickMark | null) => {
    if (value !== null) setClosedHere(current => new Set(current).add(ref));
    mark(ref, value);
  };
  const move = (next: { view?: CalendarView; cursor?: string }) => {
    if (next.view !== undefined) setView(next.view);
    if (next.cursor !== undefined) setCursor(next.cursor);
    if (next.view !== undefined && next.view !== 'week') setSheet(false);
    setStoryError(null);
    setReportError(null);
  };
  const openDay = (day: string) => move({ view: 'day', cursor: day });
  const weekDays = data === null ? [] : [...data.days.values()];
  const button = reportButton(reports.markOf(from));
  const openReport = (week: string) => {
    setReportError(null);
    if (reports.markOf(week) !== undefined) {
      move({ view: 'week', cursor: week });
      setSheet(true);
      return;
    }
    reports.write(week).then(() => {
      move({ view: 'week', cursor: week });
      setSheet(true);
    }, (failure: unknown) => setReportError(errorMessage(failure)));
  };
  const shownReport = view === 'week' && sheet ? reports.report : null;
  const subjects = storySubjects(weekDays, today);
  const makeStory = () => {
    if (subjects.length === 0) return;
    setMaking(true);
    setStoryError(null);
    window.bridge.makeStory(subjects).then(story => openArtifact(story.workspaceId, story.artifactId), (failure: unknown) => setStoryError(errorMessage(failure)))
      .finally(() => setMaking(false));
  };
  return (
    <div className={`cal-page${shownReport !== null ? ' has-sheet' : ''}`}>
      <div className="cal-scroll">
      <div className="cal-column">
        <div className="cal-head">
          <h1>Calendar</h1>
          {view === 'week' && (
            <div className="cal-head__actions" style={data === null ? { opacity: 0.5 } : undefined}>
              {daysAfter(from, today) <= 0 && <Button size="sm" type="button" title={button.title} onClick={() => { if (data !== null) openReport(from); }}>
                <ReportIcon button={button} size={14} />{button.label}
              </Button>}
              <button type="button" className="cal-secondary" disabled={making || subjects.length === 0}
                title={subjects.length === 0 ? 'Nothing finished this week to tell yet'
                  : 'Draft a story page in Artifacts from the week\'s work: its timeline, what you asked and decided, and what you learned'} onClick={makeStory}>
                <Clapperboard size={14} className="cal-secondary__icon" aria-hidden="true" />{making ? 'Writing the story…' : 'Make a story'}
              </button>
            </div>
          )}
        </div>
        <div className="cal-toolbar">
          <div className="cal-seg" role="tablist" aria-label="Calendar view">
            {VIEWS.map(({ view: each, label, icon: Icon }) => (
              <button key={each} type="button" role="tab" aria-selected={view === each} className="cal-seg__item" onClick={() => move({ view: each })}>
                <Icon size={14} aria-hidden="true" />{label}
              </button>
            ))}
          </div>
          <div className="cal-steps">
            <button type="button" className="cal-step" title="Previous" aria-label="Previous" onClick={() => move({ cursor: stepCursor(view, cursor, -1) })}>
              <ChevronLeft size={16} aria-hidden="true" />
            </button>
            <button type="button" className="cal-step" title="Next" aria-label="Next" onClick={() => move({ cursor: stepCursor(view, cursor, 1) })}>
              <ChevronRight size={16} aria-hidden="true" />
            </button>
          </div>
          <span className="cal-title">{viewTitle(view, cursor)}</span>
          {!showsToday(view, cursor, today) && <button type="button" className="cal-today" onClick={() => { move({ cursor: today }); setSheet(false); }}>Today</button>}
        </div>
        {storyError !== null && <div className="cal-note" role="alert">{storyError}</div>}
        {reportError !== null && <div className="cal-note" role="alert">{reportError}</div>}
        {error !== null && data === null && <div className="cal-note" role="alert">{error}</div>}
        <CalendarBody view={view} cursor={cursor} from={from} data={data} selected={selected} reports={reports.marks} onOpenReport={openReport}
          onOpenDay={openDay} onSelect={day => {
            // The picked day becomes the one Day and Week open on.
            setCursor(day);
            setSelected(day);
          }} onMark={markPick} onStart={start} />
      </div>
      </div>
      {shownReport !== null && (
        <ReportSheet key={`${shownReport.week}:${shownReport.draftedAt}:${shownReport.drafting}`} report={shownReport} onClose={() => setSheet(false)}
          onWriteAgain={() => reports.write(shownReport.week).then(() => undefined)} onSaved={reports.keep} />
      )}
    </div>
  );
}

/** The report button's mark: the Assistant's sparkle before a report exists, the spinner while it writes, then the saved page. */
export function ReportIcon({ button, size }: { button: ReportButton; size: number }): React.JSX.Element {
  if (button.busy) return <Spinner />;
  return button.icon === 'sparkles' ? <Sparkles size={size} aria-hidden="true" /> : <FileText size={size} aria-hidden="true" />;
}

type BodyProps = {
  view: CalendarView;
  cursor: string;
  from: string;
  data: CalendarData | null;
  selected: string | null;
  /** The span's weeks that have a report. */
  reports: WeeklyReportMarkDto[];
  onOpenReport: (week: string) => void;
  onOpenDay: (day: string) => void;
  onSelect: (day: string) => void;
  onMark: (ref: string, mark: PickMark | null) => void;
  onStart: TodayAgenda['start'];
};

/** The view under the toolbar; drawn from data alone so each state can be shown without the app. */
export function CalendarBody({ view, cursor, from, data, selected, reports, onOpenReport, onOpenDay, onSelect, onMark, onStart }: BodyProps) {
  if (view === 'week') return data === null ? <WeekSkeleton from={from} /> : <WeekView from={from} data={data} onOpenDay={onOpenDay} />;
  if (data === null) return null;
  if (view === 'day') return <DayView day={cursor} data={data} onMark={onMark} onStart={onStart} />;
  return <MonthView cursor={cursor} from={from} data={data} selected={selected} reports={reports} onOpenReport={onOpenReport} onSelect={onSelect} onOpenDay={onOpenDay} />;
}

function Ink({ icon: Icon, tone, size = 15, className = 'cal-ink' }: { icon: LucideIcon; tone: Tone; size?: number; className?: string }) {
  return <Icon size={size} className={`${className} is-${tone}`} aria-hidden="true" />;
}

function WeekSkeleton({ from }: { from: string }) {
  return <>
    <div className="cal-skel-chips" aria-hidden="true"><span /><span /><span /></div>
    {SKELETON.map(([first, second], index) => {
      const day = shiftDay(from, index);
      return (
        <Fragment key={day}>
          <div className="cal-skel-head"><span>{WEEKDAY_SHORT[index].toUpperCase()}</span><span className="cal-skel-head__date">{shortDate(day)}</span></div>
          <div className="cal-skel-card" aria-hidden="true"><span style={{ width: first }} /><span style={{ width: second }} /></div>
        </Fragment>
      );
    })}
  </>;
}

function ChipLine({ chip }: { chip: Chip }) {
  return (
    <span className="cal-chip" title={chip.tip}>
      <Ink icon={chip.icon} tone={chip.tone} size={14} /><span>{chip.n}</span><span className="cal-chip__word">{chip.word}</span>
    </span>
  );
}

/** Why busy time is missing: Google isn't connected, or it is and its busy times are turned off for the day's picks. */
function NoCalendar({ missing, className }: { missing: 'off' | 'not_connected'; className: string }) {
  const route = settingsRoute(missing === 'off' ? 'features' : 'google');
  return (
    <div className={className}>
      {missing === 'off' ? "Your calendar's busy times are turned off, so busy time isn't shown." : "Google Calendar isn't connected, so busy time isn't shown."}{' '}
      <a href={route} onClick={event => { event.preventDefault(); window.location.hash = route; }}>Settings</a>
    </div>
  );
}

/** Whether the user's calendar is turned on and read, or why not when the page should say so once. */
function calendarState(data: CalendarData): { used: boolean; missing: 'off' | 'not_connected' | null } {
  const states = Object.values(data.busy).map(day => day.state);
  return { used: states.includes('used'), missing: states.includes('not_connected') ? 'not_connected' : states.includes('off') ? 'off' : null };
}

/**
 * Today's open picks, and those the user closed here, with the time each takes, placed into the free time when the calendar is read. A pick
 * closed earlier is shown where it belongs instead: done under what was finished, kept for tomorrow on tomorrow.
 */
function todayPicks(data: CalendarData, used: boolean): Placed[] {
  if (data.agenda === null || data.agenda.day !== data.today) return [];
  const picks = planPicks(data.agenda).filter(item => item.status === 'open' || data.closedHere.has(item.ref));
  return used ? placePicks(picks, busyBlocks(data.busy[data.today])) : picks.map(item => ({ item, s: null, e: null }));
}

type TrackBlock = { left: string; width: string; pick: boolean; tip: string };

function trackBlocks(busy: Block[], picks: Placed[]): TrackBlock[] {
  const blocks = busy.map(block => ({ left: trackAt(block.s), width: `${(block.e - block.s) / (DAY_END - DAY_START) * 100}%`, pick: false,
    tip: `${hourText(block.s)}–${hourText(block.e)} · Busy` }));
  picks.forEach(({ item, s, e }) => {
    if (s !== null && e !== null && item.status !== 'tomorrow' && item.status !== 'less') {
      blocks.push({ left: trackAt(s), width: `${(e - s) / (DAY_END - DAY_START) * 100}%`, pick: true, tip: `${hourText(s)}–${hourText(e)} · ${item.title}` });
    }
  });
  return blocks;
}

function Track({ blocks, height, hours, className }: { blocks: TrackBlock[]; height: 'today' | 'coming' | 'day'; hours: number; className: string }) {
  const labels: number[] = [];
  for (let hour = DAY_START; hour <= DAY_END; hour += hours) labels.push(hour);
  return (
    <div className={className}>
      <div className={`cal-track is-${height}`}>
        {blocks.map(block => <div key={`${block.left}:${block.tip}`} className={`cal-track__block${block.pick ? ' is-pick' : ''}`} title={block.tip}
          style={{ left: block.left, width: block.width }} />)}
      </div>
      {height !== 'coming' && (
        <div className={`cal-hours${height === 'day' ? ' is-day' : ''}`}>
          {labels.map(hour => <span key={hour} style={{ left: trackAt(hour), transform: `translateX(${hour === DAY_START ? '0' : hour === DAY_END ? '-100%' : '-50%'})` }}>{hour}</span>)}
        </div>
      )}
    </div>
  );
}

/** Where a finished row opens: its pull request, issue, task or work item; a lesson opens nothing. */
function finishedTarget(row: CalendarFinishedDto): AgendaTargetDto | null {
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

const pickRef = (item: AgendaItemDto): string => item.target.repo !== null && item.target.number !== null ? `${item.target.repo}#${item.target.number}` : '';

function WeekView({ from, data, onOpenDay }: { from: string; data: CalendarData; onOpenDay: (day: string) => void }) {
  const { used, missing } = calendarState(data);
  const days = [0, 1, 2, 3, 4, 5, 6].map(index => shiftDay(from, index));
  const past = days.filter(day => daysAfter(day, data.today) <= 0).flatMap(day => data.days.get(day)?.finished ?? []);
  const placed = days.includes(data.today) ? todayPicks(data, used) : [];
  return <>
    <div className="cal-summary">
      {chips(past).map(chip => <ChipLine key={chip.key} chip={chip} />)}
      {weekAreas([...data.days.values()], data.today).map(area => (
        <span key={area.area} className="cal-area" title={`+${area.added.toLocaleString('en-US')} effort`}>
          <Target size={12} className="cal-ink is-dim" aria-hidden="true" />{area.name}
        </span>
      ))}
    </div>
    {missing !== null && <NoCalendar missing={missing} className="cal-nocal" />}
    {days.map(day => {
      const after = daysAfter(day, data.today);
      const isToday = after === 0;
      const coming = after > 0;
      const finished = coming ? [] : data.days.get(day)?.finished ?? [];
      const dated = coming ? data.dated.get(day) ?? [] : [];
      const busy = used ? busyBlocks(data.busy[day]) : [];
      const hasTrack = used && (isToday || (coming && busy.length > 0));
      const picks = isToday ? placed.filter(pick => pick.item.status === 'open').sort((a, b) => (a.s ?? DAY_END) - (b.s ?? DAY_END)) : [];
      const rows: ReactNode[] = coming
        ? dated.slice(0, 4).map((each, index) => <WeekRow key={`d${index}`} kind={each.kind} verb={datedVerb(each)} title={each.title} subject={each.subject} time=""
          first={index === 0 && !hasTrack} onOpen={() => onOpenDay(day)} />)
        : finished.slice(0, 4).map((row, index) => <WeekRow key={`f${index}`} kind={row.kind} verb={KINDS[row.kind].verb} title={row.title} subject={row.subject}
          time={clock12(row.at)} first={index === 0 && !hasTrack && picks.length === 0} onOpen={() => onOpenDay(day)} />);
      const total = coming ? dated.length : finished.length;
      const hasCard = hasTrack || picks.length > 0 || rows.length > 0;
      return (
        <section key={day} aria-label={`${dayLabel(day, data.today)} ${shortDate(day)}`}>
          <button type="button" className="cal-dayhead" onClick={() => onOpenDay(day)}>
            <span className={`cal-dayhead__label${isToday ? ' is-today' : ''}`}>{dayLabel(day, data.today)}</span>
            <span className="cal-dayhead__date">{shortDate(day)}</span>
            {!coming && finished.length > 0 && <span className="cal-dayhead__count">{finished.length}</span>}
          </button>
          {!hasCard && <div className="cal-dayempty">{coming ? 'Nothing dated' : 'Nothing finished'}</div>}
          {hasCard && (
            <div className="cal-card">
              {hasTrack && <Track blocks={trackBlocks(busy, isToday ? placed : [])} height={isToday ? 'today' : 'coming'} hours={3} className="cal-weektrack" />}
              {picks.map(({ item, s }) => (
                <div key={item.ref} className="cal-pickrow" onClick={() => onOpenDay(day)}>
                  <Target size={16} className="cal-ink is-blue" aria-hidden="true" />
                  <span className="cal-pickrow__lead">{used && s !== null ? hourText(s) : 'Pick'}</span>
                  <span className="cal-pickrow__title">{item.title}</span>
                  <span className="cal-pickrow__ref">{refShort(pickRef(item))}</span>
                </div>
              ))}
              {rows}
              {total > 4 && <button type="button" className="cal-more" onClick={() => onOpenDay(day)}>+{total - 4} more</button>}
            </div>
          )}
        </section>
      );
    })}
  </>;
}

function WeekRow({ kind, verb, title, subject, time, first, onOpen }: {
  kind: keyof typeof KINDS; verb: string; title: string; subject: string | null; time: string; first: boolean; onOpen: () => void;
}) {
  const { icon, tone } = KINDS[kind];
  return (
    <div className={`cal-weekrow${first ? ' is-first' : ''}`} title={verb} onClick={onOpen}>
      <Ink icon={icon} tone={tone} />
      <span className="cal-weekrow__text">
        {verb !== '' && <><span className="cal-verb">{verb}</span>{' '}</>}<span className="cal-name">{title}</span>{' '}<span className="cal-ref">{refShort(subject)}</span>
      </span>
      <span className="cal-time">{time}</span>
    </div>
  );
}

function SectionHead({ label, count, children }: { label: string; count?: string; children?: ReactNode }) {
  return (
    <div className={`cal-section${children === undefined ? '' : ' is-wrap'}`}>
      <span className="cal-section__label">{label}</span>
      {count !== undefined && count !== '' && <span className="cal-section__count">{count}</span>}
      {children}
    </div>
  );
}

/** "you" for the viewer's own change, the login for anyone else's. */
const whoName = (login: string, viewer: string | null): string => viewer !== null && login.toLowerCase() === viewer.toLowerCase() ? 'you' : login;

function Who({ login, viewer }: { login: string; viewer: string | null }) {
  return <><Avatar login={login} size={16} className="cal-avatar" /><span>{whoName(login, viewer)}</span></>;
}

function DetailRow({ icon, tone, verb, title, subject, time, first, tip, meta, onOpen }: {
  icon: LucideIcon; tone: Tone; verb: string; title: string; subject: string | null; time: string; first: boolean; tip?: string; meta: ReactNode[]; onOpen?: () => void;
}) {
  return (
    <div className={`cal-detail${first ? ' is-first' : ''}`} title={tip} onClick={onOpen}>
      <Ink icon={icon} tone={tone} className="cal-ink cal-detail__icon" />
      <div className="cal-detail__main">
        <div className="cal-detail__title">
          {verb !== '' && <><span className="cal-verb">{verb}</span>{' '}</>}<span className="cal-name">{title}</span>{' '}<span className="cal-ref">{refShort(subject)}</span>
        </div>
        {meta.length > 0 && <div className="cal-detail__meta">{meta}</div>}
      </div>
      <span className="cal-detail__time">{time}</span>
    </div>
  );
}

const REVIEW_KINDS = new Set<CalendarFinishedDto['kind']>(['approved', 'changes', 'reviewed']);

function finishedMeta(row: CalendarFinishedDto, viewer: string | null): ReactNode[] {
  const meta: ReactNode[] = [];
  if (row.author !== null) meta.push(<Who key="who" login={row.author} viewer={viewer} />);
  if (row.repository !== null && row.kind !== 'finished') {
    if (row.author !== null) meta.push(<span key="s1" className="cal-sep">·</span>);
    meta.push(<span key="repo" className="cal-where">{row.repository}</span>);
  }
  if (row.agent !== null) meta.push(<span key="s2" className="cal-sep">·</span>, <span key="agent">{row.minutes === null ? row.agent : `${row.agent} · ${row.minutes} min`}</span>);
  const sized = (row.additions ?? 0) + (row.deletions ?? 0) > 0;
  if (sized || row.changedLines !== null) {
    if (meta.length > 0) meta.push(<span key="s3" className="cal-sep">·</span>);
    if (sized) meta.push(<span key="add" className="cal-add">+{(row.additions ?? 0).toLocaleString('en-US')}</span>,
      <span key="del" className="cal-del">−{(row.deletions ?? 0).toLocaleString('en-US')}</span>);
    else meta.push(<span key="lines" className="cal-lines">{(row.changedLines ?? 0).toLocaleString('en-US')} lines</span>);
  }
  return meta;
}

const STATUS_TEXT: Partial<Record<AgendaItemDto['status'], string>> = { done: 'Done', tomorrow: 'Moved to tomorrow', less: 'You’ll see fewer like this' };

function PlanPick({ item, viewer, onMark, onStart }: { item: AgendaItemDto; viewer: string | null } & Pick<BodyProps, 'onMark' | 'onStart'>) {
  const open = item.status === 'open';
  const key = pickKey(item.target, 'global', item.where);
  const step = usePickStep(item, key, openTarget, onStart);
  const opensPull = item.target.kind === 'PULL' && step.opens && !step.opensReview && step.action !== 'reply';
  const Primary = opensPull ? ArrowUpRight : step.icon;
  return (
    <div className={`cal-plan__pick${open ? '' : ' is-closed'}`}>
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
          <button type="button" className="cal-secondary" onClick={() => onMark(item.ref, 'DONE')}><Check size={14} aria-hidden="true" />Done</button>
          <button type="button" className="cal-plan__later" onClick={() => onMark(item.ref, 'TOMORROW')}>Tomorrow</button>
          <button type="button" className="cal-plan__less" onClick={() => onMark(item.ref, 'LESS')}>Less like this</button>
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

function DayView({ day, data, onMark, onStart }: { day: string; data: CalendarData } & Pick<BodyProps, 'onMark' | 'onStart'>) {
  const { used, missing } = calendarState(data);
  const after = daysAfter(day, data.today);
  const isToday = after === 0;
  const coming = after > 0;
  const past = after < 0;
  const read = data.days.get(day);
  const old = read?.old ?? false;
  const busy = used ? busyBlocks(data.busy[day]) : [];
  const placed = isToday ? todayPicks(data, used) : [];
  const finished = bySize(read?.finished ?? []);
  const dated = coming ? data.dated.get(day) ?? [] : [];
  const events = past && !old ? read?.events ?? [] : [];
  const recap = past && !old ? read?.recap ?? null : null;
  const segments = isToday ? (used ? planSegments(placed, busy) : placed.map(pick => ({ type: 'pick' as const, s: null, e: null, item: pick.item }))) : [];
  return <>
    {old && <div className="cal-oldnote">Older than 90 days: only finished work with its size, and lessons, are kept.</div>}
    {missing !== null && !past && <NoCalendar missing={missing} className="cal-oldnote" />}
    {used && (isToday || (coming && busy.length > 0)) && <>
      <div className="cal-section"><span className="cal-section__label">{isToday ? 'TODAY' : 'BUSY'}</span><span className="cal-section__count">9:00 – 18:00</span></div>
      <div className="cal-trackcard"><Track blocks={trackBlocks(busy, placed)} height="day" hours={1} className="cal-daytrack" /></div>
    </>}
    {isToday && <>
      <SectionHead label="PICKS" count={String(placed.length)} />
      <div className="cal-card">
        {segments.map((segment, index) => (
          <div key={segment.type === 'pick' ? segment.item.ref : `${segment.type}${segment.s}`}
            className={`cal-plan${segment.type === 'pick' ? ' is-pick' : ''}${index === 0 ? ' is-first' : ''}${used ? '' : ' is-untimed'}`}>
            {used && <span className="cal-plan__time">{segment.s !== null && segment.e !== null ? `${hourText(segment.s)}–${hourText(segment.e)}` : ''}</span>}
            <div className="cal-plan__main">
              {segment.type === 'busy' && <div className="cal-plan__busy" title="Busy">Busy</div>}
              {segment.type === 'free' && <div className="cal-plan__free">Free · {duration(segment.e - segment.s)}</div>}
              {segment.type === 'pick' && <PlanPick item={segment.item} viewer={data.viewer} onMark={onMark} onStart={onStart} />}
            </div>
          </div>
        ))}
      </div>
    </>}
    {coming && <>
      <SectionHead label="DATED" count={dated.length > 0 ? String(dated.length) : ''} />
      {dated.length === 0 ? <div className="cal-empty">Nothing dated</div> : (
        <div className="cal-card">
          {dated.map((each, index) => (
            <DetailRow key={`${each.kind}:${each.subject ?? each.title}`} icon={KINDS[each.kind].icon} tone={KINDS[each.kind].tone} verb={datedVerb(each)} title={each.title}
              subject={each.subject} time="" first={index === 0} meta={datedMeta(each, data.viewer)}
              onOpen={() => { const target = datedTarget(each); if (target !== null) openTarget(target); }} />
          ))}
        </div>
      )}
    </>}
    {!coming && <>
      <SectionHead label={isToday ? 'FINISHED SO FAR' : 'FINISHED'} count={finished.length > 0 ? String(finished.length) : ''}>
        {chips(finished).map(chip => (
          <span key={chip.key} className="cal-badge" title={chip.tip}><Ink icon={chip.icon} tone={chip.tone} size={12} />{chip.n}</span>
        ))}
      </SectionHead>
      {finished.length === 0 ? <div className="cal-empty">Nothing finished</div> : (
        <div className="cal-card">
          {finished.map((row, index) => {
            const target = finishedTarget(row);
            return (
              <DetailRow key={`${row.kind}:${row.subject ?? row.title}:${index}`} icon={KINDS[row.kind].icon} tone={KINDS[row.kind].tone} verb={KINDS[row.kind].verb}
                title={row.title} subject={row.kind === 'finished' ? null : row.subject} time={clock12(row.at)} first={index === 0}
                tip={KINDS[row.kind].verb + (REVIEW_KINDS.has(row.kind) && row.author !== null ? ` · ${row.author}’s PR` : '')} meta={finishedMeta(row, data.viewer)}
                onOpen={target === null ? undefined : () => openTarget(target)} />
            );
          })}
        </div>
      )}
    </>}
    {events.length > 0 && <>
      <SectionHead label="ON MY WORK" count={String(events.length)} />
      <div className="cal-card">
        {events.map((event, index) => (
          <DetailRow key={`${event.kind}:${event.actor}:${event.subject}`} icon={EVENTS[event.kind].icon} tone={EVENTS[event.kind].tone} verb={EVENTS[event.kind].verb}
            title={event.title} subject={event.subject} time={clock12(event.at)} first={index === 0}
            meta={[<Who key="who" login={event.actor} viewer={data.viewer} />, <span key="s" className="cal-sep">·</span>, <span key="repo">{event.repository}</span>]}
            onOpen={() => openTarget(eventTarget(event))} />
        ))}
      </div>
    </>}
    {recap !== null && <>
      <SectionHead label="RECAP" />
      <div className="cal-card">
        {recap.grew.length > 0 && (
          <div className="cal-recap">
            <span className="cal-recap__label">Grew</span>
            <div className="cal-recap__areas">
              {recap.grew.map(area => (
                <span key={area.area} className="cal-recap__area">
                  <Target size={12} className="cal-ink is-dim" aria-hidden="true" /><span className="cal-recap__name">{areaFolder(area.area)}</span>
                  <span className="cal-add">+{area.added.toLocaleString('en-US')}</span>
                </span>
              ))}
            </div>
          </div>
        )}
        {recap.lesson !== null && (
          <div className={`cal-recap is-lesson${recap.grew.length > 0 ? ' is-ruled' : ''}`}>
            <span className="cal-recap__label">Lesson drafted</span>
            <span className="cal-recap__lesson">{recap.lesson}</span>
          </div>
        )}
        {recap.worth !== null && (
          <div className="cal-recap is-worth is-ruled">
            <span className="cal-recap__label">Worth it?</span>
            <span className="cal-recap__worth">{recap.worth ? <ThumbsUp size={14} aria-hidden="true" /> : <ThumbsDown size={14} aria-hidden="true" />}{recap.worth ? 'Yes' : 'Not really'}</span>
          </div>
        )}
      </div>
    </>}
  </>;
}

function datedMeta(dated: Dated, viewer: string | null): ReactNode[] {
  const meta: ReactNode[] = [];
  if (dated.author !== null) meta.push(<Who key="who" login={dated.author} viewer={viewer} />, <span key="s" className="cal-sep">·</span>);
  if (dated.repository !== null) meta.push(<span key="repo" className="cal-where">{dated.repository}</span>);
  return meta;
}

function datedTarget(dated: Dated): AgendaTargetDto | null {
  if (dated.target !== null) return dated.target;
  if (dated.subject === null || !dated.subject.includes('#')) return null;
  const hash = dated.subject.lastIndexOf('#');
  return { kind: 'PULL', workspaceId: null, repo: dated.subject.slice(0, hash), number: Number(dated.subject.slice(hash + 1)), id: null, connectionId: null, cloudId: null };
}

function MonthView({ cursor, from, data, selected, reports, onOpenReport, onSelect, onOpenDay }: {
  cursor: string; from: string; data: CalendarData; selected: string | null; reports: WeeklyReportMarkDto[]; onOpenReport: (week: string) => void;
  onSelect: (day: string) => void; onOpenDay: (day: string) => void;
}) {
  const saved = new Set(reports.filter(mark => !mark.drafting).map(mark => mark.week));
  const { used } = calendarState(data);
  const cells: string[] = [];
  for (let day = from; cells.length < 42 && (sameMonth(day, cursor) || daysAfter(day, cursor) < 0 || weekday(day) !== 0); day = shiftDay(day, 1)) cells.push(day);
  const inMonth = cells.filter(day => sameMonth(day, cursor));
  const monthFinished = inMonth.filter(day => daysAfter(day, data.today) <= 0).flatMap(day => data.days.get(day)?.finished ?? []);
  const shown = selected !== null && sameMonth(selected, cursor) ? selected : sameMonth(data.today, cursor) ? data.today : inMonth[0];
  return <>
    <div className="cal-monthchips">{chips(monthFinished).map(chip => <ChipLine key={chip.key} chip={chip} />)}</div>
    <div className="cal-month">
      <div className="cal-month__grid">
        <div className="cal-month__heads">{WEEKDAY_SHORT.map(name => <span key={name}>{name.toUpperCase()}</span>)}<span /></div>
        <div className="cal-month__cells">
          {cells.map((day, index) => {
            const after = daysAfter(day, data.today);
            const coming = after > 0;
            const count = coming ? 0 : data.days.get(day)?.finished.length ?? 0;
            const dated = coming ? data.dated.get(day)?.length ?? 0 : 0;
            const level = shade(count);
            const ring = day === shown ? 'is-selected' : after === 0 ? 'is-today' : coming ? 'is-coming' : '';
            const monday = cells[index - 6];
            return (
              <Fragment key={day}>
                <button type="button" className={`cal-cell is-h${coming ? 'c' : level} ${ring}${sameMonth(day, cursor) ? '' : ' is-outside'}`}
                  title={`${weekdayDate(day)}${coming ? (dated > 0 ? ` · ${dated} dated` : '') : ` · ${count} finished`}`} onClick={() => onSelect(day)}>
                  {Number(day.slice(8))}
                  {dated > 0 && <span className="cal-cell__dot" />}
                </button>
                {/* Each week ends with its saved report, when it has one. */}
                {index % 7 === 6 && (saved.has(monday)
                  ? <button type="button" className="cal-month__report" title={`Report saved · Week of ${viewTitle('week', monday)}`} aria-label={`Open the report of ${viewTitle('week', monday)}`}
                    onClick={() => onOpenReport(monday)}><FileText size={14} aria-hidden="true" /></button>
                  : <span />)}
              </Fragment>
            );
          })}
        </div>
        <div className="cal-legend">
          <span className="cal-legend__less">Less</span>
          {[0, 1, 2, 3, 4].map(level => <span key={level} className={`cal-legend__swatch is-h${level}`} />)}
          <span className="cal-legend__more">More finished</span>
          <span className="cal-legend__dot" />
          <span>Something dated</span>
          <span className="cal-legend__report"><FileText size={12} aria-hidden="true" />Report saved</span>
        </div>
      </div>
      <Peek day={shown} data={data} used={used} onOpen={() => onOpenDay(shown)} />
    </div>
  </>;
}

function Peek({ day, data, used, onOpen }: { day: string; data: CalendarData; used: boolean; onOpen: () => void }) {
  const after = daysAfter(day, data.today);
  const coming = after > 0;
  const finished = bySize(data.days.get(day)?.finished ?? []);
  const dated = data.dated.get(day) ?? [];
  const busy = used && after >= 0 ? data.busy[day]?.busy ?? [] : [];
  const hours = busyBlocks(used && after >= 0 ? data.busy[day] : undefined).reduce((sum, block) => sum + block.e - block.s, 0);
  const rows = coming
    ? dated.map(each => ({ kind: each.kind, title: `${datedVerb(each)} · ${each.title}`, subject: each.subject }))
    : finished.map(row => ({ kind: row.kind, title: (KINDS[row.kind].verb !== '' && row.kind !== 'approved' && row.kind !== 'reviewed' ? `${KINDS[row.kind].verb} · ` : '') + row.title,
      subject: row.subject }));
  const count = rows.length;
  return (
    <div className="cal-peek">
      <div className="cal-peek__head">
        <span className="cal-peek__label">{peekLabel(day, data.today)}</span>
        <span className="cal-peek__date">{shortDate(day)}</span>
        {count > 0 && <span className="cal-peek__count">{count}</span>}
      </div>
      {!coming && finished.length > 0 && (
        <div className="cal-peek__chips">
          {chips(finished).map(chip => (
            <span key={chip.key} className="cal-peek__chip" title={chip.tip}><Ink icon={chip.icon} tone={chip.tone} size={14} /><span>{chip.n}</span><span className="cal-chip__word">{chip.word}</span></span>
          ))}
        </div>
      )}
      {busy.length > 0 && <div className="cal-peek__busy">Busy {duration(hours)} · {busy.length} {busy.length > 1 ? 'meetings' : 'meeting'}</div>}
      {count === 0 && <div className="cal-peek__empty">{coming ? 'Nothing dated' : 'Nothing finished'}</div>}
      {rows.slice(0, 6).map((row, index) => (
        <div key={`${row.kind}:${row.subject ?? ''}:${index}`} className="cal-peek__row" title={row.title}>
          <Ink icon={KINDS[row.kind].icon} tone={KINDS[row.kind].tone} size={14} />
          <span className="cal-peek__title">{row.title}</span>
          <span className="cal-peek__ref">{refShort(row.subject)}</span>
        </div>
      ))}
      {count > 6 && <div className="cal-peek__more">+{count - 6} more</div>}
      <button type="button" className="cal-peek__open" onClick={onOpen}>Open day<ArrowRight size={14} aria-hidden="true" /></button>
    </div>
  );
}
