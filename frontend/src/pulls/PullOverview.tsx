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
import { usePullRequestBridge, useHostingPresentation } from './PullRequestWorkspace';
import { Button, Prose, Timeline as EventRail, TimelineCode, TimelineCommits, TimelineItem as EventItem, TimelineQuote, TimelineRefs, type TimelineTone } from '@shifting/ui/slate';
import { Bot, MessageSquare, Check, CircleCheck, CircleDot, Copy, Ellipsis, Eye, FileDiff, GitBranch, GitCommitHorizontal, GitMerge, GitPullRequest, GitPullRequestClosed,
  Link, ListTree, LoaderCircle, Milestone, Pencil, Quote, Sparkle, Tag, UserRound, type LucideIcon } from 'lucide-react';
import { errorMessage } from '../errorMessage';
import { useAsyncAction } from '../useAsyncAction';
import { createContext, Fragment, useContext, useEffect, useRef, useState, type ReactElement, type ReactNode, type RefObject } from 'react';
import type { TaskDiscussionDto } from '../agents/discussions/contracts';
import { PullSplitMarks } from '../agents/LinkedWorkspaceWork';
import { parseUnifiedDiff, type DiffRow } from '../diffParse';
import { openWebLink } from '../githubReference';
import { pullRequestAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { ago, relativeTime } from '@shifting/ui/relativeTime';
import type {
  Bridge,
  PullCommentTarget,
  PullRequestDetailDto,
  PullRequestDto,
  PullRequestViewer,
  PullTimelineCommentDto,
  PullTimelinePayloadDto,
} from '../types';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import UserAvatar, { PersonLogin } from '../UserAvatar';
import BetterWordsButton from './BetterWordsButton';
import CodeExcerpt, { type ReviewCommentLine } from './CodeExcerpt';
import LocalReviewThreadCard from './local-review/LocalReviewThreadCard';
import type { LocalReviewThreadDto, LocalReviewThreads } from './local-review/types';
import MergeQueueRemoval from './MergeQueueRemoval';
import MarkdownBody, { GitHubReferenceLink, toggleMarkdownTask, type SuggestionBase } from './MarkdownBody';
import MarkdownEditor, { CommentHeading, MarkdownComposer } from './MarkdownEditor';
import { displayActor } from './model';
import type { ConflictFixTarget } from './ConflictFix';
import MergeBox from './MergeBox';
import MergeVerdict from './agent-review/MergeVerdict';
import type { MergeVerdictDto } from './agent-review/contracts';
import PullMetadata, { LabelBadge } from './PullMetadata';
import { ReactionPicker, Reactions, useReactionAction, type ReactionAction } from './PullReactions';
import { mergePullRequestWriteDetail, updatePullReactionDetail, type PullDetailUpdater } from './pullDetail';
import { hiddenThreadCount, PrivateThreadControls, PrivateThreadForward, privateThreadKey, PrivateThreadTab, withMention, type PrivateThreads } from './PrivateThread';
import type { PrivateThreadsChoice } from './PullRequestHeader';
import { PullRequestEpicCard, PullRequestEpicLink, usePullRequestEpic } from './PullRequestEpic';
import ReviewCommentIndex, { commentIndexTarget } from './ReviewCommentIndex';
import { changeSavedComment } from './pendingReviewComment';
import { PendingReviewComments, useReviewDraft } from './ReviewDrafts';
import { ResolveButton, ReviewThreadCard, ReviewThreadCodeTitle, ReviewThreadMessage, threadLocation } from './ReviewThreadCard';
import { mentionCandidates, useMentions, type MentionCandidate } from './useMentions';
import { usePrCommentCommand } from './usePrCommentCommand';
import { useViewer } from './useViewer';
import { pullRef, usePointTarget } from '../assistant/pointTargets';

type Activity = PullRequestDetailDto['recentActivity'][number];

/**
 * Home's cards: long comments are cut until asked for, and Reply and Ask privately on a thread open its desk, which takes the place of the
 * thread's buttons and posts with Undo, as Resolve does. A thread the card's own answer is for needs no Reply, so it has no `onOpen`.
 */
export const HomeCardActions = createContext<{
  desk?: (thread: Activity) => { onOpen?: (how: 'reply' | 'ask') => void; slot: ReactNode; resolve: ReactNode };
} | null>(null);

/** How many lines of a comment a card shows until the rest is asked for. */
const CARD_LINES = 6;

/** A comment's words: whole on the page, and cut on a card. */
function Words({ children }: { children: ReactNode }) {
  return useContext(HomeCardActions) === null ? <Prose>{children}</Prose>
    : <TimelineQuote boxed={false} lines={CARD_LINES} more="Show the whole comment"><Prose>{children}</Prose></TimelineQuote>;
}
const LABEL_EVENT_TYPES = new Set(['labeled', 'unlabeled']);
/** Events that say the same of several people or issues when they come together. */
const LISTED_EVENT_TYPES = new Set(['review_requested', 'sub_issue_added', 'sub_issue_removed']);
const TIMELINE_EVENT_GROUP_WINDOW_MS = 60 * 60 * 1000;
const HIDDEN_TIMELINE_EVENTS = new Set([
  'convert_to_draft',
  'description_reactions',
  'mentioned',
  'ready_for_review',
  'review_request_removed',
  'subscribed',
  'unsubscribed',
]);

export function isViewerComment(actor: string | null | undefined, viewerLogin: string | null | undefined) {
  return Boolean(actor && viewerLogin && actor.toLowerCase() === viewerLogin.toLowerCase());
}

export default function PullOverview({ pr, detail, contributorsWorkspaceId, workspaceId, localReview, privateThreads, onPrivateThreads, conflictFix,
  mergeVerdict, onRefresh, onDetailUpdate = () => {}, onDetailChange = () => { void onRefresh(); } }: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  contributorsWorkspaceId?: string;
  /** The workspace watching the pull request's repository, whose work may name it. */
  workspaceId?: string;
  /** Where the merge box sends a request to fix conflicts; whether the PR is the viewer's own is read here. */
  conflictFix?: Omit<ConflictFixTarget, 'authored'>;
  localReview?: LocalReviewThreads;
  /** The host task's private threads on this pull request's comments, when available. */
  privateThreads?: PrivateThreads;
  /** Tells the header's menu whether private threads show, while this view is open. */
  onPrivateThreads?: (choice: PrivateThreadsChoice | null) => void;
  /** What the agent review says about merging, shown above the merge box while the pull request is open. */
  mergeVerdict?: MergeVerdictDto | null;
  onRefresh: () => Promise<void>;
  onDetailUpdate?: PullDetailUpdater;
  onDetailChange?: (detail: PullRequestDetailDto) => void;
}) {
  const bridge = usePullRequestBridge();
  const [quotedReply, setQuotedReply] = useState<QuoteRequest>();
  const viewer = useViewer(true);
  const viewerLogin = viewer?.login;
  // Only the user's own pull requests come from their development tasks, so only those can deliver an Epic's work.
  const authored = pr.origin === 'AUTHORED' || (viewerLogin !== undefined && detail.author?.toLowerCase() === viewerLogin.toLowerCase());
  const epic = usePullRequestEpic(authored ? workspaceId : undefined, detail.repo, detail.number);
  const state = detail.state ?? pr.state;
  const timeline: ({ kind: 'remote'; activities: Activity[]; key: string; at: string }
    | { kind: 'local'; thread: LocalReviewThreadDto; key: string; at: string })[] = [
    ...groupTimelineActivities(detail.recentActivity).map((activities, index) => ({
      kind: 'remote' as const, activities, key: `remote-${activities[0].remoteId ?? `${activities[0].eventType}-${index}`}`,
      at: activities[0].timestamp ?? '',
    })),
    ...(localReview?.threads ?? []).filter(thread => thread.repo.toLowerCase() === pr.repo.toLowerCase() && thread.number === pr.number)
      .map(thread => ({ kind: 'local' as const, thread, key: `local-${thread.id}`, at: thread.createdAt })),
  ];
  timeline.sort((left, right) => left.at.localeCompare(right.at));

  const showThreads = privateThreads?.show;
  const hiddenThreads = privateThreads === undefined ? 0 : hiddenThreadCount(privateThreads);
  const latestThreads = useRef(privateThreads);
  latestThreads.current = privateThreads;
  useEffect(() => {
    if (onPrivateThreads === undefined || showThreads === undefined) return;
    onPrivateThreads({ show: showThreads, hidden: hiddenThreads, toggle: () => latestThreads.current?.setShow(!showThreads) });
    return () => onPrivateThreads(null);
  }, [hiddenThreads, onPrivateThreads, showThreads]);
  const quote = (body: string) => setQuotedReply(current => ({ id: (current?.id ?? 0) + 1, body }));
  return (
    <ReviewCommentIndex className="pr-overview pull-request-overview">
      {epic !== null && <div className="pr-overview__actions"><PullRequestEpicLink value={epic} /></div>}
      <PullSplitMarks workspaceId={workspaceId} repo={detail.repo} number={detail.number} />
      <PullMetadata detail={detail} contributorsWorkspaceId={contributorsWorkspaceId} onDetailUpdate={onDetailUpdate} />
      {detail.unavailableSections.length > 0 && (
        <div className="pr-unavailable" role="status">
          Some sections are temporarily unavailable: {detail.unavailableSections.join(', ')}.
        </div>
      )}

      <PullSummary key={`${detail.repo.toLowerCase()}#${detail.number}`} repo={detail.repo} number={detail.number} />

      <section className="pr-timeline" aria-label="Pull request activity">
        {epic !== null && <PullRequestEpicCard value={epic} />}
        <DescriptionCard pr={pr} detail={detail}
          onDetailUpdate={onDetailUpdate}
          onQuote={quote} />
        {onRails(timeline.flatMap(item => {
          if (item.kind === 'local') {
            return localReview === undefined ? [] : [{ line: false, node: <div className="pr-timeline__slot" key={item.key}>
              <LocalReviewThreadCard {...localReview} thread={item.thread} />
            </div> }];
          }
          const anchor = item.activities[0].remoteId === null ? undefined : `pr-activity-${item.activities[0].remoteId}`;
          const line = hasLine(item.activities);
          return [
            ...line ? [{ line: true, node: <ActivityLine key={item.key} id={anchor} activities={item.activities} headRef={detail.headRef ?? pr.headRef} pr={pr} /> }] : [],
            ...hasCards(item.activities) ? [{ line: false, node: <div className="pr-timeline__slot" key={`${item.key}:cards`} id={line ? undefined : anchor}>
              <TimelineItem activities={item.activities} viewerLogin={viewerLogin} privateThreads={privateThreads}
                pr={pr} workspaceId={contributorsWorkspaceId} onDetailUpdate={onDetailUpdate} onQuote={quote} />
            </div> }] : [],
          ];
        }))}
        {mergeVerdict != null && state === 'open' && <div className="pr-timeline__slot"><MergeVerdict verdict={mergeVerdict} /></div>}
        <MergeBox pr={pr} detail={detail} onRefresh={onRefresh} onDetailUpdate={onDetailUpdate} conflictFix={conflictFix === undefined ? undefined : { ...conflictFix, authored }} />
      </section>
      <DiscussionComposer
        betterWords
        viewer={viewer}
        workspaceId={contributorsWorkspaceId}
        candidates={mentionCandidates(detail)}
        repository={pr.repo}
        pullRequestNumber={pr.number}
        quotedReply={quotedReply}
        onDraftChange={body => { void saveDraft(pr.repo, pr.number, body); }}
        onClose={state?.toLowerCase() === 'open' && (detail.viewerCanWrite || pr.origin === 'AUTHORED')
          ? async () => {
              await bridge.closePr(pr.repo, pr.number);
              recordAttentionAction(pullRequestAttentionKey(pr), 'update');
              await onRefresh();
            }
          : undefined}
        onSubmit={async body => {
          await submitPullRequestComment(bridge, pr.repo, pr.number, body, onDetailChange);
        }}
      />
    </ReviewCommentIndex>
  );
}

