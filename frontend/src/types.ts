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

import type { ResourceDiskDto, ResourcePeriod, ResourceTasksDto } from './resources/contracts';
import type { ResourceNow } from './resources/sampler';
import type { MacNow, MacSort } from './resources/thisMac';
import type * as agentContracts from './agents/contracts';
import type { ArtifactBridge } from './artifacts/contracts';
import type { TaskBrowserBridge } from './taskBrowser/contracts';
import type { GuideBridge } from './pulls/guide/contracts';
import type { FocusBreakBackground } from './focus/contracts';
import type { VoiceBridge } from './dictation/contracts';
import type { CompanionBridge } from './companion/contracts';
import type { CloseRule, CompletionRule, WorkItemBridge, CreateWorkItem, EpicDraftMessage, EpicDraftReply, EpicJoinDto, EpicRecordDto, WorkItemDto, WorkItemDecision, GoalItemDto, GoalItemKind } from './workitems/contracts';
import type { NoticeSnapshot } from './notices/contracts';
import type { DigestRequest } from './assistant/results';
import type { RunningTask } from './agents/runningTaskModel';
import type { GoogleBridge } from '@shifting/google/contracts';
import type { RemoteBridge } from '@shifting/remote/contracts';
import type { SharedWorkBridge } from './chat/sharedWork';
import type { JiraBridge, JiraSourceRequest, JiraTaskSource } from './jira/contracts';
import type { MessageBridge } from './pulls/messages';
import type { BackportQuestion, EarlyBackportDto, EarlyBackportOffer, EarlyBackportPage } from './pulls/earlyBackports';
import type { StepBridge } from './pulls/steps';
import type { TeamActivityQuery, TeamActivitySnapshot, TeamCircleInput, TeamCreateInput, TeamDirectory, TeamMemberInput } from './teams/types';
import { AgentEventEnvelope } from './agents/events';
import type { AskCommentDiscussionRequest, AskDiscussionRequest, CommentTalkQuery, DiscussionQuery, DraftDiscussionReplyRequest, OpenDiscussionRequest, ResolveDiscussionRequest, RetryDiscussionRequest, SharedMessageDto, TalkAgent, TalkOfferDto, TaskDiscussionDto } from './agents/discussions/contracts';
import type { CreateLocalReviewRequest, LocalReviewQuery, ReplyLocalReviewRequest, ResolveLocalReviewRequest, RetryLocalReviewRequest } from './pulls/local-review/contracts';
import type { LocalReviewThreadDto } from './pulls/local-review/types';
import type {
  ContextBuildViewDto,
  ContextSpecCheckDto,
  ContextSpecCheckStartedDto,
  ContextSpecModuleDto,
  ContextSpecSourceDto,
  StartContextSpecCheckRequest,
} from './repository-context/contracts';
import type {
  DailyLearningDto, MemoryFoldStartedDto, MemoryGuidesReadDto, MemoryHarvestStartedDto, MemoryPageDto, MemoryPullDto, MemorySwitchesDto, StartMemoryHarvestRequest,
  StartMemoryRunRequest,
} from './memory/contracts';
import type { MarkReplayRequest, ReplayDto, StartReplayRequest } from './memory/replays';
import type {
  AgentReviewDto,
  ReviewDraftCodeLine,
  ReviewDraftDto,
  ReviewEvent,
  ReviewModelSelection,
} from './pulls/agent-review/contracts';
import type { WorktreeChangesDto, WorktreeChangesRequest, CodeHostRef, LocalRunDto, LocalRunOutputDto, ReviewCodeFileDto, ReviewCodeFilesDto } from './pulls/code-tests/contracts';

type CiStatus = 'PASSING' | 'FAILING' | 'PENDING' | 'NONE';
/** A workspace id, or the connected account a request no workspace lists opens through. */
export type PullRequestRoute = string | { accountId: number };
export type DesktopGitHubViewer = { accountId: number; login: string };
export type ReviewReplyRoute = PullRequestRoute | { desktopAccountId: number };

export type ComposerItemKind = 'PR' | 'ISSUE' | 'JIRA' | 'WORK' | 'TASK';

/** One item a composer's pr:, issue:, jira: or work: list offers, or the app's search finds: `number` is "#12", a Jira key, or null for a work item or task. */
export type ComposerItemDto = {
  ref: string;
  title: string;
  number: string | null;
  where: string;
  at: string;
  /** The rest is left out by a Cloud host on an older release: a pull request's state, the workspace it opens in, and its web address. */
  state?: PullState | null;
  workspaceId?: string | null;
  link?: string | null;
};

export type ComposerSuggestionDto = {
  number: number;
  title: string;
  url: string;
  author: string;
  updatedAt: string;
};

export type PullRequestDto = {
  id: number;
  repo: string;
  number: number;
  title: string;
  author: string | null;
  authorAvatarUrl?: string | null;
  htmlUrl: string;
  createdAt: string | null;
  updatedAt: string;
  origin: 'AUTHORED' | 'REVIEW_REQUESTED' | 'OTHER';
  labels: string[];
  labelColors: Record<string, string> | null;
  draft: boolean;
  /** Whether the latest cached merge queue event put this pull request in the queue. */
  queued?: boolean;
  viewedAt: string | null;
  reviewedAt: string | null;
  handledAction: 'APPROVED' | 'MERGED' | 'CHANGES_REQUESTED' | 'COMMENTED' | null;
  requestedReviewers: string[];
  ciStatus: CiStatus | null;
  /** How many of an open pull request's checks passed, skipped ones among them; null while the runs behind its status are not known. */
  checks?: { passed: number; total: number } | null;
  /** Who approves it by their latest verdict, the oldest approval first; empty until its reviews have been read once. */
  approvedBy?: string[];
  additions: number;
  deletions: number;
  commentCount: number;
  state: string | null;
  mergeable: boolean | null;
  mergeableState: string | null;
  headPushedAt: string | null;
  headRef: string | null;
  /** The branch it goes into and how many files it changes, each null until a read has told it. */
  baseRef: string | null;
  changedFiles: number | null;
  mergedAt?: string | null;
  closedAt?: string | null;
  /** Local monitoring baseline and latest observed remote activity. */
  monitoredAt?: string | null;
  activityAt?: string | null;
  reviewRequestedAt?: string | null;
  reviewDecision?: 'APPROVED' | 'CHANGES_REQUESTED' | null;
  /** Latest activity that ends an acknowledgment in Needs attention; pushes, labels and bot comments are not part of it. */
  attentionActivityAt?: string | null;
  /** Latest known remote action; local change-detection timestamps are separate. */
  latestActivity?: {
    event: string;
    actor: string | null;
    timestamp: string;
    state: string | null;
    label: string | null;
    requestedReviewer: string | null;
    /** The start of a comment's or review's text, and where an inline comment was left. */
    excerpt?: string | null;
    path?: string | null;
    line?: number | null;
  } | null;
  /** Needs attention only: cached commits after the viewer's last review, newest first. */
  commitsSinceReview?: { sha: string; message: string; actor: string | null; committedAt: string }[];
  /** Needs attention only: the latest checks failing on a PR whose CI fails. */
  failingChecks?: string[];
  /** Needs attention only: the cached head commit that a direct merge must still match. */
  headSha?: string | null;
  /** Needs attention only: the viewer's inbox files this PR as a direct @mention. */
  mentioned?: boolean;
  /** Needs attention only: what the mention's newest activity says, once read; its alert waits for it, and none is sent for an FYI. */
  mentionRead?: EventReadDto | null;
  /** Needs attention only: the viewer's inbox files this PR because they commented on it. */
  commented?: boolean;
  /** Needs attention only: the viewer's own open issue that merging someone else's PR closes. */
  fixesIssue?: number | null;
  /** Needs attention only: the watched workspace a hosted request opens through. */
  workspaceId?: string | null;
  /** Needs attention only: the connected account a discovered request opens through when no workspace lists it. */
  accountId?: number | null;
};

/** An attention poll as main sends it: every row's id in order, and only the rows that changed since the last update. */
export type PrAttentionUpdate = { ids: number[]; changed: PullRequestDto[]; etag: string | null };

/** The attention list, or null rows when they are unchanged since the read whose etag the caller passed. */
export type PrAttentionRead = { etag: string | null; prs: PullRequestDto[] | null };

export type PullRequestPageDto = {
  pullRequests: PullRequestDto[];
  page: number;
  pageSize: number;
  totalPullRequests: number;
  openPullRequests: number;
  hasMore: boolean;
};

export type DiffFileDto = {
  filename: string;
  status: string;
  additions: number;
  deletions: number;
  patch: string | null;
};

export type DiffCommitDto = {
  sha: string;
  parentSha: string | null;
  message: string | null;
  author: string | null;
  authoredAt: string | null;
};

export type DiffFileContentDto = {
  oldContent: string | null;
  newContent: string | null;
  /** The diff between them, only when the host left it out of the file list. */
  patch?: string | null;
};

export type GitHubCodeSnippetRequest = {
  owner: string;
  repo: string;
  commit: string;
  path: string;
  startLine: number;
  endLine: number;
};

export type GitHubCodeSnippetDto = {
  lines: Array<{ number: number; content: string }>;
};

export type GitHubIssuePreviewDto = {
  htmlUrl: string;
  authorAvatarUrl: string;
  title: string;
  body: string;
  author: string;
  labels: string[];
  updatedAt: string;
  state: string;
  pullRequest: boolean;
};

export type InlineReviewCommentDto = {
  /** Present after Add to review saves this comment in the local review draft. */
  draftItemId?: string;
  replyToCommentId?: number | null;
  path: string;
  body: string;
  line: number;
  side: 'LEFT' | 'RIGHT';
  startLine: number | null;
  startSide: 'LEFT' | 'RIGHT' | null;
  commitId: string | null;
  codeLines?: ReviewDraftCodeLine[];
};

export type RepoUserDto = {
  login: string;
  avatarUrl: string | null;
  bot: boolean;
};

export type RepoLabelDto = {
  id: number;
  name: string;
  color: string;
};

type MergeModeDto = { mergeQueue: boolean };

export type MergeResultDto = {
  merged: boolean;
  sha: string | null;
  queued: boolean;
  autoMergeEnabled: boolean;
  localQueued: boolean;
  message: string;
};

export type LocalMergeDto = {
  headSha: string;
  state: 'WAITING' | 'SENDING' | 'STOPPED';
  message: string;
};

export type PullRequestConflictsDto = {
  baseRef: string;
  files: string[];
};

export type PullRequestViewer = { login: string; avatarUrl: string | null };

export type PullRequestDetailDto = {
  id: number;
  repo: string;
  number: number;
  title: string | null;
  htmlUrl: string | null;
  state: string | null;
  draft: boolean;
  mergeable: boolean | null;
  mergeableState: string | null;
  author: string | null;
  authorAvatarUrl: string | null;
  createdAt: string | null;
  updatedAt: string | null;
  mergedAt: string | null;
  baseRef: string | null;
  headRef: string | null;
  headSha: string | null;
  body: string | null;
  labels: Array<{ name: string; color: string | null }>;
  assignees: string[];
  milestone: string | null;
  reviewers: Array<{ login: string; avatarUrl: string | null; state: string }>;
  additions: number;
  deletions: number;
  changedFiles: number;
  approvalCount: number;
  ciStatus: CiStatus;
  recentActivity: Array<{
    actor: string;
    eventType: string;
    timestamp: string | null;
    body: string | null;
    remoteId: number | null;
    payload: PullTimelinePayloadDto;
  }>;
  checkRuns: Array<{
    remoteId: number | null;
    name: string | null;
    status: string | null;
    conclusion: string | null;
    detailsUrl: string | null;
    source: string | null;
    startedAt: string | null;
    completedAt: string | null;
    category: 'failing' | 'pending' | 'successful' | 'neutral' | 'skipped' | 'cancelled';
  }>;
  unavailableSections: string[];
  viewerCanWrite: boolean;
};

export type PullRequestStatusRefreshDto = Pick<PullRequestDetailDto,
  'mergeable' | 'mergeableState' | 'ciStatus' | 'checkRuns' | 'unavailableSections' | 'viewerCanWrite'>;

export type PullRequestDetailRefreshDto =
  | { full: true; detail: PullRequestDetailDto; status: null }
  | {
      full: false;
      detail: null;
      status: PullRequestStatusRefreshDto;
    };

export type PullReactionTarget = 'pull_request' | 'issue_comment' | 'review_comment';
export type PullCommentTarget = 'issue_comment' | 'review_comment' | 'review';
export type PullReactionContent = '+1' | '-1' | 'laugh' | 'hooray' | 'confused' | 'heart' | 'rocket' | 'eyes';
export type PullReactionDto = {
  content: PullReactionContent;
  count: number;
  viewerHasReacted?: boolean | null;
};

export type PullTimelineCommentDto = {
  remoteId: number | null;
  actor: string | null;
  actorAvatarUrl: string | null;
  actorBot: boolean;
  timestamp: string | null;
  body: string | null;
  htmlUrl: string | null;
  reviewId: number | null;
  inReplyToId: number | null;
  reactions: PullReactionDto[];
};

export type PullMergeQueueRemovalDto = {
  reason: string | null;
  commitUrl: string | null;
  failedChecks: Array<{ name: string; url: string | null }>;
};

export type PullTimelinePayloadDto = {
  mergeQueueRemoval?: PullMergeQueueRemovalDto | null;
  actorAvatarUrl: string | null;
  actorBot: boolean;
  /** Whether a review's author can push to the repository; null when unknown. */
  authorCanPush: boolean | null;
  state: string | null;
  htmlUrl: string | null;
  label: string | null;
  labelColor: string | null;
  renameFrom: string | null;
  renameTo: string | null;
  commitSha: string | null;
  commitMessage: string | null;
  sourceTitle: string | null;
  sourceUrl: string | null;
  sourceNumber: number | null;
  milestoneTitle: string | null;
  requestedReviewer: string | null;
  assignee: string | null;
  path: string | null;
  diffHunk: string | null;
  line: number | null;
  originalLine: number | null;
  startLine: number | null;
  originalStartLine: number | null;
  side: string | null;
  /** The side a range starts on, which can differ from the side it ends on; null for one line, and for a range stored without it. */
  startSide?: string | null;
  resolved: boolean;
  outdated: boolean;
  reactions: PullReactionDto[];
  comments: PullTimelineCommentDto[];
};

export type RepoRefDto = {
  owner: string;
  repo: string;
};

export type RepositorySearchResultDto = {
  id: number;
  repository: RepoRefDto;
  fullName: string;
  description: string | null;
  visibility: string;
  fork: boolean;
  defaultBranch: string;
  upstream: RepoRefDto | null;
  existingWorkspaceId: string | null;
  /** The last push to it, by anybody. */
  pushedAt?: string | null;
};

export type WatchRepositoryTopology = 'DIRECT' | 'FORK';

export type WatchRepositoryPreviewDto = {
  selectedRepositoryId: number;
  selectedRepository: RepoRefDto;
  visibility: string;
  topology: WatchRepositoryTopology;
  recommendedTopology: WatchRepositoryTopology;
  forkModeAvailable: boolean;
  upstreamRepositoryId: number | null;
  upstreamRepository: RepoRefDto | null;
  monitoredRepositoryId: number;
  monitoredRepository: RepoRefDto;
  defaultBranch: string;
  developmentBase: string;
  pushRemote: string;
  pushRepository: RepoRefDto;
  pushWritable: boolean;
  forkRequired: boolean;
  pullRequestBase: RepoRefDto;
  fingerprint: string;
  existingWorkspaceId: string | null;
};

export type WatchRepositoryCommand = {
  selectedRepositoryId: number;
  topology: WatchRepositoryTopology;
  previewFingerprint: string;
  allowForkCreation: boolean;
  name?: string;
};

export type HostingServerDto = { provider: 'GITHUB' | 'GITLAB'; webBaseUrl: string; apiBaseUrl: string };
/** What Shifting supports for a workspace's provider; an absent value means supported. */
export type HostingCapabilitiesDto = {
  requestChanges: boolean; multiLineComments: boolean; forkWorkflows: boolean; issueChildren: boolean; commitAvatars: boolean;
};
export type GitLabCliStatusDto = { ready: boolean; homebrewAvailable: boolean };
export type HostingPermissionsDto = { status: 'VERIFIED' | 'MISSING' | 'UNAVAILABLE'; scopes: string[]; detail: string };
export type HostingConnectionDto = {
  account: { id: number; instanceId: number; remoteId: string; login: string };
  instance: HostingServerDto & { id: number };
  connected: boolean;
  permissions: HostingPermissionsDto | null;
  capabilities?: HostingCapabilitiesDto;
};
/** Contributions per yyyy-MM-dd day, only days with any. */
export type HostingContributionsDto = { name: string; avatarUrl: string; profileUrl: string; days: Record<string, number> };
export type HostingRepositoryDto = {
  id: number; instanceId: number; remoteId: string; fullPath: string; webUrl: string;
  httpCloneUrl: string; sshCloneUrl: string | null; defaultBranch: string | null;
};
export type WorkspaceHostingBindingDto = {
  workspaceId: string; accountId: number; selectedRepositoryId: number; upstreamRepositoryId: number | null;
};
export type WorkspaceHostingAttentionDto = { login: string | null; pullRequests: PullRequestDto[] };

export type WorkspaceDto = {
  hostingServer: HostingServerDto;
  capabilities?: HostingCapabilitiesDto;
  id: string;
  name: string;
  selectedRepositoryId: number;
  selectedOwner: string;
  selectedRepo: string;
  upstreamRepositoryId: number | null;
  upstreamOwner: string | null;
  upstreamRepo: string | null;
  monitoredRepositoryId: number;
  monitoredOwner: string;
  monitoredRepo: string;
  topology: 'DIRECT' | 'FORK';
  defaultBranch: string;
  upstreamDefaultBranch: string | null;
  localRepositoryPath: string;
  lastCodeSyncAt: string | null;
  lastMetadataSyncAt: string | null;
  displayOrder: number;
};

export type RepositoryMetadataDto = {
  repositoryId: number;
  repository: { owner: string; repo: string };
  contributors: Array<{ id: number; login: string; avatarUrl: string; bot: boolean }>;
  labels: Array<{ id: number; name: string; color: string }>;
  topics: string[];
  contributorsSyncedAt: string | null;
  labelsTopicsSyncedAt: string | null;
};

/** `ended` once the task's work is over, so that a start makes the next one; an older Cloud host leaves it out. */
export type IssueDevelopmentTaskDto = { taskId: string; workspaceId: string; ended?: boolean };
export type IssueDevelopmentDto = { epicId: string; isEpic: boolean; developmentTask: IssueDevelopmentTaskDto | null };
export type IssueTaskSourceRequest = {
  issueId: number;
  number: number;
  updatedAt: string;
  /** The issue's ended task a new attempt replaces; without it, the issue's current task opens. */
  replaces?: string;
};
export type AgentIssueSourceDto = IssueTaskSourceRequest & {
  initialTurnId: string | null;
  instructions: string;
  host: string;
  repo: string;
  url: string;
  title: string;
  body: string;
};

/** An open issue the viewer opened, in any repository. */
/** Something the viewer finished, as Home's Done section lists it; repo and number go together. */
export type DoneItemDto = {
  kind: 'MERGED' | 'MERGED_BY_YOU' | 'APPROVED' | 'CHANGES_REQUESTED' | 'REVIEWED' | 'ISSUE_CLOSED' | 'TASK_DONE' | 'WORK_DONE';
  title: string;
  repo: string | null;
  number: number | null;
  workspaceId: string | null;
  /** The task or work item id. */
  id: string | null;
  /** Who opened a pull request you reviewed or merged for them; null for your own work. */
  author: string | null;
  at: string;
};

/** Newest first; complete is false when part of GitHub could not be read. */
export type DoneActivityDto = { items: DoneItemDto[]; complete: boolean };

/** One finished thing on a Calendar day, from the activity ledger, or from gains and lessons on a day older than it. */
export type CalendarFinishedDto = {
  kind: 'merged' | 'approved' | 'changes' | 'reviewed' | 'opened' | 'closed' | 'task' | 'work' | 'pick' | 'lesson' | 'finished';
  title: string;
  /** What the row opens: owner/repo#number, task:id, work:id or memory:id. */
  subject: string | null;
  repository: string | null;
  workspaceId: string | null;
  /** The change's author: the other person for a review, the viewer for their own change. */
  author: string | null;
  additions: number | null;
  deletions: number | null;
  /** How much was said on the change; none for a row that is no stored change. */
  comments: number;
  /** The size of a change on a day older than the ledger, which keeps no additions and deletions. */
  changedLines: number | null;
  /** Claude or Codex, for a task. */
  agent: string | null;
  minutes: number | null;
  at: string | null;
};

/** What another person did on one of the viewer's own pull requests or issues. */
export type CalendarEventDto = {
  kind: 'reviewed' | 'comment' | 'merged' | 'closed';
  actor: string;
  title: string;
  subject: string;
  repository: string;
  issue: boolean;
  at: string;
};

export type CalendarDayDto = {
  day: string;
  /** Older than the activity ledger: only finished work with its size, and lessons, are known. */
  old: boolean;
  finished: CalendarFinishedDto[];
  events: CalendarEventDto[];
  /** A past day's recap: the areas it grew by the effort it added, its lesson, and the "Worth it?" answer. */
  recap: { grew: { area: string; added: number }[]; lesson: string | null; worth: boolean | null } | null;
  /** The commits GitHub credits the user with that day, in every repository. */
  commits: number;
  /** Those commits by repository. */
  commitsIn: Record<string, number>;
  /** The agent tasks the user started that day. */
  tasksStarted: number;
};

export type CalendarRangeDto = { today: string; days: CalendarDayDto[] };

/** A day's, a week's or a month's status update for the user's team, as last saved. The app only keeps it; the user copies it to share it. */
export type WeeklyReportDto = {
  span: ReportSpan;
  /** The span's first day, yyyy-MM-dd: the day, the week's Monday or the month's first. */
  start: string;
  /** The report as Markdown, as last saved. */
  text: string;
  /** The report as the app drafted it, so the user's changes show. */
  drafted: string;
  /** The bullet points the Assistant drafted, or a paragraph in a week's report from before; null while it writes, or when it drafted none. */
  summary: string | null;
  /** Why the Assistant drafted no summary. */
  issue: 'NO_MODEL' | 'FAILED' | null;
  drafting: boolean;
  /** The logins the report names, which the preview shows with their avatars. */
  people: string[];
  draftedAt: string;
  savedAt: string;
  /** Whether the span is over, so In progress and Next are as they stood when it was drafted. */
  past: boolean;
};

export type ReportSpan = 'day' | 'week' | 'month';

/** A week that has a report; drafting while the Assistant writes its summary. */
export type WeeklyReportMarkDto = { week: string; drafting: boolean };

/** Each day's busy times from today on, by yyyy-MM-dd. */
/** One Google calendar on the Calendar page: its key names it when showing or hiding it, its colour is a Slate label name such as blue. */
export type CalendarSourceDto = { key: string; id: string; name: string; primary: boolean; color: string; shown: boolean };

/** Which of Shifting's own sources show, and every signed-in Google account with its calendars or what it needs. */
export type CalendarSourcesDto = {
  work: boolean;
  reminders: boolean;
  accounts: { accountId: string; email: string; state: 'READY' | 'EXPIRED' | 'BLOCKED'; problem: string | null; calendars: CalendarSourceDto[] }[];
};

/** A meeting from a shown Google calendar; start and end are RFC 3339 times, or ISO dates for an all-day event. */
export type CalendarMeetingDto = {
  calendarKey: string; color: string; profile: string; calendarId: string; id: string; title: string; start: string; end: string; allDay: boolean;
  /** Whether the user said no, or has not answered an invitation yet. */
  declined: boolean; invited: boolean; mine: boolean;
};

/** The shown calendars' meetings, and the accounts or calendars that could not be read, with Google's words. */
/** A reminder the user set, Shifting's own; a repeating one is listed at each time it comes, and `at` is that time. */
export type ReminderDto = {
  id: string; title: string; note: string; link: { kind: 'pr' | 'task' | 'mail' | 'event'; ref: string; title: string } | null;
  at: string; alarmMinutes: number; repeat: ReminderRepeat; notifyMac: boolean; notifyPhone: boolean; snoozedUntil: string | null; doneAt: string | null;
};
export type ReminderRepeat = 'NEVER' | 'DAILY' | 'WEEKDAYS' | 'WEEKLY';
/** A new reminder's values, or an edited reminder's. */
export type ReminderDraft = Pick<ReminderDto, 'title' | 'note' | 'link' | 'at' | 'alarmMinutes' | 'repeat' | 'notifyMac' | 'notifyPhone'>;
export type CalendarMeetingsDto = { meetings: CalendarMeetingDto[]; problems: { email: string; calendar: string | null; message: string }[] };

export type AuthoredIssueDto = {
  repo: string;
  number: number;
  title: string;
  htmlUrl: string;
  labels: string[];
  assignees: string[];
  commentCount: number;
  createdAt: string;
  updatedAt: string;
};

/** A workspace's open issues, or a null snapshot when they are unchanged since the read whose etag the caller passed. */
export type IssueAttentionRead = { etag: string | null; snapshot: RepositoryIssueSnapshotDto | null };

export type RepositoryIssueSnapshotDto = {
  repositoryId: number;
  repository: { owner: string; repo: string };
  issues: Array<{
    /** The identity work items name this issue by once it is an Epic. */
    epicId: string;
    isEpic?: boolean;
    developmentTask?: IssueDevelopmentTaskDto | null;
    id: number;
    number: number;
    title: string;
    body: string;
    author: string;
    authorAvatarUrl: string;
    htmlUrl: string;
    labels: string[];
    assignees: string[];
    commentCount: number;
    createdAt: string;
    updatedAt: string;
    /** Its planning status' name, where its repository has them. */
    status?: string | null;
  }>;
  page: number;
  pageSize: number;
  totalIssues: number;
  hasMore: boolean;
  syncedAt: string | null;
};

/** What an issue list narrows to: `q` holds title words, `#number` or `@author`; every stored open issue is matched. */
export type IssueFilter = { q?: string; label?: string; assignee?: string };

export type WorkspaceIssueTimelineEventDto = {
  remoteId: number | null;
  event: string;
  actor: string | null;
  timestamp: string | null;
  body: string | null;
  payload: PullTimelinePayloadDto;
};

export type WorkspaceIssueTypeDto = {
  current: string | null;
  available: string[];
};

export type WorkspaceIssueDetailDto = {
  repositoryId: number;
  issueNumber: number;
  timeline: WorkspaceIssueTimelineEventDto[];
  currentType: string | null;
  availableTypes: string[];
  refreshedAt: string | null;
  /** Null until the first read from the hosting server, and when it could not say. */
  standing: IssueStandingDto | null;
};

/** A step an issue can be at; `category` is the server's key for that kind of step. */
export type IssueStatusDto = { name: string; category: string };
/** Where an issue stands on its hosting server, and what it is tied to there. `choices` are the statuses this user can give it. */
export type IssueStandingDto = {
  status: IssueStatusDto;
  choices: IssueStatusDto[];
  milestone: string | null;
  parent: LinkedIssueDto | null;
  children: LinkedIssueDto[];
  pullRequests: { repository: string; number: number; title: string; url: string; state: 'draft' | 'open' | 'merged' | 'closed' }[];
};
export type LinkedIssueDto = { repository: string; number: number; title: string; url: string; status: IssueStatusDto };

