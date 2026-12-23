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
import { useMemo } from 'react';
import { CircleCheck, LoaderCircle, MessageSquare } from 'lucide-react';
import { plural } from '@shifting/ui/displayText';
import { useStoredActivity } from '../home/storedThreads';
import { handledCount, sinceReview, type Review } from './model';

/** Where a review stands, as icons and counts: the reviewer at work, its comments to check, and how many of the user's own were acted on. */
export default function ReviewMark({ review, viewer }: { review: Review; viewer: string | null }) {
  const { activity } = useStoredActivity({ repo: review.repo, number: review.number, workspaceId: review.workspaceId ?? null, accountId: review.accountId ?? null },
    review.again, review.pr?.updatedAt);
  const comments = useMemo(() => sinceReview(activity, viewer)?.comments ?? [], [activity, viewer]);
  const handled = handledCount(comments);
  return <>
    {comments.length > 0 && <span className="rv-mark" title={`${handled} of your ${plural(comments.length, 'comment')} acted on`}><CircleCheck size={14} aria-hidden="true" />{handled}/{comments.length}</span>}
    {review.reading ? <span className="rv-mark" role="img" aria-label="Your reviewer is reading it" title="Your reviewer is reading it"><LoaderCircle size={14} className="agt-spin" aria-hidden="true" /></span>
      : review.ready !== null && <span className="rv-mark" title={review.ready === 0 ? 'Your reviewer found nothing to comment on' : `${plural(review.ready, 'comment')} ready to check`}>
        <MessageSquare size={14} aria-hidden="true" />{review.ready}</span>}
  </>;
}
