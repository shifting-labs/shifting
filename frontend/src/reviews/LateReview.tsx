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
import { Eye, Send } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { AnswerButtons } from '../assistant/Cards';
import { AnswerField } from '../home/HomeCard';
import { useKept, type Acting } from '../home/hold';
import type { Review } from './model';
import { reviewRoute } from './route';

const CANNOT = 'I can’t get to this one soon. Please don’t wait for me.';

/**
 * The answers to a review someone has waited for: do it now, which opens it in the run, later, or tell its author not to wait. Telling
 * posts the user's words on the host and takes them off the reviewers.
 */
export function LateReview({ card, review, viewer, acting, later, more, end, onTell }: {
  /** The card's key, which keeps the words while the user steps past it. */
  card: string;
  review: Review;
  viewer: string | null;
  acting?: Acting;
  later: ReactNode;
  more: ReactNode;
  end: ReactNode;
  /** `posted` runs once the words are on the host, so nothing offers to send them again. */
  onTell: (words: string, posted: () => void) => void;
}) {
  const [telling, setTelling] = useKept(card, 'telling', false);
  const [words, setWords] = useKept(card, 'cannot', CANNOT);
  const who = review.author ?? 'the author';
  if (!telling) {
    return <AnswerButtons acting={acting} end={end}>
      <Button size="sm" type="button" className="upfront-button is-primary" title="Review it, then go on to the next one" onClick={() => { window.location.hash = reviewRoute(review); }}>
        <Eye size={14} aria-hidden="true" />Review now
      </Button>
      {later}
      <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => setTelling(true)}>I can’t review it</Button>
      {more}
    </AnswerButtons>;
  }
  const tell = () => { if (acting === undefined && words.trim() !== '') onTell(words.trim(), () => setTelling(false)); };
  return <>
    <AnswerField value={words} label={`Your words to ${who}`} maxLength={4000} disabled={acting !== undefined} onChange={setWords} onEnter={tell} />
    <AnswerButtons acting={acting} end={<span className="rv-note">Posts on the pull request{viewer === null ? '' : ` as ${viewer}`}, and takes you off its reviewers</span>}>
      <Button size="sm" type="button" className="upfront-button is-primary" disabled={words.trim() === ''} onClick={tell}><Send size={14} aria-hidden="true" />Tell {who}</Button>
      <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => setTelling(false)}>Cancel</Button>
    </AnswerButtons>
  </>;
}
