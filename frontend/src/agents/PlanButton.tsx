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

import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { ListChecks } from 'lucide-react';
import { useCallback, useEffect, useId, useState, type CSSProperties } from 'react';
import { PlanSteps } from './AgentConversation';
import type { PlanStep } from './transcript';

/** `still` is a plan nobody works on now: finished, or its turn ended with steps left. */
export type PlanState = 'running' | 'waiting' | 'failed' | 'still';

/** Above this many steps the pieces would be too small to see, so the line has no breaks. */
const MOST_PIECES = 10;

/** The plan as one line above the composer, a piece for each step. A click opens the steps over the conversation. */
export function PlanButton({ steps, state, repository }: { steps: PlanStep[]; state: PlanState; repository?: string | null }) {
  const [open, setOpen] = useState(false);
  const id = useId();
  // It stays open while the person types or reads, so only Escape or the button closes it.
  const host = usePopoverDismiss(useCallback(event => { if (event.type === 'keydown') setOpen(false); }, []), false, open);
  const done = steps.filter(step => step.state === 'COMPLETED').length;
  const current = state === 'still' ? undefined : steps.find(step => step.state === 'IN_PROGRESS');
  const label = `Plan: ${done} of ${steps.length} done${current === undefined ? '' : `. ${current.text}`}`;
  useEffect(() => {
    if (open) host.current?.querySelector('.is-in-progress')?.scrollIntoView({ block: 'nearest' });
  }, [open, done, host]);
  return <>
    <button type="button" className="agt-plan-chip" aria-label={label} title={label} aria-expanded={open} aria-controls={open ? id : undefined}
      onClick={() => setOpen(value => !value)}>
      <ListChecks size={14} aria-hidden="true" />
      <span className={`agt-plan-line is-${state}${steps.length > MOST_PIECES ? ' is-long' : ''}`}
        style={{ '--steps': steps.length, '--done': done } as CSSProperties} />
    </button>
    {open && <div ref={host} id={id} className="agt-plan agt-plan-pop" role="group" aria-label="Plan">
      <PlanSteps steps={steps} historical={state !== 'running'} repository={repository} />
    </div>}
  </>;
}
