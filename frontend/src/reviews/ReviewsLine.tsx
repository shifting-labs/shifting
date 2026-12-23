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
import { ArrowRight, ChevronDown, ChevronUp, Eye } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { useFold } from '../home/foldState';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { LineDelta } from '../pulls/PullRequestHeader';
import '../css/my-work.css';
import '../css/reviews.css';
import { askedLong, askedShort, repoShort, type Review } from './model';
import ReviewMark from './ReviewMark';
import { REVIEWS, reviewRoute } from './route';

/** One review of the opened list; a click starts the run there. */
function Row({ review, viewer, now }: { review: Review; viewer: string | null; now: number }) {
  const { author, pr } = review;
  return (
    <a className="rv-row" href={reviewRoute(review)} aria-label={`Review ${review.title}`}>
      <PullRequestStateIcon pullRequest={pr ?? { state: 'open', draft: false }} size={16} />
      <span className="rv-row__title">{review.title}</span>
      <span className="rv-row__marks"><ReviewMark review={review} viewer={viewer} /></span>
      <span className="rv-row__age" title={review.at ?? undefined}>{relativeTime(review.at, { now, suffix: false })}</span>
      <span className="rv-row__more">
        {author !== null && <><Avatar login={author} avatarUrl={pr?.authorAvatarUrl ?? null} size={16} /><b>{author}</b></>}
        <span>{askedLong(review)}</span><i aria-hidden="true">·</i><span>{repoShort(review.repo)} #{review.number}</span>
        {pr !== null && <><i aria-hidden="true">·</i><LineDelta additions={pr.additions} deletions={pr.deletions} /></>}
      </span>
    </a>
  );
}

/**
 * Home's one line on the reviews people asked the user for: how many, and who has waited longest and for what. The rest open in place, and
 * the line stays the way it was left. Nothing when nobody asks.
 */
export default function ReviewsLine({ reviews, viewer, now }: { reviews: readonly Review[]; viewer: string | null; now: number }) {
  const [open, setOpen] = useFold('reviews-line', 'open');
  const [first, ...rest] = reviews;
  if (first === undefined) return null;
  const count = <a href={REVIEWS} title="People who asked for your review by name"><Eye size={16} aria-hidden="true" /><b>{reviews.length}</b>{reviews.length === 1 ? 'review to do' : 'reviews to do'}</a>;
  const start = <a className="is-all" href={REVIEWS}>Start reviewing<ArrowRight size={16} aria-hidden="true" /></a>;
  const Chevron = open ? ChevronUp : ChevronDown;
  const fold = <button type="button" className="rv-line__fold" aria-expanded={open} onClick={() => setOpen(!open)}>
    {open ? 'Hide' : `${rest.length} more`}<Chevron size={14} aria-hidden="true" />
  </button>;
  return (
    <section className={open ? 'rv-box' : 'rv-box is-folded'} aria-label="Reviews">
      <nav className="mw-home__line rv-line" aria-label="Reviews to do">
        {count}
        {!open && <a className="rv-line__first" href={reviewRoute(first)} title={`${first.author ?? 'Someone'} ${askedShort(first, now)}: ${first.title}`}>
          {first.author !== null && <Avatar login={first.author} avatarUrl={first.pr?.authorAvatarUrl ?? null} size={20} />}
          <span><b>{first.author ?? 'Someone'}</b> {askedShort(first, now)}: <b>{first.title}</b></span>
        </a>}
        {(open || rest.length > 0) && fold}
        {start}
      </nav>
      {open && reviews.map(review => <Row key={review.key} review={review} viewer={viewer} now={now} />)}
    </section>
  );
}
