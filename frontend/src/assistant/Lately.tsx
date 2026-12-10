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
import { MoveRight, Plus, TrendingDown, TrendingUp, type LucideIcon } from 'lucide-react';
import type { LatelyAreaDto } from '../types';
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
export type Thread = { kind: 'reviews' | 'running' | 'decisions'; count: number; onOpen: () => void };

/** An area's level as rings around a dot: one ring per level above New, never a bar filling toward the next. */
export function LevelRings({ level }: { level: LatelyAreaDto['level'] }) {
  return (
    <span className="level-rings" title={`Level: ${LEVELS[level].name}`}>
      <span className="level-rings__dot" />
      {LEVELS[level].rings.map(size => <span key={size} className="level-rings__ring" style={{ width: size, height: size }} />)}
    </span>
  );
}
