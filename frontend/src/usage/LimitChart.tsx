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
import { RotateCcw, TriangleAlert } from 'lucide-react';
import type { ProviderUsageWindowDto } from '../types';
import { duration, forecast, resetLabel } from './forecast';

// The plot's own units; the SVG stretches to the cell, and its strokes keep their width.
const W = 200;
const H = 60;
const y = (percent: number) => H - 2 - Math.min(100, percent) / 100 * (H - 4);

/** One limit across its span: use so far, the even pace, and where the rate so far leads by the reset. */
export function LimitChart({ window, now, stale }: { window: ProviderUsageWindowDto; now: number; stale: boolean }) {
  const result = forecast(window, now, stale);
  const used = Math.round(result.used);
  const reset = window.resetsAt === null ? NaN : Date.parse(window.resetsAt);
  const top = <div className="usage-bu-top"><span title={window.label}>{window.label}</span><span className="usage-used">{used}% used</span></div>;
  // The reset time is an icon and a span; the sentence is on hover, so the verdict keeps its room.
  const foot = <div className="usage-bu-foot">
    <span className={`usage-verdict ${result.tone}`}>{result.tone !== '' && <TriangleAlert size={14} aria-hidden="true" />}{result.verdict}</span>
    {reset > now && <span className="usage-reset" title={resetLabel(window.resetsAt, now)}><RotateCcw size={12} aria-hidden="true" />{duration(reset - now)}</span>}
  </div>;
  const say = `${window.label}: ${used}% used. ${result.verdict === '' ? '' : `${result.verdict}. `}${resetLabel(window.resetsAt, now)}.`;
  const span = result.span;
  if (span === null) {
    return <div className="usage-bu" title={say}>{top}{foot}</div>;
  }
  const x = (time: number) => (time - span.start) / (span.reset - span.start) * W;
  const points = window.readings.map(reading => [Date.parse(reading.at), reading.usedPercent] as const)
    .filter(([at]) => at > span.start && at < now)
    .concat([[now, result.used]]);
  const line = `M0 ${y(0)}` + points.map(([at, percent]) => `L${x(at).toFixed(1)} ${y(percent).toFixed(1)}`).join('');
  const nowX = x(now);
  const lead = result.outAt !== null ? `L${x(result.outAt).toFixed(1)} ${y(100)}` : result.end !== null ? `L${W} ${y(result.end).toFixed(1)}` : '';
  const outFrom = result.used >= 100 ? now : result.outAt;
  return <div className="usage-bu" title={say}>
    {top}
    <div className="usage-bu-plot" aria-hidden="true">
      <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none">
        <rect className="usage-bu-future" x={nowX} y={0} width={W - nowX} height={H} />
        <path className="usage-bu-ceil" d={`M0 2H${W}`} />
        <path className="usage-bu-pace" d={`M0 ${H - 2}L${W} 2`} />
        <path className="usage-bu-used" d={line} />
        {lead !== '' && <path className={`usage-bu-lead ${result.tone}`} d={`M${nowX.toFixed(1)} ${y(result.used).toFixed(1)}${lead}`} />}
        {outFrom !== null && <path className={`usage-bu-out ${result.tone}`} d={`M${x(outFrom).toFixed(1)} ${y(100)}H${W}`} />}
      </svg>
      <span className="usage-bu-now" style={{ left: `${nowX / W * 100}%`, top: `${y(result.used) / H * 100}%` }} />
      {outFrom !== null && <span className={`usage-bu-hit ${result.tone}`} style={{ left: `${x(outFrom) / W * 100}%`, top: `${y(100) / H * 100}%` }} />}
    </div>
    {foot}
  </div>;
}

