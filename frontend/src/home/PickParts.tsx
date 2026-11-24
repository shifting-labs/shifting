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
import { AtSign, CircleDashed, Compass, Focus, LoaderCircle, type LucideIcon } from 'lucide-react';
import type { PickReason } from '../types';

/** Each reason's tile: a tinted square with its icon, never a side line; the word beside the key repeats it without color. */
export const REASONS: Record<PickReason, { label: string; icon: LucideIcon; phrase: string; tip: string }> = {
  asked: { label: 'Asked of you', icon: AtSign, phrase: 'Someone waits on you', tip: 'Someone asked you, or it changed since your review' },
  unfinished: { label: 'Unfinished', icon: CircleDashed, phrase: 'Yours, close to done', tip: 'Yours and one step from done' },
  focus: { label: 'Your focus', icon: Focus, phrase: 'Your areas', tip: 'In the area you work in most lately' },
  explore: { label: 'Explore', icon: Compass, phrase: 'Small, next door, once a day', tip: 'A small step into a neighboring area' },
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
