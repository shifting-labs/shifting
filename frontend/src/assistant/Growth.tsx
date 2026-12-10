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
import { Fragment, useEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { ArrowLeft, ArrowUpRight, Compass, Info, X } from 'lucide-react';
import { StoryButton, storyOf } from '../artifacts/StoryButton';
import { IconButton } from '../cards/Card';
import { LEVEL_NAMES } from '../home/DoneCard';
import { areaFolder, areaNames, shortDay, subjectNumber } from '../home/today';
import { PickCard, keptIn, openTarget } from '../home/TodayList';
import type { TodayAgenda } from '../home/useTodayAgenda';
import type { AgendaItemDto, AgendaTargetDto, GrowthAreaDto, GrowthDto, LatelyAreaDto, MedalEarnedDto, MedalKind } from '../types';
import { LevelRings, TRENDS } from './Lately';
import { MEDALS, Medal, medalHue } from './Medal';
import { newMedals, useGrowth } from './useGrowth';
import { useLately } from './useLately';
import '../css/growth.css';
import '../css/recap.css';

type Level = LatelyAreaDto['level'];

const MILESTONES: Record<string, string> = {
  'first-gain': 'First step', 'first-merge': 'First merge', asked: 'Asked here', 'unblocked-10': '10th review', 'unblocked-50': '50th review',
  contributor: 'Contributor', regular: 'Regular', 'go-to': 'Go-to', story: 'Story',
};
const LEVEL_MEDALS: Partial<Record<MedalKind, Level>> = { contrib: 'contributor', regular: 'regular', goto: 'go_to' };
const LEVEL_MILESTONES: Partial<Record<string, Level>> = { contributor: 'contributor', regular: 'regular', 'go-to': 'go_to' };
const WEEK_MS = 7 * 86_400_000;
/** Sparks around the pop-up's medals: where each sits from the middle, in a medal's hue. */
const SPARKS: [number, number, MedalKind][] = [[-150, -70, 'first'], [140, -80, 'merge'], [-120, 62, 'contrib'], [160, 52, 'asked'], [-64, -92, 'regular'],
  [76, 88, 'story'], [-184, 8, 'r50'], [190, -12, 'first']];

// The backend's levels: Contributor at 10, Regular at 40, Go-to at 120 effort over all time once three people asked, which only the
// backend knows, so a week is Go-to only when it gave the area that level.
const levelAt = (effort: number, goTo: boolean): Level => effort >= 120 && goTo ? 'go_to' : effort >= 40 ? 'regular' : effort >= 10 ? 'contributor' : 'new';
const monthOf = (week: string) => new Date(`${week}T00:00`).toLocaleDateString('en-GB', { month: 'short' });
const tint = (kind: MedalKind, percent: number) => `color-mix(in oklab, ${medalHue(kind)} ${percent}%, var(--popover))`;

/** Consecutive weeks grouped by their Monday's month: the axis under the columns. */
function months(weeks: string[]): [string, number][] {
  const out: [string, number][] = [];
  weeks.forEach(week => {
    const label = monthOf(week);
    if (out.length > 0 && out[out.length - 1][0] === label) out[out.length - 1][1]++;
    else out.push([label, 1]);
  });
  return out;
}

/** One column per week: height is effort over all time, color the level it had then, a diamond a milestone that week. */
function Columns({ area, weeks, top, height }: { area: GrowthAreaDto; weeks: string[]; top: number; height: number }) {
  return (
    <div className="growth-columns" style={{ height }}>
      {area.effort.map((effort, index) => {
        const start = Date.parse(`${weeks[index]}T00:00`);
        const marks = area.milestones.filter(mark => Date.parse(mark.at) >= start && Date.parse(mark.at) < start + WEEK_MS);
        // This week's level is the area's own, since Go-to lapses when its asks age out; an earlier week's is Go-to once it reached it.
        const goTo = index === area.effort.length - 1 ? area.level === 'go_to'
          : area.milestones.some(mark => mark.kind === 'go-to' && Date.parse(mark.at) < start + WEEK_MS);
        const level = levelAt(effort, goTo);
        const tip = effort === 0 ? `Week of ${shortDay(weeks[index])}`
          : `${marks.length > 0 ? marks.map(mark => MILESTONES[mark.kind] ?? mark.kind).join(', ') : `Week of ${shortDay(weeks[index])}`} · effort ${effort} · ${LEVEL_NAMES[level]}`;
        return (
          <span key={weeks[index]} className="growth-column" title={tip}>
            {marks.length > 0 && <span className="growth-diamond" />}
            <span className={`growth-bar is-${level}`} style={{ height: effort > 0 ? Math.max(2, Math.round(effort / top * (height - 10))) : 0 }} />
          </span>
        );
      })}
    </div>
  );
}

function Trend({ trend }: { trend: GrowthAreaDto['trend'] }) {
  if (trend === null) return null;
  const { icon: Icon, name } = TRENDS[trend];
  return <Icon size={14} className="growth-trend" aria-label={name} />;
}

function Count({ kind, count }: { kind: MedalKind; count: number }) {
  return count > 1 ? <span className="medal-count" style={{ background: MEDALS[kind].chip, color: MEDALS[kind].ink }}>×{count}</span> : null;
}

/** Each kind earned as a card, the newest first; one opens to say where and when. */
function Medals({ growth, opened, onOpen }: { growth: GrowthDto; opened: MedalKind | null; onOpen: (kind: MedalKind | null) => void }) {
  const seen = Date.parse(growth.seen);
  const open = growth.medals.find(medal => medal.kind === opened);
  const levels = new Map(growth.areas.map(area => [area.key, area.level]));
  return (
    <div className="medals">
      <div className="medals__grid" role="list" aria-label="Medals">
        {growth.medals.map(medal => {
          const latest = medal.earned[medal.earned.length - 1];
          const on = opened === medal.kind;
          return (
            <button key={medal.kind} type="button" role="listitem" className={`medal-card${on ? ' is-open' : ''}`} aria-pressed={on}
              title={`${MEDALS[medal.kind].name}${medal.earned.length > 1 ? ` ×${medal.earned.length}` : ''}: ${medal.earned.map(each => `${areaFolder(each.area)} ${shortDay(each.at)}`).join(', ')}. ${MEDALS[medal.kind].about}`}
              style={{ background: tint(medal.kind, on ? 22 : 12), borderColor: `color-mix(in oklab, ${medalHue(medal.kind)} 40%, var(--border))`, outlineColor: on ? medalHue(medal.kind) : 'transparent' }}
              onClick={() => onOpen(on ? null : medal.kind)}>
              {Date.parse(latest.at) > seen && <span className="medal-card__new">New</span>}
              <Medal kind={medal.kind} size={60} />
              <span className="medal-card__name"><span>{MEDALS[medal.kind].name}</span><Count kind={medal.kind} count={medal.earned.length} /></span>
              <span className="medal-card__latest">{shortDay(latest.at)}</span>
            </button>
          );
        })}
      </div>
      {open !== undefined && (
        <div className="medal-open">
          <div className="medal-open__head" style={{ background: tint(open.kind, 16) }}>
            <Medal kind={open.kind} size={72} />
            <div className="medal-open__text">
              <span className="medal-open__name">{MEDALS[open.kind].name}<Count kind={open.kind} count={open.earned.length} /></span>
              <span className="medal-open__about">{MEDALS[open.kind].about}</span>
            </div>
            <IconButton label="Close" onClick={() => onOpen(null)}><X size={14} aria-hidden="true" /></IconButton>
          </div>
          {[...open.earned].reverse().map(each => {
            const tip = `${MEDALS[open.kind].name} · ${areaFolder(each.area)} · ${shortDay(each.at)}${earnedBy(each) === '' ? '' : ` · ${earnedBy(each)}`}`;
            const row = <>
              <LevelRings level={levels.get(each.area) ?? 'new'} />
              <span className="medal-open__path">{areaFolder(each.area)}</span>
              {each.title !== null && <span className="medal-open__title">{each.title}</span>}
              <span className="medal-open__key">{subjectNumber(each.subject)}</span>
              <span className="medal-open__date">{shortDay(each.at)}</span>
            </>;
            const target = each.target;
            const line = target === null
              ? <div className="medal-open__row" title={tip}>{row}</div>
              : <button type="button" className="medal-open__row is-link" title={`Open ${earnedBy(each)}`} onClick={() => openTarget(target)}>
                {row}
              </button>;
            const story = storyOf(growth.stories, each.subject);
            // The story is a button of its own beside the row, which may be a button too.
            return story === undefined
              ? <Fragment key={`${each.area}:${each.at}`}>{line}</Fragment>
              : <div key={`${each.area}:${each.at}`} className="medal-open__line">{line}<StoryButton story={story} iconOnly /></div>;
          })}
        </div>
      )}
    </div>
  );
}

function GrowthKey() {
  return (
    <div className="pick-key" role="list" aria-label="Key for growth">
      {(Object.keys(LEVEL_NAMES) as Level[]).map(level => (
        <span key={level} role="listitem" className="pick-key__item" title="Column color: the level the area had that week">
          <span className={`growth-bar is-${level} growth-key-swatch`} />{LEVEL_NAMES[level]}
        </span>
      ))}
      <span role="listitem" className="pick-key__item" title="Column height: effort finished in the area over all time, one column per week. It never goes down; a day off loses nothing.">
        <ArrowUpRight size={14} aria-hidden="true" />Height: all-time effort
      </span>
      <span role="listitem" className="pick-key__item" title="A dated milestone: a first, a 10th or 50th review, a level, a story">
        <span className="growth-diamond" />Milestone
      </span>
    </div>
  );
}

/** Every milestone reached, the newest first: a level's rings or a diamond, its name, the area and the day. */
export function MilestoneList({ growth }: { growth: GrowthDto }) {
  const named = areaNames(growth.areas.map(area => area.key));
  const rows = growth.areas.flatMap(area => area.milestones.map(milestone => ({ ...milestone, area: area.key })))
    .sort((left, right) => Date.parse(right.at) - Date.parse(left.at));
  if (rows.length === 0) return null;
  return (
    <div className="milestone-list" role="list" aria-label="Milestones">
      {rows.map(row => {
        const level = LEVEL_MILESTONES[row.kind];
        const name = MILESTONES[row.kind] ?? row.kind;
        return (
          <div key={`${row.kind}:${row.area}`} role="listitem" className="recap-milestone milestone-list__row" title={`${name} · ${named(row.area)} · ${shortDay(row.at)}`}>
            <span className="recap-milestone__mark">{level === undefined ? <span className="recap-diamond" /> : <LevelRings level={level} />}</span>
            <span className="recap-milestone__name">{name}</span>
            <span className="recap-milestone__area">{named(row.area)}</span>
            <span className="recap-milestone__date">{shortDay(row.at)}</span>
          </div>
        );
      })}
    </div>
  );
}

/** Growth in the Assistant: every area over time, the medals earned, and the next area to grow into; a cold start lists its milestones instead. */
export function GrowthBlock({ growth, opened, onOpenMedal, back, onBack, next, since = null }: {
  growth: GrowthDto;
  opened: MedalKind | null;
  onOpenMedal: (kind: MedalKind | null) => void;
  /** Where its back button goes, as it names it. */
  back: string;
  onBack: () => void;
  /** Today's explore pick, as Grow next. */
  next: ReactNode;
  /** A cold start's first action: its milestones take the medals' place, and there is no Grow next. */
  since?: string | null;
}) {
  const [key, setKey] = useState(false);
  const top = Math.max(1, ...growth.areas.map(area => area.mastery));
  const earned = growth.medals.reduce((sum, medal) => sum + medal.earned.length, 0);
  const named = areaNames(growth.areas.map(area => area.key));
  return (
    <section className="today growth" aria-label="Growth">
      <div className="today-head">
        <button type="button" className="today-fact today-fact--button today-fact--icon" aria-label={back} title={back} onClick={onBack}>
          <ArrowLeft size={14} aria-hidden="true" />
        </button>
        <span className="today-head__label"><span className="today-head__title">Growth</span></span>
        {growth.areas.length > 0 && <span className="today-head__date">{since === null ? `since ${monthOf(growth.weeks[0])} · weekly` : `since ${shortDay(since)}`}</span>}
        <span className="today-head__spacer" />
        <span className="today-head__facts">
          <button type="button" className="today-fact today-fact--button" aria-pressed={key} title={key ? 'Hide the key' : 'Show what each color, shape and length means'}
            onClick={() => setKey(value => !value)}>
            <Info size={14} aria-hidden="true" />Key
          </button>
        </span>
      </div>
      {key && <GrowthKey />}
      {growth.areas.length === 0
        ? <p className="growth-empty">Growth starts with your first finished work: a review whose pull request merges, or your own change merging.</p>
        : (
          <div className="growth-card">
            {growth.areas.map(area => (
              <div key={area.key} className={`growth-area${area.trend === 'fading' ? ' is-fading' : ''}`}
                title={`${named(area.key)} · ${LEVEL_NAMES[area.level]}${area.trend === null ? '' : ` · ${TRENDS[area.trend].name.toLowerCase()}`} · effort ${area.mastery} all time`}>
                <div className="growth-area__head">
                  <LevelRings level={area.level} />
                  <span className="growth-area__path">{named(area.key)}</span>
                  <span className="growth-area__level">{LEVEL_NAMES[area.level]}</span>
                  <span className="assistant-spacer" />
                  <Trend trend={area.trend} />
                  <span className="growth-area__total" title="Effort, all time">{area.mastery}</span>
                </div>
                <Columns area={area} weeks={growth.weeks} top={top} height={44} />
              </div>
            ))}
            <div className="growth-months" aria-hidden="true">
              {months(growth.weeks).map(([label, count], index) => <span key={`${label}:${index}`} style={{ flex: `${count} 1 0` }}>{label}</span>)}
            </div>
          </div>
        )}
      {since !== null && growth.areas.some(area => area.milestones.length > 0) && <>
        <div className="today-head">
          <span className="today-head__label"><span className="today-head__title">Milestones</span></span>
        </div>
        <MilestoneList growth={growth} />
      </>}
      {since === null && growth.medals.length > 0 && <>
        <div className="today-head">
          <span className="today-head__label"><span className="today-head__title">Medals</span></span>
          <span className="today-head__date">{earned} earned</span>
        </div>
        <Medals growth={growth} opened={opened} onOpen={onOpenMedal} />
      </>}
      {since === null && next}
    </section>
  );
}

/**
 * Home's Growth card: the busiest areas as small columns, the next area to grow into, and the medals earned. Medals still in flight from
 * the pop-up stay hidden until they land, then bounce once.
 */
export function HomeGrowth({ growth, next, pending, popped, onOpen }: {
  growth: GrowthDto;
  next: AgendaItemDto | undefined;
  pending: MedalKind[];
  popped: MedalKind[];
  onOpen: (medal?: MedalKind) => void;
}) {
  const areas = growth.areas.slice(0, 4);
  const top = Math.max(1, ...areas.map(area => area.mastery));
  const named = areaNames(areas.map(area => area.key));
  const seen = Date.parse(growth.seen);
  const earned = growth.medals.reduce((sum, medal) => sum + medal.earned.length, 0);
  const first = growth.weeks.length > 0 ? monthOf(growth.weeks[0]) : '';
  const last = growth.weeks.length > 0 ? monthOf(growth.weeks[growth.weeks.length - 1]) : '';
  return (
    <section className="home-growth" aria-label="Growth">
      <div className="home-growth__head">
        <span className="home-growth__label">Growth</span>
        <span className="home-growth__meta">{areas.length === 0 ? 'starts with your first finished work' : `since ${first} · weekly`}</span>
        <span className="assistant-spacer" />
        {next?.area != null && (
          <span className="home-growth__next" title={`Grow next: ${areaFolder(next.area)}, ${next.why === '' ? next.title : next.why}`}>
            <Compass size={14} aria-hidden="true" />{areaFolder(next.area)}
          </span>
        )}
        <button type="button" className="home-growth__open" title="Open Growth in the Assistant" onClick={() => onOpen()}>Open<ArrowUpRight size={14} aria-hidden="true" /></button>
      </div>
      {areas.length > 0 && (
        <div className="home-growth__areas" role="list" aria-label="Growth by area">
          {areas.map(area => (
            <div key={area.key} role="listitem" className={`home-growth__area${area.trend === 'fading' ? ' is-fading' : ''}`}
              title={`${named(area.key)} · ${LEVEL_NAMES[area.level]} · effort ${area.mastery} all time`}>
              <div className="home-growth__area-head">
                <LevelRings level={area.level} />
                <span className="home-growth__path">{named(area.key)}</span>
                <Trend trend={area.trend} />
              </div>
              <Columns area={area} weeks={growth.weeks} top={top} height={46} />
              <div className="home-growth__axis"><span>{first}</span><span>{LEVEL_NAMES[area.level]}</span><span>{last}</span></div>
            </div>
          ))}
        </div>
      )}
      {growth.medals.length > 0 && (
        <div className="home-growth__medals">
          <button type="button" className="home-growth__medals-open" title="Open all medals in the Assistant" onClick={() => onOpen()}>
            <span className="home-growth__label">Medals</span><span className="home-growth__meta">{earned}</span>
          </button>
          <div className="home-growth__slots" role="list" aria-label="Medals earned">
            {growth.medals.map(medal => {
              const latest = medal.earned[medal.earned.length - 1];
              const fresh = Date.parse(latest.at) > seen && !pending.includes(medal.kind);
              return (
                <button key={medal.kind} type="button" role="listitem" data-medal-slot={medal.kind}
                  className={`home-growth__slot${pending.includes(medal.kind) ? ' is-pending' : ''}${popped.includes(medal.kind) ? ' is-popped' : ''}`}
                  title={`${MEDALS[medal.kind].name}${medal.earned.length > 1 ? ` ×${medal.earned.length}` : ''} · latest ${shortDay(latest.at)}${fresh ? ' · new' : ''}`}
                  onClick={() => onOpen(medal.kind)}>
                  <Medal kind={medal.kind} size={36} />
                  {medal.earned.length > 1 && <span className="home-growth__count" style={{ background: MEDALS[medal.kind].chip, color: MEDALS[medal.kind].ink }}>×{medal.earned.length}</span>}
                  {fresh && <span className="home-growth__new" aria-label="New" />}
                </button>
              );
            })}
          </div>
        </div>
      )}
    </section>
  );
}

type Flyer = { kind: MedalKind; size: number; left: number; top: number; dx: number; dy: number; scale: number; delay: number };

/** The item that earned a medal, as its key and title, such as "#41 Push down LIKE predicates"; empty when neither is known. */
function earnedBy(earned: MedalEarnedDto): string {
  return [subjectNumber(earned.subject), earned.title ?? ''].filter(part => part !== '').join(' ');
}

/** The medal the pop-up's title is about: the newest level first, else the newest medal. */
function lead(fresh: ReturnType<typeof newMedals>): ReturnType<typeof newMedals>[number] {
  return fresh.find(medal => LEVEL_MEDALS[medal.kind] !== undefined) ?? fresh[0];
}

/** What a new medal says in the pop-up's title. */
function headline(fresh: ReturnType<typeof newMedals>): string {
  const medal = lead(fresh);
  const where = areaFolder(medal.area);
  switch (medal.kind) {
    case 'contrib': case 'regular': case 'goto': return `${where} reached ${MEDALS[medal.kind].name}`;
    case 'story': return `${subjectNumber(medal.subject) || where} keeps its story`;
    case 'first': return `First step in ${where}`;
    case 'merge': return `First merge in ${where}`;
    case 'asked': return `Asked to review in ${where}`;
    default: return `${MEDALS[medal.kind].name} in ${where}`;
  }
}

/** What earned the pop-up's medal, opening it when it opens in the app. */
function Why({ earned, onOpen }: { earned: MedalEarnedDto; onOpen: (target: NonNullable<MedalEarnedDto['target']>) => void }) {
  const by = earnedBy(earned);
  if (by === '') return null;
  const target = earned.target;
  return target === null
    ? <span className="medal-moment__why">Earned by {by}</span>
    : <button type="button" className="medal-moment__why is-link" title={`Open ${by}`} onClick={() => onOpen(target)}>Earned by {by}</button>;
}

/**
 * The moment new medals arrive: a full-window card with turning rays and sparks, until Ack sends each medal flying to its slot on Home's
 * Growth card. With reduced motion nothing turns or flies.
 */
export function useMedalMoment(growth: GrowthDto | null, see: () => Promise<void>, onGrowth: (medal: MedalKind) => void): {
  node: ReactNode;
  pending: MedalKind[];
  popped: MedalKind[];
} {
  const fresh = newMedals(growth);
  const kinds = [...new Set(fresh.map(medal => medal.kind))];
  const [acked, setAcked] = useState(false);
  const [landing, setLanding] = useState<MedalKind[]>([]);
  const [popped, setPopped] = useState<MedalKind[]>([]);
  const [flyers, setFlyers] = useState<Flyer[]>([]);
  const [go, setGo] = useState(false);
  const timers = useRef<number[]>([]);
  useEffect(() => () => timers.current.forEach(timer => window.clearTimeout(timer)), []);
  const open = kinds.length > 0 && !acked;

  const ack = () => {
    const calm = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
    const flights = calm ? [] : kinds.flatMap((kind, index) => {
      const from = document.querySelector(`[data-pop-medal="${kind}"]`)?.getBoundingClientRect();
      const to = document.querySelector(`[data-medal-slot="${kind}"]`)?.getBoundingClientRect();
      if (from === undefined || to === undefined) return [];
      const size = index === 0 ? 96 : 84;
      const box = 84 * size / 80;
      const x = from.left + from.width / 2;
      const y = from.top + from.height / 2;
      return [{ kind, size, left: x - box / 2, top: y - box / 2, dx: to.left + to.width / 2 - x, dy: to.top + to.height / 2 - y, scale: 36 / size, delay: index * 120 }];
    });
    setAcked(true);
    setLanding(kinds);
    setFlyers(flights);
    void see().catch(() => undefined).finally(() => setAcked(false));
    requestAnimationFrame(() => requestAnimationFrame(() => setGo(true)));
    const land = () => {
      setFlyers([]);
      setGo(false);
      setLanding([]);
      setPopped(kinds);
      timers.current.push(window.setTimeout(() => setPopped([]), 240));
    };
    timers.current.push(window.setTimeout(land, flights.length === 0 ? 0 : 700 + 120 * (flights.length - 1) + 40));
  };

  useEffect(() => {
    if (!open) return;
    const escape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.preventDefault();
      event.stopPropagation();
      ack();
    };
    window.addEventListener('keydown', escape, true);
    return () => window.removeEventListener('keydown', escape, true);
  });

  const shown = kinds.slice(0, 3);
  const node = <>
    {open && createPortal(
      <div className="medal-moment" role="presentation">
        <div className="medal-moment__card" role="dialog" aria-modal="true" aria-labelledby="medal-moment-title">
          <div className="medal-moment__stage" style={{ background: tint(shown[0], 22) }}>
            <div className="medal-moment__fx" aria-hidden="true">
              <span className="medal-moment__rays" />
              {SPARKS.map(([x, y, kind], index) => (
                <span key={index} className={`medal-moment__spark${index % 3 === 0 ? ' is-round' : ''}`}
                  style={{ left: `calc(50% + ${x}px)`, top: `calc(50% + ${y}px)`, background: medalHue(kind), animationDelay: `${(index * 0.2) % 1.2}s` }} />
              ))}
              <span className="medal-moment__badge" style={{ background: MEDALS[shown[0]].chip, color: MEDALS[shown[0]].ink }}>
                {kinds.length === 1 ? '1 new medal' : `${kinds.length} new medals`}
              </span>
            </div>
            <div className="medal-moment__medals">
              {shown.map((kind, index) => (
                <span key={kind} data-pop-medal={kind} className="medal-moment__medal" style={{ animationDelay: `${150 + index * 120}ms` }}>
                  <Medal kind={kind} size={index === 0 ? 96 : 84} />
                </span>
              ))}
            </div>
          </div>
          <div className="medal-moment__text">
            <span id="medal-moment-title" className="medal-moment__title">{headline(fresh)}</span>
            <Why earned={lead(fresh)} onOpen={target => { ack(); openTarget(target); }} />
            <div className="medal-moment__chips">
              {kinds.map(kind => {
                const latest = fresh.find(medal => medal.kind === kind);
                return (
                  <span key={kind} className="medal-moment__chip" style={{ background: MEDALS[kind].chip, color: MEDALS[kind].ink }}>
                    {MEDALS[kind].name}<span className="medal-moment__where">{latest === undefined ? '' : kind === 'story' ? subjectNumber(latest.subject) : areaFolder(latest.area)}</span>
                  </span>
                );
              })}
            </div>
          </div>
          <div className="medal-moment__actions">
            <Button variant="outline" size="sm" type="button" onClick={() => { ack(); onGrowth(shown[0]); }}>See in Growth</Button>
            <Button size="sm" type="button" onClick={ack}>Ack</Button>
          </div>
        </div>
      </div>,
      document.body,
    )}
    {flyers.length > 0 && createPortal(
      <>{flyers.map(flyer => (
        <div key={flyer.kind} className="medal-flyer" aria-hidden="true"
          style={{ left: flyer.left, top: flyer.top, transform: go ? `translateX(${flyer.dx}px)` : 'none', transitionDelay: `${flyer.delay}ms` }}>
          <div className="medal-flyer__y" style={{ transform: go ? `translateY(${flyer.dy}px)` : 'none', transitionDelay: `${flyer.delay}ms` }}>
            <div className="medal-flyer__s" style={{ transform: go ? `scale(${flyer.scale})` : 'none', transitionDelay: `${flyer.delay}ms` }}>
              <Medal kind={flyer.kind} size={flyer.size} />
            </div>
          </div>
        </div>
      ))}</>,
      document.body,
    )}
  </>;
  return { node, pending: open ? kinds : landing, popped };
}

