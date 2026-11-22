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
import { useState } from 'react';
import {
  CircleCheck, Eye, GitMerge, GitPullRequest, GitPullRequestArrow, Info, LoaderCircle, MessageCircleQuestion, MoveRight, Plus, Sprout, TrendingDown, TrendingUp,
  type LucideIcon,
} from 'lucide-react';
import type { LatelyAreaDto, LatelyDto } from '../types';
import { shortDay } from '../home/today';
import '../css/lately.css';

const LEVELS: Record<LatelyAreaDto['level'], { name: string; rings: number[] }> = {
  new: { name: 'New', rings: [] },
  contributor: { name: 'Contributor', rings: [10] },
  regular: { name: 'Regular', rings: [10, 15] },
  go_to: { name: 'Go-to', rings: [10, 15, 20] },
};

/** The level an area reaches next by effort; Go-to is the last. */
const NEXT: Record<LatelyAreaDto['level'], string | null> = { new: 'Contributor', contributor: 'Regular', regular: 'Go-to', go_to: null };

/** What an area's 14 days grew, and how far that leaves it from its next level, for the row's hover. */
export function growthTip(area: LatelyAreaDto): string {
  const effort = area.before + area.added;
  const next = NEXT[area.level];
  const grew = area.added > 0 ? `+${area.added} effort in 14 days` : 'nothing finished here in 14 days';
  const toNext = next === null ? null : area.next > effort ? `${area.next - effort} more to ${next}` : area.level === 'regular' ? 'Go-to also needs people asking you for reviews here' : null;
  return [grew, toNext].filter(Boolean).join(', ');
}

export const TRENDS: Record<LatelyAreaDto['trend'], { icon: LucideIcon; name: string; tip: string }> = {
  rising: { icon: TrendingUp, name: 'Rising', tip: 'Trend: more work here lately' },
  steady: { icon: MoveRight, name: 'Steady', tip: 'Trend: about the same' },
  new: { icon: Plus, name: 'New', tip: 'Trend: new to your work' },
  fading: { icon: TrendingDown, name: 'Fading', tip: 'Trend: less work here lately; the row is dimmed too' },
};

/** What waits on the user, as chips under the areas; each opens where it is answered. */
export type Thread = { kind: 'reviews' | 'running' | 'questions'; count: number; onOpen: () => void };

const THREADS: Record<Thread['kind'], { icon: LucideIcon; one: string; many: string; tip: (count: number) => string }> = {
  reviews: { icon: GitPullRequestArrow, one: 'review', many: 'reviews', tip: count => `${count} pull ${count === 1 ? 'request waits' : 'requests wait'} on your review` },
  running: { icon: LoaderCircle, one: 'running', many: 'running', tip: count => `${count} agent ${count === 1 ? 'task' : 'tasks'} at work` },
  questions: { icon: MessageCircleQuestion, one: 'question', many: 'questions', tip: count => `${count} ${count === 1 ? 'question waits' : 'questions wait'} for your answer` },
};

/** An area's level as rings around a dot: one ring per level above New, never a bar filling toward the next. */
export function LevelRings({ level }: { level: LatelyAreaDto['level'] }) {
  return (
    <span className="level-rings" title={`Level: ${LEVELS[level].name}`}>
      <span className="level-rings__dot" />
      {LEVELS[level].rings.map(size => <span key={size} className="level-rings__ring" style={{ width: size, height: size }} />)}
    </span>
  );
}

/**
 * Lately: the day's summary, then each recent area with its level, what the user did there in 14 days, its trend and its share of their
 * work, and under them what waits on the user.
 */
export function LatelyBlock({ lately, threads, onGrowth }: { lately: LatelyDto; threads: Thread[]; onGrowth?: () => void }) {
  const [key, setKey] = useState(false);
  const waiting = threads.filter(thread => thread.count > 0);
  const summary = lately.summary ?? (lately.areas.length === 0 ? 'Nothing finished yet. Your areas appear here after your first review or change merges.' : null);
  return (
    <section className="today lately" aria-label="Lately">
      <div className="today-head">
        <span className="today-head__label"><span className="today-head__title">Lately</span></span>
        <span className="today-head__date">{lately.areas.length === 0 ? 'nothing yet' : lately.since !== null ? `since ${shortDay(lately.since)}` : '14 days'}</span>
        <span className="today-head__spacer" />
        <span className="today-head__facts">
          <button type="button" className="today-fact today-fact--button" aria-pressed={key} title={key ? 'Hide the key' : 'Show what each color, shape and length means'}
            onClick={() => setKey(value => !value)}>
            <Info size={13} aria-hidden="true" />Key
          </button>
          {onGrowth !== undefined && (
            <button type="button" className="today-fact today-fact--button" title="Open Growth: every area over time" onClick={onGrowth}>
              <Sprout size={13} aria-hidden="true" />Growth
            </button>
          )}
        </span>
      </div>
      {key && <LatelyKey />}
      <div className="lately-card">
        {summary !== null && <div className="lately-summary" title="Written once a day from your recent work">{summary}</div>}
        {lately.areas.length > 0 && (
          <div className="lately-areas" role="list" aria-label="Areas">
            {lately.areas.map(area => <AreaRow key={area.key} area={area} />)}
          </div>
        )}
        {waiting.length > 0
          ? (
            <div className="lately-threads" role="group" aria-label="Open threads">
              {waiting.map(thread => {
                const kind = THREADS[thread.kind];
                const Icon = kind.icon;
                return (
                  <button key={thread.kind} type="button" className={`lately-thread is-${thread.kind}`} title={kind.tip(thread.count)} onClick={thread.onOpen}>
                    <Icon size={14} aria-hidden="true" /><span className="lately-thread__count">{thread.count}</span>
                    <span className="lately-thread__label">{thread.count === 1 ? kind.one : kind.many}</span>
                  </button>
                );
              })}
            </div>
          )
          : <p className="lately-clear"><CircleCheck size={16} aria-hidden="true" />Nothing needs you right now.</p>}
      </div>
    </section>
  );
}

