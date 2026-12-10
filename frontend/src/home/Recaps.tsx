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
import { useState } from 'react';
import { AlarmClock, Check, CheckCheck, GitMerge, Lightbulb, Sprout, ThumbsDown, ThumbsUp, Undo2, UserRoundCheck, type LucideIcon } from 'lucide-react';
import CopyLinkButton from '@shifting/ui/CopyLinkButton';
import { StoryButton, storyOf } from '../artifacts/StoryButton';
import { IconButton } from '../cards/Card';
import type { AgendaItemDto, AgendaTargetDto, RecapDayDto, RecapLineDto, StoryLinkDto } from '../types';
import { LEVEL_NAMES, LessonRow, effortTip, showsAsCard, subjectOf } from './DoneCard';
import { ACTION_ICONS, ACTION_LABELS } from './TodayList';
import { standupText } from './done';
import { areaFolder, dayText, pickKey, shortKey, subjectNumber } from './today';
import type { TodayAgenda } from './useTodayAgenda';
import type { WorkItem } from './work';
import '../css/recap.css';
// Your day draws with the Up front window's buttons and labels.
import '../css/upfront.css';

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

const pickShortKey = (item: AgendaItemDto) => shortKey(pickKey(item.target, 'global', item.where));

function lineTip(line: RecapLineDto): string {
  const effort = line.facts === null || line.kind === 'learned' || line.kind === 'closed' ? `Effort ${line.effort} of 14`
    : effortTip({ kind: line.kind === 'shipped' ? 'shipped' : 'review', effort: line.effort, lines: line.facts.changedLines, rounds: line.facts.rounds,
      repairs: line.facts.repairs, daysOpen: line.facts.daysOpen });
  const key = subjectNumber(line.subject);
  return `${KINDS[line.kind].name}: ${line.title}${key === '' ? '' : ` (${key})`} · ${effort}`;
}

/** How a finished line leads, in the day's own words. */
const LEADS: Record<RecapLineDto['kind'], string> = { shipped: 'Merged', unblocked: 'Review merged', learned: 'Learned', closed: 'Closed' };