/** What the change does, from the read Home already made of the pull request; reaches neither the host nor a model. */
function PullSummary({ repo, number }: { repo: string; number: number }) {
  const bridge = usePullRequestBridge();
  const [summary, setSummary] = useState<StoredIntent | null>(null);
  useEffect(() => {
    let live = true;
    Promise.resolve().then(() => bridge.findStoredPullRequestIntent(repo, number))
      .then(found => { if (live) setSummary(found); })
      .catch(() => { /* Without a read the page simply has no summary. */ });
    return () => { live = false; };
  }, [bridge, number, repo]);
  return <PullSummaryCard summary={summary} />;
}

type StoredIntent = Awaited<ReturnType<Bridge['findStoredPullRequestIntent']>>;

/** Slate's AI summary Card; nothing without a stored intent. */
export function PullSummaryCard({ summary }: { summary: StoredIntent }) {
  if (summary === null) return null;
  return (
    <section className="pr-ai-summary" aria-label="AI summary">
      <header>
        <Sparkle aria-hidden="true" />
        AI summary
        <time dateTime={summary.at} title={summary.at}>Read {ago(summary.at)}</time>
      </header>
      <p>{summary.intent}</p>
    </section>
  );
}

function DescriptionCard({ pr, detail, onDetailUpdate, onQuote }: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  onDetailUpdate: PullDetailUpdater;
  onQuote: (body: string) => void;
}) {
  const bridge = usePullRequestBridge();
  const actor = detail.author ?? pr.author ?? 'Unknown author';
  const key = `${detail.repo.toLowerCase()}#${detail.number}`;
  const serverBody = detail.body ?? '';
  const [localBody, setLocalBody] = useState<{ key: string; value: string } | null>(null);
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState('');
  const [editBase, setEditBase] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const writeInFlight = useRef(false);
  const body = localBody?.key === key ? localBody.value : serverBody;
  const displayBody = body || 'No description provided.';
  const serverReactions = detail.recentActivity
    .find(activity => activity.eventType === 'description_reactions')?.payload.reactions ?? [];
  const reaction = useReactionAction(
    detail.repo,
    detail.number,
    'pull_request',
    null,
    serverReactions,
    true,
    (reactions, onlyIf) => onDetailUpdate(detail.repo, detail.number, current =>
      updatePullReactionDetail(current, 'pull_request', null, reactions, onlyIf)),
  );
  const [preview, setPreview] = useState(false);
  const editorRef = useRef<HTMLTextAreaElement>(null);
  const canEdit = detail.viewerCanWrite || pr.origin === 'AUTHORED';

  useEffect(() => {
    if (!saving && localBody?.key === key && localBody.value === serverBody) setLocalBody(null);
  }, [key, localBody, saving, serverBody]);

  useEffect(() => {
    setEditing(false);
    setDraft('');
    setEditBase('');
    setError(null);
    writeInFlight.current = false;
    setSaving(false);
  }, [key]);

  const persistBody = async (nextBody: string) => {
    if (writeInFlight.current || nextBody === body) return false;
    const previousLocal = localBody?.key === key ? localBody : null;
    const previousBody = previousLocal?.value ?? detail.body;
    writeInFlight.current = true;
    setSaving(true);
    setError(null);
    setLocalBody({ key, value: nextBody });
    onDetailUpdate(detail.repo, detail.number, current => ({ ...current, body: nextBody }));
    try {
      await bridge.updatePrDescription(detail.repo, detail.number, nextBody);
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      onDetailUpdate(detail.repo, detail.number, current => ({ ...current, body: nextBody }));
      return true;
    }
    catch (failure) {
      onDetailUpdate(detail.repo, detail.number, current => current.body === nextBody
        ? { ...current, body: previousBody }
        : current);
      setLocalBody(current => current?.key === key && current.value === nextBody
        ? previousLocal
        : current);
      setError(`Could not update description. ${errorMessage(failure)}`);
      return false;
    }
    finally {
      writeInFlight.current = false;
      setSaving(false);
    }
  };

  const saveEdit = async () => {
    if (body !== editBase) {
      setError('The description changed while you were editing. Reopen the editor to use the latest version.');
      return;
    }
    setEditing(false);
    if (!await persistBody(draft)) setEditing(true);
  };

  return (
    <article className="pr-card pr-description">
      <CardHeader actor={actor} avatarUrl={detail.authorAvatarUrl} timestamp={detail.createdAt}
        reaction={reaction}
        actions={{
          link: detail.htmlUrl ?? pr.htmlUrl,
          markdown: body,
          onQuote: () => onQuote(body),
          editLabel: 'Edit description',
          onEdit: canEdit ? () => {
            setDraft(body);
            setEditBase(body);
            setError(null);
            setPreview(false);
            setEditing(true);
          } : undefined,
        }} />
      {editing ? (
        <MarkdownEditor className="pr-description-editor" ariaLabel="Pull request description"
          value={draft} onChange={setDraft} repository={detail.repo} busy={saving} autoFocus
          textareaRef={editorRef} preview={preview} onPreviewChange={setPreview} onSubmit={() => { void saveEdit(); }}
          betterWords={<BetterWordsButton text={draft} textareaRef={editorRef} repository={detail.repo} disabled={saving || preview}
            onError={failure => setError(failure === null ? null : errorMessage(failure))} />}>
          <Button variant="ghost" type="button" disabled={saving} onClick={() => {
            setEditing(false);
            setError(null);
          }}>Cancel</Button>
          <Button type="button" disabled={saving || draft === body} onClick={() => { void saveEdit(); }}>Save</Button>
        </MarkdownEditor>
      ) : (
        <Prose className="px-4 py-(--card-pad-y)">
          <MarkdownBody body={displayBody} repository={detail.repo} tasksDisabled={saving}
            onTaskToggle={canEdit ? (taskIndex, checked) => {
              const nextBody = toggleMarkdownTask(body, taskIndex, checked);
              if (nextBody !== body) void persistBody(nextBody);
            } : undefined} />
        </Prose>
      )}
      {error && <div className="pr-description__error" role="alert">{error}</div>}
      <Reactions reactions={reaction?.reactions ?? serverReactions} reaction={reaction} />
    </article>
  );
}

