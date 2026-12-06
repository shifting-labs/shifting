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
import { Fragment, useState } from 'react';
import type { TokenUsageDto } from '../types';

const SERIES = ['var(--series-1)', 'var(--series-2)', 'var(--series-3)'];
const OTHER = 'var(--chart-2)';
// Dot diameters in px; the punchcard's hour columns are at least the largest one wide in the popover.
const SMALLEST_DOT = 3;
const LARGEST_DOT = 14;

export function seriesColor(index: number, named: number): string {
  return index < named ? SERIES[index] : OTHER;
}

export function tokenCount(count: number): string {
  return new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 }).format(count);
}

export function hourName(hour: number): string {
  return new Date(2000, 0, 1, hour).toLocaleTimeString([], { hour: 'numeric' });
}

function dayName(date: string, today: boolean): string {
  if (today) return 'Today';
  const [year, month, day] = date.split('-').map(Number);
  return new Date(year, month - 1, day).toLocaleDateString([], { weekday: 'short' });
}

/** A dot per hour of the last seven days; its area grows with the tokens used in that hour. */
export function Punchcard({ hours }: { hours: TokenUsageDto['hours'] }) {
  const [hover, setHover] = useState<{ day: number; hour: number } | null>(null);
  const largest = Math.max(1, ...hours.flatMap(row => row.tokens));
  const say = (day: number, hour: number) => `${dayName(hours[day].date, day === hours.length - 1)}, ${hourName(hour)}: ${tokenCount(hours[day].tokens[hour])} tokens`;
  return <div className="usage-punch" role="img" aria-label="Tokens per hour over the last 7 days">
    {hours.map((row, day) => <Fragment key={row.date}>
      <span>{dayName(row.date, day === hours.length - 1)}</span>
      {row.tokens.map((count, hour) => {
        const size = count === 0 ? 0 : Math.round(Math.sqrt(count / largest) * (LARGEST_DOT - SMALLEST_DOT) + SMALLEST_DOT);
        return <span key={hour} className={`usage-pc${hover?.day === day && hover.hour === hour ? ' is-on' : ''}`}
          onMouseEnter={() => setHover({ day, hour })} onMouseLeave={() => setHover(null)}>
          <i style={{ width: size }} />
        </span>;
      })}
    </Fragment>)}
    <span />
    {Array.from({ length: 24 }, (_, hour) => <span key={hour} className="usage-hx">{hour % 6 === 0 ? hourName(hour) : ''}</span>)}
    {hover !== null && <div className="usage-tip" style={{
      left: `clamp(0px, calc(40px + (100% - 40px) * ${(hover.hour + 0.5) / 24} - 90px), calc(100% - 180px))`,
      top: (hover.day + 1) * 18 + 4,
    }}>{say(hover.day, hover.hour)}</div>}
  </div>;
}

/** 100 squares, one per percent of the span's tokens, filled model by model. */
export function ModelSquares({ names, totals }: { names: string[]; totals: number[] }) {
  const sum = totals.reduce((total, count) => total + count, 0);
  const exact = totals.map(count => sum === 0 ? 0 : count / sum * 100);
  const counts = exact.map(Math.floor);
  // Largest remainders take the leftover squares, so the 100 always add up.
  exact.map((value, index) => [value - Math.floor(value), index] as const).sort((a, b) => b[0] - a[0])
    .slice(0, sum === 0 ? 0 : 100 - counts.reduce((total, count) => total + count, 0)).forEach(([, index]) => counts[index]++);
  const label = (index: number) => index < names.length ? names[index] : 'Other';
  return <>
    <div className="usage-squares" role="img" aria-label={`Tokens by model: ${totals.map((_, index) => `${label(index)} ${counts[index]}%`).join(', ')}`}>
      {counts.flatMap((count, index) => Array.from({ length: count }, (_, square) =>
        <span key={`${index}-${square}`} style={{ background: seriesColor(index, names.length) }} title={`${label(index)}: ${counts[index]}%`} />))}
    </div>
    <div className="usage-models">
      {totals.map((count, index) => count > 0 && <div key={label(index)} className="usage-mrow">
        <span className="usage-dot" style={{ background: seriesColor(index, names.length) }} />
        <span className="usage-cut">{label(index)}</span>
        <span className="usage-muted">{counts[index]}% · {tokenCount(count)}</span>
      </div>)}
    </div>
  </>;
}