export type UserProfileDto = {
  login: string;
  name: string | null;
  avatarUrl: string;
  htmlUrl: string;
  publicRepos: number;
  followers: number;
  following: number;
  bio: string | null;
  location: string | null;
  company: string | null;
  email: string | null;
};

/** `ended` says that the task's work is over, so that a start makes the next one. */
export type PullRequestTaskLink = { workspaceId: string; taskId: string; ended?: boolean };

export type ContributionDayDto = { date: string; contributionCount: number; color: string };
export type ContributionCalendarDto = {
  totalContributions: number;
  weeks: Array<{ days: ContributionDayDto[] }>;
};
export type UserCommitDto = {
  sha: string;
  repoFullName: string;
  shortMessage: string;
  htmlUrl: string;
  authoredAt: string | null;
};

export type InAppNavState = {
  url: string;
  title: string;
  canGoBack: boolean;
  canGoForward: boolean;
  /** Where the page stands in its own history, counted from 0. */
  step?: number;
  loading: boolean;
};

export type InAppBrowserTab = InAppNavState & {
  id: string;
  pinned: boolean;
  /** The name the user gave this page; null while it goes by the page's own title. */
  name: string | null;
  favicon: string | null;
  /** The current Slack workspace's icon, separate from the site's favicon. */
  workspaceIcon?: string;
  error: string | null;
  /** The page is playing sound. */
  audible: boolean;
  muted: boolean;
  /** The sign-in space whose session the page uses. */
  spaceId: string;
  /** What Shifting does with the page; a Slack page loads at launch, never sleeps, and is read for Home. */
  type: PageType;
  /** Shifting's History page, shown in place of a web page until an address is opened. */
  history: boolean;
  /** The page's zoom factor; 1 is 100%. */
  zoom: number;
  /** The page is asking for a permission, shown as a bar until answered. */
  ask?: { permission: SitePermission; origin: string } | null;
  /** How many sign-ins are saved for the page's own site. */
  logins?: number;
  /** A sign-in the page just sent, offered for saving; its password stays in main. */
  passwordOffer?: { origin: string; username: string; update: boolean } | null;
  /** The tab shows the Bookmarks page rather than a website. */
  bookmarks?: boolean;
  /** The page's address is bookmarked, so its star is filled. */
  bookmarked?: boolean;
  /** The page has an address and no page process: it slept, or hasn't loaded since launch. Picking it loads it. */
  asleep?: boolean;
  /** A private page: its session lives in memory and ends with the last private page, and nothing about it is kept. */
  private?: boolean;
  /** The page was just sent a password saved for another site (`savedFor`); shown until answered or the page closes. */
  passwordWarning?: { origin: string; savedFor: string } | null;
  /** The site has several Touch ID passkeys in this space; the user picks one. `space` is named when there are several. */
  passkeyPick?: { site: string; space: string | null; accounts: { id: string; name: string; detail: string }[] } | null;
  /** The site asks for a name and password in a box (HTTP authentication), with the saved sign-ins for it. */
  loginPrompt?: { host: string; realm: string; proxy: boolean; secure: boolean; saved: { id: string; name: string }[] } | null;
  /** The last window or page this page tried to open without a click; the address bar offers to open it. */
  blockedPopup?: string | null;
  /** The page stopped at an untrusted certificate. */
  certError?: { host: string; error: string; issuer: string; validUntil: string; fingerprint: string } | null;
  /** The page loaded past a certificate warning the user accepted. */
  certException?: boolean;
};

/** A saved sign-in as the app sees it: never its password. */
export type SavedLogin = { id: string; origin: string; username: string; savedAt: string; usedAt: string | null };

/** A saved page or a folder; a folder's contents name it as their parent, and top-level items have none. */
export type Bookmark = { id: string; parentId: string | null; kind: 'page' | 'folder'; title: string; url?: string; favicon?: string; addedAt: string };
/** Every bookmark in display order, and the folder used last, where the next one goes. */
export type BookmarkList = { items: Bookmark[]; lastFolder: string | null };
/** What a star opens: a pull request or task, a workspace or circle, or the Gmail, Calendar or Slack page as a whole. */
export type StarTarget =
  | { kind: 'pull'; repo: string; number: number; workspaceId?: string }
  | { kind: 'issue'; repo: string; number: number; workspaceId: string }
  | { kind: 'task'; workspaceId: string; taskId: string }
  | { kind: 'workspace'; workspaceId: string }
  | { kind: 'circle'; accountId: number; circleId: string }
  | { kind: 'page'; page: 'gmail' | 'calendar' };
export type PullState = 'open' | 'draft' | 'merged' | 'closed';
/** A starred page's card as the page last described itself; a pull request adds its author and state, an issue its author. */
export type StarCard = { target: StarTarget; title: string; meta: string; author?: { login: string; avatarUrl: string | null }; state?: PullState };
/** A card in its slot: when it was starred and last opened, and whether its page is gone. */
export type StarredPage = StarCard & { key: string; starredAt: string; openedAt: string; gone?: boolean };
/** Always eight slots; an empty one is null. */
export type StarredList = { slots: Array<StarredPage | null> };
/** A Chrome profile with bookmarks: its folder under Chrome's data and the name Chrome shows. */
export type ChromeProfile = { dir: string; name: string };

/** A browser profile whose bookmarks Shifting reads on this Mac: `chrome/<folder>` or `firefox/<folder>`, and the name its folder gets. */
export type BookmarkSource = { id: string; name: string };
/** A bookmarks file imported: how many pages came in, the folder they went to, and whether Safari's .zip holds more than bookmarks. */
export type BookmarkFileImport = { added: number; folder: string; file: string; more: boolean };

/** A Chrome-family browser profile with saved passwords; `account` when some are saved to the browser's account too. */
export type PasswordSource = { id: string; name: string; account: boolean };

/** What importing a browser's passwords did, by count only: no password leaves main. */
export type BrowserPasswordImport = { name: string; added: number; already: number; notHttps: number; unreadable: number };

/** Each saved sign-in's marks, by id: how many sites share its password (0 when none other does), weak, leaked. */
export type PasswordCheckUp = { marks: Record<string, { reusedOn: number; weak: boolean; leaked: boolean }>; leaksCheckedAt: string | null };

/** A permission a site asks for, which the user answers per site. */
export type SitePermission = 'notifications' | 'geolocation';
export type PermissionChoice = 'ask' | 'allow' | 'block';

/** A site with its own answers or zoom, as Settings lists it. */
export type SiteSettings = Record<SitePermission, PermissionChoice> & { origin: string; zoom: number | null };

/** A file a web page downloaded while Shifting runs. */
export type WebDownload = {
  id: string;
  filename: string;
  url: string;
  /** Where it is saved; empty while Shifting asks where. */
  path: string;
  state: 'progressing' | 'completed' | 'cancelled' | 'interrupted';
  received: number;
  /** Zero when the site doesn't say how big it is. */
  total: number;
  perSecond: number;
  startedAt: string;
};

/** What Shifting does with a page: a plain page is only shown; a Slack page is read for Home. */
export type PageType = 'plain' | 'slack';

/**
 * A named set of sign-ins, such as Work or Personal: its pages share cookies with each other and with no other space.
 * A group is one too: one entry in the column holding up to 8 pages of any type, always pinned, with sign-ins of its own.
 */
export type BrowserSpace = { id: string; name: string; group?: true };

/** A web page visited in the last 30 days: one line per page, space and day. */
export type RecentWebPage = Pick<InAppBrowserTab, 'url' | 'title' | 'favicon' | 'spaceId'> & { visitedAt: string };

export type InAppBrowserState = {
  tabs: InAppBrowserTab[];
  activeTabId: string | null;
  spaces: BrowserSpace[];
  /** The space links from Shifting and other apps open in; null is the last space used. */
  linksSpace: string | null;
};

/** Match counts for the app or a browser page's find-in-page search. */
export type FindResult = {
  activeMatchOrdinal: number;
  matches: number;
  tabId?: string;
};

export type CherryPickPreviewCommit = {
  position: number;
  sourceSha: string;
  title: string;
  author: string;
  committedAt: string;
  changedPaths: string[];
  /** Backed by ancestry or an exact `-x` line only, never a title or a guess. */
  alreadyOnTarget: boolean;
  targetMatchKind?: string;
  /** CLEAN | CONFLICT | NOT_ANALYZED */
  conflictStatus: string;
  /** Paths a simulated pick would conflict on. */
  conflictFiles: string[];
  pullRequestNumber?: number;
  pullRequestTitle?: string;
  pullRequestUrl?: string;
  pullRequestMergedAt?: string;
};

export type CherryPickPreview = {
  previewId: string;
  repository: string;
  sourceRemote: string;
  targetRemote: string;
  targetBranch: string;
  localTargetBranch: string;
  sourceBaseSha: string;
  sourceTipSha: string;
  targetSha: string;
  commits: CherryPickPreviewCommit[];
  warnings: string[];
  expiresAt: string;
};

export type CherryPickPreviewRequest = {
  workspaceId: string;
  /** Configured remote to read the range from; the linked upstream when absent. */
  sourceRemote?: string;
  sourceBaseRef: string;
  sourceTipRef: string;
  targetBranch: string;
};

/** A merged pull request of `owner/repo`, read through one of the workspace's source remotes. */
export type CherryPickPullRequestPreviewRequest = {
  workspaceId: string;
  sourceRemote: string;
  owner: string;
  repo: string;
  number: number;
  targetBranch: string;
};

export type AgentProviderReadiness =
  | 'READY'
  | 'AUTHENTICATION_REQUIRED'
  | 'CLI_MISSING'
  | 'UNSUPPORTED'
  | 'DEGRADED'
  | 'TEMPORARILY_UNAVAILABLE';

/** Provider facts that control what the shared task UI may truthfully offer or render. */
export type AgentCapabilitiesDto = {
  structuredPlans: boolean;
  nestedAgentActivity: boolean;
  steering: boolean;
  permissionPolicies: string[];
  attachmentMediaTypes: string[];
};

/** What a turn or task did with tools, folded from persisted events when each turn ended. */
export type ToolCountersDto = {
  toolCalls: number;
  exploreActions: number;
  /** Times the provider compacted the task's own conversation. */
  compactions: number;
};

/** Token and cost totals the backend reports for a task or turn. */
export type AgentMetricsDto = {
  inputTokens: number;
  cachedInputTokens: number;
  outputTokens: number;
  cost: number | null;
  elapsed: string;
  counters?: ToolCountersDto;
};

/** The exact comments from one reviewer that the user may give to Auto-Review fix. */
export type ReviewFixApprovalDto = {
  requestId: string;
  repo: string;
  number: number;
  author: string;
  comments: { commentId: number; path: string | null; line: number | null; url: string | null; comment: string }[];
};

/** A reply Auto-Review fix holds for the user to check before it posts. */
export type HeldReviewReplyDto = {
  commentId: number;
  author: string | null;
  /** The reviewer comment it answers, while that is still the thread's latest. */
  comment: string | null;
  url: string | null;
  reply: string;
  fixed: boolean;
  postAt: string;
};

/** What an agent prepared for a pull request on this Mac, as its card draws it: answers to its reviewers, a fix, or both. Nothing is sent before the user clicks. */
export type ReviewAnswersDto = {
  taskId: string;
  workspaceId: string;
  repo: string;
  number: number;
  url: string;
  /** A click sends the ready ones. Commits by someone else on the branch, or an agent that ended without them, leave nothing to send. */
  state: 'WORKING' | 'READY' | 'MOVED' | 'FAILED' | 'STOPPED';
  since: string;
  /** The commit a click sends with every ready answer; null while none is ready. */
  head: string | null;
  commits: number;
  /** The base branch those commits were moved onto, so that they take the place of the pull request's own; null for commits on top of them. */
  onto: string | null;
  additions: number;
  deletions: number;
  /** How the tests of the change ended, as the agent ran them here; null when it said nothing of them. */
  tests: { result: 'PASSED' | 'FAILED' | 'NOT_RUN'; failing: string | null } | null;
  /** Why the agent could not finish. */
  problem: string | null;
  /** What someone else pushed meanwhile; `by` is null when it only brought the base branch in, or came from this Mac. */
  moved: { by: string | null; commits: number } | null;
  fix: AnswerFixDto | null;
  answers: ReviewAnswerDto[];
  /** What a click sends besides the changes the answers show, such as their tests. */
  otherFiles: AnswerChangeDto[];
};

/** What keeps a pull request of the user's from merging, which an agent can mend. */
export type PullChore = 'FAILING_CHECKS' | 'CONFLICT';
/** What the agent mended, which no comment asked for; the code it changed is among the other files. Its id names it where a comment's id names an answer. */
export type AnswerFixDto = {
  id: number; chore: PullChore; /** A click pushes it; the agent still works on one that is not. */ ready: boolean;
  /** What was wrong and what it changed, in the agent's own words. */
  said: string | null;
};

export type ReviewAnswerDto = {
  commentId: number;
  /** The comment that opened its thread. */
  threadId: number;
  author: string;
  comment: string;
  at: string | null;
  url: string | null;
  path: string | null;
  line: number | null;
  /** The line of code the comment is on. */
  code: string | null;
  /** A click sends it; the agent still works on one that is not. */
  ready: boolean;
  reply: string | null;
  /** The agent changed the code for it. */
  changed: boolean;
  /** The test the agent added for it. */
  test: string | null;
  change: AnswerChangeDto | null;
  /** What only the user can answer: what the reviewer asks and the two answers to pick from, the recommended one first. */
  decision: { question: string; choices: { label: string; reason: string; reply: string; change: boolean }[] } | null;
};

/** What a click changes in one file, as the diff's hunks; `cut` when they leave out the end of a long change. */
export type AnswerChangeDto = { path: string; additions: number; deletions: number; patch: string; cut: boolean };

/** What the user clicked: the commit their card showed, each reply as it stands on it, and which answer they picked, both by comment. */
export type AnswersClickDto = { head: string; replies: Record<number, string>; picked: Record<number, number> };

/** What a click sent. `failed` replies may not be on the pull request; `changing` when the agent first makes the change they picked. */
export type SentAnswersDto = { commits: number; replies: number; failed: number; changing: boolean };

export type ReviewFixSummaryDto = {
  /** Comments waiting for permission to start a fix. */
  approvals: number;
  /** Asked of the agent and not yet answered or posted. */
  waiting: number;
  fixed: number;
  declined: number;
  /** Posts that failed or whose outcome is unknown, and comments the agent never answered. */
  needsYou: number;
};

export type AutoMergeSummaryDto = {
  state: 'WAITING' | 'READY' | 'MERGING' | 'MERGED' | 'QUEUED' | 'FAILED' | 'UNKNOWN' | 'CANCELLED';
  /** When a ready pull request merges. */
  mergeAt: string | null;
  /** Why it waits, or what the merge did. */
  message: string | null;
};

/** Where a task's one review before publishing stands, in a repository with the Reviewer on. */
export type ReviewRoundSummaryDto = {
  stage: 'NOT_STARTED' | 'REVIEWING' | 'REVIEWED' | 'FIXING' | 'DONE';
  /** The review's comments still open. */
  comments: number;
};

/** How far a task's delivery goes; each level includes every level before it. */
export type AutomationLevel = 'COMMIT' | 'DRAFT_PR' | 'CI_FIX' | 'REVIEW_FIX' | 'MERGE';

export type DevelopmentAutomationDto = ReturnType<typeof agentContracts.parseDevelopmentAutomation>;

export type McpServerConfig = {
  name: string;
  transport: 'HTTP' | 'STDIO';
  target: string;
  args: string[];
  auth: 'NONE' | 'BEARER' | 'OAUTH';
  clientId: string | null;
  callbackPort: number | null;
  allRepositories: boolean;
  workspaceIds: string[];
};
export type McpServerInput = McpServerConfig & { token?: string; clientSecret?: string; environment?: Record<string, string> };
export type McpServerDto = McpServerConfig & {
  id: string;
  /** A local command has saved environment variables, whose values never come back. */
  hasEnvironment: boolean;
  /** A bearer server has a saved token, whose value never comes back. */
  hasToken: boolean;
  /** A browser sign-in server's client has a saved secret, whose value never comes back. */
  hasClientSecret: boolean;
};
/** The repositories that may use one Jira site, by its cloud id, or one website with everything under it. A source without a line is open to all. */
export type SourceLimitDto = { kind: 'JIRA' | 'WEB'; id: string; host: string; allRepositories: boolean; workspaceIds: string[] };
export type SourceTaskDto = { taskId: string; workspaceId: string; title: string };
export type McpLaneState = 'CONNECTED' | 'SIGN_IN_NEEDED' | 'WAITING' | 'FAILED' | 'UNKNOWN';
/** One agent account and what it found for each server; `unavailable` says why it checked none. */
export type McpLaneDto = {
  laneId: string;
  label: string;
  agent: 'CLAUDE' | 'CODEX' | 'DEEPSEEK' | 'ANTIGRAVITY';
  unavailable: string | null;
  servers: { serverId: string; state: McpLaneState; detail: string | null; tools: string[] }[];
};

/** Who the user is in Slack, read through the agent's own Slack sign-in. */
export type SlackProfileDto = { userId: string; name: string; workspace: string };

/** One Slack message on a Home card, in its sender's words. */
/** What a channel, or a kind of DM, brings to Home from a workspace a Slack page shows. */
export type SlackGroupReach = 'EVERY_MESSAGE' | 'MENTIONS' | 'CATCH_UP' | 'OFF';
export type SlackGroupDay = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';
/** One channel's rule; a catch-up names its days. */
export type SlackGroupChannelRule = { reach: SlackGroupReach; days: SlackGroupDay[] };
/**
 * A workspace the Slack pages are signed in to, with its settings: `live` while a Slack page shows it; otherwise it is
 * checked every `everyMinutes`, or never at 0. `channels` holds the channels whose rule isn't mentions only.
 */
export type SlackGroupWorkspaceDto = {
  team: string; name: string; url: string; userId: string; live: boolean; mentions: { id: string; handle: string }[];
  everyMinutes: number; dms: SlackGroupReach; mpims: SlackGroupReach; channels: Record<string, SlackGroupChannelRule>; checkedAt: string | null;
};
/** What to change of one workspace's settings; a channel set to mentions only goes back to the default. */
export type SlackGroupChange = { everyMinutes?: number; dms?: SlackGroupReach; mpims?: SlackGroupReach; channels?: Record<string, SlackGroupChannelRule> };
export type SlackGroupChannelDto = { id: string; name: string; private: boolean };

/** One message on a card; `blocks` is Slack's own structure of it as JSON, for a message read from a Slack page. */
export type SlackPostDto = { ts: string; authorId: string; authorName: string; text: string; permalink: string; sentAt: string; blocks?: string | null };

/** One Home card: a Slack thread, or a DM conversation, with the messages for the user since their own last word there. */
export type SlackCardDto = {
  key: string;
  /** The Slack workspace: its team id for a message read from a Slack page, or the MCP server that found it. */
  serverId: string;
  channelId: string;
  channelName: string;
  threadTs: string;
  /**
   * Why it is here: a mention of the user or of one of their groups, a DM, someone's reply in a thread the user wrote in, a channel
   * read whole, or a channel's catch-up.
   */
  kind: 'MENTION' | 'GROUP' | 'DM' | 'THREAD' | 'CHANNEL' | 'CATCHUP';
  /** Whether the user started the thread. */
  yours: boolean;
  group: string | null;
  posts: SlackPostDto[];
  /** Where the question the user handed to an agent stands, read from its task. */
  handoff: SlackHandoffDto | null;
};

export type SlackHandoffStatus = 'STARTING' | 'RUNNING' | 'NEEDS_YOU' | 'ANSWERED' | 'STOPPED' | 'FAILED';

/** One task the Assistant started for a Slack card from the user's words, and where it stands. */
export type SlackHandoffDto = {
  taskId: string;
  workspaceId: string | null;
  title: string;
  agent: string;
  /** The latest turn, whose waiting question is read by it. */
  turnId: string | null;
  model: string | null;
  repository: string;
  branch: string | null;
  status: SlackHandoffStatus;
  /** The agent's own plan; a done step reads "step — result". */
  steps: { text: string; state: 'PENDING' | 'IN_PROGRESS' | 'COMPLETED' }[];
  /** The approval or question that waits on the user. */
  approvalId: string | null;
  answer: string | null;
  reason: string | null;
  questions: string[];
  plan: string;
  /** A short reply the user may post while the agent works. */
  letThemKnow: string | null;
  at: string;
  endedAt: string | null;
  /** Whether the user wrote in the conversation since handing it off, so the card no longer offers the short reply. */
  replied: boolean;
  /** The Jira ticket the user created from the answer. */
  ticket: SlackTicketDto | null;
};

export type SlackTicketDto = { connectionId: string; cloudId: string; issueId: string; key: string; title: string };

/** Where a ticket from Slack goes: a Jira site, a project and a work type. */
export type SlackTicketDestination = { connectionId: string; cloudId: string; project: string; typeId: string };

/** A ticket the Messages model drafted from the answer, and where the user's last one went. */
export type SlackTicketDraftDto = { title: string; description: string; labels: string[]; last: SlackTicketDestination | null };

export type SlackTicketCreatedDto = { ticket: SlackTicketDto; url: string; warning: string | null };

/**
 * A reply to a card's conversation: the Slack page's workspace (its team id; Polish finds the card's when none), the thread it answers,
 * or none for a DM outside any thread, and the card's first message.
 */
export type SlackReplyInput = { serverId?: string | null; channelId: string; threadTs: string | null; conversationTs: string; text: string };

/** Words to post as the user through a workspace's Slack page, named by its team id. */
export type SlackSendInput = { team: string; channelId: string; threadTs: string | null; text: string; /** They wait in main under these ids; with one the words can be missing. */ files?: AddedFile[] };

/** Each person's Slack picture in one workspace, by Slack user ID. */
export type SlackWorkspacePicturesDto = { serverId: string; pictures: Record<string, string> };

/** A posted reply, as Slack's own link names it. Of one with pictures Slack does not say which message it is: the link leads to its conversation. */
export type SlackSentDto = { permalink: string; ts: string | null };

/** A thread as its Slack page read it: its first message, then each reply, with Slack's structure as JSON. */
export type SlackThreadDto = { channelId: string; posts: { ts: string; authorId: string; authorName: string; text: string; blocks?: string | null }[] };

/** Settings → Slack, the sign-ins `@Slack` reads through: the Messages model's account that signs in to Slack, and each Slack workspace. */
export type SlackViewDto = {
  laneId: string;
  laneLabel: string;
  claude: boolean;
  workspaces: SlackWorkspaceDto[];
};

/**
 * One Slack workspace `@Slack` reads: its Slack MCP server, who the user is there once read, and its agent. `codex`: reached through the
 * Slack app connected in the Codex app, rather than a sign-in Claude makes here.
 */
export type SlackWorkspaceDto = { serverId: string; profile: SlackProfileDto | null; agent: SlackAgentDto; codex: boolean };

/** The agent a Slack workspace uses: the Messages model (`explicit` false) until the user chooses another account and model for it. */
export type SlackAgentDto = { laneId: string; label: string; model: string; modelLabel: string; explicit: boolean; claude: boolean };

export type AgentTaskDefaultsDto = {
  mcpServerIds?: string[];
  developmentAutomation?: DevelopmentAutomationDto | null;
  model: string | null;
  effort: string | null;
  /** Null or absent uses standard speed; Fast uses the model catalog's opaque tier id. */
  serviceTier?: string | null;
  permissionPolicy: string;
};

export type AgentTaskSummaryDto = {
  finalResponse: string | null;
  resultBranch: string | null;
  resultHead: string | null;
  metrics: AgentMetricsDto;
  notes: string | null;
  /** What is kept about each subagent once the transcript that held its steps is gone. */
  children: AgentChildSummaryDto[];
};

export type AgentChildSummaryDto = {
  threadId: string;
  parentThreadId: string | null;
  label: string;
  purpose: string | null;
  outcome: string;
  result: string | null;
  startedAt: string | null;
  endedAt: string | null;
};

/**
 * The one operation currently allowed to touch the task's checkout.
 *
 * A claim that outlives the task's turns means the provider could not be shown to have stopped
 * writing; every mutation control stays disabled until it is resolved.
 */
export type AgentMutationClaimDto = {
  kind: string;
  ownerId: string;
  acquiredAt: string;
};

/** What a task list row names about its pull request. */
export type AgentTaskPullRequestDto = Pick<PullRequestDto, 'number' | 'title' | 'state' | 'draft'> & {
  /** Older Cloud hosts omit the repository that owns the pull request. */
  repo?: string;
};

/** What a task's checkout holds beyond its start: files not yet committed, and commits made since. */
export type AgentTaskChangesDto = { uncommitted: boolean; commits: number };

/** What a task last said and waits on, read from local stores without reaching its provider. */
export type AgentTaskActivityDto = {
  /** The start of the newest root message; the task's generated first request carries its turn. */
  lastMessage: { author: 'USER' | 'AGENT'; text: string; at: string; turnId: string | null } | null;
  pendingApproval: Pick<AgentPendingApprovalDto, 'approvalId' | 'occurredAt' | 'title' | 'detail' | 'approvalKind' | 'scope'> | null;
  latestTurn: { id: string; state: string; endedAt: string | null } | null;
};

export type AgentTaskDto = {
  jiraSource?: JiraTaskSource | null;
  issueSource?: AgentIssueSourceDto | null;
  interactive?: boolean;
  developmentContinuationUnfinished: boolean;
  developmentCi?: AgentDevelopmentCiDto | null;
  /** The pull request the backend picked from the generated branch's stored rows; absent without one. */
  pullRequest?: AgentTaskPullRequestDto | null;
  /** How the review comments Auto-Review fix handed to the agent stand; absent before the first one. */
  reviewFix?: ReviewFixSummaryDto | null;
  /** Where Auto-merge stands; absent before the pull request is first checked. */
  autoMerge?: AutoMergeSummaryDto | null;
  /** Where the review before publishing stands; absent without the repository's Reviewer and in task lists. */
  reviewRound?: ReviewRoundSummaryDto | null;
  id: string;
  workspaceId: string;
  generatedBranch: string | null;
  title: string;
  /** PROVISIONAL until the agent's first answer proposes a name (AGENT); a rename is USER and final. */
  titleSource: string;
  laneId: string;
  defaults: AgentTaskDefaultsDto;
  state: string;
  mutationClaim: AgentMutationClaimDto | null;
  version: number;
  createdAt: string;
  updatedAt: string;
  terminalAt: string | null;
  terminalReason: string | null;
  metrics: AgentMetricsDto;
  summary: AgentTaskSummaryDto | null;
  deleteAfter: string | null;
  checkoutRemovedAt: string | null;
  /** When the task was shelved. An archived task keeps everything but stays off Home and the overview. */
  archivedAt: string | null;
};


/** An image the turn ran with, as the backend names it: an opaque id, its name and type, never bytes or a path. */
export type AgentAttachmentReferenceDto = {
  id: string;
  name: string;
  mediaType: string;
};

export type AgentTurnSettingsDto = AgentTaskDefaultsDto & {
  laneId?: string | null;
  maximumRuntimeMillis: number;
  attachments: AgentAttachmentReferenceDto[];
};

