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
import { StateBadge } from '@shifting/ui/slate';
import { Check, CircleDashed, CircleSlash, X } from 'lucide-react';
import '../css/pr-parts.css';

export type CheckTotals = { passed: number; failed: number; pending: number; skipped: number };

/** Where a pull request stands, as Slate's small state badge. */
export function PrStateChip({ state, draft }: { state: string; draft: boolean }): React.JSX.Element | null {
  const normalized = state.toLowerCase();
  if (normalized === 'merged') return <StateBadge size="sm" state="merged" />;
  if (normalized === 'closed') return <StateBadge size="sm" state="closed" />;
  // A linked pull request Shifting has not read yet has no known state.
  if (normalized !== 'open') return null;
  return <StateBadge size="sm" state={draft ? 'draft' : 'open'} />;
}

/** Check counts as icons and numbers; zeros hide and the sentence sits in the tooltip. */
export function CheckCounts({ checks, failedFirst = false }: { checks: CheckTotals | null; failedFirst?: boolean }): React.JSX.Element | null {
  if (checks === null) return null;
  const parts = [
    { key: 'passed', count: checks.passed, icon: <Check aria-hidden="true" /> },
    { key: 'failed', count: checks.failed, icon: <X aria-hidden="true" /> },
    { key: 'pending', count: checks.pending, icon: <CircleDashed aria-hidden="true" /> },
    { key: 'skipped', count: checks.skipped, icon: <CircleSlash aria-hidden="true" /> },
  ].filter(part => part.count > 0);
  if (parts.length === 0) return null;
  const ordered = failedFirst ? [...parts].sort((left, right) => order(left.key) - order(right.key)) : parts;
  const sentence = ordered.map(part => `${part.count} ${part.key === 'pending' ? 'running' : part.key}`).join(', ');
  return <span className="pr-counts" title={sentence} aria-label={sentence}>
    {ordered.map(part => <span key={part.key} className={`pr-counts__part is-${part.key}`}>{part.icon}{part.count}</span>)}
  </span>;
}

function order(key: string): number {
  return ['failed', 'pending', 'passed', 'skipped'].indexOf(key);
}
