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
import { CircleCheck, GitPullRequestArrow } from 'lucide-react';
import { openAssistant } from '../assistant/model';
import type { AgendaDto, GrowthDto, LatelyDto } from '../types';
import { closedRatio } from './today';
import { WORK_LANES, type WorkItem } from './work';
import '../css/lately.css';

const SHADES = ['var(--fg-link)', 'color-mix(in srgb, var(--fg-link) 70%, transparent)', 'color-mix(in srgb, var(--fg-link) 45%, transparent)'];

/** The Lately strip: the three largest areas in shades of blue and the rest of the work grey; grey alone before any work. */
export function shareStrip(lately: LatelyDto | null): { flex: number; color: string }[] {
  const top = (lately?.areas ?? []).slice(0, 3).filter(area => area.share > 0);
  const segments = top.map((area, index) => ({ flex: area.share, color: SHADES[index] }));
  const rest = 100 - top.reduce((sum, area) => sum + area.share, 0);
  return rest > 0 || segments.length === 0 ? [...segments, { flex: Math.max(rest, 1), color: 'var(--assistant-line)' }] : segments;
}

/** Reviews waiting on the user among today's open picks. */
export function reviewsWaiting(agenda: AgendaDto | null): number {
  return agenda?.items.filter(item => item.status === 'open' && (item.action === 'review' || item.action === 're_review')).length ?? 0;
}

const GROWTH_BARS = 8;

/**
 * The Growth door's bars: all-time effort over every area at the end of each of the last weeks, drawn from the lowest to the highest of
 * them, so finished work shows as a rise and a quiet stretch as a flat line.
 */
export function growthBars(growth: GrowthDto): number[] {
  const totals = growth.weeks.map((_, week) => growth.areas.reduce((sum, area) => sum + (area.effort[week] ?? 0), 0)).slice(-GROWTH_BARS);
  const low = Math.min(...totals);
  const span = Math.max(1, Math.max(...totals) - low);
  return totals.map(total => 4 + Math.round(8 * (total - low) / span));
}

/**
 * Home's doors into the Assistant: what the user has been doing lately, today's picks, their work and their growth, each as a small picture,
 * some with a count, which opens that view. The week's look-back leads Home itself, so it has no door.
 */
export default function AssistantDoors({ lately, agenda, work, growth }: { lately: LatelyDto | null; agenda: AgendaDto | null; work: WorkItem[]; growth: GrowthDto | null }) {
  const reviews = reviewsWaiting(agenda);
  const picks = (agenda?.items ?? []).filter(item => item.status !== 'fyi');
  const { closed } = closedRatio(picks);
  const lanes = WORK_LANES.filter(lane => work.some(item => item.lane === lane.id));
  return (
    <div className="assistant-doors" role="group" aria-label="Assistant views">
      <button type="button" className="assistant-door" data-door="all" onClick={() => openAssistant({ view: 'all' })}
        title={reviews > 0 ? `Lately: your areas over 14 days; ${reviews} ${reviews === 1 ? 'review waits' : 'reviews wait'} on you` : 'Lately: your areas over 14 days'}>
        <span className="assistant-door__strip" aria-hidden="true">
          {shareStrip(lately).map((segment, index) => <span key={index} style={{ flex: `${segment.flex} 1 0`, background: segment.color }} />)}
        </span>
        Lately
        {reviews > 0 && <span className="assistant-door__count is-reviews"><GitPullRequestArrow size={12} aria-hidden="true" />{reviews}</span>}
      </button>
      {agenda !== null && (picks.length > 0
        ? (
          <button type="button" className="assistant-door" data-door="today" onClick={() => openAssistant({ view: 'today' })}
            title={`Today's picks: ${picks.length - closed} of ${picks.length} still open. Filled: done · outline: open · dashed: set aside`}>
            <span className="assistant-door__squares" aria-hidden="true">{picks.map(item => <span key={item.ref} className={`is-${item.status}`} />)}</span>
            Today<span className="assistant-door__count">{closed}/{picks.length}</span>
          </button>
        )
        : (
          <button type="button" className="assistant-door" data-door="today" title="Nothing picked today" onClick={() => openAssistant({ view: 'today' })}>
            <CircleCheck size={13} className="assistant-door__done" aria-hidden="true" />All caught up
          </button>
        ))}
      {work.length > 0 && (
        <button type="button" className="assistant-door" data-door="mywork" onClick={() => openAssistant({ view: 'mywork' })}
          title={`${lanes.map(lane => lane.name).join(' · ')} · open in the Assistant`}>
          <span className="assistant-door__dots" aria-hidden="true">{lanes.map(lane => <span key={lane.id} className={`mw-dot is-${lane.id}`} />)}</span>
          My work<span className="assistant-door__count">{work.length}</span>
        </button>
      )}
      {growth !== null && (
        <button type="button" className="assistant-door" data-door="growth" onClick={() => openAssistant({ view: 'growth' })}
          title="Growth: all-time effort over your areas, one bar per week">
          <span className="assistant-door__bars" aria-hidden="true">{growthBars(growth).map((height, index) => <span key={index} style={{ height }} />)}</span>
          Growth
        </button>
      )}
    </div>
  );
}
