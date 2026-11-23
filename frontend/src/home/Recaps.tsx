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
import { useEffect, useState } from 'react';
import {
  AlarmClock, CalendarRange, Check, CheckCheck, FileText, GitMerge, Lightbulb, Link2, Sparkles, Sprout, Sunset, ThumbsDown, ThumbsUp, Undo2, UserRoundCheck,
  type LucideIcon,
} from 'lucide-react';
import { weekStart } from '../calendar/model';
import { openWeekReport, reportButton } from '../calendar/report';
import { Spinner } from '../calendar/ReportSheet';
import CopyLinkButton from '@bytequay/ui/CopyLinkButton';
import { LevelRings } from '../assistant/Lately';
import { StoryButton, storyOf } from '../artifacts/StoryButton';
import { IconButton } from '../cards/Card';
import type { AgendaItemDto, AgendaTargetDto, RecapDayDto, RecapLineDto, RecapWeekDto, StoryLinkDto, WeeklyReportMarkDto } from '../types';
import { AreaBar, EffortTicks, LEVEL_NAMES, LessonRow, areaGrowthTip, effortTip, showsAsCard, subjectOf } from './DoneCard';
import { ACTION_ICONS, ACTION_LABELS, KeyButton } from './TodayList';
import { standupText } from './done';
import { areaFolder, areaNames, dayText, pickKey, shortDay, shortKey, subjectNumber } from './today';
import type { TodayAgenda } from './useTodayAgenda';
import type { WorkItem } from './work';
import '../css/recap.css';

/** A recap names at most this many finished items. */
const LINES = 5;
/** The bar of a day's finished item is full at the most effort one item can have. */
const MAX_EFFORT = 14;

const KINDS: Record<RecapLineDto['kind'], { icon: LucideIcon; name: string; label: string; tip: string }> = {
  shipped: { icon: GitMerge, name: 'Shipped', label: 'shipped', tip: 'Your change merged' },
  unblocked: { icon: UserRoundCheck, name: 'Unblocked', label: 'unblocked', tip: 'Someone could go on: their pull request merged after your review, or an agent after your answer' },
  learned: { icon: Lightbulb, name: 'Learned', label: 'learned', tip: 'A lesson kept, or a first step in an area' },
  closed: { icon: CheckCheck, name: 'Closed', label: 'closed', tip: 'A task, work item or issue finished' },
};

const MILESTONES: Record<string, string> = {
  'first-gain': 'First step', 'first-merge': 'First merge', contributor: 'Contributor', regular: 'Regular', 'go-to': 'Go-to', 'unblocked-10': '10 unblocked',
  'unblocked-50': '50 unblocked', asked: 'Asked here', story: 'Story',
};

const LEVEL_MILESTONES: Record<string, RecapWeekDto['areas'][number]['level']> = { contributor: 'contributor', regular: 'regular', 'go-to': 'go_to' };

const pickShortKey = (item: AgendaItemDto) => shortKey(pickKey(item.target, 'global', item.where));

function lineTip(line: RecapLineDto): string {
  const effort = line.facts === null || line.kind === 'learned' || line.kind === 'closed' ? `Effort ${line.effort} of 14`
    : effortTip({ kind: line.kind === 'shipped' ? 'shipped' : 'review', effort: line.effort, lines: line.facts.changedLines, rounds: line.facts.rounds,
      repairs: line.facts.repairs, daysOpen: line.facts.daysOpen });
  const key = subjectNumber(line.subject);
  return `${KINDS[line.kind].name}: ${line.title}${key === '' ? '' : ` (${key})`} · ${effort}`;
}