/**
 * The day's recap as Home's Today ends it: what finished, the hardest first, with a tick per unit of effort; what it gained as chips;
 * each pick still open, with one click to carry them all to tomorrow; the day as stand-up notes; and "Worth it?", optional, on this Mac.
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
  const [kept, setKept] = useState<string[]>([]);
  const items = today.agenda?.items ?? [];
  const open = items.filter(item => item.status === 'open' || item.status === 'tomorrow');
  const waiting = open.filter(item => item.status === 'open');
  const of = (kind: RecapLineDto['kind']) => day.finished.filter(line => line.kind === kind);
  const levels = day.grew.filter(area => area.levelChanged);
  const learned = of('learned').length;
  const gains = [
    ...(Object.keys(KINDS) as RecapLineDto['kind'][]).map(kind => ({
      key: kind as string, icon: KINDS[kind].icon, text: kind === 'learned' ? `${learned} ${learned === 1 ? 'lesson' : 'lessons'} kept` : `${of(kind).length} ${KINDS[kind].label}`,
      count: of(kind).length, tip: of(kind).map(line => `${KINDS[kind].name}: ${line.title}`).join('\n'),
    })),
    ...levels.map(area => ({ key: `grown:${area.area}`, icon: Sprout, text: `${areaFolder(area.area)} · ${LEVEL_NAMES[area.level]}`, count: 1,
      tip: `${areaFolder(area.area)} reached ${LEVEL_NAMES[area.level]}` })),
  ].filter(gain => gain.count > 0);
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
  const finished = day.finished.length;
  const verdict = `${finished} finished${finished > 1 ? ', hardest first' : ''}.${learned > 0 ? ` ${learned} ${learned === 1 ? 'lesson' : 'lessons'} kept.` : ''}`;
  const isKept = waiting.length === 0 && kept.length > 0;

  return (
    <section className="your-day" aria-label="Your day">
      <div className="your-day__main">
        <div className="your-day__head"><span className="your-day__pill">Your day</span><span className="your-day__date">{dayText(day.day)}</span></div>
        <span className="your-day__verdict">{verdict}</span>
        {finished > 0 && (
          <div className="your-day__list" role="list" aria-label="Finished, hardest first">
            {day.finished.slice(0, LINES).map(line => {
              const story = storyOf(stories, line.subject);
              return (
                <div key={`${line.kind}:${line.subject}`} role="listitem" className="your-day__row" title={lineTip(line)}>
                  <span className="your-day__ticks" title={`Effort ${line.effort} of ${MAX_EFFORT}`}>{Array.from({ length: line.effort }, (_, index) => <span key={index} />)}</span>
                  <span className="your-day__line"><span className="your-day__lead">{LEADS[line.kind]}</span> {line.title}</span>
                  <span className="your-day__key">{shortSubject(line.subject)}</span>
                  {story !== undefined && <StoryButton story={story} iconOnly />}
                </div>
              );
            })}
          </div>
        )}
        {gains.length > 0 && (
          <div className="your-day__gains">
            {gains.map(({ key, icon: Icon, text, tip }) => <span key={key} className="your-day__gain" title={tip}><Icon size={14} className={`recap-kind is-${key.split(':')[0]}`} aria-hidden="true" />{text}</span>)}
          </div>
        )}
        {lesson !== null && <div className="recap-draft"><span className="recap-label">Lesson</span><LessonRow lesson={lesson} onChanged={today.reload} /></div>}
        {open.length > 0 && (
          <div className="your-day__open">
            <span className="upfront-group__label">Still open</span>
            {open.map(item => {
              const Icon = ACTION_ICONS[item.action];
              return (
                <div key={item.ref} className="your-day__still" title={`${ACTION_LABELS[item.action]}: ${item.title}`}>
                  <Icon size={14} className="your-day__still-icon" aria-hidden="true" />
                  <button type="button" className="your-day__still-title" onClick={() => onOpen(item.target)}>{item.title}</button>
                  <span className="your-day__still-meta">{pickShortKey(item)}</span>
                  {item.status === 'tomorrow' && <span className="your-day__still-kept"><AlarmClock size={12} aria-hidden="true" />tomorrow</span>}
                </div>
              );
            })}
          </div>
        )}
      </div>
      <div className="your-day__foot">
        <span className="your-day__copy"><CopyLinkButton label="stand-up" showLabel value={standup} /></span>
        <span className="your-day__divider" aria-hidden="true" />
        <span className="your-day__ask" title="Optional and private: was today's work worth it?">Worth it?</span>
        <IconButton label="Worth it" pressed={day.worth === true} tone={day.worth === true ? 'selected' : undefined} onClick={() => onRate(rating(true))}>
          <ThumbsUp size={14} aria-hidden="true" />
        </IconButton>
        <IconButton label="Not worth it" pressed={day.worth === false} tone={day.worth === false ? 'selected' : undefined} onClick={() => onRate(rating(false))}>
          <ThumbsDown size={14} aria-hidden="true" />
        </IconButton>
        <span className="upfront__spacer" />
        {isKept && <button type="button" className="upfront-link is-small" title="Put them back on today's picks" onClick={undo}><Undo2 size={12} aria-hidden="true" />Undo</button>}
        {(waiting.length > 0 || isKept) && (
          <Button size="sm" type="button" className="upfront-button is-primary" disabled={isKept} title="Carry the still-open threads to tomorrow’s picks" onClick={keep}>
            {isKept ? <Check size={14} aria-hidden="true" /> : <AlarmClock size={14} aria-hidden="true" />}{isKept ? 'Kept for tomorrow' : 'Keep for tomorrow'}
          </Button>
        )}
      </div>
    </section>
  );
}

/** "repo#12" for "owner/repo#12"; another subject as it is. */
const shortSubject = (subject: string): string => subject.replace(/^[^/#\s]+\/(?=[^#\s]+#\d+$)/, '');

/** "9–13 Nov", or "30 Oct – 3 Nov" across months. */
