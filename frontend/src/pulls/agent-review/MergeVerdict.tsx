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
import { Check, ChevronDown, ChevronUp, CircleX, Eye, type LucideIcon } from 'lucide-react';
import { useState } from 'react';
import type { MergeVerdictDto } from './contracts';
import { Tile, type TileTone } from './parts';

const LOOKS: Record<MergeVerdictDto['verdict'], { label: string; tone: TileTone; icon: LucideIcon }> = {
  NOT_YET: { label: 'Not yet', tone: 'bad', icon: CircleX },
  NEEDS_YOUR_LOOK: { label: 'Needs your look', tone: 'warn', icon: Eye },
  READY: { label: 'Ready', tone: 'ok', icon: Check },
};

/** Whether the review says to merge, folded to its first reason. It only shows: approving and merging stay the user's click. */
export default function MergeVerdict({ verdict }: { verdict: MergeVerdictDto }) {
  const [open, setOpen] = useState(false);
  const look = LOOKS[verdict.verdict];
  const first = verdict.reasons[0] ?? verdict.judgment;
  const more = verdict.reasons.length + (verdict.judgment === null ? 0 : 1) - 1;
  return <div className="sm-rows" role="group" aria-label="Merge verdict">
    <div className="sm-row" title="The review's merge verdict. Approving and merging stay your click.">
      <Tile tone={look.tone} size="sm"><look.icon size={12} aria-hidden="true" /></Tile>
      <span>{look.label}</span>
      {!open && first !== null && <span className="sm-muted sm-small sm-ell">{first}{more > 0 ? ` · ${more} more` : ''}</span>}
      <span className="sm-gap" />
      {first !== null && <button type="button" className="sm-ib" aria-expanded={open} aria-label={open ? 'Hide the reasons' : 'Show the reasons'}
        onClick={() => setOpen(value => !value)}>{open ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}</button>}
    </div>
    {open && <div className="sm-rows__more sm-merge">
      {verdict.reasons.length > 0 && <ul>{verdict.reasons.map(reason => <li key={reason}>{reason}</li>)}</ul>}
      {verdict.judgment !== null && <p className="sm-muted">Reviewer: {verdict.judgment}</p>}
    </div>}
  </div>;
}