/** What each mark of a recap means, once, so the lines need no sentences; the week's `bars` show how each kind's bar is drawn. */
function GainsKey({ bars = false }: { bars?: boolean }) {
  const effort = 'One point per unit of effort, 1 to 14, from size, review rounds, days open and a first change in an area. Only finished work counts.';
  return (
    <div className="pick-key" role="list" aria-label="Key for gains">
      <span role="listitem" className="pick-key__item" title={bars ? `Each bar is one finished item, as long as its effort. ${effort}` : effort}>
        {bars
          ? <span className="recap-key-blocks" aria-hidden="true"><span className="recap-block" /><span className="recap-block" /></span>
          : <EffortTicks effort={5} title="Effort" />}
        Effort
      </span>
      {(Object.keys(KINDS) as RecapLineDto['kind'][]).map(kind => {
        const { icon: Icon, name, tip } = KINDS[kind];
        return (
          <span key={kind} role="listitem" className="pick-key__item" title={tip}>
            <Icon size={13} className={`recap-kind is-${kind}`} aria-hidden="true" />
            {bars && <span className={`recap-block recap-key-block is-${kind}`} aria-hidden="true" />}
            {name}
          </span>
        );
      })}
      {!bars && <>
        <span role="listitem" className="pick-key__item" title="An area grew; its level may have changed">
          <Sprout size={13} className="recap-kind is-grown" aria-hidden="true" />Strengthened
        </span>
        <span role="listitem" className="pick-key__item" title="Area bar: effort before (light) and what this work added (bright)">
          <span className="recap-key-bar" aria-hidden="true"><span /><span /></span>Effort added
        </span>
      </>}
    </div>
  );
}

/** The section head a recap stands under, as Today's own: its label, the date and the Key. */
function RecapHead({ label, date, on, onToggle }: { label: string; date: string; on: boolean; onToggle: () => void }) {
  return (
    <div className="today-head">
      <span className="today-head__label"><span className="today-head__title">{label}</span></span>
      <span className="today-head__date">{date}</span>
      <span className="today-head__spacer" />
      <span className="today-head__facts"><KeyButton on={on} onToggle={onToggle} /></span>
    </div>
  );
}

/**
 * The day's recap: what finished, the hardest first, what it gained and which areas grew, then each pick still open with one click to
 * carry them all to tomorrow, and the day as stand-up notes. "Worth it?" is optional and stays on this Mac.
 */
