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
import type { AgendaDto, LatelyDto, RecapDto } from '../types';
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

/** The week door's bars: one per finished item, the hardest first, taller with effort. */
const WEEK_BARS = 8;

/**
 * Home's doors into the Assistant: what the user has been doing lately, today's picks, their work and the week's finished work, each as a
 * small picture with a count, which opens that view.
 */
export default function AssistantDoors({ lately, agenda, work, recap }: { lately: LatelyDto | null; agenda: AgendaDto | null; work: WorkItem[]; recap: RecapDto | null }) {
  const reviews = reviewsWaiting(agenda);
  // On a week's first look the door is last week's; any other day, this week's so far.
  const week = recap?.week ?? recap?.thisWeek ?? null;
  const weekName = recap?.week != null ? 'Last week' : 'This week';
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
      {week !== null && (
        <button type="button" className="assistant-door" data-door="week" onClick={() => openAssistant({ view: 'week' })}
          title={`${weekName}: finished work, one bar per item, height by effort`}>
          <span className="assistant-door__bars" aria-hidden="true">
            {week.areas.flatMap(area => area.finished.map(line => line.effort)).sort((left, right) => right - left).slice(0, WEEK_BARS)
              .map((effort, index) => <span key={index} style={{ height: 4 + Math.min(8, effort) }} />)}
          </span>
          {weekName}
        </button>
      )}
    </div>
  );
}