/** Grow next names what links today's explore pick to the user's work. */
function growNext(item: AgendaItemDto): { name: string; note: string; tip: string } {
  const at = (link: string) => item.area === null ? link : `${areaFolder(item.area)}, ${link}`;
  switch (item.explore) {
    case 'proposed': return { name: 'Grow next', note: at('suggested from your work'), tip: 'An area suggested from your recent work, where a small item waits' };
    case 'author': return { name: 'Grow next', note: at('by someone you often review'), tip: 'A small item by someone whose changes you often review' };
    case 'faded': return { name: 'Grow next', note: at('an area you worked in'), tip: 'An area you worked in before, where a small item waits' };
    default: return { name: 'Grow next', note: at('a neighboring area'), tip: 'A neighboring area where a small item waits' };
  }
}

/** Growth, read when it opens; today's explore pick is its Grow next. */
export function GrowthPage({ today, medal, onMedal, back, onBack, onShow }: {
  today: TodayAgenda;
  back: string;
  medal: MedalKind | null;
  onMedal: (medal: MedalKind | null) => void;
  onBack: () => void;
  onShow: (target: AgendaTargetDto) => void;
}) {
  const { growth } = useGrowth();
  // A cold start's first action trades the medals for milestones.
  const lately = useLately();
  const since = lately?.cold === true ? lately.since : null;
  if (growth === null) return null;
  const next = today.agenda?.items.find(item => item.reason === 'explore' && item.status === 'open');
  return (
    <GrowthBlock growth={growth} since={since} opened={medal} onOpenMedal={onMedal} back={back} onBack={onBack}
      next={next !== undefined && (
        <PickCard item={next} scope="global" now={Date.now()} focused={false} onOpen={onShow} onMark={today.mark} onStart={today.start}
          label={growNext(next)} lesson={today.agenda === null ? undefined : keptIn(today.agenda, next)} />
      )} />
  );
}