export function DayRecap({ day, today, work, onRate, onOpen, stories = {} }: {
  day: RecapDayDto;
  today: TodayAgenda;
  /** My work, for the stand-up notes' work in progress. */
  work: WorkItem[];
  onRate: (worth: boolean | null) => void;
  onOpen: (target: AgendaTargetDto) => void;
  /** The story each finished item is told in, by its subject in lower case. */
  stories?: Record<string, StoryLinkDto>;
}) {
  const [key, setKey] = useState(false);
  const [kept, setKept] = useState<string[]>([]);
  const items = today.agenda?.items ?? [];
  const open = items.filter(item => item.status === 'open' || item.status === 'tomorrow');
  const waiting = open.filter(item => item.status === 'open');
  const of = (kind: RecapLineDto['kind']) => day.finished.filter(line => line.kind === kind);
  const levels = day.grew.filter(area => area.levelChanged);
  const tallies = [
    ...(Object.keys(KINDS) as RecapLineDto['kind'][]).map(kind => ({
      kind: kind as string, icon: KINDS[kind].icon, label: KINDS[kind].label, count: of(kind).length,
      tip: of(kind).map(line => `${KINDS[kind].name}: ${line.title}`).join('\n'),
    })),
    { kind: 'grown', icon: Sprout, label: levels.length === 1 ? 'level' : 'levels', count: levels.length,
      tip: levels.map(area => `${areaFolder(area.area)} reached ${LEVEL_NAMES[area.level]}`).join('\n') },
  ].filter(tally => tally.count > 0);
  const keep = () => {
    setKept(waiting.map(item => item.ref));
    waiting.forEach(item => today.mark(item.ref, 'TOMORROW'));
  };
  const undo = () => {
    kept.forEach(ref => today.mark(ref, null));
    setKept([]);
  };
  const standup = async () => standupText(day.day, day.day, (await window.bridge.fetchDone(day.day, day.day)).items, work);
  const rating = (worth: boolean) => day.worth === worth ? null : worth;
  // While its change's done card is fresh, the draft sits there; after that, here.
  const lesson = day.lesson !== null && !items.some(item => subjectOf(item) === day.lesson?.subject && showsAsCard(item, Date.now())) ? day.lesson : null;

  return (
    <section className="today recap" aria-label="Day recap">
      <RecapHead label="Today" date={`${dayText(day.day)} · recap`} on={key} onToggle={() => setKey(value => !value)} />
      {key && <GainsKey />}
      <div className="recap-card">
        <div className="recap-card__head">
          <Sunset size={14} className="recap-card__icon" aria-hidden="true" />
          <span className="recap-card__title">{dayText(day.day)}</span>
          <span className="assistant-spacer" />
          <span className="recap-card__ask" title="Optional and private: was today's work worth it?">Worth it?</span>
          <IconButton label="Worth it" pressed={day.worth === true} tone={day.worth === true ? 'selected' : undefined} onClick={() => onRate(rating(true))}>
            <ThumbsUp size={14} aria-hidden="true" />
          </IconButton>
          <IconButton label="Not worth it" pressed={day.worth === false} tone={day.worth === false ? 'selected' : undefined} onClick={() => onRate(rating(false))}>
            <ThumbsDown size={14} aria-hidden="true" />
          </IconButton>
        </div>
        <div className="recap-card__grid">
          <div className="recap-column">
            <span className="recap-label">Finished · hardest first</span>
            {day.finished.slice(0, LINES).map(line => {
              const Icon = KINDS[line.kind].icon;
              const story = storyOf(stories, line.subject);
              return (
                <div key={`${line.kind}:${line.subject}`} className="recap-finished" title={lineTip(line)}>
                  <Icon size={14} className={`recap-kind is-${line.kind}`} aria-hidden="true" />
                  <span className="recap-finished__title">{line.title}</span>
                  <span className="recap-finished__key">{subjectNumber(line.subject)}</span>
                  <span className="recap-finished__effort">
                    <span className="recap-finished__track"><span style={{ width: `${Math.min(100, line.effort / MAX_EFFORT * 100)}%` }} /></span>
                    <span className="recap-finished__number">{line.effort}</span>
                  </span>
                  {story !== undefined && <StoryButton story={story} iconOnly />}
                </div>
              );
            })}
          </div>
          <div className="recap-column">
            <span className="recap-label">Gained</span>
            <div className="recap-tallies">
              {tallies.map(({ kind, icon: Icon, label, count, tip }) => (
                <span key={kind} className="recap-tally" title={tip}><Icon size={13} className={`recap-kind is-${kind}`} aria-hidden="true" /><span className="recap-tally__n">{count}</span>{label}</span>
              ))}
            </div>
            {day.grew.map(area => {
              const grown = { key: area.area, before: area.before, added: area.after - area.before, level: area.level, levelChanged: area.levelChanged };
              return <div key={area.area} className="recap-grew" title={areaGrowthTip(grown)}><AreaBar area={grown} /></div>;
            })}
          </div>
        </div>
        {lesson !== null && (
          <div className="recap-draft">
            <span className="recap-label">Lesson</span>
            <LessonRow lesson={lesson} onChanged={today.reload} />
          </div>
        )}
        {open.length > 0 && (
          <div className="recap-open">
            <span className="recap-label">Still open</span>
            {open.map(item => {
              const Icon = ACTION_ICONS[item.action];
              return (
                <div key={item.ref} className="recap-line" title={`${ACTION_LABELS[item.action]}: ${item.title}`}>
                  <Icon size={14} className={`recap-line__icon is-${item.reason}`} aria-hidden="true" />
                  <span className="recap-line__lead">{ACTION_LABELS[item.action]}</span>
                  <button type="button" className="recap-line__title" onClick={() => onOpen(item.target)}>{item.title}</button>
                  <span className="recap-line__key">{pickShortKey(item)}</span>
                  {item.status === 'tomorrow' && <AlarmClock size={13} className="recap-line__kept" aria-label="Kept for tomorrow" />}
                </div>
              );
            })}
          </div>
        )}
        <div className="recap-actions">
          {waiting.length > 0 && (
            <button type="button" className="assistant-button is-primary" title="Carry these to tomorrow's picks" onClick={keep}>
              <AlarmClock size={13} aria-hidden="true" />Keep for tomorrow
            </button>
          )}
          {waiting.length === 0 && kept.length > 0 && <>
            <span className="recap-kept"><Check size={13} aria-hidden="true" />Kept for tomorrow</span>
            <button type="button" className="assistant-text-button" title="Put them back on today's picks" onClick={undo}><Undo2 size={12} aria-hidden="true" />Undo</button>
          </>}
          <span className="recap-copy"><CopyLinkButton label="stand-up" showLabel value={standup} /></span>
        </div>
      </div>
    </section>
  );
}