/** A group's cards: a comment, a review's words and inline threads, or a review thread. Whatever else it holds is its ActivityLine. */
export function TimelineItem({ activities, viewerLogin, privateThreads, pr, workspaceId, onDetailUpdate, onQuote }: {
  activities: Activity[];
  viewerLogin?: string;
  privateThreads?: PrivateThreads;
  pr: PullRequestDto;
  workspaceId?: string;
  onDetailUpdate: PullDetailUpdater;
  onQuote?: (body: string) => void;
}) {
  const activity = activities[0];
  if (hasThreads(activities)) {
    return <ReviewGroup activities={activities} viewerLogin={viewerLogin} privateThreads={privateThreads} pr={pr} workspaceId={workspaceId}
      onDetailUpdate={onDetailUpdate} onQuote={onQuote} />;
  }
  if (activity.eventType === 'review_thread') {
    return <ReviewThread activity={activity} viewerLogin={viewerLogin} privateThreads={privateThreads} pr={pr} workspaceId={workspaceId}
      onDetailUpdate={onDetailUpdate} />;
  }
  if (activity.eventType === 'commented' || activity.eventType === 'reviewed') {
    return <CommentCard activity={activity} viewerLogin={viewerLogin} privateThreads={privateThreads} pr={pr}
      onDetailUpdate={onDetailUpdate} onQuote={onQuote} />;
  }
  return null;
}

const hasThreads = (activities: Activity[]) => activities[0].eventType === 'reviewed' && activities.some(item => item.eventType === 'review_thread');

/** Words stay cards, whose head says a review's verdict. A review without words is its verdict, a line on the rail like every other event. */
export function hasLine(activities: Activity[]) {
  const [first] = activities;
  return first.eventType === 'reviewed' ? !first.body?.trim() : first.eventType !== 'commented' && first.eventType !== 'review_thread';
}

export function hasCards(activities: Activity[]) {
  const [first] = activities;
  return first.eventType === 'commented' || first.eventType === 'review_thread' || (first.eventType === 'reviewed' && (hasThreads(activities) || Boolean(first.body?.trim())));
}

/** Lays each run of lines on one Slate rail between the cards. */
export function onRails(entries: { line: boolean; node: ReactElement }[]): ReactNode[] {
  const laid: ReactNode[] = [];
  let run: ReactElement[] = [];
  const close = () => {
    if (run.length > 0) laid.push(<EventRail className="pr-events" key={`rail:${run[0].key}`}>{run}</EventRail>);
    run = [];
  };
  for (const entry of entries) {
    if (entry.line) run.push(entry.node);
    else {
      close();
      laid.push(entry.node);
    }
  }
  close();
  return laid;
}

export function groupTimelineActivities(activities: Activity[]) {
  // An issue names its parent in its own text, which the host also reports as a mention; being tied to it already says so.
  const tied = new Set(activities.filter(({ eventType }) => eventType === 'sub_issue_added' || eventType === 'parent_issue_added').flatMap(({ payload }) => payload.sourceUrl ?? []));
  const candidates = activities.filter(activity => !HIDDEN_TIMELINE_EVENTS.has(activity.eventType)
    && !(activity.eventType === 'cross-referenced' && activity.payload.sourceUrl !== null && tied.has(activity.payload.sourceUrl)));
  const reviewIds = new Set(candidates
    .filter(activity => activity.eventType === 'reviewed' && activity.remoteId !== null)
    .map(activity => activity.remoteId));
  const threadsByReview = new Map<number, Activity[]>();
  candidates.forEach((activity) => {
    const reviewId = reviewIdForThread(activity);
    if (reviewId === null || !reviewIds.has(reviewId)) return;
    const threads = threadsByReview.get(reviewId) ?? [];
    threads.push(activity);
    threadsByReview.set(reviewId, threads);
  });

  return candidates.filter(activity => isVisibleTimelineActivity(activity, threadsByReview)).reduce<Activity[][]>((groups, activity) => {
    const reviewId = reviewIdForThread(activity);
    if (reviewId !== null && threadsByReview.has(reviewId)) return groups;
    if (activity.eventType === 'reviewed' && activity.remoteId !== null) {
      groups.push([activity, ...(threadsByReview.get(activity.remoteId) ?? [])]);
      return groups;
    }
    const previous = groups.at(-1);
    const previousActivity = previous?.at(-1);
    if (previous && previousActivity && canGroupTimelineEvents(previousActivity, activity)) {
      previous.push(activity);
    }
    else {
      groups.push([activity]);
    }
    return groups;
  }, []);
}

function reviewIdForThread(activity: Activity) {
  if (activity.eventType !== 'review_thread') return null;
  return activity.payload.comments.find(comment => comment.inReplyToId === null)?.reviewId
    ?? activity.payload.comments[0]?.reviewId
    ?? null;
}

function canGroupTimelineEvents(previous: Activity, activity: Activity) {
  // Labels added and removed together read as one change.
  const labels = LABEL_EVENT_TYPES.has(activity.eventType) && LABEL_EVENT_TYPES.has(previous.eventType);
  if (activity.actor !== previous.actor || activity.eventType !== previous.eventType && !labels) return false;
  // A run of one author's commits is one line with its commit list.
  if (activity.eventType === 'head_ref_force_pushed' || activity.eventType === 'committed') return true;
  if (!LISTED_EVENT_TYPES.has(activity.eventType) && !labels) return false;
  const previousTime = Date.parse(previous.timestamp ?? '');
  const activityTime = Date.parse(activity.timestamp ?? '');
  return Number.isFinite(previousTime)
    && Number.isFinite(activityTime)
    && activityTime - previousTime >= 0
    && activityTime - previousTime <= TIMELINE_EVENT_GROUP_WINDOW_MS;
}

function isVisibleTimelineActivity(activity: Activity, threadsByReview: Map<number, Activity[]>) {
  return !(activity.eventType === 'reviewed'
    && activity.payload.state?.toUpperCase() === 'COMMENTED'
    && !activity.body?.trim()
    && (activity.remoteId === null || !threadsByReview.has(activity.remoteId)));
}

/** What an event's line says: its icon on the rail, who did what to which, and at most one attachment. */
export function activityLine(activities: Activity[], pr: Pick<PullRequestDto, 'repo' | 'number'>, headRef: string | null, webBaseUrl = 'https://github.com'):
  { icon: ReactNode; tone: TimelineTone; actor: ReactNode; action: ReactNode; attachment: ReactNode } {
  const activity = activities[0];
  const { payload } = activity;
  const commits = activity.eventType === 'committed';
  const login = commits ? activity.actor : displayActor(activity.actor || 'github');
  const actor = login ? <>
    {/* Without a GitHub user a commit's actor is the git author's name, which has no profile to open. */}
    {!commits || payload.actorAvatarUrl ? <UserAvatar login={login} avatarUrl={payload.actorAvatarUrl} inline leads /> : login}
    {payload.actorBot && <> <span className="pr-bot">bot</span></>}
  </> : undefined;
  let action: ReactNode;
  let attachment: ReactNode = null;
  if (commits) {
    const verb = activities.length === 1 ? 'committed' : `added ${activities.length} commits`;
    action = login ? verb : verb.charAt(0).toUpperCase() + verb.slice(1);
    attachment = <TimelineCommits commits={activities.map(commit => ({ sha: commit.payload.commitSha ?? '',
      message: commit.payload.commitMessage?.split('\n')[0] ?? 'Committed' }))} />;
  }
  else if (activity.eventType === 'reviewed') {
    const verdict = reviewVerdict(payload);
    action = verdict === null ? 'reviewed' : <span title={verdict.title}>{verdict.words}</span>;
  }
  else {
    action = eventText(activity, activities, headRef, webBaseUrl);
    if (activity.eventType.startsWith('sub_issue_') && activities.length > 1 && activities.every(each => each.payload.sourceNumber !== null)) {
      attachment = <TimelineRefs refs={activities.map(each => ({ id: `#${each.payload.sourceNumber}`, title: <SourceLink payload={each.payload} /> }))} />;
    }
    if (activity.eventType === 'removed_from_merge_queue') attachment = <MergeQueueRemoval activity={activity} repo={pr.repo} number={pr.number} />;
  }
  const [icon, tone] = eventIcon(activity);
  return { icon, tone, actor, action, attachment };
}

/** An issue's own outcomes, where a pull request's icon would be wrong. */
const ISSUE_ICONS: Partial<Record<string, [ReactNode, TimelineTone]>> = { closed: [<CircleCheck key="closed" />, 'merged'], reopened: [<CircleDot key="reopened" />, 'success'] };

