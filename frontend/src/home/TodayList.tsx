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
import { Button } from '@shifting/ui/slate';
import { shortDate } from '@shifting/ui/displayText';
import { useEffect, useState, useSyncExternalStore } from 'react';
import {
  AlarmClock, ArrowUpRight, Check, ChevronUp, CircleCheck, CircleHelp, Compass, CornerDownRight, Eye, GitMerge, GitPullRequestArrow, Info, Lightbulb,
  LoaderCircle, MessageSquareReply, Minimize2, Play, RefreshCw, ThumbsDown, TriangleAlert, Undo2, UserRoundCheck, type LucideIcon,
} from 'lucide-react';
import { useRunningTasks } from '../agents/RunningTasks';
import type { RunningTask } from '../agents/runningTaskModel';
import { StoryButton, storyOf } from '../artifacts/StoryButton';
import { ActionRow, ContextDrawer, StatePill, SubjectIcon, type Tone } from '../assistant/Cards';
import { IconButton } from '../cards/Card';
import { RuleSource } from '../cards/RuleSource';
import { openGitHubReference, zoomReference } from '../githubReference';
import { errorMessage } from '../errorMessage';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { reviewRunning, reviewStatus } from '../pulls/agent-review/model';
import type { AgendaAction, AgendaDto, AgendaItemDto, AgendaTargetDto, EventReadDto, KeptLessonDto, StoryLinkDto } from '../types';
import { workspaceAgentTaskRoute, workspaceReviewTaskRoute } from '../workspaces/model';
import { areaFolder, calendarFact, dayText, doneText, handled, pickKey, shortKey, showsToday, waitedText, type TodayScope } from './today';
import type { TodayAgenda } from './useTodayAgenda';
import { DoneCard, EffortTicks, StretchMarker, effortTip, showsAsCard, stretchOf, subjectOf } from './DoneCard';
import { PickNote, REASONS, pickHistory } from './PickParts';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import RepoAvatar from '../RepoAvatar';
import PicksSheet from './PicksSheet';
import { StartItemDialog } from '../agents/StartItemDialog';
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
export async function reviewPull(workspaceId: string, repo: string, number: number, focus?: string): Promise<AgentReviewDto> {
  // Without the user's words both calls are exactly what Review sends anywhere else.
  const review = await (focus === undefined ? window.bridge.startAgentReview(workspaceId, repo, number)
    : window.bridge.startAgentReview(workspaceId, repo, number, undefined, undefined, focus));
  if (reviewRunning(review) || reviewStatus(review).status !== 'newcommits') return review;
  return focus === undefined ? window.bridge.updateAgentReview(review.id) : window.bridge.updateAgentReview(review.id, focus);
}

const reviewTarget = (workspaceId: string, id: string): AgendaTargetDto => ({ kind: 'REVIEW', workspaceId, repo: null, number: null, id, connectionId: null, cloudId: null });

const onPull = (task: RunningTask, { kind, repo, number }: AgendaTargetDto): boolean =>
  kind === 'PULL' && repo !== null && number !== null && task.pullRequestNumber === number && task.repository.toLowerCase() === repo.toLowerCase();

/** The agent work running or waiting on a pick's pull request, such as its review. */
export function pullTask(tasks: RunningTask[], target: AgendaTargetDto): RunningTask | undefined {
  return tasks.find(each => (each.status === 'RUNNING' || each.status === 'WAITING') && onPull(each, target));
}

/** What a pick's work says on its pill; a review just started and not yet listed is reviewing. */
export const workState = (task: RunningTask | undefined): string =>
  task?.status === 'WAITING' ? 'Needs you' : task === undefined || task.kind === 'REVIEW' ? 'Reviewing' : 'Working';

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
    else {
      // Only GitHub names an issue of a repository nobody watches here.
      const [owner, name] = repo.split('/');
      void openGitHubReference({ kind: 'issue', owner, repo: name, number, href: `https://github.com/${repo}/issues/${number}` });
    }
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
 * Today's picks: a header with the day, how many are handled and "Why these", then each pick in the order it was first shown. One open
 * pick at a time is a card with its kind, why and steps; the other open ones are a line each that opens it, and handling the card opens
 * the next. A pick done or set aside is one line where it stood, and an Up next sits under the pick it followed. The list ends; when
 * nothing is open it says All caught up.
 */
