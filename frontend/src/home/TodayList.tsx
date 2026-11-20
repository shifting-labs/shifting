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
import { useEffect, useState, useSyncExternalStore } from 'react';
import {
  AlarmClock, ArrowUpRight, Check, CircleCheck, CircleHelp, CircleMinus, CirclePause, Compass, CornerDownRight, Eye, GitMerge, GitPullRequestArrow, Hourglass, Info, Lightbulb,
  LoaderCircle, MessageSquareReply, Play, RefreshCw, TriangleAlert, Undo2, UserRoundCheck, type LucideIcon,
} from 'lucide-react';
import { useRunningTasks } from '../agents/RunningTasks';
import { StoryButton, storyOf } from '../artifacts/StoryButton';
import { StatePill, SubjectIcon } from '../assistant/Cards';
import { IconButton } from '../cards/Card';
import { zoomReference } from '../githubReference';
import { errorMessage } from '../errorMessage';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { reviewRunning, reviewStatus } from '../pulls/agent-review/model';
import type { AgendaAction, AgendaDto, AgendaItemDto, AgendaTargetDto, EventReadDto, KeptLessonDto, PickReason, StoryLinkDto } from '../types';
import { workspaceAgentTaskRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { areaFolder, calendarFact, dayText, doneText, handled, pickKey, shortKey, showsToday, waitedText, type TodayScope } from './today';
import type { TodayAgenda } from './useTodayAgenda';
import { DoneCard, EffortTicks, StretchMarker, effortTip, showsAsCard, stretchOf, subjectOf } from './DoneCard';
import { REASONS, ReasonTile, SizeMark } from './PickParts';
import PicksSheet from './PicksSheet';
import '../css/assistant.css';
import '../css/today.css';

export const ACTION_ICONS: Record<AgendaAction, LucideIcon> = {
  start: Play,
  review: Eye,
  re_review: Eye,
  reply: MessageSquareReply,
  merge: GitMerge,
  rerun: RefreshCw,
  mark_ready: GitPullRequestArrow,
  open: ArrowUpRight,
};

export const ACTION_LABELS: Record<AgendaAction, string> = {
  start: 'Start', review: 'Review', re_review: 'Re-review', reply: 'Reply', merge: 'Merge', rerun: 'Rerun checks', mark_ready: 'Mark ready', open: 'Open',
};

/** The kinds of item a pick's Start begins a task for, as the item's own Start button does. */
const STARTS: readonly AgendaTargetDto['kind'][] = ['WORK', 'ISSUE', 'JIRA'];

/**
 * Starts the agent review of a pick's pull request, as the pull request's own Review does: a new review, or the open one, which runs again
 * on commits pushed since its last run.
 */
async function reviewPull(workspaceId: string, repo: string, number: number): Promise<AgentReviewDto> {
  const review = await window.bridge.startAgentReview(workspaceId, repo, number);
  return !reviewRunning(review) && reviewStatus(review).status === 'newcommits' ? window.bridge.updateAgentReview(review.id) : review;
}

const reviewTarget = (workspaceId: string, id: string): AgendaTargetDto => ({ kind: 'REVIEW', workspaceId, repo: null, number: null, id, connectionId: null, cloudId: null });

/** From this window width a Home's Today sits in its own column on the right; below it, Today joins the main column. */
const WIDE_QUERY = '(min-width: 1440px)';

function subscribeWide(notify: () => void): () => void {
  const media = window.matchMedia?.(WIDE_QUERY);
  media?.addEventListener('change', notify);
  return () => media?.removeEventListener('change', notify);
}

/** Whether the window is wide enough for a Home's right column. */
export function useWideWindow(): boolean {
  return useSyncExternalStore(subscribeWide, wideNow, () => true);
}

const wideNow = () => window.matchMedia?.(WIDE_QUERY).matches ?? true;

/** Opens an item where its work already lives; nothing starts or runs from here. */
export function openTarget(target: AgendaTargetDto): void {
  const { kind, workspaceId, repo, number, id } = target;
  if ((kind === 'PULL' || kind === 'ISSUE') && repo !== null && number !== null) {
    if (kind === 'PULL') {
      zoomReference({ kind: 'pull', repo, number, workspaceId: workspaceId ?? undefined, ...(target.accountId === null || target.accountId === undefined ? {} : { accountId: target.accountId }) });
    }
    else if (workspaceId !== null) zoomReference({ kind: 'issue', repo, number, workspaceId });
    return;
  }
  if (kind === 'JIRA' && id !== null && target.connectionId !== null && target.cloudId !== null) {
    zoomReference({ kind: 'jira', connectionId: target.connectionId, cloudId: target.cloudId, issueId: id });
    return;
  }
  if (id === null || workspaceId === null) return;
  if (kind === 'TASK') window.location.hash = workspaceAgentTaskRoute(workspaceId, id);
  else if (kind === 'REVIEW') window.location.hash = workspaceReviewTaskRoute(workspaceId, id);
  else if (kind === 'WORK') zoomReference({ kind: 'work', workspaceId, itemId: id });
}

/**
 * Today's picks: a header with the day, the Key and "Why these", then each pick in the order it was first shown. An open pick is a card
 * with its reason, why, and one primary step; a pick done or set aside is one line where it stood, and an Up next sits under the pick it
 * followed. The list ends; when nothing is open it says All caught up.
 */
export default function TodayList({ today, scope, onOpen = openTarget, variant = 'section' }: {
  today: TodayAgenda;
  scope: TodayScope;
  /** The Assistant panel shows the app before opening, since it can sit beside an open web page. */
  onOpen?: (target: AgendaTargetDto) => void;
  variant?: 'section' | 'card';
}): React.JSX.Element | null {
  const { agenda, error, mark, gotIt, start, reload } = today;
  const [key, setKey] = useState(false);
  const [sheet, setSheet] = useState(false);
  const [focused, setFocused] = useState<string | null>(null);
  useEffect(() => {
    if (focused === null) return;
    document.querySelector(`[data-pick="${CSS.escape(focused)}"]`)?.scrollIntoView({ block: 'nearest' });
    // The outline holds for 2 s, then fades for 0.4 s (assistant.css).
    const timer = window.setTimeout(() => setFocused(null), 2400);
    return () => window.clearTimeout(timer);
  }, [focused]);
  if (!showsToday(agenda, scope)) return null;

  // An item whose newest activity asks nothing is an FYI line at the end, not a pick.
  const items = agenda.items.filter(item => item.status !== 'fyi');
  const fyi = agenda.items.filter(item => item.status === 'fyi');
  const byRef = new Map(items.map(item => [item.ref, item]));
  const open = items.filter(item => item.status === 'open').length;
  const done = items.filter(handled).length;
  const aside = items.length - open - done;
  const calendar = calendarFact(agenda.calendar);
  const now = Date.now();
  const stretch = stretchOf(items, now);
  const next = items.find(item => item.status === 'open');
  const itemKey = (item: AgendaItemDto) => shortKey(pickKey(item.target, scope, item.where));

  return (
    <section className={`today today--${scope}${variant === 'card' ? ' today--card' : ''}`} aria-label="Today">
      <div className="today-head">
        <span className="today-head__label"><span className="today-head__title">Today</span></span>
        <span className="today-head__date" title={calendar === null ? undefined : `${calendar.text === '' ? '' : `${calendar.text} booked · `}${calendar.title}`}>
          {dayText(agenda.day)}
        </span>
        <span className="today-head__spacer" />
        <span className="today-head__facts">
          <KeyButton on={key} onToggle={() => setKey(value => !value)} />
          <button type="button" className="today-fact today-fact--button" aria-haspopup="dialog" title="How picks are chosen" onClick={() => setSheet(true)}>
            <CircleHelp size={13} aria-hidden="true" />Why these
          </button>
        </span>
      </div>
      {stretch !== null && <StretchMarker stretch={stretch} next={next} keyOf={itemKey} onNext={() => { if (next !== undefined) setFocused(next.ref); }} />}
      {key && <PicksKey />}
      {error !== null && <div className="today-line" role="alert">{error}</div>}
      <div className="today-picks" role="list">
        {items.map(item => {
          const after = item.upNextOf === null ? undefined : byRef.get(item.upNextOf);
          return (
            <div key={item.ref} role="listitem" className="today-picks__item">
              {item.status === 'open'
                ? <PickCard item={item} scope={scope} now={now} after={after} focused={focused === item.ref} onOpen={onOpen} onMark={mark} onStart={start}
                  onGotIt={gotIt} read={agenda.reads[item.ref]} lesson={keptIn(agenda, item)} />
                : showsAsCard(item, now) && item.finish !== null
                  ? <DoneCard item={item} finish={item.finish} keyText={pickKey(item.target, scope, item.where)} onLesson={reload}
                    lesson={agenda.lesson !== null && agenda.lesson.subject === subjectOf(item) ? agenda.lesson : undefined}
                    story={storyOf(agenda.stories, subjectOf(item))} />
                  : <PickLine item={item} scope={scope} onMark={mark} onOpen={onOpen} story={storyOf(agenda.stories, subjectOf(item))} />}
            </div>
          );
        })}
        {open === 0 && <CaughtUp done={done} aside={aside} empty={items.length === 0} />}
      </div>
      {fyi.length > 0 && (
        <div className="today-fyi" role="list" aria-label="FYI">
          <span className="today-fyi__head" title="Activity that asks nothing of you">FYI</span>
          {fyi.map(item => (
            <div key={item.ref} role="listitem"><FyiLine item={item} scope={scope} onOpen={onOpen} onGotIt={gotIt} /></div>
          ))}
        </div>
      )}
      {sheet && <PicksSheet onClose={() => setSheet(false)} onChanged={reload} />}
    </section>
  );
}

const keptDay = (at: string) => new Date(at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });

/** The newest lesson the user kept in the pick's area. */
export function keptIn(agenda: AgendaDto, item: AgendaItemDto): KeptLessonDto | undefined {
  return item.area === null ? undefined : agenda.lessons[item.area];
}

export function PickCard({ item, scope, now, after, label, lesson, read, focused, onOpen, onMark, onStart, onGotIt }: {
  item: AgendaItemDto;
  scope: TodayScope;
  now: number;
  /** The finished pick this one was suggested under. */
  after?: AgendaItemDto;
  /** A label of its own over the card, such as Growth's Grow next; a compass unless it brings its own icon. */
  label?: { name: string; note: string; tip: string; icon?: LucideIcon };
  /** The newest lesson the user kept in the pick's area, recalled before starting. */
  lesson?: KeptLessonDto;
  /** What the newest activity on it says, once read: shown in place of the stored why line. */
  read?: EventReadDto;
  /** Pointed at from the stretch marker's Next: outlined for a moment so the eye finds it. */
  focused: boolean;
  onOpen: (target: AgendaTargetDto) => void;
  onMark: TodayAgenda['mark'];
  onStart: TodayAgenda['start'];
  /** Clears the pick as seen; asks only. */
  onGotIt?: TodayAgenda['gotIt'];
}) {
  const [starting, setStarting] = useState(false);
  const [refusal, setRefusal] = useState<string | null>(null);
  const [rerunning, setRerunning] = useState(false);
  // The review this card started, until the running list shows it.
  const [started, setStarted] = useState<string | null>(null);
  const tasks = useRunningTasks();
  const reason = REASONS[item.reason];
  const key = pickKey(item.target, scope, item.where);
  const waited = item.reason === 'asked' && item.at !== null ? waitedText(item.at, now) : null;
  const starts = item.action === 'start' && STARTS.includes(item.target.kind);
  const { repo, number, workspaceId } = item.target;
  const reruns = item.action === 'rerun' && repo !== null && number !== null;
  // Review starts the agent review where the pull request's workspace can run one; elsewhere it opens the pull request.
  const reviews = (item.action === 'review' || item.action === 're_review') && item.target.kind === 'PULL' && repo !== null && number !== null && workspaceId !== null;
  // Work on the pull request, such as its agent review, turns the card amber until it ends.
  const task = item.target.kind === 'PULL' && repo !== null && number !== null
    ? tasks.find(each => (each.status === 'RUNNING' || each.status === 'WAITING') && each.pullRequestNumber === number && each.repository.toLowerCase() === repo.toLowerCase())
    : undefined;
  // Once the running list shows the started review at work, the list leads; a review it never shows, such as one that failed at once, lets go
  // after half a minute.
  const listed = started !== null && task?.kind === 'REVIEW' && task.targetId === started;
  useEffect(() => {
    if (started === null) return;
    if (listed) {
      setStarted(null);
      return;
    }
    const timer = window.setTimeout(() => setStarted(null), 30_000);
    return () => window.clearTimeout(timer);
  }, [started, listed]);
  const reviewId = task?.kind === 'REVIEW' ? task.targetId : started;
  const working = task !== undefined || started !== null;
  const state = task?.status === 'WAITING' ? 'Needs you' : task === undefined || task.kind === 'REVIEW' ? 'Reviewing' : 'Working';
  const opensReview = reviews && reviewId !== null;
  // The button opens a change to merge or a draft to mark ready, so it says Open rather than a step it does not take.
  const action: AgendaAction = item.action === 'merge' || item.action === 'mark_ready' ? 'open' : item.action;
  const Primary = ACTION_ICONS[action];
  const sameArea = after !== undefined && after.area !== null && after.area === item.area;
  const afterKey = after === undefined ? '' : shortKey(pickKey(after.target, scope, after.where));
  const open = () => {
    // Opening a pick is a weak sign it was worth showing; the open never waits on it.
    void window.bridge.openedPick(item.ref).catch(() => undefined);
    onOpen(item.target);
  };
  const run = <T,>(step: () => Promise<T>, done?: (value: T) => void) => {
    setStarting(true);
    setRefusal(null);
    void step().then(done).catch((cause: unknown) => setRefusal(errorMessage(cause))).finally(() => setStarting(false));
  };
  const primary = () => {
    if (reviews) {
      if (reviewId !== null) onOpen(reviewTarget(workspaceId, reviewId));
      // A review with nothing new to run opens instead, showing where it stands.
      else run(() => reviewPull(workspaceId, repo, number), review => reviewRunning(review) ? setStarted(review.id) : onOpen(reviewTarget(workspaceId, review.id)));
      return;
    }
    if (reruns) {
      const route = item.target.accountId != null ? { accountId: item.target.accountId } : item.target.workspaceId ?? undefined;
      run(() => window.bridge.rerunFailedPrChecks(repo, number, route), () => setRerunning(true));
      return;
    }
    if (starts) run(() => onStart(item.ref));
    else open();
  };
  return (
    <div className={`today-pick${after === undefined && label === undefined ? '' : ' is-up-next'}`}>
      {label !== undefined && (
        <div className="today-pick__label" title={label.tip}>
          {label.icon === undefined ? <Compass size={13} aria-hidden="true" /> : <label.icon size={13} aria-hidden="true" />}
          <span className="today-pick__label-name">{label.name}</span>
          <span className="today-pick__label-note">{label.note}</span>
        </div>
      )}
      {after !== undefined && (
        <div className="today-pick__label" title={`Appeared when ${afterKey} finished${sameArea ? '; picked from the same area' : ''}`}>
          <CornerDownRight size={13} aria-hidden="true" />
          <span className="today-pick__label-name">Up next</span>
          <span className="today-pick__label-note">{sameArea ? `same area as ${afterKey}` : `after ${afterKey}`}</span>
        </div>
      )}
      <div className={`assistant-card is-pick${item.reason === 'explore' ? ' is-explore' : ''}${working ? ' is-working' : ''}${focused ? ' is-opened' : ''}`} data-pick={item.ref}>
        <ReasonTile reason={item.reason} running={task?.status === 'WAITING' ? undefined : working ? state : rerunning ? 'Its checks are rerunning.' : item.running} />
        <div className="assistant-card__main">
          <button type="button" className="pick-open" title={item.title} onClick={open}><span className="assistant-card__verdict pick-title">{item.title}</span></button>
          <div className="assistant-card__line">
            <SubjectIcon subject={item.target} />
            <div className="assistant-card__source" title={`${reason.label} · ${key}${item.area === null ? '' : ` · ${areaFolder(item.area)}`}`}>
              {reason.label} · <button type="button" className="pick-number" onClick={open}>{key}</button>
            </div>
          </div>
        </div>
        <div className="assistant-card__side">
          <span className="assistant-card__right">
            {working && <StatePill text={state} />}
            {waited !== null && <span className="pick-waited" title={`Waiting on you for ${waited}`}><Hourglass size={12} aria-hidden="true" />{waited}</span>}
            {item.size !== null && <SizeMark size={item.size} />}
          </span>
        </div>
        <div className="assistant-card__body pick-body">
          {read !== undefined
            ? (
              <>
                <div className="pick-why">{read.happening}</div>
                <div className="pick-why is-reason">{read.why}</div>
              </>
            )
            : item.why !== '' && <div className="pick-why">{item.why}</div>}
          {item.note != null && <div className="pick-note"><CirclePause size={12} aria-hidden="true" /><span>{item.note}</span></div>}
          {lesson !== undefined && (
            <div className="pick-lesson" title={`${lesson.text}\nkept${lesson.from === null ? '' : ` from ${lesson.from}`} · ${keptDay(lesson.at)}`}>
              <Lightbulb size={12} className="pick-lesson__icon" aria-hidden="true" />
              <span className="pick-lesson__text">{lesson.text}</span>
            </div>
          )}
          <div className="pick-actions">
            <button type="button" className="assistant-button is-primary" disabled={starting || rerunning} onClick={primary}
              title={opensReview ? `Open the review task of ${key}` : reviews ? `Start a review task for ${key}` : `${ACTION_LABELS[action]} ${key}`}>
              {starting ? <LoaderCircle size={13} className="pick-spin" aria-hidden="true" /> : opensReview ? <ArrowUpRight size={13} aria-hidden="true" /> : <Primary size={13} aria-hidden="true" />}
              {opensReview ? 'Open review' : ACTION_LABELS[action]}
            </button>
            {(reviews || reruns) && (
              <button type="button" className="assistant-button" title={`Open ${key}`} onClick={open}>
                <ArrowUpRight size={13} aria-hidden="true" />Open PR
              </button>
            )}
            {label === undefined && (
              <button type="button" className="assistant-button" title="Set aside until tomorrow; it keeps its place" onClick={() => onMark(item.ref, 'TOMORROW')}>
                <AlarmClock size={13} aria-hidden="true" />Tomorrow
              </button>
            )}
            {onGotIt !== undefined && item.reason === 'asked' && (
              <button type="button" className="assistant-button" title="Got it: clear it with no reward and no penalty, until something newer happens"
                onClick={() => onGotIt(item.ref)}>
                <Check size={13} aria-hidden="true" />Got it
              </button>
            )}
            <span className="assistant-spacer" />
            <IconButton label="Less like this" title="Less like this: fewer picks like it from now on" onClick={() => onMark(item.ref, 'LESS')}>
              <CircleMinus size={14} aria-hidden="true" />
            </IconButton>
          </div>
          {refusal !== null && <div className="pick-refusal" role="alert"><TriangleAlert size={12} aria-hidden="true" /><span>{refusal}</span></div>}
        </div>
      </div>
    </div>
  );
}