export type DevelopmentResultDto = {
  readyForDelivery: boolean;
  message: string | null;
  /** Whether the turn waits on the user's answer; holding delivery alone asks nothing. */
  asks?: boolean;
};

export type AgentTurnDto = {
  /** Display hint from saved workflow metadata; never an authorization. */
  workflowRequest?: 'CHERRY_PICK' | 'REBASE' | 'CONTEXT_BUILD' | 'ASSISTANT_CONTINUATION' | null;
  /** Latest root plan, independent of the loaded transcript; an empty list explicitly clears it. */
  plan?: Extract<AgentEventEnvelope, { type: 'plan_updated' }>['payload']['items'] | null;
  developmentResult?: DevelopmentResultDto | null;
  developmentOrigin?: { kind: 'AUTO_COMMIT' | 'PRIVACY_REPAIR' | 'CREATE_DRAFT_PR' | 'REFINE_SUMMARY'; parentUserTurnId: string } | null;
  id: string;
  taskId: string;
  state: string;
  version: number;
  createdAt: string;
  startedAt: string | null;
  endedAt: string | null;
  cancellationRequestedAt: string | null;
  /** Whether the provider acknowledged the input; a started but unacknowledged turn is uncertain. */
  delivered: boolean;
  /** Core proved the request failed before the provider call, so an explicit retry is safe. */
  knownUnsent: boolean;
  settings: AgentTurnSettingsDto | null;
  /** Typed operational cause for a failed turn; absent/null on ordinary and legacy failures. */
  failureKind?: 'AUTHENTICATION_REQUIRED' | null;
  terminalReason: string | null;
  metrics: AgentMetricsDto;
  /** Repository guideline files that went with the turn's input, by path; empty when none were read. */
  guidelines?: string[];
  /** Repository memories that went with the turn's input, each as the agent received it. */
  memories?: { id: string; line: string }[];
  /** What Shifting put before the turn's message; null or absent when it put nothing there. */
  start?: TurnStartDto | null;
  /** The rule that sent the turn's message; null or absent when none did. */
  rule?: RuleSourceDto | null;
};

/** One thing that work touches, as a person sees it. Other people may have written its title, so it is only ever plain text. */
export type WorkRefDto = {
  /** page, jira, issue, pull, task, work, epic or slack; one this version does not know shows as a link. */
  kind: string;
  /** What opens it again, such as DEMO-7, owner/repo#12 or task:<id>. */
  name: string;
  title: string;
  /** Its state and counts in a few words; of one that could not be read, the reason. */
  facts: string;
  /** open, draft, merged or closed of a pull request or an issue, else empty. */
  state: string;
  address?: string | null;
  /** Whose page shows it, for a task, a work item or an Epic. */
  workspaceId?: string | null;
};

/** What Shifting put before a turn's message: what the work started from, what that links to, and what could not be read. */
export type TurnStartDto = {
  from: WorkRefDto[];
  links: WorkRefDto[];
  /** Other links that are not in the list. */
  more: number;
  /** Earlier tasks on the same thing. */
  earlier: WorkRefDto[];
  /** Each with its reason as `facts`. */
  unread: WorkRefDto[];
  /** Whether the conversation had held it before, so it is no news. */
  again: boolean;
};

export type AgentDevelopmentCiDto = ReturnType<typeof agentContracts.parseAgentDevelopmentCi>;

export type CiAutofixRunDto = ReturnType<typeof agentContracts.parseCiAutofixRun>;

export type CreateAgentTaskRequest = {
  itemSettings?: ItemStartChoice['itemSettings'];
  browserNotes?: BrowserNotes;
  jiraSource?: JiraSourceRequest;
  issueSource?: IssueTaskSourceRequest;
  /** The work item a task without a source is for; the task becomes its attempt. */
  workItemId?: string;
  /** The merged or closed pull request the task goes on from. */
  cameFrom?: { repo: string; number: number };
  /** The email the task is about, which its agent can open with the answers to it. `profile` is Shifting's id for the account's sign-in. */
  mail?: { profile: string; threadId: string; subject: string };
  developmentAutomation?: DevelopmentAutomationDto;
  /** Client-generated identity makes task provisioning safe to replay after a lost response. */
  taskId: string;
  workspaceId: string;
  /** The first message; it creates the task and names it until the agent answers. */
  message: string;
  /** The part of the message the user typed or picked as an answer, the only part that counts as their words; empty when a button wrote all of it. */
  typed: string;
  laneId: string;
  defaults: AgentTaskDefaultsDto;
  /** Opaque native-picker drafts; Electron resolves their bytes only when sending. */
  draftAttachmentIds?: string[];
  /** Web pages' text held in Electron, written into the new task's folder before its first turn reads the message naming them. */
  draftPageIds?: string[];
  /** The composite request also starts the first turn exactly once. */
  idempotencyKey: string;
};

export type StartAgentTurnRequest = {
  developmentAutomation?: DevelopmentAutomationDto;
  taskId: string;
  message: string;
  /** As in {@link CreateAgentTaskRequest}; null for a message sent again from before messages said so, whose words the backend tells by the earlier rule. */
  typed: string | null;
  /** Defaults must be the version the composer displayed, not a later cross-window update. */
  expectedTaskVersion: number;
  /** Makes a retried start return the original turn instead of creating a second one. */
  idempotencyKey: string;
  /** Opaque references the backend issued for images stored on this task; never paths. */
  attachments?: string[];
};

/** Input for the turn running now; the turn named is the one on screen, any other is refused. */
export type SteerAgentTurnRequest = {
  turnId: string;
  message: string;
  /** As in {@link CreateAgentTaskRequest}. */
  typed: string;
  idempotencyKey: string;
  attachments?: string[];
};

/** What became of one steer. UNKNOWN is final: it was sent and nothing says whether it arrived. */
export type AgentInputDeliveryDto = ReturnType<typeof agentContracts.parseAgentInputDelivery>;

/** A request to run after the current turn; the version is the one this screen saw. */
export type QueueAgentInputRequest = {
  developmentAutomation?: DevelopmentAutomationDto;
  taskId: string;
  workspaceId: string;
  message: string;
  /** As in {@link CreateAgentTaskRequest}. */
  typed: string;
  expectedVersion: number;
  idempotencyKey: string;
  attachments?: string[];
};

/** A request waiting in the task's queue. The preview is bounded; the whole text reaches the transcript when it runs. */
export type AgentQueuedInputDto = ReturnType<typeof agentContracts.parseAgentQueuedInput>;

export type AgentQueuedInputDraftDto = {
  message: string;
  /** The part of the message the user typed. */
  typed: string;
  settings: AgentTurnSettingsDto;
  attachments: AgentAttachmentDto[];
};

/** A stored, verified image the task owns; the renderer only ever sees these facts. */
export type AgentAttachmentDto = ReturnType<typeof agentContracts.parseAgentAttachment>;

/** A file added to words for an agent. It waits in main as a draft, which goes by its id. */
export type AddedFile = { id: string; title: string };

/** A picture as it came with a paste. */
export type PastedPicture = { name: string; mediaType: string; bytes: Uint8Array };

export type AgentDraftAttachmentDto = {
  id: string;
  name: string;
  mediaType: string;
  bytes: Uint8Array;
};

type AgentAttachmentBytesDto = {
  mediaType: string;
  bytes: Uint8Array;
};

/** What the user chose on a card; a task-wide allow reaches the backend as an allow that covers the task. */
export type AgentApprovalDecision = 'ALLOW' | 'ALLOW_FOR_TASK' | 'DENY';

export type AgentApprovalDto = {
  approvalId: string;
  decision: 'ALLOW' | 'DENY';
  /** Whether the allow also answers the task's later commands with the same leading words. */
  forTask: boolean;
  resolvedAt: string;
  timedOut: boolean;
};

/** What stopping a task's provider runtime would interrupt, and the generation the stop must echo. */
export type AgentRuntimeStopImpactDto = ReturnType<typeof agentContracts.parseAgentRuntimeStopImpact>;

/** The creation step an in-flight createAgentTask is in; null before the first step and once the call has returned. */
export type AgentTaskStartupPhase = 'PROVIDER' | 'REPOSITORY' | 'NAMING' | 'WORKTREE' | 'ATTACHMENTS' | 'SIGN_IN' | 'SESSION';
export type AgentTaskStartupDto = { phase: AgentTaskStartupPhase | null };

export type AgentCompletionDto = ReturnType<typeof agentContracts.parseAgentCompletion>;

/** How the event stream itself is doing, as opposed to what it carries. */
export type AgentStreamConnectionState = 'connecting' | 'open' | 'reconnecting' | 'failed';

/**
 * One push from a task subscription.
 *
 * Carries the subscription and task it belongs to so a renderer that has moved on can ignore
 * events still arriving for the screen it left.
 */
export type AgentStreamPayload =
  | { kind: 'events'; events: AgentEventEnvelope[] }
  | { kind: 'changed'; sequence: number; turnId: string | null }
  | { kind: 'state'; state: AgentStreamConnectionState; detail?: string };

/**
 * A bounded slice of Shifting's event log, with opaque adjacent-page cursors. Streamed message pieces that their completed
 * message replaces are left out, so the events may skip sequences inside the slice's own bounds; both are null for an empty slice.
 */
export type AgentHistoryPageDto = {
  events: AgentEventEnvelope[];
  firstSequence: number | null;
  lastSequence: number | null;
  beforeCursor: string | null;
  afterCursor: string | null;
  /** At the live end, where the next append will start. There is no newer page to browse yet. */
  tailCursor?: string | null;
  latestSequence: number;
};

export type AgentPendingApprovalDto = {
  approvalId: string;
  taskId: string;
  turnId: string;
  source: AgentEventEnvelope['source'];
  occurredAt: string;
  /** When the agent stops waiting for an answer. */
  expiresAt: string;
  title: string;
  detail: string;
  approvalKind: string;
  scope: string[];
  /** Whether the action stays inside the provider's sandbox. */
  sandboxed: boolean;
  availableDecisions: string[];
  actionable: boolean;
};

export type AgentStreamMessage = {
  subscriptionId: string;
  taskId: string;
} & AgentStreamPayload;

export type AgentProviderStatus = {
  laneId: string;
  readiness: AgentProviderReadiness;
  version?: string | null;
  diagnostic: string;
  capabilities: AgentCapabilitiesDto;
  /** The exact command that signs this lane in, when a generic login would land elsewhere. */
  signInCommand?: string | null;
};

/** Typed preflight refusal: no task/turn mutation happened and the lane remedy is safe to show. */
export type AgentProviderUnavailableDto = {
  timestamp: string;
  status: 503;
  code: 'AGENT_PROVIDER_UNAVAILABLE';
  laneId: string;
  readiness: AgentProviderReadiness;
  diagnostic: string;
  signInCommand: string | null;
  path: string;
};

export type CherryPickExecutionItem = {
  position: number;
  sourceSha: string;
  title: string;
  /** PENDING | ALREADY_ON_TARGET | USER_SKIPPED | APPLIED | EMPTY_SKIPPED */
  result: string;
  targetSha?: string | null;
  pullRequestNumber?: number | null;
};

export type CherryPickStage = 'APPLY' | 'BUILD' | 'PUBLISH' | 'CI_FIX' | 'SQUASH' | 'MERGE';

/** One commit on the work branch: a copied source commit, or the one fixup directly after it. */
export type CherryPickBranchCommit = {
  sha: string;
  subject: string;
  sourceSha?: string | null;
  fixupOf?: string | null;
  origin?: 'CONFLICT' | 'BUILD' | 'CI' | null;
};

/** Where an execution stands after its commits apply, as the backend last saw its branch. */
export type CherryPickLifecycle = {
  stage: CherryPickStage;
  /** False for an execution a backport chain started; it stops after applying. */
  delivers: boolean;
  baseSha: string;
  hold?: {
    reason: 'USER' | 'PUBLISH_FAILED' | 'CI_FAILED' | 'REBASE_FAILED' | 'SQUASH_FAILED' | 'PULL_REQUEST_CLOSED';
    summary: string;
    at: string;
  } | null;
  commits: CherryPickBranchCommit[];
  rebases: Array<{
    number: number;
    baseSha: string;
    targetMoved: number;
    state: 'RUNNING' | 'DONE' | 'FAILED';
    summary?: string | null;
    startedAt: string;
    endedAt?: string | null;
  }>;
  ciRunIds: string[];
  squash?: { approvedHead: string; approvedAt: string; resultHead?: string | null; fixups: CherryPickBranchCommit[] } | null;
  readyForReview: boolean;
  notes: Array<{ text: string; at: string }>;
};

export type CherryPickExecution = {
  executionId: string;
  workspaceId: string;
  repository: string;
  /** `owner/repo` the commits come from, when a related repository supplied them. */
  sourceRepository?: string | null;
  workBranch: string;
  localTargetBranch: string;
  targetBranch: string;
  /** RUNNING | PAUSED | FINISHED */
  status: string;
  currentStep?: string | null;
  pauseReason?: string | null;
  finishReason?: string | null;
  summary?: string | null;
  initialTargetSha: string;
  currentTargetSha: string;
  currentPosition?: number | null;
  pullRequestDraft?: { title: string; body: string } | null;
  delivery?: {
    pushRemote: string;
    head: string;
    sha: string;
    pullRequestNumber?: number | null;
    pullRequestUrl?: string | null;
  } | null;
  items: CherryPickExecutionItem[];
  /** The conversation that resolves conflicts, builds and rebases. */
  agentTaskId?: string | null;
  lifecycle: CherryPickLifecycle;
  /** When the execution started and last moved, which the Tasks page groups it by. */
  createdAt: string;
  updatedAt: string;
  terminalAt: string | null;
};

export type CherryPickExecutionRequest = {
  workspaceId: string;
  previewId: string;
  expectedSourceBaseSha: string;
  expectedSourceTipSha: string;
  expectedTargetSha: string;
  userSkippedSourceShas: string[];
  laneId: string;
  /** The conflict resolver's model and effort; null leaves the lane's own defaults. */
  model: string | null;
  effort: string | null;
  idempotencyKey: string;
  pullRequestTitle: string;
  pullRequestBody: string;
};

type GitRemoteDto = {
  name: string;
  url: string;
  /** The remote's default branch, when its HEAD symref is known locally. */
  headBranch?: string | null;
};

export type GitOverviewDto = {
  currentBranch: string;
  branches: string[];
  remotes: GitRemoteDto[];
};

export type GitCommitDto = {
  sha: string;
  title: string;
  body: string;
  author: string;
  authorAvatarUrl?: string | null;
  committer: string;
  committerAvatarUrl?: string | null;
  authoredAt: string;
  committedAt: string;
  pullRequestNumber?: number | null;
  pullRequestTitle?: string | null;
};

export type CommitHistorySourceDto = 'WORKSPACE' | 'UPSTREAM' | 'REMOTE';

export type CommitHistoryRefDto = {
  source: CommitHistorySourceDto;
  branch: string;
  /** Extra remote-source name; present exactly when source is REMOTE. */
  remote?: string;
};

export type CommitRefreshStatusDto = {
  workspaceId: string;
  state: 'IDLE' | 'FAILED';
  lastAttemptAt?: string | null;
  lastSucceededAt?: string | null;
  error?: string | null;
};

type CommitHistorySnapshotDto = {
  commits: GitCommitDto[];
  refresh: CommitRefreshStatusDto;
};

/** Text the user marked on a web page, and that page's address: the text stays as private as the page, wherever they go on to. */
export type MarkedText = { text: string; url: string };

/** What Ask sends of a page: whole text, its first part, or its address alone and why. */
export type WebPageRead = {
  url: string;
  title: string;
  read: 'WHOLE' | 'PART' | 'LEFT_OUT' | 'SIGN_IN' | 'PDF' | 'NOT_LOADED';
  text?: string;
  /** The last heading of the part sent, when a long page was cut. */
  stopsAt?: string;
};

export type AgentModelType = 'DEVELOPMENT' | 'REVIEW' | 'BROWSER' | 'MESSAGES';

/**
 * One agent type's resolved model. `explicit` is false when nothing is stored
 * at the level asked for and the value came from the level below — Review
 * inheriting Development, or a workspace inheriting the global value.
 */
export type AgentModelSettingDto = {
  type: AgentModelType;
  explicit: boolean;
  configId: string;
  label: string;
  model: string;
  modelLabel: string;
  effort?: string | null;
};

export type WorkspaceCommitsTargetDto = {
  remote: 'origin' | 'upstream';
  branch: string;
  overridden: boolean;
};

export type BackportChainRouteDto = {
  workspaceId: string; repository: { owner: string; repo: string }; remote: string; branch: string;
};
export type BackportChainPrDto = { owner: string; repo: string; number: number };
export type BackportChainViewDto = {
  chain: {
    /** Null when the chain was started from Commits rather than an agent conversation. */
    id: string; workspaceId: string; requestingTaskId: string | null; sourceTaskId: string | null; source: BackportChainRouteDto;
    sourcePullRequest: BackportChainPrDto | null; sourceMerged: boolean;
    acceptances: { operationKey: string; turnId: string | null; destinations: string[] }[];
    hops: { sourceHop: number; route: BackportChainRouteDto; executionId: string | null; pullRequest: BackportChainPrDto | null;
      selection: { commits: string[]; tipSha: string } | null; landedSource: { commits: string[]; mergeSha: string } | null; completed: boolean; noOp: boolean;
      /** The task the pull request has, and what the agent that solved the conflicts said about them. */
      taskId: string | null; report: string | null }[];
    state: 'ACTIVE' | 'BLOCKED' | 'STOPPING' | 'STOPPED' | 'COMPLETED'; reason: string | null; createdAt: string; updatedAt: string; version: number;
  };
  title: string; requestingRepository: string; archived: boolean;
  /** How far each destination has come: the commit being copied, how many had a conflict, and the newest CI run of its pull request's task. */
  progress: { status: string; summary: string | null; position: number | null; commits: number; conflicts: number; ci: AgentDevelopmentCiDto | null }[];
};

export type LinkedWorkspaceWorkDto = {
  sourceWorkspaceId: string; sourceRepository: string; sourceTaskId: string; sourceTitle: string; sourceTurnId: string;
  targetTaskId: string | null; targetWorkspaceId: string; targetTitle: string; repository: string;
  kind: 'FORK' | 'DEPENDENCY' | 'SAME'; purpose: 'INVESTIGATE' | 'FIX'; question: string;
  revision: string; commit: string | null; state: string; turnId: string | null;
  result: string | null; limitation: string | null; createdAt: string; archived: boolean;
  /** Where the target sits from the source's side; null once the relationship is gone. */
  direction: RelatedWorkspaceDto['position'] | null;
  sourcePullRequest: LinkedPullRequestDto | null;
  pullRequest: LinkedPullRequestDto | null;
  /** The link's own id: the task it starts, which a suggestion has not created yet. */
  linkId: string;
  /** The source task holds until this split's pull request merges; {@code waiting} while it still does. */
  waits: boolean;
  waiting: boolean;
  waitEnd: 'MERGED' | 'CONTINUED' | 'CLOSED' | 'STOPPED' | null;
};

/** What a suggestion's card sends with Start task. */
export type LinkedWorkChoice = { laneId: string; model: string; effort: string | null; waits: boolean; question: string };

/** One pull request around a task, or a linked task that has not opened one yet, and how it relates. */
export type RelatedPullRequestDto = {
  relation: 'THIS' | 'STARTED_FROM_HERE' | 'STARTED_THIS' | 'MENTIONED' | 'LINKED';
  direction: RelatedWorkspaceDto['position'] | null;
  repo: string;
  pullRequest: LinkedPullRequestDto | null;
  task: { workspaceId: string; taskId: string; title: string; state: string } | null;
};

/** A Jira ticket behind a pull request, as Shifting last read it. */
export type PullTicketDto = {
  key: string;
  title: string;
  status: string;
  /** How many comments others wrote since the user last opened the ticket in Shifting or, when they never did, since the work began. */
  count: number;
  connectionId: string;
  cloudId: string;
  issueId: string;
};

/** A linked task's pull request as stored; checks and body stay null until its detail was read once. */
export type LinkedPullRequestDto = {
  number: number; title: string; state: string; draft: boolean;
  checks: { passed: number; failed: number; pending: number; skipped: number } | null;
  body: string | null;
};

export type WorkspaceRelationshipDto = {
  unavailableReason?: string | null;
  workspaceId: string;
  kind: 'FORK' | 'DEPENDENCY';
  guidance: string;
  backportByDefault: boolean;
};

/** Where a related workspace sits: own links, links saved to this workspace, and the rest of its repo line. */
export type RelatedWorkspaceDto = {
  workspaceId: string;
  position: 'UPSTREAM' | 'DOWNSTREAM' | 'DEPENDENCY' | 'DEPENDENT';
  /** The git remote this workspace reads that repository through; null when it isn't a source. */
  remote: string | null;
  unavailableReason: string | null;
};

export type RepoLineNodeDto = { workspaceId: string; parentWorkspaceId: string | null };

export type WorkspaceRelationshipsDto = {
  links: WorkspaceRelationshipDto[];
  related: RelatedWorkspaceDto[];
  /** Upstream ancestors oldest first, this workspace, then everything downstream of it. */
  line: RepoLineNodeDto[];
};

export type WorkspaceSettingsDto = {
  commitsTarget: WorkspaceCommitsTargetDto;
  agents: AgentModelSettingDto[];
  /** Each task gets one review before it publishes. */
  reviewer: boolean;
  /** The command a turn runs first when this repository's last sign-in is older than `hours`; null when there is none. */
  signIn: { command: string; hours: number; signedInAt: string | null } | null;
};

export type ModelOptionDto = {
  /** Stable value passed to the provider (CLI alias or model slug). */
  id: string;
  name: string;
  description: string;
  efforts: string[];
  defaultEffort?: string | null;
  /** What the model accepts as input; absent on catalogs recorded before this was carried. */
  inputModalities?: string[];
  serviceTiers?: Array<{ id: string; name: string; description: string }>;
};

export type ModelProviderDto = {
  id: string;
  workspaceId?: string | null;
  label: string;
  readiness: AgentProviderReadiness;
  version?: string | null;
  diagnostic: string;
  /** The exact command that signs this lane in, when a generic login would land elsewhere. */
  signInCommand?: string | null;
  capabilities: AgentCapabilitiesDto;
  models: ModelOptionDto[];
  selectedModel: string;
  selectedEffort: string;
};

export type ModelApiKeyDto = {
  id: string;
  alias: string;
  provider: string;
  maskedKey: string;
  createdAt: string;
  models: string[];
  selectedModel: string;
};

export type UsageAccountDto = { id: string; label: string };
export type ProviderUsageWindowDto = {
  id: string;
  label: string;
  usedPercent: number;
  startsAt: string | null;
  resetsAt: string | null;
  amount: { used: number; total: number; currency: string } | null;
  /** Past reads of this limit since its span began, oldest first. */
  readings: { at: string; usedPercent: number }[];
};

/** Tokens Shifting's own agent turns used, by the Mac's local days and hours. */
export type TokenUsageDto = {
  /** The three models that used the most, most first; every row's last number is all other models. */
  models: string[];
  /** 30 days, oldest first: tokens for each model, then the rest. */
  days: { date: string; tokens: number[] }[];
  /** The last 7 days, oldest first: tokens for each hour from midnight. */
  hours: { date: string; tokens: number[] }[];
};

export type ProviderUsageDto = ReturnType<typeof agentContracts.parseProviderUsage>;

export type ModelSettingsDto = {
  checkedAt?: string | null;
  agents: AgentModelSettingDto[];
  providers: ModelProviderDto[];
  apiKeys: ModelApiKeyDto[];
  keyProviders: Array<{ name: string; models: string[] }>;
};

export type AgentSkillScope = 'GLOBAL' | 'DEVELOPMENT' | 'REVIEW';

export type AgentSkillInput = {
  name: string;
  instructions: string;
  enabled: boolean;
  scope: AgentSkillScope;
};

export type AgentSkillDto = AgentSkillInput & {
  id: string;
  /** Shifting's own instruction: its words are fixed, and it can be switched off but not removed. */
  builtIn: boolean;
};

export type AgentRuleEvent = 'REVIEW_REQUESTED' | 'PULL_REQUEST_UPDATED' | 'ISSUE_ASSIGNED' | 'PULL_REQUEST_BEHIND' | 'PULL_REQUEST_MERGED' | 'PERMISSION_REQUESTED' | 'PULL_REQUEST_READY'
  | 'CHORE_WAITING' | 'CHECKS_FAILED' | 'TASK_READY' | 'REVIEWER_COMMENTED' | 'REVIEW_FIX_REQUESTED';
export type AgentRuleAction = 'REVIEW' | 'TASK' | 'REBASE' | 'BACKPORT' | 'ALLOW' | 'MERGE' | 'FIX' | 'CHECK' | 'RERUN' | 'ANSWER';
export type AgentRuleAgreement = 'REVIEWED' | 'STARTED_TASK' | 'UPDATED_BRANCH' | 'OPENED_BACKPORT' | 'ALLOWED' | 'MERGED' | 'ASKED_FOR_CHANGES'
  | 'RERAN_CHECKS' | 'SENT_ANSWERS';
export type AgentRuleMode = 'OBSERVE' | 'SUGGEST' | 'AUTO';

/** What a rule file says, as the backend reads it. */
export type AgentRuleDefinitionDto = {
  name: string;
  event: AgentRuleEvent;
  repositories: string[];
  paths: string[];
  labels: string[];
  authors: string[];
  hosts: string[];
  operations: string[];
  ownedLines: boolean;
  action: AgentRuleAction;
  agreement: AgentRuleAgreement;
  withinDays: number;
  body: string;
};

/** A saved rule and how it stands. It only watches (`OBSERVE`) until the user turns it on; then it prepares work (`SUGGEST`) or does all of it (`AUTO`). */
export type AgentRuleDto = {
  id: string;
  version: number;
  text: string;
  mode: AgentRuleMode;
  /** Off the list: neither counted nor asked about, until the user brings it back. */
  removed: boolean;
  /** It is off the list because the user said Not now twice. */
  saidNo: boolean;
  recordSince: string;
  /** When the user last decided about it, or else when it was first there; what they do by hand counts from there. */
  since: string;
  rule: AgentRuleDefinitionDto;
  /** Shifting ships it, so its text is fixed. */
  builtIn: boolean;
  /** One to be on from the first day, which the setup offers. */
  starter: boolean;
  /** Whether Shifting found it in what the user does: a rule it came with, kept to one place. */
  found: boolean;
  /** Shifting can do its job, so it can be turned on. */
  able: boolean;
  /** It is on but does nothing until the user says whether it goes on, since they did not use the last things it prepared. */
  stopped: boolean;
  /** How often in a row the user did its job by hand since. */
  inRow: number;
  /** How often in a row it takes before Shifting asks. */
  needed: number;
};

export type AgentRuleVerdict = 'PENDING' | 'AGREED' | 'EDITED' | 'DISAGREED';

/**
 * One time a rule's event happened, and whether the user then did what the rule would have done; for a suggestion, what they did with
 * the work the rule did.
 */
/** What allowed one request without the user's click; the Assistant's own decisions carry their reason. */
export type RuleAuthorization = { ruleId: string; ruleName: string; ruleVersion: number; reason?: string | null };