/** One of the small events as Slate's timeline draws it, with its time; with `issue`, of the issue `pr` names. */
export function ActivityLine({ id, activities, headRef, pr, issue = false }: {
  id?: string; activities: Activity[]; headRef: string | null; pr: Pick<PullRequestDto, 'repo' | 'number'>; issue?: boolean;
}) {
  const { server } = useHostingPresentation();
  const activity = activities[0];
  const { icon: usual, tone: usualTone, actor, action, attachment } = activityLine(activities, pr, headRef, server?.webBaseUrl);
  const [icon, tone] = (issue ? ISSUE_ICONS[activity.eventType] : undefined) ?? [usual, usualTone];
  return (
    <EventItem id={id} icon={icon} tone={tone} actor={actor} action={action}
      time={activity.timestamp ? relativeTime(activity.timestamp) : undefined} dateTime={activity.timestamp ?? undefined}>
      {attachment}
    </EventItem>
  );
}

/** The node of an event's line; tone only for outcomes, as Slate's timeline uses it. */
function eventIcon({ eventType, payload }: Activity): [ReactNode, TimelineTone] {
  switch (eventType) {
    case 'committed': return [<GitCommitHorizontal />, 'neutral'];
    case 'reviewed': {
      const verdict = reviewVerdict(payload);
      return verdict === null ? [<Eye />, 'neutral'] : [<verdict.Icon />, verdict.tone];
    }
    case 'review_requested':
    case 'review_request_removed': return [<Eye />, 'neutral'];
    case 'labeled':
    case 'unlabeled': return [<Tag />, 'neutral'];
    case 'renamed': return [<Pencil />, 'neutral'];
    case 'cross-referenced': return [<Link />, 'neutral'];
    case 'sub_issue_added':
    case 'sub_issue_removed':
    case 'parent_issue_added':
    case 'parent_issue_removed': return [<ListTree />, 'neutral'];
    case 'assigned':
    case 'unassigned': return [<UserRound />, 'neutral'];
    case 'commented':
    case 'review_thread': return [<MessageSquare />, 'neutral'];
    case 'milestoned':
    case 'demilestoned': return [<Milestone />, 'neutral'];
    case 'head_ref_force_pushed':
    case 'head_ref_deleted': return [<GitBranch />, 'neutral'];
    case 'added_to_merge_queue':
    case 'removed_from_merge_queue':
    case 'auto_merge_enabled':
    case 'auto_rebase_enabled':
    case 'auto_squash_enabled':
    case 'auto_merge_disabled': return [<GitMerge />, 'neutral'];
    case 'merged': return [<GitMerge />, 'merged'];
    case 'closed': return [<GitPullRequestClosed />, 'destructive'];
    case 'reopened': return [<GitPullRequest />, 'success'];
    case 'ci_autofix': return [<Bot />, 'neutral'];
    default: return [<CircleDot />, 'neutral'];
  }
}

function CommentCard({ activity, viewerLogin, privateThreads, pr, onDetailUpdate, onQuote }: {
  activity: Activity;
  viewerLogin?: string;
  privateThreads?: PrivateThreads;
  pr: PullRequestDto;
  onDetailUpdate: PullDetailUpdater;
  onQuote?: (body: string) => void;
}) {
  const actor = displayActor(activity.actor || 'github');
  const body = activity.body?.trim() ? activity.body : null;
  const [editDraft, setEditDraft] = useState<string | null>(null);
  const commentId = activity.remoteId;
  const canEdit = body !== null && commentId !== null && isViewerComment(activity.actor, viewerLogin);
  const reaction = useReactionAction(
    pr.repo,
    pr.number,
    'issue_comment',
    activity.remoteId,
    activity.payload.reactions,
    activity.eventType === 'commented' && activity.remoteId !== null,
    (reactions, onlyIf) => onDetailUpdate(pr.repo, pr.number, current =>
      updatePullReactionDetail(current, 'issue_comment', activity.remoteId, reactions, onlyIf)),
  );
  // The backend resolves review: keys from the same reviewed event this card renders.
  const threadKey = privateThreads === undefined || body === null || commentId === null ? null
    : privateThreadKey(activity.eventType === 'reviewed' ? 'review' : 'issue_comment', commentId);
  const verdict = reviewVerdict(activity.payload);
  // The bar can point at a comment; the Assistant reads its words from the pull request's discussion, never from the bar.
  const card = useRef<HTMLElement>(null);
  usePointTarget(card, body === null ? null : { kind: 'comment', ref: pullRef(pr.repo, pr.number), label: `${actor}’s comment` });
  if (!body) {
    return <article className="pr-card pr-review-event">
      <CardHeader actor={actor} avatarUrl={activity.payload.actorAvatarUrl} bot={activity.payload.actorBot}
        timestamp={activity.timestamp} verdict={verdict} reaction={reaction} />
    </article>;
  }
  const indexTarget = commentIndexTarget(activity.payload.actorBot ? 'agent' : 'human', actor, body);
  if (privateThreads !== undefined && threadKey !== null && privateThreads.forward === threadKey) {
    return (
      <div className="pr-card pr-private-card" {...indexTarget}>
        <PrivateThreadForward threads={privateThreads} threadKey={threadKey} author={actor} avatarUrl={activity.payload.actorAvatarUrl}
          timestamp={activity.timestamp} body={body} repository={pr.repo} viewerLogin={viewerLogin} />
      </div>
    );
  }
  return (
    <article ref={card} className="pr-card pr-comment-card" {...indexTarget}>
      <CardHeader actor={actor} avatarUrl={activity.payload.actorAvatarUrl} bot={activity.payload.actorBot} timestamp={activity.timestamp} verdict={verdict}
        reaction={reaction}
        tools={privateThreads !== undefined && threadKey !== null && <PrivateThreadControls threads={privateThreads} threadKey={threadKey}
          own={isViewerComment(activity.actor, viewerLogin)} comment={{ author: actor, body, url: activity.payload.htmlUrl ?? pr.htmlUrl, location: null }} />}
        actions={{ link: activity.payload.htmlUrl ?? pr.htmlUrl, markdown: body,
          onQuote: onQuote && (() => onQuote(body)), onEdit: canEdit ? () => setEditDraft(body) : undefined }} />
      <div className="pr-comment-card__body">
        {editDraft !== null && commentId !== null
          ? <CommentEditor pr={pr} target={activity.eventType === 'reviewed' ? 'review' : 'issue_comment'} commentId={commentId}
            body={body} draft={editDraft} onDraftChange={setEditDraft} onDetailUpdate={onDetailUpdate} onClose={() => setEditDraft(null)} />
          : <Words><MarkdownBody body={body} repository={pr.repo} /></Words>}
        {privateThreads !== undefined && threadKey !== null && <PrivateThreadTab threads={privateThreads} threadKey={threadKey} />}
      </div>
      <Reactions reactions={reaction?.reactions ?? activity.payload.reactions} reaction={reaction} />
    </article>
  );
}

function ReviewGroup({ activities, viewerLogin, privateThreads, pr, workspaceId, onDetailUpdate, onQuote }: {
  activities: Activity[];
  viewerLogin?: string;
  privateThreads?: PrivateThreads;
  pr: PullRequestDto;
  workspaceId?: string;
  onDetailUpdate: PullDetailUpdater;
  onQuote?: (body: string) => void;
}) {
  const review = activities[0];
  return (
    <section className="pr-review-group">
      {review.body?.trim() && (
        <CommentCard activity={review} viewerLogin={viewerLogin} privateThreads={privateThreads} pr={pr} onDetailUpdate={onDetailUpdate} onQuote={onQuote} />
      )}
      {activities.slice(1).map(thread => (
        <ReviewThread key={thread.remoteId ?? `${thread.timestamp}-${thread.payload.path}`} activity={thread} privateThreads={privateThreads}
          viewerLogin={viewerLogin} pr={pr} workspaceId={workspaceId} onDetailUpdate={onDetailUpdate} />
      ))}
    </section>
  );
}

export function updateReviewThreadResolution(
  detail: PullRequestDetailDto,
  activityId: number | null,
  rootCommentId: number,
  resolved: boolean,
  onlyIfResolved?: boolean,
) {
  return {
    ...detail,
    recentActivity: detail.recentActivity.map(candidate => {
      const matches = candidate.eventType === 'review_thread'
        && (activityId !== null
          ? candidate.remoteId === activityId
          : candidate.payload.comments.some(comment => comment.remoteId === rootCommentId));
      if (!matches || (onlyIfResolved !== undefined && candidate.payload.resolved !== onlyIfResolved)) {
        return candidate;
      }
      return { ...candidate, payload: { ...candidate.payload, resolved } };
    }),
  };
}

