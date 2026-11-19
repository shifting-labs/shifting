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
import { AtSign, Compass, Flag, Focus, LoaderCircle, type LucideIcon } from 'lucide-react';
import type { AgendaItemDto, PickReason } from '../types';

/** Each reason's tile: a tinted square with its icon, never a side line; the word beside the key repeats it without color. */
export const REASONS: Record<PickReason, { label: string; icon: LucideIcon; phrase: string; tip: string }> = {
  asked: { label: 'Asked', icon: AtSign, phrase: 'Someone waits on you', tip: 'Asked of you: someone waits on your review or answer.' },
  unfinished: { label: 'Unfinished', icon: Flag, phrase: 'Yours, close to done', tip: 'Unfinished: your own work, a step or two from done.' },
  focus: { label: 'Focus', icon: Focus, phrase: 'Your busiest area', tip: 'Your focus: the next piece of work in the area you are busiest in.' },
  explore: { label: 'Explore', icon: Compass, phrase: 'Small, next door, once a day',
    tip: 'Explore: a small item in a neighboring area. At most one a day, always beside familiar work.' },
};

/** The tile that says why a pick is here: a tinted square with the reason's icon; an explore pick's is dashed instead. */
export function ReasonTile({ reason, size = 26, running }: { reason: PickReason; size?: 24 | 26; running?: string | null }) {
  // While something works on the pick, such as its checks, the tile spins and says what.
  const Icon = running != null ? LoaderCircle : REASONS[reason].icon;
  return (
    <span className={`pick-tile is-${reason}${size === 24 ? ' is-small' : ''}`} title={running ?? REASONS[reason].tip}>
      <Icon size={size === 24 ? 14 : 15} className={running != null ? 'pick-spin' : undefined} aria-hidden="true" />
    </span>
  );
}

/** A size square in a 12px box: its area grows with the change, S to XL. */
export function SizeMark({ size, title }: { size: NonNullable<AgendaItemDto['size']>; title?: string }) {
  return (
    <span className="pick-size" title={title ?? `Size ${size}`}>
      <span className="pick-size__box"><span className={`pick-size__square is-${size.toLowerCase()}`} /></span>{size}
    </span>
  );
}

