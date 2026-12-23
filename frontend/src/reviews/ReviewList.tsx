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
import type { ReactNode } from 'react';
import { AlarmClock, Check, ChevronDown, EyeOff, X } from 'lucide-react';
import { Button, RepoMark } from '@shifting/ui/slate';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { useRepositoryAvatar } from '../RepoAvatar';
import '../css/reviews.css';
import { askedRow, repoShort, resultWords, type Review, type RunResult } from './model';
import ReviewMark from './ReviewMark';

/** One pull request of the run, wearing the work list's row. */
function Row({ review, shown, sent = false, meta, note, mark, onOpen }: {
  review: Review;
  shown: boolean;
  /** The user is done with it. */
  sent?: boolean;
  meta: ReactNode;
  note?: string;
  mark?: ReactNode;
  onOpen: (review: Review) => void;
}) {
  const avatar = useRepositoryAvatar(review.repo.split('/')[0]);
  return (
    <li className="slate-witem rv-item" data-selected={shown ? '' : undefined} data-sent={sent ? '' : undefined}>
      <button type="button" className="slate-witem-main" aria-current={shown ? 'page' : undefined} onClick={() => onOpen(review)}>
        <PullRequestStateIcon pullRequest={review.pr ?? { state: 'open', draft: false }} size={16} />
        <span className="slate-witem-body">
          <span className="rv-item__title">{review.title}</span>
          <span className="slate-witem-meta"><span className="slate-witem-repo"><RepoMark repo={{ name: review.repo, avatar: avatar ?? undefined }} decorative /><span>{meta}</span></span></span>
          {note !== undefined && <span className="slate-witem-meta">{note}</span>}
        </span>
        <span className="rv-item__marks">{mark}</span>
      </button>
    </li>
  );
}

function ResultMark({ result }: { result: RunResult }) {
  const Icon = result === 'LATER' ? AlarmClock : result === 'DISMISSED' ? EyeOff : Check;
  return <span className={`rv-mark${result === 'LATER' || result === 'DISMISSED' ? '' : ' is-good'}`}><Icon size={14} aria-hidden="true" /></span>;
}

/** The run's list, in the left column's place: the reviews people asked for, each as far as it got, then the ones nobody asked about, folded. */
export default function ReviewList({ entries, unasked, shown, result, viewer, now, open, onFold, onOpen, onStop }: {
  entries: readonly Review[];
  unasked: readonly Review[];
  /** The key of the one on screen. */
  shown: string | null;
  result: (review: Review) => RunResult | undefined;
  viewer: string | null;
  now: number;
  /** Whether the ones nobody asked about show. */
  open: boolean;
  onFold: (open: boolean) => void;
  onOpen: (review: Review) => void;
  onStop: () => void;
}) {
  return (
    <nav className="slate-wnav rv-list" aria-label="Reviews">
      <div className="slate-wnav-head">
        <span className="slate-wnav-title">Reviews</span>
        <span className="slate-wnav-tools"><Button variant="ghost" size="icon-sm" type="button" aria-label="Stop reviewing" title="Stop, and go back to Home" onClick={onStop}><X /></Button></span>
      </div>
      <div className="slate-wnav-body">
        {entries.length > 0 && <section className="slate-wnav-group" aria-label="Asked you">
          <h2 className="slate-wnav-ghead"><span className="slate-wnav-gtitle">Asked you</span><span className="slate-wnav-gcount">{entries.length}</span></h2>
          <ul className="slate-wnav-list">{entries.map(review => {
            const ended = result(review);
            return <Row key={review.key} review={review} shown={review.key === shown} sent={ended !== undefined} onOpen={onOpen}
              meta={`${repoShort(review.repo)} #${review.number}${review.author === null ? '' : ` · ${review.author}`}`} note={ended === undefined ? askedRow(review, now) : resultWords(review, ended)}
              mark={ended === undefined ? <ReviewMark review={review} viewer={viewer} /> : <ResultMark result={ended} />} />;
          })}</ul>
        </section>}
        {unasked.length > 0 && <section className="slate-wnav-group" aria-label="Nobody asked">
          <button type="button" className="slate-wnav-ghead" aria-expanded={open} title="They changed after you looked, or asked your team" onClick={() => onFold(!open)}>
            <span className="slate-wnav-gtitle">Nobody asked</span><span className="slate-wnav-gcount">{unasked.length}</span><ChevronDown className="slate-wnav-gchev" />
          </button>
          {open && <ul className="slate-wnav-list">{unasked.map(review => <Row key={review.key} review={review} shown={review.key === shown} onOpen={onOpen} meta={review.unasked} />)}</ul>}
        </section>}
        {entries.length === 0 && unasked.length === 0 && <p className="slate-wnav-empty">No reviews to do.</p>}
      </div>
    </nav>
  );
}