export type AgentRuleRunDto = {
  subject: string;
  title: string;
  occurredAt: string;
  verdict: AgentRuleVerdict;
  suggestion: boolean;
  /** Why a suggestion has no work to judge, such as the daily limit. */
  skipped: string | null;
  authorization: RuleAuthorization | null;
  outcome: string | null;
  /** What it was about, such as "3 comments by riley", or why a check failed. */
  because?: string | null;
};

/** The rule that sent a task a message: what it waits for, and the time it sent the message for. */
export type RuleSourceDto = { id: string; name: string; event: AgentRuleEvent; run: AgentRuleRunDto };

/** How often a rule did its job, on how many pull requests, issues or tasks, and when what it did last happened. */
export type RuleTallyDto = { ruleId: string; times: number; items: number; last: string };

/** What a yes to a question about a rule does: Shifting does its job from now on, or also pushes the fixes it prepares. */
export type AgentRuleStep = 'TURN_ON' | 'PUSH' | 'KEEP';
/** What Shifting asks about a rule, with the times it asks on, newest first. */
export type AgentRuleAskDto = { rule: AgentRuleDto; step: AgentRuleStep; cases: AgentRuleRunDto[] };


export type AppThemeDto = 'SYSTEM' | 'LIGHT' | 'DARK';

export type SetupStep = 'GITHUB' | 'REPOSITORIES' | 'AGENT' | 'AUTOMATION' | 'CONNECTIONS' | 'CHAT' | 'COMPLETE';

export type SetupPreferencesDto = {
  step: SetupStep;
  assistantEnabled: boolean;
};

export type AppPreferencesDto = {
  taskRetentionDays: number;
  recentRetentionDays: number;
  prWarmCount: 10 | 30;
  /** How long Auto-merge waits once a pull request can merge. */
  autoMergeDelayMinutes: number;
  theme: AppThemeDto;
  /** Days work stays in the work list's Focus without being opened or heard from, 1 to 7. */
  focusWindowDays: number;
};

/** A workspace folder no workspace in the current database owns. */
export type OldWorkspaceFolderDto = {
  id: string;
  path: string;
  repository: string | null;
  sizeBytes: number;
  modifiedAt: string;
  checkouts: number;
};

export type LidClosedMode = 'SLEEP' | 'FINISH_TASKS' | 'STAY_AWAKE';

export type LidClosedStatus = {
  mode: LidClosedMode;
  /** The rule that lets Shifting switch sleep off is installed. */
  permitted: boolean;
  /** Sleep is off right now. */
  holding: boolean;
  stoppedBy: 'NONE' | 'BATTERY' | 'HEAT';
  /** The reading that stopped the hold, while the battery stops it. */
  batteryPercent: number | null;
  runningTasks: number;
};

export type QuietHoursDto = {
  enabled: boolean;
  startMinute: number;
  endMinute: number;
};

export type GitHubTokenSource = 'PERSONAL_ACCESS_TOKEN' | 'GITHUB_CLI';

export type GitHubAccountDto = {
  configured: boolean;
  maskedToken?: string | null;
  source: GitHubTokenSource;
};

export type GitDiffFileDto = {
  path: string;
  /** M | A | D | R */
  status: string;
  additions: number;
  deletions: number;
  patch?: string | null;
};

export type GitWorktreeStatusDto = {
  branch: string;
  files: GitDiffFileDto[];
};

/* ── Recent ─────────────────────────────────────────────────────────────── */

export type RecentItemType = 'PULL_REQUEST' | 'ISSUE' | 'JIRA' | 'TASK' | 'COMMIT';

export type RecentReason =
  | 'READ'
  | 'EDITED'
  | 'PROMPTED'
  | 'PUSHED'
  | 'COMMENTED'
  | 'CHANGES_REQUESTED'
  | 'APPROVED'
  | 'MERGED';

type RecentTextKind = 'COMMENT' | 'REVIEW_BODY' | 'TASK_PROMPT' | 'DRAFT';

export type RecentRowDto = {
  id: string;
  type: RecentItemType;
  itemKey: string;
  number: number | null;
  title: string;
  repo: string | null;
  workspaceId: string | null;
  mine: boolean;
  touchedAt: string;
  /** The day's first touch, moved later only by an action, never by a read. A Cloud host on an older release leaves it out. */
  actedAt?: string;
  reason: RecentReason;
  /** Badge text, formatted by the backend so every surface says the same thing. */
  reasonLabel: string;
  htmlUrl: string | null;
  subtitle: string | null;
  /** What the user wrote on this item, when there is any. */
  snippet: string | null;
  textId: string | null;
  /** Current cached status, independent of who owns the PR or the recorded action. */
  pullRequest: Pick<PullRequestDto, 'state' | 'draft' | 'queued' | 'mergedAt'> | null;
};

type RecentDayPageDto = {
  /** ISO date, or null when the window holds nothing. */
  day: string | null;
  rows: RecentRowDto[];
  nextCursor: string | null;
  endOfWindow: boolean;
  activeDays: string[];
  retentionDays: number;
};

type RecentMatchRangeDto = { start: number; end: number };

export type RecentWordHitDto = {
  id: string;
  type: RecentItemType;
  itemKey: string;
  workspaceId: string | null;
  kind: RecentTextKind;
  kindLabel: string;
  neverPosted: boolean;
  sentence: string;
  highlights: RecentMatchRangeDto[];
  body: string;
  number: number | null;
  repo: string | null;
  title: string | null;
  htmlUrl: string | null;
  writtenAt: string;
};

export type RecentChangeDto = {
  itemKey: string;
  moved: boolean;
  wantsYou: boolean;
  summary: string | null;
  /** An unread human reply, even when the PR's last touch is outside Focus. */
  postMergeReply?: { at: string; row: RecentRowDto } | null;
};

/** Where an agenda item opens: the page that already shows its pull request, issue, ticket, task, review or work item. */
export type ItemStartOptions = {
  kind: 'JIRA' | 'ISSUE' | 'WORK';
  sourceId: string;
  label: string;
  workspaceId: string | null;
  revision: number | null;
  completionRule: CompletionRule;
  closeRule: CloseRule | null;
  /** The watched repositories that may not use the ticket's Jira site; an older Cloud host, which knows no limits, leaves it out. */
  closedWorkspaceIds?: string[];
};

export type ItemStartChoice = {
  browserNotes?: BrowserNotes;
  kind: ItemStartOptions['kind'];
  workspaceId: string;
  laneId: string;
  model: string;
  effort: string | null;
  automation: DevelopmentAutomationDto;
  itemSettings: Pick<ItemStartOptions, 'sourceId' | 'revision' | 'completionRule' | 'closeRule'> & {
    updates: { commentOnPublish: boolean; commentOnClose: boolean } | null;
  };
};

export type AgendaTargetDto = {
  kind: 'PULL' | 'ISSUE' | 'JIRA' | 'TASK' | 'REVIEW' | 'WORK';
  workspaceId: string | null;
  repo: string | null;
  number: number | null;
  /** The pull request row, task, review or work item id, or the Jira ticket's issue id. */
  id: string | null;
  connectionId: string | null;
  cloudId: string | null;
  /** A pull request outside any workspace: the connected account it opens through. */
  accountId?: number | null;
};

/** The step a pick's button names; Start starts work, the others open the item there. */
export type AgendaAction = 'start' | 'review' | 're_review' | 'reply' | 'merge' | 'rerun' | 'mark_ready' | 'open';

/** Why a pick is on Today: someone asked, the user's own work is close to done, their busiest area, or a small step next door. */
export type PickReason = 'asked' | 'unfinished' | 'focus' | 'explore';

/** A decision made on Home, or a card Shifting took back because it was no longer needed, kept a day; `detail` is what this Mac's own row wrote. */
export type HomeDecisionDto = {
  id: string;
  card: string;
  outcome: string;
  option: string | null;
  tone: 'success' | 'danger' | 'neutral' | 'info';
  verdict: string;
  key: string;
  options: string[];
  chosen: number | null;
  source: 'MAC' | 'PHONE' | 'APP';
  failed: string | null;
  detail: string | null;
  at: string;
};

export type HomeDecisionRecord = Pick<HomeDecisionDto, 'card' | 'outcome' | 'tone' | 'verdict' | 'key' | 'options' | 'chosen' | 'failed' | 'detail'>;

/** A fact in a work timeline. Only live notices and agenda items can offer actions. */
export type TimelineEntry = { id: string; at: string; label: string; text: string; taskId?: string | null;
  /** The private review it is the result of, or that asked. */
  reviewId?: string | null;
  /** What the row names and can open, in the order its text says them. */
  links?: WorkRefDto[];
  /** What a merged or closed pull request took; a count that is not known is null. */
  facts?: { turns: number | null; reviews: number | null; repairs: number | null } | null };
export type DecisionEventDto = TimelineEntry & {
  work: string;
  workspaceId: string | null;
  taskId: string | null;
  reviewId: string | null;
  title: string;
};

export type AgendaItemDto = {
  ref: string;
  reason: PickReason;
  action: AgendaAction;
  title: string;
  /** One short line from the fact that earned the pick most of its points. */
  why: string;
  /** Since when someone has waited on it; shown only on an ask. */
  at: string | null;
  workspaceId: string | null;
  target: AgendaTargetDto;
  /** What the pick names beside its reason when the target alone cannot: an Epic and its progress. */
  where: string | null;
  /** The area key, such as "owner/repo:plugin/storage". */
  area: string | null;
  size: 'S' | 'M' | 'L' | 'XL' | null;
  /** The finished pick this one was suggested under; it shows right below it. */
  upNextOf: string | null;
  /**
   * What links an explore pick to the user's work: an area the day's summary proposed, an area next to theirs, someone whose changes they
   * often review, or an area they left.
   */
  explore: 'proposed' | 'sibling' | 'author' | 'faded' | 'aim' | null;
  /** fyi: its newest activity asks nothing of the user; seen: the user's Got it, until something newer happens. */
  status: 'open' | 'done' | 'tomorrow' | 'less' | 'fyi' | 'seen';
  /** Whether the user marked it, rather than a stored fact closing it. */
  byYou: boolean;
  doneText: string | null;
  doneAt: string | null;
  /** What a merged change the user shipped or reviewed gave; null for anything else. */
  finish: FinishDto | null;
  /** What works on an open pick right now, such as its checks; read when Today is. */
  running?: string | null;
  /** What holds an open pick, such as a paused CI Autofix. */
  note?: string | null;
  /** Who opened the change the pick is about. */
  author?: string | null;
};

/** The finish of a merged change: its effort and what it gave. */
export type FinishDto = {
  kind: 'shipped' | 'review';
  /** 1 to 14, from size, review rounds, days open, failed checks fixed and a first merge in the area. */
  effort: number;
  lines: number;
  rounds: number;
  /** Failed checks fixed before the user's change merged; 0 for a review. */
  repairs: number;
  daysOpen: number;
  /** Whose change a review unblocked. */
  unblocked: string | null;
  area: { key: string; before: number; added: number; level: LatelyAreaDto['level']; levelChanged: boolean } | null;
  /** From effort 9: opened, each review round and failed check fixed, merged, in order. */
  story: { kind: 'opened' | 'round' | 'fixed' | 'merged'; at: string; round: number }[];
};

/** One longer piece of work beside today's picks: its parts, what was finished last, today's picks in it by ref, and what comes next. */
export type PlanGroupDto = {
  key: string;
  title: string;
  /** An aim, whose parts are things to know; an Epic's are pieces to finish. */
  aim: boolean;
  /**
   * `level` is 0 for what is ahead, 3 for a finished piece, and 1 to 3 for a part by how well the user knows it; `today` is one a pick
   * works on, `fresh` one today's picks finished or are all the user knows of.
   */
  parts: { name: string; level: number; done: string | null; merged: number; reviews: number; today: boolean; fresh: boolean }[];
  last: string | null;
  picks: string[];
  next: string | null;
};

/** An area the user works in that could be an aim, with what they did there in the last two weeks. */
export type AreaOfferDto = { area: string; name: string; merged: number; reviews: number };

/** One thing the user gets out of a pick, counted from what is stored. */
export type PickGainDto = { kind: 'PLAN' | 'UNBLOCKS' | 'FILES' | 'PERSON'; text: string };

/** What the model wrote about a pull request pick; `notes` say what some files' changes do, the one to read first at the top. */
export type PickReadDto = { why: string; what: string | null; notes: { path: string; text: string }[] };

/** `picks` holds what is known of each of today's picks beyond its place in a group, by ref. */
export type PlanDto = { groups: PlanGroupDto[]; offers: AreaOfferDto[]; picks: Record<string, { written: PickReadDto | null; gains: PickGainDto[] } | undefined> };

/** One thing to know in an aim's area, and what the paths of its files say; a part the user names goes by its name. */
export type AimPartDto = { name: string; paths: string[] };

/** What the user wants to get better at, in their words. */
export type AimDto = { area: string; sentence: string; parts: AimPartDto[] };

/** Today's picks in the order they were first shown, which never changes. */
export type AgendaDto = {
  day: string;
  generatedAt: string;
  items: AgendaItemDto[];
  /** How much of the day the user's calendar held when the list was made, as times only. */
  calendar: AgendaCalendarDto | null;
  /** One change a size above the user's usual in an area they are strong in; the week's look-back offers it. Not on the list. */
  stepUp: AgendaItemDto | null;
  /** The day's drafted lesson, until the user discards it. */
  lesson: LessonDraftDto | null;
  /** The newest lesson the user kept in each open pick's area, by area key. */
  lessons: Record<string, KeptLessonDto>;
  /** The story each finished pick is told in, by its subject in lower case. */
  stories: Record<string, StoryLinkDto>;
  /** What the newest activity on each open pick or queue item says, by its ref, once the app has read it. */
  reads: Record<string, EventReadDto>;
  /** What waits on the user besides the agents, outside the picks: people's asks, then the user's own pull requests; the global view's only. */
  waiting?: WaitingDto[];
  /** Agent notice IDs held out of Home's Decide queue. */
  heldNotices?: string[];
  nextHoldAt?: string | null;
  waitingOnHoldEvent?: boolean;
};

/** An item of the queue: a person's ask, or the user's own pull request whose next step is theirs. */
export type WaitingDto = {
  group: 'people' | 'work';
  item: AgendaItemDto;
  /** What the pull request's checks show, such as passing, failing or pending. */
  checks: string | null;
  /** The user's own pull request, in a watched repository, has a fix its task can make: the changes asked for, failing checks or a conflict. */
  fixable: boolean;
  /** The user's own pull request waits on a step that brings them no gain: failing checks, a conflict, marking a draft ready or merging. */
  chore: boolean;
  /** Its failing checks fail again with the same code, as their logs or a rerun showed, so only a change to the code helps. */
  failsAgain: boolean;
  /** How the user's reviewer left a pull request to review; null while it has not read the newest commits. */
  reviewer?: ReviewerStandDto | null;
};

/** The user's reviewer read all of it and left so many `comments` to check, ended without a whole read, or was stopped by the user. */
export type ReviewerStandDto = { state: 'READ' | 'FAILED' | 'STOPPED'; comments: number };

/**
 * Which request of one pull request reaches the user. A request is named as its Decide card is: `wait:` and its ref for an item of the
 * queue, else its notice's id.
 */
export type PullDecisionDto = {
  /** The pull request, as `owner/name#12` in lower case. */
  pull: string;
  /** Null while an agent works on it, or while the user set it aside. */
  lead: string | null;
  /** The older requests the lead's answer settles too. */
  covered: string[];
  /** The requests that wait their turn. */
  held: string[];
  /** What the lead settles besides itself, such as "failed checks". */
  covers: string[];
  /** What the stopped task was working on, such as "riley’s review". */
  fixing: string | null;
  /** Words for the task about what it was not asked yet. */
  also: string | null;
  /** The task's open question, which the lead's fix carries along. */
  question: { text: string; options: string[] } | null;
};

/** How long an item of the queue is held: until tomorrow, a time, the next push to its pull request, or its checks passing. */
export type HoldUntil = 'tomorrow' | 'time' | 'push' | 'checks';

/** What the newest activity on an item says, read once: what is happening, why it needs the user, and the actions most likely to finish it. */
export type EventReadDto = {
  subject: string;
  newest: string;
  at: string;
  needsYou: boolean;
  happening: string;
  why: string;
  /** On a pull request, what the change does and why, in at most two sentences; none on an issue or on a read made before intents. */
  intent?: string | null;
  /**
   * The recommended action first; only a reply carries its drafted text, and the first comment of the review thread it answers in when
   * the words it answers are in one.
   */
  actions: { kind: 'REPLY' | 'REVIEW' | 'START_TASK' | 'OPEN'; text: string | null; thread: number | null }[];
};

/** Where a finished item's story is kept: an Artifacts conversation of its repository's workspace. */
export type StoryLinkDto = { workspaceId: string; artifactId: string };

/** The day's one drafted lesson, for its hardest finished change; nothing is kept without the user. */
export type LessonDraftDto = {
  /** The finished change it is for, such as owner/repo#12. */
  subject: string;
  text: string;
  state: 'drafted' | 'kept' | 'discarded';
};

/** The newest lesson the user kept in an area. */
export type KeptLessonDto = {
  text: string;
  /** The change it was kept from, such as #12. */
  from: string | null;
  at: string;
};

/** What the user has been doing lately: the day's summary and each recent area. */
export type LatelyDto = {
  /** At most 20 words, written once a day; null before the day's naming ran. */
  summary: string | null;
  areas: LatelyAreaDto[];
  /** Too little known yet to explore from, under two areas or 20 actions: a cold start, shown with First steps. */
  cold: boolean;
  /** The user's first action in the window, for a cold start. */
  since: string | null;
};

export type LatelyAreaDto = {
  /** "owner/repo:plugin/storage", or the repository itself when the work could not be placed inside it. */
  key: string;
  folder: string;
  name: string | null;
  /** Share of recent work, in percent; shown on hover. */
  share: number;
  trend: 'new' | 'rising' | 'steady' | 'fading';
  opened: number;
  reviewed: number;
  merged: number;
  level: 'new' | 'contributor' | 'regular' | 'go_to';
  /** The area's effort 14 days ago. */
  before: number;
  /** The effort the last 14 days added. */
  added: number;
  /** The effort its next level needs, or its own effort once no level is left to reach by effort. */
  next: number;
};

/** The day's recap, once it is due, and the week Home's Week tab shows. */
export type RecapDto = {
  day: RecapDayDto | null;
  /** The first and last working days, as ISO dates, of the week Home's Week tab shows: last week on a week's first look. */
  week: { from: string; to: string };
  /** The story each item of the day is told in, by its subject in lower case. */
  stories: Record<string, StoryLinkDto>;
};

export type RecapDayDto = {
  /** The ISO date. */
  day: string;
  /** The user's answer to "Worth it?". */
  worth: boolean | null;
  /** Every gain of the day, the hardest first. */
  finished: RecapLineDto[];
  /** Each area the day strengthened, the most first. */
  grew: { area: string; before: number; after: number; level: LatelyAreaDto['level']; levelChanged: boolean }[];
  /** The day's drafted lesson, for one of the finished changes. */
  lesson: LessonDraftDto | null;
};

export type RecapLineDto = {
  kind: 'shipped' | 'unblocked' | 'learned' | 'closed';
  title: string;
  /** "owner/repo#12" for a pull request. */
  subject: string;
  effort: number;
  facts: { changedLines: number; daysOpen: number; rounds: number; repairs: number } | null;
};

/** What the user merged and reviewed over up to half a year, for Growth's grid: a row per repository, a column per week. */
export type GrowthDto = {
  /** The Monday of each week shown, oldest first. */
  weeks: string[];
  /** Every area with finished work over all time, the most first: "owner/repo:plugin/storage", or the repository itself. */
  areas: { key: string; level: LatelyAreaDto['level'] }[];
  items: GrowthItemDto[];
};

/** One change that merged: the user's own, or one their review or merge let in. */
export type GrowthItemDto = {
  own: boolean;
  at: string;
  /** "owner/repo#12". */
  subject: string;
  repository: string;
  title: string;
  /** Whose change it was, when it was not the user's and is known. */
  author: string | null;
  comments: number;
  additions: number;
  deletions: number;
};

/** The medals earned, each kind by the most recently earned first; those after `seen` are new. */
export type MedalsDto = {
  medals: { kind: MedalKind; earned: MedalEarnedDto[] }[];
  seen: string;
  /** The story each item that earned a medal is told in, by its subject in lower case. */
  stories: Record<string, StoryLinkDto>;
};

export type MedalKind = 'first' | 'merge' | 'asked' | 'r10' | 'r50' | 'contrib' | 'regular' | 'goto' | 'story';

/** One medal earned: where and when, the item that earned it, its title when still known, and where it opens. */
export type MedalEarnedDto = { area: string; at: string; subject: string; title: string | null; target: AgendaTargetDto | null };

/** What "Aims and picks" shows: the aims, the areas to aim at or mute, the "less like this" marks to undo, and the switch. */
export type PicksDto = {
  aims: AimDto[];
  areas: { key: string; folder: string; name: string | null; muted: boolean }[];
  personalized: boolean;
  less: { ref: string; title: string; area: string | null; at: string }[];
  /** Areas with no explore picks for now, after two explore picks there were left unfinished in the last 14 days. */
  resting: string[];
};

export type AgendaCalendarDto = {
  state: 'used' | 'off' | 'not_connected' | 'unavailable';
  busyHours: number;
  allDay: boolean;
  busy: { from: string; to: string }[];
  free: { from: string; to: string }[];
};

/** One entry in an Assistant conversation. */
export type AssistantItemDto = {
  id: string;
  conversationId: string;
  at: string;
  kind: 'USER' | 'REPLY' | 'RECEIPT' | 'FAILURE' | 'LIST' | 'DRAFT' | 'REPORT' | 'RULE' | 'PREFERENCE' | 'STANDARDS' | 'SLACK' | 'CALENDAR' | 'TASK_DRAFT' | 'COMMENT';
  /**
   * The user's words, the reply's Markdown, a receipt's or a report's line, a list's or a draft's title, the data behind an offered rule, an
   * offered preference's sentence, offered pull request rules one a line, an offered Slack message's words, a task draft's request in the
   * user's words, or why the reply failed.
   */
  text: string;
  /** Where the user's own words are in a message that also holds a chip's line or a quoted comment; null when it is all theirs. */
  typed?: { from: number; to: number } | null;
  /** Where each ref a reply names opens; only refs the conversation served. */
  targets: Record<string, AgendaTargetDto>;
  /** Whether a failure is the model not being ready, which Settings fixes. */
  notReady: boolean;
  receipt: AssistantReceiptDto | null;
  /** The style a list shows first and its refs in order; their rows come with the conversation. */
  list: AssistantListDto | null;
  /** A new issue the assistant drafted, which the user edits and creates as an Epic with a click. */
  draft: AssistantDraftDto | null;
  /** What a task the conversation started or sent words to raised: a decision, a result, or why it failed. */
  report: AssistantReportDto | null;
  /** The sender's key, retained by OPEN receipts for device ownership; rule receipts use `rule-offer:` and the offer's id. */
  key?: string | null;
  /** An offered rule's file, which only the user's Save stores. */
  rule?: string | null;
  /** Where offered pull request rules apply: one watched repository, or every repository when it names none. */
  standards?: { workspaceId?: string | null; repository?: string | null } | null;
  /** Where an offered Slack message goes, which only the user's Send posts: `to` names it as the user would. */
  slack?: { serverId: string; channelId: string; threadTs: string | null; to: string } | null;
  /** An event, a move or an email offered from the Calendar, which only the user's click sends. */
  calendar?: AssistantCalendarOfferDto | null;
  /** A task the Assistant drafted, which only the user's Start button starts. */
  taskDraft?: AssistantTaskDraftDto | null;
  /** What the user added to a message, or what a drafted task starts with. */
  files?: AssistantFileDto[];
  /** What the user pointed at from the bar; a view leaves its code out. */
  target?: AssistantTargetDto | null;
  /** A message asked in the browser: the pages it was about. */
  ask?: AssistantAskDto | null;
  /** The exact question answered, even if another question was queued in between. */
  questionId?: string | null;
  /** What a reply read to answer, such as "Read this page · Checked owner/repo#12". */
  read?: string | null;
};

/** An event, a move or an email the Assistant offers from the Calendar, in its exact values. */
export type AssistantCalendarOfferDto = {
  kind: 'EVENT' | 'MOVE' | 'MAIL';
  /** The Google sign-in it goes out from, and that sign-in's address. */
  profile: string;
  account: string;
  calendarId: string | null;
  /** The calendar's name, as the card names it. */
  calendar: string | null;
  /** The event a move changes. */
  eventId: string | null;
  /** The event's title, or an email's subject when the email goes alone. */
  title: string;
  /** A new event's times to choose from, soonest first, or a move's one new time. */
  times: { start: string; end: string }[];
  /** The time a moved event had. */
  was: { start: string; end: string } | null;
  /** At each of the times, whether each guest is free; null when their calendar can't be read. */
  guests: { name: string; email: string; free: boolean[] | null }[];
  description: string;
  meet: boolean;
  /** A reminder this long before a new event, while the user leaves it switched on. */
  remindMinutes: number | null;
  /** What a new event is about, such as owner/repo#12. */
  about: string | null;
  /** An email: to a moved event's guests, or alone. */
  mail: { to: string[]; subject: string; body: string } | null;
};

/** What the user chose on a Calendar offer: Send (or Cancel), which time, whether its reminder stays on, and the email's words. */
export type AssistantCalendarAnswer = { send: boolean; time?: number; remind?: boolean; subject?: string; body?: string; edited?: boolean };

/** The task notice a report tells, drawn as that notice's own card while it lasts; then the line opens the task. */
export type AssistantReportState = 'APPROVAL_REQUIRED' | 'ANSWER_REQUIRED' | 'PROPOSAL' | 'RESULT_READY' | 'COMPLETED' | 'ATTENTION' | 'PROGRESS';
export type AssistantRuleActionDto = { ruleId: string; ruleName: string; ruleVersion: number; outcome: string; detail: string };
export type AssistantReportDto = {
  delivery: 'PASSIVE' | 'ANNOUNCE' | 'INTERRUPT';
  deliveryReason: string;
  state: AssistantReportState;
  noticeId: string;
  target: AgendaTargetDto;
  sourceTurnId: string | null;
  assessment: string | null;
  outcome: string | null;
  evidence: string[];
  ruleActions: AssistantRuleActionDto[];
  /** A step the result left to the user by hand that Shifting can do: one click sends the task fixed words for it. */
  offer?: 'PUSH' | 'CLOSE' | null;
  /** The Assistant's suggested next messages to the task, its recommendation first. */
  options?: string[];
  /** What the result's evidence shows was checked, and what it leaves unchecked, as the Assistant read them. */
  checked?: string[];
  notChecked?: string[];
};

/** A Needs attention mark as the backend keeps it; home/attention.ts turns it into the list's own entry. */
export type AttentionMarkDto = {
  key: string;
  kind: 'ACK' | 'SNOOZE';
  until: string | null;
  seenUpdatedAt: string;
  seenActivityVersion: string | null;
  label: string;
  /** The list's own JSON of the item, kept for a timed snooze. */
  snoozedItem: string | null;
};

