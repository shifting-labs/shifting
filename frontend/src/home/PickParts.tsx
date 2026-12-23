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
import { AtSign, CircleDashed, CirclePause, Compass, Focus, History, ListTodo, type LucideIcon } from 'lucide-react';
import type { RuleHistory } from '../cards/RuleSource';
import type { AgendaItemDto, EventReadDto, PickReason } from '../types';
import { areaFolder } from './today';

/** Each reason's tile: a tinted square with its icon, never a side line; the word beside the key repeats it without color. */
export const REASONS: Record<PickReason, { label: string; icon: LucideIcon; phrase: string; tip: string }> = {
  asked: { label: 'Asked of you', icon: AtSign, phrase: 'Someone waits on you', tip: 'Someone asked you, or it changed since your review' },
  unfinished: { label: 'Unfinished', icon: CircleDashed, phrase: 'Yours, close to done', tip: 'Yours and one step from done' },
  focus: { label: 'Your focus', icon: Focus, phrase: 'Your areas', tip: 'In the area you work in most lately' },
  explore: { label: 'Explore', icon: Compass, phrase: 'Small, next door, once a day', tip: 'A small step into a neighboring area' },
};

/** Why a pick is here, in the two or three words its card tags it with. */
export function reasonTag(item: AgendaItemDto, planned: boolean): { label: string; icon: LucideIcon } {
  if (item.reason === 'unfinished' && planned) return { label: 'Next piece', icon: ListTodo };
  if (item.reason === 'focus') return { label: 'Your area', icon: Focus };
  if (item.reason === 'explore') return item.explore === 'faded' ? { label: 'Been a while', icon: History } : { label: 'New to you', icon: Compass };
  return REASONS[item.reason];
}

const ANSWERS: Record<AgendaItemDto['status'], string> = {
  open: 'Not done yet', done: 'Done', tomorrow: 'Set aside until tomorrow', less: 'Less like this', fyi: 'Its newest activity asks nothing of you', seen: 'Got it',
};

/** How Today's picks chose an item: the fact behind it, read anew when its activity was, its reason, and what the user did with it. */
export function pickHistory(item: AgendaItemDto, read?: EventReadDto): RuleHistory {
  const reason = REASONS[item.reason];
  const happened = read?.happening || item.why;
  return { rule: 'Today’s picks', level: 'Suggest', steps: [
    ...happened === '' ? [] : [{ label: 'What happened' as const, text: happened }],
    { label: 'Why', text: `${reason.label}: ${reason.tip}${item.area === null ? '' : ` · ${areaFolder(item.area)}`}` },
    { label: 'Your answer', text: item.status === 'done' ? item.doneText ?? ANSWERS.done : ANSWERS[item.status] },
  ] };
}

/** What holds an open pick, such as a paused CI Autofix, under its why. */
export function PickNote({ note }: { note: string }) {
  return <div className="pick-note"><CirclePause size={12} aria-hidden="true" /><span>{note}</span></div>;
}

/** The tile that says why a pick is here: a tinted square with the reason's icon; an explore pick's is dashed instead. */
export function ReasonTile({ reason }: { reason: PickReason }) {
  const Icon = REASONS[reason].icon;
  return (
    <span className={`pick-tile is-${reason}`} title={REASONS[reason].tip}>
      <Icon size={14} aria-hidden="true" />
    </span>
  );
}