export function ReviewThread({ activity, viewerLogin, privateThreads, pr, workspaceId, onDetailUpdate, showCode = true, pendingReview }: {
  activity: Activity;
  viewerLogin?: string;
  privateThreads?: PrivateThreads;
  pr: PullRequestDto;
  workspaceId?: string;
  onDetailUpdate: PullDetailUpdater;
  showCode?: boolean;
  pendingReview?: React.ContextType<typeof PendingReviewComments>;
}) {
  const bridge = usePullRequestBridge();
  const desk = useContext(HomeCardActions)?.desk?.(activity);
  const { payload } = activity;
  const hostPending = useContext(PendingReviewComments);
  const draft = pendingReview ?? hostPending;
  const pending = draft?.target?.repo.toLowerCase() === pr.repo.toLowerCase() && draft.target.number === pr.number ? draft : null;
  const [replying, setReplying] = useReviewDraft(`remote:${activity.remoteId}:replying`, false);
  const [body, setBody] = useReviewDraft(`remote:${activity.remoteId}:body`, '');
  const [preview, setPreview] = useState(false);
  const [posting, setPosting] = useState(false);
  const staging = useAsyncAction();
  const busy = posting || staging.busy;
  const [changingResolution, setChangingResolution] = useState(false);
  const [optimisticResolved, setOptimisticResolved] = useState<boolean | null>(null);
  const [edit, setEdit] = useReviewDraft<{ commentId: number; draft: string } | null>(`remote:${activity.remoteId}:edit`, null);
  const [error, setError] = useState('');
  const [drafting, setDrafting] = useState(false);
  // The editor holds the agent's draft until the user chooses to post it or add it to a review.
  const [drafted, setDrafted] = useState(false);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const resolutionInFlight = useRef(false);
  const targetLine = payload.line ?? payload.originalLine;
  // The bar can point at a thread by where it is; the Assistant reads its words from the pull request's discussion.
  const thread = useRef<HTMLElement>(null);
  const opener = payload.comments.find(comment => comment.inReplyToId === null) ?? payload.comments[0];
  usePointTarget(thread, opener === undefined ? null : { kind: 'comment', ref: pullRef(pr.repo, pr.number),
    label: `${displayActor(opener.actor || 'github')}’s comment on ${threadLocation(payload.path, targetLine, payload.side,
      payload.line === null ? payload.originalStartLine : payload.startLine)}` });
  const commentedLines = showCode ? threadCodeLines(payload) : [];
  const suggestion = reviewThreadSuggestion(payload);
  const rootCommentId = payload.comments.find(comment => comment.inReplyToId === null)?.remoteId
    ?? payload.comments[0]?.remoteId;
  const pendingReplies = pending?.comments.filter(comment => comment.replyToCommentId === rootCommentId) ?? [];
  const resolved = optimisticResolved ?? payload.resolved;
  const startLine = payload.line === null ? payload.originalStartLine : payload.startLine;
  const sidePrefix = payload.side === 'LEFT' ? 'L' : payload.side === 'RIGHT' ? 'R' : '';
  const isRange = startLine !== null && startLine !== targetLine;
  const location = showCode
    ? <ReviewThreadCodeTitle path={payload.path} line={targetLine} startLine={startLine} />
    : <span className="lrc__title">{targetLine === null
      ? <span>Comment on file</span>
      : <span>Comment on {isRange ? 'lines' : 'line'} <strong>{isRange ? `${sidePrefix}${startLine}–` : ''}{sidePrefix}{targetLine}</strong></span>}</span>;
  const submit = async () => {
    if (!rootCommentId || !body.trim()) return;
    setPosting(true);
    setError('');
    try {
      const detail = await bridge.replyToReviewComment(pr.repo, pr.number, rootCommentId, body.trim());
      // The answer already holds the reply in its thread, so the page shows it without reading the pull request again.
      onDetailUpdate(pr.repo, pr.number, () => detail);
      recordAttentionAction(pullRequestAttentionKey(pr), 'comment');
    }
    catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not post reply.');
      setPosting(false);
      return;
    }
    setBody('');
    setPreview(false);
    setReplying(false);
    setPosting(false);
    setDrafted(false);
  };
  const changeResolution = async () => {
    if (!rootCommentId || resolutionInFlight.current) return;
    const previous = resolved;
    const desired = !previous;
    resolutionInFlight.current = true;
    setChangingResolution(true);
    setOptimisticResolved(desired);
    setError('');
    onDetailUpdate(pr.repo, pr.number, current => updateReviewThreadResolution(
      current, activity.remoteId, rootCommentId, desired));
    try {
      await bridge.setReviewThreadResolved(pr.repo, pr.number, rootCommentId, desired);
      recordAttentionAction(pullRequestAttentionKey(pr), 'update');
      onDetailUpdate(pr.repo, pr.number, current => updateReviewThreadResolution(
        current, activity.remoteId, rootCommentId, desired));
    }
    catch (cause) {
      onDetailUpdate(pr.repo, pr.number, current => updateReviewThreadResolution(
        current, activity.remoteId, rootCommentId, previous, desired));
      setError(cause instanceof Error ? cause.message : `Could not ${previous ? 'unresolve' : 'resolve'} thread.`);
    }
    setOptimisticResolved(null);
    resolutionInFlight.current = false;
    setChangingResolution(false);
  };
  const quoteReply = (quotedBody: string) => {
    setBody(current => appendQuotedReply(current, quotedBody));
    setPreview(false);
    setError('');
    setReplying(true);
    focusComposer(textareaRef);
  };
  const draftWithAgent = async (thread: TaskDiscussionDto, author: string) => {
    if (privateThreads === undefined || drafting) return;
    privateThreads.setForward(null);
    setDrafting(true);
    setError('');
    try {
      const text = thread.replyDraft ?? await privateThreads.draftReply(thread);
      // The draft can take many seconds; if the user started typing elsewhere meanwhile, the caret stays there.
      const active = document.activeElement;
      const typingElsewhere = active !== textareaRef.current && active instanceof HTMLElement
        && (active.isContentEditable || active instanceof HTMLTextAreaElement || active instanceof HTMLInputElement);
      setBody(current => withMention(current, text, author));
      setReplying(true);
      setPreview(false);
      setDrafted(true);
      if (!typingElsewhere) focusComposer(textareaRef);
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setDrafting(false);
    }
  };
  const addToReview = async () => {
    if (!pending || !rootCommentId || !body.trim()) return;
    await pending.onChange({ kind: 'add', comment: {
      replyToCommentId: rootCommentId, body: body.trim(), path: payload.path ?? '',
      line: targetLine ?? 1, side: payload.side === 'LEFT' ? 'LEFT' : 'RIGHT',
      startLine: null, startSide: null, commitId: null,
    } });
    discard();
  };
  const discard = () => { setReplying(false); setBody(''); setPreview(false); setError(''); setDrafted(false); };
  const openDesk = desk?.onOpen;
  const controls = desk !== undefined ? desk.slot ?? (
    <footer className="lrc__foot">
      {openDesk !== undefined && <>
        <button className="lrc__action" type="button" disabled={!rootCommentId} onClick={() => openDesk('reply')}>Reply</button>
        <button className="lrc__action" type="button" disabled={!rootCommentId} onClick={() => openDesk('ask')}>Ask privately</button>
      </>}
      {desk.resolve}
    </footer>
  ) : drafting ? (
    <footer className="lrc__foot pr-thread-draft" role="status">
      <span className="sh-spinner is-spinning"><LoaderCircle className="pr-task-spinner" size={14} aria-hidden="true" /></span> Agent is drafting a reply from your private thread…
    </footer>
  ) : replying ? (
    <footer className="lrc__foot is-composing">
      <MarkdownEditor value={body} onChange={setBody} repository={pr.repo} suggestion={suggestion}
        textareaRef={textareaRef} autoFocus={!drafted} preview={preview} onPreviewChange={setPreview}
        ariaLabel="Reply to review thread" placeholder="Reply to this thread…" busy={busy} error={error || staging.error}
        // Agent drafts require an explicit button click, never the private composer's send key.
        onSubmit={drafted ? undefined : () => { void submit(); }}
        header={drafted && <div className="pr-thread-draft__head">
          <span className="pr-thread-draft__badge">Draft · not posted</span>
          <span>Written by the agent from your private thread. Edit it before you post.</span>
        </div>}
        destination={drafted ? 'Posts as you' : undefined}
        betterWords={<BetterWordsButton text={body} textareaRef={textareaRef} repository={pr.repo} workspaceId={workspaceId} disabled={preview || busy}
          onError={failure => setError(failure === null ? '' : errorMessage(failure))} />}>
        <Button variant="ghost" type="button" disabled={busy} onClick={discard}>{drafted ? 'Discard' : 'Cancel'}</Button>
        {pending && pr.state?.toLowerCase() === 'open' && <Button variant="outline" type="button" disabled={busy || !body.trim()}
          onClick={() => { void staging.run(addToReview); }}>Add to review</Button>}
        <Button type="button" disabled={busy || !body.trim()} onClick={() => { void submit(); }}>
          {drafted ? posting ? 'Commenting…' : 'Comment' : posting ? 'Replying…' : 'Reply'}</Button>
      </MarkdownEditor>
    </footer>
  ) : (
    <footer className="lrc__foot">
      <button className="lrc__ask" type="button" disabled={!rootCommentId}
        onClick={() => { setError(''); setPreview(false); setReplying(true); }}>Reply</button>
      {(error || staging.error) && <span className="pr-thread-reply__error" role="alert">{error || staging.error}</span>}
      {pendingReplies.map((comment, index) => <button key={index} className="lrc__action" type="button"
        title={comment.body} aria-label={`Remove pending reply${pendingReplies.length > 1 ? ` ${index + 1}` : ''}`}
        disabled={busy} onClick={() => { void staging.run(async () => { await pending?.onChange(changeSavedComment(comment, null)); }); }}>
        {pendingReplies.length > 1 ? `Remove reply ${index + 1}` : 'Remove'}
      </button>)}
      <ResolveButton resolved={resolved} disabled={!rootCommentId || changingResolution} onClick={() => { void changeResolution(); }} />
    </footer>
  );
  const commentLocation = threadLocation(payload.path, targetLine, payload.side, startLine);
  const indexLabel = `${commentLocation} · ${resolved ? 'Resolved' : 'Open'} · ${payload.outdated ? 'Outdated · ' : ''}`;
  return (
    <ReviewThreadCard ref={thread} title={location}
      resolved={resolved} outdated={payload.outdated}
      badges={pendingReplies.length > 0 && <span className="pull-diff-pending__badge">Pending</span>}
      code={commentedLines.length > 0 && <CodeExcerpt path={payload.path} lines={commentedLines} />} controls={controls}>
      {payload.comments.map(comment => <ThreadComment comment={comment} fallbackUrl={payload.htmlUrl ?? pr.htmlUrl} suggestion={suggestion}
        location={commentLocation} indexLabel={indexLabel}
        viewerLogin={viewerLogin} pr={pr} onDetailUpdate={onDetailUpdate} onQuote={desk === undefined ? quoteReply : undefined} edit={edit} onEditChange={setEdit}
        privateThreads={privateThreads}
        onDraftReply={rootCommentId === undefined || rootCommentId === null ? undefined
          : thread => { void draftWithAgent(thread, displayActor(comment.actor ?? '')); }}
        key={comment.remoteId ?? comment.timestamp} />)}
      {pendingReplies.map((comment, index) => (
        <ReviewThreadMessage key={index} timestamp={null}
          author={viewerLogin ? <UserAvatar login={viewerLogin} size={20} showLogin /> : <strong>You</strong>}>
          <Prose><MarkdownBody body={comment.body} repository={pr.repo} /></Prose>
        </ReviewThreadMessage>
      ))}
    </ReviewThreadCard>
  );
}