export default function TodayList({ today, scope, onOpen = openTarget, variant = 'section', onFoldAway }: {
  today: TodayAgenda;
  scope: TodayScope;
  /** The Assistant panel shows the app before opening, since it can sit beside an open web page. */
  onOpen?: (target: AgendaTargetDto) => void;
  variant?: 'section' | 'card';
  /** Folds the whole list to an icon; the page that holds it draws the icon. */
  onFoldAway?: () => void;
}): React.JSX.Element | null {
  const { agenda, error, mark, gotIt, start, reload } = today;
  const [sheet, setSheet] = useState(false);
  // The pick the user opened; once it is handled, the first one still open takes its place.
  const [current, setCurrent] = useState<string | null>(null);
  // Folding the card leaves every open pick a line until one is opened again.
  const [folded, setFolded] = useState(false);
  const [focused, setFocused] = useState<string | null>(null);
  const tasks = useRunningTasks();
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
  const shown = folded ? undefined : items.find(item => item.status === 'open' && item.ref === current) ?? next;
  const itemKey = (item: AgendaItemDto) => shortKey(pickKey(item.target, scope, item.where));
  const show = (ref: string) => { setCurrent(ref); setFolded(false); };
  const point = (ref: string) => { show(ref); setFocused(ref); };

  return (
    <section className={`today today--${scope}${variant === 'card' ? ' today--card' : ''}`} aria-label="Today">
      <div className="today-head">
        <span className="today-head__label"><span className="today-head__title">Today</span></span>
        <span className="today-head__date" title={calendar === null ? undefined : `${calendar.text === '' ? '' : `${calendar.text} booked · `}${calendar.title}`}>
          {dayText(agenda.day)}
        </span>
        {items.length > 0 && <span className="today-progress" title={[`${done} done`, aside > 0 && `${aside} set aside`, open > 0 && `${open} open`].filter(Boolean).join(' · ')}>
          <span className="today-progress__segments" aria-hidden="true">
            {items.map(item => <span key={item.ref} className={handled(item) ? 'is-done' : item.status === 'open' ? undefined : 'is-aside'} />)}
          </span>
          {items.length - open}/{items.length}
        </span>}
        <span className="today-head__spacer" />
        <span className="today-head__facts">
          <button type="button" className="today-fact today-fact--button" aria-haspopup="dialog" title="Aims, and how picks are chosen" onClick={() => setSheet(true)}>
            <CircleHelp size={14} aria-hidden="true" />Why these
          </button>
          {onFoldAway !== undefined && <IconButton label="Fold Today" title="Fold Today to an icon" onClick={onFoldAway}><Minimize2 size={14} aria-hidden="true" /></IconButton>}
        </span>
      </div>
      {stretch !== null && <StretchMarker stretch={stretch} next={next} keyOf={itemKey} onNext={() => { if (next !== undefined) point(next.ref); }} />}
      {error !== null && <div className="today-line" role="alert">{error}</div>}
      <div className="today-picks" role="list">
        {items.map(item => {
          const after = item.upNextOf === null ? undefined : byRef.get(item.upNextOf);
          return (
            <div key={item.ref} role="listitem" className="today-picks__item">
              {item === shown
                ? <PickCard item={item} scope={scope} now={now} after={after} focused={focused === item.ref} onOpen={onOpen} onMark={mark} onStart={start}
                  onGotIt={gotIt} onFold={() => setFolded(true)} read={agenda.reads[item.ref]} lesson={keptIn(agenda, item)} />
                : item.status === 'open' ? <PickRow item={item} scope={scope} now={now} read={agenda.reads[item.ref]} working={pullTask(tasks, item.target) !== undefined}
                  onFocus={() => show(item.ref)} />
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

/** The newest lesson the user kept in the pick's area. */
export function keptIn(agenda: AgendaDto, item: AgendaItemDto): KeptLessonDto | undefined {
  return item.area === null ? undefined : agenda.lessons[item.area];
}

/**
 * A pick's main step and what it says: start its pull request's review or open the one at work, rerun its failed checks, start a task
 * for it, or else open it. A task always gets its settings before an Undo timer starts.
 */
export function usePickStep(item: AgendaItemDto, key: string, onOpen: (target: AgendaTargetDto) => void, onStart: TodayAgenda['start'],
  /** When the day's list was made: a review of the pick's pull request started since is the pick's own, and opens once it ends too. */
  since?: string) {
  const [starting, setStarting] = useState(false);
  type Schedule = (action: () => Promise<void>) => void;
  const [schedule, setSchedule] = useState<Schedule | null>(null);
  const [refusal, setRefusal] = useState<string | null>(null);
  const [rerunning, setRerunning] = useState(false);
  // The review this pick started, until the running list shows it.
  const [started, setStarted] = useState<string | null>(null);
  const tasks = useRunningTasks();
  const starts = item.action === 'start' && STARTS.includes(item.target.kind);
  const { repo, number, workspaceId } = item.target;
  const reruns = item.action === 'rerun' && repo !== null && number !== null;
  // Review starts the agent review where the pull request's workspace can run one; elsewhere it opens the pull request.
  const reviews = (item.action === 'review' || item.action === 're_review') && item.target.kind === 'PULL' && repo !== null && number !== null && workspaceId !== null;
  // Work on the pull request, such as its agent review, turns the card amber until it ends.
  const task = pullTask(tasks, item.target);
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
  // The running list keeps a finished task for hours, so the pick opens what its review found instead of offering another.
  const ended = since === undefined ? undefined
    : tasks.find(each => each.kind === 'REVIEW' && onPull(each, item.target) && Date.parse(each.startedAt) >= Date.parse(since));
  const reviewId = task?.kind === 'REVIEW' ? task.targetId : started ?? ended?.targetId ?? null;
  const working = task !== undefined || started !== null;
  const state = workState(task);
  const opensReview = reviews && reviewId !== null;
  // The button opens a change to merge or a draft to mark ready, so it says Open rather than a step it does not take.
  const action: AgendaAction = item.action === 'merge' || item.action === 'mark_ready' ? 'open' : item.action;
  const open = () => {
    // Opening a pick is a weak sign it was worth showing; the open never waits on it.
    void window.bridge.openedPick(item.ref).catch(() => undefined);
    onOpen(item.target);
  };
  const perform = async (words?: string): Promise<void> => {
    setRefusal(null);
    if (reviews && repo !== null && number !== null && workspaceId !== null) {
      if (reviewId !== null) { onOpen(reviewTarget(workspaceId, reviewId)); return; }
      // A review with nothing new to run opens instead, showing where it stands.
      const review = await reviewPull(workspaceId, repo, number, words);
      if (reviewRunning(review)) setStarted(review.id);
      else onOpen(reviewTarget(workspaceId, review.id));
      return;
    }
    if (reruns && repo !== null && number !== null) {
      const route = item.target.accountId != null ? { accountId: item.target.accountId } : item.target.workspaceId ?? undefined;
      await window.bridge.rerunFailedPrChecks(repo, number, route);
      setRerunning(true);
      return;
    }
    open();
  };
  const immediate: Schedule = action => {
    setStarting(true);
    void action().catch((cause: unknown) => setRefusal(errorMessage(cause))).finally(() => setStarting(false));
  };
  const [brief, setBrief] = useState<string | undefined>();
  /** `words` are the user's own for the agent the step starts: the review reads them, and a started task has them after its brief. */
  const begin = (when: Schedule, words?: string) => {
    setRefusal(null);
    if (starts) {
      setBrief(words);
      setSchedule(() => when);
    }
    else when(() => perform(words));
  };
  const dialog = schedule !== null && <StartItemDialog key={item.ref} itemRef={item.ref} title={item.title} onCancel={() => setSchedule(null)}
    onStart={choice => {
      setSchedule(null);
      schedule(() => brief === undefined ? onStart(item.ref, choice) : onStart(item.ref, choice, undefined, brief));
    }} />;
  return {
    action, opensReview, reviews, reruns, working, state, starting, rerunning, refusal, open, dialog, begin, run: () => begin(immediate),
    label: opensReview ? 'Open review' : ACTION_LABELS[action],
    icon: opensReview ? ArrowUpRight : ACTION_ICONS[action],
    title: opensReview ? `Open the review task of ${key}` : reviews ? `Start a review task for ${key}` : `${ACTION_LABELS[action]} ${key}`,
    /** The step only opens something, so nothing waits on it. */
    opens: opensReview || !reviews && !reruns && !starts,
  };
}

export function PickCard({ item, scope, now, after, label, lesson, read, focused, onOpen, onMark, onStart, onGotIt, onFold }: {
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
  /** Folds the card to a line, as the other open picks show. */
  onFold?: () => void;
}) {
  const key = pickKey(item.target, scope, item.where);
  const waited = item.reason === 'asked' && item.at !== null ? waitedText(item.at, now) : null;
  const { repo, number, workspaceId } = item.target;
  const step = usePickStep(item, key, onOpen, onStart);
  const { reviews, reruns, working, state, starting, rerunning, refusal, open, icon: Primary } = step;
  const sameArea = after !== undefined && after.area !== null && after.area === item.area;
  const afterKey = after === undefined ? '' : shortKey(pickKey(after.target, scope, after.where));
  const kind = pickKind(item);
  const meta = [waited === null ? null : `waiting ${waited}`, item.size].filter(Boolean).join(' · ');
  const running = rerunning ? 'Its checks are rerunning.' : item.running ?? null;
  const why = read?.why ?? item.why;
  return (
    <div className={`today-pick${after === undefined && label === undefined ? '' : ' is-up-next'}`}>
      {label !== undefined && (
        <div className="today-pick__label" title={label.tip}>
          {label.icon === undefined ? <Compass size={14} aria-hidden="true" /> : <label.icon size={14} aria-hidden="true" />}
          <span className="today-pick__label-name">{label.name}</span>
          <span className="today-pick__label-note">{label.note}</span>
        </div>
      )}
      {after !== undefined && (
        <div className="today-pick__label" title={`Appeared when ${afterKey} finished${sameArea ? '; picked from the same area' : ''}`}>
          <CornerDownRight size={14} aria-hidden="true" />
          <span className="today-pick__label-name">Up next</span>
          <span className="today-pick__label-note">{sameArea ? `same area as ${afterKey}` : `after ${afterKey}`}</span>
        </div>
      )}
      <div className={`assistant-card is-pick${item.reason === 'explore' ? ' is-explore' : ''}${working ? ' is-working' : ''}${focused ? ' is-opened' : ''}`} data-pick={item.ref}>
        {step.dialog}
        <div className="assistant-card__main">
          <div className="assistant-card__line">
            <span title={REASONS[item.reason].tip}><StatePill text={kind.text} tone={kind.tone} /></span>
            {working ? <StatePill text={state} spinning />
              : running !== null && <span title={running}><StatePill text="Running" tone="accent" spinning /></span>}
            <SubjectIcon subject={item.target} />
            <button type="button" className="pick-number" title={`${REASONS[item.reason].label} · ${key}${item.area === null ? '' : ` · ${areaFolder(item.area)}`}`}
              onClick={open}><PickKey target={item.target} text={key} /></button>
            <RuleSource history={pickHistory(item, read)} />
            <span className="assistant-card__side">
              {meta !== '' && <span>{meta}</span>}
              {item.target.kind === 'PULL' && repo !== null && number !== null
                && <PullDiff repo={repo} number={number} workspaceId={workspaceId ?? undefined} accountId={item.target.accountId ?? undefined} />}
              {onFold !== undefined && <IconButton label="Fold" title="Fold to a line; it keeps its place" onClick={onFold}><ChevronUp size={16} aria-hidden="true" /></IconButton>}
            </span>
          </div>
          <button type="button" className="pick-open" title={item.title} onClick={open}><span className="assistant-card__verdict pick-title">{item.title}</span></button>
          {why !== '' && <div className="pick-why">{why}</div>}
          {read !== undefined && read.happening !== '' && <ContextDrawer label="What changed" text={read.happening} headline="" repository={repo ?? ''} />}
          {item.note != null && <PickNote note={item.note} />}
          {lesson !== undefined && (
            <div className="pick-lesson" title={`${lesson.text}\nkept${lesson.from === null ? '' : ` from ${lesson.from}`} · ${shortDate(lesson.at)}`}>
              <Lightbulb size={12} className="pick-lesson__icon" aria-hidden="true" />
              <span className="pick-lesson__text">{lesson.text}</span>
            </div>
          )}
          {refusal !== null && <div className="pick-refusal" role="alert"><TriangleAlert size={12} aria-hidden="true" /><span>{refusal}</span></div>}
        </div>
        <ActionRow
          start={<>
            <Button size="sm" type="button" className="assistant-button is-primary" disabled={starting || rerunning} onClick={step.run} title={step.title}>
              {starting ? <LoaderCircle size={14} className="pick-spin" aria-hidden="true" /> : <Primary size={14} aria-hidden="true" />}
              {step.label}
            </Button>
            {(reviews || reruns) && (
              <Button variant="outline" size="sm" type="button" className="assistant-button" title={`Open ${key}`} onClick={open}>Open PR<ArrowUpRight size={14} aria-hidden="true" /></Button>
            )}
          </>}
          end={<>
            {label === undefined && (
              <button type="button" className="assistant-text-button" title="Set aside until tomorrow; it keeps its place" onClick={() => onMark(item.ref, 'TOMORROW')}>Tomorrow</button>
            )}
            {onGotIt !== undefined && item.reason === 'asked' && (
              <Button variant="outline" size="sm" type="button" className="assistant-button is-boxed" title="Got it: clear it with no reward and no penalty, until something newer happens"
                onClick={() => onGotIt(item.ref)}>Got it</Button>
            )}
            <button type="button" className="assistant-text-button is-icon" aria-label="Less like this" title="Less like this: fewer picks like it from now on"
              onClick={() => onMark(item.ref, 'LESS')}><ThumbsDown size={14} aria-hidden="true" /></button>
          </>} />
      </div>
    </div>
  );
}

/** What kind of pick it is, as its badge: what an ask wants of the user, or else why it was picked. */
function pickKind(item: AgendaItemDto): { text: string; tone: Tone } {
  if (item.reason === 'asked') {
    return item.action === 're_review' ? { text: 'Re-review', tone: 'success' } : item.action === 'review' ? { text: 'Review requested', tone: 'success' }
      : { text: REASONS.asked.label, tone: 'purple' };
  }
  return { text: REASONS[item.reason].label, tone: item.reason === 'explore' ? 'muted' : 'accent' };
}

/** A pull request's size in lines, from its stored row: added in green, removed in red. */
function PullDiff({ repo, number, workspaceId, accountId }: { repo: string; number: number; workspaceId?: string; accountId?: number }) {
  const pull = useStoredPullRequest(repo, number, workspaceId, accountId);
  if (pull === null || pull.additions + pull.deletions === 0) return null;
  return <span className="pick-diff" title={`${pull.additions} added · ${pull.deletions} removed`}>
    {pull.additions > 0 && <span className="is-added">+{compactCount(pull.additions)}</span>}
    {pull.deletions > 0 && <span className="is-deleted">−{compactCount(pull.deletions)}</span>}
  </span>;
}

const compactCount = (count: number): string => count < 10_000 ? String(count) : `${Math.round(count / 100) / 10}k`;

/** A pick's key with its repository's avatar, from GitHub or GitLab, in place of the owner: the avatar, then "repo#12". */
export function PickKey({ target, text }: { target: AgendaTargetDto; text: string }) {
  const { repo } = target;
  if (repo === null || !text.startsWith(`${repo}#`)) return text;
  const slash = repo.lastIndexOf('/');
  const avatar = <RepoAvatar owner={repo.slice(0, slash)} repo={repo.slice(slash + 1)} size={14} radius={3} />;
  return <>
    {target.workspaceId !== null
      ? <WorkspacePullRequestScope workspaceId={target.workspaceId}>{avatar}</WorkspacePullRequestScope>
      : <AccountPullRequestScope accountId={target.accountId ?? undefined}>{avatar}</AccountPullRequestScope>}
    {text.slice(slash + 1)}
  </>;
}

/**
 * An open pick that is not the one shown: a line with its title, kind and why, and how long it has waited; a click opens it. Work on it keeps
 * the card's yellow.
 */
function PickRow({ item, scope, now, read, working, onFocus }: {
  item: AgendaItemDto;
  scope: TodayScope;
  now: number;
  read?: EventReadDto;
  working: boolean;
  onFocus: () => void;
}) {
  const key = pickKey(item.target, scope, item.where);
  const why = read?.why ?? item.why;
  const waited = item.reason === 'asked' && item.at !== null ? waitedText(item.at, now) : null;
  return (
    <button type="button" className={`pick-row${working ? ' is-working' : ''}`} data-pick={item.ref} title={item.title} onClick={onFocus}>
      <span className="pick-row__main">
        <span className="pick-row__title">{item.title}</span>
        <span className="pick-row__sub">{pickKind(item).text} · <PickKey target={item.target} text={key} />{why === '' ? '' : ` · ${why}`}</span>
      </span>
      {waited !== null && <span className="pick-row__age" title={`Waiting on you for ${waited}`}>{waited}</span>}
    </button>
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
  const Icon = item.status === 'tomorrow' ? AlarmClock : item.status === 'less' ? ThumbsDown : item.status === 'seen' ? Check : merged ? GitMerge : CircleCheck;
  const lead = item.status === 'tomorrow' ? 'Tomorrow' : item.status === 'less' ? 'Less like this'
    : finish !== null ? (finish.kind === 'review' ? 'Review merged' : 'Merged') : doneText(item);
  const tip = item.status === 'tomorrow' ? `Set aside until tomorrow: ${item.title}. It keeps its place.`
    : item.status === 'less' ? `Fewer picks like ${key} from now on.` : `${lead}: ${item.title}`;
  return (
    <div className={`assistant-receipt pick-line is-${item.status}${merged ? ' is-merged' : ''}`} title={tip}>
      <Icon size={14} className="assistant-receipt__icon" aria-hidden="true" />
      <span className="pick-line__lead">{lead}</span>
      <button type="button" className="pick-line__title" title={item.title} onClick={() => onOpen(item.target)}>{item.title}</button>
      <span className="pick-line__key">{key}</span>
      {finish?.unblocked != null && <UserRoundCheck size={14} className="pick-line__gain" aria-label={`Unblocked ${finish.unblocked}`} />}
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
      <CircleCheck size={16} className="today-caught__icon" aria-hidden="true" />
      <span className="today-caught__name">All caught up</span>
      {done > 0 && <span className="today-caught__fact" title={`${done} finished today`}><CircleCheck size={12} aria-hidden="true" />{done}</span>}
      {aside > 0 && <span className="today-caught__fact" title={`${aside} set aside`}><AlarmClock size={12} aria-hidden="true" />{aside}</span>}
      <span className="today-caught__rule" aria-hidden="true" />
    </div>
  );
}

/** Shows or hides what each color, shape and length means. */
export function KeyButton({ on, onToggle }: { on: boolean; onToggle: () => void }) {
  return (
    <button type="button" className="today-fact today-fact--button" aria-pressed={on} title={on ? 'Hide the key' : 'Show what each color, shape and length means'}
      onClick={onToggle}>
      <Info size={14} aria-hidden="true" />Key
    </button>
  );
}