function AreaRow({ area }: { area: LatelyAreaDto }) {
  const trend = TRENDS[area.trend];
  const Trend = trend.icon;
  const counts = [
    { n: area.opened, icon: GitPullRequest, name: 'opened', purple: false },
    { n: area.reviewed, icon: Eye, name: 'reviewed', purple: false },
    { n: area.merged, icon: GitMerge, name: 'merged', purple: true },
  ].filter(count => count.n > 0);
  const tip = [`${area.name === null ? area.folder : `${area.name} · ${area.folder}`}`, LEVELS[area.level].name, trend.name.toLowerCase(), growthTip(area),
    `${area.share}% of your recent work`, ...counts.length === 0 ? [] : [`${counts.map(count => `${count.name} ${count.n}`).join(', ')} in 14 days`]].join(' · ');
  const width = (effort: number) => `${area.next === 0 ? 0 : Math.min(100, effort / area.next * 100)}%`;
  return (
    <div role="listitem" className={`lately-area${area.trend === 'fading' ? ' is-fading' : ''}`} title={tip}>
      <LevelRings level={area.level} />
      <span className="lately-area__path">{area.folder}</span>
      <span className="lately-area__counts">
        {counts.map(count => {
          const Icon = count.icon;
          return <span key={count.name} className={count.purple ? 'is-purple' : undefined} title={`${count.name[0].toUpperCase()}${count.name.slice(1)} ${count.n} in 14 days`}>
            <Icon size={12} aria-hidden="true" />{count.n}
          </span>;
        })}
      </span>
      <span className="lately-area__spacer" />
      <Trend size={14} className="lately-area__trend" aria-label={trend.name} />
      <span className="lately-area__share">
        <span className="lately-area__track">
          <span className="lately-area__before" style={{ width: width(area.before) }} />
          <span className="lately-area__added" style={{ width: width(area.added) }} />
        </span>
        <span className={`lately-area__pct${area.added > 0 ? ' is-grown' : ''}`}>+{area.added}</span>
      </span>
    </div>
  );
}

/** What each mark of Lately means, once: the level rings, the growth bar, the trend arrows and the counts. */
function LatelyKey() {
  const item = (label: string, tip: string, mark: React.ReactNode) => <span key={label} role="listitem" className="pick-key__item" title={tip}>{mark}{label}</span>;
  return (
    <div className="pick-key" role="list" aria-label="Key for Lately">
      {(Object.keys(LEVELS) as LatelyAreaDto['level'][]).map(level => item(LEVELS[level].name,
        level === 'go_to' ? 'Level Go-to: a lot of effort here over time. Rings mark the level; they never fill up toward the next one.'
          : `Level ${LEVELS[level].name}: from your effort in this area over all time. Rings mark the level; they never fill up toward the next one.`,
        <LevelRings level={level} />))}
      {item('Growth, 14 days', 'Faded: the area\'s effort 14 days ago. Green: what the last 14 days added. The bar ends at the next level.',
        <span className="lately-key-bar" aria-hidden="true"><span /><span /></span>)}
      {(Object.keys(TRENDS) as LatelyAreaDto['trend'][]).map(trend => {
        const Icon = TRENDS[trend].icon;
        return item(TRENDS[trend].name, TRENDS[trend].tip, <Icon size={13} aria-hidden="true" />);
      })}
      {item('Opened', 'Pull requests you opened, last 14 days', <GitPullRequest size={13} aria-hidden="true" />)}
      {item('Reviewed', 'Reviews you gave, last 14 days', <Eye size={13} aria-hidden="true" />)}
      {item('Merged', 'Your changes merged, last 14 days', <GitMerge size={13} className="is-purple" aria-hidden="true" />)}
    </div>
  );
}