/** A pick no longer open, as one line where it stood: what closed it, or set aside with an Undo. */
function PickLine({ item, scope, onMark, onOpen, story }: {
  item: AgendaItemDto;
  scope: TodayScope;
  onMark: TodayAgenda['mark'];
  onOpen: (target: AgendaTargetDto) => void;
  /** The story a finished pick is told in. */
  story?: StoryLinkDto;
}) {
  const key = shortKey(pickKey(item.target, scope, item.where));
  const merged = item.status === 'done' && (item.doneText ?? '').startsWith('Merged');
  const finish = item.status === 'done' ? item.finish : null;
  const Icon = item.status === 'tomorrow' ? AlarmClock : item.status === 'less' ? CircleMinus : item.status === 'seen' ? Check : merged ? GitMerge : CircleCheck;
  const lead = item.status === 'tomorrow' ? 'Tomorrow' : item.status === 'less' ? 'Less like this'
    : finish !== null ? (finish.kind === 'review' ? 'Review merged' : 'Merged') : doneText(item);
  const tip = item.status === 'tomorrow' ? `Set aside until tomorrow: ${item.title}. It keeps its place.`
    : item.status === 'less' ? `Fewer picks like ${key} from now on.` : `${lead}: ${item.title}`;
  return (
    <div className={`assistant-receipt pick-line is-${item.status}${merged ? ' is-merged' : ''}`} title={tip}>
      <Icon size={14} className="assistant-receipt__icon" aria-hidden="true" />
      <span className="pick-line__lead">{lead}</span>
      <button type="button" className="pick-line__title" onClick={() => onOpen(item.target)}>{item.title}</button>
      <span className="pick-line__key">{key}</span>
      {finish?.unblocked != null && <UserRoundCheck size={13} className="pick-line__gain" aria-label={`Unblocked ${finish.unblocked}`} />}
      {finish !== null && <EffortTicks effort={finish.effort} title={effortTip(finish)} />}
      {story !== undefined && <StoryButton story={story} iconOnly />}
      {(item.status === 'tomorrow' || item.status === 'less') && (
        <button type="button" className="assistant-text-button" title="Put it back where it was" onClick={() => onMark(item.ref, null)}>
          <Undo2 size={12} aria-hidden="true" />Undo
        </button>
      )}
    </div>
  );
}