/** The repository a drafted issue goes to, its description as drafted, and the local work item the click creates. */
export type AssistantDraftDto = { workspaceId: string; repository: string; body: string; workItemId: string };

/**
 * What the user points at from the bar: the item it belongs to, which the message may act on, the bar's name for it, and what the page shows
 * of it that Shifting does not store, such as a pull request's code or a failing check's log, which the Assistant reads as data.
 */
export type AssistantTargetDto = { ref: string; label: string; excerpt?: string | null };

/** A file added to a message, kept with its conversation: `title` is its own name, and `picture` a picture's media type. */
export type AssistantFileDto = { path: string; title: string; picture?: string | null; bytes: number };

/** Where a drafted task runs, the notes it reads before the user's words, and the id its Start button starts it under. */
export type AssistantTaskDraftDto = { workspaceId: string; repository: string; notes: string; taskId: string };

export type AssistantListStyle = 'ROWS' | 'CARDS' | 'TIMELINE';

export type AssistantListDto = { style: AssistantListStyle; refs: string[] };

/** One ref of a list, read from what Shifting stores whenever the day is read. Its facts are icons and counts by kind. */
export type AssistantRowDto = {
  ref: string;
  kind: 'PULL' | 'ISSUE' | 'JIRA' | 'TASK' | 'REVIEW' | 'WORK' | 'EPIC';
  title: string;
  /** A pull request's or issue's number, or a ticket's key. */
  key: string | null;
  /** A pull request's open, draft, merged or closed; a task's phase; an issue's or ticket's status; a work item's state. */
  state: string | null;
  /** A pull request's checks: passing, failing or pending. */
  ci: string | null;
  /** A pull request's review decision. */
  review: string | null;
  /** How many reviewers approve a pull request, from its cached reviews. */
  approvals: number | null;
  /** Whether a pull request is the user's own. */
  mine: boolean;
  /** Whether the provider blocks merging a pull request, as its cached detail says. */
  mergeBlocked: boolean;
  /** Whether the user's own latest review approves a pull request. */
  youApproved: boolean;
  /** The head commit of a pull request's cached detail, which its card's Approve and Merge act on. */
  head: string | null;
  /** The agent a task runs with. */
  agent: string | null;
  /** The Epic a work item belongs to. */
  epic: string | null;
  /** An Epic's finished work items, and those not dropped. */
  done: number | null;
  total: number | null;
  /** When it last moved; for a task, since when it has been in its phase. */
  at: string | null;
  /** What happened last, for a card's body; its text is the source's own, Markdown and lines kept, for the card to fold into one line. */
  latest: { by: string | null; text: string; at: string } | null;
  target: AgendaTargetDto;
};

/** What one action left, done or refused: by the assistant from the user's words, or by a card's own button. */
export type AssistantReceiptDto = {
  operation: 'START_TASK' | 'ANSWER_APPROVAL' | 'ANSWER_QUESTION' | 'REPLY_TO_TASK' | 'OPEN' | 'MARK_EPIC' | 'ADD_TO_EPIC' | 'CREATE_WORK_ITEM' | 'CREATE_EPIC' | 'ACKNOWLEDGE'
    | 'SNOOZE' | 'MAKE_AGENDA' | 'SAVE_RULE' | 'SAVE_PREFERENCE' | 'CLOSE_PULL_REQUEST' | 'MARK_READY' | 'RERUN_CHECKS' | 'REQUEST_REVIEW' | 'SET_LABELS' | 'COMMENT' | 'APPROVE'
    | 'EDIT_PULL_REQUEST' | 'MERGE' | 'REOPEN_PULL_REQUEST' | 'MARK_DRAFT' | 'UPDATE_BRANCH'
    | 'RENAME_BRANCH' | 'POST_FINDINGS' | 'FIX_FINDINGS' | 'DISMISS_FINDINGS' | 'SEND_INVITE' | 'MOVE_EVENT' | 'SEND_MAIL' | 'REMIND' | 'SEND_ANSWERS';
  outcome: 'DONE' | 'REFUSED' | 'FAILED';
  /** A second line, such as where a started task runs. */
  detail: string | null;
  target: AgendaTargetDto | null;
  /** The app page or Settings section the receipt opens instead, such as `settings/models`. */
  page: string | null;
  /** A started task's first turn, which Stop cancels. */
  turnId: string | null;
  /** Settings holds the switch that is off; the card's buttons answer what words may not; Open goes where to settle what stood in the way. */
  fix: 'SETTINGS' | 'BUTTONS' | 'OPEN' | null;
  /** The user's words the assistant acted on, exactly as it passed them; none for a card's own button. */
  words: string | null;
};

/** What the Assistant may do from the user's words; each starts off. Changing Epics and work items, and marking Needs attention, stay local. */
export type AssistantPermissionsDto = {
  startTasks: boolean; answerTasks: boolean; changeWork: boolean; changePullRequests: boolean; decideForMe: boolean;
  /** The built-in rules that are the Assistant's own behavior, each on until the user turns it off. */
  todayPicks: boolean; readAsks: boolean; quietFinishes: boolean;
};
/** How often the Assistant's pick for one kind of task card matched the user's own answer, and how often it answered the card itself. */
/** How far the Assistant goes with one kind of decision: keep its pick, show it on the card, or carry it out. */
export type AssistantDecisionLevel = 'WATCH' | 'SUGGEST' | 'ACT';
/** One kind of decision: its level, the furthest it can go, and how often the Assistant's pick matched the user's own answer. */
export type AssistantDecisionRecordDto = {
  kind: string; level: AssistantDecisionLevel; cap: AssistantDecisionLevel; compared: number; agreed: number; acted: number; wrong: number;
  /** The user's last five answers since they last moved this kind agreed, and it can move up. */
  ready: boolean;
};
/** What the Assistant handled in the last week, each list newest first, and what it is still at. */
export type AssistantWeekDto = { did: AssistantDidDto[]; quiet: AssistantQuietDto[]; answering: AssistantAnsweringDto[] };
/** What an agent is still preparing for a pull request, or the user stopped: answers to its reviewers, a fix, or both. */
export type AssistantAnsweringDto = {
  taskId: string; workspaceId: string; title: string;
  /** The pull request, as "owner/repo#number". */
  key: string;
  /** What it answers, such as "3 comments by kenji-mori". */
  comments: string | null;
  /** What it mends. */
  chore: PullChore | null;
  stopped: boolean;
  /** The user approved it already, by the change they picked or a rule that pushes: it goes out once its tests pass. */
  sending: boolean;
  at: string; target: AgendaTargetDto;
};
/** One thing the Assistant did without being asked, under Decide for me or a rule. A card Decide for me answered can be marked wrong by its id. */
export type AssistantDidDto = {
  id: string; title: string;
  /** The pull request or issue as owner/repo#number, a ticket's key, or a task's repository. */
  key: string;
  /** What it did and, once known, what came of it. */
  why: string; steps: { at: string; text: string }[]; at: string; target: AgendaTargetDto | null; rule: string;
  /** The rule's id while it is still on, which the user can turn off. */
  acts: string | null;
  decided: boolean; wrong: boolean;
  /** For a card Decide for me answered, how long the user takes to answer that kind themselves: the wait it removed. */
  waitRemovedSeconds: number | null;
};
/** One thing the Assistant read that needed nothing from the user: a task's newest finish, or a pull request's or issue's newest activity. */
export type AssistantQuietDto = {
  /** The ref of the task, pull request or issue. */
  id: string; title: string;
  /** The pull request or issue as owner/repo#number, or the task's repository. */
  key: string;
  /** A pull request's open, draft, merged or closed, the task's own included; an issue's status; null for a task without a pull request. */
  state: string | null;
  /** Why it needed nothing, and what it came to. */
  why: string; what: string;
  checked: string[]; notChecked: string[]; at: string; target: AgendaTargetDto;
  /** Only bots wrote it. */
  bots: boolean;
  /** The user is told the next time this task finishes. A pull request's own bell says that of its updates. */
  told: boolean;
};
/** What the Assistant would pick for a card or question that waits on the user. */
export type AssistantSuggestionDto = { pick: 'ALLOW' | 'ANSWER'; answers: Record<string, string>; because: string };

export type AssistantLogLineDto = { kind: 'CALLING' | 'CALLED' | 'FAILED' | 'THINKING' | 'WRITING' | 'NOTICE'; text: string };

export type AssistantViewDto = {
  assessing: number;
  id: string;
  model: string | null;
  /** Whether a reply in this conversation is being written. */
  running: boolean;
  /** This conversation's messages still waiting in line for a reply, in the order they will be answered. */
  waiting: string[];
  items: AssistantItemDto[];
  /** Each ref the conversation's lists name that still resolves; a ref missing here is gone. */
  rows: Record<string, AssistantRowDto>;
  /** What the reply being written read so far, such as "Read this page". */
  steps?: string[];
  /** What the reply being written does as it happens, oldest first: its tool calls with their arguments, and the end of what it wrote. */
  log?: AssistantLogLineDto[];
  /** A web page's own words are in it, so the Assistant can't act here. */
  readsPages?: boolean;
};

/**
 * What a card's conversation shows of the words sent straight to its agents: their answers by receipt, what each message shared of the
 * talk with the other agent, and what the next one to each would share, where the card has both.
 */
export type CardTalkDto = {
  answers: { receiptId: string; agent: TalkAgent; ended: boolean; text: string | null; at: string | null }[];
  shares: { itemId: string; from: TalkAgent; messages: SharedMessageDto[] }[];
  offers: TalkOfferDto[];
  /** The next words to the reviewer would start a new review, which is given none of the talk. */
  startsReview: boolean;
};

/** One conversation in the Assistant's history, titled by its first message. */
export type AssistantSummaryDto = { id: string; title: string; updatedAt: string; running: boolean; /** The first web page it asked about. */ page?: AssistantPageDto | null };

/** A web page a question in the browser was about, as the backend keeps it: its text only with the message itself. */
export type AssistantPageDto = { url: string; title: string; read: WebPageRead['read']; text?: string | null; stopsAt?: string | null };

/** A ticket's connected site on Send. Only the backend resolves the ticket id and key. */
export type AssistantJiraDto = { connectionId: string; cloudId: string; issueId?: string | null; key?: string | null };
export type AssistantAskDto = { pages: AssistantPageDto[]; quote?: string | null; jira?: AssistantJiraDto | null };
/** The saved exchange to include as reference material when starting from a ticket in Ask. */
export type BrowserNotes = { conversationId: string; questionId: string; replyId: string };
/**
 * What the user picks a message in the bar to do: only an answer, a new task, the next turn of the task on screen, or (Tab) a task drafted
 * with the Assistant's notes for them to look over and start.
 */
export type AssistantIntent = 'ANSWER' | 'TASK' | 'THIS_TASK' | 'BRIEF';

export type AgendaDay = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

export type AgendaScheduleDto = {
  /** Working days; on any other day Today keeps only asks. */
  days: AgendaDay[];
  /** The Google account whose busy times size the day's list; null keeps the calendar out. */
  calendarAccountId: string | null;
};

export type RecentFilterQuery = {
  from?: string;
  to?: string;
  types?: RecentItemType[];
  action?: RecentReason;
  workspace?: string;
  changedSinceRead?: boolean;
  text?: string;
  cursor?: string;
};

export type RecentTouchRequest = {
  type: RecentItemType;
  repo: string;
  number: number;
  workspaceId?: string | null;
  signal: 'DWELL' | 'DIFF_OPENED';
  dwellSeconds: number;
};

export type RecentDraftRequest = {
  type: RecentItemType;
  repo: string;
  number: number;
  workspaceId?: string | null;
  body: string;
};

/** New words for a comment, by how they say it. `LIKE_YOU` is as the user writes on that repository. */
export type CommentWordChoice = { style: 'LIKE_YOU' | 'SHORTER' | 'CLEARER'; text: string };

export type WindowState = { fullScreen: boolean; focused: boolean };

/** Where a start is: the work can show, or why it can't yet once a start failed. `busy` is this Mac having more to do than it has processors. */
export type OpeningState = { ready: boolean; failure: string | null; busy: boolean };

