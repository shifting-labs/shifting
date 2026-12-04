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
import { CalendarRange, Compass } from 'lucide-react';
import { Medal, MEDALS } from '../assistant/Medal';
import { useGrowth } from '../assistant/useGrowth';
import type { AgendaTargetDto, RecapDto, RecapWeekDto } from '../types';
import { CardHead } from './HomeCard';
import { useCardAsk } from './askInCard';
import { areaNames } from './today';
import type { TodayAgenda } from './useTodayAgenda';

const AREAS = 5;
/** The newest medals the card shows; the rest are in Growth. */
const MEDALS_SHOWN = 2;
/** The milestones that are levels, as the week's recap names them. */
const LEVELS: Record<string, string> = { contributor: 'Contributor', regular: 'Regular', 'go-to': 'Go-to' };

/** Each area's share of the week's finished effort, the largest first, in whole percents. */
export function areaShares(week: Pick<RecapWeekDto, 'areas'>): { area: string; percent: number }[] {
  const efforts = week.areas.map(each => ({ area: each.area, effort: each.finished.reduce((sum, line) => sum + line.effort, 0) }));
  const total = efforts.reduce((sum, each) => sum + each.effort, 0);
  return total === 0 ? [] : efforts.map(each => ({ area: each.area, percent: Math.round(each.effort * 100 / total) }))
    .filter(each => each.percent > 0).sort((left, right) => right.percent - left.percent);
}

/** The card's line: where most of the week's work went, and a level reached there this week. */
export function weekSentence(week: RecapWeekDto, name: (area: string) => string): string {
  const [top, second] = areaShares(week);
  if (top === undefined) return 'Nothing finished this week yet.';
  const where = top.percent >= 50 || second === undefined ? `Most of your work went into ${name(top.area)}` : `Your work went into ${name(top.area)} and ${name(second.area)}`;
  const level = week.milestones.find(each => each.area === top.area && LEVELS[each.kind] !== undefined);
  return level === undefined ? `${where}.` : `${where}, and you are now a ${LEVELS[level.kind]} there.`;
}

/** The week's days as the system writes a range, such as "Oct 5 – 9". */
const days = (from: string, to: string) => new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' }).formatRange(new Date(`${from}T12:00:00`), new Date(`${to}T12:00:00`));

/** Week: where the week's work went by area, the newest medals, what to learn next, and the week's report. */
export default function WeekCard({ today, recap, onGrowth, onOpen, onReport }: {
  today: TodayAgenda;
  recap: RecapDto | null;
  onGrowth: () => void;
  onOpen: (target: AgendaTargetDto) => void;
  /** Writes the report of the week starting that Monday, after its hold. */
  onReport: (week: string) => void;
}) {
  const { growth } = useGrowth();
  const ask = useCardAsk({ id: 'week', itemRef: 'week', visible: 'week', agents: [], about: { label: 'This week', tip: 'Where your week’s work went' } });
  const week = recap?.week ?? recap?.thisWeek ?? null;
  const shares = week === null ? [] : areaShares(week).slice(0, AREAS);
  const name = areaNames([...shares.map(each => each.area), ...week?.milestones.map(each => each.area) ?? []]);
  const seen = growth === null ? Infinity : Date.parse(growth.seen);
  const medals = (growth?.medals ?? []).flatMap(({ kind, earned }) => earned.map(each => ({ kind, ...each })))
    .sort((left, right) => Date.parse(right.at) - Date.parse(left.at));
  const next = today.agenda?.items.find(item => item.reason === 'explore' && item.status === 'open');
  return (
    <article className={`home-week${ask.active ? ' is-asking' : ''}`} aria-label="Week">
      <CardHead kind={{ label: 'Week', icon: CalendarRange }} meta={ask.back}
        lead={week !== null && <span className="home-week__when">{days(week.from, week.to)}</span>} />
      <p className="home-week__line">{week === null ? 'Nothing to show for this week yet.' : weekSentence(week, name)}</p>
      {ask.active ? <div className="home-week__talk">{ask.thread}</div> : (
        <div className="home-week__body">
          {shares.length > 0 && (
            <section className="home-week__section" aria-label="Where the week went">
              <h3 className="home-week__label">Where the week went</h3>
              <div className="home-week__shares" role="list" aria-label="Share of your finished work by area">
                {shares.map(each => (
                  <div key={each.area} role="listitem" className="home-week__share" title={`${each.percent}% of what you finished this week was in ${each.area}`}>
                    <span className="home-week__name">{name(each.area)}</span>
                    <span className="home-week__bar" aria-hidden="true"><span style={{ width: `${each.percent}%` }} /></span>
                    <span className="home-week__percent">{each.percent}%</span>
                  </div>
                ))}
              </div>
            </section>
          )}
          {medals.length > 0 && (
            <section className="home-week__section" aria-label="Newest medals">
              <h3 className="home-week__label">Newest medals</h3>
              <div className="home-week__medals" role="list" aria-label="Medals">
                {medals.slice(0, MEDALS_SHOWN).map(each => (
                  <div key={`${each.kind}:${each.area}:${each.at}`} role="listitem" className="home-week__medal"
                    title={`${MEDALS[each.kind].name}: earned in ${name(each.area)} on ${new Date(each.at).toLocaleDateString()}`}>
                    <Medal kind={each.kind} size={36} />
                    <span className="home-week__medal-said">
                      <span className="home-week__medal-name"><span>{MEDALS[each.kind].name}</span>
                        {Date.parse(each.at) > seen && <span className="home-week__new" role="img" aria-label="new" />}</span>
                      <span className="home-week__medal-where">{name(each.area)}</span>
                    </span>
                  </div>
                ))}
              </div>
              {medals.length > MEDALS_SHOWN && (
                <button type="button" className="home-week__more" aria-label={`Show all ${medals.length} medals`} onClick={onGrowth}>{medals.length - MEDALS_SHOWN} more</button>
              )}
            </section>
          )}
          {next !== undefined && (
            <section className="home-week__section" aria-label="Learn next">
              <h3 className="home-week__label">Learn next</h3>
              <div className="home-week__learn">
                <span className="home-head__tile" aria-hidden="true"><Compass size={16} /></span>
                <span className="home-week__learn-said">
                  <button type="button" className="home-week__next" title={`Open ${next.title}`} onClick={() => onOpen(next.target)}>{next.title}</button>
                  {next.why !== '' && <span className="home-week__why">{next.why}</span>}
                </span>
              </div>
            </section>
          )}
        </div>
      )}
      {!ask.active && ask.line}
      {!ask.active && (
        <footer className="home-week__foot">
          {week !== null && <Button size="sm" type="button" onClick={() => onReport(week.from)}>Write weekly report</Button>}
          <Button variant="ghost" size="sm" type="button" title="Every area over time, with all your medals" onClick={onGrowth}>Growth</Button>
        </footer>
      )}
    </article>
  );
}