/** "9–13 Nov", or "30 Oct – 3 Nov" across months. */
/** The week's report from its look-back: written for it now, or opened in the Calendar beside its week. */
function WeekReportButton({ week }: { week: string }) {
  const [mark, setMark] = useState<{ week: string; value: WeeklyReportMarkDto | undefined } | null>(null);
  const [writing, setWriting] = useState(false);
  const known = mark?.week === week ? mark.value : undefined;
  const drafting = known?.drafting ?? false;
  useEffect(() => {
    let live = true;
    const read = () => void Promise.resolve().then(() => window.bridge.getWeeklyReportMarks(week, week)).then(marks => { if (live) setMark({ week, value: marks[0] }); },
      () => undefined);
    read();
    // While the Assistant writes it, Writing… turns into Report once it is done.
    const timer = drafting ? window.setInterval(read, 2000) : undefined;
    return () => {
      live = false;
      window.clearInterval(timer);
    };
  }, [week, drafting]);
  const button = reportButton(writing ? { week, drafting: true } : known);
  const open = () => {
    if (known !== undefined) {
      openWeekReport(week);
      return;
    }
    setWriting(true);
    window.bridge.writeWeeklyReport(week).then(() => openWeekReport(week), () => setWriting(false));
  };
  return (
    <button type="button" className="recap-report" title={button.title} disabled={writing} onClick={open}>
      {button.busy ? <Spinner /> : button.icon === 'sparkles' ? <Sparkles size={13} aria-hidden="true" /> : <FileText size={13} aria-hidden="true" />}
      {button.label}
    </button>
  );
}

function rangeText(from: string, to: string): string {
  const [start, end] = [dayText(from).split(' '), dayText(to).split(' ')];
  return start[2] === end[2] ? `${start[1]}–${end[1]} ${end[2]}` : `${start[1]} ${start[2]} – ${end[1]} ${end[2]}`;
}

/**
 * The week's look-back on its first day with a list: last week's finished and closed work by area, each item a block as wide as its
 * effort, the levels and firsts reached, and one kept lesson that touches work still open.
 */