/** What work on this Mac needs beyond the app: Java and the backend, the editor, and Codex. */
export type PartName = 'engine' | 'editor' | 'codex';
/** A part's download: its bytes so far, the check that follows, and how it ended. */
export type PartProgress = { name: PartName; state: 'downloading' | 'checking' | 'ready' | 'failed'; received: number; total: number; error?: string };
/** A part for Settings: whether it's here at this version, the space it takes, and a download in progress. */
export type PartInfo = { name: PartName; ready: boolean; installed: number | null; progress: PartProgress | null };
export type Bridge = WorkItemBridge & StepBridge & MessageBridge & JiraBridge & GoogleBridge & RemoteBridge & SharedWorkBridge & ArtifactBridge & TaskBrowserBridge & GuideBridge & VoiceBridge & CompanionBridge & {
  /** A window onto a Cloud host: it has no backend, editor, terminal or iPhone access of its own. */
  client: boolean;
  /** The host whose window this is: its name and the server it's on. */
  clientHost: { name: string; server: string } | null;
  /** A client of your account, which joins your server itself and opens onto its Cloud host once it's in. */
  clientLink: boolean;
  /** This computer's name, which a client asks to join with. */
  computerName: () => Promise<string>;
  /** Shifting's first start: nothing runs until its person chooses where work runs. */
  firstStart: boolean;
  /** Where this computer's work runs; none before a first start's choice, or in the Mac's window onto its host. */
  workRuns: 'mac' | 'host' | null;
  /** Keeps where work runs, and starts Shifting again that way. */
  chooseWork: (where: 'mac' | 'host') => Promise<void>;
  /** Work can run on this computer itself, as on a Mac; Linux's app works with your Cloud host only. */
  canWorkHere: boolean;
  /** The desktop draws the window's title bar and its buttons, as on Linux; a Mac's window hides its title bar, and the page draws its buttons. */
  titleBar: boolean;
  /** Work on this Mac is waiting for its engine, which downloads before Shifting starts again with it. */
  gettingReady: boolean;
  /** The Mac's own clock: 1:00 PM or 13:00. */
  clock: 12 | 24;
  /** The opening screen, which the window shows until the work can. */
  opening: {
    /** This version, on its first start after an update. */
    updatedTo: string | null;
    state: () => Promise<OpeningState>;
    onChanged: (callback: () => void) => () => void;
    tryAgain: () => Promise<void>;
    showLog: () => Promise<void>;
  };
  /** What work on this Mac needs beyond the app, each downloaded the first time it's needed. */
  parts: {
    list: () => Promise<PartInfo[]>;
    fetch: (name: PartName) => Promise<void>;
    remove: (name: PartName) => Promise<void>;
    onChanged: (callback: (progress: PartProgress) => void) => () => void;
  };
  readAppUpdate: () => Promise<import('./updates/contracts').AppUpdateState>;
  installAppUpdate: () => Promise<void>;
  onAppUpdate: (callback: (state: import('./updates/contracts').AppUpdateState) => void) => () => void;
  onAppNavigation: (callback: (target: import('./appNavigation').AppNavigationTarget) => void) => () => void;
  /** `workItemId` names the Epic work a notice suggests next; it opens instead of the task. With `artifact`, `taskId` is an Artifacts conversation. */
  onAppNoticeOpen: (callback: (target: { taskId: string; workspaceId: string; turnId: string | null; reviewId: string | null; workItemId: string | null;
    artifact: boolean }) => void) => () => void;
  setNoticeSource: (key: string, taskId: string | null) => Promise<void>;
  /** The notices Decide lists and the count of waiting tasks reads; each new one also shows once as the bottom-right alert. */
  readAppNotices: () => Promise<NoticeSnapshot>;
  onAppNotices: (callback: (state: NoticeSnapshot) => void) => () => void;
  openAppNotice: (id: string) => Promise<void>;
  /** Clears a notice for good. */
  /** `whole` when the user dismissed the card, which clears what it stood for on its pull request too. */
  removeAppNotice: (id: string, whole?: boolean) => Promise<void>;
  /** ⌘J from any page, browser tab or editor; `open` when ⌥Space brought Shifting forward from another app, which only opens it. */
  onAssistantToggle: (callback: (open?: boolean) => void) => () => void;
  /** Answer on an approval or question alert: the notice whose card Decide opens at. */
  onAssistantOpenCard: (callback: (id: string) => void) => () => void;
  savePat: (pat: string) => Promise<boolean>;
  hasPat: () => Promise<boolean>;
  fetchPrs: (workspaceId: string | undefined, page: number, pageSize: number) => Promise<PullRequestPageDto>;
  fetchAttentionPrs: (etag?: string | null) => Promise<PrAttentionRead>;
  findStoredPullRequest: (repo: string, number: number, route?: PullRequestRoute) => Promise<PullRequestDto | null>;
  /** Open issues the viewer opened anywhere on GitHub and that changed in the last thirty days. */
  fetchAuthoredIssues: () => Promise<AuthoredIssueDto[]>;
  /** What the viewer finished between two local days, inclusive, as yyyy-MM-dd. */
  fetchDone: (from: string, to: string) => Promise<DoneActivityDto>;
  /** The Calendar's days between two local days, inclusive, as yyyy-MM-dd; at most six weeks. */
  getCalendarDays: (from: string, to: string) => Promise<CalendarRangeDto>;
  /** Every Google account's calendars, and which of them and of Shifting's own sources the Calendar shows. */
  getCalendarSources: () => Promise<CalendarSourcesDto>;
  /** Shows or hides one source: work, reminders, or a calendar by its key. */
  showCalendarSource: (key: string, shown: boolean) => Promise<CalendarSourcesDto>;
  /** The shown calendars' meetings between two local days, inclusive; {@code fresh} reads Google again rather than reuse the last two minutes. */
  getCalendarMeetings: (from: string, to: string, fresh: boolean) => Promise<CalendarMeetingsDto>;
  /** The reminders between two local days, inclusive; a repeating one at each time it comes. */
  getReminders: (from: string, to: string) => Promise<ReminderDto[]>;
  /** Saves a new reminder, or the one with this id. */
  saveReminder: (draft: ReminderDraft, id?: string) => Promise<ReminderDto>;
  deleteReminder: (id: string) => Promise<void>;
  /** Done: a repeating reminder moves to its next time. */
  reminderDone: (id: string) => Promise<ReminderDto>;
  /** Rings again in ten minutes. */
  snoozeReminder: (id: string) => Promise<ReminderDto>;
  /** A reminder's alert asks the Calendar to open on its day, as yyyy-MM-dd. */
  onCalendarOpenDay?: (callback: (day: string) => void) => () => void;
  /** Drafts one story page in Artifacts from finished items, such as "owner/repo#12", and says where it is kept. */
  makeStory: (subjects: string[]) => Promise<{ workspaceId: string; artifactId: string }>;
  /** The weeks starting between two local days, as yyyy-MM-dd, that have a report. */
  getWeeklyReportMarks: (from: string, to: string) => Promise<WeeklyReportMarkDto[]>;
  /** The report on the day, week or month starting that day, or null when it has none. */
  getReport: (span: ReportSpan, start: string) => Promise<WeeklyReportDto | null>;
  /** Drafts the span's report afresh, replacing the one saved before; the summary keeps being written after the page closes. */
  writeReport: (span: ReportSpan, start: string) => Promise<WeeklyReportDto>;
  /** Keeps the user's own text for the span's report. */
  saveReport: (span: ReportSpan, start: string, text: string) => Promise<WeeklyReportDto>;
  lookupPullRequest: (repo: string, number: number, route?: PullRequestRoute) => Promise<PullRequestDto>;
  /** The description a detail read cached, without reaching the provider or marking the PR viewed; null until one did. */
  /** A stored pull request's description and how many files and commits it has, without reaching the host; null until a detail read stored it. */
  findStoredPullRequestDescription: (repo: string, number: number, route?: PullRequestRoute)
    => Promise<{ body: string | null; changedFiles?: number | null; commits?: number | null }>;
  /** What the change does and why, as Home's read of the pull request stored it, with when it was read; null until a read has an intent. */
  findStoredPullRequestIntent: (repo: string, number: number) => Promise<{ intent: string; at: string } | null>;
  /** The pull request's activity, as on its page, that a detail read stored, without reaching the host or marking the PR viewed; empty until one did. */
  findStoredActivity: (repo: string, number: number, route?: PullRequestRoute) => Promise<PullRequestDetailDto['recentActivity']>;
  setPrMonitored: (prId: number, monitored: boolean, route?: PullRequestRoute) => Promise<PullRequestDto>;
  setPrAttentionHandled: (handled: import('./home/attention').Handled) => Promise<void>;
  /** The Needs attention marks every build and the assistant share. */
  getAttentionMarks: () => Promise<AttentionMarkDto[]>;
  /** Saves marks, replacing any under the same keys, and clears the marks under `removed`, together. */
  changeAttentionMarks: (changes: { saved: AttentionMarkDto[]; removed: string[] }) => Promise<void>;
  setPrAttentionPinned: (keys: string[]) => Promise<void>;
  onPrAttentionUpdated: (callback: (update: PrAttentionUpdate) => void) => () => void;
  onPrNotificationOpen: (callback: (reference: { repo: string; number: number; workspaceId?: string; accountId?: number }) => void) => () => void;
  /** The task an iPhone's Open on Mac asked for, once the Mac accepted it. */
  onCompanionOpenTask: (callback: (task: { workspaceId: string; taskId: string }) => void) => () => void;
  syncPrs: (workspaceId?: string) => Promise<void>;
  onPullRequestsSynced: (callback: () => void) => () => void;
  /** `preview` reads for a link's card, leaving the pull request unviewed. */
  fetchPullRequestDetailByRef: (repo: string, number: number, route?: PullRequestRoute, preview?: boolean) => Promise<PullRequestDetailDto>;
  fetchRepoUsers: (repo: string, route?: PullRequestRoute) => Promise<RepoUserDto[]>;
  /** The owner's teams as owner/slug; empty for a personal account. */
  fetchRepoTeams: (repo: string, route?: PullRequestRoute) => Promise<string[]>;
  fetchRepoLabels: (repo: string, route?: PullRequestRoute) => Promise<RepoLabelDto[]>;
  updatePrMetadata: (repo: string, number: number, metadata: { assignees?: string[]; labels?: string[] }, route?: PullRequestRoute) => Promise<void>;
  updatePrReviewer: (repo: string, number: number, login: string, requested: boolean, route?: PullRequestRoute) => Promise<void>;
  fetchMergeMode: (repo: string, branch: string, route?: PullRequestRoute) => Promise<MergeModeDto>;
  fetchPrConflicts: (repo: string, number: number, route?: PullRequestRoute) => Promise<PullRequestConflictsDto>;
  /** `preview` refreshes a link's card, which shows no diff, so none is read. */
  refreshPullRequestDetailByRef: (repo: string, number: number, checksOnly?: boolean, opened?: boolean, route?: PullRequestRoute, preview?: boolean) => Promise<PullRequestDetailRefreshDto>;
  refreshAllPullRequestDetailByRef: (repo: string, number: number, route?: PullRequestRoute) => Promise<PullRequestDetailDto>;
  fetchPrDiffFiles: (
    repo: string,
    number: number,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => Promise<DiffFileDto[]>;
  refreshPrDiffFiles: (
    repo: string,
    number: number,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => Promise<DiffFileDto[]>;
  fetchPrDiffCommits: (repo: string, number: number, route?: PullRequestRoute) => Promise<DiffCommitDto[]>;
  refreshPrDiffFileContent: (
    repo: string,
    number: number,
    path: string,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => Promise<DiffFileContentDto>;
  /** `key` stays the same for every try from one comment box, so a retry after an unknown outcome cannot post twice. */
  postPrReviewComment: (
    repo: string,
    number: number,
    comment: InlineReviewCommentDto,
    key: string,
    route?: PullRequestRoute,
  ) => Promise<PullRequestDetailDto>;
  updatePrDescription: (repo: string, number: number, body: string, route?: PullRequestRoute) => Promise<void>;
  updatePrTitle: (repo: string, number: number, title: string, route?: PullRequestRoute) => Promise<void>;
  commentPr: (repo: string, number: number, body: string, route?: PullRequestRoute) => Promise<PullRequestDetailDto>;
  /** Keeps a picture with the repository of a request or an issue, and answers its address there for the words that will show it. */
  addPicture: (repo: string, number: number, picture: PastedPicture, route?: PullRequestRoute) => Promise<string>;
  setPrReaction: (
    repo: string,
    number: number,
    target: PullReactionTarget,
    commentId: number | null,
    content: PullReactionContent,
    viewerHasReacted: boolean | null,
    route?: PullRequestRoute,
  ) => Promise<{ viewerHasReacted: boolean }>;
  editPrComment: (repo: string, number: number, target: PullCommentTarget, commentId: number, body: string, route?: PullRequestRoute) => Promise<PullRequestDetailDto>;
  closePr: (repo: string, number: number, route?: PullRequestRoute) => Promise<void>;
  markPrReadyForReview: (repo: string, number: number, route?: PullRequestRoute) => Promise<void>;
  convertPrToDraft: (repo: string, number: number, route?: PullRequestRoute) => Promise<void>;
  /** Opens a closed pull request again, as the draft or the ready one it was. */
  reopenPr: (repo: string, number: number, route?: PullRequestRoute) => Promise<void>;
  getDesktopGitHubViewer: () => Promise<DesktopGitHubViewer>;
  replyToReviewComment: (repo: string, number: number, commentId: number, body: string, route?: ReviewReplyRoute) => Promise<PullRequestDetailDto>;
  setReviewThreadResolved: (repo: string, number: number, commentId: number, resolved: boolean, route?: PullRequestRoute) => Promise<void>;
  getPrCheckLog: (repo: string, number: number, jobId: number, route?: PullRequestRoute) => Promise<{ text: string; unavailableReason: string | null }>;
  rerunFailedPrChecks: (repo: string, number: number, route?: PullRequestRoute) => Promise<void>;
  betterWords: (text: string, repository?: string, workspaceId?: string) => Promise<string>;
  /** Other words for a comment on a pull request. They are only returned: nothing is saved or posted. */
  commentWords: (text: string, repository: string, number: number, workspaceId?: string) => Promise<CommentWordChoice[]>;
  mergePr: (prId: number, repo: string, number: number, strategy: string, headSha: string, route?: PullRequestRoute) => Promise<MergeResultDto>;
  fetchLocalMerge: (prId: number) => Promise<LocalMergeDto | null>;
  cancelLocalMerge: (prId: number, headSha: string) => Promise<void>;
  removePrFromMergeQueue: (repo: string, number: number, autoMerge: boolean, route?: PullRequestRoute) => Promise<void>;

  listHostingAccounts: () => Promise<HostingConnectionDto[]>;
  getHostingContributions: (accountId: number) => Promise<HostingContributionsDto>;
  connectHostingAccount: (request: HostingServerDto & { token: string }) => Promise<HostingConnectionDto>;
  connectHostingCliAccount: (request: HostingServerDto) => Promise<HostingConnectionDto>;
  checkHostingPermissions: (accountId: number) => Promise<HostingPermissionsDto>;
  getGitLabCliStatus: () => Promise<GitLabCliStatusDto>;
  installGitLabCli: () => Promise<GitLabCliStatusDto>;
  disconnectHostingAccount: (accountId: number) => Promise<void>;
  searchHostingRepositories: (accountId: number, query: string, limit: number) => Promise<HostingRepositoryDto[]>;
  createHostingWorkspace: (accountId: number, repositoryId: number) => Promise<WorkspaceDto>;
  getWorkspaceHosting: (workspaceId: string) => Promise<WorkspaceHostingBindingDto | null>;
  setWorkspaceHosting: (workspaceId: string, accountId: number) => Promise<WorkspaceHostingBindingDto>;
  getWorkspaceHostingViewer: (workspaceId: string) => Promise<string | null>;
  fetchWorkspaceHostingAttention: (workspaceId: string) => Promise<WorkspaceHostingAttentionDto>;
  searchRepositories: (query: string, limit: number) => Promise<RepositorySearchResultDto[]>;
  previewWatch: (selectedRepositoryId: number, topology?: WatchRepositoryTopology) => Promise<WatchRepositoryPreviewDto>;
  watchRepository: (command: WatchRepositoryCommand) => Promise<WorkspaceDto>;
  listWorkspaces: () => Promise<WorkspaceDto[]>;
  getBackportChains: (workspaceId: string) => Promise<BackportChainViewDto[]>;
  /** The backports this pull request is part of, on either side, and where it can go. */
  getEarlyBackports: (workspaceId: string, number: number) => Promise<EarlyBackportPage>;
  startEarlyBackport: (workspaceId: string, number: number, destination: string) => Promise<EarlyBackportDto>;
  stopEarlyBackport: (workspaceId: string, id: string) => Promise<EarlyBackportDto>;
  /** Sends one message to the pull request's own task; refused with the reason when a word in it is not public. */
  askEarlyBackport: (workspaceId: string, id: string, question: BackportQuestion) => Promise<EarlyBackportDto>;
  getEarlyBackportOffers: (workspaceId: string, taskId: string) => Promise<EarlyBackportOffer[]>;
  /** Starts a backport of one pull request of `sourceWorkspaceId`; each destination copies from the source (-1) or an earlier one. */
  startBackportChain: (workspaceId: string, request: { sourceWorkspaceId: string; number: number; destinations: string[]; sourceHops: number[] }) => Promise<BackportChainViewDto>;
  selectBackportSource: (workspaceId: string, id: string, selection: { version: number; hopIndex: number; oldest: string; newest: string }) => Promise<BackportChainViewDto>;
  stopBackportChain: (workspaceId: string, id: string) => Promise<BackportChainViewDto>;
  resumeBackportChain: (workspaceId: string, id: string) => Promise<BackportChainViewDto>;
  getLinkedWorkspaceWork: (workspaceId: string) => Promise<LinkedWorkspaceWorkDto[]>;
  getRelatedWorkspaceRequest: (workspaceId: string, taskId: string) => Promise<LinkedWorkspaceWorkDto | null>;
  /** Starts a task an agent suggested; the user's click is what lets it run. */
  startLinkedWork: (workspaceId: string, linkId: string, choice: LinkedWorkChoice) => Promise<LinkedWorkspaceWorkDto>;
  declineLinkedWork: (workspaceId: string, linkId: string) => Promise<LinkedWorkspaceWorkDto>;
  /** Ends a wait: Continue now runs the waiting task at once; Stop waiting only lets it go. */
  continueLinkedWork: (workspaceId: string, linkId: string) => Promise<LinkedWorkspaceWorkDto>;
  stopWaitingLinkedWork: (workspaceId: string, linkId: string) => Promise<LinkedWorkspaceWorkDto>;
  getRelatedPullRequests: (workspaceId: string, taskId: string) => Promise<RelatedPullRequestDto[]>;
  /** Links a pull request to a task in Shifting only; nothing is written to GitHub. */
  linkTaskPullRequest: (workspaceId: string, taskId: string, repo: string, number: number) => Promise<RelatedPullRequestDto[]>;
  unlinkTaskPullRequest: (workspaceId: string, taskId: string, repo: string, number: number) => Promise<RelatedPullRequestDto[]>;
  /** Answers at once with what is saved, and reads the tickets again behind the answer. `automatic` is a page that asks by itself. */
  getPullTicketNews: (workspaceId: string, number: number, automatic: boolean) => Promise<PullTicketDto[]>;
  getWorkspaceRelationships: (workspaceId: string) => Promise<WorkspaceRelationshipsDto>;
  saveWorkspaceRelationship: (workspaceId: string, relationship: WorkspaceRelationshipDto) => Promise<WorkspaceRelationshipDto[]>;
  removeWorkspaceRelationship: (workspaceId: string, destinationId: string) => Promise<WorkspaceRelationshipDto[]>;
  listRetiredWorkspaces: () => Promise<WorkspaceDto[]>;
  getWorkspace: (workspaceId: string) => Promise<WorkspaceDto>;
  getWorkspaceMetadata: (workspaceId: string) => Promise<RepositoryMetadataDto>;
  fetchWorkspaceIssues: (workspaceId: string, page: number, pageSize: number, filter?: IssueFilter) => Promise<RepositoryIssueSnapshotDto>;
  fetchWorkspaceIssuePreview: (workspaceId: string, issueNumber: number) => Promise<GitHubIssuePreviewDto>;
  fetchWorkspaceIssue: (workspaceId: string, issueNumber: number) => Promise<RepositoryIssueSnapshotDto['issues'][number] | null>;
  fetchWorkspaceIssueAttention: (workspaceId: string, etag?: string | null) => Promise<IssueAttentionRead>;
  setWorkspaceIssueEpic: (workspaceId: string, issueNumber: number, isEpic: boolean) => Promise<IssueDevelopmentDto>;
  /** The workspace's work items with every link read locally; nothing here writes to the provider or Jira. */
  listWorkItems: (workspaceId: string) => Promise<WorkItemDto[]>;
  setLocalWorkItemEpic: (workspaceId: string, itemId: string, isEpic: boolean) => Promise<void>;
  /** New Local work that is an Epic from the start; the context is saved under its own heading. */
  createLocalEpic: (workspaceId: string, request: { id: string; title: string; description: string; context: string }) => Promise<void>;
  /** The Development model's next reply in the Create Epic conversation, which ends with the user's message. Nothing is saved. */
  /** `files` say which message each came with, by its place. */
  draftEpic: (workspaceId: string, messages: EpicDraftMessage[], files?: (AddedFile & { message: number })[]) => Promise<EpicDraftReply>;
  assignWorkItemEpic: (workspaceId: string, itemId: string, epicId: string) => Promise<EpicJoinDto>;
  createWorkItem: (workspaceId: string, request: CreateWorkItem) => Promise<WorkItemDto>;
  decideWorkItem: (workspaceId: string, itemId: string, command: WorkItemDecision) => Promise<WorkItemDto>;
  /** Saves the order of an Epic's work, which names each of its items once. */
  orderEpicWork: (workspaceId: string, epicId: string, ids: string[]) => Promise<WorkItemDto[]>;
  /** Puts a source, task or PR in an Epic: the work that owns it joins, leaving any other Epic, or new work takes its title. */
  joinEpic: (workspaceId: string, epicId: string, kind: GoalItemKind, key: string) => Promise<EpicJoinDto>;
  /** Takes work out of its Epic; null when the work existed only for the Epic and was deleted. */
  removeFromEpic: (workspaceId: string, itemId: string) => Promise<WorkItemDto | null>;
  /** An Epic's children as last read, a local read. */
  getEpic: (workspaceId: string, epicId: string) => Promise<EpicRecordDto>;
  /** Reads an Epic's children from its source; a Jira Epic needs the connection that shows it. */
  refreshEpicChildren: (workspaceId: string, epicId: string, connectionId: string | null) => Promise<EpicRecordDto>;
  /** Makes every unsynced child work of the Epic. */
  syncEpicChildren: (workspaceId: string, epicId: string) => Promise<EpicRecordDto>;
  /** Not now: hides the children unsynced now until another one appears. */
  dismissEpicChildren: (workspaceId: string, epicId: string) => Promise<EpicRecordDto>;
  /** Records what an Epic whose work is all done delivered; it then leaves the drawer. */
  concludeEpic: (workspaceId: string, epicId: string, outcome: string) => Promise<EpicRecordDto>;
  /** The workspace's concluded Epics, a local read. */
  listConcludedEpics: (workspaceId: string) => Promise<string[]>;
  /** Asks the Development model to propose work from the Epic's issue or ticket; a Jira Epic needs the connection that shows it. */
  proposeEpicWork: (workspaceId: string, epicId: string, connectionId: string | null) => Promise<EpicRecordDto>;
  /** Makes a proposal the Epic's work. */
  acceptEpicProposal: (workspaceId: string, epicId: string, proposalId: string) => Promise<EpicRecordDto>;
  dismissEpicProposal: (workspaceId: string, epicId: string, proposalId: string) => Promise<EpicRecordDto>;
  searchGoalCandidates: (workspaceId: string, query: string) => Promise<GoalItemDto[]>;
  refreshWorkspaceIssues: (workspaceId: string) => Promise<RepositoryIssueSnapshotDto>;
  fetchWorkspaceIssueDetail: (workspaceId: string, issueNumber: number) => Promise<WorkspaceIssueDetailDto>;
  refreshWorkspaceIssueDetail: (workspaceId: string, issueNumber: number) => Promise<WorkspaceIssueDetailDto>;
  commentWorkspaceIssue: (workspaceId: string, issueNumber: number, body: string) => Promise<WorkspaceIssueTimelineEventDto>;
  closeWorkspaceIssue: (workspaceId: string, issueNumber: number) => Promise<void>;
  /** Gives the issue one of the statuses its standing offers; `duplicateOf` names the issue a duplicate repeats. */
  updateWorkspaceIssueStatus: (workspaceId: string, issueNumber: number, status: string, duplicateOf: number | null) => Promise<IssueStandingDto>;
  updateWorkspaceIssueType: (workspaceId: string, issueNumber: number, type: string | null) => Promise<WorkspaceIssueTypeDto>;
  updateWorkspaceIssueMetadata: (
    workspaceId: string,
    issueNumber: number,
    assignees: string[],
    labels: string[],
  ) => Promise<WorkspaceIssueMetadataDto>;
  syncWorkspace: (workspaceId: string) => Promise<WorkspaceDto>;
  unlinkWorkspaceUpstream: (workspaceId: string) => Promise<WorkspaceDto>;
  removeWorkspace: (workspaceId: string) => Promise<void>;
  deleteWorkspace: (workspaceId: string, confirmed: boolean, repositoryName: string) => Promise<void>;
  listOldWorkspaceFolders: () => Promise<OldWorkspaceFolderDto[]>;
  trashOldWorkspaceFolder: (folderId: string) => Promise<void>;
  getRepositoryAvatar: (owner: string, refresh?: boolean) => Promise<string | null>;
  getCachedAvatar: (key: string) => Promise<string | null>;
  getUserProfile: () => Promise<UserProfileDto>;
  getGitHubUserProfile: (login: string) => Promise<UserProfileDto>;
  /** A GitHub person's account ID and username as GitHub spells it; null when GitHub has no person by that name. */
  findGitHubUser: (login: string) => Promise<{ id: number; login: string } | null>;
  getContributionCalendar: (login: string) => Promise<ContributionCalendarDto>;
  getUserCommitsOnDate: (login: string, date: string) => Promise<UserCommitDto[]>;
  fetchGitHubIssuePreview: (owner: string, repo: string, number: number) => Promise<GitHubIssuePreviewDto>;
  fetchGitHubCodeSnippet: (request: GitHubCodeSnippetRequest) => Promise<GitHubCodeSnippetDto>;
  /** One directory per hosting account; every other Teams call names its account first. */
  getTeams: () => Promise<TeamDirectory[]>;
  fetchTeamContributors: (accountId: number) => Promise<RepositoryMetadataDto['contributors']>;
  createTeam: (accountId: number, input: TeamCreateInput) => Promise<TeamDirectory>;
  updateTeam: (accountId: number, id: string, input: TeamCircleInput) => Promise<TeamDirectory>;
  removeTeam: (accountId: number, id: string) => Promise<TeamDirectory>;
  addTeamMember: (accountId: number, id: string, member: TeamMemberInput) => Promise<TeamDirectory>;
  removeTeamMember: (accountId: number, id: string, remoteId: number) => Promise<TeamDirectory>;
  getTeamActivity: (accountId: number, query?: TeamActivityQuery) => Promise<TeamActivitySnapshot>;
  refreshTeamActivity: (accountId: number, query?: TeamActivityQuery) => Promise<TeamActivitySnapshot>;

  getGitHubCliAvailable: () => Promise<{ available: boolean }>;
  importGitHubCliToken: () => Promise<{ login: string }>;

  captureFocusBreakBackground: () => Promise<FocusBreakBackground[]>;
  /** Opens a link in the given space, else in the space Settings picks for links. */
  openInAppBrowser: (url: string, spaceId?: string, asWebPage?: boolean) => Promise<void>;
  /** A github.com pull request or issue link a page or another app opened; `tabId` is the page it was opened from. */
  onInAppBrowserGitHubLink: (callback: (link: { url: string; tabId: string | null }) => void) => () => void;
  /** ⌘[, ⌘] or a three-finger swipe while a web page is in front; `inPage` when the page has the focus, whose own steps come first. */
  onInAppBrowserStep: (callback: (step: { direction: -1 | 1; inPage: boolean }) => void) => () => void;
  /** ⌘K on a web page that has no use for it itself. */
  onInAppBrowserSearch: (callback: () => void) => () => void;
  /** A New page in a space, or in a group, which keeps it only once it is added. */
  newInAppBrowserPage: (spaceId?: string) => Promise<void>;
  newPrivateInAppBrowserPage: () => Promise<void>;
  closePrivateInAppBrowserPages: () => Promise<void>;
  setInAppBrowserTabSpace: (id: string, spaceId: string) => Promise<void>;
  addBrowserSpace: (name: string) => Promise<void>;
  renameBrowserSpace: (id: string, name: string) => Promise<void>;
  /** Closes the space's pages and clears its sign-ins and site data; a group must have no pages left. */
  removeBrowserSpace: (id: string) => Promise<void>;
  /** Makes a group with up to 8 pages and shows the first; resolves to the group's id. */
  addBrowserGroup: (name: string, pages: { url: string; type: PageType }[]) => Promise<string>;
  /** Adds a page of the given type to a group and shows it. */
  addBrowserGroupPage: (groupId: string, url: string, type: PageType) => Promise<void>;
  /** Adds a page opened in a group to that group, as a page of the given type. */
  addPageToGroup: (tabId: string, type: PageType) => Promise<void>;
  /** Moves a page from a space into a group with its sign-in: its site's cookies for its address are copied there. */
  movePageToGroup: (tabId: string, groupId: string) => Promise<void>;
  /** Changes what Shifting does with a page; Slack only for a Slack address. */
  setInAppPageType: (id: string, type: PageType) => Promise<void>;
  /** The only way a group's page closes. */
  removeBrowserGroupPage: (tabId: string) => Promise<void>;
  setBrowserLinksSpace: (id: string | null) => Promise<void>;
  /** Opens a web address outside Shifting: the default browser, or another one when Shifting is the default. */
  openExternal: (url: string) => Promise<void>;
  /** A Mermaid diagram as SVG; null when its source has a mistake or it takes too long. */
  drawDiagram: (source: string, dark: boolean) => Promise<string | null>;
  listOtherBrowsers: () => Promise<{ name: string; path: string }[]>;
  /** Whether Shifting opens links from other apps, and whether this build can be made to. */
  getDefaultBrowser: () => Promise<{ isDefault: boolean; canSet: boolean }>;
  makeDefaultBrowser: () => Promise<void>;
  openInOtherBrowser: (url: string, browserPath: string) => Promise<void>;
  getInAppBrowserState: () => Promise<InAppBrowserState>;
  /** History of the last 30 days, newest first. */
  getRecentWebPages: () => Promise<RecentWebPage[]>;
  openInAppHistory: () => Promise<void>;
  /** History from a time on; site data and cached files for all time; in one space or every space. */
  clearBrowsingData: (request: { since: string | null; spaceId: string | null; history: boolean; siteData: boolean; cache: boolean }) => Promise<void>;
  /** Signs out of the page's site in its space. */
  clearSiteData: (id: string) => Promise<void>;
  /** A picture of the page to show while a panel covers it; null when the page draws nothing. */
  captureInAppPage: (id: string) => Promise<string | null>;
  printInAppPage: (id: string) => Promise<void>;
  inAppStop: (id: string) => Promise<void>;
  /** Answers the page's permission bar: allow for the site, allow this time, block for the site, or close it. */
  answerSitePermission: (id: string, choice: 'allow' | 'once' | 'block' | 'dismiss') => Promise<void>;
  answerPasswordOffer: (id: string, choice: 'save' | 'never' | 'dismiss', username?: string) => Promise<void>;
  answerPasswordWarning: (id: string, choice: 'trust' | 'change' | 'dismiss') => Promise<void>;
  /** The picked passkey, or null to use another way. */
  answerPasskey: (id: string, credentialId: string | null) => Promise<void>;
  /** A name and password, a saved sign-in once macOS allows it, or nothing to cancel. */
  answerLogin: (id: string, answer: { username: string; password: string; save: boolean } | { loginId: string } | null) => Promise<void>;
  continueWithCertificate: (id: string) => Promise<void>;
  /** The text selected on the page, for Ask; empty when there is none. */
  getPageSelection: (id: string) => Promise<MarkedText>;
  readInAppPage: (id: string, withText: boolean) => Promise<WebPageRead>;
  /** "Ask about this" from a page's right-click menu: its selected text or a link. */
  /** Ask from the page: its menu's selected text or link, with the address of the page either is on, or ⇧⌘A pressed in the page, which opens or closes Ask. */
  onInAppBrowserAsk: (callback: (ask: { tabId: string; quote: string; link: string | null; url: string; toggle?: boolean }) => void) => () => void;
  /** The page's right-click menu chose to attach the page to a task. */
  onInAppBrowserAttach: (callback: (attach: { tabId: string; kind: 'picture' | 'text' }) => void) => () => void;
  /** The saved names for the page's site, to pick one to fill. */
  getPageLogins: (id: string) => Promise<SavedLogin[]>;
  fillPassword: (id: string, loginId: string) => Promise<void>;
  /** ⌥⌘\ in a page: the fill list opens. */
  onInAppBrowserFill: (callback: (id: string) => void) => () => void;
  /** ⌘D saved the page; its star's box opens to edit the bookmark. */
  onInAppBrowserBookmark: (callback: (id: string) => void) => () => void;
  /** ⇧⌘C or a page's right-click menu copied something; `what` says so. */
  onInAppBrowserCopied: (callback: (what: string) => void) => () => void;
  bookmarkInAppPage: (id: string) => Promise<Bookmark>;
  openInAppBookmarks: () => Promise<void>;
  /** Beside a page, focus is in the app, which then keeps ⌘[ and ⌘]; other page keys still go to the page. */
  setInAppBrowserAppFocus: (focused: boolean) => Promise<void>;
  listPasswords: () => Promise<{ logins: SavedLogin[]; never: string[]; trusted: string[]; offers: boolean }>;
  getPasswordCheckUp: () => Promise<PasswordCheckUp>;
  listBookmarks: () => Promise<BookmarkList>;
  addBookmarkFolder: (title: string, parentId: string | null) => Promise<Bookmark>;
  /** Renames, changes a page's address, or moves an item into another folder (null for the top). */
  editBookmark: (id: string, changes: { title?: string; url?: string; parentId?: string | null }) => Promise<void>;
  /** Removes a bookmark or a folder with everything in it; answers how many pages went. */
  removeBookmark: (id: string) => Promise<number>;
  listBookmarkSources: () => Promise<BookmarkSource[]>;
  importBookmarks: (id: string) => Promise<{ added: number }>;
  /** Null when the user closed the file dialog. */
  importBookmarkFile: () => Promise<BookmarkFileImport | null>;
  openSafari: () => Promise<void>;
  listStarredPages: () => Promise<StarredList>;
  /** Stars a page in the first empty slot; full when all eight are taken, and then nothing changes. */
  starPage: (card: StarCard) => Promise<{ full: boolean }>;
  /** Puts a page in this slot in place of the one there; a card that carries its times keeps them. */
  replaceStarredPage: (slot: number, card: StarCard | StarredPage) => Promise<void>;
  unstarPage: (key: string) => Promise<void>;
  /** A starred page was shown: it was opened now, and its card takes what the page shows. */
  visitStarredPage: (card: StarCard) => Promise<void>;
  /** What local data says now, without counting a visit. */
  refreshStarredPage: (key: string, changes: { card?: StarCard; gone?: boolean }) => Promise<void>;
  onStarredPagesChanged: (callback: (list: StarredList) => void) => () => void;
  /** ⌘L, from any page, web page or editor. */
  onStarredToggle: (callback: () => void) => () => void;
  /** ⌃Tab, or ⌃⇧Tab for -1, pressed in a web page or an editor; the window has the keys by then. */
  onUsedLast: (callback: (direction: -1 | 1) => void) => () => void;
  /** Sends the first 5 characters of each password's SHA-1 hash to Have I Been Pwned, then marks the leaked ones. */
  checkPasswordLeaks: () => Promise<PasswordCheckUp>;
  removeTrustedSite: (origin: string) => Promise<void>;
  /** A saved password once the owner allows it, and until when Settings may show and copy without asking; null if they cancelled. */
  revealPassword: (id: string) => Promise<{ password: string; allowedUntil: number } | null>;
  copyPassword: (id: string) => Promise<{ allowedUntil: number } | null>;
  /** Lock now: the next show or copy asks again. */
  lockPasswords: () => Promise<void>;
  /** An empty password keeps the saved one. */
  editPassword: (id: string, username: string, password: string) => Promise<void>;
  removePassword: (id: string) => Promise<void>;
  removeNeverSite: (origin: string) => Promise<void>;
  setOfferPasswords: (offers: boolean) => Promise<void>;
  /** Null when the file picker is cancelled. */
  importPasswords: () => Promise<{ added: number; skipped: number; file: string } | null>;
  /** Moves the password file imported last to the Trash; no other file. */
  trashImportedFile: () => Promise<void>;
  /** Opens the Passwords app, whose File menu exports Safari's passwords. */
  openApplePasswords: () => Promise<void>;
  /** Chrome-family browser profiles on this Mac with saved passwords. */
  listPasswordSources: () => Promise<PasswordSource[]>;
  /** Imports one profile's passwords after macOS asks the user; counts only. */
  importBrowserPasswords: (id: string) => Promise<BrowserPasswordImport>;
  getSitePermissions: (origin: string) => Promise<Record<SitePermission, PermissionChoice>>;
  setSitePermission: (origin: string, permission: SitePermission, choice: PermissionChoice) => Promise<void>;
  listSiteSettings: () => Promise<SiteSettings[]>;
  resetSiteSettings: (origin: string) => Promise<void>;
  getWebDownloads: () => Promise<WebDownload[]>;
  onWebDownloads: (callback: (downloads: WebDownload[]) => void) => () => void;
  cancelWebDownload: (id: string) => Promise<void>;
  retryWebDownload: (id: string) => Promise<void>;
  openWebDownload: (id: string) => Promise<void>;
  showWebDownload: (id: string) => Promise<void>;
  getDownloadSettings: () => Promise<{ folder: string; ask: boolean }>;
  setDownloadsAsk: (ask: boolean) => Promise<void>;
  /** Picks the downloads folder in a macOS sheet; null when cancelled. */
  chooseDownloadsFolder: () => Promise<string | null>;
  zoomInAppPage: (id: string, direction: 'in' | 'out' | 'reset') => Promise<void>;
  openBlockedPopup: (id: string) => Promise<void>;
  getDefaultPageZoom: () => Promise<number>;
  setDefaultPageZoom: (level: number) => Promise<void>;
  /** Minutes a web page may stay out of view before it sleeps; null never. */
  getPageSleep: () => Promise<number | null>;
  setPageSleep: (minutes: number | null) => Promise<void>;
  getCloseUnusedPages: () => Promise<boolean>;
  setCloseUnusedPages: (enabled: boolean) => Promise<void>;
  /** Clears visits since a time (all time when null) in one space (every space when null). */
  clearRecentWebPages: (range: { since: string | null; spaceId: string | null }) => Promise<void>;
  onInAppBrowserState: (callback: (state: InAppBrowserState) => void) => () => void;
  onInAppBrowserFind: (callback: (id: string) => void) => () => void;
  onInAppBrowserAddress: (callback: (id: string) => void) => () => void;
  selectInAppBrowserTab: (id: string) => Promise<void>;
  pinInAppBrowserTab: (id: string, pinned: boolean) => Promise<void>;
  showInAppTabMenu: (id: string) => Promise<void>;
  closeInAppBrowserTab: (id: string) => Promise<void>;
  hideInAppBrowser: () => Promise<void>;
  mountInAppBrowser: (id: string, bounds: { x: number; y: number; width: number; height: number }, allowFocusRestore?: boolean) => Promise<void>;
  renameInAppBrowserTab: (id: string, name: string) => Promise<void>;
  /** Moves a page before another, or to the end of its group when `before` is null. */
  moveInAppBrowserTab: (id: string, before: string | null, pinned: boolean) => Promise<void>;
  muteInAppBrowserTab: (id: string, muted: boolean) => Promise<void>;
  reopenClosedInAppPage: () => Promise<void>;
  setInAppBrowserBounds: (id: string, bounds: { x: number; y: number; width: number; height: number }) => Promise<void>;
  unmountInAppBrowser: (id: string) => Promise<void>;
  inAppGoBack: (id: string) => Promise<void>;
  inAppGoForward: (id: string) => Promise<void>;
  inAppReload: (id: string) => Promise<void>;
  /** `asWebPage` shows GitHub's own page for a pull request link instead of Shifting's. */
  inAppNavigate: (id: string, url: string, asWebPage?: boolean) => Promise<void>;
  inAppPopOut: (id: string) => Promise<void>;

  controlWindow: (action: 'close' | 'minimize' | 'zoom') => Promise<void>;
  /** Full screen hides the drawn window buttons; a window in the background greys them, as macOS does. */
  getWindowState: () => Promise<WindowState>;
  onWindowState: (callback: (state: WindowState) => void) => () => void;
  getAppVersion: () => Promise<{ version: string }>;
  findInPage: (text: string, options: { forward: boolean; findNext: boolean }, tabId?: string) => Promise<void>;
  stopFindInPage: (tabId?: string) => Promise<void>;
  onFindResult: (callback: (result: FindResult) => void) => () => void;

  previewCherryPickRange: (request: CherryPickPreviewRequest) => Promise<CherryPickPreview>;
  previewCherryPickPullRequest: (request: CherryPickPullRequestPreviewRequest) => Promise<CherryPickPreview>;
  /** Merged pull requests stored for a workspace's repository, newest merge first. */
  listMergedPullRequests: (workspaceId: string, search: string) => Promise<PullRequestDto[]>;
  getComposerSuggestions: (workspaceId: string, search: string, page?: number) => Promise<ComposerSuggestionDto[]>;
  /** Stored items of one kind whose title or number contains the search; with a workspace, that repository's only. */
  searchComposerItems: (kind: ComposerItemKind, search: string, workspaceId?: string) => Promise<ComposerItemDto[]>;
  /**
   * Probes every configured provider and returns its readiness.
   *
   * The backend probes on every call, so this is the refresh: there is no second cached path to
   * drift from it.
   */
  refreshAgentProviderReadiness: () => Promise<AgentProviderStatus[]>;
  startCherryPickExecution: (request: CherryPickExecutionRequest) => Promise<CherryPickExecution>;
  getCherryPickExecution: (executionId: string) => Promise<CherryPickExecution>;
  listCherryPickExecutions: (limit: number) => Promise<CherryPickExecution[]>;
  /** The newest CI Autofix runs of every workspace, newest first. */
  listCiAutofixRuns: (limit: number) => Promise<CiAutofixRunDto[]>;
  sendCherryPickMessage: (executionId: string, message: string) => Promise<CherryPickExecution>;
  cancelCherryPickExecution: (workspaceId: string, executionId: string) => Promise<CherryPickExecution>;
  /** Holds the execution after its current step; a running CI round stops so nothing more is pushed. */
  pauseCherryPick: (executionId: string) => Promise<CherryPickExecution>;
  resumeCherryPick: (executionId: string) => Promise<CherryPickExecution>;
  /** Approves folding the fixups into their commits, bound to the branch tip the user reviewed. */
  approveCherryPickSquash: (executionId: string, expectedHead: string) => Promise<CherryPickExecution>;

  gitOverview: (workspaceId: string) => Promise<GitOverviewDto>;
  gitRemoteBranches: (workspaceId: string, remote: string) => Promise<string[]>;
  gitLog: (
    workspaceId: string,
    source: CommitHistorySourceDto,
    branch: string,
    limit: number,
    remote?: string,
  ) => Promise<CommitHistorySnapshotDto>;
  gitDiff: (workspaceId: string, base: string, head: string) => Promise<GitDiffFileDto[]>;
  gitDiffFileContent: (
    workspaceId: string,
    base: string,
    head: string,
    path: string,
  ) => Promise<DiffFileContentDto>;
  gitStatus: (workspaceId: string) => Promise<GitWorktreeStatusDto>;
  getCommitRefreshStatus: (workspaceId: string) => Promise<CommitRefreshStatusDto>;
  refreshCommitHistory: (
    workspaceId: string,
    refs: CommitHistoryRefDto[],
  ) => Promise<CommitRefreshStatusDto>;
  gitCommit: (workspaceId: string, summary: string, description: string) => Promise<{ sha: string }>;
  gitReword: (workspaceId: string, branch: string, sha: string, message: string) => Promise<{ sha: string }>;
  gitSquash: (
    workspaceId: string,
    branch: string,
    baseSha: string,
    tipSha: string,
    message: string,
  ) => Promise<{ sha: string }>;

  getUsageAccounts: () => Promise<UsageAccountDto[]>;
  getProviderUsage: (accountId: string) => Promise<ProviderUsageDto>;
  getTokenUsage: (zone: string) => Promise<TokenUsageDto>;
  /** CPU and memory now; `detailTaskId` names the task whose commands' full names are wanted. */
  getResourcesNow: (detailTaskId: string | null) => Promise<ResourceNow>;
  getMacNow: (open: { app: string; sort: MacSort } | null) => Promise<MacNow>;
  getResourceDisk: () => Promise<ResourceDiskDto>;
  /** Measures disk again on the next read, after a clean-up. */
  refreshResourceDisk: () => Promise<void>;
  getResourceTasks: (zone: string, period: ResourcePeriod) => Promise<ResourceTasksDto>;
  reportResourceFocus: (focus: { taskId: string; surface: 'PAGE' | 'TERMINAL' } | null) => Promise<void>;
  /** False when the editor holds unsaved work and stays open. */
  closeTaskEditor: (taskId: string) => Promise<boolean>;
  clearWebCache: () => Promise<void>;
  showWorktree: (folder: string) => Promise<void>;
  trashTaskWorktree: (taskId: string) => Promise<void>;
  /** How many tasks' editor caches were cleared. */
  clearEditorData: () => Promise<number>;
  getModelSettings: (workspaceId?: string) => Promise<ModelSettingsDto>;
  refreshModelSettings: (force?: boolean, workspaceId?: string) => Promise<ModelSettingsDto>;
  setAgentModel: (
    type: AgentModelType,
    configId: string,
    model: string,
    effort: string | null,
  ) => Promise<ModelSettingsDto>;
  clearAgentModel: (type: AgentModelType) => Promise<ModelSettingsDto>;
  addModelApiKey: (provider: string, alias: string, key: string) => Promise<ModelSettingsDto>;
  addClaudeAccount: (label: string, email: string, workspaceId?: string) => Promise<ModelSettingsDto>;
  addClaudeGateway: (label: string, gatewayUrl: string, token: string, workspaceId?: string) => Promise<ModelSettingsDto>;
  restrictClaudeAccount: (laneId: string, workspaceId: string) => Promise<ModelSettingsDto>;
  removeClaudeAccount: (laneId: string) => Promise<ModelSettingsDto>;
  addCodexAccount: (label: string, email: string, workspaceId?: string) => Promise<ModelSettingsDto>;
  addCodexGateway: (label: string, gatewayUrl: string, token: string, workspaceId?: string) => Promise<ModelSettingsDto>;
  restrictCodexAccount: (laneId: string, workspaceId: string) => Promise<ModelSettingsDto>;
  removeCodexAccount: (laneId: string) => Promise<ModelSettingsDto>;
  addAntigravityAccount: (label: string, workspaceId?: string) => Promise<ModelSettingsDto>;
  restrictAntigravityAccount: (laneId: string, workspaceId: string) => Promise<ModelSettingsDto>;
  removeAntigravityAccount: (laneId: string) => Promise<ModelSettingsDto>;
  removeModelApiKey: (alias: string) => Promise<ModelSettingsDto>;
  getMcpServers: (workspaceId?: string) => Promise<McpServerDto[]>;
  saveMcpServer: (id: string | null, input: McpServerInput) => Promise<McpServerDto[]>;
  removeMcpServer: (id: string) => Promise<McpServerDto[]>;
  /** Fails when the saved list no longer reads: then every source is closed, and no screen may show it as none. */
  /** Null from an older Cloud host, which has no limits. */
  getSourceLimits: () => Promise<SourceLimitDto[] | null>;
  saveSourceLimit: (limit: Omit<SourceLimitDto, 'host'>) => Promise<SourceLimitDto[]>;
  removeSourceLimit: (kind: SourceLimitDto['kind'], id: string) => Promise<SourceLimitDto[]>;
  /** Opens every source to every repository again. It works on a list that no longer reads too, which nothing else changes. */
  removeAllSourceLimits: () => Promise<SourceLimitDto[]>;
  /** The open tasks that have something of the source already, which stays in their conversations. */
  getSourceTasks: (kind: SourceLimitDto['kind'], id: string) => Promise<SourceTaskDto[]>;
  /** The watched repositories that anyone can read. */
  getPublicRepositories: () => Promise<string[]>;
  /** The watched repositories to which the page at this address may not be attached; none on an older Cloud host, which knows no limits. */
  getClosedRepositories: (address: string) => Promise<string[]>;
  getMcpLanes: (serverIds?: string[], laneId?: string) => Promise<McpLaneDto[]>;
  /** Starts the agent's own browser sign-in and opens its page. */
  signInMcpServer: (serverId: string, laneId: string) => Promise<void>;
  cancelMcpSignIn: (serverId: string, laneId: string) => Promise<McpLaneDto[]>;
  signOutMcpServer: (serverId: string, laneId: string) => Promise<McpLaneDto[]>;
  getSlack: () => Promise<SlackViewDto>;
  /** Reads who the user is in one Slack workspace through the agent's sign-in, and keeps it. */
  readSlackProfile: (serverId: string) => Promise<SlackViewDto>;
  /** Signs the agent out of one Slack workspace and forgets the profile; the workspace stays to sign in to again. */
  signOutSlack: (serverId: string) => Promise<SlackViewDto>;
  /** Drops one Slack workspace and what Shifting kept for it. */
  removeSlackWorkspace: (serverId: string) => Promise<SlackViewDto>;
  /** Removes every Slack workspace, taking Slack out of Shifting. */
  removeSlack: () => Promise<SlackViewDto>;
  /** Gives one Slack workspace its own agent, or the Messages model again with null. */
  chooseSlackAgent: (serverId: string, agent: { configId: string; model: string } | null) => Promise<SlackViewDto>;
  /** Adds a Slack workspace to sign in to. */
  addSlackWorkspace: () => Promise<SlackViewDto>;
  /** Adds the Slack workspace a Codex account reaches through the Slack app connected in the Codex app. */
  addSlackCodexWorkspace: (agent: { configId: string; model: string }) => Promise<SlackViewDto>;
  getSlackCards: () => Promise<SlackCardDto[]>;
  /** Reads every workspace the Slack pages are signed in to now, and returns the cards after it. */
  checkSlack: () => Promise<SlackCardDto[]>;
  /** Each workspace the Slack pages are signed in to, with its settings. */
  getSlackGroupSettings: () => Promise<SlackGroupWorkspaceDto[]>;
  updateSlackGroupSettings: (team: string, change: SlackGroupChange) => Promise<void>;
  /** The channels the user is in, read through its Slack page. */
  listSlackGroupChannels: (team: string) => Promise<SlackGroupChannelDto[]>;
  /** A picture from a Slack message, opened with its Slack page's sign-in. */
  getSlackGroupPicture: (url: string) => Promise<{ type: string; bytes: Uint8Array<ArrayBuffer> }>;
  /** Points the workspace's Slack page at a conversation; answers the page's tab id. */
  openSlackInGroup: (team: string, channel: string, threadTs: string | null) => Promise<string>;
  /** Puts the words in Slack's own message box in that page, as typing; Slack's own Send is left to the user. */
  putInSlack: (tabId: string, text: string, thread: boolean) => Promise<void>;
  /** Reads a card's thread in its workspace's Slack page, named by its team id. */
  getSlackThread: (channelId: string, threadTs: string, team: string) => Promise<SlackThreadDto>;
  /** The pictures of the people the Slack pages read, by workspace. */
  getSlackPictures: (shown: { serverId: string; userId: string }[]) => Promise<SlackWorkspacePicturesDto[]>;
  /** Better words for a draft from the Messages model; nothing is posted. */
  polishSlackReply: (reply: SlackReplyInput) => Promise<string>;
  /** A reply drafted from the agent's answer to the card's handed-off question; nothing is posted. */
  draftSlackReplyFromAnswer: (card: string) => Promise<string>;
  /** A catch-up card's messages in a few lines. */
  summarizeSlackCatchUp: (card: string) => Promise<string>;
  /** A Jira ticket drafted from the agent's answer; nothing is created. */
  draftSlackTicket: (card: string) => Promise<SlackTicketDraftDto>;
  /** Creates the ticket as the user with exactly these words. */
  createSlackTicket: (card: string, ticket: { destination: SlackTicketDestination; title: string; description: string; labels: string[] }) => Promise<SlackTicketCreatedDto>;
  /** The work types a Jira project takes. */
  slackJiraTypes: (connectionId: string, cloudId: string, project: string) => Promise<{ id: string; name: string }[]>;
  /** Posts the user's approved words to Slack as them, through the workspace's Slack page. */
  sendSlack: (send: SlackSendInput) => Promise<SlackSentDto>;
  getAgentSkills: () => Promise<AgentSkillDto[]>;
  addAgentSkill: (skill: AgentSkillInput) => Promise<AgentSkillDto[]>;
  updateAgentSkill: (id: string, skill: AgentSkillInput) => Promise<AgentSkillDto[]>;
  removeAgentSkill: (id: string) => Promise<AgentSkillDto[]>;
  getAgentRules: () => Promise<AgentRuleDto[]>;
  /** What a rule's text says, or a rejection that says why it is not a rule; nothing is saved. */
  checkAgentRule: (text: string) => Promise<AgentRuleDefinitionDto>;
  addAgentRule: (text: string) => Promise<AgentRuleDto[]>;
  updateAgentRule: (id: string, text: string) => Promise<AgentRuleDto[]>;
  /** Has a rule do its job from now on, or also push what it prepares, as the version the user looked at says it. */
  turnOnAgentRule: (id: string, step: AgentRuleStep, version: number) => Promise<AgentRuleDto[]>;
  /** Turns a rule off, or brings a removed one back: it counts what the user does by hand from zero. */
  watchAgentRule: (id: string) => Promise<AgentRuleDto[]>;
  /** Not now, to a rule's question: it counts from zero and asks once more; the second one removes it. */
  notNowAgentRule: (id: string) => Promise<AgentRuleDto[]>;
  removeAgentRule: (id: string) => Promise<AgentRuleDto[]>;
  /** Takes a removal back, so the rule stands as it did. */
  restoreAgentRule: (id: string) => Promise<AgentRuleDto[]>;
  /** How much each rule did in the last days, a year at most, the busiest first; one that did nothing is left out. */
  getAgentRuleTallies: (days: number) => Promise<RuleTallyDto[]>;
  /** The rule's runs since its record began, and what it did in the last year, newest first. */
  getAgentRuleRuns: (id: string) => Promise<AgentRuleRunDto[]>;
  /** Marks the work a suggestion did as not wanted, so its run disagrees. */
  dismissAgentRuleRun: (id: string, key: string) => Promise<AgentRuleDto[]>;
  getQuietHours: () => Promise<QuietHoursDto>;
  saveQuietHours: (quietHours: QuietHoursDto) => Promise<QuietHoursDto>;
  getLidClosed: () => Promise<LidClosedStatus>;
  saveLidClosed: (mode: LidClosedMode) => Promise<LidClosedStatus>;
  /** Asks for the administrator's password to add the sleep rule, then saves the mode. */
  allowLidClosed: (mode: LidClosedMode) => Promise<LidClosedStatus>;
  /** Asks for the password to remove the rule, which turns sleep back on; the mode goes back to Sleep. */
  removeLidClosedPermission: () => Promise<LidClosedStatus>;
  getDevelopmentAutomation: () => Promise<DevelopmentAutomationDto>;
  saveDevelopmentAutomation: (settings: DevelopmentAutomationDto) => Promise<DevelopmentAutomationDto>;
  getAppPreferences: () => Promise<AppPreferencesDto>;
  saveAppPreferences: (preferences: AppPreferencesDto) => Promise<AppPreferencesDto>;
  getSetupPreferences: () => Promise<SetupPreferencesDto>;
  saveSetupPreferences: (preferences: SetupPreferencesDto) => Promise<SetupPreferencesDto>;
  getGitHubAccount: () => Promise<GitHubAccountDto>;
  /** Copies the stored token to the clipboard in the main process; the renderer never sees it. */
  copyGitHubToken: () => Promise<boolean>;
  deleteGitHubToken: () => Promise<void>;

  getWorkspaceSettings: (workspaceId: string) => Promise<WorkspaceSettingsDto>;
  getRepositoryContextBuild: (workspaceId: string) => Promise<ContextBuildViewDto>;
  /** The latest spec check of each directory; reads only. */
  getRepositoryContextSpecChecks: (workspaceId: string) => Promise<ContextSpecCheckDto[]>;
  /** The pages a directory's code links at the monitored branch head; reads only. */
  /** The repository's modules at the monitored head, those whose own code cites one page in the most sections first. */
  getRepositoryContextSpecModules: (workspaceId: string) => Promise<ContextSpecModuleDto[]>;
  getRepositoryContextSpecSources: (workspaceId: string, directory: string) => Promise<ContextSpecSourceDto[]>;
  /** Starts one check of a directory: a turn that saves candidate gaps, then one turn per candidate that reproduces it with a test. */
  startRepositoryContextSpecCheck: (workspaceId: string, request: StartContextSpecCheckRequest) => Promise<ContextSpecCheckStartedDto>;
  /** Hides a finding from the report and records why; nothing is sent to GitHub. */
  dismissRepositoryContextSpecFinding: (workspaceId: string, checkId: string, candidateId: string, request: { reason: string; rule?: string }) => Promise<ContextSpecCheckDto>;
  stopRepositoryContextBuild: (workspaceId: string, taskId: string) => Promise<ContextBuildViewDto>;
  getRepositoryContextBuildStopImpact: (workspaceId: string, taskId: string) => Promise<AgentRuntimeStopImpactDto>;
  stopRepositoryContextBuildRuntime: (workspaceId: string, taskId: string, generation: string) => Promise<ContextBuildViewDto>;
  failRepositoryContextBuild: (workspaceId: string, taskId: string, reason: string) => Promise<ContextBuildViewDto>;
  cleanupRepositoryContextBuild: (workspaceId: string, taskId: string) => Promise<ContextBuildViewDto>;
  /** How many of the workspace's memories need the user; a local read. */
  getMemoryNeeds: (workspaceId: string) => Promise<number>;
  /** The workspace's memories with their flags, the memory switches and the guideline files every turn reads; local reads only. */
  getMemoryPage: (workspaceId: string) => Promise<MemoryPageDto>;
  /** Replaces a memory's text with the user's words, which makes it theirs; fails when it changed since `expectedVersion`. */
  editMemory: (workspaceId: string, memoryId: string, expectedVersion: number, title: string, text: string) => Promise<MemoryPageDto>;
  restoreMemory: (workspaceId: string, memoryId: string, expectedVersion: number) => Promise<MemoryPageDto>;
  /** Settles a memory's reports and keeps it as it is. */
  keepMemory: (workspaceId: string, memoryId: string) => Promise<MemoryPageDto>;
  deleteMemory: (workspaceId: string, memoryId: string) => Promise<MemoryPageDto>;
  undoDeleteMemory: (workspaceId: string, memoryId: string) => Promise<MemoryPageDto>;
  /** Undo on a transcript's Remembered row: what the agent remembered goes, or its previous version comes back. */
  undoRememberedMemory: (workspaceId: string, memoryId: string) => Promise<MemoryPageDto>;
  saveMemorySwitches: (workspaceId: string, switches: MemorySwitchesDto) => Promise<MemoryPageDto>;
  /** That's wrong on an outcome note, so reviews no longer get it, or Show again. */
  hideMemoryOutcome: (workspaceId: string, key: string, hidden: boolean) => Promise<MemoryPageDto>;
  /** Learn from my PRs, or Learn from this PR: reads maintainer threads on GitHub and starts one harvest run over the new ones; GitHub is only read. */
  startMemoryHarvest: (workspaceId: string, request: StartMemoryHarvestRequest) => Promise<MemoryHarvestStartedDto>;
  /** Read guides: starts one run over the guide files new or changed since the last read; only the local clone is read. */
  readMemoryGuides: (workspaceId: string, request: StartMemoryRunRequest) => Promise<MemoryGuidesReadDto>;
  /** Fold now: retires the rules reviews never used and starts one run that merges the rules Learn saved that ask the same thing. */
  foldMemory: (workspaceId: string, request: StartMemoryRunRequest) => Promise<MemoryFoldStartedDto>;
  /** Undo on a fold or retirement: the rules come back, and the general rule a fold made goes. */
  undoMemoryFold: (workspaceId: string, foldId: string) => Promise<MemoryPageDto>;
  /** The input tokens a day daily learning may use across workspaces, and what today's runs used. */
  getDailyLearning: () => Promise<DailyLearningDto>;
  /** Saves the daily cap; 0 turns daily learning off. */
  saveDailyLearning: (cap: number) => Promise<DailyLearningDto>;
  /** Closed pull requests of the monitored repository with the typed number or title words, read from GitHub, to learn from one. */
  searchMemoryPulls: (workspaceId: string, query: string) => Promise<MemoryPullDto[]>;
  /** The workspace's replays of merged pull requests' reviews, newest first. */
  listReviewReplays: (workspaceId: string) => Promise<ReplayDto[]>;
  /** Runs Agent Review twice on a merged pull request at the head its maintainers first reviewed, with memory and without; nothing is posted. */
  startReviewReplay: (workspaceId: string, request: StartReplayRequest) => Promise<ReplayDto>;
  /** The user's call on whether one side of a replay raised one maintainer comment. */
  markReviewReplay: (workspaceId: string, replayId: string, request: MarkReplayRequest) => Promise<ReplayDto>;
  deleteReviewReplay: (workspaceId: string, replayId: string) => Promise<void>;
  setWorkspaceCommitsTarget: (workspaceId: string, branch: string) => Promise<WorkspaceCommitsTargetDto>;
  setWorkspaceReviewer: (workspaceId: string, on: boolean) => Promise<WorkspaceSettingsDto>;
  /** A blank command turns the repository's sign-in off. */
  setWorkspaceSignIn: (workspaceId: string, command: string, hours: number) => Promise<WorkspaceSettingsDto>;
  /** Runs the repository's sign-in now and waits for the browser login. */
  runWorkspaceSignIn: (workspaceId: string) => Promise<WorkspaceSettingsDto>;
  clearWorkspaceCommitsTarget: (workspaceId: string) => Promise<WorkspaceCommitsTargetDto>;
  renameWorkspace: (workspaceId: string, name: string) => Promise<WorkspaceDto>;
  setWorkspaceAgentModel: (
    workspaceId: string,
    type: AgentModelType,
    configId: string,
    model: string,
    effort: string | null,
  ) => Promise<AgentModelSettingDto>;
  clearWorkspaceAgentModel: (workspaceId: string, type: AgentModelType) => Promise<AgentModelSettingDto>;

  fetchRecent: (query: RecentFilterQuery) => Promise<RecentDayPageDto>;
  searchRecent: (query: string, limit?: number) => Promise<RecentRowDto[]>;
  searchRecentWords: (query: string, limit?: number) => Promise<RecentWordHitDto[]>;
  fetchRecentChanges: () => Promise<RecentChangeDto[]>;
  recordRecentTouch: (touch: RecentTouchRequest) => Promise<void>;
  saveRecentDraft: (draft: RecentDraftRequest) => Promise<void>;
  clearRecent: () => Promise<void>;

  /** Today's agenda; with a workspace, only its items, without the summary and recap. */
  getAgendaToday: (workspaceId?: string) => Promise<AgendaDto>;
  /** The longer work today's picks belong to, from what is stored. */
  getPlan: () => Promise<PlanDto>;
  /** An empty mark lets stored facts decide again. */
  markAgendaItem: (ref: string, mark: 'DONE' | 'TOMORROW' | 'LESS' | null) => Promise<AgendaDto>;
  /** Closes a pick as seen, with what its card stood for on its pull request, until something newer happens on it. */
  gotItPick: (ref: string) => Promise<AgendaDto>;
  /** Holds an item of the queue until tomorrow, a time (an ISO instant), the next push to its pull request, or its checks passing. */
  holdAgendaItem: (ref: string, until: HoldUntil, time?: string, pullRef?: string) => Promise<AgendaDto>;
  /**
   * Sends the fix of the user's own pull request in the queue to its development task, all it needs at once: the changes asked for, failing
   * checks and a conflict. `answer` answers the question that task had open.
   */
  fixAgendaItem: (ref: string, words?: string, answer?: string) => Promise<AgendaDto>;
  /** Starts the task a row suggests, as its item's own Start button does. */
  itemStartOptions: (ref: string) => Promise<ItemStartOptions>;
  /** `words` are the user's own, added to the task's brief. */
  startAgendaItem: (ref: string, choice: Omit<ItemStartChoice, 'kind'>, update?: boolean, words?: string) => Promise<AgendaDto>;
  getPicks: () => Promise<PicksDto>;
  getLately: () => Promise<LatelyDto>;
  getRecap: () => Promise<RecapDto>;
  getGrowth: () => Promise<GrowthDto>;
  getMedals: () => Promise<MedalsDto>;
  /** Marks the medals so far as seen. */
  seeMedals: () => Promise<MedalsDto>;
  /** The recap's optional "Worth it?"; null takes the answer back. */
  rateDay: (worth: boolean | null) => Promise<RecapDto>;
  /** Keeps today's drafted lesson in the words given, or discards it. */
  keepLesson: (keep: boolean, text: string | null) => Promise<LessonDraftDto>;
  /** Notes that the user opened one of today's open picks. */
  openedPick: (ref: string) => Promise<void>;
  /** The decisions made on Home in the last day, on this Mac and its phones, newest first. */
  homeDecisions: () => Promise<HomeDecisionDto[]>;
  saveDecisionEvents: (events: DecisionEventDto[]) => Promise<void>;
  /** `story` adds what the pull request came from, who worked on it, what they read, how it ended and what came next. */
  decisionTimeline: (work: string, story?: boolean) => Promise<TimelineEntry[]>;
  decisionTimelines: () => Promise<DecisionEventDto[]>;
  /** Which request of each pull request reaches the user, and which ones it stands for. */
  pullDecisions: () => Promise<PullDecisionDto[]>;
  /** What the Assistant did by itself in the last week, and what it read that needed nothing from the user. */
  assistantFinished?: () => Promise<AssistantWeekDto>;
  /** Whether to tell the user the next time this task finishes, though nothing is left for them. */
  tellTask: (task: string, told: boolean) => Promise<void>;
  /** Keeps a decision this Mac's Home made for both Finished tabs. */
  recordHomeDecision: (decision: HomeDecisionRecord) => Promise<void>;
  /** The Assistant conversation a Home card's asks go to, shared with the phone; begun now when `create` and it has none. */
  cardThread: (card: string, create: boolean) => Promise<string | null>;
  savePicks: (aims: AimDto[], muted: string[], personalized: boolean) => Promise<PicksDto>;
  /** Asks the model, once, for the parts there are to know in an area, from the names of its files. */
  suggestAimParts: (area: string, sentence: string) => Promise<AimPartDto[]>;
  undoLess: (ref: string) => Promise<PicksDto>;
  resetPicks: () => Promise<PicksDto>;
  getAgendaSchedule: () => Promise<AgendaScheduleDto>;
  saveAgendaSchedule: (schedule: AgendaScheduleDto) => Promise<AgendaScheduleDto>;
  /** The most recent conversations, newest first. */
  listAssistantConversations: () => Promise<AssistantSummaryDto[]>;
  /** The conversations begun on the Calendar in the last week, newest first; older ones are removed. */
  listCalendarConversations: () => Promise<AssistantSummaryDto[]>;
  /** One conversation; one nobody wrote in yet is empty. */
  getAssistantConversation: (conversationId: string) => Promise<AssistantViewDto>;
  /**
   * The reply runs in the background; the same key twice adds the message once. A conversation id the bar made up begins a new one.
   * `files` were picked or pasted as drafts and go by their ids.
   */
  sendAssistantMessage: (conversationId: string, text: string, visible: string[], onScreen: string | null, key: string, shared: string[] | undefined,
    ask: AssistantAskDto | undefined, intent: AssistantIntent | undefined, target: AssistantTargetDto | undefined, files: AddedFile[] | undefined,
    /** The part of the text the user typed, without a chip's line or a quoted comment in front of it; only that part counts as their words. */
    typed: string)
    => Promise<{ itemId: string }>;
  /** What became of a conversation's messages to the agents of the card `onScreen`, and what the next one to each would share. */
  cardTalk: (conversationId: string, onScreen: string | null) => Promise<CardTalkDto>;
  stopAssistant: (conversationId: string) => Promise<void>;
  /** Runs the conversation's last message again after a failed reply. */
  retryAssistant: (conversationId: string) => Promise<{ itemId: string }>;
  /** Keeps a receipt for a card answered with its own button in a conversation, in that conversation. */
  recordAssistantAnswer: (conversationId: string, approvalId: string) => Promise<void>;
  /** Keeps the receipt for a draft the user created with its own button. */
  recordAssistantDraft: (conversationId: string, itemId: string) => Promise<void>;
  /** Starts a drafted task from its Start button, with the words and notes as the user left them; the conversation keeps the receipt. */
  startAssistantDraft: (conversationId: string, itemId: string, words: string, notes: string) => Promise<void>;
  /** Saves a rule the assistant offered, as offered or edited, or with null leaves it unsaved; the conversation keeps the receipt. */
  answerAssistantRule: (conversationId: string, itemId: string, text: string | null) => Promise<void>;
  /** Saves a preference the assistant offered as a Global skill, as offered or reworded, or with null leaves it unsaved. */
  answerAssistantPreference: (conversationId: string, itemId: string, text: string | null) => Promise<void>;
  /** Saves the pull request rules the assistant offered that the user kept, for briefs to check, or with null leaves them unsaved. */
  answerAssistantStandards: (conversationId: string, itemId: string, rules: string[] | null) => Promise<void>;
  /** Send, with the words the user approved, posts an offered Slack message as the user; null is Not now. */
  /** Says whether an offered Slack message was posted through its Slack page, or not sent. */
  answerAssistantSlack: (conversationId: string, itemId: string, sent: boolean) => Promise<void>;
  /** Post, with the words the user left on the card, posts a comment the assistant offered on its pull request as the user; null is Not now. */
  answerAssistantComment: (conversationId: string, itemId: string, text: string | null) => Promise<void>;
  /** Sends a Calendar offer as the user chose it, or records Cancel; Google is reached only from here. */
  answerAssistantCalendar: (conversationId: string, itemId: string, answer: AssistantCalendarAnswer) => Promise<void>;
  /** Undo on a reminder the Assistant set: removes it. */
  undoAssistantReminder: (conversationId: string, itemId: string) => Promise<void>;
  /** Keeps the receipt for a pull request the user approved, merged or closed with its card's own button. */
  recordAssistantPullAction: (conversationId: string, ref: string, action: 'approve' | 'merge' | 'close') => Promise<void>;
  /** Sends the user's words straight to the task a report named, with no model between; the conversation keeps the receipt. */
  askAssistantResult: (target: AgendaTargetDto, sourceTurnId: string, question: string, files?: AddedFile[]) => Promise<TaskDiscussionDto>;
  replyFromAssistant: (conversationId: string, itemId: string, text: string, key: string, files?: AddedFile[]) => Promise<{ itemId: string }>;
  /**
   * The user's own words to the task a result card names, from its button or reply box; the card keeps the receipt. `asked` names the read
   * behind the question they answer: when its pull request moved since, nothing is sent and `moved` says what changed.
   */
  sendWordsToTask: (taskId: string, text: string, key: string, asked?: string, files?: AddedFile[]) => Promise<{ queued: boolean; moved?: string | null }>;
  /** Brings back a card Shifting took off Home; false when its task has moved on. */
  askAnyway: (card: string) => Promise<{ shown: boolean }>;
  /** What each result card decides from, read from what Shifting stores; parse it with parseDigests. */
  readNoticeDigests: (notices: DigestRequest[]) => Promise<unknown>;
  getAssistantPermissions: () => Promise<AssistantPermissionsDto>;
  getAssistantDecisions?: () => Promise<AssistantDecisionRecordDto[]>;
  moveAssistantDecision?: (kind: string, level: AssistantDecisionLevel) => Promise<AssistantDecisionRecordDto[]>;
  /** The user said an answer the Assistant gave was wrong: a card it allowed, or the turn that went on with its answer. */
  markAssistantDecisionWrong?: (target: { approvalId: string } | { answerTurnId: string }) => Promise<void>;
  getAssistantSuggestion?: (id: string) => Promise<AssistantSuggestionDto | null>;
  saveAssistantPermissions: (permissions: AssistantPermissionsDto) => Promise<AssistantPermissionsDto>;

  listAgentTasks: (workspaceId: string, limit?: number) => Promise<AgentTaskDto[]>;
  /** Requested task IDs and pinned pull requests include their work even outside the Focus window. */
  listRunningTasks: (pinned?: string[], pulls?: string[]) => Promise<RunningTask[]>;
  createAgentTask: (request: CreateAgentTaskRequest) => Promise<AgentTaskDto>;
  getAgentTask: (taskId: string, workspaceId: string) => Promise<AgentTaskDto>;
  /** Polled while createAgentTask is in flight; the task may not exist yet, so it takes no workspace. */
  getAgentTaskStartup: (taskId: string) => Promise<AgentTaskStartupDto>;
  /** Stops a task that is still starting; true when the agent already has its message, so the task stays with that turn stopped. */
  stopAgentTaskStart: (taskId: string, idempotencyKey: string) => Promise<boolean>;
  /** Version-checked, so a stale screen cannot overwrite a change it never saw. */
  updateAgentTaskDefaults: (
    taskId: string,
    workspaceId: string,
    expectedVersion: number,
    defaults: AgentTaskDefaultsDto,
  ) => Promise<AgentTaskDto>;
  /** A person's name for the task; final, and version-checked like every other task write. */
  renameAgentTask: (taskId: string, workspaceId: string, expectedVersion: number, title: string) => Promise<AgentTaskDto>;
  archiveAgentTask: (taskId: string, workspaceId: string, expectedVersion: number, archived: boolean) => Promise<AgentTaskDto>;
  /**
   * Removes the task, its runtime files, its checkout and its generated branch; a no-op once it is gone. What the user asked in it and its last
   * answer stay in the history of its pull request.
   */
  deleteAgentTask: (taskId: string, workspaceId: string) => Promise<void>;
  /** The pull requests in whose history something of these tasks stays when they are deleted. */
  tasksKeptIn: (workspaceId: string, taskIds: string[]) => Promise<WorkRefDto[]>;
  /** Reads cached PRs on the task's generated/current branch, or refreshes those branches directly from the provider. */
  listAgentTaskPullRequests: (taskId: string, workspaceId: string, refresh?: boolean) => Promise<PullRequestDto[]>;
  /** Reads every listed task's live checkout at once, by task id; a checkout that cannot be read is absent. */
  listAgentTaskChanges: (workspaceId: string, taskIds: string[]) => Promise<Record<string, AgentTaskChangesDto>>;
  /** Reads what every listed task last said and waits on, by task id, from local stores only. */
  listAgentTaskActivity: (workspaceId: string) => Promise<Record<string, AgentTaskActivityDto>>;
  getCiAutofixRun: (runId: string) => Promise<CiAutofixRunDto>;
  cancelCiAutofixRun: (runId: string) => Promise<CiAutofixRunDto>;
  sendCiAutofixMessage: (runId: string, message: string, idempotencyKey: string, expectedTurnId?: string) => Promise<CiAutofixRunDto>;
  readAgentHistory: (taskId: string, before?: string, after?: string) => Promise<AgentHistoryPageDto>;
  readAgentPendingApprovals: (taskId: string, turnId: string) => Promise<AgentPendingApprovalDto[]>;
  listTaskDiscussions: (query: DiscussionQuery) => Promise<TaskDiscussionDto[]>;
  openTaskDiscussion: (request: OpenDiscussionRequest) => Promise<TaskDiscussionDto>;
  askTaskDiscussion: (request: AskDiscussionRequest) => Promise<TaskDiscussionDto>;
  resolveTaskDiscussion: (request: ResolveDiscussionRequest) => Promise<TaskDiscussionDto>;
  retryTaskDiscussion: (request: RetryDiscussionRequest) => Promise<TaskDiscussionDto>;
  askTaskDiscussionComment: (request: AskCommentDiscussionRequest) => Promise<TaskDiscussionDto>;
  /** What the next private question about a pull request comment would share of the talk with the other agent. */
  commentTalk: (query: CommentTalkQuery) => Promise<TalkOfferDto>;
  draftTaskDiscussionReply: (request: DraftDiscussionReplyRequest) => Promise<string>;
  listLocalReviewComments: (query: LocalReviewQuery) => Promise<LocalReviewThreadDto[]>;
  createLocalReviewComment: (request: CreateLocalReviewRequest) => Promise<LocalReviewThreadDto>;
  replyLocalReviewComment: (request: ReplyLocalReviewRequest) => Promise<LocalReviewThreadDto>;
  resolveLocalReviewComment: (request: ResolveLocalReviewRequest) => Promise<LocalReviewThreadDto>;
  retryLocalReviewComment: (request: RetryLocalReviewRequest) => Promise<LocalReviewThreadDto>;
  startAgentTurn: (request: StartAgentTurnRequest) => Promise<AgentTurnDto>;
  /** Adds input to the running turn; the reply says whether it arrived, and UNKNOWN is never retried. */
  steerAgentTurn: (request: SteerAgentTurnRequest) => Promise<AgentInputDeliveryDto>;
  /** Queues a request behind the current turn; version-checked so it cannot race Complete. */
  queueAgentInput: (request: QueueAgentInputRequest) => Promise<AgentQueuedInputDto>;
  listAgentQueue: (taskId: string, workspaceId: string) => Promise<AgentQueuedInputDto[]>;
  /** Removes a waiting input, or records an uncertain one as abandoned. */
  removeAgentQueuedInput: (taskId: string, workspaceId: string, queuedInputId: string) => Promise<AgentQueuedInputDto>;
  editAgentQueuedInput: (taskId: string, workspaceId: string, queuedInputId: string) => Promise<AgentQueuedInputDraftDto>;
  steerAgentQueuedInput: (taskId: string, workspaceId: string, queuedInputId: string, turnId: string) => Promise<AgentInputDeliveryDto>;
  /** Starts the paused queue head on an idle task. */
  resumeAgentQueue: (taskId: string, workspaceId: string) => Promise<AgentTurnDto>;
  getAgentTurn: (turnId: string) => Promise<AgentTurnDto>;
  cancelAgentTurn: (turnId: string) => Promise<AgentTurnDto>;
  resolveAgentApproval: (
    approvalId: string,
    decision: AgentApprovalDecision,
    /** A question tool's answers, keyed by the question Claude asked. */
    answers?: Record<string, string>,
  ) => Promise<AgentApprovalDto>;
  completeAgentTask: (taskId: string, workspaceId: string, notes?: string) => Promise<AgentCompletionDto>;
  /** Retries immediate removal of a terminal task's verified clean checkout. */
  cleanupAgentTaskWorktree: (taskId: string, workspaceId: string) => Promise<AgentTaskDto>;
  /** Fails a task whose provider could not be shown quiet; its checkout is kept unless clean. */
  markAgentTaskFailed: (taskId: string, workspaceId: string, reason: string) => Promise<AgentTaskDto>;
  /** Stops the task's merge while it waits for its delay; it stays stopped. */
  cancelAgentAutoMerge: (taskId: string, workspaceId: string) => Promise<AgentTaskDto>;
  readReviewFixApproval: (taskId: string, workspaceId: string) => Promise<ReviewFixApprovalDto | null>;
  decideReviewFix: (taskId: string, workspaceId: string, requestId: string, approve: boolean) => Promise<void>;
  /** The replies Auto-Review fix holds for the user to check before they post. */
  readHeldReviewReplies: (taskId: string, workspaceId: string) => Promise<HeldReviewReplyDto[]>;
  /** Posts the held replies now instead of when their hold ends; returns those still held. */
  postHeldReviewReplies: (taskId: string, workspaceId: string) => Promise<HeldReviewReplyDto[]>;
  /** Keeps the held replies off the pull request; returns those still held. */
  keepHeldReviewReplies: (taskId: string, workspaceId: string) => Promise<HeldReviewReplyDto[]>;
  /** The answers to reviewers an agent prepared in the task; null once they were sent, given up or settled on the pull request. */
  readReviewAnswers: (taskId: string, workspaceId: string) => Promise<ReviewAnswersDto | null>;
  /** Pushes the commit the card showed and posts the replies on it, or first has the agent make the change the user picked. */
  sendReviewAnswers: (taskId: string, workspaceId: string, click: AnswersClickDto) => Promise<SentAnswersDto>;
  /** Sends none of them; the commits stay in the task. */
  keepReviewAnswers: (taskId: string, workspaceId: string) => Promise<void>;
  /** Tells the agent what to change about the answer to one comment; the card comes back once it is ready. */
  changeReviewAnswer: (taskId: string, workspaceId: string, commentId: number, said: string) => Promise<void>;
  /** Stops the agent that prepares them; the comments wait until the user starts it again. */
  stopReviewAnswers: (taskId: string, workspaceId: string) => Promise<void>;
  /** Has the agent go on after a stop, a failed test, or a push by someone else. */
  againReviewAnswers: (taskId: string, workspaceId: string) => Promise<void>;
  getAgentRuntimeStopImpact: (taskId: string, workspaceId: string) => Promise<AgentRuntimeStopImpactDto>;
  /** Stops only this task's provider runtime; the generation is the one the user confirmed. */
  stopAgentRuntime: (taskId: string, workspaceId: string, generation: string) => Promise<AgentTaskDto>;
  /**
   * Opens the native picker. Electron main reads the files: pictures go with the message, and any other file waits for the task's folder, with
   * a line in `text` that names it. Refused as a whole when a picture was picked and the model takes none.
   */
  pickAgentDraftAttachments: (imagesAccepted: boolean) => Promise<{ images: AgentDraftAttachmentDto[]; text: string; pageIds: string[] }>;
  /** Reads a native clipboard image only when the user pastes into the composer. */
  pasteAgentDraftAttachments: (pictures: PastedPicture[]) => Promise<AgentDraftAttachmentDto[]>;
  discardAgentDraftAttachments: (attachmentIds: string[]) => Promise<void>;
  /** The same for a running task, whose folder takes the files at once. */
  pickAgentAttachments: (taskId: string, workspaceId: string, imagesAccepted: boolean) => Promise<{ attachments: AgentAttachmentDto[]; text: string }>;
  pasteAgentAttachments: (taskId: string, workspaceId: string, pictures: PastedPicture[]) => Promise<AgentAttachmentDto[]>;
  /** The picture a page attached, uploaded to this task with the line saying where it came from; null when none waits. */
  /** Moves drafts to a task: the pictures as its attachments, and a copy of any other file in its folder, which its line in the text names. */
  attachAgentDrafts: (taskId: string, workspaceId: string, files: AddedFile[]) => Promise<{ attachments: AgentAttachmentDto[]; text: string }>;
  attachPagePicture: (taskId: string, workspaceId: string) => Promise<{ attachments: AgentAttachmentDto[]; line: string } | null>;
  attachPagePictureDraft: () => Promise<{ attachments: AgentDraftAttachmentDto[]; line: string } | null>;
  /** Holds a web page still for picking: a picture up to 3 screens tall, sized in the page's CSS pixels. */
  holdInAppPicture: (tabId: string) => Promise<{ picture: string; width: number; height: number; screen: number }>;
  /** Crops the held picture to an area (null: its first screen) and keeps it for the task it goes to. */
  pictureInAppArea: (tabId: string, area: { x: number; y: number; width: number; height: number } | null) => Promise<{ name: string; bytes: number }>;
  dropInAppPicture: () => Promise<void>;
  /** The page text a web page attached, for this task's message: the text itself when short, else a line naming the file it went to; then its links. */
  attachPageText: (taskId: string, workspaceId: string) => Promise<{ text: string } | null>;
  /** The same for a new task's first message; a long page waits as a draft until the task exists. */
  attachPageTextDraft: () => Promise<{ text: string; pageId?: string } | null>;
  discardPageTextDrafts: (pageIds: string[]) => Promise<void>;
  /** Reads a web page's text and links and keeps them for the task they go to; refused for sign-in pages and PDFs. */
  readInAppPageText: (tabId: string) => Promise<{ name: string; characters: number }>;
  readAgentAttachment: (taskId: string, workspaceId: string, attachmentId: string) => Promise<AgentAttachmentBytesDto>;
  removeAgentAttachment: (taskId: string, workspaceId: string, attachmentId: string) => Promise<void>;
  findPullRequestTask: (workspaceId: string, repo: string, number: number) => Promise<PullRequestTaskLink | null>;
  /** Someone else's PR needs confirmedOtherAuthor, which the user gives in the start dialog. A launch starts a new task on that
   * provider, model and effort instead of the development defaults, as far as `level` goes by itself; an existing task is returned as it is. */
  assignPullRequestAgent: (workspaceId: string, repo: string, number: number, confirmedOtherAuthor: boolean,
    launch?: { laneId: string; model: string; effort: string | null; level?: AutomationLevel }) => Promise<PullRequestTaskLink>;
  /** The private reviews of a pull request, including ended reviews. */
  listAgentReviews: (workspaceId: string, repo: string, number: number) => Promise<AgentReviewDto[]>;
  /** All private reviews in this workspace, including ended reviews, or null reviews when nothing changed since the read whose etag the caller passed. */
  listAgentReviewsIfChanged: (workspaceId: string, etag: string | null) => Promise<{ etag: string | null; reviews: AgentReviewDto[] | null }>;
  /** The open Agent review of a pull request, or null when it has none. */
  findAgentReview: (workspaceId: string, repo: string, number: number) => Promise<AgentReviewDto | null>;
  /**
   * Starts a private review, or returns the open one: one review per workspace and pull request. `commits` are the
   * consecutive commits, oldest first, the first run covers; omitted for the whole pull request. `focus` is the user's own words on what to look at.
   */
  startAgentReview: (workspaceId: string, repo: string, number: number, commits?: string[], configuration?: ReviewModelSelection, focus?: string) => Promise<AgentReviewDto>;
  prepareReviewWorktree: (workspaceId: string, repo: string, number: number) => Promise<AgentReviewDto>;
  findTaskAgentReview: (workspaceId: string, taskId: string) => Promise<AgentReviewDto | null>;
  startTaskAgentReview: (workspaceId: string, taskId: string) => Promise<AgentReviewDto>;
  getAgentReview: (reviewId: string) => Promise<AgentReviewDto>;
  stopAgentReview: (reviewId: string) => Promise<AgentReviewDto>;
  getAgentReviewRuntimeStopImpact: (reviewId: string) => Promise<AgentRuntimeStopImpactDto>;
  /** Verifies only this review's retained runtime, keeping its conversation and worktree. */
  stopAgentReviewRuntime: (reviewId: string, generation: string) => Promise<AgentReviewDto>;
  resumeAgentReview: (reviewId: string) => Promise<AgentReviewDto>;
  /** Refreshes the pull request now and follows its head; `focus` is the user's own words on what the next run should check. */
  updateAgentReview: (reviewId: string, focus?: string) => Promise<AgentReviewDto>;
  configureAgentReview: (reviewId: string, expectedVersion: number, laneId: string, model: string, effort: string | null, serviceTier: string | null) => Promise<AgentReviewDto>;
  /** Regenerates the change intention and commit explanations at the latest committed head. */
  /** Completes the task, closes the review, then cleans the worktree. */
  endAgentReview: (reviewId: string) => Promise<AgentReviewDto>;
  /** Private discussions of the review's answers and pull request comments. */
  listReviewDiscussions: (reviewId: string) => Promise<TaskDiscussionDto[]>;
  openReviewDiscussion: (reviewId: string, request: Omit<OpenDiscussionRequest, keyof DiscussionQuery>) => Promise<TaskDiscussionDto>;
  askReviewDiscussion: (reviewId: string, discussionId: string, question: string, files?: AddedFile[]) => Promise<TaskDiscussionDto>;
  /** Asks the review's agent about one comment of the review's own pull request; a blank question asks for the summary. */
  askReviewCommentThread: (reviewId: string, key: string, question: string, shared?: string[], files?: AddedFile[]) => Promise<TaskDiscussionDto>;
  resolveReviewDiscussion: (reviewId: string, discussionId: string, resolved: boolean, expectedVersion: number) => Promise<TaskDiscussionDto>;
  retryReviewDiscussion: (reviewId: string, discussionId: string, messageId: string) => Promise<TaskDiscussionDto>;
  /** Drafts a reply in the reviewer's voice; nothing is posted. */
  draftReviewCommentReply: (reviewId: string, discussionId: string) => Promise<string>;
  /** Every file of the host's working copy, or of a review's reviewed revision once its working copy is gone. */
  readWorktreeChanges: (host: CodeHostRef, request: WorktreeChangesRequest) => Promise<WorktreeChangesDto>;
  listCodeFiles: (host: CodeHostRef) => Promise<ReviewCodeFilesDto>;
  readCodeFile: (host: CodeHostRef, path: string, expectedRevision?: string) => Promise<ReviewCodeFileDto>;
  /** Test runs of the host's task, newest first; a review's include its agent's mirrored runs. */
  listCodeRuns: (host: CodeHostRef) => Promise<LocalRunDto[]>;
  /** Runs a test class, or one method, from its source path; a refused preflight returns why instead of a run. */
  stopCodeRun: (host: CodeHostRef, runId: string) => Promise<LocalRunDto>;
  readCodeRunOutput: (host: CodeHostRef, runId: string, after: number) => Promise<LocalRunOutputDto>;
  /** Writes an editable file of the working copy only if it still has the hash the edit started from. */
  /** Attaches to the host's login shell in its working copy, starting one if none is alive; replays its recent output. */
  openCodeTerminal: (host: CodeHostRef, cols: number, rows: number) => Promise<{ terminalId: string; scrollback: string }>;
  /** Runs this lane's own sign-in command in a one-shot login shell; it exits when the sign-in ends. */
  openProviderSignIn: (laneId: string, cols: number, rows: number) => Promise<{ terminalId: string; scrollback: string }>;
  /** Runs Google's Antigravity CLI installer in that lane's one-shot login shell; cancelProviderSignIn stops it. */
  openProviderInstall: (laneId: string, cols: number, rows: number) => Promise<{ terminalId: string; scrollback: string }>;
  cancelProviderSignIn: (laneId: string) => Promise<void>;
  writeReviewTerminal: (terminalId: string, data: string) => void;
  resizeReviewTerminal: (terminalId: string, cols: number, rows: number) => void;
  onReviewTerminalEvent: (listener: (event: { terminalId: string; data: string } | { terminalId: string; exitCode: number }) => void) => () => void;
  /** A private question on the whole review or one finding; it queues visibly while the agent is busy. The key makes a retry the same question. */
  /** Asks the dev agent about one private comment, on the user's own pull request only. Its answer joins the comment's talk. */
  askFindingDeveloper: (reviewId: string, findingId: string, targetRevision: number, message: string, idempotencyKey: string, files?: AddedFile[]) => Promise<AgentReviewDto>;
  askAgentReview: (
    reviewId: string,
    findingId: string | null,
    targetRevision: number,
    message: string,
    idempotencyKey: string,
    files?: AddedFile[],
  ) => Promise<AgentReviewDto>;
  /** A free-form message to the review agent: a turn, a steer into the running turn it names, or the queue. */
  messageAgentReview: (
    reviewId: string,
    message: string,
    delivery: 'TURN' | 'STEER' | 'QUEUE',
    idempotencyKey: string,
    turnId?: string,
    files?: AddedFile[],
  ) => Promise<AgentReviewDto>;
  /** Starts the next message of a queue that paused after a turn did not succeed. */
  resumeAgentReviewQueue: (reviewId: string) => Promise<AgentReviewDto>;
  removeAgentReviewQueued: (reviewId: string, queuedInputId: string) => Promise<AgentReviewDto>;
  steerAgentReviewQueued: (reviewId: string, queuedInputId: string, turnId: string) => Promise<AgentReviewDto>;
  resolveAgentReviewFinding: (
    reviewId: string,
    findingId: string,
    expectedVersion: number,
    reason: string,
    remember: boolean,
  ) => Promise<AgentReviewDto>;
  reopenAgentReviewFinding: (reviewId: string, findingId: string, expectedVersion: number) => Promise<AgentReviewDto>;
  /** Makes a point the latest round set aside a comment (keep), or drops it. */
  takeAgentReviewAside: (reviewId: string, runId: string, candidate: number, keep: boolean) => Promise<AgentReviewDto>;
  readAgentReviewHistory: (reviewId: string, taskId: string, before?: string, after?: string) => Promise<AgentHistoryPageDto>;
  /** Up to 100 review task events after a sequence number, in order. */
  readAgentReviewEvents: (reviewId: string, after: number) => Promise<AgentEventEnvelope[]>;
  readAgentReviewApprovals: (reviewId: string, taskId: string, turnId: string) => Promise<AgentPendingApprovalDto[]>;
  resolveAgentReviewApproval: (
    reviewId: string,
    approvalId: string,
    decision: AgentApprovalDecision,
    /** A question tool's answers, keyed by the question Claude asked. */
    answers?: Record<string, string>,
  ) => Promise<AgentApprovalDto>;
  /** Streams the review task's events; the returned function stops the subscription. */
  subscribeAgentReview: (
    reviewId: string,
    after: number,
    listener: (message: AgentStreamMessage) => void,
    statusOnly?: boolean,
  ) => Promise<() => void>;

  /** The user's local pending review for one pull request; it exists without any agent review. */
  getReviewDraft: (repo: string, number: number, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  checkReviewDraftDelivery: (repo: string, number: number, expectedVersion: number, expectedDraftId: string, restoreMissing: boolean,
    moveToHead?: string, route?: PullRequestRoute) => Promise<{ draft: ReviewDraftDto; canRestore: boolean; moveToHead?: string | null }>;
  addReviewDraftComment: (
    repo: string,
    number: number,
    expectedVersion: number,
    comment: Omit<InlineReviewCommentDto, 'startSide'> & { expectedDraftId?: string },
    route?: PullRequestRoute,
  ) => Promise<ReviewDraftDto>;
  addReviewDraftFinding: (
    repo: string,
    number: number,
    expectedVersion: number,
    reviewId: string,
    findingId: string,
    route?: PullRequestRoute,
  ) => Promise<ReviewDraftDto>;
  editReviewDraftComment: (
    repo: string,
    number: number,
    expectedVersion: number,
    itemId: string,
    body: string,
    included: boolean,
    route?: PullRequestRoute,
  ) => Promise<ReviewDraftDto>;
  removeReviewDraftComment: (repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  /** Returns an uncertain comment to pending after the user confirms it is absent on the provider; does not publish it. */
  confirmReviewDraftCommentNotPosted: (repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  /** Records an uncertain comment as posted after the user finds it on the provider; it is never sent again. */
  confirmReviewDraftCommentPosted: (repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  /** Settles review text whose send has an unknown outcome: posted clears it like a successful send, not posted unlocks it. Never publishes. */
  confirmReviewDraftReview: (repo: string, number: number, expectedVersion: number, posted: boolean, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  saveReviewDraft: (repo: string, number: number, expectedVersion: number, body: string, event: ReviewEvent, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  /** Publishes one previewed comment at its saved commit; the backend validates the payload first. */
  publishReviewDraftComment: (repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  submitReviewDraft: (repo: string, number: number, expectedVersion: number, body: string, event: ReviewEvent, headSha: string, route?: PullRequestRoute) => Promise<ReviewDraftDto>;
  /** Why each pending comment cannot be sent right now; an eligible one is absent. */

  /** Streams one task's events; the returned function stops the subscription. */
  subscribeAgentTask: (
    taskId: string,
    after: number,
    listener: (message: AgentStreamMessage) => void,
    statusOnly?: boolean,
  ) => Promise<() => void>;
};

type WorkspaceIssueMetadataDto = {
  assignees: string[];
  labels: string[];
};