function ThreadComment({ comment, fallbackUrl, suggestion, viewerLogin, pr, onDetailUpdate, onQuote, edit, onEditChange, privateThreads, onDraftReply, location, indexLabel }: {
  comment: PullTimelineCommentDto;
  location: string;
  privateThreads?: PrivateThreads;
  onDraftReply?: (thread: TaskDiscussionDto) => void;
  fallbackUrl: string;
  suggestion?: SuggestionBase;
  indexLabel: string;
  viewerLogin?: string;
  pr: PullRequestDto;
  onDetailUpdate: PullDetailUpdater;
  onQuote?: (body: string) => void;
  edit: { commentId: number; draft: string } | null;
  onEditChange: (edit: { commentId: number; draft: string } | null) => void;
}) {
  const commentId = comment.remoteId;
  const canEdit = Boolean(comment.body) && commentId !== null && isViewerComment(comment.actor, viewerLogin);
  const editDraft = commentId !== null && edit?.commentId === commentId ? edit.draft : null;
  const reaction = useReactionAction(
    pr.repo,
    pr.number,
    'review_comment',
    comment.remoteId,
    comment.reactions,
    comment.remoteId !== null,
    (reactions, onlyIf) => onDetailUpdate(pr.repo, pr.number, current =>
      updatePullReactionDetail(current, 'review_comment', comment.remoteId, reactions, onlyIf)),
  );
  const threadKey = privateThreads === undefined || commentId === null || !comment.body ? null : privateThreadKey('review_comment', commentId);
  const indexTarget = commentIndexTarget(comment.actorBot ? 'agent' : 'human', `${comment.actor ?? 'github'} · ${indexLabel}`, comment.body ?? '');
  if (privateThreads !== undefined && threadKey !== null && privateThreads.forward === threadKey) {
    return <div {...indexTarget}>
      <PrivateThreadForward threads={privateThreads} threadKey={threadKey} author={displayActor(comment.actor ?? 'github')}
      avatarUrl={comment.actorAvatarUrl} timestamp={comment.timestamp} body={comment.body ?? ''} repository={pr.repo}
      viewerLogin={viewerLogin} onDraftReply={onDraftReply} /></div>;
  }
  return (
    <ReviewThreadMessage timestamp={comment.timestamp}
      attributes={indexTarget} author={<>
        <UserAvatar login={comment.actor ?? 'github'} avatarUrl={comment.actorAvatarUrl} size={20} showLogin />
        {comment.actorBot && <span className="pr-bot">bot</span>}
      </>}
      menu={<>{reaction && <ReactionPicker action={reaction} />}
        {privateThreads !== undefined && threadKey !== null && <PrivateThreadControls threads={privateThreads} threadKey={threadKey}
          own={isViewerComment(comment.actor, viewerLogin)}
          comment={{ author: displayActor(comment.actor ?? 'github'), body: comment.body ?? '', url: comment.htmlUrl ?? fallbackUrl, location }} />}
        {comment.body && <CardActionsMenu actions={{
          link: comment.htmlUrl ?? fallbackUrl,
          markdown: comment.body,
          onQuote: onQuote && (() => onQuote(comment.body ?? '')),
          onEdit: canEdit && commentId !== null ? () => onEditChange({ commentId, draft: comment.body ?? '' }) : undefined,
        }} />}</>}
      reactions={<Reactions reactions={reaction?.reactions ?? comment.reactions} reaction={reaction} />}>
      {comment.body && (editDraft !== null && commentId !== null
        ? <CommentEditor pr={pr} target="review_comment" commentId={commentId} body={comment.body} suggestion={suggestion}
          draft={editDraft} onDraftChange={draft => onEditChange({ commentId, draft })}
          onDetailUpdate={onDetailUpdate} onClose={() => onEditChange(null)} />
        : <Words><MarkdownBody body={comment.body} repository={pr.repo} suggestion={suggestion} /></Words>)}
      {privateThreads !== undefined && threadKey !== null && <PrivateThreadTab threads={privateThreads} threadKey={threadKey} />}
    </ReviewThreadMessage>
  );
}

/** GitHub stores web-typed comments with CRLF, but a textarea only ever yields LF. */
export function canUpdateComment(draft: string, body: string) {
  return draft.trim() !== '' && draft.replaceAll('\r\n', '\n') !== body.replaceAll('\r\n', '\n');
}

/**
 * Edits a posted comment in place. The owner seeds `draft` from the body once, when Edit is chosen, so a
 * refresh that changes the body never clobbers it.
 */
export function CommentEditor({ pr, target, commentId, body, draft, suggestion, onDraftChange, onDetailUpdate, onClose }: {
  pr: PullRequestDto;
  target: PullCommentTarget;
  commentId: number;
  body: string;
  draft: string;
  suggestion?: SuggestionBase;
  onDraftChange: (draft: string) => void;
  onDetailUpdate: PullDetailUpdater;
  onClose: () => void;
}) {
  const bridge = usePullRequestBridge();
  const [preview, setPreview] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const canSave = !saving && canUpdateComment(draft, body);
  const save = async () => {
    if (!canSave) return;
    setSaving(true);
    setError('');
    try {
      const response = await bridge.editPrComment(pr.repo, pr.number, target, commentId, draft);
      recordAttentionAction(pullRequestAttentionKey(pr), 'update');
      onDetailUpdate(pr.repo, pr.number, current => mergePullRequestWriteDetail(current, response));
      onClose();
    }
    catch (failure) {
      setError(`Could not update comment. ${errorMessage(failure)}`);
      setSaving(false);
    }
  };
  return (
    <MarkdownEditor value={draft} onChange={onDraftChange} repository={pr.repo} suggestion={suggestion}
      textareaRef={textareaRef} autoFocus ariaLabel="Edit comment" preview={preview} onPreviewChange={setPreview}
      busy={saving} error={error} onSubmit={() => { void save(); }}
      betterWords={<BetterWordsButton text={draft} textareaRef={textareaRef} repository={pr.repo} disabled={saving || preview}
        onError={failure => setError(failure === null ? '' : errorMessage(failure))} />}>
      <Button variant="ghost" type="button" disabled={saving} onClick={onClose}>Cancel</Button>
      <Button type="button" disabled={!canSave} onClick={() => { void save(); }}>{saving ? 'Updating…' : 'Update comment'}</Button>
    </MarkdownEditor>
  );
}

const codeLine = (row: DiffRow, left: boolean): ReviewCommentLine => ({
  lineNumber: left ? row.oldLine : row.newLine,
  prefix: row.kind === 'add' ? '+' : row.kind === 'del' ? '-' : ' ',
  text: row.content,
});