export function WeekRecap({ week, items, onOpen, soFar = false, stories = {} }: {
  week: RecapWeekDto;
  items: AgendaItemDto[];
  onOpen: (target: AgendaTargetDto) => void;
  /** This week so far, rather than last week looked back on. */
  soFar?: boolean;
  /** The story each finished item is told in, by its subject in lower case. */
  stories?: Record<string, StoryLinkDto>;
}) {
  const [key, setKey] = useState(false);
  const total = (area: RecapWeekDto['areas'][number]) => area.finished.reduce((sum, line) => sum + line.effort, 0);
  const most = Math.max(1, ...week.areas.map(total));
  const stats = [
    { kind: 'shipped', icon: GitMerge, count: week.shipped, tip: `${week.shipped} shipped` },
    { kind: 'unblocked', icon: UserRoundCheck, count: week.unblocked, tip: `${week.unblocked} ${week.unblocked === 1 ? 'review' : 'reviews'} merged` },
    { kind: 'closed', icon: CheckCheck, count: week.closed, tip: `${week.closed} closed` },
  ].filter(stat => stat.count > 0);
  const touched = week.lesson === null ? undefined : items.find(item => item.ref === week.lesson?.ref);
  const named = areaNames([...week.areas.map(area => area.area), ...week.milestones.map(milestone => milestone.area)]);

  return (
    <section className="today recap" aria-label={soFar ? 'This week' : 'Week look-back'}>
      <RecapHead label="Week" date={soFar ? 'so far' : 'first look'} on={key} onToggle={() => setKey(value => !value)} />
      {key && <GainsKey bars />}
      <div className="recap-card">
        <div className="recap-card__head">
          <CalendarRange size={14} className="recap-card__icon" aria-hidden="true" />
          <span className="recap-card__title">{soFar ? 'This week' : 'Last week'} · {rangeText(week.from, week.to)}</span>
          <span className="assistant-spacer" />
          {stats.map(({ kind, icon: Icon, count, tip }) => (
            <span key={kind} className="recap-stat" title={tip}><Icon size={13} className={`recap-kind is-${kind}`} aria-hidden="true" />{count}</span>
          ))}
          <span className="recap-card__divider" />
          <WeekReportButton week={weekStart(week.from)} />
        </div>
        <div className="recap-card__grid">
          <div className="recap-column">
            <span className="recap-label">Finished by area</span>
            {week.areas.map(area => (
              <div key={area.area} className="recap-area" title={`${named(area.area)}: ${area.finished.length} finished, effort ${total(area)}`}>
                <LevelRings level={area.level} />
                <span className="recap-area__path">{named(area.area)}</span>
                <span className="recap-area__total">{total(area)}</span>
                <span className="recap-area__track">
                  <span className="recap-area__blocks" style={{ width: `${total(area) / most * 100}%` }}>
                    {area.finished.map(line => (
                      <span key={`${line.kind}:${line.subject}`} className={`recap-block is-${line.kind}`} style={{ flexGrow: line.effort }}
                        title={`${line.title}${subjectNumber(line.subject) === '' ? '' : ` ${subjectNumber(line.subject)}`} · ${line.kind === 'unblocked' ? 'review merged' : line.kind} · effort ${line.effort}`} />
                    ))}
                  </span>
                </span>
              </div>
            ))}
          </div>
          {(week.milestones.length > 0 || touched !== undefined) && (
            <div className="recap-column">
              {week.milestones.length > 0 && <span className="recap-label">Levels and milestones</span>}
              {week.milestones.map(milestone => {
                const level = LEVEL_MILESTONES[milestone.kind];
                const name = MILESTONES[milestone.kind] ?? milestone.kind;
                const story = storyOf(stories, milestone.subject);
                return (
                  <div key={`${milestone.kind}:${milestone.area}`} className="recap-milestone" title={`${named(milestone.area)}: ${name} on ${shortDay(milestone.at)}`}>
                    <span className="recap-milestone__mark">{level === undefined ? <span className="recap-diamond" /> : <LevelRings level={level} />}</span>
                    <span className="recap-milestone__name">{name}</span>
                    <span className="recap-milestone__area">{named(milestone.area)}</span>
                    <span className="recap-milestone__date">{shortDay(milestone.at)}</span>
                    {story !== undefined && <StoryButton story={story} iconOnly />}
                  </div>
                );
              })}
              {week.lesson !== null && touched !== undefined && <>
                <span className="recap-label recap-label--spaced">Lesson for open work</span>
                <div className="recap-lesson" title="An earlier lesson that touches work still open">
                  <Lightbulb size={14} className="recap-kind is-learned recap-lesson__icon" aria-hidden="true" />
                  <span className="recap-lesson__body">
                    <span className="recap-lesson__text">{week.lesson.text}</span>
                    <span className="recap-lesson__meta">
                      <span>kept {shortDay(week.lesson.at)}</span>
                      <button type="button" className="recap-lesson__touch" title={`Touches open work: ${pickShortKey(touched)} ${touched.title}`} onClick={() => onOpen(touched.target)}>
                        <Link2 size={12} aria-hidden="true" />{pickShortKey(touched)}
                      </button>
                    </span>
                  </span>
                </div>
              </>}
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
