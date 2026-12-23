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
import { ListChecks, Map as MapIcon, Sprout, ThumbsDown, ThumbsUp, Users, type LucideIcon } from 'lucide-react';
import CopyLinkButton from '@shifting/ui/CopyLinkButton';
import { plural } from '@shifting/ui/displayText';
import { IconButton } from '../cards/Card';
import type { AgendaItemDto, PlanGroupDto, RecapDayDto } from '../types';
import { LEVEL_NAMES, LessonRow } from './DoneCard';
import { standupText } from './done';
import { areaFolder } from './today';
import type { WorkItem } from './work';

type Gained = { icon: LucideIcon; text: string; under: string };

/** What the day's picks added: the parts now known, the pieces done, who got a review, and each area that reached a level. */
export function gainedToday(groups: PlanGroupDto[], picks: AgendaItemDto[], day: RecapDayDto | null): Gained[] {
  return [
    ...groups.flatMap(group => {
      const fresh = group.parts.filter(part => part.fresh);
      if (group.aim) return fresh.map(part => ({ icon: MapIcon, text: `${part.name} is now a part you know`, under: group.title }));
      return fresh.length === 0 ? [] : [{ icon: ListChecks, text: `${group.parts.filter(part => part.level > 0).length} of ${plural(group.parts.length, 'piece')} done`, under: group.title }];
    }),
    // One marked done by hand may have no review behind it.
    ...picks.filter(item => item.status === 'done' && !item.byYou && item.doneText === 'Review submitted' && item.author != null)
      .map(item => ({ icon: Users, text: `${item.author} has your review`, under: item.title })),
    ...(day?.grew ?? []).filter(area => area.levelChanged).map(area => ({ icon: Sprout, text: `You reached ${LEVEL_NAMES[area.level]}`, under: areaFolder(area.area) })),
  ];
}

/** What likely leads tomorrow: what the user set aside until then, then what comes next in the longer work. */
export function likelyTomorrow(groups: PlanGroupDto[], picks: AgendaItemDto[]): { title: string; under: string | null }[] {
  return [
    ...picks.filter(item => item.status === 'tomorrow').map(item => ({ title: item.title, under: groups.find(group => group.picks.includes(item.ref))?.title ?? null })),
    ...groups.flatMap(group => group.next === null ? [] : [{ title: group.next, under: group.title }]),
  ].slice(0, 2);
}

/**
 * Today once every pick is handled: how far the longer work moved, what the day gave, the lesson drafted from it, and what likely comes
 * tomorrow; then the day as stand-up notes and "Worth it?", optional and on this Mac.
 */
export function FinishedDay({ groups, picks, day, work, onRate, onLesson }: {
  groups: PlanGroupDto[];
  picks: AgendaItemDto[];
  /** What finished today, picks or not; null while nothing has. */
  day: RecapDayDto | null;
  /** My work, for the stand-up notes' work in progress. */
  work: WorkItem[];
  onRate: (worth: boolean | null) => void;
  onLesson: () => void;
}) {
  const gained = gainedToday(groups, picks, day);
  const next = likelyTomorrow(groups, picks);
  const aims = groups.filter(group => group.aim);
  const moved = aims.filter(group => group.parts.some(part => part.fresh)).length;
  const standup = async (of: string) => standupText(of, of, (await window.bridge.fetchDone(of, of)).items, work);
  const rate = (worth: boolean) => onRate(day?.worth === worth ? null : worth);
  return <>
    <div className="home-today__top" role="status">
      <h2 className="home-today__title">{picks.some(item => item.status === 'done') ? 'That was today’s plan' : 'Nothing left for today'}</h2>
      {moved > 0 && <p className="home-today__moved">{aims.length === 1 ? 'Your aim moved.' : `${moved} of your ${aims.length} aims moved.`}</p>}
    </div>
    {gained.length > 0 && <section>
      <div className="home-today__label"><h3>What you gained</h3></div>
      <ul className="home-today__gains">{gained.map(({ icon: Icon, text, under }) => <li key={`${text}:${under}`}><Icon size={16} aria-hidden="true" /><span>{text}<small>{under}</small></span></li>)}</ul>
    </section>}
    {day?.lesson != null && day.lesson.state !== 'discarded' && <section>
      <div className="home-today__label"><h3>A lesson from today</h3></div>
      <LessonRow lesson={day.lesson} onChanged={onLesson} />
    </section>}
    {next.length > 0 && <section>
      <div className="home-today__label"><h3>Likely tomorrow</h3></div>
      <ul className="home-today__gains is-plain">{next.map(({ title, under }) => <li key={`${title}:${under}`}><span>{title}{under !== null && <small>{under}</small>}</span></li>)}</ul>
    </section>}
    {day !== null && <footer className="home-today__foot">
      <CopyLinkButton label="stand-up" showLabel value={() => standup(day.day)} />
      <span className="upfront__spacer" />
      <span className="home-today__moved" title="Optional and private: was today's work worth it?">Worth it?</span>
      <IconButton label="Worth it" pressed={day.worth === true} tone={day.worth === true ? 'selected' : undefined} onClick={() => rate(true)}><ThumbsUp size={14} aria-hidden="true" /></IconButton>
      <IconButton label="Not worth it" pressed={day.worth === false} tone={day.worth === false ? 'selected' : undefined} onClick={() => rate(false)}><ThumbsDown size={14} aria-hidden="true" /></IconButton>
    </footer>}
  </>;
}