/** Activity that asks nothing of the user, as one line: what happened, and Got it to clear it. */
function FyiLine({ item, scope, onOpen, onGotIt }: {
  item: AgendaItemDto;
  scope: TodayScope;
  onOpen: (target: AgendaTargetDto) => void;
  onGotIt: TodayAgenda['gotIt'];
}) {
  const key = shortKey(pickKey(item.target, scope, item.where));
  const happening = item.doneText ?? item.title;
  return (
    <div className="assistant-receipt pick-line is-fyi" title={`${happening}\n${item.title}`}>
      <Info size={14} className="assistant-receipt__icon" aria-hidden="true" />
      <button type="button" className="pick-line__title" onClick={() => onOpen(item.target)}>{happening}</button>
      <span className="pick-line__key">{key}</span>
      <button type="button" className="assistant-text-button" title="Clear it until something newer happens" onClick={() => onGotIt(item.ref)}>
        <Check size={12} aria-hidden="true" />Got it
      </button>
    </div>
  );
}

/** The end of a finite list: what got done and what waits for tomorrow, then a rule. */
function CaughtUp({ done, aside, empty }: { done: number; aside: number; empty: boolean }) {
  return (
    <div className="today-caught" role="listitem"
      title={empty ? 'Nothing picked today: no reviews, answers or unfinished work wait on you.' : 'The list is finite: nothing else is picked today.'}>
      <CircleCheck size={15} className="today-caught__icon" aria-hidden="true" />
      <span className="today-caught__name">All caught up</span>
      {done > 0 && <span className="today-caught__fact" title={`${done} finished today`}><CircleCheck size={12} aria-hidden="true" />{done}</span>}
      {aside > 0 && <span className="today-caught__fact" title={`${aside} set aside`}><AlarmClock size={12} aria-hidden="true" />{aside}</span>}
      <span className="today-caught__rule" aria-hidden="true" />
    </div>
  );
}

