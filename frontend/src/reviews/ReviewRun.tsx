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
import { Fragment, useContext, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { createPortal } from 'react-dom';
import { ChevronDown, ChevronUp, CircleMinus, Eye, EyeOff, House } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { useRunningTasks } from '../agents/RunningTasks';
import { waitingCards } from '../assistant/model';
import { useDigests } from '../assistant/useDigests';
import { errorMessage } from '../errorMessage';
import { QueueHold } from '../home/QueueHold';
import { useAttentionPrs } from '../home/useAttentionPrs';
import { useTodayAgenda } from '../home/useTodayAgenda';
import type { AppNotice } from '../notices/contracts';
import { useNoticeSource } from '../notices/useNoticeSource';
import { PullRunContext, type PullRun } from '../pulls/pullRun';
import { useViewer } from '../pulls/useViewer';
import Toast from '../Toast';
import { PageView, ZoomAsPage } from '../Zoom';
import '../css/reviews.css';
import ReviewLead from './ReviewLead';
import ReviewList from './ReviewList';
import { nextReview, pullKey, readingNow, resultOf, runEnd, runEntries, toPrepare, type Review, type RunResult, type RunResults } from './model';
import { dropReview, readAhead, stopRead } from './reads';
import { REVIEWS, REVIEWS_DONE, reviewFromRoute, reviewRoute } from './route';
import { useReviews } from './useReviews';

/** How long a review stays on screen before the reviewer is asked to read ahead, so stepping past one starts nothing. */
const PREPARE_AFTER_MS = 3_000;

/** What the run asked the reviewer to read: whether that is starting, why it could not, and its task once it did. */
type Prepared = { starting: boolean; error: string | null; taskId: string | null };

const subscribeRoute = (notify: () => void) => {
  window.addEventListener('hashchange', notify);
  return () => window.removeEventListener('hashchange', notify);
};
const currentRoute = () => window.location.hash;
const stay = () => { /* The run's page closes only by going somewhere else. */ };

/**
 * A run over the reviews people asked the user for: one pull request after another on its normal page, with the list in the left column's
 * place. Submitting a review goes on to the next one that waits, and the run ends once none does. The route says which one shows, so Back
 * goes back through them. While the user is on one, their reviewer reads it, then the next; a read stops once they are done with its review.
 */
export default function ReviewRun({ notices, prepares, column, onOpen }: {
  notices: AppNotice[];
  /** The user's reviewer can be asked to read one. */
  prepares: boolean;
  /** The left column's place for the list; null while the column is hidden. */
  column: HTMLElement | null;
  /** Goes to a route, with nothing left over it. */
  onOpen: (route: string) => void;
}) {
  const route = useSyncExternalStore(subscribeRoute, currentRoute);
  const today = useTodayAgenda();
  const { prs } = useAttentionPrs();
  const tasks = useRunningTasks();
  const { digests } = useDigests(notices);
  const viewer = useViewer(true)?.login ?? null;
  const cards = useMemo(() => waitingCards(notices, tasks, digests), [notices, tasks, digests]);
  const { asked, unasked } = useReviews({ agenda: today.agenda, prs, cards, tasks, viewer });
  // What was asked for stays in the list once it is done, in its place.
  const kept = useRef<Review[]>([]);
  const entries = useMemo(() => runEntries(kept.current, asked, prs ?? [], readingNow(tasks)), [asked, prs, tasks]);
  kept.current = entries;
  const [results, setResults] = useState<RunResults>(() => new Map());
  const result = (review: Review) => resultOf(review, results, asked);
  const waits = (review: Review) => result(review) === undefined;
  const [unaskedOpen, setUnaskedOpen] = useState<boolean | null>(null);
  const [failure, setFailure] = useState<{ id: number; text: string } | null>(null);

  const target = reviewFromRoute(route);
  const key = target === null ? null : pullKey(target.repo, target.number);
  const review = [...entries, ...unasked].find(each => each.key === key);
  // One nobody asked about leaves the list once it is reviewed; its page stays with the workspace and account it opened through.
  const shown = useRef(review);
  if (review !== undefined || shown.current?.key !== key) shown.current = review;
  const at = review === undefined ? -1 : entries.indexOf(review);
  const loaded = today.agenda !== null;
  const start = loaded && route === REVIEWS ? nextReview(entries, null, waits) : undefined;
  const starting = start === undefined ? null : start === null ? REVIEWS_DONE : reviewRoute(start);
  // The run's own route is its first review that waits; it leaves no entry of its own for Back to land on.
  useEffect(() => { if (starting !== null) window.location.replace(starting); }, [starting]);

  const leave = useRef<((act: () => void) => void) | null>(null);
  const go = (to: string) => { if (leave.current === null) onOpen(to); else leave.current(() => onOpen(to)); };
  const goNext = (from: Review) => { const next = nextReview(entries, from.key, waits); go(next === null ? REVIEWS_DONE : reviewRoute(next)); };
  const settle = (each: Review, ended: RunResult) => setResults(current => new Map(current).set(each.key, { result: ended, at: Date.now() }));
  /** Sets one aside and goes on; it waits again when that could not be saved. */
  const putAway = (each: Review, ended: RunResult, save: () => Promise<unknown>) => {
    settle(each, ended);
    goNext(each);
    void save().then(today.reload, (cause: unknown) => {
      setResults(current => { const next = new Map(current); next.delete(each.key); return next; });
      setFailure({ id: Date.now(), text: `#${each.number} still waits for you: ${errorMessage(cause)}` });
    });
  };

  // What the reviewer was asked to read in this run, and why it could not start on it.
  const [prepared, setPrepared] = useState<ReadonlyMap<string, Prepared>>(() => new Map());
  const asking = [...prepared.values()].some(each => each.starting);
  const next = !prepares || asking || review === undefined || at < 0 ? null : toPrepare(entries, review.key, waits, each => prepared.has(each));
  useEffect(() => {
    if (next?.workspaceId === undefined) return;
    const { workspaceId } = next;
    const mark = (read: Prepared) => setPrepared(current => new Map(current).set(next.key, read));
    const timer = window.setTimeout(() => {
      mark({ starting: true, error: null, taskId: null });
      void readAhead(next, workspaceId).then(taskId => mark({ starting: false, error: null, taskId }), (cause: unknown) => mark({ starting: false, error: errorMessage(cause), taskId: null }));
    }, PREPARE_AFTER_MS);
    return () => window.clearTimeout(timer);
    // The list is new on every read; which review comes next, and which one shows, is what matters.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [next?.key, key]);

  const now = Date.now();
  const ci = review?.pr?.ciStatus ?? 'NONE';
  const run: PullRun = {
    leave,
    then: review === undefined || at < 0 ? undefined : nextReview(entries, review.key, waits) === null ? 'finish' : 'go to next',
    onSubmitted: event => {
      today.reload();
      if (review === undefined || at < 0) return;
      settle(review, event);
      stopRead(review);
      goNext(review);
    },
    lead: page => review === undefined ? null
      : <ReviewLead review={review} page={page} now={now} preparing={prepared.get(review.key)?.starting === true} failed={prepared.get(review.key)?.error ?? null} />,
    tools: review === undefined || at < 0 ? null : <>
      <span className="rv-steps" role="group" aria-label="Go through the reviews">
        <span>{at + 1} of {entries.length}</span>
        <Button variant="ghost" size="icon-sm" type="button" aria-label="Previous review" title="Previous review" disabled={at === 0} onClick={() => go(reviewRoute(entries[at - 1]))}><ChevronUp aria-hidden="true" /></Button>
        <Button variant="ghost" size="icon-sm" type="button" aria-label="Next review" title="Next review" disabled={at === entries.length - 1} onClick={() => go(reviewRoute(entries[at + 1]))}><ChevronDown aria-hidden="true" /></Button>
      </span>
      {waits(review) && <QueueHold itemRef={review.ref} canPush checks={ci === 'NONE' ? null : ci.toLowerCase()} today={today} buttonClass="rv-later" hold={(_, save) => putAway(review, 'LATER', save)} more={[
        { id: 'dismiss', label: 'Dismiss', icon: <EyeOff />, hint: 'until they ask again', run: () => putAway(review, 'DISMISSED', () => window.bridge.gotItPick(review.ref).then(() => dropReview(review))) },
        { id: 'less', label: 'Not interested', icon: <CircleMinus />, hint: 'out for a year', run: () => putAway(review, 'DISMISSED', () => window.bridge.markAgendaItem(review.ref, 'LESS').then(() => dropReview(review))) },
      ]} />}
    </>,
  };
  const pageView = useContext(PageView);
  return <>
    {column !== null && createPortal(<ReviewList entries={entries} unasked={unasked} shown={key} result={result} viewer={viewer} now={now}
      open={unaskedOpen ?? (review !== undefined && at < 0)} onFold={setUnaskedOpen} onOpen={each => go(reviewRoute(each))} onStop={() => go('#/home')} />, column)}
    {!loaded || key === null && route !== REVIEWS_DONE ? <div className="hp-loading" role="status">Loading reviews…</div>
      : target !== null ? <PullRunContext.Provider value={run}><ZoomAsPage.Provider value>
        <Fragment key={key}>{pageView?.({ kind: 'pull', ...target, workspaceId: shown.current?.workspaceId, accountId: shown.current?.accountId }, stay)}</Fragment>
      </ZoomAsPage.Provider></PullRunContext.Provider>
        : <RunEnd results={entries.flatMap(each => result(each) ?? [])} waiting={entries.filter(waits)} unasked={unasked} onOpen={each => go(reviewRoute(each))} onHome={() => go('#/home')}
          onShow={() => { setUnaskedOpen(true); if (column === null) go(reviewRoute(unasked[0])); }} />}
    {[...prepared.values()].flatMap(({ taskId }) => taskId === null ? [] : <Quiet key={taskId} taskId={taskId} />)}
    {failure !== null && <Toast key={failure.id} text={failure.text} onDismiss={() => setFailure(null)} />}
  </>;
}

/** What a read of the run ends with shows in its list and on its page, so no alert says it too. */
function Quiet({ taskId }: { taskId: string }) {
  useNoticeSource(taskId);
  return null;
}

/** The run's end: what was done with the reviews, any asked for since, and what moved on that nobody asked about. */
function RunEnd({ results, waiting, unasked, onOpen, onShow, onHome }: {
  results: readonly RunResult[];
  waiting: readonly Review[];
  unasked: readonly Review[];
  onOpen: (review: Review) => void;
  onShow: () => void;
  onHome: () => void;
}) {
  const end = results.length === 0 ? { title: 'No reviews to do', counts: 'Nobody waits for your review.' } : runEnd(results);
  const title = waiting.length === 0 ? end.title : waiting.length === 1 ? 'One review still waits for you' : `${waiting.length} reviews still wait for you`;
  const counts = waiting.length > 0 && results.length === 0 ? '' : end.counts;
  const count = unasked.length;
  const them = count === 1 ? 'it' : 'them';
  return (
    <section className="rv-end" aria-label="Reviews done">
      <h1>{title}</h1>
      {counts !== '' && <p>{counts}</p>}
      {waiting.length > 0 && <Button size="sm" type="button" onClick={() => onOpen(waiting[0])}><Eye size={16} aria-hidden="true" />Go on reviewing</Button>}
      {count > 0 && <div className="rv-banner">
        <span>{count} more {unasked.every(each => each.again) ? 'changed since you looked' : 'you could look at'}. Nobody asked you about {them}.</span>
        <Button variant="ghost" size="sm" type="button" onClick={onShow}>Show {them}</Button>
      </div>}
      <Button variant="ghost" size="sm" type="button" onClick={onHome}><House size={16} aria-hidden="true" />Back to Home</Button>
    </section>
  );
}
