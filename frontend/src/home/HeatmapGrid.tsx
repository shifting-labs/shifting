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
import { useState, type MouseEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import type { HeatmapDay } from './calendar';

const CELL = 12;
const GAP = 2;
const STRIDE = CELL + GAP;
const ROW_PAD = 18;
const COL_PAD = 28;
const MONTH_LABELS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** Each source keeps its own hue so a glance tells which card is in front; level 0 is shared. */
export type HeatmapTone = 'github' | 'gitlab';

export function levelColor(tone: HeatmapTone, level: number): string {
  return level === 0 ? 'var(--heatmap-0)' : tone === 'github' ? `var(--heatmap-${level})` : `var(--heatmap-${tone}-${level})`;
}

/** "contribution" or "contributions", for the count beside it. */
export function contributions(count: number): string {
  return `contribution${count === 1 ? '' : 's'}`;
}

/** Pretty-prints an ISO yyyy-MM-dd as "Mon, Jan 1, 2026". */
export function formatHeatmapDate(iso: string): string {
  return new Date(iso + 'T00:00:00').toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric', year: 'numeric' });
}

type Props = {
  weeks: HeatmapDay[][];
  tone: HeatmapTone;
  total: number;
  /** Hidden while another layer, such as a day's popover, owns the cursor. */
  suppressTip?: boolean;
  status?: ReactNode;
  onCellClick?: (day: HeatmapDay, event: MouseEvent<SVGRectElement>) => void;
};

/**
 * A year of days as an inline SVG grid with month and weekday labels, an instant hover tooltip, and a Less→More legend. The viewBox
 * and percentage width keep it crisp at any zoom.
 */
export default function HeatmapGrid({ weeks, tone, total, suppressTip = false, status, onCellClick }: Props) {
  const totalLabel = `${total.toLocaleString()} ${contributions(total)} in the last year`;
  // clientX/Y pair with position:fixed so the tip needs no mapping from SVG coordinates.
  const [hover, setHover] = useState<{ day: HeatmapDay; clientX: number; clientY: number } | null>(null);
  const gridWidth = weeks.length * STRIDE - GAP;
  const totalWidth = COL_PAD + gridWidth;
  const totalHeight = ROW_PAD + 7 * STRIDE - GAP;

  // Label the first column of each month, unless it would crowd the previous label.
  const monthMarkers: { weekIndex: number; label: string }[] = [];
  let lastMonth = -1;
  weeks.forEach((week, weekIndex) => {
    const firstDay = week[0];
    if (!firstDay) return;
    const month = new Date(firstDay.date + 'T00:00:00').getMonth();
    if (month === lastMonth) return;
    const prev = monthMarkers[monthMarkers.length - 1];
    if (!prev || weekIndex - prev.weekIndex >= 3) {
      monthMarkers.push({ weekIndex, label: MONTH_LABELS[month] });
      lastMonth = month;
    }
  });

  return (
    <div className="home-heatmap">
      {status}
      <svg
        className="home-heatmap__svg"
        role="img"
        aria-label={totalLabel}
        viewBox={`0 0 ${totalWidth} ${totalHeight}`}
        preserveAspectRatio="xMinYMin meet"
      >
        {monthMarkers.map(m => (
          <text key={`month-${m.weekIndex}`} x={COL_PAD + m.weekIndex * STRIDE} y={ROW_PAD - 6} className="home-heatmap__month">{m.label}</text>
        ))}
        {(['Mon', 'Wed', 'Fri'] as const).map((label, i) => (
          <text key={`dow-${label}`} x={COL_PAD - 6} y={ROW_PAD + (i * 2 + 1) * STRIDE + CELL - 3} textAnchor="end" className="home-heatmap__dow">{label}</text>
        ))}
        {weeks.map((week, weekIndex) => week.map(day => (
          <rect
            key={`${weekIndex}-${day.date}`}
            x={COL_PAD + weekIndex * STRIDE}
            y={ROW_PAD + new Date(day.date + 'T00:00:00').getDay() * STRIDE}
            width={CELL}
            height={CELL}
            rx={2}
            ry={2}
            fill={levelColor(tone, day.level)}
            className={day.count > 0 ? 'home-heatmap__cell home-heatmap__cell--has-commits' : 'home-heatmap__cell'}
            onMouseEnter={e => setHover({ day, clientX: e.clientX, clientY: e.clientY })}
            onMouseMove={e => setHover({ day, clientX: e.clientX, clientY: e.clientY })}
            onMouseLeave={() => setHover(null)}
            onClick={e => {
              setHover(null);
              onCellClick?.(day, e);
            }}
          >
            {/* Screen readers, and a fallback when the tooltip misses an event. */}
            <title>{`${day.count} ${contributions(day.count)} on ${day.date}`}</title>
          </rect>
        )))}
      </svg>

      {/* Portaled out of the card: .home-card:hover's transform would otherwise contain position:fixed. */}
      {hover && !suppressTip && createPortal(
        <div className="home-heatmap__tip" style={{ left: hover.clientX + 10, top: hover.clientY - 40 }} role="tooltip">
          <strong className="home-heatmap__tip-count">{hover.day.count}</strong> {contributions(hover.day.count)}
          <span className="home-heatmap__tip-date">{formatHeatmapDate(hover.day.date)}</span>
        </div>,
        document.body,
      )}

      <div className="home-heatmap__footer">
        <span className="home-heatmap__total">{totalLabel}</span>
        <span className="home-heatmap__legend" aria-hidden="true">
          <span className="home-heatmap__legend-label">Less</span>
          {[0, 1, 2, 3, 4].map(level => (
            <span key={level} className="home-heatmap__legend-swatch" style={{ background: levelColor(tone, level) }} />
          ))}
          <span className="home-heatmap__legend-label">More</span>
        </span>
      </div>
    </div>
  );
}