/** What each mark means, once, so the picks need no sentences: the four reason tiles, the size squares, and the line icons. */
function PicksKey() {
  return (
    <div className="pick-key" role="list" aria-label="Key for picks">
      {(Object.keys(REASONS) as PickReason[]).map(reason => (
        <span key={reason} role="listitem" className="pick-key__item" title={REASONS[reason].tip}>
          <ReasonTile reason={reason} size={24} />{REASONS[reason].label}
        </span>
      ))}
      <span role="listitem" className="pick-key__item" title="Square area grows with the size of the change">
        {(['S', 'M', 'L', 'XL'] as const).map(size => <SizeMark key={size} size={size} />)}
      </span>
      <span role="listitem" className="pick-key__item" title="How long someone has waited on you"><Hourglass size={13} aria-hidden="true" />Waited</span>
      <span role="listitem" className="pick-key__item" title="Set aside until tomorrow; it keeps its place"><AlarmClock size={13} aria-hidden="true" />Tomorrow</span>
      <span role="listitem" className="pick-key__item" title="Fewer picks like this one; undo here or in How picks are chosen">
        <CircleMinus size={13} aria-hidden="true" />Less like this
      </span>
    </div>
  );
}

/** Shows or hides what each color, shape and length means. */
export function KeyButton({ on, onToggle }: { on: boolean; onToggle: () => void }) {
  return (
    <button type="button" className="today-fact today-fact--button" aria-pressed={on} title={on ? 'Hide the key' : 'Show what each color, shape and length means'}
      onClick={onToggle}>
      <Info size={13} aria-hidden="true" />Key
    </button>
  );
}