/** The commented lines of a range, read from a thread's diff_hunk or from a whole-file patch of several hunks. */
export function commentedCodeLines(patch: string | null, side: string | null, startLine: number | null, endLine: number | null): ReviewCommentLine[] {
  if (endLine === null) return [];
  const left = side?.toUpperCase() === 'LEFT';
  const first = startLine ?? endLine;
  return parseUnifiedDiff(patch).flatMap(hunk => hunk.rows)
    .map(row => codeLine(row, left))
    .filter(line => line.lineNumber !== null && line.lineNumber >= first && line.lineNumber <= endLine);
}

/** A one-line thread's card shows this many rows above its line, where its diff_hunk has them. */
const ROWS_ABOVE = 5;

/** The code a thread's card shows, as GitHub shows a thread: a range just its lines, one line marked under the rows above it. */
export function threadCodeLines(payload: PullTimelinePayloadDto): ReviewCommentLine[] {
  const range = threadHunkRange(payload);
  if (range === null || range.start !== range.end) return threadCommentedLines(payload);
  const left = payload.side?.toUpperCase() === 'LEFT';
  const rows = parseUnifiedDiff(payload.diffHunk).flatMap(hunk => hunk.rows);
  const at = rows.findIndex(row => (left ? row.oldLine : row.newLine) === range.end);
  const first = Math.max(0, at - ROWS_ABOVE);
  return at === -1 ? [] : rows.slice(first, at + 1).map((row, index) => ({ ...codeLine(row, false), oldLine: row.oldLine, covered: first + index === at }));
}

/** A thread's range in its own diff_hunk, which GitHub records as the diff at the comment's original commit. */
function threadHunkRange(payload: PullTimelinePayloadDto): { start: number; end: number } | null {
  const end = payload.originalLine ?? payload.line;
  if (end === null) return null;
  return { start: (payload.originalLine !== null ? payload.originalStartLine : payload.startLine) ?? end, end };
}

/** The code a review thread comments on, as its diff_hunk recorded it. */
export function threadCommentedLines(payload: PullTimelinePayloadDto): ReviewCommentLine[] {
  const range = threadHunkRange(payload);
  return range === null ? [] : commentedCodeLines(payload.diffHunk, payload.side, range.start, range.end);
}

/** The head-side lines a RIGHT review thread's suggestion replaces. */
export function reviewThreadSuggestion(payload: PullTimelinePayloadDto): SuggestionBase | undefined {
  const range = threadHunkRange(payload);
  if (payload.side?.toUpperCase() !== 'RIGHT' || !payload.diffHunk || range === null) return undefined;
  const lines = threadCommentedLines(payload);
  return {
    startLine: payload.line !== null ? payload.startLine ?? payload.line : range.start,
    lines: lines.length > 0 && lines.length === range.end - range.start + 1 ? lines.map(line => line.text) : null,
  };
}

/** The other issue or pull request an event names. */
function SourceLink({ payload }: { payload: PullTimelinePayloadDto }) {
  return <GitHubReferenceLink href={payload.sourceUrl}>{payload.sourceTitle ?? `#${payload.sourceNumber ?? ''}`}</GitHubReferenceLink>;
}

function eventText(activity: Activity, activities: Activity[], headRef: string | null, webBaseUrl: string) {
  const p = activity.payload;
  switch (activity.eventType) {
    case 'labeled':
    case 'unlabeled': {
      const changes = ([['added', 'labeled'], ['removed', 'unlabeled']] as const)
        .map(([verb, type]) => ({ verb, labels: activities.filter(each => each.eventType === type) })).filter(({ labels }) => labels.length > 0);
      return changes.map(({ verb, labels }, index) => <Fragment key={verb}>{index > 0 && ' and '}{verb}{labels.map(label =>
        <Fragment key={label.remoteId ?? label.payload.label}>{' '}<LabelBadge name={label.payload.label ?? 'label'} color={label.payload.labelColor} /></Fragment>)}</Fragment>);
    }
    case 'renamed': return <>changed the title from <del>{p.renameFrom}</del> to <strong>{p.renameTo}</strong></>;
    case 'cross-referenced': return <>mentioned this in <SourceLink payload={p} /></>;
    case 'sub_issue_added':
    case 'sub_issue_removed': {
      const verb = activity.eventType === 'sub_issue_added' ? 'added' : 'removed';
      return activities.length > 1 ? <>{verb} {activities.length} sub-issues</> : p.sourceNumber === null ? <>{verb} a sub-issue</> : <>{verb} the sub-issue <SourceLink payload={p} /></>;
    }
    case 'parent_issue_added': return p.sourceNumber === null ? <>added a parent issue</> : <>added this to <SourceLink payload={p} /></>;
    case 'parent_issue_removed': return p.sourceNumber === null ? <>removed the parent issue</> : <>removed this from <SourceLink payload={p} /></>;
    case 'review_requested': {
      const reviewers = [...new Set(activities
        .map(item => item.payload.requestedReviewer)
        .filter((reviewer): reviewer is string => typeof reviewer === 'string' && reviewer.length > 0))]
        .sort((left, right) => left.localeCompare(right));
      if (reviewers.length === 0) return <>requested a review</>;
      return <>requested a review from {reviewers.slice(0, 3).map((reviewer, index) => {
        const [owner, team] = reviewer.split('/');
        const href = team ? `${webBaseUrl}/orgs/${encodeURIComponent(owner)}/teams/${encodeURIComponent(team)}`
          : `${webBaseUrl}/${encodeURIComponent(reviewer)}`;
        return <span key={reviewer}>{index === 0 ? '' : index === reviewers.length - 1 ? ' and ' : ', '}
          <a href={href} onClick={event => { event.preventDefault(); void openWebLink(href); }}><PersonLogin login={reviewer} within /></a>
        </span>;
      })}{reviewers.length > 3 && ` and ${reviewers.length - 3} other ${reviewers.length === 4 ? 'reviewer' : 'reviewers'}`}</>;
    }
    case 'review_request_removed': return <>removed a review request</>;
    case 'assigned': return <>assigned{p.assignee ? <> <strong>{p.assignee}</strong></> : null}</>;
    case 'unassigned': return <>unassigned{p.assignee ? <> <strong>{p.assignee}</strong></> : null}</>;
    case 'milestoned': return <>added this to the <strong>{p.milestoneTitle}</strong> milestone</>;
    case 'demilestoned': return <>removed this from the <strong>{p.milestoneTitle}</strong> milestone</>;
    case 'added_to_merge_queue': return <>added this to the merge queue</>;
    case 'removed_from_merge_queue': return <>removed this from the merge queue</>;
    case 'auto_merge_enabled':
    case 'auto_rebase_enabled':
    case 'auto_squash_enabled': return <>enabled merge when ready</>;
    case 'auto_merge_disabled': return <>cancelled merge when ready</>;
    case 'head_ref_force_pushed': return <>force-pushed the branch{activities.length > 1 ? ` ${activities.length} times` : ''}</>;
    case 'head_ref_deleted': return <>deleted the {headRef ? <TimelineCode>{headRef}</TimelineCode> : 'head'} branch</>;
    case 'convert_to_draft': return <>converted this pull request to draft</>;
    case 'ready_for_review': return <>marked this pull request ready for review</>;
    case 'closed': return <>closed this</>;
    case 'merged': return <>merged</>;
    case 'reopened': return <>reopened this</>;
    case 'review_thread': return <>commented</>;
    case 'system':
    case 'system_note':
    case 'ci_autofix': return <>{activity.body ?? 'updated this pull request'}</>;
    default: return <>{activity.eventType.replaceAll('_', ' ')}</>;
  }
}

type CardActions = {
  link: string;
  markdown: string;
  onQuote?: () => void;
  editLabel?: string;
  onEdit?: () => void;
};

export function CardHeader({ actor, avatarUrl, bot = false, timestamp, verdict = null, reaction, tools, actions }: {
  actor: string;
  avatarUrl?: string | null;
  bot?: boolean;
  timestamp: string | null;
  verdict?: ReviewVerdict | null;
  reaction?: ReactionAction;
  /** Between the reactions and the menu. */
  tools?: ReactNode;
  actions?: CardActions;
}) {
  return (
    <header className="pr-card__header">
      <UserAvatar login={actor} avatarUrl={avatarUrl} size={20} showLogin />
      {bot && <span className="pr-bot">bot</span>}
      {verdict !== null && <span className="pr-verdict" data-tone={verdict.tone} title={verdict.title}><verdict.Icon size={14} aria-hidden="true" />{verdict.words}</span>}
      {timestamp && <time>{relativeTime(timestamp)}</time>}
      {(reaction || tools || actions) && <div className="pr-card__menu">
        {reaction && <ReactionPicker action={reaction} />}
        {tools}
        {actions && <CardActionsMenu actions={actions} />}
      </div>}
    </header>
  );
}

