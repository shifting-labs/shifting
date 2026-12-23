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
import { ChevronDown, CircleDashed, MessageSquarePlus } from 'lucide-react';
import type { MouseEvent } from 'react';
import { ASIDE_REASONS, type AsidePoint } from './model';

/**
 * A point the review found but judged not worth posting, shown with the comment it would be. The user makes it a comment or drops it;
 * either way it becomes a finding, and the row goes.
 */
export default function SetAsidePoint({ point, busy, onTake }: { point: AsidePoint; busy: boolean; onTake: (keep: boolean) => void }) {
  const take = (keep: boolean) => (event: MouseEvent) => {
    event.preventDefault();
    onTake(keep);
  };
  return <article className="fc can-fold">
    <details>
      <summary className="fc__head">
        <span className="sm-tile is-neutral is-sm" title="Set aside"><CircleDashed size={12} aria-hidden="true" /></span>
        <span className="sa__text">
          <span className="sa__point">{point.comment}</span>
          <span className="sm-dim sm-small">{point.path === null ? 'Whole change'
            : <span className="sm-mono" title={`${point.path}:${point.startLine}`}>{point.path.slice(point.path.lastIndexOf('/') + 1)}:{point.startLine}</span>}
          {point.reason !== null && ` · ${ASIDE_REASONS[point.reason]}`}</span>
        </span>
        <button type="button" className="sm-ib" aria-label="Make it a comment" title="Make it a comment" disabled={busy} onClick={take(true)}>
          <MessageSquarePlus size={14} aria-hidden="true" />
        </button>
        <span className="fc__chev" aria-hidden="true"><ChevronDown size={14} /></span>
      </summary>
      <div className="fc__body"><div className="fc__reason"><span className="sm-muted">Why it was set aside: {point.why}</span></div></div>
      <footer className="fc__foot">
        <span className="sm-gap" />
        <button type="button" className="fc-act" disabled={busy} title="Hide it. The reviewer learns you don’t want this kind of comment here." onClick={take(false)}>Drop</button>
        <button type="button" className="fc-act is-main" disabled={busy} title="Adds it to the review’s comments. Nothing posts until you submit your review."
          onClick={take(true)}>Make it a comment</button>
      </footer>
    </details>
  </article>;
}