function CardActionsMenu({ actions }: { actions: CardActions }) {
  const [open, setOpen] = useState(false);

  const root = usePopoverDismiss(() => setOpen(false), false, open);

  const copy = async (value: string) => {
    await navigator.clipboard.writeText(value);
    setOpen(false);
  };

  return (
    <div ref={root} className={`pr-card-actions${open ? ' is-open' : ''}`}>
      <button type="button" className="pr-card-actions__trigger" aria-label="More actions"
        aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(value => !value)}><Ellipsis size={16} aria-hidden="true" /></button>
      <div className="pr-card-actions__menu" role="menu" aria-label="Comment actions">
        {actions.onEdit && <button type="button" role="menuitem" onClick={() => {
          actions.onEdit?.();
          setOpen(false);
        }}><Pencil size={16} aria-hidden="true" />{actions.editLabel ?? 'Edit'}</button>}
        <button type="button" role="menuitem" onClick={() => { void copy(actions.link); }}><Link size={16} aria-hidden="true" />Copy link</button>
        <button type="button" role="menuitem" onClick={() => { void copy(actions.markdown); }}><Copy size={16} aria-hidden="true" />Copy Markdown</button>
        {actions.onQuote && <button type="button" role="menuitem" onClick={() => { actions.onQuote?.(); setOpen(false); }}>
          <Quote size={16} aria-hidden="true" />Quote reply</button>}
      </div>
    </div>
  );
}

// ponytail: one pending request at a time; asking to comment on another pull request first replaces it.
let commentRequest: string | null = null;

/** Has the next comment box drawn for this pull request take focus, as the Assistant's Comment opens it to write in. */
export function requestPullComment(repo: string, number: number): void {
  commentRequest = `${repo.toLowerCase()}#${number}`;
}
export type QuoteRequest = { id: number; body: string };

export function DiscussionComposer({
  betterWords = false,
  viewer,
  workspaceId,
  candidates,
  repository,
  pullRequestNumber,
  quotedReply,
  closeLabel = 'Close pull request',
  onClose,
  onDraftChange,
  onSubmit,
}: {
  betterWords?: boolean;
  viewer?: PullRequestViewer | null;
  workspaceId?: string;
  candidates: MentionCandidate[];
  repository: string;
  pullRequestNumber?: number;
  quotedReply?: QuoteRequest;
  closeLabel?: string;
  onClose?: () => Promise<void>;
  /** Called as the composer settles, so a reply never posted stays findable. */
  onDraftChange?: (body: string) => void;
  onSubmit: (body: string) => Promise<void>;
}) {
  const [body, setBody] = useState('');
  const [preview, setPreview] = useState(false);
  const [posting, setPosting] = useState(false);
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [draftRevision, setDraftRevision] = useState(0);
  const hadDraft = useRef(false);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const command = usePrCommentCommand({ repository, number: pullRequestNumber, value: body, onChange: setBody, textareaRef });
  const mentions = useMentions({ repository, workspaceId, participants: candidates, value: body, onChange: setBody, textareaRef });
  const dismissMention = mentions.dismiss;
  useEffect(() => {
    if (pullRequestNumber === undefined || commentRequest !== `${repository.toLowerCase()}#${pullRequestNumber}`) return;
    commentRequest = null;
    focusComposer(textareaRef);
  }, [repository, pullRequestNumber]);
  useEffect(() => {
    if (!quotedReply) return;
    setBody(current => appendQuotedReply(current, quotedReply.body));
    setPreview(false);
    dismissMention();
    setError(null);
    focusComposer(textareaRef);
  }, [quotedReply, dismissMention]);
  useEffect(() => {
    if (!onDraftChange || (!body && !hadDraft.current)) return;
    // An untouched composer must not clear the saved text from an earlier visit.
    hadDraft.current = true;
    const timer = window.setTimeout(() => onDraftChange(body), 1200);
    return () => window.clearTimeout(timer);
  }, [body, onDraftChange]);
  const submit = async () => {
    if (!body.trim() || command.loading) return;
    command.dismiss();
    setPosting(true);
    setError(null);
    try {
      await onSubmit(body.trim());
      setBody('');
      setDraftRevision(revision => revision + 1);
    }
    finally { setPosting(false); }
  };
  const post = () => { void submit().catch(failure => setError(errorMessage(failure))); };
  const close = async () => {
    if (!onClose) return;
    setClosing(true);
    setError(null);
    // A draft goes out first, as GitHub's "Close with comment" does; a failed post leaves it open.
    try {
      await submit();
      await onClose();
    }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setClosing(false); }
  };
  return (
    <section className="pr-composer">
      <CommentHeading viewer={viewer}>Add a comment</CommentHeading>
      <MarkdownComposer value={body} repository={repository} preview={preview} textareaRef={textareaRef} onChange={setBody} busy={posting || closing}
        onPreviewChange={next => {
          setPreview(next);
          if (next) { mentions.dismiss(); command.dismiss(); }
        }}
        field={<div className="pr-composer__input" hidden={preview}>
          <textarea ref={textareaRef} className="agt-compose__input" value={body} aria-label="Add a comment" placeholder="Add your comment here…" rows={1}
            disabled={posting || closing}
            {...command.inputProps}
            {...(mentions.open ? mentions.inputProps : {})}
            onBlur={() => { mentions.dismiss(); command.dismiss(); }}
            onChange={event => {
              command.change(event);
              setError(null);
              mentions.change(event.target);
            }}
            onKeyDown={event => {
              // Ahead of the mention list, whose plain Enter would otherwise take Cmd+Enter as a pick.
              if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
                event.preventDefault();
                post();
                return;
              }
              if (command.keyDown(event)) return;
              mentions.keyDown(event);
            }} />
          {command.suggestion}
          {mentions.list}
        </div>}
        notice={error && <span className="pr-composer__error" role="alert">{error}</span>}
        betterWords={betterWords && <BetterWordsButton key={draftRevision} text={body} textareaRef={textareaRef}
          repository={repository} workspaceId={workspaceId}
          disabled={preview || posting || closing || command.loading}
          onError={failure => setError(failure === null ? null : errorMessage(failure))} />}>
        {onClose && <Button variant="outline" type="button" className={`pr-composer__close${pullRequestNumber === undefined ? ' is-issue' : ''}`}
          disabled={posting || closing || command.loading} onClick={() => { void close(); }}>
          {pullRequestNumber === undefined ? <CircleCheck aria-hidden="true" /> : <GitPullRequestClosed aria-hidden="true" />}
          {closing ? 'Closing…' : body.trim() ? 'Close with comment' : closeLabel}</Button>}
        <Button type="button" title="Comment (⌘Enter)" disabled={posting || closing || command.loading || !body.trim()} onClick={post}>
          {posting ? 'Posting…' : 'Comment'}</Button>
      </MarkdownComposer>
    </section>
  );
}

export function appendQuotedReply(draft: string, body: string) {
  const normalized = body.replaceAll('\r\n', '\n').replace(/^\n+|\n+$/g, '');
  const quote = normalized.split('\n').map(line => `> ${line}`).join('\n');
  const existing = draft.trimEnd();
  return `${existing}${existing ? '\n\n' : ''}${quote}\n\n`;
}

/**
 * Keeps the composer's unsent text in Recent, tagged "Never posted" in Words
 * mode. Posting clears it, because the reply is no longer the one that got away.
 */
function saveDraft(repo: string, number: number, body: string) {
  return window.bridge.saveRecentDraft({ type: 'PULL_REQUEST', repo, number, body })
    .catch(() => {
      // Losing a draft record is never worth interrupting the composer.
    });
}

export async function submitPullRequestComment(
  bridge: Pick<Bridge, 'commentPr'>,
  repo: string,
  number: number,
  body: string,
  onDetailChange: (detail: PullRequestDetailDto) => void,
) {
  const detail = await bridge.commentPr(repo, number, body);
  onDetailChange(detail);
  recordAttentionAction(pullRequestAttentionKey(detail), 'comment');
}

type ReviewVerdict = { words: string; Icon: LucideIcon; tone: TimelineTone; title?: string };

/** What a review decided, after its author's name; null for one that only comments. */
function reviewVerdict({ state, authorCanPush }: PullTimelinePayloadDto): ReviewVerdict | null {
  switch (state?.toUpperCase()) {
    // Like GitHub, an approval from someone who cannot push stays grey: it does not count toward merging.
    case 'APPROVED': return authorCanPush === false ? { words: 'approved these changes', Icon: Check, tone: 'neutral', title: 'Approved without write access' }
      : { words: 'approved these changes', Icon: Check, tone: 'success' };
    case 'CHANGES_REQUESTED': return { words: 'requested changes', Icon: FileDiff, tone: 'destructive' };
    case 'DISMISSED': return { words: 'left a review, now dismissed', Icon: Eye, tone: 'neutral' };
    default: return null;
  }
}

/** Puts the cursor in a composer once it is drawn, and brings it into view. */
function focusComposer(textarea: RefObject<HTMLTextAreaElement | null>): void {
  requestAnimationFrame(() => {
    textarea.current?.focus();
    textarea.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  });
}
