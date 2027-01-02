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
// First: a window onto a Cloud host sets its own data folder before anything reads it.
import { chooseWork, clientBackend, clientHost, clientLink as clientLinkHelper, firstStart, guardClientCalls, isClient, signInServer, workRuns } from './clientMode';
import { fetchPart, listParts, needsPart, onPartProgress, PART_NAMES, removePart, settleParts } from './parts';
import { stopPlainPictures } from './plainPictures';
import { backendFetch, backendJson, backendJsonIfChanged, sharedRead } from './backendJson';
import { BackendHttpError } from './backendHttpError';
import type { JiraLocation } from './jira/contracts';
import { registerJiraIpc } from '@shifting/jira/main';
import {
  parseTeamActivity, parseTeamContributors, parseTeamCreateInput, parseTeamDirectory, parseTeamInput, parseTeamMemberInput, parseTeamQuery, parseTeams, teamAccountId, teamId, teamMemberId,
} from './teams/contracts';
import type { TeamDirectory } from './teams/types';
import { parseUnifiedWorkItem, parseWorkItemContextLink, type Publication, parseConcludedEpics, parseEpicDraftReply, parseEpicJoin, parseEpicRecord, type EpicDraftMessage, parseWorkItem, type CreateWorkItem, type WorkItemDecision, parseGoalItem, parseList, type GoalItemKind, type CloseRule,
  parseWorkDraftReply, type WorkDraftRequest } from './workitems/contracts';
import { parsePullMessages } from './pulls/messages';
import type { BackportQuestion } from './pulls/earlyBackports';
import { parseNextTaskReply, parsePullStep, parsePullSteps, parseTaskSteps, parseWaitingSteps, type StepAnswer, type StepBridge } from './pulls/steps';
import { app, BrowserWindow, clipboard, dialog, globalShortcut, ipcMain, Menu, nativeImage, nativeTheme, Notification, powerMonitor, screen, session, shell, systemPreferences } from 'electron';
import fs from 'node:fs';
import { execFile, execFileSync } from 'node:child_process';
import os from 'node:os';
import { spawn as spawnPty } from 'node-pty';
import { IdeViews } from './ideViews';
import { avatarCacheHeaders } from './githubAvatars';
import { AppUpdater } from './updates/AppUpdater';
import { appPage, registerAppPage } from './appPage';
import { markDownloaded } from './browserDownloads';
import { ArtifactView, LessonMaterials } from './artifactView';
import { Diagrams } from './diagrams';
import { parseArtifactPage, parseArtifactRows, parseArtifactView, parseBrief, parseBriefRules, type BriefRulesDto, type BriefSubject } from './artifacts/contracts';
import { guideQuery, guideRecall, guideRequest, parseGuideLibrary, parseGuideView, type GuideRecall, type GuideRequest, type GuideSubject } from './pulls/guide/contracts';
import { cachedAvatar, repositoryAvatar, siteLogo } from './repositoryAvatars';
import { ARTIFACT_NOTICE, REMINDER_NOTICE, reminderNotice } from './notices/contracts';
import { NoticeHost } from './notices/host';
import { mcpAuthorizationUrl, mcpLaneId, mcpServerId, parseMcpLanes, parseMcpServers } from './settings/mcpContracts';
import { host } from './webAddress';
import { parseRepositoryIds, parseSourceLimits, parseSourceTasks } from './settings/sourceLimits';
import {
  parseSlackCards, parseSlackGroupChannels, parseSlackGroupSettings, slackGroupChange, parseSlackPolished, parseSlackTicketCreated, parseSlackTicketDraft,
  parseSlackView, slackAgentChoice, slackCard, slackFaces, slackId, slackReply, slackSend, slackTeam, slackTicketRequest, slackTs,
} from './settings/slackContracts';
import { AGY_INSTALL_COMMAND } from './settings/model';
import { isAssistantShortcut, isNextTaskShortcut, isStarredShortcut, isUsedLastShortcut } from './assistantShortcut';
import { APP_NAVIGATION_SHORTCUTS, type AppNavigationTarget } from './appNavigation';
import { registerGoogleIpc } from '@shifting/google/main';
import { GitHubLink, RemoteInvites, registerRemoteIpc, type RemoteOperation } from '@shifting/remote/main';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { CloudHostWindows } from './cloudHostWindow';
import { HostStatus } from './hostStatus';
import { pageTeam } from './browserGroups';
import { conversationAddress, fillSlackBox, SlackGroupReader, type ReadingPlan, type SlackRequest } from './slackGroup';
import { BrowserTabs, browserPreferences, limitBrowserPermissions, pictureLine, refusePageCalls, registerBrowserTabIpc, textLine, titleBySite, turnOnPasskeys, userActivation } from './browserTabs';
import { TaskBrowserHost } from './taskBrowser/host';
import type { BrowserRequests } from './taskBrowser/contracts';
import { openInOtherBrowser, openOutside, otherBrowsers } from './otherBrowsers';
import { registerFocusBreakBackground } from './focusBreakBackground';
import { registerResourceIpc, shortOnMemory } from './resources/ipc';
import { randomUUID } from 'node:crypto';
import path from 'node:path';
import { notificationBody, notificationTitle, notificationVersion, parsePrNotificationState, pendingPrNotifications, type PrNotificationState } from './prNotifications';
import { attentionUpdate, type SentAttention } from './attentionUpdates';
import {
  parseAgentApproval,
  parseAgentAttachment,
  parseAgentCompletion,
  parseCiAutofixRun,
  parseAgentInputDelivery,
  parseAgentProviderStatuses,
  parseAgentQueue,
  parseAgentQueuedInput,
  parseAgentQueuedInputDraft,
  parseAgentRuleDefinition,
  parseAgentRuleRuns,
  parseRuleTallies,
  parseAgentRules,
  parseAgentRuntimeStopImpact,
  parseAgentSkillInput,
  parseAgentSkills,
  parseAgentTask,
  parseHeldReviewReplies,
  parseReviewAnswers,
  parseReviewFixApproval,
  parseSentAnswers,
  parsePullRequestTaskLink,
  parseAgentTaskActivity,
  parseAgentTaskChanges,
  parseAgentTaskStartStop,
  parseAgentTaskStartup,
  parseAgentTasks,
  parseAgentTurn,
  parseDevelopmentAutomation,
  parseModelSettings,
  parseProviderUsage,
  parseTokenUsage,
  parseUsageAccounts,
} from './agents/contracts';
import { parseDiscussionReplyDraft, parseTalkOffer, parseTaskDiscussion, parseTaskDiscussions, type AskCommentDiscussionRequest, type AskDiscussionRequest, type CommentTalkQuery, type DiscussionQuery, type DraftDiscussionReplyRequest, type OpenDiscussionRequest, type ResolveDiscussionRequest, type RetryDiscussionRequest } from './agents/discussions/contracts';
import { parseLocalReviewThread, parseLocalReviewThreads, type CreateLocalReviewRequest, type LocalReviewQuery, type ReplyLocalReviewRequest, type ResolveLocalReviewRequest, type RetryLocalReviewRequest } from './pulls/local-review/contracts';
import { parseAgentEventSequence, parseAgentHistoryPage, parseAgentPendingApprovals } from './agents/events';
import {
  parseContextBuildView,
  parseContextSpecCheck,
  parseContextSpecChecks,
  parseContextSpecCheckStarted,
  parseContextSpecModules,
  parseContextSpecSources,
  parseDismissContextSpecFindingRequest,
  parseSpecCheckDirectory,
  parseStartContextSpecCheckRequest,
} from './repository-context/contracts';
import {
  parseDailyCap, parseDailyLearning, parseFoldId, parseMemoryFoldStarted, parseMemoryGuidesRead, parseMemoryHarvestStarted, parseMemoryId, parseMemoryPage, parseMemoryPullQuery, parseMemoryPulls,
  parseMemorySwitches, parseMemoryText, parseMemoryTitle, parseMemoryVersion, parseOutcomeHide, parseStartMemoryHarvestRequest, parseStartMemoryRunRequest,
} from './memory/contracts';
import { parseMarkReplayRequest, parseReplay, parseReplayId, parseReplays, parseStartReplayRequest } from './memory/replays';
import {
  parseAgentReview,
  parseAgentReviews,
  parseReviewDraft,
  type ReviewModelSelection,
} from './pulls/agent-review/contracts';
import { parseWorktreeChanges, codeHostKey, parseCodeHost, parseLocalRun, parseLocalRunOutput, parseLocalRuns, parseReviewCodeFile, parseReviewCodeFiles } from './pulls/code-tests/contracts';
import { AgentSubscriptions } from './agents/subscriptions';
import { parseRunningTasks, restartWouldInterrupt, runningTaskQueries } from './agents/runningTaskModel';
import { CodeTerminals, parseTerminalLaunch, terminalEnvironment } from './terminals';
import { Dictation } from './dictation/dictation';
import { HelperClient, type HelperReply } from './companion/HelperClient';
import { startChat } from './chat/chatMain';
import { registerSharedWork, type ShareRequest, type WorkProgress } from './chat/sharedWork';
import { joinCode } from './chat/model';
import { isLidClosedMode, parseLidClosedStatus } from './settings/lidClosedModel';
import { CompanionHost, hardwareModel, type MacFacts } from './companion/CompanionHost';
import { PairingApprovalPrompt } from './companion/PairingApprovalPrompt';
import { registerCompanionIpc } from './companion/ipc';
import { StarredPages, registerStarredPagesIpc } from './starredPages';
import { MAX_ATTACHMENT_BYTES, pastedPicture } from './agents/clipboardImage';
import { readPicked, savedName, type PickedFile } from './agents/imageFiles';
import { fenced, linksBlock, uploadLine, type PageLink } from './agents/pageBlocks';
import type {
  AppPreferencesDto,
  AppThemeDto,
  AutomationLevel,
  AgentApprovalDecision,
  LidClosedStatus,
  AgentAttachmentDto,
  AgentDraftAttachmentDto,
  AddedFile,
  AnswersClickDto,
  CherryPickExecutionRequest,
  CherryPickPreviewRequest,
  CherryPickPullRequestPreviewRequest,
  CommitHistoryRefDto,
  CommitHistorySourceDto,
  CreateAgentTaskRequest,
  McpServerInput,
  GitHubCodeSnippetRequest,
  HostingServerDto,
  IssueAttentionRead,
  LinkedWorkChoice,
  OpeningState,
  QueueAgentInputRequest,
  PrAttentionRead,
  PullRequestDto,
  PullRequestRoute,
  ReviewReplyRoute,
  RecentDraftRequest,
  IssueFilter,
  RecentFilterQuery,
  RecentTouchRequest,
  ReminderDto,
  RepositoryIssueSnapshotDto,
  RepositorySearchResultDto,
  SourceLimitDto,
  StartAgentTurnRequest,
  SteerAgentTurnRequest,
  WatchRepositoryCommand,
  WatchRepositoryTopology,
  WindowState,
  WorkspaceDto,
  PastedPicture,
} from './types';
import {
  backendBase,
  BACKEND_LOG,
  killBackend,
  restartBackend,
  setBackendUrl,
  spawnBackend,
  startFailure,
  stopBackend,
  waitForBackendReady,
} from './backendProcess';
import { keepLastStart, lastStart } from './lastStart';
import { ClientLink, linkKey } from './clientLink';
import { backendUrl, sessionToken } from './backendSession';
import { refuseLaunchOptions } from './launchOptions';
import { clockArguments, readMacClock } from './macClock';

// A window onto a Cloud host answers the calls it can't make with why, before main or a plugin registers one.
guardClientCalls(ipcMain);
// Each registered document gets its own bridge. Browser tabs may report sign-ins and the search shortcut.
refusePageCalls(ipcMain);

declare const __SHIFTING_PASSKEY_KEYCHAIN_GROUP__: string;

// The app can outlive the terminal that launched it; a closed logging pipe
// must not crash the main process when Electron reports an IPC rejection.
const ignoreOutputError = (): void => undefined;
process.stdout.on('error', ignoreOutputError);
process.stderr.on('error', ignoreOutputError);
if (app.isPackaged) refuseLaunchOptions(process.argv, (title, message) => dialog.showErrorBox(title, message));

app.setName('Shifting');
app.commandLine.appendSwitch('js-flags', '--max-old-space-size=1024');
// Chromium sizes each session's HTTP cache from free disk space, and the GitHub browser's grew past a gigabyte; this caps every session.
app.commandLine.appendSwitch('disk-cache-size', String(512 * 1024 * 1024));

let mainWindow: BrowserWindow | null = null;
let resourceIpc: { stop(): Promise<void> } | null = null;
let prNotificationState: PrNotificationState | null = null;
let prNotificationTimer: ReturnType<typeof setInterval> | undefined;
let backendRecoveryTimer: ReturnType<typeof setTimeout> | undefined;
let backendServicesStarted = false;
// The window is there from the start; what needs the app's pages in it waits until the work is.
let startupComplete = false;
let opening: Pick<OpeningState, 'ready' | 'failure'> = { ready: false, failure: null };
/** This version, on its first start after an update. */
let updatedTo: string | null = null;
// Work on this Mac waiting for its engine, which downloads before Shifting starts again with it.
let gettingReady = false;
let quitting = false;
let pollingPrNotifications = false;
let repollPrNotifications = false;
let prNotificationGeneration = 0;
let prMonitorMutations = 0;
let nativePrNotificationsDisabled = false;
let pendingPrNotification: { repo: string; number: number; workspaceId?: string; accountId?: number } | null = null;
let pendingCompanionTask: { workspaceId: string; taskId: string } | null = null;
let sentAttention: SentAttention = new Map();
/** The last poll: its etag, and the etag its rows first came with, which is the one a page holds them by. */
let polledAttention: { etag: string | null; rowsEtag: string | null; prs: PullRequestDto[] } | null = null;
const inFlightPrNotifications = new Map<number, Notification>();
// Keep the latest delivered notification alive for its click without blocking the next update to that PR.
const deliveredPrNotifications = new Map<number, Notification>();

function notificationState(): PrNotificationState {
  if (prNotificationState === null) {
    try {
      prNotificationState = parsePrNotificationState(JSON.parse(fs.readFileSync(path.join(app.getPath('userData'), 'pr-notifications.json'), 'utf8')));
    }
    catch {
      prNotificationState = { handled: {}, delivered: {} };
    }
    // ponytail: the first delivered alert saves when asks began alerting; until then each start moves it, and asks that came while the
    // app was closed wait in Needs attention.
    prNotificationState.asksSince ??= Date.now();
  }
  return prNotificationState;
}

function saveNotificationState(): void {
  const file = path.join(app.getPath('userData'), 'pr-notifications.json');
  try {
    fs.writeFileSync(`${file}.tmp`, JSON.stringify(notificationState()));
    fs.renameSync(`${file}.tmp`, file);
  }
  catch (error) {
    console.warn('Unable to save PR notification state', error);
  }
}

function disableNativePrNotifications(error: unknown): void {
  if (nativePrNotificationsDisabled) return;
  // Platform support does not imply permission: unsigned macOS builds also pass isSupported().
  nativePrNotificationsDisabled = true;
  console.warn('Native PR notifications paused until restart; PR updates remain available in Shifting. '
    + 'On macOS, use a signed build and allow notifications in System Settings.', error);
}

async function pollPrNotifications(): Promise<void> {
  if (pollingPrNotifications || prMonitorMutations > 0) {
    repollPrNotifications = true;
    return;
  }
  pollingPrNotifications = true;
  repollPrNotifications = false;
  const generation = prNotificationGeneration;
  try {
    const read = await backendJsonIfChanged<PullRequestDto[]>(`${backendBase()}/prs/attention`, polledAttention?.etag ?? null);
    if (generation !== prNotificationGeneration || prMonitorMutations > 0) return;
    if (read.changed) {
      const next = attentionUpdate(read.value, sentAttention);
      // A restarted backend moves the etag alone, and the page's rows stay current.
      polledAttention = { etag: read.etag, rowsEtag: next.update === null ? polledAttention?.rowsEtag ?? read.etag : read.etag, prs: read.value };
      sentAttention = next.sent;
      if (next.update !== null) mainWindow?.webContents.send('prs:attention-updated', { ...next.update, etag: read.etag });
    }
    if (polledAttention === null) return;
    const prs = polledAttention.prs;
    const state = notificationState();
    if (nativePrNotificationsDisabled || !Notification.isSupported()) return;
    for (const item of pendingPrNotifications(prs, state, Date.now())) {
      if (nativePrNotificationsDisabled) break;
      const pr = item.pr;
      if (pr === null || inFlightPrNotifications.has(pr.id)) continue;
      const version = notificationVersion(item, state.handled[item.key]);
      let notification: Notification;
      try {
        notification = new Notification({
          title: notificationTitle(item),
          body: notificationBody(item),
        });
      }
      catch (error) {
        disableNativePrNotifications(error);
        break;
      }
      inFlightPrNotifications.set(pr.id, notification);
      const release = () => {
        if (inFlightPrNotifications.get(pr.id) === notification) inFlightPrNotifications.delete(pr.id);
        if (deliveredPrNotifications.get(pr.id) === notification) deliveredPrNotifications.delete(pr.id);
      };
      notification.on('click', () => {
        release();
        pendingPrNotification = { repo: item.repo, number: item.number, ...(item.workspaceId === null ? {} : { workspaceId: item.workspaceId }),
          ...(item.accountId == null ? {} : { accountId: item.accountId }) };
        void revealWindow().then(() => {
          mainWindow?.webContents.focus();
          mainWindow?.webContents.send('prs:notification-open');
        }).catch(error => console.warn('Unable to open PR notification', error));
      });
      notification.on('show', () => {
        if (inFlightPrNotifications.get(pr.id) !== notification) return;
        inFlightPrNotifications.delete(pr.id);
        if (generation !== prNotificationGeneration || prMonitorMutations > 0
          || pendingPrNotifications([pr], state, Date.now()).length === 0) {
          notification.close();
          return;
        }
        deliveredPrNotifications.get(pr.id)?.close();
        deliveredPrNotifications.set(pr.id, notification);
        state.delivered[item.key] = version;
        saveNotificationState();
      });
      notification.on('failed', (_event, error) => {
        release();
        disableNativePrNotifications(error);
      });
      notification.on('close', release);
      try {
        notification.show();
      }
      catch (error) {
        release();
        disableNativePrNotifications(error);
      }
    }
  }
  catch { /* Keep the last delivery marks while the sidecar or GitHub account is unavailable. */ }
  finally {
    pollingPrNotifications = false;
    if (repollPrNotifications) void pollPrNotifications();
  }
}

const MAX_DRAFT_ATTACHMENTS = 8;
const draftAttachments = new Map<string, AgentDraftAttachmentDto>();
/** Up to this many characters a page's text goes in the message itself; longer, it is a file the agent reads in parts. */
const MESSAGE_TEXT_LIMIT = 8_000;
const PAGE_FOLDER = '.shifting-pages';
/** Files and long page text for a task that doesn't exist yet, sent with its first message. */
const draftFiles = new Map<string, { name: string; bytes: Buffer }>();
const MAX_DRAFT_FILES = 8;
/** What one request may carry beside its images; the backend takes 121 MB in all. */
const MAX_DRAFT_FILE_BYTES = 40 * 1024 * 1024;

/** A page in a message: its line, with its text in a fence longer than any it holds or with the file the text went to, then the links it shows. */
function pageMessage(page: { title: string; url: string; text: string; links: PageLink[] }, file?: { path: string; bytes: number }): string {
  const text = file === undefined ? `${textLine(page)}\n${fenced(page.text)}` : textLine(page, file);
  return page.links.length === 0 ? text : `${text}\n\n${linksBlock(page)}`;
}

function retainDraftImages(images: Omit<AgentDraftAttachmentDto, 'id'>[]): AgentDraftAttachmentDto[] {
  if (draftAttachments.size + images.length > MAX_DRAFT_ATTACHMENTS) throw new Error('Attach up to 8 images');
  const drafts = images.map((image) => ({ ...image, id: randomUUID() }));
  for (const draft of drafts) draftAttachments.set(draft.id, draft);
  return drafts;
}

const pastedPictures = (pictures: PastedPicture[]) => pictures.map(picture => pastedPicture(picture, bytes => nativeImage.createFromBuffer(bytes)));

/** Keeps a file for a new task. Its folder is empty, so the file keeps its name there unless another one waiting has it. */
function retainDraftFile(name: string, bytes: Buffer): { id: string; path: string; bytes: number } {
  const waiting = [...draftFiles.values()];
  if (waiting.length >= MAX_DRAFT_FILES) throw new Error(`Attach up to ${MAX_DRAFT_FILES} files`);
  if (waiting.reduce((sum, file) => sum + file.bytes.length, bytes.length) > MAX_DRAFT_FILE_BYTES) throw new Error('The files for one task can hold 40 MB together');
  const { name: stem, ext } = path.parse(name);
  let free = name;
  for (let copy = 2; waiting.some(file => file.name === free); copy++) free = `${stem}-${copy}${ext}`;
  const id = randomUUID();
  draftFiles.set(id, { name: free, bytes });
  return { id, path: `${PAGE_FOLDER}/${free}`, bytes: bytes.length };
}

/** Saves a file in a task's folder, where its message names it. */
const saveTaskFile = (taskId: string, workspaceId: string, name: string, mediaType: string, body: Uint8Array): Promise<{ path: string; bytes: number }> =>
  // A window onto a Cloud host passes on only a few headers, and this is the one for a name.
  backendJson(taskUrl(taskId, '/pages', { workspaceId }), { method: 'POST', headers: { 'Content-Type': mediaType, 'X-Attachment-Name': name }, body: new Uint8Array(body) });

async function pickFiles(imagesAccepted: boolean, imagesLeft = () => MAX_DRAFT_ATTACHMENTS): Promise<{ images: Omit<AgentDraftAttachmentDto, 'id'>[]; files: PickedFile[] }> {
  if (mainWindow === null) return { images: [], files: [] };
  const { filePaths } = await dialog.showOpenDialog(mainWindow, { title: 'Add files or photos', properties: ['openFile', 'multiSelections'] });
  const picked = await readPicked(filePaths, imagesLeft());
  if (!imagesAccepted && picked.images.length > 0) throw new Error('This model can\'t read pictures, so nothing was added. Pick a model that can.');
  return picked;
}

async function uploadAgentImage(taskId: string, workspaceId: string, name: string, mediaType: string, bytes: Uint8Array): Promise<AgentAttachmentDto> {
  if (bytes.length > MAX_ATTACHMENT_BYTES) throw new Error(`${name} is larger than 10 MiB`);
  return parseAgentAttachment(await backendJson(taskUrl(taskId, '/attachments', { workspaceId }), {
    method: 'POST',
    headers: {
      'Content-Type': mediaType,
      'X-Attachment-Name': encodeURIComponent(name),
    },
    body: new Uint8Array(bytes),
  }));
}

let heldNotices: { etag: string | null; value: unknown } | null = null;
const reminderUrl = (id: unknown, action?: 'done' | 'snooze'): string => {
  if (typeof id !== 'string' || !/^[\w-]{1,100}$/.test(id)) throw new Error('Invalid reminder');
  return `${backendBase()}/api/calendar/reminders/${id}${action === undefined ? '' : `/${action}`}`;
};
const appNotices = new NoticeHost(() => mainWindow,
  async () => {
    const read = await backendJsonIfChanged<unknown>(`${backendBase()}/agent/notices`, heldNotices?.etag ?? null);
    if (read.changed) heldNotices = { etag: read.etag, value: read.value };
    const held = heldNotices?.value;
    if (!Array.isArray(held)) return held;
    return [...held, ...(await backendJson<ReminderDto[]>(`${backendBase()}/api/calendar/reminders/ringing`)).map(reminderNotice)];
  },
  async notice => {
    if (notice.kind === 'REMINDER') {
      // ponytail: the day the alarm rang, which is the reminder's own day unless its alarm went off before midnight.
      const rang = new Date(notice.occurredAt);
      mainWindow?.webContents.send('calendar:open-day',
        `${rang.getFullYear()}-${String(rang.getMonth() + 1).padStart(2, '0')}-${String(rang.getDate()).padStart(2, '0')}`);
      mainWindow?.webContents.focus();
      return;
    }
    const artifact = notice.id.startsWith(ARTIFACT_NOTICE);
    if (artifact) parseArtifactView(await backendJson(workspaceUrl(notice.workspaceId, `/artifacts/${encodeURIComponent(notice.taskId)}`)));
    else if (notice.reviewId !== null) {
      const review = parseAgentReview(await backendJson(`${backendBase()}/api/agent-review/${encodeURIComponent(notice.reviewId)}`));
      if (review.id !== notice.reviewId || review.workspaceId !== notice.workspaceId || review.task.id !== notice.taskId) throw new Error('This review no longer matches the notice.');
    }
    else await backendJson(`${backendBase()}/agent/tasks/${encodeURIComponent(notice.taskId)}?workspaceId=${encodeURIComponent(notice.workspaceId)}`);
    mainWindow?.webContents.send('notices:open-task', { taskId: notice.taskId, workspaceId: notice.workspaceId, turnId: notice.turnId, reviewId: notice.reviewId,
      workItemId: notice.workItemId ?? null, artifact });
    mainWindow?.webContents.focus();
  }, async (id, whole) => {
    // A reminder leaves once it is done or snoozed; the backend's list never had it.
    if (id.startsWith(REMINDER_NOTICE)) return;
    await backendJson(`${backendBase()}/agent/notices/cleared`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ id, whole }) });
  }, revealWindow, (id, action) => backendJson(reminderUrl(id, action), jsonInit('POST', {})).then(() => undefined));
const ideViews = new IdeViews(() => mainWindow, sender => codeTerminals.hasLive(sender), () => appNotices.raise());
const appUpdater = new AppUpdater(() => mainWindow, async () => {
  // A Cloud host keeps working when this Mac restarts. Only the local backend stops with the app.
  const tasks = workRuns === 'mac' ? parseRunningTasks(await backendJson(`${backendBase()}/agent/tasks/running`)) : [];
  return tasks.some(restartWouldInterrupt) || codeTerminals.hasLive() || chatFeed.sendingStill;
}, async () => {
  stopDesktopServices();
  // Drafts are written on every edit; flush their storage before closing any editor or renderer.
  mainWindow?.webContents.session.flushStorageData();
  ideViews.flushStorage();
  await stopBackend();
  ideViews.dispose();
});
const lessonMaterials = new LessonMaterials(() => mainWindow, () => appNotices.raise());
const artifactView = new ArtifactView(() => mainWindow,
  target => backendJson(workspaceUrl(target.workspaceId, `/artifacts/${encodeURIComponent(target.artifactId)}/pages/${encodeURIComponent(target.pageId)}`))
    .then(parseArtifactPage), () => appNotices.raise());
const diagrams = new Diagrams(() => appPage('diagram.html'));
const browserTabs = new BrowserTabs(() => mainWindow, () => path.join(app.getPath('userData'), 'browser-tabs.json'), () => appNotices.raise(), shortOnMemory);
const taskBrowser = new TaskBrowserHost({
  window: () => mainWindow,
  raiseNotices: () => appNotices.raise(),
  backendPort: () => backendUrl ? new URL(backendUrl).port : '',
  requests: (after, signal) => backendJson<BrowserRequests>(`${backendBase()}/api/task-browser/requests?after=${after}`,
    { signal: AbortSignal.any([signal, AbortSignal.timeout(35_000)]) }),
  answer: (id, result) => backendJson(`${backendBase()}/api/task-browser/requests/${encodeURIComponent(id)}`, jsonPost({ result })),
});
// Slack pages are read here; what they hold goes to the backend, which decides what reaches Home.
const slackGroup = new SlackGroupReader({
  plan: () => backendJson<ReadingPlan>(`${backendBase()}/api/slack/group/reading`),
  events: async (team, userId, events) => {
    await backendJson(`${backendBase()}/api/slack/group/events`, jsonPost({ team, userId, events }));
    // Home reads its Slack cards again now, so a message shows within about a second of being sent.
    mainWindow?.webContents.send('slack:cards-changed');
  },
  checked: async team => { await backendJson(`${backendBase()}/api/slack/group/checked`, jsonPost({ team })); },
  workspaces: async workspaces => { await backendJson(`${backendBase()}/api/slack/group/workspaces`, jsonPost({ workspaces })); },
  requests: after => backendJson<{ version: number; requests: SlackRequest[] }>(`${backendBase()}/api/slack/group/requests?after=${after}`),
  answer: async (id, answer) => { await backendJson(`${backendBase()}/api/slack/group/requests/${encodeURIComponent(id)}`, jsonPost(answer)); },
}, () => path.join(app.getPath('userData'), 'slack-group-reads.json'));
browserTabs.watchLivePages((contents, groupId, setIcon) => slackGroup.watch(contents, groupId, setIcon));

function jsonPost(body: unknown): RequestInit {
  return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) };
}
let pendingWindow: Promise<void> | null = null;

if (!app.requestSingleInstanceLock()) {
  app.quit();
}
else {
  app.on('second-instance', () => {
    if (!mainWindow || mainWindow.isDestroyed()) return;
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.focus();
  });
}

// Links clicked in other apps, once Shifting is the default browser. One that launches Shifting waits for its window.
const pendingLinks: string[] = [];
const remoteInvites = new RemoteInvites();
const gitHubLink = new GitHubLink();
app.on('open-url', (event, url) => {
  event.preventDefault();
  // An invite to a Remote server, or where to sign in to one, or what a sign-in handed back: the page that waits for it takes it, or its settings page.
  if (remoteInvites.open(url)) {
    void showRemoteInvite();
    return;
  }
  // GitHub said who this person is, in the browser the chat page opened for that; the page goes on by itself.
  if (gitHubLink.open(url)) {
    void revealWindow();
    return;
  }
  const code = /^shifting:/i.test(url) ? joinCode(url) : null;
  if (code !== null) openChat(`join/${code}`);
  if (!/^https?:\/\//i.test(url)) return;
  pendingLinks.push(url);
  void openPendingLinks();
});

// ponytail: a pull request link that launches Shifting can reach the page before it listens; then nothing opens.
async function openPendingLinks(): Promise<void> {
  if (!startupComplete || pendingLinks.length === 0) return;
  await ensureWindow();
  if (!mainWindow || mainWindow.isDestroyed() || pendingLinks.length === 0) return;
  for (const url of pendingLinks.splice(0)) {
    try { browserTabs.open(url); }
    catch (error) { console.warn('Unable to open a link from another app', error); }
  }
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

/** The window comes forward and shows it; one still loading asks for the invite once it's ready. */
async function showRemoteInvite(): Promise<void> {
  await ensureWindow();
  if (!mainWindow || mainWindow.isDestroyed()) return;
  mainWindow.webContents.send('remote:invite');
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

function iconPath(): string | null {
  const roots = [
    path.join(__dirname, '..', '..', '..', 'build'),
    path.join(__dirname, '..', '..', 'build'),
    path.join(process.cwd(), 'build'),
    path.join(app.getAppPath(), 'build'),
  ];
  return roots.map(root => path.join(root, 'icon.icns')).find(fs.existsSync) ?? null;
}

function configureApplication(): void {
  // Touch ID passkeys need a keychain group that only a release's provisioning profile grants; development builds have none.
  if (process.platform === 'darwin' && typeof __SHIFTING_PASSKEY_KEYCHAIN_GROUP__ === 'string' && __SHIFTING_PASSKEY_KEYCHAIN_GROUP__) {
    try { turnOnPasskeys(__SHIFTING_PASSKEY_KEYCHAIN_GROUP__); }
    catch (error) { console.warn('Unable to turn on passkeys', error); }
  }
  const icon = iconPath();
  if (process.platform === 'darwin' && app.dock && icon) {
    const image = nativeImage.createFromPath(icon);
    if (!image.isEmpty()) app.dock.setIcon(image);
  }
  const about: Electron.AboutPanelOptionsOptions = {
    applicationName: 'Shifting',
    applicationVersion: app.getVersion(),
    copyright: '© 2026 Shifting Labs — Apache License 2.0',
    website: 'https://github.com/shifting-labs/shifting',
  };
  if (icon) about.iconPath = icon;
  app.setAboutPanelOptions(about);
  if (process.platform === 'darwin') {
    const navigate = (target: AppNavigationTarget) => {
      if (!mainWindow || mainWindow.isDestroyed()) return;
      mainWindow.webContents.focus();
      mainWindow.webContents.send('app:navigate', target);
    };
    const navigationItems = APP_NAVIGATION_SHORTCUTS.map(shortcut => ({
      id: shortcut.page,
      label: shortcut.label,
      accelerator: shortcut.accelerator,
      click: () => navigate(shortcut.page),
    }));
    Menu.setApplicationMenu(Menu.buildFromTemplate([
      {
        label: 'Shifting',
        submenu: [
          { role: 'about' },
          { type: 'separator' },
          ...navigationItems.filter(item => item.id === 'settings'),
          { type: 'separator' },
          { role: 'services' },
          { type: 'separator' },
          // ⌘H belongs to Home; Hide remains available from this menu.
          { role: 'hide', accelerator: '' },
          { role: 'hideOthers' },
          { role: 'unhide' },
          { type: 'separator' },
          { role: 'quit' },
        ],
      },
      { role: 'editMenu' },
      { role: 'viewMenu' },
      { label: 'Go', submenu: [
        ...navigationItems.filter(item => item.id !== 'settings'),
        ...[1, 2, 3, 4, 5, 6, 7, 8, 9].map(place => ({
          label: `Place ${place}`, accelerator: `Command+${place}`, visible: false, acceleratorWorksWhenHidden: true, click: () => navigate(place),
        })),
        { label: 'Switch task', accelerator: 'Control+Command+T', visible: false, acceleratorWorksWhenHidden: true, click: () => navigate('switch-task') },
        { label: 'Reopen closed page', accelerator: 'Shift+Command+T', visible: false, acceleratorWorksWhenHidden: true, click: () => browserTabs.reopenClosed() },
        { label: 'History', accelerator: 'Command+Y', visible: false, acceleratorWorksWhenHidden: true, click: () => browserTabs.openHistory() },
        { label: 'Bookmarks', accelerator: 'Alt+Command+B', visible: false, acceleratorWorksWhenHidden: true, click: () => browserTabs.openBookmarks() },
        { label: 'New private page', accelerator: 'Shift+Command+P', visible: false, acceleratorWorksWhenHidden: true, click: () => browserTabs.newPrivatePage() },
      ] },
      { role: 'windowMenu', submenu: [
        // ⌘M opens My work. Keep Minimize available from Window.
        { role: 'minimize', accelerator: '' },
        { role: 'zoom' },
        { type: 'separator' },
        { role: 'front' },
      ] },
      { role: 'help', submenu: [{ label: 'Keyboard shortcuts', click: () => navigate('shortcuts') }] },
    ]));
  }
  else {
    // Linux has no menu of its own: Electron's default File, Edit and View bar would sit above the app.
    Menu.setApplicationMenu(null);
  }
}

function normalizeDevServerUrl(value: string): string {
  const url = new URL(value);
  if (url.hostname === 'localhost') url.hostname = '127.0.0.1';
  return url.toString();
}

function requestBrowser(url: string): void {
  if (!/^https?:/i.test(url) || !mainWindow || mainWindow.isDestroyed()) return;
  try { browserTabs.open(url); }
  catch (error) { console.warn('Unable to open browser page', error); }
}

function windowBackground(): string {
  return nativeTheme.shouldUseDarkColors ? '#09090b' : '#fffefc';
}

function setTheme(theme: AppThemeDto | undefined): void {
  nativeTheme.themeSource = theme === 'DARK' ? 'dark' : theme === 'LIGHT' ? 'light' : 'system';
}

function applyAppearance(preferences: AppPreferencesDto): AppPreferencesDto {
  setTheme(preferences.theme);
  // The next start's window opens in it, before the backend can say.
  keepLastStart({ theme: preferences.theme });
  return preferences;
}

function openPopup(url: string, partition: string): void {
  if (!/^https?:/i.test(url)) return;
  const popup = new BrowserWindow({
    width: 1100,
    height: 760,
    backgroundColor: windowBackground(),
    webPreferences: browserPreferences(partition),
  });
  limitBrowserPermissions(popup.webContents.session);
  titleBySite(popup);
  const activated = userActivation(popup.webContents);
  popup.webContents.setWindowOpenHandler(({ url: nested }) => {
    if (activated()) openPopup(nested, partition);
    return { action: 'deny' };
  });
  void popup.loadURL(url);
}

async function revealWindow(): Promise<void> {
  await ensureWindow();
  if (!mainWindow || mainWindow.isDestroyed() || quitting) return;
  if (mainWindow.isMinimized()) mainWindow.restore();
  if (process.platform === 'darwin') app.focus({ steal: true });
  mainWindow.show();
  mainWindow.focus();
}

async function openAssistantAnywhere(): Promise<void> {
  const front = mainWindow !== null && !mainWindow.isDestroyed() && mainWindow.isFocused();
  if (!front) await revealWindow();
  mainWindow?.webContents.focus();
  // From another app it only puts the caret in the bar, even when the bar was left open there.
  mainWindow?.webContents.send('assistant:toggle', !front);
}

/** The window, for what shows something in it: nothing yet while the work starts. */
function ensureWindow(): Promise<void> {
  return startupComplete ? openWindow() : Promise.resolve();
}

function openWindow(): Promise<void> {
  if (quitting) return Promise.resolve();
  if (mainWindow && !mainWindow.isDestroyed()) return Promise.resolve();
  pendingWindow ??= createWindow().finally(() => { pendingWindow = null; });
  return pendingWindow;
}

async function createWindow(): Promise<void> {
  readMacClock();
  const { width, height } = screen.getPrimaryDisplay().workAreaSize;
  const window = mainWindow = new BrowserWindow({
    // It comes up with its first frame, not blank before it.
    show: false,
    width: Math.min(1600, width),
    height: Math.min(1000, height),
    minWidth: 1000,
    minHeight: 620,
    backgroundColor: windowBackground(),
    // A Mac's window hides its title bar and the page draws its buttons; Linux keeps the desktop's title bar and its buttons.
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'default',
    vibrancy: process.platform === 'darwin' ? 'sidebar' : undefined,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      // A window onto a Cloud host tells its pages whose window it is; a client, that it joins your account itself.
      additionalArguments: [...clockArguments(), ...clientHost !== null ? ['--shifting-client', `--shifting-client-host=${encodeURIComponent(JSON.stringify(clientHost))}`]
        : [...workRuns === 'host' ? ['--shifting-client', '--shifting-client-link'] : [], firstStart && !gettingReady ? '--shifting-first-start' : `--shifting-work-runs=${workRuns ?? 'mac'}`,
          ...signInServer === null ? [] : [`--shifting-sign-in=${signInServer}`],
          ...gettingReady ? ['--shifting-getting-ready'] : [], ...updatedTo === null ? [] : [`--shifting-updated-to=${updatedTo}`]]],
    },
    ...(clientHost === null ? {} : { title: clientHost.name }),
  });
  let shown = false;
  const show = () => {
    if (!shown && !window.isDestroyed()) window.show();
    shown = true;
  };
  window.once('ready-to-show', show);
  // Its name, not the page's, names a Cloud host's window in the Window menu and Mission Control.
  if (clientHost !== null) mainWindow.on('page-title-updated', event => event.preventDefault());
  if (process.platform === 'darwin') mainWindow.setWindowButtonVisibility(false);
  const refreshIdeVisibility = () => ideViews.refreshVisibility();
  mainWindow.on('show', refreshIdeVisibility);
  mainWindow.on('hide', refreshIdeVisibility);
  mainWindow.on('minimize', refreshIdeVisibility);
  mainWindow.on('restore', refreshIdeVisibility);
  mainWindow.on('hide', () => taskBrowser.pause());
  mainWindow.on('minimize', () => taskBrowser.pause());
  mainWindow.webContents.on('render-process-gone', () => taskBrowser.releaseWindow());
  const forgetDrafts = () => {
    draftAttachments.clear();
    draftFiles.clear();
  };
  mainWindow.webContents.on('dom-ready', forgetDrafts);
  mainWindow.webContents.on('dom-ready', () => lessonMaterials.releaseWindow());
  mainWindow.on('closed', () => {
    appNotices.releaseWindow();
    forgetDrafts();
    browserTabs.releaseWindow();
    ideViews.releaseWindow();
    artifactView.releaseWindow();
    lessonMaterials.releaseWindow();
    taskBrowser.releaseWindow();
    mainWindow = null;
  });
  const sendWindowState = () => mainWindow?.webContents.send('window:state', windowState());
  // The page draws the window buttons, but in full screen macOS brings its own down with the menu bar when the pointer reaches the top.
  const fullScreen = (on: boolean) => () => {
    if (process.platform === 'darwin') mainWindow?.setWindowButtonVisibility(on);
    sendWindowState();
  };
  mainWindow.on('enter-full-screen', fullScreen(true));
  mainWindow.on('leave-full-screen', fullScreen(false));
  // The window's own focus, not the page's: typing in a web page beside the app keeps the window in front.
  mainWindow.on('focus', sendWindowState);
  mainWindow.on('blur', sendWindowState);
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    requestBrowser(url);
    return { action: 'deny' };
  });
  const address = MAIN_WINDOW_VITE_DEV_SERVER_URL ? normalizeDevServerUrl(MAIN_WINDOW_VITE_DEV_SERVER_URL) : appPage('index.html');
  registerAppPage(mainWindow.webContents, address, 'main', requestBrowser);
  mainWindow.webContents.on('did-start-navigation', navigation => {
    if (navigation.isMainFrame && !navigation.isSameDocument) taskBrowser.releaseWindow();
    browserTabs.rendererNavigated(navigation);
  });
  // With a page in front, its keys work from the toolbar too; ⌘W and ⌘R close and reload the page, not Shifting.
  mainWindow.webContents.on('before-input-event', (event, input) => { if (browserTabs.appKey(input)) event.preventDefault(); });
  mainWindow.on('swipe', (_event, direction) => browserTabs.swipe(direction));
  mainWindow.webContents.on('found-in-page', (_event, result) => {
    mainWindow?.webContents.send('find:result', {
      activeMatchOrdinal: result.activeMatchOrdinal,
      matches: result.matches,
    });
  });

  await mainWindow.loadURL(address);
  if (window.isDestroyed()) return;
  // A page that drew nothing still gets its window.
  show();
  appNotices.attach(window);
}

/** The session secret never leaves main; the renderer only ever sees parsed results. */
/** The backend URL for one agent task. `path` is appended verbatim; `query` becomes the search string. */
function workspaceUrl(id: string, path = ''): string {
  return `${backendBase()}/api/workspaces/${encodeURIComponent(id)}${path}`;
}

function taskUrl(taskId: string, path = '', query?: Record<string, string>): string {
  const base = `${backendBase()}/agent/tasks/${encodeURIComponent(taskId)}${path}`;
  return query === undefined ? base : `${base}?${new URLSearchParams(query)}`;
}

function agentHeaders(): Record<string, string> {
  return { 'X-Shifting-Session': sessionToken() };
}

/** Always declares a JSON body, so a FormData or raw-bytes upload must build its own init. */
function jsonInit(method: string, body: unknown, headers: Record<string, string> = {}): RequestInit {
  return {
    method,
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify(body),
  };
}

/** A file that was added to words, which waits here as a draft until they go. */
function waitingFile({ id, title }: { id: string; title: string }): { name: string; bytes: Uint8Array } {
  const file = draftAttachments.get(id) ?? draftFiles.get(id);
  if (file === undefined) throw new Error(`${title} is no longer available. Add it again.`);
  return file;
}

/** A request with the files added to it, which wait here as drafts: what each is goes in `added`, and its bytes in `files`, in the same order. */
function withFiles(request: unknown, files: { id: string; title: string; message?: number }[] = [], headers: Record<string, string> = {}): RequestInit {
  if (files.length === 0) return jsonInit('POST', request, headers);
  const json = (value: unknown) => new Blob([JSON.stringify(value)], { type: 'application/json' });
  const body = new FormData();
  body.append('request', json(request));
  body.append('added', json(files.map(({ id, title, message }) => ({ message, title, picture: draftAttachments.get(id)?.mediaType ?? null }))));
  for (const { name, bytes } of files.map(waitingFile)) body.append('files', new Blob([new Uint8Array(bytes)]), savedName(name));
  return { method: 'POST', headers, body };
}

const reviewSubscriptions = new AgentSubscriptions(
  (reviewId, after, signal) => backendFetch(
    `${backendBase()}/api/agent-review/${encodeURIComponent(reviewId)}/stream`
      + `?${new URLSearchParams({ after: String(after) })}`,
    { headers: { Accept: 'text/event-stream' }, signal },
  ),
  'review:stream:message',
);

// An interactive login shell rebuilds the user's own PATH, which a Finder-launched app does not inherit.
// `-lc` keeps that PATH for a one-shot command, and the shell exits when the command does.
const codeTerminals = new CodeTerminals((launch, cols, rows) => spawnPty(
  os.userInfo().shell ?? '/bin/zsh',
  launch.command === undefined ? ['-l'] : ['-lc', launch.command],
  { name: 'xterm-256color', cwd: launch.workingDirectory, cols, rows, env: terminalEnvironment(process.env, launch.claudeConfigDirectory) },
));

const dictationHelper = app.isPackaged
  ? path.join(process.resourcesPath, 'dictation', 'shifting-dictate')
  : path.join(app.getAppPath(), 'vendor', 'dictation', 'shifting-dictate');
const dictation = new Dictation({
  // A development build without the macOS 26 SDK has no helper; dictation then reports it unavailable.
  helper: process.platform === 'darwin' && fs.existsSync(dictationHelper) ? dictationHelper : null,
  macos: () => process.getSystemVersion(),
  folder: path.join(app.getPath('userData'), 'dictation'),
  settingsFile: path.join(app.getPath('userData'), 'voice.json'),
  microphone: () => systemPreferences.getMediaAccessStatus('microphone'),
  askMicrophone: () => systemPreferences.askForMediaAccess('microphone'),
  broadcast: (channel, message) => {
    for (const window of BrowserWindow.getAllWindows()) {
      if (!window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send(channel, message);
    }
  },
});
dictation.clearRecordings();

const companionApp = !app.isPackaged && process.env.SHIFTING_COMPANION_HELPER_APP
  ? path.resolve(process.env.SHIFTING_COMPANION_HELPER_APP)
  : path.join(app.isPackaged ? process.resourcesPath : path.join(app.getAppPath(), 'vendor'), 'companion', 'ShiftingMacHelper.app');
const companionExecutable = path.join(companionApp, 'Contents', 'MacOS', 'ShiftingMacHelper');
function enabledCompanionHelper(): string | null {
  if (process.platform !== 'darwin' || !fs.existsSync(companionExecutable)) return null;
  try {
    const enabled = execFileSync('/usr/libexec/PlistBuddy', ['-c', 'Print :ShiftingCloudKitEnabled', path.join(companionApp, 'Contents', 'Info.plist')],
      { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 2000 }).trim();
    return enabled === 'YES' ? companionExecutable : null;
  }
  catch { return null; }
}
// A window onto a Cloud host leaves this Mac's helper to the Mac app, which forwards the window's calls through it.
const companionHelper = new HelperClient(isClient ? null : enabledCompanionHelper());

function saveLidClosedMode(mode: unknown): Promise<LidClosedStatus> {
  if (!isLidClosedMode(mode)) return Promise.reject(new Error('Invalid lid setting'));
  return backendJson(`${backendBase()}/api/lid-closed`, jsonInit('PUT', { mode })).then(parseLidClosedStatus);
}

// The small unsandboxed app named Shifting, so macOS titles its password sheet "Shifting"; the backend only sees the rule it leaves.
const sleepPermissionApp = path.join(app.isPackaged ? process.resourcesPath : path.join(app.getAppPath(), 'vendor'),
  'sleep-permission', 'Shifting Sleep.app', 'Contents', 'MacOS', 'shifting-sleep-permission');
// Its sibling reads other browsers' Keychain keys for the password import and asks for Touch ID or the Mac's password: the iPhone
// helper is sandboxed, and macOS never lets a sandboxed app read another app's Keychain item.
const passwordsApp = path.join(app.isPackaged ? process.resourcesPath : path.join(app.getAppPath(), 'vendor'),
  'passwords', 'Shifting Passwords.app', 'Contents', 'MacOS', 'shifting-passwords');
browserTabs.keyHelper = process.platform === 'darwin' && fs.existsSync(passwordsApp) ? passwordsApp : null;
// Sign-ins and commands in Shifting's terminals open web addresses through BROWSER, which they inherit from here; its script
// hands each one to this app as a page. Only the installed app claims web addresses, so the dev app leaves BROWSER alone.
const openLinkScript = app.isPackaged && process.platform === 'darwin' ? path.join(process.resourcesPath, 'open-link', 'shifting-open') : null;
if (openLinkScript !== null && fs.existsSync(openLinkScript)) process.env.BROWSER ??= openLinkScript;

async function askSleepPermission(action: 'allow' | 'remove', declined: string): Promise<void> {
  if (process.platform !== 'darwin' || !fs.existsSync(sleepPermissionApp)) throw new Error("This build can't ask for the permission.");
  // Past five minutes the sheet is closed with the app, and the answer is no.
  await new Promise<void>((resolve, reject) => execFile(sleepPermissionApp, [action, os.userInfo().username], { timeout: 5 * 60_000, killSignal: 'SIGKILL' },
    failure => failure === null ? resolve() : reject(new Error(declined))));
}
let macFacts: Promise<MacFacts> | null = null;
const companion = new CompanionHost({
  helper: companionHelper,
  backend: (suffix, body) => backendJson(`${backendBase()}/agent/companion${suffix}`, body === undefined ? undefined
    : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
  changed: value => {
    if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.webContents.isDestroyed()) mainWindow.webContents.send('companion:changed', value);
    void pairingApproval.update(value).catch(() => console.warn('Could not show iPhone approval. Use Settings → iPhone access.'));
  },
  // Read once per launch: the model doesn't change while Shifting runs.
  mac: () => macFacts ??= new Promise(resolve => execFile('/usr/sbin/system_profiler', ['SPHardwareDataType', '-json'], { timeout: 10_000 },
    (_failure, report) => resolve({ model: hardwareModel(String(report ?? '')), version: app.getVersion() }))),
  openTask: (workspaceId, taskId) => {
    pendingCompanionTask = { workspaceId, taskId };
    void ensureWindow().then(() => {
      app.focus({ steal: true });
      mainWindow?.show();
      mainWindow?.focus();
      mainWindow?.webContents.send('companion:open-task');
    }).catch(error => console.warn('Unable to open the task the iPhone asked for', error));
  },
  shareWork: request => void showRequested(request),
});
const pairingApproval = new PairingApprovalPrompt(async () => {
  await ensureWindow();
  return quitting ? null : mainWindow;
}, (invitationID, claimID) => companion.approve(invitationID, claimID));
companionHelper.onCloudChange = () => companion.cloudHint();
companionHelper.onLinkChange = () => companion.linkHint();
// A task host's own windows, each calling the host's backend through this Mac's helper.
const cloudHostWindows = new CloudHostWindows((operation, payload) => companionHelper.request(operation, payload));
companionHelper.onCallsChange = () => cloudHostWindows.hint();
// While the account's phones use its Cloud host, the host hears which of this Mac's tasks opened which pull request.
const hostStatus = new HostStatus({
  backend: path => backendJson(`${backendBase()}${path}`),
  serverStatus: async () => ((await remoteHelper('serverStatus')).server ?? null) as RemoteServerStatus | null,
  call: host => cloudHostWindows.backend(host),
});
// ponytail: looks every 10 s; a push from the companion's own status changes if a task's pull request should show sooner.
const hostStatusTimer = isClient ? undefined : setInterval(() => void hostStatus.tick().catch(() => undefined), 10_000).unref();

// A client of your account: its own link and forwarder, or why it has none; its first screen shows which.
let clientLink: ClientLink | null = null;
let clientLinkFailure: string | null = null;

/** This computer's name as its person set it: macOS keeps it apart from the network's host name. */
function computerName(): string {
  if (process.platform === 'darwin') {
    try { return execFileSync('/usr/sbin/scutil', ['--get', 'ComputerName'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 2000 }).trim(); }
    catch { /* the host name below */ }
  }
  return os.hostname().replace(/\.local$/, '');
}

/** A client's link, sealed with a key from this computer's key store, and its forwarder, which the app calls as its backend. */
async function startClientLink(helper: string | null): Promise<void> {
  if (helper === null) {
    clientLinkFailure = 'This build of Shifting has no link to your server.';
    return;
  }
  try {
    const key = linkKey(path.join(app.getPath('userData'), 'link-key'));
    if (key === null) {
      clientLinkFailure = process.platform === 'linux'
        ? 'Shifting keeps this computer’s keys in the secret service. Install GNOME Keyring or KWallet, then open Shifting again.'
        : 'Shifting can’t reach this computer’s key store. Open Shifting again once you’re signed in.';
      return;
    }
    clientLink = new ClientLink(helper, path.join(app.getPath('userData'), 'link'), key, () => void chatFeed.hint());
    setBackendUrl(await clientLink.forwarder.listen());
    void chatFeed.hint();
  }
  catch (error) {
    clientLinkFailure = `This computer’s keys don’t open: ${error instanceof Error ? error.message : String(error)}`;
  }
}

/** The helper that keeps this Mac's server connection: a client's own link, or else the iPhone connection helper. */
async function remoteHelper(operation: RemoteOperation, payload?: object): Promise<HelperReply> {
  if (workRuns === 'host') {
    if (!clientLink) throw new Error(clientLinkFailure ?? 'This computer’s link to your server isn’t running.');
    return clientLink.request(operation, payload);
  }
  const reply = await companionHelper.request(operation, payload);
  if (operation === 'configureServer' || operation === 'serverDeleteAccount') cloudHostWindows.close();
  else if (reply.server !== undefined || operation === 'serverStatus') {
    cloudHostWindows.update((reply.server ?? null) as RemoteServerStatus | null);
  }
  return reply;
}
function searchRepositories(query: string, limit: number): Promise<RepositorySearchResultDto[]> {
  return backendJson(`${backendBase()}/api/repository-search?${new URLSearchParams({ q: query, limit: String(limit) })}`);
}
/** Chat connects before the work it's about has started, which this waits for. */
const workStarted = Promise.withResolvers<void>();
const { feed: chatFeed, work: sharedWork, open: openChat } = startChat({ helper: remoteHelper, window: () => mainWindow, reveal: revealWindow, unsent: path.join(app.getPath('userData'), 'chat-unsent.json'),
  workspaces: () => workStarted.promise.then(() => backendJson<WorkspaceDto[]>(`${backendBase()}/api/workspaces`)), find: name => searchRepositories(name, 1),
  work: {
    kept: path.join(app.getPath('userData'), 'chat-work.json'),
    progress: async (source, since) => {
      await workStarted.promise;
      const query = since === undefined ? undefined : { since: String(since) };
      const url = source.kind === 'task' ? taskUrl(source.taskId, '/progress', query) : `${backendBase()}/api/agent-review/${encodeURIComponent(source.reviewId)}/progress?${new URLSearchParams(query)}`;
      return backendJson<WorkProgress>(url).catch((failure: unknown) => {
        if (failure instanceof BackendHttpError && failure.status === 404) return null;
        throw failure;
      });
    },
    activity: async (repository, number) => {
      await workStarted.promise;
      return backendJson(prUrl('/prs/stored/activity', repository, number));
    },
  } });
companionHelper.onChatChange = () => void chatFeed.hint();

/** The chat may only just connect, as when the Mac woke for this. */
// ponytail: a minute of tries; wait for the connection itself once that isn't enough.
async function showRequested(request: ShareRequest): Promise<void> {
  for (let left = 12; ; left--) {
    try {
      await sharedWork.share(request);
      return;
    }
    catch (failure) {
      if (left === 0) return console.warn('Unable to show in the chat what the iPhone started', failure);
    }
    await new Promise(resolve => setTimeout(resolve, 5_000));
  }
}

const agentSubscriptions = new AgentSubscriptions((taskId, after, signal) => backendFetch(
  taskUrl(taskId, '/stream')
    + `?${new URLSearchParams({ after: String(after) })}`,
  { headers: { Accept: 'text/event-stream' }, signal },
));

function refreshDashboardInBackground(): void {
  void Promise.resolve().then(() => backendJson(`${backendBase()}/api/settings/sync/trigger`, {
    method: 'POST',
    signal: AbortSignal.timeout(15 * 60_000),
  })).then(() => {
    if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.webContents.isDestroyed()) {
      mainWindow.webContents.send('pull-requests:synced');
    }
  }).catch(() => {});
}

function githubAccountChanged(): void {
  for (const window of BrowserWindow.getAllWindows()) {
    if (!window.isDestroyed() && !window.webContents.isDestroyed()) window.webContents.send('github:account-changed');
  }
}

/** The query parameter that names how a pull request is reached; none is the desktop sign-in. */
function routeQuery(route?: PullRequestRoute): Record<string, string> {
  if (route === undefined || route === '') return {};
  return typeof route === 'string' ? { workspaceId: route } : { accountId: String(route.accountId) };
}

function prUrl(pathname: string, repo: string, number: number, query: Record<string, string> = {}, route?: PullRequestRoute): string {
  return `${backendBase()}${pathname}?${new URLSearchParams({ repo, number: String(number), ...query, ...routeQuery(route) })}`;
}

function prDiffUrl(pathname: string, repo: string, number: number, baseSha?: string, headSha?: string, query: Record<string, string> = {}, route?: PullRequestRoute): string {
  return prUrl(pathname, repo, number, { ...(baseSha && headSha ? { base: baseSha, head: headSha } : {}), ...query }, route);
}


function windowState(): WindowState {
  return { fullScreen: mainWindow?.isFullScreen() ?? false, focused: mainWindow?.isFocused() ?? false };
}

function registerIpc(): void {
  registerCompanionIpc(ipcMain, () => mainWindow, companion);
  registerStarredPagesIpc(ipcMain, () => mainWindow, new StarredPages(() => path.join(app.getPath('userData'), 'starred-pages.json')));
  ipcMain.handle('window:state', () => windowState());
  ipcMain.handle('opening:state', (): OpeningState => ({ ...opening, busy: os.loadavg()[0] > os.cpus().length }));
  ipcMain.handle('opening:try-again', () => { void tryAgain(); });
  ipcMain.handle('opening:log', () => shell.openPath(BACKEND_LOG));
  ipcMain.handle('window:control', (_event, action: string) => {
    if (!mainWindow) return;
    if (action === 'close') mainWindow.close();
    if (action === 'minimize') mainWindow.minimize();
    if (action === 'zoom') mainWindow.setFullScreen(!mainWindow.isFullScreen());
  });
  ipcMain.handle('app:version', () => ({ version: app.getVersion() }));
  for (const action of ['read', 'install'] as const) {
    ipcMain.handle(`app:update-${action}`, event => {
      if (!mainWindow || event.sender !== mainWindow.webContents || event.senderFrame !== mainWindow.webContents.mainFrame) {
        throw new Error('Updates can only be started from Shifting.');
      }
      return action === 'read' ? appUpdater.read() : appUpdater.install();
    });
  }
  ipcMain.handle('find:start', (_event, text: string, options: Electron.FindInPageOptions, tabId?: string) => {
    if (tabId !== undefined) browserTabs.find(tabId, text, options);
    else mainWindow?.webContents.findInPage(text, options);
  });
  ipcMain.handle('find:stop', (_event, tabId?: string) => {
    if (tabId !== undefined) browserTabs.stopFind(tabId);
    else mainWindow?.webContents.stopFindInPage('clearSelection');
  });

  ipcMain.handle('agent:better-words', async (
    _event,
    text: string,
    repository?: string,
    workspaceId?: string,
  ) => {
    const response = await backendJson<{ text: string }>(
      `${backendBase()}/agent/better-words`,
      jsonInit('POST', { text, repository, workspaceId }),
    );
    return response.text;
  });

  ipcMain.handle('agent:comment-words', (_event, text: string, repository: string, number: number, workspaceId?: string) =>
    backendJson(`${backendBase()}/agent/comment-words`, jsonInit('POST', { text, repository, number, workspaceId })));

  // Cherry-pick endpoints sit behind the desktop session filter, and the token
  // stays here: the renderer never sees it, so a page in the embedded GitHub
  // view cannot reach them.
  ipcMain.handle('cherrypick:preview', (_event, request: CherryPickPreviewRequest) => {
    const { workspaceId, ...body } = request;
    return backendJson(workspaceUrl(workspaceId, `/cherry-pick/preview`), {
      ...jsonInit('POST', body),
      // A preview fetches the source remote in full; for a large repository
      // that outlasts the default request timeout.
      signal: AbortSignal.timeout(15 * 60_000),
    });
  });
  ipcMain.handle('cherrypick:preview-pull-request', (_event, request: CherryPickPullRequestPreviewRequest) => {
    const { workspaceId, ...body } = request;
    return backendJson(workspaceUrl(workspaceId, `/cherry-pick/preview-pull-request`), {
      ...jsonInit('POST', body),
      signal: AbortSignal.timeout(15 * 60_000),
    });
  });
  ipcMain.handle('agent:pr-task:find', async (_event, workspaceId: string, repo: string, number: number) => {
    const query = new URLSearchParams({ workspaceId, repo, number: String(number) });
    const value = await backendJson(`${backendBase()}/agent/pull-request-task?${query}`);
    return value === null ? null : parsePullRequestTaskLink(value);
  });
  ipcMain.handle('agent:pr-task:assign', async (_event, workspaceId: string, repo: string, number: number, confirmedOtherAuthor: boolean,
    launch?: { laneId: string; model: string; effort: string | null; level?: AutomationLevel }) =>
    parsePullRequestTaskLink(await backendJson(`${backendBase()}/agent/pull-request-task`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(15 * 60_000),
      body: JSON.stringify({ workspaceId, repo, number, confirmedOtherAuthor: confirmedOtherAuthor === true,
        ...(launch === undefined ? {} : { laneId: launch.laneId, model: launch.model, effort: launch.effort, automation: launch.level }) }),
    })));

  ipcMain.handle('agent:tasks:running', async (_event, pinned: unknown, pulls: unknown) => {
    const queries = runningTaskQueries(pinned, pulls);
    const results = await Promise.all(queries.map(query => backendJson(`${backendBase()}/agent/tasks/running${query}`).then(parseRunningTasks)));
    if (results.length === 1) return results[0];
    return [...new Map(results.flat().map(task => [task.id, task])).values()];
  });
  ipcMain.handle('agent:tasks:list', (_event, workspaceId: string, limit?: number) => {
    const query = new URLSearchParams({ workspaceId });
    if (limit !== undefined) query.set('limit', String(limit));
    return backendJson(`${backendBase()}/agent/tasks?${query}`)
      .then(parseAgentTasks);
  });
  ipcMain.handle('agent:tasks:start-options', (_event, ref: string) =>
    backendJson(`${backendBase()}/agent/tasks/start-options?ref=${encodeURIComponent(ref)}`, { headers: agentHeaders() }));
  ipcMain.handle('agent:tasks:create', async (_event, request: CreateAgentTaskRequest) => {
    const { draftAttachmentIds = [], draftPageIds = [], ...metadata } = request;
    if (draftAttachmentIds.length === 0 && draftPageIds.length === 0) {
      // The first turn may wait for the repository's browser sign-in, which the backend gives up on after 10 minutes.
      return parseAgentTask(await backendJson(`${backendBase()}/agent/tasks`,
        { ...jsonInit('POST', metadata), signal: AbortSignal.timeout(15 * 60_000) }));
    }
    if (draftAttachmentIds.length > MAX_DRAFT_ATTACHMENTS) throw new Error('Attach up to 8 images');
    const body = new FormData();
    body.append('request', new Blob([JSON.stringify(metadata)], { type: 'application/json' }));
    for (const id of draftAttachmentIds) {
      const draft = draftAttachments.get(id);
      if (draft === undefined) throw new Error('An image draft is no longer available. Add the image again.');
      body.append('images', new Blob([new Uint8Array(draft.bytes)], { type: draft.mediaType }), draft.name);
    }
    for (const id of draftPageIds) {
      const file = draftFiles.get(id);
      if (file === undefined) throw new Error('An attached file is no longer available. Add it again.');
      body.append('pages', new Blob([new Uint8Array(file.bytes)]), file.name);
    }
    return parseAgentTask(await backendJson(`${backendBase()}/agent/tasks`, {
      method: 'POST', body, signal: AbortSignal.timeout(15 * 60_000),
    }));
  });
  ipcMain.handle('agent:tasks:get', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '', { workspaceId }))
      .then((task) => parseAgentTask(task)));
  ipcMain.handle('agent:tasks:startup', (_event, taskId: string) =>
    backendJson(taskUrl(taskId, '/startup'))
      .then((progress) => parseAgentTaskStartup(progress)));
  ipcMain.handle('agent:tasks:startup:stop', (_event, taskId: string, idempotencyKey: string) =>
    backendJson(taskUrl(taskId, '/startup/stop'), jsonInit('POST', {}, { 'Idempotency-Key': idempotencyKey })).then(parseAgentTaskStartStop));
  ipcMain.handle('agent:task:defaults', (
    _event,
    taskId: string,
    workspaceId: string,
    expectedVersion: number,
    defaults: unknown,
  ) =>
    backendJson(taskUrl(taskId, '/defaults', { workspaceId }),
    jsonInit('PUT', { expectedVersion, defaults }))
      .then((task) => parseAgentTask(task)));
  ipcMain.handle('agent:tasks:changes', (_event, workspaceId: string, taskIds: string[]) =>
    backendJson(`${backendBase()}/agent/tasks/changes?${new URLSearchParams({ workspaceId, taskIds: taskIds.join(',') })}`)
      .then(parseAgentTaskChanges));
  ipcMain.handle('agent:tasks:kept-in', (_event, workspaceId: string, taskIds: string[]) =>
    backendJson(`${backendBase()}/agent/tasks/kept-in?${new URLSearchParams({ workspaceId, taskIds: taskIds.join(',') })}`));
  ipcMain.handle('agent:tasks:activity', (_event, workspaceId: string) =>
    backendJson(`${backendBase()}/agent/tasks/activity?${new URLSearchParams({ workspaceId })}`)
      .then(parseAgentTaskActivity));
  ipcMain.handle('agent:task:pull-requests', (_event, taskId: string, workspaceId: string, refresh?: boolean) =>
    backendJson(taskUrl(taskId, '/pull-requests')
      + `${refresh === true ? '/sync' : ''}?${new URLSearchParams({ workspaceId })}`,
    { method: refresh === true ? 'POST' : 'GET' }));
  ipcMain.handle('ci-autofix:list', (_event, limit: number) =>
    backendJson(`${backendBase()}/api/ci-autofix/runs?${new URLSearchParams({ limit: String(limit) })}`)
      .then((runs: unknown) => {
        if (!Array.isArray(runs)) throw new Error('ciRuns is not an array');
        return runs.map(parseCiAutofixRun);
      }));
  ipcMain.handle('ci-autofix:get', (_event, runId: string) =>
    backendJson(`${backendBase()}/api/ci-autofix/runs/${encodeURIComponent(runId)}`).then(parseCiAutofixRun));
  ipcMain.handle('ci-autofix:cancel', (_event, runId: string) =>
    backendJson(`${backendBase()}/api/ci-autofix/runs/${encodeURIComponent(runId)}/cancel`, { method: 'POST' }).then(parseCiAutofixRun));
  ipcMain.handle('ci-autofix:message', (_event, runId: string, message: string, idempotencyKey: string, expectedTurnId?: string) =>
    backendJson(`${backendBase()}/api/ci-autofix/runs/${encodeURIComponent(runId)}/messages`,
      jsonInit('POST', { message, expectedTurnId }, { 'Idempotency-Key': idempotencyKey })).then(parseCiAutofixRun));
  ipcMain.handle('agent:task:rename', (
    _event,
    taskId: string,
    workspaceId: string,
    expectedVersion: number,
    title: string,
  ) =>
    backendJson(taskUrl(taskId, '', { workspaceId }),
    jsonInit('PATCH', { expectedVersion, title }))
      .then((task) => parseAgentTask(task)));
  ipcMain.handle('agent:task:archive', (
    _event,
    taskId: string,
    workspaceId: string,
    expectedVersion: number,
    archived: boolean,
  ) =>
    backendJson(taskUrl(taskId, '', { workspaceId }),
    jsonInit('PATCH', { expectedVersion, archived }))
      .then((task) => parseAgentTask(task)));
  // Deleting removes the shells' working directory, so they go first.
  ipcMain.handle('agent:task:delete', (_event, taskId: string, workspaceId: string) => {
    taskBrowser.close(taskId);
    codeTerminals.close(`task:${taskId}`);
    return backendJson(taskUrl(taskId, '', { workspaceId }), { method: 'DELETE' });
  });
  ipcMain.handle('agent:history:read', async (_event, taskId: string, before?: string, after?: string) => {
    const query = new URLSearchParams();
    if (before !== undefined) query.set('before', before);
    if (after !== undefined) query.set('after', after);
    const page = await backendJson<unknown>(
      `${taskUrl(taskId, '/history')}?${query}`,
    );
    return parseAgentHistoryPage(page, taskId);
  });
  ipcMain.handle('agent:approvals:pending', async (_event, taskId: string, turnId: string) => {
    const approvals = await backendJson<unknown>(
      taskUrl(taskId, '/pending-approvals', { turnId }),
    );
    return parseAgentPendingApprovals(approvals, taskId, turnId);
  });
  const localReviewUrl = (taskId: string, workspaceId: string, suffix = ''): string =>
    taskUrl(taskId, `/local-review-comments${suffix}`, { workspaceId });
  const discussionUrl = (taskId: string, workspaceId: string, suffix = ''): string =>
    taskUrl(taskId, `/discussions${suffix}`, { workspaceId });
  ipcMain.handle('agent:discussions:list', async (_event, query: DiscussionQuery) =>
    parseTaskDiscussions(await backendJson(discussionUrl(query.taskId, query.workspaceId))));
  ipcMain.handle('agent:discussions:open', async (_event, request: OpenDiscussionRequest) => {
    const { taskId, workspaceId, files, ...body } = request;
    return parseTaskDiscussion(await backendJson(discussionUrl(taskId, workspaceId), withFiles(body, files)));
  });
  ipcMain.handle('agent:discussions:ask', async (_event, request: AskDiscussionRequest) => {
    const { taskId, workspaceId, discussionId, files, ...body } = request;
    return parseTaskDiscussion(await backendJson(discussionUrl(taskId, workspaceId, `/${encodeURIComponent(discussionId)}/messages`), withFiles(body, files)));
  });
  ipcMain.handle('agent:discussions:resolve', async (_event, request: ResolveDiscussionRequest) => {
    const { taskId, workspaceId, discussionId, ...body } = request;
    return parseTaskDiscussion(await backendJson(discussionUrl(taskId, workspaceId, `/${encodeURIComponent(discussionId)}`),
      jsonInit('PATCH', body)));
  });
  ipcMain.handle('agent:discussions:retry', async (_event, request: RetryDiscussionRequest) => {
    const { taskId, workspaceId, discussionId, messageId } = request;
    return parseTaskDiscussion(await backendJson(discussionUrl(taskId, workspaceId,
      `/${encodeURIComponent(discussionId)}/messages/${encodeURIComponent(messageId)}/retry`), jsonInit('POST', {})));
  });
  ipcMain.handle('agent:discussions:ask-comment', async (_event, request: AskCommentDiscussionRequest) => {
    const { taskId, workspaceId, files, ...body } = request;
    return parseTaskDiscussion(await backendJson(discussionUrl(taskId, workspaceId, '/comments'), withFiles(body, files)));
  });
  ipcMain.handle('agent:discussions:comment-talk', async (_event, query: CommentTalkQuery) => {
    const { taskId, ...asked } = query;
    const parameters = new URLSearchParams({ ...asked, number: String(asked.number), ...taskId === null ? {} : { taskId } });
    return parseTalkOffer(await backendJson(`${backendBase()}/agent/comment-talk?${parameters}`));
  });
  ipcMain.handle('agent:discussions:draft-reply', async (_event, request: DraftDiscussionReplyRequest) => {
    const { taskId, workspaceId, discussionId } = request;
    return parseDiscussionReplyDraft(await backendJson(discussionUrl(taskId, workspaceId, `/${encodeURIComponent(discussionId)}/reply-draft`),
      jsonInit('POST', {})));
  });
  ipcMain.handle('agent:local-review:list', async (_event, query: LocalReviewQuery) => {
    const url = 'taskId' in query ? localReviewUrl(query.taskId, query.workspaceId)
      : `${backendBase()}/agent/local-review-comments?${new URLSearchParams({
        repo: query.repo, number: String(query.number), ...(query.workspaceId === undefined ? {} : { workspaceId: query.workspaceId }),
      })}`;
    return parseLocalReviewThreads(await backendJson(url));
  });
  ipcMain.handle('agent:local-review:create', async (_event, request: CreateLocalReviewRequest) => {
    const { taskId, workspaceId, idempotencyKey, ...body } = request;
    return parseLocalReviewThread(await backendJson(localReviewUrl(taskId, workspaceId),
      jsonInit('POST', body, { 'Idempotency-Key': idempotencyKey })));
  });
  ipcMain.handle('agent:local-review:reply', async (_event, request: ReplyLocalReviewRequest) => {
    const { taskId, workspaceId, threadId, idempotencyKey, ...body } = request;
    return parseLocalReviewThread(await backendJson(localReviewUrl(taskId, workspaceId, `/${encodeURIComponent(threadId)}/messages`),
      jsonInit('POST', body, { 'Idempotency-Key': idempotencyKey })));
  });
  ipcMain.handle('agent:local-review:resolve', async (_event, request: ResolveLocalReviewRequest) => {
    const { taskId, workspaceId, threadId, idempotencyKey, ...body } = request;
    return parseLocalReviewThread(await backendJson(localReviewUrl(taskId, workspaceId, `/${encodeURIComponent(threadId)}`),
      jsonInit('PATCH', body, { 'Idempotency-Key': idempotencyKey })));
  });
  ipcMain.handle('agent:local-review:retry', async (_event, request: RetryLocalReviewRequest) => {
    const { taskId, workspaceId, threadId, messageId, ...body } = request;
    return parseLocalReviewThread(await backendJson(localReviewUrl(taskId, workspaceId,
      `/${encodeURIComponent(threadId)}/messages/${encodeURIComponent(messageId)}/retry`), jsonInit('POST', body)));
  });
  ipcMain.handle('agent:turns:start', (_event, request: StartAgentTurnRequest) =>
    backendJson(taskUrl(request.taskId, '/turns'), {
      ...jsonInit('POST', {
        message: request.message,
        typed: request.typed,
        expectedVersion: request.expectedTaskVersion,
        developmentAutomation: request.developmentAutomation,
        attachments: request.attachments ?? [],
      }, { 'Idempotency-Key': request.idempotencyKey }),
      // A turn may wait for the repository's browser sign-in, which the backend gives up on after 10 minutes.
      signal: AbortSignal.timeout(15 * 60_000),
    }).then((turn) => parseAgentTurn(turn)));
  ipcMain.handle('agent:turns:steer', (_event, request: SteerAgentTurnRequest) =>
    backendJson(`${backendBase()}/agent/turns/${encodeURIComponent(request.turnId)}/steer`,
      jsonInit('POST', { message: request.message, typed: request.typed, attachments: request.attachments ?? [] }, { 'Idempotency-Key': request.idempotencyKey }))
      .then((delivery) => parseAgentInputDelivery(delivery)));
  ipcMain.handle('agent:queue:add', (_event, request: QueueAgentInputRequest) =>
    backendJson(taskUrl(request.taskId, '/queue', { workspaceId: request.workspaceId }), jsonInit('POST', {
      message: request.message,
      typed: request.typed,
      attachments: request.attachments ?? [],
      expectedVersion: request.expectedVersion,
      developmentAutomation: request.developmentAutomation,
    }, { 'Idempotency-Key': request.idempotencyKey })).then((queued) => parseAgentQueuedInput(queued)));
  ipcMain.handle('agent:queue:list', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/queue', { workspaceId }))
      .then((queue) => parseAgentQueue(queue)));
  ipcMain.handle('agent:queue:remove', (_event, taskId: string, workspaceId: string, queuedInputId: string) =>
    backendJson(taskUrl(taskId, `/queue/${encodeURIComponent(queuedInputId)}`, { workspaceId }), { method: 'DELETE' })
      .then((queued) => parseAgentQueuedInput(queued)));
  ipcMain.handle('agent:queue:edit', (_event, taskId: string, workspaceId: string, queuedInputId: string) =>
    backendJson(taskUrl(taskId, `/queue/${encodeURIComponent(queuedInputId)}/edit`, { workspaceId }), { method: 'POST' })
      .then(parseAgentQueuedInputDraft));
  ipcMain.handle('agent:queue:resume', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/queue/resume', { workspaceId }), { method: 'POST' })
      .then((turn) => parseAgentTurn(turn)));
  ipcMain.handle('agent:queue:steer', (_event, taskId: string, workspaceId: string, queuedInputId: string, turnId: string) =>
    backendJson(taskUrl(taskId, `/queue/${encodeURIComponent(queuedInputId)}/steer`, { workspaceId, turnId }), { method: 'POST' })
      .then(parseAgentInputDelivery));
  ipcMain.handle('agent:attachments:pick-drafts', async (_event, imagesAccepted: boolean) => {
    const picked = await pickFiles(imagesAccepted, () => MAX_DRAFT_ATTACHMENTS - draftAttachments.size);
    const kept: { id: string; line: string }[] = [];
    try {
      for (const { name, title, bytes } of picked.files) {
        const file = retainDraftFile(name, bytes);
        kept.push({ id: file.id, line: uploadLine(title, file) });
      }
    }
    catch (failure) {
      // What was picked together is added together, or not at all.
      for (const { id } of kept) draftFiles.delete(id);
      throw failure;
    }
    return { images: retainDraftImages(picked.images), text: kept.map(each => each.line).join('\n\n'), pageIds: kept.map(each => each.id) };
  });
  ipcMain.handle('agent:attachments:paste-drafts', (_event, pictures: PastedPicture[]) => retainDraftImages(pastedPictures(pictures)));
  ipcMain.handle('agent:attachments:paste', (_event, taskId: string, workspaceId: string, pictures: PastedPicture[]) =>
    Promise.all(pastedPictures(pictures).map(({ name, mediaType, bytes }) => uploadAgentImage(taskId, workspaceId, name, mediaType, bytes))));
  // An older Cloud host answers 404: it can neither save nor apply a limit, so it has none. After any other failure nobody knows.
  const limitsOr = <T, N>(none: N, answer: Promise<T>): Promise<T | N> => answer.catch((failure: unknown) => {
    if (failure instanceof BackendHttpError && failure.status === 404) return none;
    throw failure;
  });
  const closedRepositories = (url: string) => limitsOr<string[], string[]>([], backendJson(url).then(parseRepositoryIds));
  // Asked before any of a page is kept in a task's folder, where its agent could read it.
  const requireOpenTo = async (workspaceId: string, address: string) => {
    const closed = await closedRepositories(`${backendBase()}/api/settings/source-limits/closed?${new URLSearchParams({ address })}`);
    if (closed.includes(workspaceId)) throw new Error(`Pages from ${host(address, true)} are not allowed in this repository.`);
  };
  // A picture a page attached waits in main for the composer of the task it went to; each is taken once.
  ipcMain.handle('agent:attachments:page', async (_event, taskId: string, workspaceId: string) => {
    const page = browserTabs.takePageAttachment('picture');
    if (page?.kind !== 'picture') return null;
    await requireOpenTo(workspaceId, page.url);
    return { attachments: [await uploadAgentImage(taskId, workspaceId, page.name, 'image/png', page.png)], line: pictureLine(page) };
  });
  ipcMain.handle('agent:attachments:page-drafts', () => {
    const page = browserTabs.takePageAttachment('picture');
    if (page?.kind !== 'picture') return null;
    return { attachments: retainDraftImages([{ name: page.name, mediaType: 'image/png', bytes: page.png }]), line: pictureLine(page) };
  });
  ipcMain.handle('agent:attachments:page-text', async (_event, taskId: string, workspaceId: string) => {
    const page = browserTabs.takePageAttachment('text');
    if (page?.kind !== 'text') return null;
    await requireOpenTo(workspaceId, page.url);
    if (page.text.length <= MESSAGE_TEXT_LIMIT) return { text: pageMessage(page) };
    return { text: pageMessage(page, await saveTaskFile(taskId, workspaceId, page.name, 'text/plain; charset=utf-8', Buffer.from(page.text))) };
  });
  ipcMain.handle('agent:attachments:page-text-draft', () => {
    const page = browserTabs.takePageAttachment('text');
    if (page?.kind !== 'text') return null;
    if (page.text.length <= MESSAGE_TEXT_LIMIT) return { text: pageMessage(page) };
    const { id, ...file } = retainDraftFile(page.name, Buffer.from(page.text));
    return { text: pageMessage(page, file), pageId: id };
  });
  ipcMain.handle('agent:attachments:discard-page-drafts', (_event, pageIds: string[]) => {
    for (const id of pageIds) draftFiles.delete(id);
  });
  ipcMain.handle('agent:attachments:discard-drafts', (_event, attachmentIds: string[]) => {
    for (const id of attachmentIds) draftAttachments.delete(id);
  });
  // Main owns the file paths: it picks, reads and uploads; the renderer receives facts and references.
  const attachToTask = async (taskId: string, workspaceId: string, picked: Awaited<ReturnType<typeof pickFiles>>) => {
    const attachments: AgentAttachmentDto[] = [];
    for (const image of picked.images) attachments.push(await uploadAgentImage(taskId, workspaceId, image.name, image.mediaType, image.bytes));
    const lines: string[] = [];
    for (const { name, title, bytes } of picked.files) lines.push(uploadLine(title, await saveTaskFile(taskId, workspaceId, name, 'application/octet-stream', bytes)));
    return { attachments, text: lines.join('\n\n') };
  };
  ipcMain.handle('agent:attachments:pick', async (_event, taskId: string, workspaceId: string, imagesAccepted: boolean) => {
    return attachToTask(taskId, workspaceId, await pickFiles(imagesAccepted));
  });
  ipcMain.handle('agent:attachments:from-drafts', (_event, taskId: string, workspaceId: string, files: AddedFile[]) => {
    const images = files.flatMap(({ id }) => draftAttachments.get(id) ?? []);
    const others = files.flatMap(({ id, title }) => { const file = draftFiles.get(id); return file === undefined ? [] : [{ ...file, title }]; });
    if (images.length + others.length < files.length) throw new Error('A file is no longer available. Add it again.');
    return attachToTask(taskId, workspaceId, { images, files: others });
  });
  ipcMain.handle('agent:attachments:read', async (_event, taskId: string, workspaceId: string, attachmentId: string) => {
    const response = await backendFetch(taskUrl(taskId, `/attachments/${encodeURIComponent(attachmentId)}`, { workspaceId }), { signal: AbortSignal.timeout(60_000) });
    if (!response.ok) {
      throw new Error(response.status === 404 ? 'Attachment is no longer available' : `GET attachment returned ${response.status}`);
    }
    return {
      mediaType: response.headers.get('content-type') ?? 'application/octet-stream',
      bytes: new Uint8Array(await response.arrayBuffer()),
    };
  });
  ipcMain.handle('agent:attachments:remove', (_event, taskId: string, workspaceId: string, attachmentId: string) =>
    backendJson(taskUrl(taskId, `/attachments/${encodeURIComponent(attachmentId)}`, { workspaceId }), { method: 'DELETE' }));
  ipcMain.handle('agent:turns:get', (_event, turnId: string) =>
    backendJson(`${backendBase()}/agent/turns/${encodeURIComponent(turnId)}`)
      .then((turn) => parseAgentTurn(turn)));
  ipcMain.handle('agent:turns:cancel', (_event, turnId: string) => {
    taskBrowser.pause(turnId);
    return backendJson(`${backendBase()}/agent/turns/${encodeURIComponent(turnId)}/cancel`, { method: 'POST' }).then(parseAgentTurn);
  });
  const resolvedApproval = (value: unknown) => {
    const approval = parseAgentApproval(value);
    appNotices.resolvedApproval(approval.approvalId);
    return approval;
  };
  ipcMain.handle('agent:approvals:resolve', (
    _event,
    approvalId: string,
    decision: AgentApprovalDecision,
    answers?: Record<string, string>,
  ) =>
    backendJson(`${backendBase()}/agent/approvals/${encodeURIComponent(approvalId)}`, jsonInit('POST', {
      decision: decision === 'ALLOW_FOR_TASK' ? 'ALLOW' : decision,
      forTask: decision === 'ALLOW_FOR_TASK',
      answers: answers ?? null,
    })).then(resolvedApproval));
  ipcMain.handle('agent:tasks:complete', (_event, taskId: string, workspaceId: string, notes?: string) => {
    taskBrowser.close(taskId);
    // Completing removes the worktree a Tears of time shell runs in, as review:end does for a review.
    codeTerminals.close(`task:${taskId}`);
    return backendJson(taskUrl(taskId, '/complete', { workspaceId }),
    jsonInit('POST', { notes: notes ?? null }))
      .then((completion) => parseAgentCompletion(completion));
  });
  ipcMain.handle('agent:task:cleanup', (_event, taskId: string, workspaceId: string) => {
    taskBrowser.close(taskId);
    codeTerminals.close(`task:${taskId}`);
    return backendJson(taskUrl(taskId, '/cleanup', { workspaceId }), {
      method: 'POST',
          }).then((task) => parseAgentTask(task));
  });
  ipcMain.handle('agent:task:mark-failed', (_event, taskId: string, workspaceId: string, reason: string) => {
    taskBrowser.close(taskId);
    codeTerminals.close(`task:${taskId}`);
    return backendJson(taskUrl(taskId, '/mark-failed', { workspaceId }),
    jsonInit('POST', { reason }))
      .then((task) => parseAgentTask(task));
  });
  ipcMain.handle('agent:task:auto-merge:cancel', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/auto-merge/cancel', { workspaceId }), { method: 'POST' })
      .then((task) => parseAgentTask(task)));
  ipcMain.handle('agent:task:review-fix-approval', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/review-fix-approval', { workspaceId })).then(parseReviewFixApproval));
  ipcMain.handle('agent:task:review-fix-approval:decide', async (_event, taskId: string, workspaceId: string, requestId: string, approve: boolean) => {
    await backendJson(taskUrl(taskId, '/review-fix-approval', { workspaceId }), jsonInit('POST', { requestId, approve }));
  });
  ipcMain.handle('agent:task:review-replies', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/review-replies', { workspaceId })).then(parseHeldReviewReplies));
  for (const step of ['post', 'keep'] as const) {
    ipcMain.handle(`agent:task:review-replies:${step}`, (_event, taskId: string, workspaceId: string) =>
      backendJson(taskUrl(taskId, `/review-replies/${step}`, { workspaceId }), { method: 'POST' }).then(parseHeldReviewReplies));
  }
  ipcMain.handle('agent:task:answers', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/answers', { workspaceId })).then(parseReviewAnswers));
  ipcMain.handle('agent:task:answers:send', (_event, taskId: string, workspaceId: string, click: AnswersClickDto) =>
    // A push and its replies take as long as GitHub does.
    backendJson(taskUrl(taskId, '/answers/send', { workspaceId }), { ...jsonInit('POST', click), signal: AbortSignal.timeout(5 * 60_000) }).then(parseSentAnswers));
  ipcMain.handle('agent:task:answers:change', async (_event, taskId: string, workspaceId: string, commentId: number, said: string) => {
    await backendJson(taskUrl(taskId, '/answers/change', { workspaceId }), jsonInit('POST', { commentId, said }));
  });
  for (const step of ['keep', 'stop', 'again'] as const) {
    ipcMain.handle(`agent:task:answers:${step}`, async (_event, taskId: string, workspaceId: string) => {
      await backendJson(taskUrl(taskId, `/answers/${step}`, { workspaceId }), { method: 'POST' });
    });
  }
  ipcMain.handle('agent:task:stop-impact', (_event, taskId: string, workspaceId: string) =>
    backendJson(taskUrl(taskId, '/runtime/stop-impact', { workspaceId }))
      .then((impact) => parseAgentRuntimeStopImpact(impact)));
  ipcMain.handle('agent:task:stop', (_event, taskId: string, workspaceId: string, generation: string) => {
    taskBrowser.close(taskId);
    return backendJson(taskUrl(taskId, '/runtime/stop', { workspaceId }), {
      ...jsonInit('POST', { generation }),
      // Stopping waits for the process tree to be verified gone, which can take a while.
      signal: AbortSignal.timeout(90_000),
    }).then((task) => parseAgentTask(task));
  });
  ipcMain.handle('agent:stream:subscribe', (event, taskId: string, after: number, statusOnly?: boolean) =>
    agentSubscriptions.start(event.sender, taskId, after, statusOnly === true));
  ipcMain.handle('agent:stream:unsubscribe', (_event, subscriptionId: string) => {
    agentSubscriptions.stop(subscriptionId);
  });

  const reviewUrl = (path: string, query: Record<string, string> = {}): string =>
    `${backendBase()}/api/agent-review${path}${Object.keys(query).length ? `?${new URLSearchParams(query)}` : ''}`;
  const review = (path: string, query: Record<string, string> = {}, init?: RequestInit) =>
    backendJson(reviewUrl(path, query), { headers: init?.body === undefined ? undefined : { 'Content-Type': 'application/json' }, ...init })
      .then(parseAgentReview);
  const draft = (path: string, query: Record<string, string> = {}, init?: RequestInit) =>
    backendJson(reviewUrl(path, query), { headers: init?.body === undefined ? undefined : { 'Content-Type': 'application/json' }, ...init })
      .then(parseReviewDraft);

  ipcMain.handle('review:list', sharedRead((workspaceId: string, repo: string, number: number) =>
    backendJson(reviewUrl('/pull-request', { workspaceId, repo, number: String(number) })).then(parseAgentReviews)));
  ipcMain.handle('review:list:if-changed', async (_event, workspaceId: string, etag?: unknown) => {
    const held = typeof etag === 'string' ? etag : null;
    const read = await backendJsonIfChanged<unknown>(reviewUrl('', { workspaceId }), held);
    return read.changed ? { etag: read.etag, reviews: parseAgentReviews(read.value) } : { etag: held, reviews: null };
  });
  ipcMain.handle('review:find', sharedRead(async (workspaceId: string, repo: string, number: number) => {
    const value = await backendJson(reviewUrl('', { workspaceId, repo, number: String(number) }));
    return value === null ? null : parseAgentReview(value);
  }));
  // Starting or updating a review fetches remote refs and waits for provider startup before responding.
  ipcMain.handle('review:start', (_event, workspaceId: string, repo: string, number: number, commits?: string[], configuration?: ReviewModelSelection, focus?: unknown) =>
    review('', {}, { method: 'POST', body: JSON.stringify({ workspaceId, repo, number, commits, configuration, focus: typeof focus === 'string' ? focus : undefined }),
      signal: AbortSignal.timeout(15 * 60_000) }));
  ipcMain.handle('review:worktree:prepare', (_event, workspaceId: string, repo: string, number: number) =>
    review('/worktree', {}, { method: 'POST', body: JSON.stringify({ workspaceId, repo, number }), signal: AbortSignal.timeout(15 * 60_000) }));
  ipcMain.handle('review:task:find', async (_event, workspaceId: string, taskId: string) => {
    const value = await backendJson(reviewUrl(`/tasks/${encodeURIComponent(taskId)}`, { workspaceId }));
    return value === null ? null : parseAgentReview(value);
  });
  ipcMain.handle('review:task:start', (_event, workspaceId: string, taskId: string) =>
    review(`/tasks/${encodeURIComponent(taskId)}`, { workspaceId }, { method: 'POST', signal: AbortSignal.timeout(15 * 60_000) }));
  ipcMain.handle('review:get', sharedRead((reviewId: string) => review(`/${encodeURIComponent(reviewId)}`)));
  ipcMain.handle('review:stop', (_event, reviewId: string) => review(`/${encodeURIComponent(reviewId)}/stop`, {}, { method: 'POST' }));
  ipcMain.handle('review:runtime:stop-impact', (_event, reviewId: string) =>
    backendJson(reviewUrl(`/${encodeURIComponent(reviewId)}/runtime/stop-impact`))
      .then(parseAgentRuntimeStopImpact));
  ipcMain.handle('review:runtime:stop', (_event, reviewId: string, generation: string) =>
    review(`/${encodeURIComponent(reviewId)}/runtime/stop`, {}, {
      method: 'POST', body: JSON.stringify({ generation }), signal: AbortSignal.timeout(90_000),
    }));
  ipcMain.handle('review:resume', (_event, reviewId: string) =>
    review(`/${encodeURIComponent(reviewId)}/resume`, {}, { method: 'POST', signal: AbortSignal.timeout(15 * 60_000) }));
  ipcMain.handle('review:settings', (_event, reviewId: string, expectedVersion: number, laneId: string, model: string, effort: string | null, serviceTier: string | null) =>
    review(`/${encodeURIComponent(reviewId)}/settings`, {}, jsonInit('POST', { expectedVersion, laneId, model, effort, serviceTier })));
  // Without the user's words the update sends no body, as it always did.
  ipcMain.handle('review:update', (_event, reviewId: string, focus?: unknown) =>
    review(`/${encodeURIComponent(reviewId)}/update`, {}, { method: 'POST', body: typeof focus === 'string' ? JSON.stringify({ focus }) : undefined,
      signal: AbortSignal.timeout(15 * 60_000) }));
  // Ending removes the shells' working directory, so they go first.
  ipcMain.handle('review:end', (_event, reviewId: string) => {
    codeTerminals.close(`review:${reviewId}`);
    return review(`/${encodeURIComponent(reviewId)}/end`, {}, { method: 'POST' });
  });
  // A review's private threads are discussions of its task, which only the review routes reach.
  const reviewDiscussionUrl = (reviewId: string, suffix = ''): string => reviewUrl(`/${encodeURIComponent(reviewId)}/discussions${suffix}`);
  ipcMain.handle('review:discussions:list', async (_event, reviewId: string) =>
    parseTaskDiscussions(await backendJson(reviewDiscussionUrl(reviewId))));
  ipcMain.handle('review:discussions:open', async (_event, reviewId: string, { files, ...request }: Omit<OpenDiscussionRequest, keyof DiscussionQuery>) =>
    parseTaskDiscussion(await backendJson(reviewDiscussionUrl(reviewId), withFiles(request, files))));
  ipcMain.handle('review:discussions:ask', async (_event, reviewId: string, discussionId: string, question: string, files?: AddedFile[]) =>
    parseTaskDiscussion(await backendJson(reviewDiscussionUrl(reviewId, `/${encodeURIComponent(discussionId)}/messages`), withFiles({ question }, files))));
  ipcMain.handle('review:discussions:ask-comment', async (_event, reviewId: string, key: string, question: string, shared?: string[], files?: AddedFile[]) =>
    parseTaskDiscussion(await backendJson(reviewDiscussionUrl(reviewId, '/comments'), withFiles({ key, question, shared }, files))));
  ipcMain.handle('review:discussions:resolve', async (_event, reviewId: string, discussionId: string, resolved: boolean, expectedVersion: number) =>
    parseTaskDiscussion(await backendJson(reviewDiscussionUrl(reviewId, `/${encodeURIComponent(discussionId)}`),
      jsonInit('PATCH', { resolved, expectedVersion }))));
  ipcMain.handle('review:discussions:retry', async (_event, reviewId: string, discussionId: string, messageId: string) =>
    parseTaskDiscussion(await backendJson(reviewDiscussionUrl(reviewId, `/${encodeURIComponent(discussionId)}/messages/${encodeURIComponent(messageId)}/retry`),
      jsonInit('POST', {}))));
  ipcMain.handle('review:discussions:draft-reply', async (_event, reviewId: string, discussionId: string) =>
    parseDiscussionReplyDraft(await backendJson(reviewDiscussionUrl(reviewId, `/${encodeURIComponent(discussionId)}/reply-draft`),
      jsonInit('POST', {}))));
  // Tears of time reads a review's working copy through its review, and a development task's through the task and its PR.
  const codeUrl = (value: unknown, path: string, query: Record<string, string> = {}): string => {
    const host = parseCodeHost(value);
    if (host.kind === 'review') return reviewUrl(`/${encodeURIComponent(host.reviewId)}/code${path}`, query);
    return taskUrl(host.taskId, `/code${path}`, { workspaceId: host.workspaceId, ...query });
  };
  ipcMain.handle('ide:terminal-open', (event, cols: number, rows: number) => {
    const host = ideViews.terminalHost(event);
    if (!Number.isInteger(cols) || !Number.isInteger(rows) || cols < 1 || rows < 1 || cols > 1000 || rows > 1000) throw new Error('Invalid terminal size');
    return codeTerminals.open(event.sender, codeHostKey(host), cols, rows, async () => {
      return parseTerminalLaunch(await backendJson(codeUrl(host, '/terminal'), { method: 'POST' }));
    });
  });
  ipcMain.handle('terminal:open', (event, host: unknown, cols: number, rows: number) =>
    codeTerminals.open(event.sender, codeHostKey(parseCodeHost(host)), cols, rows, async () => {
      return parseTerminalLaunch(await backendJson(codeUrl(host, '/terminal'), {
        method: 'POST',
      }));
    }));
  // The command is read from provider readiness, never from the renderer: this runs in a login shell,
  // and it carries the provider-home variable that keeps the sign-in out of the user's own home.
  ipcMain.handle('provider:signin:open', async (event, laneId: unknown, cols: number, rows: number) => {
    if (typeof laneId !== 'string' || laneId === '') throw new Error('Malformed provider lane');
    return codeTerminals.open(event.sender, `provider:${laneId}`, cols, rows, async () => {
      const statuses = await backendJson(`${backendBase()}/agent/providers/status`).then(parseAgentProviderStatuses);
      const command = statuses.find(status => status.laneId === laneId)?.signInCommand;
      if (typeof command !== 'string' || command.trim() === '') throw new Error(`${laneId} reports no sign-in command`);
      return { workingDirectory: os.homedir(), claudeConfigDirectory: null, command };
    });
  });
  // Only the fixed installer runs here, on the user's click; it shares the lane's terminal, so the sign-in cancel closes it too.
  ipcMain.handle('provider:install:open', async (event, laneId: unknown, cols: number, rows: number) => {
    if (laneId !== 'antigravity') throw new Error('Only Antigravity CLI installs from Shifting');
    return codeTerminals.open(event.sender, `provider:${laneId}`, cols, rows, async () =>
      ({ workingDirectory: os.homedir(), claudeConfigDirectory: null, command: AGY_INSTALL_COMMAND }));
  });
  ipcMain.handle('provider:signin:cancel', (event, laneId: unknown) => {
    if (typeof laneId !== 'string' || laneId === '') throw new Error('Malformed provider lane');
    codeTerminals.close(`provider:${laneId}`, event.sender);
  });
  ipcMain.handle('voice:get', () => dictation.settings());
  ipcMain.handle('voice:check', () => dictation.check());
  ipcMain.handle('voice:set-enabled', (_event, enabled: unknown) => {
    if (typeof enabled !== 'boolean') throw new Error('Malformed dictation setting');
    return dictation.setEnabled(enabled);
  });
  ipcMain.handle('voice:install', () => dictation.install());
  ipcMain.handle('voice:languages', (_event, spoken: unknown) => dictation.languages(typeof spoken === 'string' && spoken !== '' ? spoken : null));
  ipcMain.handle('voice:set-languages', (_event, languages: unknown) => {
    const value = typeof languages === 'object' && languages !== null ? languages as Record<string, unknown> : null;
    const choice = (field: unknown) => (typeof field === 'string' && field !== '' ? field : null);
    if (value === null || (value.spoken !== null && typeof value.spoken !== 'string') || (value.written !== null && typeof value.written !== 'string')) {
      throw new Error('Malformed dictation languages');
    }
    return dictation.setLanguages({ spoken: choice(value.spoken), written: choice(value.written) });
  });
  ipcMain.handle('voice:download-translation', () => dictation.downloadTranslation());
  ipcMain.handle('voice:privacy', () => shell.openExternal('x-apple.systempreferences:com.apple.preference.security?Privacy_Microphone'));
  ipcMain.handle('companion:local-network', () => shell.openExternal('x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork'));
  const dictationId = (id: unknown): string => {
    if (typeof id !== 'string' || id === '') throw new Error('Malformed dictation');
    return id;
  };
  ipcMain.handle('dictation:start', event => dictation.start(event.sender));
  ipcMain.handle('dictation:stop', (event, id: unknown) => dictation.stop(event.sender, dictationId(id)));
  ipcMain.handle('dictation:cancel', (event, id: unknown) => dictation.cancel(event.sender, dictationId(id)));
  ipcMain.handle('dictation:retry', (event, id: unknown) => dictation.retry(event.sender, dictationId(id)));
  ipcMain.handle('dictation:discard', (event, id: unknown) => dictation.discard(event.sender, dictationId(id)));
  ipcMain.on('terminal:write', (event, terminalId: string, data: string) => codeTerminals.write(event.sender, terminalId, data));
  ipcMain.on('terminal:resize', (event, terminalId: string, cols: number, rows: number) => codeTerminals.resize(event.sender, terminalId, cols, rows));
  ipcMain.handle('code:changes', (_event, host: unknown, request: unknown) => {
    if (typeof request !== 'object' || request === null) throw new Error('Malformed change selection');
    const selection = request as Record<string, unknown>;
    if (!['ALL', 'UNCOMMITTED', 'COMMITTED', 'COMMIT'].includes(String(selection.scope))) throw new Error('Malformed change scope');
    const query: Record<string, string> = { scope: String(selection.scope) };
    for (const field of ['commit', 'base', 'head']) {
      if (selection[field] === undefined) continue;
      if (typeof selection[field] !== 'string' || !/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/.test(selection[field])) throw new Error('Malformed change revision');
      query[field] = selection[field];
    }
    return backendJson(codeUrl(host, '/changes', query)).then(parseWorktreeChanges);
  });
  ipcMain.handle('code:files', (_event, host: unknown) =>
    backendJson(codeUrl(host, '/files')).then(parseReviewCodeFiles));
  ipcMain.handle('code:file', (_event, host: unknown, path: string, expectedRevision?: string) =>
    backendJson(codeUrl(host, '/file', { path, ...(expectedRevision === undefined ? {} : { expectedRevision }) })).then(parseReviewCodeFile));
  ipcMain.handle('code:runs:list', (_event, host: unknown) =>
    backendJson(codeUrl(host, '/runs')).then(parseLocalRuns));
  ipcMain.handle('code:runs:stop', (_event, host: unknown, runId: string) =>
    backendJson(codeUrl(host, `/runs/${encodeURIComponent(runId)}/stop`), { method: 'POST' }).then(parseLocalRun));
  // A stale draft is a conflict the editor resolves with the user, not an error.
  ipcMain.handle('code:runs:output', (_event, host: unknown, runId: string, after: number) =>
    backendJson(codeUrl(host, `/runs/${encodeURIComponent(runId)}/output`, { after: String(Math.max(0, Math.floor(after))) }))
      .then(parseLocalRunOutput));
  ipcMain.handle('review:ask', (_event, reviewId: string, findingId: string | null, targetRevision: number, message: string, idempotencyKey: string, files?: AddedFile[]) =>
    review(`/${encodeURIComponent(reviewId)}/questions`, {}, withFiles({ findingId, targetRevision, message }, files, { 'Idempotency-Key': idempotencyKey })));
  ipcMain.handle('review:ask-developer', (_event, reviewId: string, findingId: string, targetRevision: number, message: string, idempotencyKey: string, files?: AddedFile[]) =>
    review(`/${encodeURIComponent(reviewId)}/developer-questions`, {}, withFiles({ findingId, targetRevision, message }, files, { 'Idempotency-Key': idempotencyKey })));
  ipcMain.handle('review:message', (_event, reviewId: string, message: string, delivery: string, idempotencyKey: string, turnId?: string, files?: AddedFile[]) =>
    backendJson(reviewUrl(`/${encodeURIComponent(reviewId)}/messages`),
      withFiles({ message, delivery, turnId }, files, { 'Idempotency-Key': idempotencyKey })).then(parseAgentReview));
  ipcMain.handle('review:queue:resume', (_event, reviewId: string) =>
    review(`/${encodeURIComponent(reviewId)}/queue/resume`, {}, { method: 'POST' }));
  ipcMain.handle('review:queue:remove', (_event, reviewId: string, queuedInputId: string) =>
    review(`/${encodeURIComponent(reviewId)}/queue/${encodeURIComponent(queuedInputId)}`, {}, { method: 'DELETE' }));
  ipcMain.handle('review:queue:steer', (_event, reviewId: string, queuedInputId: string, turnId: string) =>
    review(`/${encodeURIComponent(reviewId)}/queue/${encodeURIComponent(queuedInputId)}/steer`, { turnId }, { method: 'POST' }));
  ipcMain.handle('review:finding:resolve', (_event, reviewId: string, findingId: string, expectedVersion: number, reason: string, remember: boolean) =>
    review(`/${encodeURIComponent(reviewId)}/findings/${encodeURIComponent(findingId)}/resolve`, {},
      jsonInit('POST', { expectedVersion, reason, remember: remember === true })));
  ipcMain.handle('review:aside:take', (_event, reviewId: string, runId: string, candidate: number, keep: boolean) =>
    review(`/${encodeURIComponent(reviewId)}/runs/${encodeURIComponent(runId)}/aside/${encodeURIComponent(String(candidate))}`, {},
      jsonInit('POST', { keep: keep === true })));
  ipcMain.handle('review:finding:reopen', (_event, reviewId: string, findingId: string, expectedVersion: number) =>
    review(`/${encodeURIComponent(reviewId)}/findings/${encodeURIComponent(findingId)}/reopen`, {}, jsonInit('POST', { expectedVersion })));
  ipcMain.handle('review:events:read', async (_event, reviewId: string, after: number) =>
    parseAgentEventSequence(await backendJson<unknown>(reviewUrl(`/${encodeURIComponent(reviewId)}/events`, { after: String(after) })), after));
  ipcMain.handle('review:history:read', async (_event, reviewId: string, taskId: string, before?: string, after?: string) => {
    const query: Record<string, string> = {};
    if (before !== undefined) query.before = String(before);
    if (after !== undefined) query.after = String(after);
    const page = await backendJson<unknown>(reviewUrl(`/${encodeURIComponent(reviewId)}/history`, query));
    return parseAgentHistoryPage(page, taskId);
  });
  ipcMain.handle('review:approvals:pending', async (_event, reviewId: string, taskId: string, turnId: string) => {
    const approvals = await backendJson<unknown>(reviewUrl(`/${encodeURIComponent(reviewId)}/pending-approvals`));
    return parseAgentPendingApprovals(approvals, taskId, turnId);
  });
  ipcMain.handle('review:approvals:resolve', (_event, reviewId: string, approvalId: string, decision: string, answers?: Record<string, string>) =>
    backendJson(reviewUrl(`/${encodeURIComponent(reviewId)}/approvals/${encodeURIComponent(approvalId)}`),
      jsonInit('POST', { decision, answers: answers ?? null }))
      .then(resolvedApproval));
  ipcMain.handle('review:stream:subscribe', (event, reviewId: string, after: number, statusOnly?: boolean) =>
    reviewSubscriptions.start(event.sender, reviewId, after, statusOnly === true));
  ipcMain.handle('review:stream:unsubscribe', (_event, subscriptionId: string) => {
    reviewSubscriptions.stop(subscriptionId);
  });

  ipcMain.handle('review:draft:get', sharedRead((repo: string, number: number, route?: PullRequestRoute) =>
    draft('/drafts', { repo, number: String(number), ...routeQuery(route) })));
  ipcMain.handle('review:draft:check-delivery', async (_event, repo: string, number: number, expectedVersion: number, expectedDraftId: string,
    restoreMissing: boolean, moveToHead?: string, route?: PullRequestRoute) => {
    const result = await backendJson<{ draft: unknown; canRestore: boolean; moveToHead?: string | null }>(reviewUrl('/drafts/check-delivery', {
      repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion), expectedDraftId,
      restoreMissing: String(restoreMissing === true), ...(moveToHead ? { moveToHead } : {}),
    }), { method: 'POST' });
    return { draft: parseReviewDraft(result.draft), canRestore: result.canRestore === true, moveToHead: result.moveToHead };
  });
  ipcMain.handle('review:draft:add-comment', (_event, repo: string, number: number, expectedVersion: number, comment: unknown, route?: PullRequestRoute) =>
    draft('/drafts/items', { repo, number: String(number), ...routeQuery(route) }, jsonInit('POST', { expectedVersion, ...(comment as Record<string, unknown>) })));
  ipcMain.handle('review:draft:add-finding', (_event, repo: string, number: number, expectedVersion: number, reviewId: string, findingId: string, route?: PullRequestRoute) =>
    draft('/drafts/findings', { repo, number: String(number), ...routeQuery(route) }, jsonInit('POST', { expectedVersion, reviewId, findingId })));
  ipcMain.handle('review:draft:edit', (_event, repo: string, number: number, expectedVersion: number, itemId: string, body: string, included: boolean, route?: PullRequestRoute) =>
    draft(`/drafts/items/${encodeURIComponent(itemId)}`, { repo, number: String(number), ...routeQuery(route) }, jsonInit('PUT', { expectedVersion, body, included })));
  ipcMain.handle('review:draft:remove', (_event, repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) =>
    draft(`/drafts/items/${encodeURIComponent(itemId)}`, { repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion) }, { method: 'DELETE' }));
  ipcMain.handle('review:draft:confirm-not-posted', (_event, repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) =>
    draft(`/drafts/items/${encodeURIComponent(itemId)}/confirm-not-posted`,
      { repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion) }, { method: 'POST' }));
  ipcMain.handle('review:draft:confirm-posted', (_event, repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) =>
    draft(`/drafts/items/${encodeURIComponent(itemId)}/confirm-posted`,
      { repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion) }, { method: 'POST' }));
  ipcMain.handle('review:draft:confirm-review', (_event, repo: string, number: number, expectedVersion: number, posted: boolean, route?: PullRequestRoute) =>
    draft('/drafts/review/confirm', { repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion), posted: String(posted === true) }, { method: 'POST' }));
  ipcMain.handle('review:draft:save', (_event, repo: string, number: number, expectedVersion: number, body: string, event: string, route?: PullRequestRoute) =>
    draft('/drafts/review', { repo, number: String(number), ...routeQuery(route) }, jsonInit('PUT', { expectedVersion, body, event })));
  ipcMain.handle('review:draft:publish', (_event, repo: string, number: number, expectedVersion: number, itemId: string, route?: PullRequestRoute) =>
    backendJson<{ draft: unknown }>(reviewUrl(`/drafts/items/${encodeURIComponent(itemId)}/publish`, { repo, number: String(number), ...routeQuery(route), expectedVersion: String(expectedVersion) }),
      { method: 'POST' }).then(result => parseReviewDraft(result.draft)));
  ipcMain.handle('review:draft:submit', (_event, repo: string, number: number, expectedVersion: number, body: string, event: string, headSha: string, route?: PullRequestRoute) =>
    backendJson<{ draft: unknown }>(reviewUrl('/drafts/submit', { repo, number: String(number), ...routeQuery(route) }),
      jsonInit('POST', { expectedVersion, body, event, headSha })).then(result => parseReviewDraft(result.draft)));
  ipcMain.handle('agent:providers:refresh', () =>
    backendJson(`${backendBase()}/agent/providers/status`, {
      headers: { 'X-Shifting-Session': sessionToken() },
    }).then(parseAgentProviderStatuses));
  ipcMain.handle('cherrypick:execution:start', (_event, request: CherryPickExecutionRequest) => {
    const { workspaceId, ...body } = request;
    return backendJson(workspaceUrl(workspaceId, `/cherry-pick/executions`), {
      ...jsonInit('POST', body),
      signal: AbortSignal.timeout(15 * 60_000),
    });
  });
  ipcMain.handle('cherrypick:execution:get', (_event, executionId: string) =>
    backendJson(`${backendBase()}/api/cherry-pick-ranges/executions/${encodeURIComponent(executionId)}`, {
      headers: { 'X-Shifting-Session': sessionToken() },
    }));
  ipcMain.handle('cherrypick:execution:message', (_event, executionId: string, message: string) =>
    backendJson(`${backendBase()}/api/cherry-pick-ranges/executions/${encodeURIComponent(executionId)}/messages`,
      jsonInit('POST', { message })));
  ipcMain.handle('cherrypick:execution:cancel', (_event, workspaceId: string, executionId: string) => {
    const url = workspaceUrl(workspaceId, `/cherry-pick/executions/${encodeURIComponent(executionId)}/cancel`);
    return backendJson(url, {
      method: 'POST',
      headers: { 'X-Shifting-Session': sessionToken() },
    });
  });
  const executionAction = (executionId: string, action: string, body?: unknown) =>
    backendJson(`${backendBase()}/api/cherry-pick-ranges/executions/${encodeURIComponent(executionId)}/${action}`,
      body === undefined ? { method: 'POST', headers: { 'X-Shifting-Session': sessionToken() } } : jsonInit('POST', body));
  ipcMain.handle('cherrypick:execution:pause', (_event, executionId: string) => executionAction(executionId, 'pause'));
  ipcMain.handle('cherrypick:execution:resume', (_event, executionId: string) => executionAction(executionId, 'resume'));
  ipcMain.handle('cherrypick:execution:squash', (_event, executionId: string, expectedHead: string) =>
    executionAction(executionId, 'squash', { expectedHead }));
  ipcMain.handle('cherrypick:execution:list', (_event, limit: number) =>
    backendJson(`${backendBase()}/api/cherry-pick-ranges/executions?${new URLSearchParams({ limit: String(limit) })}`, { headers: { 'X-Shifting-Session': sessionToken() } }));
  // Local checkout browsing for the workspace Commits tab. Only the workspace
  // ID crosses IPC; the backend owns and resolves the managed checkout path.
  const gitGet = (workspaceId: string, endpoint: string, params: Record<string, string>) =>
    backendJson(`${workspaceUrl(workspaceId, `/git/${endpoint}`)}${Object.keys(params).length ? `?${new URLSearchParams(params)}` : ''}`, { headers: { 'X-Shifting-Session': sessionToken() } });
  const gitPost = (workspaceId: string, endpoint: string, body: unknown, timeoutMs = 120_000) =>
    backendJson(workspaceUrl(workspaceId, `/git/${endpoint}`), {
      ...jsonInit('POST', body),
      signal: AbortSignal.timeout(timeoutMs),
    });
  ipcMain.handle('git:overview', (_event, workspaceId: string) =>
    gitGet(workspaceId, 'overview', {}));
  ipcMain.handle('git:branches', (_event, workspaceId: string, remote: string) =>
    gitGet(workspaceId, 'branches', { remote }));
  ipcMain.handle('git:log', (
    _event,
    workspaceId: string,
    source: CommitHistorySourceDto,
    branch: string,
    limit: number,
    remote?: string,
  ) => gitGet(workspaceId, 'commits', {
    source,
    branch,
    limit: String(limit),
    ...(remote ? { remote } : {}),
  }));
  ipcMain.handle('git:diff', (_event, workspaceId: string, base: string, head: string) =>
    gitGet(workspaceId, 'diff', { base, head }));
  ipcMain.handle('git:diff-content', (
    _event,
    workspaceId: string,
    base: string,
    head: string,
    path: string,
  ) => gitGet(workspaceId, 'diff-content', { base, head, path }));
  ipcMain.handle('git:status', (_event, workspaceId: string) =>
    gitGet(workspaceId, 'status', {}));
  ipcMain.handle('git:commit-refresh-status', (_event, workspaceId: string) =>
    gitGet(workspaceId, 'commits/refresh', {}));
  ipcMain.handle('git:refresh-history', (
    _event,
    workspaceId: string,
    refs: CommitHistoryRefDto[],
  ) => gitPost(workspaceId, 'commits/refresh', { refs }, 15 * 60_000));
  ipcMain.handle('git:commit', (_event, workspaceId: string, summary: string, description: string) =>
    gitPost(workspaceId, 'commit', { summary, description }));
  ipcMain.handle('git:reword', (_event, workspaceId: string, branch: string, sha: string, message: string) =>
    gitPost(workspaceId, 'reword', { branch, sha, message }));
  ipcMain.handle('git:squash', (
    _event,
    workspaceId: string,
    branch: string,
    baseSha: string,
    tipSha: string,
    message: string,
  ) => gitPost(workspaceId, 'squash', { branch, baseSha, tipSha, message }));

  ipcMain.handle('pat:save', async (_event, pat: string) => {
    if (!pat?.trim()) throw new Error('PAT must not be empty');
    await backendJson(`${backendBase()}/api/auth/github/token`, jsonInit('POST', { value: pat.trim() }));
    githubAccountChanged();
    refreshDashboardInBackground();
    return true;
  });
  ipcMain.handle('pat:has', async () => {
    if (!await waitForBackendReady()) return false;
    try {
      const result = await backendJson<{ configured: boolean }>(
        `${backendBase()}/api/auth/github/configured`,
      );
      return result.configured;
    }
    catch {
      return false;
    }
  });
  ipcMain.handle('pat:account', async () => {
    await waitForBackendReady();
    return backendJson(`${backendBase()}/api/auth/github/account`);
  });
  // The token value only ever transits main-process memory on its way to the
  // clipboard; the renderer sees a boolean.
  ipcMain.handle('pat:copy', async () => {
    const result = await backendJson<{ value: string }>(
      `${backendBase()}/api/auth/github/token/value`,
    );
    await clipboard.writeText(result.value);
    return true;
  });
  ipcMain.handle('pat:delete', async () => {
    await backendJson(`${backendBase()}/api/auth/github/token`, { method: 'DELETE' });
    githubAccountChanged();
  });

  ipcMain.handle('usage:accounts', () =>
    backendJson(`${backendBase()}/agent/usage`).then(parseUsageAccounts));
  ipcMain.handle('usage:read', (_event, accountId: string) => {
    if (typeof accountId !== 'string' || !/^(codex|claude|(?:claude-account|codex-account|api-key)-[a-z0-9-]+)$/.test(accountId)) throw new Error('Invalid usage account');
    return backendJson(`${backendBase()}/agent/usage/${encodeURIComponent(accountId)}`).then(parseProviderUsage);
  });
  ipcMain.handle('usage:tokens', (_event, zone: string) => {
    if (typeof zone !== 'string' || !/^[A-Za-z0-9_+\-/]{1,64}$/.test(zone)) throw new Error('Invalid time zone');
    return backendJson(`${backendBase()}/agent/usage/tokens?zone=${encodeURIComponent(zone)}`).then(parseTokenUsage);
  });

  // Home and the Assistant read these together on every open; identical reads on their way share one request (sharedRead).
  ipcMain.handle('settings:models', sharedRead((workspaceId?: string) =>
    backendJson(`${backendBase()}/api/settings/models${workspaceId === undefined ? '' : `?workspaceId=${encodeURIComponent(workspaceId)}`}`)
      .then(parseModelSettings)));
  ipcMain.handle('settings:models:refresh', (_event, force = false, workspaceId?: string) =>
    backendJson(`${backendBase()}/api/settings/models/refresh?force=${force === true}${workspaceId === undefined ? '' : `&workspaceId=${encodeURIComponent(workspaceId)}`}`, { method: 'POST' })
      .then(parseModelSettings));
  ipcMain.handle('settings:models:agent:set', (
    _event,
    type: string,
    configId: string,
    model: string,
    effort: string | null,
  ) => backendJson(
    `${backendBase()}/api/settings/models/agents/${encodeURIComponent(type)}`,
    jsonInit('PUT', { configId, model, effort }),
  ).then(parseModelSettings));
  ipcMain.handle('settings:models:agent:clear', (_event, type: string) =>
    backendJson(`${backendBase()}/api/settings/models/agents/${encodeURIComponent(type)}`, { method: 'DELETE' })
      .then(parseModelSettings));
  ipcMain.handle('settings:api-keys:add', (_event, provider: string, alias: string, key: string) =>
    backendJson(`${backendBase()}/api/settings/api-keys`, jsonInit('POST', { provider, alias, key }))
      .then(parseModelSettings));
  for (const provider of ['Claude', 'Codex', 'Antigravity']) {
    const name = provider.toLowerCase();
    const channel = `settings:${name}-accounts`;
    const url = () => `${backendBase()}/api/settings/${name}-accounts`;
    const prefix = `${name}-account-`;
    const accountId = (laneId: unknown) => {
      if (typeof laneId !== 'string' || !laneId.startsWith(prefix)) throw new Error(`Invalid ${provider} account`);
      const id = laneId.slice(prefix.length);
      if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id)) throw new Error(`Invalid ${provider} account`);
      return id;
    };
    const checkLabel = (label: unknown) => {
      if (typeof label !== 'string' || label.trim() === '' || label.length > 80) throw new Error(`Invalid ${provider} account name`);
    };
    if (provider === 'Antigravity') {
      ipcMain.handle(`${channel}:add`, (_event, label: unknown, workspaceId?: string) => {
        checkLabel(label);
        return backendJson(url(), jsonInit('POST', { label, workspaceId })).then(parseModelSettings);
      });
    }
    else {
      ipcMain.handle(`${channel}:add`, (_event, label: unknown, email: unknown, workspaceId?: string) => {
        checkLabel(label);
        if (typeof email !== 'string' || email.trim() === '' || email.length > 254) throw new Error(`Invalid ${provider} account email`);
        return backendJson(url(), jsonInit('POST', { label, email, workspaceId })).then(parseModelSettings);
      });
      ipcMain.handle(`${channel}:add-gateway`, (_event, label: unknown, gatewayUrl: unknown, token: unknown, workspaceId?: string) => {
        checkLabel(label);
        if (typeof gatewayUrl !== 'string' || gatewayUrl.trim() === '' || gatewayUrl.length > 2048) throw new Error('Invalid gateway URL');
        if (typeof token !== 'string' || token.trim() === '') throw new Error('Invalid gateway token');
        return backendJson(`${url()}/gateway`, jsonInit('POST', { label, gatewayUrl, token, workspaceId })).then(parseModelSettings);
      });
    }
    ipcMain.handle(`${channel}:restrict`, (_event, laneId: unknown, workspaceId: unknown) => {
      const id = accountId(laneId);
      if (typeof workspaceId !== 'string' || workspaceId.trim() === '') throw new Error('Invalid workspace');
      return backendJson(`${url()}/${id}/workspace`, jsonInit('PUT', { workspaceId })).then(parseModelSettings);
    });
    ipcMain.handle(`${channel}:remove`, (_event, laneId: unknown) =>
      backendJson(`${url()}/${accountId(laneId)}`, { method: 'DELETE' }).then(parseModelSettings));
  }
  ipcMain.handle('settings:api-keys:remove', (_event, alias: string) =>
    backendJson(`${backendBase()}/api/settings/api-keys/${encodeURIComponent(alias)}`, {
      method: 'DELETE',
    }).then(parseModelSettings));
  const mcpServersUrl = (event: Electron.IpcMainInvokeEvent) => {
    if (!mainWindow || event.sender !== mainWindow.webContents || event.senderFrame !== mainWindow.webContents.mainFrame) {
      throw new Error('MCP servers can only be managed from Shifting.');
    }
    return `${backendBase()}/api/settings/mcp-servers`;
  };
  ipcMain.handle('mcp:list', (event, workspaceId?: string) =>
    backendJson(mcpServersUrl(event) + (workspaceId === undefined ? '' : `?${new URLSearchParams({ workspaceId })}`)).then(parseMcpServers));
  ipcMain.handle('mcp:save', (event, id: string | null, input: McpServerInput) =>
    backendJson(mcpServersUrl(event) + (id === null ? '' : `/${mcpServerId(id)}`), jsonInit(id === null ? 'POST' : 'PUT', input)).then(parseMcpServers));
  ipcMain.handle('mcp:remove', (event, id: string) =>
    backendJson(`${mcpServersUrl(event)}/${mcpServerId(id)}`, { method: 'DELETE' }).then(parseMcpServers));
  ipcMain.handle('mcp:lanes', (event, serverIds?: string[], laneId?: string) => {
    const query = new URLSearchParams();
    serverIds?.forEach(id => query.append('serverId', mcpServerId(id)));
    if (laneId !== undefined) query.set('laneId', mcpLaneId(laneId));
    return backendJson(`${mcpServersUrl(event)}/lanes?${query}`).then(parseMcpLanes);
  });
  const sourceLimitsUrl = (event: Electron.IpcMainInvokeEvent, path = '', query: Record<string, string> = {}) => {
    if (!mainWindow || event.sender !== mainWindow.webContents || event.senderFrame !== mainWindow.webContents.mainFrame) {
      throw new Error('Repositories can only be chosen from Shifting.');
    }
    return `${backendBase()}/api/settings/source-limits${path}?${new URLSearchParams(query)}`;
  };
  ipcMain.handle('source-limits:list', event => limitsOr(null, backendJson(sourceLimitsUrl(event)).then(parseSourceLimits)));
  ipcMain.handle('source-limits:save', (event, limit: Omit<SourceLimitDto, 'host'>) => backendJson(sourceLimitsUrl(event), jsonInit('PUT', limit)).then(parseSourceLimits));
  ipcMain.handle('source-limits:remove', (event, kind: string, id: string) =>
    backendJson(sourceLimitsUrl(event, '', { kind, id }), { method: 'DELETE' }).then(parseSourceLimits));
  ipcMain.handle('source-limits:remove-all', event => backendJson(sourceLimitsUrl(event, '/all'), { method: 'DELETE' }).then(parseSourceLimits));
  ipcMain.handle('source-limits:tasks', (event, kind: string, id: string) => backendJson(sourceLimitsUrl(event, '/tasks', { kind, id })).then(parseSourceTasks));
  ipcMain.handle('source-limits:public', event => backendJson(sourceLimitsUrl(event, '/public')).then(parseRepositoryIds));
  ipcMain.handle('source-limits:closed', (event, address: string) => closedRepositories(sourceLimitsUrl(event, '/closed', { address })));
  const mcpLaneUrl = (event: Electron.IpcMainInvokeEvent, serverId: string, laneId: string, action: string) =>
    `${mcpServersUrl(event)}/${mcpServerId(serverId)}/lanes/${mcpLaneId(laneId)}/${action}`;
  ipcMain.handle('mcp:sign-in', async (event, serverId: string, laneId: string) => {
    // The server's sign-in page opens as a web page here; its last step returns to the agent's local port.
    browserTabs.open(mcpAuthorizationUrl(await backendJson(mcpLaneUrl(event, serverId, laneId, 'sign-in'), { method: 'POST' })));
    mainWindow?.focus();
  });
  ipcMain.handle('mcp:cancel-sign-in', (event, serverId: string, laneId: string) =>
    backendJson(mcpLaneUrl(event, serverId, laneId, 'cancel-sign-in'), { method: 'POST' }).then(parseMcpLanes));
  ipcMain.handle('mcp:sign-out', (event, serverId: string, laneId: string) =>
    backendJson(mcpLaneUrl(event, serverId, laneId, 'sign-out'), { method: 'POST' }).then(parseMcpLanes));
  const slackUrl = (event: Electron.IpcMainInvokeEvent, action = '') => {
    if (!mainWindow || event.sender !== mainWindow.webContents || event.senderFrame !== mainWindow.webContents.mainFrame) {
      throw new Error('Slack can only be managed from Shifting.');
    }
    return `${backendBase()}/api/slack${action}`;
  };
  ipcMain.handle('slack:get', event => backendJson(slackUrl(event)).then(parseSlackView));
  ipcMain.handle('slack:profile', (event, serverId: unknown) =>
    backendJson(slackUrl(event, `/workspaces/${mcpServerId(serverId)}/profile`), { method: 'POST' }).then(parseSlackView));
  ipcMain.handle('slack:sign-out', (event, serverId: unknown) =>
    backendJson(slackUrl(event, `/workspaces/${mcpServerId(serverId)}/sign-out`), { method: 'POST' }).then(parseSlackView));
  ipcMain.handle('slack:add', event => backendJson(slackUrl(event, '/workspaces'), { method: 'POST' }).then(parseSlackView));
  ipcMain.handle('slack:add-codex', (event, agent: unknown) => {
    const choice = slackAgentChoice(agent);
    if (choice === null) throw new Error('Choose a Codex account');
    return backendJson(slackUrl(event, '/workspaces/codex'), jsonInit('POST', choice)).then(parseSlackView);
  });
  ipcMain.handle('slack:remove', (event, serverId: unknown) =>
    backendJson(slackUrl(event, `/workspaces/${mcpServerId(serverId)}/remove`), { method: 'POST' }).then(parseSlackView));
  ipcMain.handle('slack:remove-all', event => backendJson(slackUrl(event, '/remove-all'), { method: 'POST' }).then(parseSlackView));
  ipcMain.handle('slack:agent', (event, serverId: unknown, agent: unknown) =>
    backendJson(slackUrl(event, `/workspaces/${mcpServerId(serverId)}/agent`), jsonInit('PUT', { agent: slackAgentChoice(agent) })).then(parseSlackView));
  ipcMain.handle('slack:cards', event => backendJson(slackUrl(event, '/cards')).then(parseSlackCards));
  ipcMain.handle('slack-group:settings', event => backendJson(slackUrl(event, '/group/settings')).then(parseSlackGroupSettings));
  ipcMain.handle('slack-group:update', async (event, team: unknown, change: unknown) => {
    await backendJson(slackUrl(event, `/group/settings/${slackId(team)}`), jsonInit('PUT', slackGroupChange(change)));
  });
  ipcMain.handle('slack-group:channels', async (_event, team: unknown) => parseSlackGroupChannels(await slackGroup.channels(slackId(team))));
  // Points the workspace's Slack page at the conversation, for Open in Slack and Put in Slack.
  ipcMain.handle('slack-group:open', async (_event, team: unknown, channel: unknown, threadTs: unknown) => {
    const workspace = slackId(team);
    const pages = browserTabs.typedPages('slack');
    const page = pages.find(found => pageTeam(found.contents.getURL()) === workspace) ?? pages[0];
    if (!page) throw new Error('Add a Slack page to a group first.');
    const address = conversationAddress(workspace, slackId(channel), threadTs == null ? null : slackTs(threadTs));
    // ponytail: loading the address reloads Slack's app, a few seconds; use Slack's own in-page routing if that wait matters.
    if (page.contents.getURL() !== address) await browserTabs.navigate(page.id, address);
    return page.id;
  });
  ipcMain.handle('slack-group:fill', async (_event, tabId: unknown, text: unknown, thread: unknown) => {
    const page = browserTabs.typedPages('slack').find(found => found.id === tabId);
    if (!page) throw new Error('The Slack page closed.');
    if (typeof text !== 'string' || text.trim() === '' || text.length > 5000) throw new Error('A reply has 1 to 5000 characters');
    await fillSlackBox(page.contents, text, thread === true);
  });
  ipcMain.handle('slack-group:picture', (_event, url: unknown) => {
    if (typeof url !== 'string') throw new Error('That isn\'t a Slack picture.');
    return slackGroup.picture(url);
  });
  // Check now reads every workspace the Slack pages are signed in to, then shows the cards after it.
  ipcMain.handle('slack:check', async event => {
    await slackGroup.checkAll();
    return parseSlackCards(await backendJson(slackUrl(event, '/cards')));
  });
  // A card's thread is read in its workspace's Slack page; the backend keeps a copy for Polish, a hand-off and the rest.
  ipcMain.handle('slack:thread', async (event, channelId: unknown, threadTs: unknown, team: unknown) => {
    const thread = await slackGroup.thread(slackTeam(team), slackId(channelId), slackTs(threadTs));
    await backendJson(slackUrl(event, '/group/thread'), jsonInit('POST', { team, threadTs: slackTs(threadTs), ...thread }));
    return thread;
  });
  ipcMain.handle('slack:pictures', (_event, shown: unknown) => slackGroup.pictures(slackFaces(shown)));
  ipcMain.handle('slack:polish', (event, reply: unknown) =>
    backendJson(slackUrl(event, '/polish'), jsonInit('POST', slackReply(reply))).then(parseSlackPolished));
  ipcMain.handle('slack:summary', (event, card: unknown) =>
    backendJson(slackUrl(event, '/summary'), jsonInit('POST', { card: slackCard(card) })).then(parseSlackPolished));
  ipcMain.handle('slack:answer-reply', (event, card: unknown) =>
    backendJson(slackUrl(event, '/answer-reply'), jsonInit('POST', { card: slackCard(card) })).then(parseSlackPolished));
  ipcMain.handle('slack:ticket-draft', (event, card: unknown) =>
    backendJson(slackUrl(event, '/ticket-draft'), jsonInit('POST', { card: slackCard(card) })).then(parseSlackTicketDraft));
  ipcMain.handle('slack:ticket', (event, card: unknown, ticket: unknown) =>
    backendJson(slackUrl(event, '/ticket'), jsonInit('POST', { card: slackCard(card), ticket: slackTicketRequest(ticket) })).then(parseSlackTicketCreated));
  ipcMain.handle('slack:jira-types', (event, connectionId: unknown, cloudId: unknown, project: unknown) =>
    backendJson(slackUrl(event, `/jira-types?${new URLSearchParams({ connectionId: String(connectionId), cloudId: String(cloudId), project: String(project) })}`)));
  // Posts through the workspace's Slack page, as the user.
  ipcMain.handle('slack:send', (_event, send: unknown) => {
    const checked = slackSend(send);
    return slackGroup.post(checked.team, checked.channelId, checked.threadTs, checked.text, undefined, (checked.files ?? []).map(waitingFile));
  });
  ipcMain.handle('settings:agent-skills', () =>
    backendJson(`${backendBase()}/api/settings/agent-skills`).then(parseAgentSkills));
  ipcMain.handle('settings:agent-skills:add', (_event, skill: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-skills`, jsonInit('POST', parseAgentSkillInput(skill)))
      .then(parseAgentSkills));
  ipcMain.handle('settings:agent-skills:update', (_event, id: string, skill: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-skills/${encodeURIComponent(id)}`, jsonInit('PUT', parseAgentSkillInput(skill)))
      .then(parseAgentSkills));
  ipcMain.handle('settings:agent-skills:remove', (_event, id: string) =>
    backendJson(`${backendBase()}/api/settings/agent-skills/${encodeURIComponent(id)}`, { method: 'DELETE' })
      .then(parseAgentSkills));
  // The text goes as typed: the backend reads the rule and says why when it is not one.
  const ruleBody = (text: unknown) => ({ text: typeof text === 'string' ? text : '' });
  ipcMain.handle('settings:agent-rules', () =>
    backendJson(`${backendBase()}/api/settings/agent-rules`).then(parseAgentRules));
  ipcMain.handle('settings:agent-rules:check', (_event, text: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/check`, jsonInit('POST', ruleBody(text)))
      .then(rule => parseAgentRuleDefinition(rule)));
  ipcMain.handle('settings:agent-rules:add', (_event, text: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules`, jsonInit('POST', ruleBody(text))).then(parseAgentRules));
  ipcMain.handle('settings:agent-rules:update', (_event, id: string, text: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}`, jsonInit('PUT', ruleBody(text))).then(parseAgentRules));
  ipcMain.handle('settings:agent-rules:on', (_event, id: string, step: unknown, version: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}/on`, jsonInit('POST', { step, version })).then(parseAgentRules));
  ipcMain.handle('settings:agent-rules:remove', (_event, id: string) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}`, { method: 'DELETE' }).then(parseAgentRules));
  ipcMain.handle('settings:agent-rules:tallies', (_event, days: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/tallies?days=${Number(days)}`).then(parseRuleTallies));
  ipcMain.handle('settings:agent-rules:runs', (_event, id: string) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}/runs`).then(parseAgentRuleRuns));
  for (const step of ['watch', 'not-now', 'restore'] as const) {
    ipcMain.handle(`settings:agent-rules:${step}`, (_event, id: string) =>
      backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}/${step}`, { method: 'POST' }).then(parseAgentRules));
  }
  ipcMain.handle('settings:agent-rules:dismiss', (_event, id: string, key: unknown) =>
    backendJson(`${backendBase()}/api/settings/agent-rules/${encodeURIComponent(id)}/dismiss`, jsonInit('POST', { key: String(key) })).then(parseAgentRules));
  ipcMain.handle('settings:quiet-hours', () =>
    backendJson(`${backendBase()}/api/settings/quiet-hours`));
  ipcMain.handle('settings:quiet-hours:save', (_event, quietHours: unknown) =>
    backendJson(`${backendBase()}/api/settings/quiet-hours`, jsonInit('PUT', quietHours)));
  ipcMain.handle('lid-closed:status', () => backendJson(`${backendBase()}/api/lid-closed`).then(parseLidClosedStatus));
  ipcMain.handle('lid-closed:mode', (_event, mode: unknown) => saveLidClosedMode(mode));
  ipcMain.handle('lid-closed:allow', async (_event, mode: unknown) => {
    if (!isLidClosedMode(mode)) throw new Error('Invalid lid setting');
    await askSleepPermission('allow', "macOS didn't change the sleep setting, so this Mac still sleeps when you close the lid.");
    return saveLidClosedMode(mode);
  });
  ipcMain.handle('lid-closed:remove', async () => {
    await askSleepPermission('remove', "macOS didn't remove the permission.");
    return saveLidClosedMode('SLEEP');
  });
  ipcMain.handle('settings:development-automation', () =>
    backendJson(`${backendBase()}/api/settings/development-automation`).then(value => parseDevelopmentAutomation(value)));
  ipcMain.handle('settings:development-automation:save', (_event, setting: unknown) =>
    backendJson(`${backendBase()}/api/settings/development-automation`, jsonInit('PUT', parseDevelopmentAutomation(setting)))
      .then(value => parseDevelopmentAutomation(value)));
  ipcMain.handle('settings:app', () =>
    backendJson(`${backendBase()}/api/settings/app`));
  ipcMain.handle('settings:app:save', (_event, preferences: unknown) =>
    backendJson<AppPreferencesDto>(`${backendBase()}/api/settings/app`, jsonInit('PUT', preferences)).then(applyAppearance));
  ipcMain.handle('settings:setup', () => backendJson(`${backendBase()}/api/settings/setup`));
  ipcMain.handle('settings:setup:save', (_event, preferences: unknown) =>
    backendJson(`${backendBase()}/api/settings/setup`, jsonInit('PUT', preferences)));

  ipcMain.handle('backport-chains:list', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/backport-chains`)));
  ipcMain.handle('backport-chains:start', (_event, workspaceId: string, request: { sourceWorkspaceId: string; number: number; destinations: string[]; sourceHops: number[] }) =>
    backendJson(workspaceUrl(workspaceId, `/backport-chains`), jsonInit('POST', request)));
  ipcMain.handle('backport-chains:source', (_event, workspaceId: string, id: string, selection: { version: number; hopIndex: number; oldest: string; newest: string }) =>
    backendJson(workspaceUrl(workspaceId, `/backport-chains/${encodeURIComponent(id)}/source`), jsonInit('POST', selection)));
  for (const action of ['stop', 'resume'] as const) {
    ipcMain.handle(`backport-chains:${action}`, (_event, workspaceId: string, id: string) =>
      backendJson(workspaceUrl(workspaceId, `/backport-chains/${encodeURIComponent(id)}/${action}`), { method: 'POST' }));
  }
  ipcMain.handle('workspaces:linked-work', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/linked-work`)));
  ipcMain.handle('workspaces:linked-work:start', (_event, workspaceId: string, linkId: string, choice: LinkedWorkChoice) =>
    backendJson(workspaceUrl(workspaceId, `/linked-work/${encodeURIComponent(linkId)}/start`), jsonInit('POST', choice)));
  for (const action of ['decline', 'continue', 'stop-waiting'] as const) {
    ipcMain.handle(`workspaces:linked-work:${action}`, (_event, workspaceId: string, linkId: string) =>
      backendJson(workspaceUrl(workspaceId, `/linked-work/${encodeURIComponent(linkId)}/${action}`), { method: 'POST' }));
  }
  ipcMain.handle('workspaces:related-request', (_event, workspaceId: string, taskId: string) =>
    backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/related-request`)));
  ipcMain.handle('workspaces:related-pull-requests', (_event, workspaceId: string, taskId: string) =>
    backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/related-pull-requests`)));
  ipcMain.handle('workspaces:related-pull-requests:link', (_event, workspaceId: string, taskId: string, repo: string, number: number) =>
    backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/linked-pull-requests`), jsonInit('POST', { repo, number })));
  ipcMain.handle('workspaces:related-pull-requests:unlink', (_event, workspaceId: string, taskId: string, repo: string, number: number) =>
    backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/linked-pull-requests?repo=${encodeURIComponent(repo)}&number=${number}`),
      { method: 'DELETE' }));
  ipcMain.handle('workspaces:pull-request:ticket-news', (_event, workspaceId: string, number: number, automatic: boolean) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/ticket-news${automatic ? '?automatic=true' : ''}`)));
  ipcMain.handle('workspaces:relationships', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/relationships`)));
  ipcMain.handle('workspaces:relationships:save', (_event, workspaceId: string, relationship: import('./types').WorkspaceRelationshipDto) =>
    backendJson(workspaceUrl(workspaceId, `/relationships`),
      jsonInit('PUT', relationship)));
  ipcMain.handle('workspaces:relationships:remove', (_event, workspaceId: string, destinationId: string) =>
    backendJson(workspaceUrl(workspaceId, `/relationships/${encodeURIComponent(destinationId)}`),
      { method: 'DELETE' }));
  ipcMain.handle('workspaces:settings', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/settings`)));
  const contextBuildUrl = (workspaceId: string) => workspaceUrl(workspaceId, `/repository-context/build`);
  ipcMain.handle('repository-context:build:get', (_event, workspaceId: string) =>
    backendJson(contextBuildUrl(workspaceId)).then(value => parseContextBuildView(value, workspaceId)));
  const specCheckUrl = (workspaceId: string) => workspaceUrl(workspaceId, `/repository-context/spec-checks`);
  ipcMain.handle('repository-context:spec-checks:get', (_event, workspaceId: string) =>
    backendJson(specCheckUrl(workspaceId)).then(parseContextSpecChecks));
  ipcMain.handle('repository-context:spec-checks:modules', (_event, workspaceId: string) =>
    backendJson(`${specCheckUrl(workspaceId)}/modules`).then(parseContextSpecModules));
  ipcMain.handle('repository-context:spec-checks:sources', (_event, workspaceId: string, directory: unknown) =>
    backendJson(`${specCheckUrl(workspaceId)}/sources?${new URLSearchParams({ directory: parseSpecCheckDirectory(directory) })}`)
      .then(parseContextSpecSources));
  ipcMain.handle('repository-context:spec-checks:start', (_event, workspaceId: string, request: unknown) =>
    backendJson(specCheckUrl(workspaceId), jsonInit('POST', parseStartContextSpecCheckRequest(request)))
      .then(value => parseContextSpecCheckStarted(value, workspaceId)));
  ipcMain.handle('repository-context:spec-checks:dismiss', (_event, workspaceId: string, checkId: string, candidateId: string, request: unknown) =>
    backendJson(`${specCheckUrl(workspaceId)}/${encodeURIComponent(checkId)}/candidates/${encodeURIComponent(candidateId)}/dismiss`,
      jsonInit('POST', parseDismissContextSpecFindingRequest(request))).then(parseContextSpecCheck));
  const memoryUrl = (workspaceId: string, path = '') => workspaceUrl(workspaceId, `/memory${path}`);
  ipcMain.handle('memory:needs', (_event, workspaceId: string) => backendJson<number>(memoryUrl(workspaceId, '/needs')));
  ipcMain.handle('memory:page', (_event, workspaceId: string) => backendJson(memoryUrl(workspaceId)).then(parseMemoryPage));
  ipcMain.handle('memory:edit', (_event, workspaceId: string, memoryId: unknown, expectedVersion: unknown, title: unknown, text: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}`),
      jsonInit('PATCH', { expectedVersion: parseMemoryVersion(expectedVersion), title: parseMemoryTitle(title), text: parseMemoryText(text) }))
      .then(parseMemoryPage));
  ipcMain.handle('memory:restore', (_event, workspaceId: string, memoryId: unknown, expectedVersion: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}/restore`), jsonInit('POST', { expectedVersion: parseMemoryVersion(expectedVersion) })).then(parseMemoryPage));
  ipcMain.handle('memory:keep', (_event, workspaceId: string, memoryId: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}/keep`), { method: 'POST' }).then(parseMemoryPage));
  ipcMain.handle('memory:delete', (_event, workspaceId: string, memoryId: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}`), { method: 'DELETE' }).then(parseMemoryPage));
  ipcMain.handle('memory:undo-remember', (_event, workspaceId: string, memoryId: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}/undo-remember`), { method: 'POST' }).then(parseMemoryPage));
  ipcMain.handle('memory:undo-delete', (_event, workspaceId: string, memoryId: unknown) =>
    backendJson(memoryUrl(workspaceId, `/${parseMemoryId(memoryId)}/undo-delete`), { method: 'POST' }).then(parseMemoryPage));
  ipcMain.handle('memory:switches', (_event, workspaceId: string, switches: unknown) =>
    backendJson(memoryUrl(workspaceId, '/switches'), jsonInit('PUT', parseMemorySwitches(switches))).then(parseMemoryPage));
  ipcMain.handle('memory:outcome', (_event, workspaceId: string, key: unknown, hidden: unknown) =>
    backendJson(memoryUrl(workspaceId, '/outcomes'), jsonInit('PUT', parseOutcomeHide(key, hidden))).then(parseMemoryPage));
  ipcMain.handle('memory:harvest', (_event, workspaceId: string, request: unknown) =>
    backendJson(memoryUrl(workspaceId, '/harvest'), jsonInit('POST', parseStartMemoryHarvestRequest(request))).then(value => parseMemoryHarvestStarted(value, workspaceId)));
  ipcMain.handle('memory:guides', (_event, workspaceId: string, request: unknown) =>
    backendJson(memoryUrl(workspaceId, '/guides'), jsonInit('POST', parseStartMemoryRunRequest(request))).then(value => parseMemoryGuidesRead(value, workspaceId)));
  ipcMain.handle('memory:fold', (_event, workspaceId: string, request: unknown) =>
    backendJson(memoryUrl(workspaceId, '/folds'), jsonInit('POST', parseStartMemoryRunRequest(request))).then(value => parseMemoryFoldStarted(value, workspaceId)));
  ipcMain.handle('memory:unfold', (_event, workspaceId: string, foldId: unknown) =>
    backendJson(memoryUrl(workspaceId, `/folds/${parseFoldId(foldId)}/undo`), { method: 'POST' }).then(parseMemoryPage));
  ipcMain.handle('memory:daily-learning', () => backendJson(`${backendBase()}/api/memory/daily-learning`).then(parseDailyLearning));
  ipcMain.handle('memory:daily-learning:save', (_event, cap: unknown) =>
    backendJson(`${backendBase()}/api/memory/daily-learning`, jsonInit('PUT', { cap: parseDailyCap(cap) })).then(parseDailyLearning));
  ipcMain.handle('memory:pulls', (_event, workspaceId: string, query: unknown) =>
    backendJson(memoryUrl(workspaceId, `/pulls?${new URLSearchParams({ q: parseMemoryPullQuery(query) })}`)).then(parseMemoryPulls));
  const replayUrl = (path = '') => `${backendBase()}/api/agent-review/replays${path}`;
  ipcMain.handle('replay:list', (_event, workspaceId: string) =>
    backendJson(`${replayUrl()}?workspaceId=${encodeURIComponent(workspaceId)}`).then(parseReplays));
  // A start reads GitHub, fetches the replayed head and starts two reviews, which can outlast the usual minute.
  ipcMain.handle('replay:start', (_event, workspaceId: string, request: unknown) =>
    backendJson(replayUrl(), { ...jsonInit('POST', { workspaceId, ...parseStartReplayRequest(request) }), signal: AbortSignal.timeout(15 * 60_000) })
      .then(parseReplay));
  ipcMain.handle('replay:mark', (_event, workspaceId: string, replayId: unknown, request: unknown) =>
    backendJson(replayUrl(`/${parseReplayId(replayId)}/marks`), jsonInit('PUT', { workspaceId, ...parseMarkReplayRequest(request) })).then(parseReplay));
  ipcMain.handle('replay:delete', (_event, workspaceId: string, replayId: unknown) =>
    backendJson(`${replayUrl(`/${parseReplayId(replayId)}`)}?workspaceId=${encodeURIComponent(workspaceId)}`, { method: 'DELETE' }));
  ipcMain.handle('repository-context:build:stop', (_event, workspaceId: string, taskId: string) =>
    backendJson(contextBuildUrl(workspaceId) + '/stop', jsonInit('POST', { taskId })).then(value => parseContextBuildView(value, workspaceId)));
  ipcMain.handle('repository-context:build:stop-impact', (_event, workspaceId: string, taskId: string) =>
    backendJson(taskUrl(taskId, '/runtime/stop-impact', { workspaceId })).then(parseAgentRuntimeStopImpact));
  ipcMain.handle('repository-context:build:stop-runtime', (_event, workspaceId: string, taskId: string, generation: string) =>
    backendJson(taskUrl(taskId, '/runtime/stop', { workspaceId }), jsonInit('POST', { generation })).then(() => backendJson(contextBuildUrl(workspaceId))).then(value => parseContextBuildView(value, workspaceId)));
  ipcMain.handle('repository-context:build:fail', (_event, workspaceId: string, taskId: string, reason: string) =>
    backendJson(taskUrl(taskId, '/mark-failed', { workspaceId }), jsonInit('POST', { reason })).then(() => backendJson(contextBuildUrl(workspaceId))).then(value => parseContextBuildView(value, workspaceId)));
  ipcMain.handle('repository-context:build:cleanup', (_event, workspaceId: string, taskId: string) =>
    backendJson(taskUrl(taskId, '/cleanup', { workspaceId }), jsonInit('POST', {  })).then(() => backendJson(contextBuildUrl(workspaceId))).then(value => parseContextBuildView(value, workspaceId)));
  ipcMain.handle('workspaces:commits-target:set', (_event, workspaceId: string, branch: string) =>
    backendJson(
      workspaceUrl(workspaceId, `/commits-target`),
      jsonInit('PUT', { branch }),
    ));
  ipcMain.handle('workspaces:commits-target:clear', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/commits-target`), { method: 'DELETE' }));
  ipcMain.handle('workspaces:reviewer:set', (_event, workspaceId: string, on: boolean) =>
    backendJson(workspaceUrl(workspaceId, `/reviewer`), jsonInit('PUT', { on })));
  ipcMain.handle('workspaces:sign-in:set', (_event, workspaceId: string, command: string, hours: number) =>
    backendJson(workspaceUrl(workspaceId, `/sign-in`), jsonInit('PUT', { command, hours })));
  // Waits for the browser login, which the backend gives up on after 10 minutes.
  ipcMain.handle('workspaces:sign-in:run', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/sign-in/run`), { method: 'POST', signal: AbortSignal.timeout(15 * 60_000) }));
  ipcMain.handle('workspaces:rename', (_event, workspaceId: string, name: string) =>
    backendJson(workspaceUrl(workspaceId), jsonInit('PATCH', { name })));
  ipcMain.handle('workspaces:agent-model:set', (
    _event,
    workspaceId: string,
    type: string,
    configId: string,
    model: string,
    effort: string | null,
  ) => backendJson(
    workspaceUrl(workspaceId, `/agent-model/${encodeURIComponent(type)}`),
    jsonInit('PUT', { configId, model, effort }),
  ));
  ipcMain.handle('workspaces:agent-model:clear', (_event, workspaceId: string, type: string) =>
    backendJson(
      workspaceUrl(workspaceId, `/agent-model/${encodeURIComponent(type)}`),
      { method: 'DELETE' },
    ));
  // Recent is local-only: every read answers from SQLite, so these stay
  // useful with the network off.
  ipcMain.handle('recent:list', (_event, query: RecentFilterQuery) =>
    backendJson(`${backendBase()}/recent?${new URLSearchParams({
      ...(query.from ? { from: query.from } : {}),
      ...(query.to ? { to: query.to } : {}),
      ...(query.types?.length ? { types: query.types.join(',') } : {}),
      ...(query.action ? { action: query.action } : {}),
      ...(query.workspace ? { workspace: query.workspace } : {}),
      ...(query.changedSinceRead ? { changedSinceRead: 'true' } : {}),
      ...(query.text ? { text: query.text } : {}),
      ...(query.cursor ? { cursor: query.cursor } : {}),
    })}`));
  ipcMain.handle('recent:search', (_event, query: string, limit: number) =>
    backendJson(`${backendBase()}/recent/search?${new URLSearchParams({ q: query ?? '', limit: String(limit) })}`));
  ipcMain.handle('recent:words', (_event, query: string, limit: number) =>
    backendJson(`${backendBase()}/recent/words?${new URLSearchParams({ q: query ?? '', limit: String(limit) })}`));
  ipcMain.handle('recent:changes', () => backendJson(`${backendBase()}/recent/changes`));
  ipcMain.handle('agenda:today', sharedRead((workspaceId: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today${typeof workspaceId === 'string' && workspaceId !== '' ? `?workspaceId=${encodeURIComponent(workspaceId)}` : ''}`,
      { headers: agentHeaders() })));
  ipcMain.handle('agenda:plan', sharedRead(() => backendJson(`${backendBase()}/api/agenda/plan`, { headers: agentHeaders() })));
  ipcMain.handle('agenda:mark', (_event, ref: unknown, mark: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today/marks`, jsonInit('PUT', { ref, mark: mark === 'DONE' || mark === 'TOMORROW' || mark === 'LESS' ? mark : null }, agentHeaders())));
  ipcMain.handle('agenda:start', (_event, ref: string, choice: unknown, update: boolean, words?: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today/start`, jsonInit('POST', { ref, choice, update: update === true, words: typeof words === 'string' ? words : undefined },
      agentHeaders())));
  ipcMain.handle('agenda:opened', (_event, ref: unknown) => backendJson(`${backendBase()}/api/agenda/today/opened`, jsonInit('POST', { ref }, agentHeaders())));
  ipcMain.handle('home:decisions', () => backendJson(`${backendBase()}/api/home/decisions`, { headers: agentHeaders() }));
  ipcMain.handle('home:timeline:save', (_event, events: unknown) =>
    backendJson(`${backendBase()}/api/home/timeline`, jsonInit('POST', events, agentHeaders())));
  ipcMain.handle('home:timeline', (_event, work: string, story?: boolean) =>
    backendJson(`${backendBase()}/api/home/timeline?work=${encodeURIComponent(work)}${story === true ? '&story=true' : ''}`, { headers: agentHeaders() }));
  ipcMain.handle('home:timelines', () => backendJson(`${backendBase()}/api/home/timelines`, { headers: agentHeaders() }));
  ipcMain.handle('home:pull-decisions', sharedRead(() => backendJson(`${backendBase()}/api/home/pull-decisions`, { headers: agentHeaders() })));
  ipcMain.handle('home:assistant-finished', () => backendJson(`${backendBase()}/api/home/assistant-finished`, { headers: agentHeaders() }));
  ipcMain.handle('home:told-task', (_event, task: unknown, told: unknown) =>
    backendJson(`${backendBase()}/api/home/told-tasks`, jsonInit('POST', { task, told: told === true }, agentHeaders())));
  ipcMain.handle('home:decided', (_event, decision: unknown) => backendJson(`${backendBase()}/api/home/decisions`, jsonInit('POST', decision, agentHeaders())));
  ipcMain.handle('home:card-thread', async (_event, card: unknown, create: unknown) => {
    if (typeof card !== 'string' || card === '') throw new Error('Invalid card.');
    const thread: unknown = create === true
      ? await backendJson(`${backendBase()}/api/home/card-threads`, jsonInit('POST', { card }, agentHeaders()))
      : await backendJson(`${backendBase()}/api/home/card-threads?card=${encodeURIComponent(card)}`, { headers: agentHeaders() });
    const id = thread !== null && typeof thread === 'object' ? (thread as { conversationId?: unknown }).conversationId : null;
    return typeof id === 'string' ? id : null;
  });
  ipcMain.handle('agenda:got-it', (_event, ref: unknown) => backendJson(`${backendBase()}/api/agenda/today/got-it`, jsonInit('POST', { ref }, agentHeaders())));
  ipcMain.handle('agenda:hold', (_event, ref: unknown, until: unknown, time: unknown, pullRef: unknown) => backendJson(`${backendBase()}/api/agenda/today/hold`,
    jsonInit('POST', { ref, until, time: typeof time === 'string' ? time : null, pullRef: typeof pullRef === 'string' ? pullRef : null }, agentHeaders())));
  ipcMain.handle('agenda:fix', (_event, ref: unknown, words?: unknown, answer?: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today/fix`, jsonInit('POST', { ref, words: typeof words === 'string' ? words : undefined,
      answer: typeof answer === 'string' ? answer : undefined }, agentHeaders())));
  ipcMain.handle('agenda:picks', () => backendJson(`${backendBase()}/api/agenda/picks`, { headers: agentHeaders() }));
  ipcMain.handle('assistant:lately', sharedRead(() => backendJson(`${backendBase()}/api/assistant/lately`, { headers: agentHeaders() })));
  ipcMain.handle('agenda:recap', sharedRead(() => backendJson(`${backendBase()}/api/agenda/recap`, { headers: agentHeaders() })));
  ipcMain.handle('assistant:growth', sharedRead(() => backendJson(`${backendBase()}/api/assistant/growth`, { headers: agentHeaders() })));
  ipcMain.handle('assistant:medals', sharedRead(() => backendJson(`${backendBase()}/api/assistant/medals`, { headers: agentHeaders() })));
  ipcMain.handle('assistant:medals:seen', () => backendJson(`${backendBase()}/api/assistant/medals/seen`, { method: 'POST', headers: agentHeaders() }));
  ipcMain.handle('agenda:worth', (_event, worth: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today/worth`, jsonInit('PUT', { worth: typeof worth === 'boolean' ? worth : null }, agentHeaders())));
  ipcMain.handle('agenda:lesson', (_event, keep: unknown, text: unknown) =>
    backendJson(`${backendBase()}/api/agenda/today/lesson`, jsonInit('PUT', { keep: keep === true, text: typeof text === 'string' ? text : null }, agentHeaders())));
  ipcMain.handle('agenda:picks:save', (_event, aims: unknown, muted: unknown, personalized: unknown) =>
    backendJson(`${backendBase()}/api/agenda/picks`, jsonInit('PUT', { aims, muted, personalized: personalized === true }, agentHeaders())));
  ipcMain.handle('agenda:aims:parts', (_event, area: unknown, sentence: unknown) =>
    backendJson(`${backendBase()}/api/agenda/aims/parts`, jsonInit('POST', { area, sentence }, agentHeaders())));
  ipcMain.handle('agenda:picks:undo-less', (_event, ref: unknown) =>
    backendJson(`${backendBase()}/api/agenda/picks/less?ref=${encodeURIComponent(String(ref))}`, { method: 'DELETE', headers: agentHeaders() }));
  ipcMain.handle('agenda:picks:reset', () => backendJson(`${backendBase()}/api/agenda/picks/reset`, { method: 'POST', headers: agentHeaders() }));
  ipcMain.handle('assistant:conversations', sharedRead(() => backendJson(`${backendBase()}/api/assistant/conversations`, { headers: agentHeaders() })));
  ipcMain.handle('assistant:calendar:conversations', () => backendJson(`${backendBase()}/api/assistant/calendar/conversations`, { headers: agentHeaders() }));
  ipcMain.handle('assistant:conversation', (_event, conversationId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/conversations/${encodeURIComponent(String(conversationId))}`, { headers: agentHeaders() }));
  ipcMain.handle('assistant:card-talk', (_event, conversationId: unknown, onScreen: unknown) =>
    backendJson(`${backendBase()}/api/assistant/conversations/${encodeURIComponent(String(conversationId))}/agents${typeof onScreen === 'string'
      ? `?${new URLSearchParams({ onScreen })}` : ''}`, { headers: agentHeaders() }));
  ipcMain.handle('assistant:send', (_event, conversationId: unknown, text: unknown, visible: unknown, onScreen: unknown, key: unknown, shared: unknown, ask: unknown,
    intent: unknown, target: unknown, files: { id: string; title: string }[] = [], typed: unknown) => {
    const message = { conversationId, text, typed, visible, onScreen, key, shared, ask, intent, target };
    return backendJson(`${backendBase()}/api/assistant/messages`, withFiles(message, files, agentHeaders()));
  });
  ipcMain.handle('assistant:stop', (_event, conversationId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/stop`, jsonInit('POST', { conversationId }, agentHeaders())));
  ipcMain.handle('assistant:retry', (_event, conversationId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/retry`, jsonInit('POST', { conversationId }, agentHeaders())));
  ipcMain.handle('assistant:answered', (_event, conversationId: unknown, approvalId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/answers`, jsonInit('POST', { conversationId, approvalId }, agentHeaders())));
  ipcMain.handle('assistant:drafted', (_event, conversationId: unknown, itemId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/drafts`, jsonInit('POST', { conversationId, itemId }, agentHeaders())));
  ipcMain.handle('assistant:start-draft', (_event, conversationId: unknown, itemId: unknown, words: unknown, notes: unknown) =>
    backendJson(`${backendBase()}/api/assistant/task-drafts`, jsonInit('POST', { conversationId, itemId, words, notes }, agentHeaders())));
  ipcMain.handle('assistant:pull-acted', (_event, conversationId: unknown, ref: unknown, action: unknown) =>
    backendJson(`${backendBase()}/api/assistant/pull-actions`, jsonInit('POST', { conversationId, ref, action }, agentHeaders())));
  ipcMain.handle('assistant:rule', (_event, conversationId: unknown, itemId: unknown, text: unknown) =>
    backendJson(`${backendBase()}/api/assistant/rules`, jsonInit('POST', { conversationId, itemId, text }, agentHeaders())));
  ipcMain.handle('assistant:preference', (_event, conversationId: unknown, itemId: unknown, text: unknown) =>
    backendJson(`${backendBase()}/api/assistant/preferences`, jsonInit('POST', { conversationId, itemId, text }, agentHeaders())));
  ipcMain.handle('assistant:standards', (_event, conversationId: unknown, itemId: unknown, rules: unknown) =>
    backendJson(`${backendBase()}/api/assistant/standards`, jsonInit('POST', { conversationId, itemId, rules }, agentHeaders())));
  ipcMain.handle('assistant:slack', (_event, conversationId: unknown, itemId: unknown, sent: unknown) =>
    backendJson(`${backendBase()}/api/assistant/slack`, jsonInit('POST', { conversationId, itemId, sent: sent === true }, agentHeaders())));
  ipcMain.handle('assistant:comment', (_event, conversationId: unknown, itemId: unknown, text: unknown) =>
    backendJson(`${backendBase()}/api/assistant/comments`, jsonInit('POST', { conversationId, itemId, text }, agentHeaders())));
  ipcMain.handle('assistant:calendar', (_event, conversationId: unknown, itemId: unknown, answer: unknown) => {
    const chosen = typeof answer === 'object' && answer !== null ? answer as Record<string, unknown> : {};
    const { send, time, remind, subject, body, edited } = chosen;
    return backendJson(`${backendBase()}/api/assistant/calendar`, jsonInit('POST', { conversationId, itemId, send: send === true, time: typeof time === 'number' ? time : 0,
      remind: remind === true, subject: typeof subject === 'string' ? subject : null, body: typeof body === 'string' ? body : null, edited: edited === true }, agentHeaders()));
  });
  ipcMain.handle('assistant:calendar:undo', (_event, conversationId: unknown, itemId: unknown) =>
    backendJson(`${backendBase()}/api/assistant/calendar/undo`, jsonInit('POST', { conversationId, itemId }, agentHeaders())));
  ipcMain.handle('assistant:result-discussion', (_event, target: unknown, sourceTurnId: unknown, question: unknown, files?: AddedFile[]) =>
    backendJson(`${backendBase()}/api/assistant/result-discussions`, withFiles({ target, sourceTurnId, question }, files, agentHeaders())));
  ipcMain.handle('assistant:reply', (_event, conversationId: unknown, itemId: unknown, text: unknown, key: unknown, files?: AddedFile[]) =>
    backendJson(`${backendBase()}/api/assistant/replies`, withFiles({ conversationId, itemId, text, key }, files, agentHeaders())));
  ipcMain.handle('assistant:task-words', (_event, taskId: unknown, text: unknown, key: unknown, asked: unknown, files?: AddedFile[]) =>
    backendJson(`${backendBase()}/api/assistant/task-words`, withFiles({ taskId, text, key, asked: typeof asked === 'string' ? asked : null }, files, agentHeaders())));
  ipcMain.handle('assistant:ask-anyway', (_event, card: unknown) =>
    backendJson(`${backendBase()}/api/assistant/cards/ask-anyway`, jsonInit('POST', { card }, agentHeaders())));
  ipcMain.handle('notices:digests', (_event, notices: unknown) =>
    backendJson(`${backendBase()}/agent/notices/digests`, jsonInit('POST', Array.isArray(notices) ? notices : [], agentHeaders())));
  ipcMain.handle('settings:assistant', () => backendJson(`${backendBase()}/api/settings/assistant`, { headers: agentHeaders() }));
  ipcMain.handle('settings:assistant:save', (_event, permissions: unknown) => {
    const value = permissions as Partial<Record<'startTasks' | 'answerTasks' | 'changeWork' | 'changePullRequests' | 'decideForMe'
      | 'todayPicks' | 'readAsks' | 'quietFinishes', unknown>> | null;
    return backendJson(`${backendBase()}/api/settings/assistant`, jsonInit('PUT', {
      startTasks: value?.startTasks === true, answerTasks: value?.answerTasks === true, changeWork: value?.changeWork === true,
      changePullRequests: value?.changePullRequests === true, decideForMe: value?.decideForMe === true,
      todayPicks: value?.todayPicks === true, readAsks: value?.readAsks === true, quietFinishes: value?.quietFinishes === true,
    }, agentHeaders()));
  });
  ipcMain.handle('assistant:decisions', () => backendJson(`${backendBase()}/api/assistant/decisions`, { headers: agentHeaders() }));
  ipcMain.handle('assistant:decisions:move', (_event, kind: unknown, level: unknown) => {
    if (typeof kind !== 'string' || !/^[A-Z_]{1,40}$/.test(kind)) throw new Error('Invalid decision kind');
    if (level !== 'WATCH' && level !== 'SUGGEST' && level !== 'ACT') throw new Error('Invalid decision level');
    return backendJson(`${backendBase()}/api/assistant/decisions/${kind}`, jsonInit('PUT', { level }, agentHeaders()));
  });
  ipcMain.handle('assistant:decisions:wrong', (_event, target: unknown) => {
    const value = target as Partial<Record<'approvalId' | 'answerTurnId', unknown>> | null;
    const approvalId = typeof value?.approvalId === 'string' && value.approvalId.length <= 200 ? value.approvalId : undefined;
    const answerTurnId = typeof value?.answerTurnId === 'string' && value.answerTurnId.length <= 200 ? value.answerTurnId : undefined;
    if ((approvalId === undefined) === (answerTurnId === undefined)) throw new Error('Name the card or the answer turn');
    return backendJson(`${backendBase()}/api/assistant/decisions/wrong`, jsonInit('POST', approvalId === undefined ? { answerTurnId } : { approvalId }, agentHeaders()));
  });
  ipcMain.handle('assistant:decisions:suggestion', (_event, id: unknown) => {
    if (typeof id !== 'string' || id === '' || id.length > 200) throw new Error('Invalid decision id');
    return backendJson(`${backendBase()}/api/assistant/decisions/suggestion?${new URLSearchParams({ id })}`, { headers: agentHeaders() });
  });
  ipcMain.handle('settings:agenda', () => backendJson(`${backendBase()}/api/settings/agenda`, { headers: agentHeaders() }));
  ipcMain.handle('settings:agenda:save', (_event, schedule: unknown) =>
    backendJson(`${backendBase()}/api/settings/agenda`, jsonInit('PUT', schedule, agentHeaders())));
  ipcMain.handle('recent:touch', (_event, touch: RecentTouchRequest) =>
    backendJson(`${backendBase()}/recent/touch`, jsonInit('POST', touch)));
  ipcMain.handle('recent:draft', (_event, draft: RecentDraftRequest) =>
    backendJson(`${backendBase()}/recent/draft`, jsonInit('POST', draft)));
  ipcMain.handle('recent:clear', () => backendJson(`${backendBase()}/recent`, { method: 'DELETE' }));

  ipcMain.handle('prs:merged', (_event, workspaceId: string, search: string) =>
    backendJson(`${backendBase()}/api/workspaces/${encodeURIComponent(workspaceId)}/pull-requests/merged?${new URLSearchParams({ search })}`));
  ipcMain.handle('composer:suggestions', (_event, workspaceId: string, search: unknown, page: unknown = 1) => {
    if (typeof search !== 'string' || search.length > 500) throw new Error('Invalid composer search');
    if (typeof page !== 'number' || !Number.isInteger(page) || page < 1 || page > 50) throw new Error('Invalid composer page');
    return backendJson(`${workspaceUrl(workspaceId, '/composer-suggestions')}?${new URLSearchParams({ search, page: String(page) })}`);
  });
  ipcMain.handle('composer:items', (_event, kind: unknown, search: unknown, workspaceId: unknown) => {
    if (kind !== 'PR' && kind !== 'ISSUE' && kind !== 'JIRA' && kind !== 'WORK' && kind !== 'TASK') throw new Error('Invalid composer item kind');
    if (typeof search !== 'string' || search.length > 200) throw new Error('Invalid composer search');
    if (workspaceId !== undefined && typeof workspaceId !== 'string') throw new Error('Invalid composer workspace');
    const query = new URLSearchParams({ kind, search });
    if (workspaceId !== undefined) query.set('workspaceId', workspaceId);
    return backendJson(`${backendBase()}/api/composer-items?${query}`);
  });
  ipcMain.handle('prs:list', (_event, workspaceId: string | undefined, page: number, pageSize: number) =>
    backendJson(`${workspaceId ? workspaceUrl(workspaceId, '/pull-requests') : `${backendBase()}/prs`}?${new URLSearchParams({ page: String(page), size: String(pageSize) })}`));
  ipcMain.handle('prs:attention', sharedRead(async (held: unknown): Promise<PrAttentionRead> => {
    // The poll's copy answers when the backend says nothing changed since it, and a page that holds that copy gets no rows: they are megabytes.
    const polled = polledAttention;
    const etag = polled?.etag ?? (typeof held === 'string' ? held : null);
    const read = await backendJsonIfChanged<PullRequestDto[]>(`${backendBase()}/prs/attention`, etag);
    if (read.changed) return { etag: read.etag, prs: read.value };
    const rowsEtag = polled?.rowsEtag ?? etag;
    return { etag: rowsEtag, prs: rowsEtag === held ? null : polled?.prs ?? null };
  }));
  ipcMain.handle('issues:authored', () => backendJson(`${backendBase()}/issues/authored`));
  ipcMain.handle('done:list', (_event, from: unknown, to: unknown) =>
    backendJson(`${backendBase()}/api/done?${new URLSearchParams({ from: String(from), to: String(to) })}`));
  ipcMain.handle('calendar:days', (_event, from: unknown, to: unknown) =>
    backendJson(`${backendBase()}/api/calendar?${new URLSearchParams({ from: String(from), to: String(to) })}`));
  ipcMain.handle('calendar:sources', () => backendJson(`${backendBase()}/api/calendar/sources`));
  ipcMain.handle('calendar:sources:show', (_event, key: unknown, shown: unknown) => {
    if (typeof key !== 'string' || typeof shown !== 'boolean') throw new Error('Invalid calendar');
    return backendJson(`${backendBase()}/api/calendar/sources`, jsonInit('PUT', { key, shown }));
  });
  ipcMain.handle('calendar:meetings', (_event, from: unknown, to: unknown, fresh: unknown) =>
    backendJson(`${backendBase()}/api/calendar/meetings?${new URLSearchParams({ from: String(from), to: String(to), fresh: String(fresh === true) })}`));
  ipcMain.handle('reminders:list', (_event, from: unknown, to: unknown) =>
    backendJson(`${backendBase()}/api/calendar/reminders?${new URLSearchParams({ from: String(from), to: String(to) })}`));
  ipcMain.handle('reminders:save', (_event, draft: unknown, id: unknown) => {
    if (draft === null || typeof draft !== 'object' || (id !== undefined && typeof id !== 'string')) throw new Error('Invalid reminder');
    return backendJson(id === undefined ? `${backendBase()}/api/calendar/reminders` : reminderUrl(id), jsonInit(id === undefined ? 'POST' : 'PUT', draft));
  });
  ipcMain.handle('reminders:delete', (_event, id: unknown) => backendJson(reminderUrl(id), { method: 'DELETE' }).then(() => undefined));
  // The Calendar's Done and Snooze also take the reminder's alert down at once.
  ipcMain.handle('reminders:done', (_event, id: unknown) => backendJson(reminderUrl(id, 'done'), jsonInit('POST', {})).finally(() => void appNotices.refresh()));
  ipcMain.handle('reminders:snooze', (_event, id: unknown) => backendJson(reminderUrl(id, 'snooze'), jsonInit('POST', {})).finally(() => void appNotices.refresh()));
  ipcMain.handle('calendar:reports', (_event, from: unknown, to: unknown) =>
    backendJson(`${backendBase()}/api/calendar/reports?${new URLSearchParams({ from: String(from), to: String(to) })}`));
  const reportUrl = (span: unknown, start: unknown) => {
    if (span !== 'day' && span !== 'week' && span !== 'month') throw new Error('Invalid report span');
    if (typeof start !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(start)) throw new Error('Invalid report day');
    return `${backendBase()}/api/calendar/reports/${span}/${start}`;
  };
  ipcMain.handle('calendar:report', (_event, span: unknown, start: unknown) => backendJson(reportUrl(span, start)));
  ipcMain.handle('calendar:report:write', (_event, span: unknown, start: unknown) => backendJson(reportUrl(span, start), jsonInit('POST', {})));
  ipcMain.handle('calendar:report:save', (_event, span: unknown, start: unknown, text: unknown) => {
    if (typeof text !== 'string') throw new Error('Invalid report text');
    return backendJson(reportUrl(span, start), jsonInit('PUT', { text }));
  });
  // One model call writes the page, which can take minutes; the button says so while it waits.
  ipcMain.handle('stories:make', (_event, subjects: unknown) => backendJson(`${backendBase()}/api/stories`,
    { ...jsonInit('POST', { subjects: Array.isArray(subjects) ? subjects.filter((subject): subject is string => typeof subject === 'string') : [] }, agentHeaders()),
      signal: AbortSignal.timeout(5 * 60_000) }));
  ipcMain.handle('prs:stored', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/stored', repo, number, {}, route)));
  ipcMain.handle('prs:lookup', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/lookup', repo, number, {}, route)));
  ipcMain.handle('prs:stored:description', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/stored/description', repo, number, {}, route)));
  ipcMain.handle('prs:stored:intent', (_event, repo: string, number: number) =>
    backendJson(prUrl('/prs/stored/intent', repo, number)));
  ipcMain.handle('prs:stored:activity', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/stored/activity', repo, number, {}, route)));
  ipcMain.handle('prs:monitor', async (_event, prId: number, monitored: boolean, route?: PullRequestRoute) => {
    if (!Number.isSafeInteger(prId) || prId <= 0 || typeof monitored !== 'boolean') throw new Error('Invalid PR monitor request');
    prNotificationGeneration++;
    prMonitorMutations++;
    repollPrNotifications = true;
    try {
      return await backendJson<PullRequestDto>(`${backendBase()}/prs/${prId}/monitor?${new URLSearchParams(routeQuery(route))}`, jsonInit('PATCH', { monitored }));
    }
    finally {
      prNotificationGeneration++;
      prMonitorMutations--;
      void pollPrNotifications();
    }
  });
  ipcMain.handle('companion:open-task:pending', () => {
    const task = pendingCompanionTask;
    pendingCompanionTask = null;
    return task;
  });
  ipcMain.handle('prs:notification:pending', () => {
    const reference = pendingPrNotification;
    pendingPrNotification = null;
    return reference;
  });
  ipcMain.handle('prs:attention:handled', (_event, handled: unknown) => {
    notificationState().handled = parsePrNotificationState({ handled }).handled;
    saveNotificationState();
  });
  ipcMain.handle('attention:marks', () => backendJson(`${backendBase()}/api/attention/marks`));
  ipcMain.handle('attention:marks:change', (_event, changes: unknown) => backendJson(`${backendBase()}/api/attention/marks`, jsonInit('POST', changes)));
  ipcMain.handle('prs:attention:pinned', (_event, keys: unknown) => {
    notificationState().pinnedKeys = parsePrNotificationState({ pinnedKeys: keys }).pinnedKeys;
    saveNotificationState();
  });
  ipcMain.handle('prs:sync', (_event, workspaceId?: string) => backendJson(workspaceId
    ? workspaceUrl(workspaceId, `/pull-requests/sync`)
    : `${backendBase()}/api/settings/sync/trigger?listOnly=true`, {
      method: 'POST',
      signal: AbortSignal.timeout(15 * 60_000),
    }));
  ipcMain.handle('prs:detail:by-ref', (_event, repo: string, number: number, route?: PullRequestRoute, preview?: boolean) =>
    backendJson(prUrl('/prs/detail', repo, number, preview === true ? { preview: 'true' } : {}, route)));
  ipcMain.handle('prs:users', (_event, repo: string, route?: PullRequestRoute) =>
    backendJson(`${backendBase()}/prs/users?${new URLSearchParams({ repo, ...routeQuery(route) })}`));
  ipcMain.handle('prs:teams', (_event, repo: string, route?: PullRequestRoute) =>
    backendJson(`${backendBase()}/prs/teams?${new URLSearchParams({ repo, ...routeQuery(route) })}`));
  ipcMain.handle('prs:labels', (_event, repo: string, route?: PullRequestRoute) =>
    backendJson(`${backendBase()}/prs/labels?${new URLSearchParams({ repo, ...routeQuery(route) })}`));
  ipcMain.handle('prs:metadata:update', (
    _event,
    repo: string,
    number: number,
    metadata: { assignees?: string[]; labels?: string[] },
    route?: PullRequestRoute,
  ) => backendJson(prUrl('/prs/metadata', repo, number, {}, route), jsonInit('PATCH', metadata)));
  ipcMain.handle('prs:reviewer:update', (
    _event,
    repo: string,
    number: number,
    login: string,
    requested: boolean,
    route?: PullRequestRoute,
  ) => backendJson(prUrl('/prs/reviewers', repo, number, {}, route), jsonInit('PATCH', { login, requested })));
  ipcMain.handle('prs:merge-mode', (_event, repo: string, branch: string, route?: PullRequestRoute) =>
    backendJson(`${backendBase()}/prs/merge-mode?${new URLSearchParams({ repo, branch, ...routeQuery(route) })}`));
  ipcMain.handle('prs:conflicts', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/conflicts', repo, number, {}, route), { signal: AbortSignal.timeout(4 * 60_000) }));
  ipcMain.handle('prs:detail:refresh:by-ref', (_event, repo: string, number: number, checksOnly?: boolean, opened?: boolean, route?: PullRequestRoute, preview?: boolean) =>
    backendJson(prUrl('/prs/detail/refresh', repo, number, {
      ...(checksOnly === true ? { checksOnly: 'true' } : {}), ...(opened === true ? { opened: 'true' } : {}), ...(preview === true ? { preview: 'true' } : {}),
    }, route), { method: 'POST' }));
  ipcMain.handle('prs:detail:refresh-all:by-ref', (_event, repo: string, number: number, route?: PullRequestRoute) => {
    const url = prUrl('/prs/detail/refresh-all', repo, number, {}, route);
    return backendJson(url, { method: 'POST' });
  });
  ipcMain.handle('prs:diff', (
    _event,
    repo: string,
    number: number,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => backendJson(prDiffUrl('/prs/diffFiles', repo, number, baseSha, headSha, {}, route)));
  ipcMain.handle('prs:diff:refresh', (
    _event,
    repo: string,
    number: number,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => backendJson(prDiffUrl('/prs/diffFiles/refresh', repo, number, baseSha, headSha, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:diff-commits', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/diffCommits', repo, number, {}, route)));
  ipcMain.handle('prs:diff-content:refresh', (
    _event,
    repo: string,
    number: number,
    path: string,
    baseSha?: string,
    headSha?: string,
    route?: PullRequestRoute,
  ) => backendJson(prDiffUrl('/prs/diffContent/refresh', repo, number, baseSha, headSha, { path }, route), { method: 'POST' }));
  // Sent through the pending review under the comment box's key, so a retry after an unknown outcome meets the first send.
  ipcMain.handle('prs:review-comment:create', (
    _event,
    repo: string,
    number: number,
    comment: import('./types').InlineReviewCommentDto,
    key: string,
    route?: PullRequestRoute,
  ) => backendJson(reviewUrl(`/drafts/items/${encodeURIComponent(key)}/post`, { repo, number: String(number), ...routeQuery(route) }), jsonInit('POST', comment)));
  ipcMain.handle('prs:description:update', (_event, repo: string, number: number, body: string, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/description', repo, number, {}, route), jsonInit('PATCH', { body })));
  ipcMain.handle('prs:title:update', (_event, repo: string, number: number, title: string, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/title', repo, number, {}, route), jsonInit('PATCH', { title })));
  ipcMain.handle('prs:comment', (
    _event,
    repo: string,
    number: number,
    body: string,
    route?: PullRequestRoute,
  ) => {
    const url = prUrl('/prs/comment', repo, number, {}, route);
    return backendJson(url, jsonInit('POST', { body }));
  });
  ipcMain.handle('prs:reaction:set', (
    _event,
    repo: string,
    number: number,
    target: import('./types').PullReactionTarget,
    commentId: number | null,
    content: import('./types').PullReactionContent,
    viewerHasReacted: boolean | null,
    route?: PullRequestRoute,
  ) => backendJson<{ viewerHasReacted: boolean }>(
    prUrl('/prs/reactions', repo, number, {}, route),
    jsonInit('POST', { target, commentId, content, viewerHasReacted }),
  ));
  ipcMain.handle('prs:picture:add', async (_event, repo: string, number: number, { name, mediaType, bytes }: PastedPicture, route?: PullRequestRoute) => {
    const body = new FormData();
    body.append('file', new Blob([new Uint8Array(bytes)], { type: mediaType }), name);
    return (await backendJson<{ url: string }>(prUrl('/prs/pictures', repo, number, {}, route), { method: 'POST', body })).url;
  });
  ipcMain.handle('prs:comment:edit', (
    _event,
    repo: string,
    number: number,
    target: import('./types').PullCommentTarget,
    commentId: number,
    body: string,
    route?: PullRequestRoute,
  ) => backendJson(prUrl('/prs/comments', repo, number, {}, route), jsonInit('PATCH', { target, commentId, body })));
  ipcMain.handle('prs:close', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/close', repo, number, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:ready-for-review', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/ready-for-review', repo, number, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:draft', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/draft', repo, number, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:reopen', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/reopen', repo, number, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:merge-queue:remove', (_event, repo: string, number: number, autoMerge: boolean, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/merge-queue', repo, number, { autoMerge: String(autoMerge) }, route), { method: 'DELETE' }));
  ipcMain.handle('prs:local-merge', (_event, prId: number) =>
    backendJson(`${backendBase()}/prs/local-merge?${new URLSearchParams({ id: String(prId) })}`));
  ipcMain.handle('prs:local-merge:cancel', (_event, prId: number, headSha: string) =>
    backendJson(`${backendBase()}/prs/local-merge?${new URLSearchParams({ id: String(prId), headSha })}`, { method: 'DELETE' }));
  ipcMain.handle('prs:desktop-viewer', () => backendJson(`${backendBase()}/prs/desktop-viewer`));
  ipcMain.handle('prs:review-comment:reply', (
    _event,
    repo: string,
    number: number,
    commentId: number,
    body: string,
    route?: ReviewReplyRoute,
  ) => {
    const path = `/prs/review-comments/${commentId}/replies`;
    if (typeof route === 'object' && 'desktopAccountId' in route) {
      const { desktopAccountId } = route;
      if (!Number.isSafeInteger(desktopAccountId) || desktopAccountId <= 0) throw new Error('Check the GitHub sign-in before replying.');
      return backendJson(prUrl(path, repo, number), jsonInit('POST', { body, desktopAccountId }));
    }
    return backendJson(prUrl(path, repo, number, {}, route), jsonInit('POST', { body }));
  });
  ipcMain.handle('prs:review-thread:resolution', (
    _event,
    repo: string,
    number: number,
    commentId: number,
    resolved: boolean,
    route?: PullRequestRoute,
  ) => {
    const url = prUrl(`/prs/review-comments/${commentId}/resolution`, repo, number, {}, route);
    return backendJson(url, jsonInit('POST', { resolved }));
  });
  ipcMain.handle('prs:checks:log', (_event, repo: string, number: number, jobId: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/checks/log', repo, number, { jobId: String(jobId) }, route)));
  ipcMain.handle('prs:checks:rerun-failed', (_event, repo: string, number: number, route?: PullRequestRoute) =>
    backendJson(prUrl('/prs/checks/rerun-failed', repo, number, {}, route), { method: 'POST' }));
  ipcMain.handle('prs:merge', (
    _event,
    prId: number,
    repo: string,
    number: number,
    strategy: string,
    headSha: string,
    route?: PullRequestRoute,
  ) => backendJson(prUrl('/prs/merge', repo, number, { id: String(prId), strategy, headSha }, route), { method: 'POST' }));

  ipcMain.handle('hosting:accounts', () => backendJson(`${backendBase()}/api/hosting/accounts`));
  ipcMain.handle('hosting:contributions', (_event, accountId: number) =>
    backendJson(`${backendBase()}/api/hosting/accounts/${accountId}/contributions`));
  ipcMain.handle('hosting:connect', async (_event, request: HostingServerDto & { token: string }) => {
    const result = await backendJson(`${backendBase()}/api/hosting/accounts`, jsonInit('POST', request));
    if (request.provider === 'GITHUB') githubAccountChanged();
    return result;
  });
  ipcMain.handle('hosting:cli-login', async (_event, request: HostingServerDto) => {
    const result = await backendJson(`${backendBase()}/api/hosting/cli/login`, { ...jsonInit('POST', request), signal: AbortSignal.timeout(360_000) });
    if (request.provider === 'GITHUB') githubAccountChanged();
    return result;
  });
  ipcMain.handle('hosting:permissions', (_event, accountId: number) =>
    backendJson(`${backendBase()}/api/hosting/accounts/${accountId}/permissions`, { method: 'POST' }));
  ipcMain.handle('hosting:gitlab-cli', () => backendJson(`${backendBase()}/api/hosting/gitlab/cli`));
  ipcMain.handle('hosting:gitlab-cli-install', () =>
    backendJson(`${backendBase()}/api/hosting/gitlab/cli/install`, { method: 'POST', signal: AbortSignal.timeout(720_000) }));
  ipcMain.handle('hosting:disconnect', async (_event, accountId: number) => {
    await backendJson(`${backendBase()}/api/hosting/accounts/${accountId}/credential`, { method: 'DELETE' });
    githubAccountChanged();
  });
  ipcMain.handle('hosting:repositories:search', (_event, accountId: number, query: string, limit: number) =>
    backendJson(`${backendBase()}/api/hosting/accounts/${accountId}/repositories?${new URLSearchParams({ query, limit: String(limit) })}`));
  ipcMain.handle('hosting:workspace', (_event, accountId: number, repositoryId: number) =>
    backendJson(`${backendBase()}/api/hosting/accounts/${accountId}/workspaces`, jsonInit('POST', { repositoryId })));
  ipcMain.handle('workspaces:hosting', (_event, workspaceId: string) => backendJson(workspaceUrl(workspaceId, '/hosting')));
  ipcMain.handle('workspaces:hosting:set', (_event, workspaceId: string, accountId: number) =>
    backendJson(workspaceUrl(workspaceId, '/hosting'), jsonInit('POST', { accountId })));
  ipcMain.handle('workspaces:hosting:viewer', sharedRead((workspaceId: string) => backendJson(workspaceUrl(workspaceId, '/hosting/viewer'))));
  ipcMain.handle('workspaces:hosting:attention', sharedRead(async (workspaceId: string) => {
    const [login, pullRequests] = await Promise.all([
      backendJson<string | null>(workspaceUrl(workspaceId, '/hosting/viewer')),
      backendJson<PullRequestDto[]>(`${backendBase()}/prs/attention?${new URLSearchParams({ workspaceId })}`),
    ]);
    return { login, pullRequests };
  }));
  ipcMain.handle('workspaces:search', (_event, query: string, limit: number) => searchRepositories(query, limit));
  ipcMain.handle('workspaces:preview', (_event, selectedRepositoryId: number, topology?: WatchRepositoryTopology) =>
    backendJson(`${backendBase()}/api/workspaces/watch-preview`, jsonInit('POST', { selectedRepositoryId, topology })));
  ipcMain.handle('workspaces:watch', (_event, command: WatchRepositoryCommand) =>
    backendJson(`${backendBase()}/api/workspaces`, jsonInit('POST', command)));
  registerGoogleIpc({
    ipc: ipcMain,
    backend: (endpoint, init) => backendJson(backendBase() + endpoint, init),
    temporary: os.tmpdir(),
    logo: siteLogo,
    openPath: async file => { await markDownloaded(file); return shell.openPath(file); },
    saveCopy: async file => {
      const options = { defaultPath: path.join(app.getPath('downloads'), path.basename(file)) };
      const choice = mainWindow ? await dialog.showSaveDialog(mainWindow, options) : await dialog.showSaveDialog(options);
      if (choice.canceled || !choice.filePath) return false;
      await fs.promises.copyFile(file, choice.filePath);
      await markDownloaded(choice.filePath);
      return true;
    },
  });
  registerJiraIpc({ ipc: ipcMain, backend: (path, init) => backendJson(`${backendBase()}${path}`, init) });
  // The name a client asks to join with: the one its person gave the computer.
  ipcMain.handle('client:name', () => computerName());
  // Where this computer's work runs: kept for the next start, and the app starts again that way. A first start gets the engine before that.
  ipcMain.handle('work:choose', (_event, where: unknown) => {
    if (where !== 'mac' && where !== 'host') throw new Error('Choose this Mac or your own server.');
    if (where === 'mac' && process.platform !== 'darwin') throw new Error('Shifting here works with your own server.');
    if (!mayQuit()) throw new Error('Switch once your chat message is sent.');
    chooseWork(where);
    if (firstStart && where === 'mac' && needsPart('engine')) {
      gettingReady = true;
      getEngine();
      return;
    }
    app.relaunch();
    app.quit();
  });
  // What work on this Mac needs beyond the app, each downloaded the first time it's needed.
  const partName = (name: unknown) => {
    if (!PART_NAMES.includes(name as never)) throw new Error('Shifting has no such part.');
    return name as typeof PART_NAMES[number];
  };
  onPartProgress(progress => { if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('parts:changed', progress); });
  ipcMain.handle('parts:list', () => listParts());
  ipcMain.handle('parts:fetch', async (_event, name: unknown) => {
    const part = partName(name);
    if (needsPart(part)) await fetchPart(part);
    if (part === 'engine') startWithEngine();
  });
  ipcMain.handle('parts:remove', (_event, name: unknown) => {
    const part = partName(name);
    if (part === 'editor' && ideViews.processIds().length > 0) throw new Error('Close the editor first: it runs from this part.');
    return removePart(part);
  });
  session.defaultSession.protocol.handle('shifting-chat', request => chatFeed.files.answer(request.url));
  browserTabs.downloads.watch(session.defaultSession);
  // Shifting opens other apps itself. Left to Chromium's default, a link in a mail could open any, with what its sender wrote.
  session.defaultSession.setPermissionRequestHandler((_contents, permission, callback) => callback(permission !== 'openExternal'));
  registerRemoteIpc({ ipc: ipcMain, invites: remoteInvites, gitHub: gitHubLink, helper: remoteHelper, chat: chatFeed,
    openHost: host => cloudHostWindows.show(host), openBrowser: openOutside });
  registerSharedWork(ipcMain, sharedWork);
  ipcMain.handle('jira:issue:local-child', (_event, location: JiraLocation, id: string, title: string, description: string) => {
    const path = `/api/jira/connections/${encodeURIComponent(location.connectionId)}/sites/${encodeURIComponent(location.cloudId)}/issues/${encodeURIComponent(location.issueId)}/local-children`;
    return backendJson(`${backendBase()}${path}`, jsonInit('POST', { id, title, description })).then(parseWorkItem);
  });
  ipcMain.handle('workspaces:list', sharedRead(async () => {
    const workspaces = await backendJson<WorkspaceDto[]>(`${backendBase()}/api/workspaces`);
    browserTabs.watched = new Set(workspaces.filter(workspace => workspace.hostingServer.webBaseUrl === 'https://github.com')
      .map(workspace => `${workspace.monitoredOwner}/${workspace.monitoredRepo}`.toLowerCase()));
    return workspaces;
  }));
  ipcMain.handle('workspaces:list-retired', () => backendJson(`${backendBase()}/api/workspaces/retired`));
  ipcMain.handle('workspaces:get', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId)));
  // Only the filters in use go out, so an empty filter asks for the plain stored page.
  const issueFilterParams = (filter?: IssueFilter): Record<string, string> =>
    Object.fromEntries(Object.entries(filter ?? {}).filter((entry): entry is [string, string] => typeof entry[1] === 'string' && entry[1] !== ''));
  ipcMain.handle('workspaces:metadata', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/metadata`)));
  ipcMain.handle('workspaces:issues', (_event, workspaceId: string, page: number, pageSize: number, filter?: IssueFilter) =>
    backendJson(`${workspaceUrl(workspaceId, `/issues`)}?${new URLSearchParams({ page: String(page), size: String(pageSize), ...issueFilterParams(filter) })}`));
  ipcMain.handle('workspaces:issue', (_event, workspaceId: string, issueNumber: number) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}`)));
  ipcMain.handle('workspaces:issue:preview', (_event, workspaceId: string, issueNumber: number) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/preview`)));
  ipcMain.handle('workspaces:issues:attention', async (_event, workspaceId: string, etag?: unknown): Promise<IssueAttentionRead> => {
    const held = typeof etag === 'string' ? etag : null;
    const read = await backendJsonIfChanged<RepositoryIssueSnapshotDto>(workspaceUrl(workspaceId, `/issues/attention`), held);
    return read.changed ? { etag: read.etag, snapshot: read.value } : { etag: held, snapshot: null };
  });
  ipcMain.handle('workspaces:issues:epic', (_event, workspaceId: string, issueNumber: number, isEpic: boolean) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/epic`),
      jsonInit('PATCH', { isEpic })));
  const goalsUrl = (workspaceId: string, path = '') => workspaceUrl(workspaceId, `/goals${path}`);
  const workItemsUrl = (workspaceId: string, suffix = '') => workspaceUrl(workspaceId, `/work-items${suffix}`);
  ipcMain.handle('work-items:catalog', (_event, workspaceId: string, localOnly = false) =>
    backendJson(workItemsUrl(workspaceId, `/catalog?localOnly=${localOnly}`)).then(items => parseList(items, parseUnifiedWorkItem, 'work items')));
  ipcMain.handle('work-items:catalog-everywhere', () =>
    backendJson(`${backendBase()}/api/work-items/catalog`).then(items => parseList(items, parseUnifiedWorkItem, 'work items')));
  ipcMain.handle('work-items:issues', (_event, provider: string, page: number, size: number, filter?: IssueFilter) =>
    backendJson(`${backendBase()}/api/work-items/issues?${new URLSearchParams({ provider, page: String(page), size: String(size), ...issueFilterParams(filter) })}`));
  ipcMain.handle('work-items:link', (_event, workspaceId: string, itemId: string, expectedRevision: number, kind: GoalItemKind, key: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/links`), jsonInit('PUT', { expectedRevision, kind, key })).then(parseWorkItem));
  ipcMain.handle('work-items:unlink', (_event, workspaceId: string, itemId: string, expectedRevision: number, kind: GoalItemKind, key: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/links`), jsonInit('DELETE', { expectedRevision, kind, key })).then(parseWorkItem));
  ipcMain.handle('work-items:link-candidates', (_event, query: string) =>
    backendJson(`${backendBase()}/api/work-items/link-candidates?${new URLSearchParams({ q: query })}`).then(items => parseList(items, parseGoalItem, 'link candidates')));
  ipcMain.handle('work-items:close-rule', (_event, workspaceId: string, itemId: string, expectedRevision: number, rule: CloseRule | null) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/close-rule`), jsonInit('PUT', { expectedRevision, rule })).then(parseWorkItem));
  ipcMain.handle('work-items:close', (_event, workspaceId: string, itemId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/close`), { method: 'POST' }).then(parseWorkItem));
  ipcMain.handle('work-items:close-dismiss', (_event, workspaceId: string, itemId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/close/dismiss`), { method: 'POST' }).then(parseWorkItem));
  ipcMain.handle('work-items:ready-to-close', () =>
    backendJson(`${backendBase()}/api/work-items/ready-to-close`).then(items => parseList(items, parseWorkItem, 'work items')));
  ipcMain.handle('early-backports:get', (_event, workspaceId: string, number: number) => backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/early-backports`)));
  ipcMain.handle('early-backports:start', (_event, workspaceId: string, number: number, destination: string) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/early-backports`), jsonInit('POST', { destination })));
  ipcMain.handle('early-backports:stop', (_event, workspaceId: string, id: string) => backendJson(workspaceUrl(workspaceId, `/early-backports/${encodeURIComponent(id)}/stop`), jsonInit('POST', {})));
  ipcMain.handle('early-backports:ask', (_event, workspaceId: string, id: string, question: BackportQuestion) =>
    backendJson(workspaceUrl(workspaceId, `/early-backports/${encodeURIComponent(id)}/question`), jsonInit('POST', question)));
  ipcMain.handle('early-backports:offers', (_event, workspaceId: string, taskId: string) => backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/early-backport-offers`)));
  ipcMain.handle('pull-steps:get', (_event, workspaceId: string, number: number) => backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/steps`)).then(parsePullSteps));
  ipcMain.handle('pull-steps:task', (_event, workspaceId: string, taskId: string) =>
    backendJson(workspaceUrl(workspaceId, `/tasks/${encodeURIComponent(taskId)}/steps`)).then(parseTaskSteps));
  ipcMain.handle('pull-steps:add', (_event, workspaceId: string, number: number, step: Parameters<StepBridge['addPullStep']>[2]) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/steps`), jsonInit('POST', step)).then(parsePullStep));
  // The backend gives an agent five minutes for one answer, searches and all.
  ipcMain.handle('pull-steps:draft-task', (_event, workspaceId: string, number: number, request: Parameters<StepBridge['draftNextTask']>[2]) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/next-task-draft`), { ...jsonInit('POST', request), signal: AbortSignal.timeout(6 * 60_000) }).then(parseNextTaskReply));
  ipcMain.handle('pull-steps:draft-task-stop', (_event, key: string) => backendJson(`${backendBase()}/api/next-task-draft/stop`, jsonInit('POST', { key })));
  ipcMain.handle('pull-steps:change', (_event, workspaceId: string, id: string, step: Parameters<StepBridge['changePullStep']>[2]) =>
    backendJson(workspaceUrl(workspaceId, `/steps/${encodeURIComponent(id)}`), jsonInit('PUT', step)).then(parsePullStep));
  ipcMain.handle('pull-steps:answer', (_event, workspaceId: string, id: string, revision: number, answer: Parameters<StepBridge['answerPullStep']>[3]) =>
    backendJson(workspaceUrl(workspaceId, `/steps/${encodeURIComponent(id)}${answer === 'leave-out' ? '' : `/${answer}`}?revision=${revision}`), { method: answer === 'leave-out' ? 'DELETE' : 'POST' }));
  ipcMain.handle('pull-steps:ticket-rule', (_event, workspaceId: string, number: number, ticket: Parameters<StepBridge['setPullTicketRule']>[2], rule: CloseRule | null) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/ticket-rule`), jsonInit('PUT', { ...ticket, rule })));
  ipcMain.handle('pull-steps:ticket-comment', (_event, workspaceId: string, number: number, workItemId: string, taskId: string, answer: Parameters<StepBridge['answerPullComment']>[4]) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/ticket-comment${answer === 'found' ? '/found' : ''}?${new URLSearchParams({ workItemId, taskId })}`), { method: answer === 'drop' ? 'DELETE' : 'POST' }));
  ipcMain.handle('pull-messages:get', (_event, workspaceId: string, number: number, automatic: boolean) =>
    backendJson(workspaceUrl(workspaceId, `/pull-requests/${number}/messages?${new URLSearchParams({ automatic: String(automatic) })}`)).then(parsePullMessages));
  const waitingStepsUrl = (path = '') => `${backendBase()}/api/pull-request-steps/waiting${path}`;
  ipcMain.handle('steps:waiting', () => backendJson(waitingStepsUrl()).then(waiting => parseList(waiting, parseWaitingSteps, 'waiting steps')));
  // It answers once the step has ended, and a task's makes its worktree first.
  ipcMain.handle('steps:answer', (_event, id: string, revision: number, answer: StepAnswer) =>
    backendJson(waitingStepsUrl(`/${encodeURIComponent(id)}${answer === 'leave-out' ? '' : `/${answer}`}?revision=${revision}`),
      { method: answer === 'leave-out' ? 'DELETE' : 'POST', signal: AbortSignal.timeout(15 * 60_000) }).then(waiting => parseList(waiting, parseWaitingSteps, 'waiting steps')));
  ipcMain.handle('work-items:draft', (_event, request: WorkDraftRequest, files: { id: string; title: string; message: number }[]) =>
    backendJson(`${backendBase()}/api/work-items/draft`, withFiles(request, files)).then(parseWorkDraftReply));
  ipcMain.handle('work-items:draft-stop', (_event, key: string) => backendJson(`${backendBase()}/api/work-items/draft/stop`, jsonInit('POST', { key })));
  ipcMain.handle('work-items:context-links', (_event, workspaceId: string, itemId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/context-links`)).then(links => parseList(links, parseWorkItemContextLink, 'context links')));
  ipcMain.handle('work-items:link-context', (_event, workspaceId: string, itemId: string, expectedRevision: number, targetId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/context-links`), jsonInit('PUT', { expectedRevision, targetId })).then(parseWorkItem));
  ipcMain.handle('work-items:unlink-context', (_event, workspaceId: string, itemId: string, expectedRevision: number, targetId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/context-links`), jsonInit('DELETE', { expectedRevision, targetId })).then(parseWorkItem));
  ipcMain.handle('work-items:publish', (_event, workspaceId: string, id: string, request: Publication) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(id)}/publish`), jsonInit('POST', request)).then(parseWorkItem));
  ipcMain.handle('work-items:reconcile', (_event, workspaceId: string, id: string, destination: Publication, key: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(id)}/reconcile`), jsonInit('POST', { destination, key })).then(parseWorkItem));
  ipcMain.handle('work-items:jira-types', (_event, workspaceId: string, connectionId: string, cloudId: string, project: string) =>
    backendJson(`${workItemsUrl(workspaceId, '/jira-types')}?${new URLSearchParams({ connectionId, cloudId, project })}`, { method: 'POST' }));
  ipcMain.handle('work-items:spec', (_event, workspaceId: string, checkId: string, candidateId: string) =>
    backendJson(workItemsUrl(workspaceId, '/spec'), jsonInit('POST', { checkId, candidateId })).then(parseWorkItem));
  ipcMain.handle('work-items:list', (_event, workspaceId: string) =>
    backendJson(workItemsUrl(workspaceId)).then(items => parseList(items, parseWorkItem, 'work items')));
  ipcMain.handle('work-items:create', (_event, workspaceId: string, request: CreateWorkItem) =>
    backendJson(workItemsUrl(workspaceId), jsonInit('POST', request)).then(parseWorkItem));
  ipcMain.handle('work-items:decide', (_event, workspaceId: string, itemId: string, command: WorkItemDecision) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/decisions`), jsonInit('POST', command)).then(parseWorkItem));
  ipcMain.handle('work-items:epic-order', (_event, workspaceId: string, epicId: string, ids: string[]) =>
    backendJson(workItemsUrl(workspaceId, '/epic-order'), jsonInit('PUT', { epicId, ids })).then(items => parseList(items, parseWorkItem, 'work items')));
  ipcMain.handle('work-items:join-epic', (_event, workspaceId: string, epicId: string, kind: GoalItemKind, key: string) =>
    backendJson(workItemsUrl(workspaceId, '/epic'), jsonInit('POST', { epicId, kind, key })).then(parseEpicJoin));
  ipcMain.handle('work-items:assign-epic', (_event, workspaceId: string, itemId: string, epicId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/epic`), jsonInit('PUT', { epicId })).then(parseEpicJoin));
  const artifactsUrl = (workspaceId: string, suffix = '') => workspaceUrl(workspaceId, `/artifacts${suffix}`);
  const artifactUrl = (workspaceId: string, artifactId: string, suffix = '') => artifactsUrl(workspaceId, `/${encodeURIComponent(artifactId)}${suffix}`);
  ipcMain.handle('artifacts:list', (_event, workspaceId: string) => backendJson(artifactsUrl(workspaceId)).then(parseArtifactRows));
  ipcMain.handle('artifacts:start', (_event, workspaceId: string, text: string) =>
    backendJson(artifactsUrl(workspaceId), jsonInit('POST', { text })).then(parseArtifactView));
  ipcMain.handle('artifacts:view', (_event, workspaceId: string, artifactId: string) => backendJson(artifactUrl(workspaceId, artifactId)).then(parseArtifactView));
  ipcMain.handle('artifacts:send', (_event, workspaceId: string, artifactId: string, text: string) =>
    backendJson(artifactUrl(workspaceId, artifactId, '/messages'), jsonInit('POST', { text })).then(parseArtifactView));
  ipcMain.handle('artifacts:events', (_event, workspaceId: string, artifactId: string, before?: string, after?: string) => {
    const query = new URLSearchParams();
    if (before !== undefined) query.set('before', before);
    if (after !== undefined) query.set('after', after);
    return backendJson(artifactUrl(workspaceId, artifactId, `/events?${query}`)).then(page => parseAgentHistoryPage(page, artifactId));
  });
  ipcMain.handle('artifacts:offer', (_event, workspaceId: string, artifactId: string, offerId: string, accept: boolean) =>
    backendJson(artifactUrl(workspaceId, artifactId, `/offers/${encodeURIComponent(offerId)}`), jsonInit('POST', { accept: accept === true })).then(parseArtifactView));
  ipcMain.handle('artifacts:question', (_event, workspaceId: string, artifactId: string, approvalId: string, allow: boolean, answers: Record<string, string>) =>
    backendJson(artifactUrl(workspaceId, artifactId, `/questions/${encodeURIComponent(approvalId)}`), jsonInit('POST', { allow: allow === true, answers }))
      .then(parseArtifactView));
  ipcMain.handle('artifacts:stop', (_event, workspaceId: string, artifactId: string) =>
    backendJson(artifactUrl(workspaceId, artifactId, '/stop'), { method: 'POST' }).then((): void => undefined));
  ipcMain.handle('artifacts:story', (_event, workspaceId: string, artifactId: string, keep: boolean) =>
    backendJson(artifactUrl(workspaceId, artifactId, '/story'), jsonInit('PUT', { keep: keep === true })).then(parseArtifactView));
  const briefSubject = (subject: BriefSubject) => ({
    task: subject.taskId === undefined ? null : String(subject.taskId),
    repo: subject.pull === undefined ? null : String(subject.pull.repo),
    number: subject.pull === undefined ? null : Number(subject.pull.number),
  });
  ipcMain.handle('briefs:get', (_event, workspaceId: string, subject: BriefSubject) => {
    const named = Object.entries(briefSubject(subject)).flatMap(([key, value]) => value === null ? [] : [[key, String(value)]]);
    return backendJson(artifactsUrl(workspaceId, `/briefs?${new URLSearchParams(named)}`)).then(parseBrief);
  });
  // Writing answers at once; the page arrives on a later read.
  ipcMain.handle('briefs:write', (_event, workspaceId: string, subject: BriefSubject) =>
    backendJson(artifactsUrl(workspaceId, '/briefs'), jsonInit('POST', briefSubject(subject))).then(parseBrief));
  ipcMain.handle('briefs:rules', (_event, workspaceId: string) => backendJson(artifactsUrl(workspaceId, '/briefs/rules')).then(parseBriefRules));
  ipcMain.handle('briefs:save-rules', (_event, workspaceId: string, rules: BriefRulesDto) =>
    backendJson(artifactsUrl(workspaceId, '/briefs/rules'), jsonInit('PUT', { everywhere: String(rules.everywhere), repository: String(rules.repository),
      builtIn: rules.builtIn.map(rule => ({ id: String(rule.id), text: String(rule.text), on: rule.on === true })) })).then(parseBriefRules));
  const guideUrl = (subject: GuideSubject, requestId?: string) => workspaceUrl(subject.workspaceId, `/guides?${guideQuery(subject, requestId)}`);
  ipcMain.handle('guides:list', sharedRead((workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, '/guides/library')).then(value => parseGuideLibrary(value, workspaceId))));
  ipcMain.handle('guides:get', sharedRead((subject: GuideSubject) => backendJson(guideUrl(subject)).then(parseGuideView)));
  ipcMain.handle('guides:translate', (_event, from: string, to: string, captions: string[]) => dictation.translateCaptions(from, to, captions));
  ipcMain.handle('guides:download-translation', (_event, from: string, to: string) => dictation.downloadPair(from, to));
  ipcMain.handle('guides:start', (_event, subject: GuideSubject, request: GuideRequest, files: { id: string; title: string }[] = []) =>
    backendJson(guideUrl(subject), withFiles(guideRequest(request), files)).then(parseGuideView));
  ipcMain.handle('guides:stop', (_event, subject: GuideSubject, requestId: string) =>
    backendJson(guideUrl(subject, requestId), { method: 'DELETE' }).then(parseGuideView));
  ipcMain.handle('guides:recall', (_event, subject: GuideSubject, memory: GuideRecall) =>
    backendJson(guideUrl(subject), jsonInit('PUT', guideRecall(memory))).then(parseGuideView));
  const epicsUrl = (workspaceId: string, suffix = '') => workspaceUrl(workspaceId, `/epics${suffix}`);
  ipcMain.handle('work-items:mark-epic', (_event, workspaceId: string, itemId: string, isEpic: boolean) =>
    backendJson(epicsUrl(workspaceId, `/local/${encodeURIComponent(itemId)}`), jsonInit('PUT', { isEpic })).then((): void => undefined));
  ipcMain.handle('epics:create-local', (_event, workspaceId: string, request: { id: string; title: string; description: string; context: string }) =>
    backendJson(epicsUrl(workspaceId, '/local'), jsonInit('POST', request)).then((): void => undefined));
  // The model may think for minutes before it answers.
  ipcMain.handle('epics:draft', (_event, workspaceId: string, messages: EpicDraftMessage[], files?: { message: number; id: string; title: string }[]) =>
    backendJson(epicsUrl(workspaceId, '/draft'), { ...withFiles({ messages }, files), signal: AbortSignal.timeout(6 * 60_000) }).then(parseEpicDraftReply));
  ipcMain.handle('epics:get', (_event, workspaceId: string, epicId: string) =>
    backendJson(epicsUrl(workspaceId, `?epicId=${encodeURIComponent(epicId)}`)).then(parseEpicRecord));
  // Reading a Jira Epic's children refreshes its ticket detail, which can take a while.
  ipcMain.handle('epics:children', (_event, workspaceId: string, epicId: string, connectionId: string | null) =>
    backendJson(epicsUrl(workspaceId, '/children'), { ...jsonInit('POST', { epicId, connectionId }), signal: AbortSignal.timeout(120_000) }).then(parseEpicRecord));
  ipcMain.handle('epics:sync', (_event, workspaceId: string, epicId: string) =>
    backendJson(epicsUrl(workspaceId, '/sync'), jsonInit('POST', { epicId })).then(parseEpicRecord));
  ipcMain.handle('epics:dismiss', (_event, workspaceId: string, epicId: string) =>
    backendJson(epicsUrl(workspaceId, '/dismiss'), jsonInit('POST', { epicId })).then(parseEpicRecord));
  ipcMain.handle('epics:conclude', (_event, workspaceId: string, epicId: string, outcome: string) =>
    backendJson(epicsUrl(workspaceId, '/conclude'), jsonInit('POST', { epicId, outcome })).then(parseEpicRecord));
  ipcMain.handle('epics:concluded', (_event, workspaceId: string) =>
    backendJson(epicsUrl(workspaceId, '/concluded')).then(parseConcludedEpics));
  ipcMain.handle('epics:propose', (_event, workspaceId: string, epicId: string, connectionId: string | null) =>
    backendJson(epicsUrl(workspaceId, '/propose'), jsonInit('POST', { epicId, connectionId })).then(parseEpicRecord));
  ipcMain.handle('epics:accept-proposal', (_event, workspaceId: string, epicId: string, proposalId: string) =>
    backendJson(epicsUrl(workspaceId, '/proposals/accept'), jsonInit('POST', { epicId, proposalId })).then(parseEpicRecord));
  ipcMain.handle('epics:dismiss-proposal', (_event, workspaceId: string, epicId: string, proposalId: string) =>
    backendJson(epicsUrl(workspaceId, '/proposals/dismiss'), jsonInit('POST', { epicId, proposalId })).then(parseEpicRecord));
  ipcMain.handle('work-items:leave-epic', (_event, workspaceId: string, itemId: string) =>
    backendJson(workItemsUrl(workspaceId, `/${encodeURIComponent(itemId)}/epic`), { method: 'DELETE' })
      .then(value => { const item = (value as { item?: unknown } | null)?.item; return item == null ? null : parseWorkItem(item); }));
  ipcMain.handle('goals:candidates', (_event, workspaceId: string, query: string) =>
    backendJson(goalsUrl(workspaceId, `/candidates?${new URLSearchParams({ q: query })}`)).then(items => parseList(items, parseGoalItem, 'goal candidates')));
  ipcMain.handle('workspaces:issues:refresh', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/issues/refresh`), {
      method: 'POST',
      signal: AbortSignal.timeout(15 * 60_000),
    }));
  ipcMain.handle('workspaces:issues:detail', (_event, workspaceId: string, issueNumber: number) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/detail`)));
  ipcMain.handle('workspaces:issues:detail:refresh', (_event, workspaceId: string, issueNumber: number) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/detail/refresh`), {
      method: 'POST',
    }));
  ipcMain.handle('workspaces:issues:comment', (_event, workspaceId: string, issueNumber: number, body: string) =>
    backendJson(
      workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/comments`),
      jsonInit('POST', { body }),
    ));
  ipcMain.handle('workspaces:issues:close', (_event, workspaceId: string, issueNumber: number) =>
    backendJson(workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/close`), {
      method: 'POST',
    }));
  ipcMain.handle('workspaces:issues:status:update', (_event, workspaceId: string, issueNumber: number, status: string, duplicateOf: number | null) =>
    backendJson(
      workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/status`),
      jsonInit('PUT', { status, duplicateOf }),
    ));
  ipcMain.handle('workspaces:issues:type:update', (_event, workspaceId: string, issueNumber: number, type: string | null) =>
    backendJson(
      workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/type`),
      jsonInit('PATCH', { type }),
    ));
  ipcMain.handle('workspaces:issues:metadata:update', (
    _event,
    workspaceId: string,
    issueNumber: number,
    assignees: string[],
    labels: string[],
  ) => backendJson(
    workspaceUrl(workspaceId, `/issues/${encodeURIComponent(issueNumber)}/metadata`),
    jsonInit('PATCH', { assignees, labels }),
  ));
  ipcMain.handle('workspaces:sync', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/sync`), {
      method: 'POST',
    }));
  ipcMain.handle('workspaces:unlink-upstream', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId, `/upstream`), {
      method: 'DELETE',
    }));
  ipcMain.handle('workspaces:remove', (_event, workspaceId: string) =>
    backendJson(workspaceUrl(workspaceId), {
      method: 'DELETE',
    }));
  ipcMain.handle('workspaces:delete', (_event, workspaceId: string, confirmed: boolean, repositoryName: string) =>
    backendJson(
      workspaceUrl(workspaceId, `/data`),
      jsonInit('DELETE', { confirmed, repositoryName }),
    ));
  ipcMain.handle('workspaces:old-folders', () => backendJson(`${backendBase()}/api/workspaces/old-folders`));
  // The page names a folder only by ID; the backend checks again that no workspace owns it and gives its path.
  ipcMain.handle('workspaces:old-folders:trash', async (_event, folderId: unknown) => {
    if (typeof folderId !== 'string' || !/^[A-Za-z0-9-]+$/.test(folderId)) throw new Error('Unknown workspace folder');
    const { path: folder } = await backendJson<{ path: unknown }>(`${backendBase()}/api/workspaces/old-folders/${folderId}/path`);
    if (typeof folder !== 'string' || !path.isAbsolute(folder) || path.basename(folder) !== folderId) throw new Error('Unknown workspace folder');
    await shell.trashItem(folder);
  });
  const accountUrl = (accountId: unknown, path: string) => `${backendBase()}/api/teams/${teamAccountId(accountId)}${path}`;
  const circleUrl = (accountId: unknown, id: unknown, path = '') => accountUrl(accountId, `/circles/${encodeURIComponent(teamId(id))}${path}`);
  // Activity links must stay on their account's server. Every directory the renderer knows passes through here first.
  const teamServers = new Map<number, string>();
  const remember = (directory: TeamDirectory) => { teamServers.set(directory.accountId, directory.server.webBaseUrl); return directory; };
  const teamDirectory = (value: unknown) => remember(parseTeamDirectory(value));
  const teamDirectories = (value: unknown) => parseTeams(value).map(remember);
  async function teamServer(accountId: number): Promise<string> {
    if (!teamServers.has(accountId)) teamDirectories(await backendJson(`${backendBase()}/api/teams`));
    const server = teamServers.get(accountId);
    if (server === undefined) throw new Error('This account is no longer signed in');
    return server;
  }
  ipcMain.handle('teams:list', () => backendJson(`${backendBase()}/api/teams`).then(teamDirectories));
  ipcMain.handle('teams:contributors', (_event, accountId: unknown) => backendJson(accountUrl(accountId, '/contributors')).then(parseTeamContributors));
  ipcMain.handle('teams:create', (_event, accountId: unknown, input: unknown) =>
    backendJson(accountUrl(accountId, '/circles'), jsonInit('POST', parseTeamCreateInput(input))).then(teamDirectory));
  ipcMain.handle('teams:update', (_event, accountId: unknown, id: unknown, input: unknown) =>
    backendJson(circleUrl(accountId, id), jsonInit('PUT', parseTeamInput(input))).then(teamDirectory));
  ipcMain.handle('teams:remove', (_event, accountId: unknown, id: unknown) =>
    backendJson(circleUrl(accountId, id), { method: 'DELETE' }).then(teamDirectory));
  ipcMain.handle('teams:members:add', (_event, accountId: unknown, id: unknown, member: unknown) =>
    backendJson(circleUrl(accountId, id, '/members'), jsonInit('POST', parseTeamMemberInput(member))).then(teamDirectory));
  ipcMain.handle('teams:members:remove', (_event, accountId: unknown, id: unknown, remoteId: unknown) =>
    backendJson(circleUrl(accountId, id, `/members/${teamMemberId(remoteId)}`), { method: 'DELETE' }).then(teamDirectory));
  for (const action of ['activity', 'refresh'] as const) {
    ipcMain.handle(`teams:${action}`, (_event, accountId: unknown, input: unknown) => {
      const account = teamAccountId(accountId);
      const query = new URLSearchParams(Object.entries(parseTeamQuery(input)).map(([key, value]) => [key, String(value)]));
      return backendJson(accountUrl(account, `/${action}?${query}`), {
        method: action === 'refresh' ? 'POST' : 'GET',
        ...(action === 'refresh' ? { signal: AbortSignal.timeout(15 * 60_000) } : {}),
      }).then(async snapshot => parseTeamActivity(snapshot, await teamServer(account)));
    });
  }
  ipcMain.handle('repos:avatar', (_event, owner: unknown, refresh: unknown) => repositoryAvatar(owner, refresh));
  ipcMain.handle('avatars:cached', (_event, key: unknown) => cachedAvatar(key));
  ipcMain.handle('repos:profile', () => backendJson(`${backendBase()}/api/profile`));
  ipcMain.handle('repos:user-profile', (_event, login: string) =>
    backendJson(`${backendBase()}/api/profile/${encodeURIComponent(login)}`));
  // GitHub answers 404 for nobody by that name, and the backend 400 for an organization: neither is a person.
  ipcMain.handle('repos:github-user', (_event, login: string) =>
    backendJson<{ id: number; login: string }>(`${backendBase()}/api/profile/${encodeURIComponent(login)}/identity`)
      .then(({ id, login: name }) => ({ id, login: name }), (failure: unknown) => {
        if (failure instanceof BackendHttpError && (failure.status === 404 || failure.status === 400)) return null;
        throw failure;
      }));
  ipcMain.handle('repos:contribution', (_event, login: string) =>
    backendJson(`${backendBase()}/api/contribution-graph?${new URLSearchParams({ login })}`));
  ipcMain.handle('repos:contribution-day', (_event, login: string, date: string) =>
    backendJson(`${backendBase()}/api/contribution-graph/day?${new URLSearchParams({ login, date })}`));
  ipcMain.handle('repos:issue-preview', (_event, owner: string, repo: string, number: number) =>
    backendJson(
      `${backendBase()}/api/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${number}/preview`,
    ));
  ipcMain.handle('repos:code-snippet', (_event, request: GitHubCodeSnippetRequest) =>
    backendJson(`${backendBase()}/api/repos/${encodeURIComponent(request.owner)}/${encodeURIComponent(request.repo)}/code-snippet?${new URLSearchParams({
      commit: request.commit, path: request.path, startLine: String(request.startLine), endLine: String(request.endLine),
    })}`));

  ipcMain.handle('github:cli-available', () =>
    backendJson(`${backendBase()}/api/auth/github/cli`));
  ipcMain.handle('github:cli-import', async () => {
    const result = await backendJson(`${backendBase()}/api/auth/github/cli/import`, { method: 'POST' });
    githubAccountChanged();
    return result;
  });

  ipcMain.handle('external:open', (_event, url: unknown) => openOutside(url));
  ipcMain.handle('external:browsers', () => otherBrowsers());
  // Only the installed app can be the default: a development build would register the bare Electron runtime.
  ipcMain.handle('browser:default', () => ({ isDefault: app.isDefaultProtocolClient('https'), canSet: app.isPackaged }));
  ipcMain.handle('browser:default:set', () => {
    if (!app.isPackaged) throw new Error('Only the installed Shifting can be your default browser.');
    // macOS asks the user to confirm the change.
    app.setAsDefaultProtocolClient('http');
    app.setAsDefaultProtocolClient('https');
  });
  ipcMain.handle('external:open-with', (_event, url: unknown, browserPath: unknown) => openInOtherBrowser(url, browserPath));
  registerBrowserTabIpc(browserTabs, () => mainWindow);
  if (!isClient) taskBrowser.register();
  registerFocusBreakBackground(() => mainWindow);
  resourceIpc = registerResourceIpc({ backend: backendBase, json: backendJson, window: () => mainWindow, editors: ideViews, terminals: codeTerminals, pages: browserTabs });
  appNotices.register();
  // ⌥Space from any app opens the ⌘J Assistant, bringing Shifting forward first; while Shifting is in front it is ⌘J. It stays off while
  // another app, such as another assistant, holds the key.
  if (!isClient && !globalShortcut.register('Alt+Space', () => { void openAssistantAnywhere(); })) console.warn('Another app holds Alt+Space; it opens no Assistant');
  ideViews.register();
  artifactView.register();
  lessonMaterials.register();
  diagrams.register();
  ipcMain.handle('inapp:popout', (_event, id: string) => {
    const page = browserTabs.page(id);
    openPopup(page.url, page.partition);
  });
}

function startBackendServices(): void {
  if (backendServicesStarted || quitting) return;
  backendServicesStarted = true;
  workStarted.resolve();
  if (!isClient) void companion.start();
  ideViews.startQueries();
  appNotices.start();
  // A client of a Cloud host reads no Slack of its own: the host does.
  if (!isClient) slackGroup.start();
  if (!isClient) void taskBrowser.start();
  // A Cloud host's window leaves chat to the Mac app that opened it.
  if (clientHost === null) void chatFeed.hint();
  refreshDashboardInBackground();
  void pollPrNotifications();
  prNotificationTimer = setInterval(() => { void pollPrNotifications(); }, 5_000);
}

function showOpening(next: typeof opening): void {
  opening = next;
  if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('opening:changed');
}

/** The app's pages can show: links from other apps open in them from now on. */
function startupDone(): void {
  startupComplete = true;
  showOpening({ ready: true, failure: null });
  void openPendingLinks();
}

/** A backend that is only slow answers within this; one still silent then is said to have failed, and asked on. */
const START_LIMIT = 60_000;
let startAttempt = 0;
/**
 * Waits for the backend, then shows the work and starts what reads it. The window shows the opening meanwhile, and why the work isn't there
 * once waiting fails; a client's screens show from the start and say where it stands themselves.
 */
async function showWork(limit = START_LIMIT): Promise<void> {
  clearTimeout(backendRecoveryTimer);
  const attempt = ++startAttempt;
  const ready = await waitForBackendReady(limit);
  if (quitting || attempt !== startAttempt) return;
  if (!ready) {
    if (!startupComplete) showOpening({ ready: false, failure: startFailure() });
    backendRecoveryTimer = setTimeout(() => { void showWork(1000); }, 5_000);
    return;
  }
  await backendJson<AppPreferencesDto>(`${backendBase()}/api/settings/app`)
    .then(applyAppearance).catch(error => console.warn('Unable to load appearance; following system', error));
  if (quitting || attempt !== startAttempt) return;
  keepLastStart({ version: app.getVersion() });
  if (!startupComplete) startupDone();
  startBackendServices();
}

/** Try again on the opening screen. */
async function tryAgain(): Promise<void> {
  if (startupComplete || opening.failure === null) return;
  clearTimeout(backendRecoveryTimer);
  startAttempt++;
  showOpening({ ready: false, failure: null });
  try { await restartBackend(); }
  catch (error) { console.warn('Unable to start the backend again', error); }
  await showWork();
}

app.on('ready', async () => {
  configureApplication();
  powerMonitor.on('resume', () => companion.refreshHint());
  session.defaultSession.webRequest.onHeadersReceived({ urls: ['https://avatars.githubusercontent.com/*', 'https://github.com/*'] },
    (details, callback) => callback(avatarCacheHeaders(details)));
  stopPlainPictures(session.defaultSession);
  nativeTheme.on('updated', () => {
    for (const window of BrowserWindow.getAllWindows()) window.setBackgroundColor(windowBackground());
  });
  const last = lastStart();
  setTheme(last.theme);
  if (last.version !== undefined && last.version !== app.getVersion()) updatedTo = app.getVersion();
  // An update's parts go in place before the backend runs one; work on this Mac without its engine gets that first.
  settleParts();
  gettingReady = workRuns === 'mac' && needsPart('engine');
  registerIpc();
  // The window shows the opening while the backend starts, which takes seconds.
  void openWindow().catch(error => console.warn('Unable to open the window', error));
  if (!isClient && !firstStart && !gettingReady) {
    void spawnBackend().catch(error => console.warn('Unable to start the backend', error));
    await showWork();
  }
  else {
    // A client has a backend once it's in its account and its Cloud host answers, its first screen saying where it stands meanwhile;
    // a first start has none until its person answers it, which starts the app again once the engine is there.
    if (workRuns === 'host') await startClientLink(clientLinkHelper);
    if (quitting) return;
    startupDone();
    if (gettingReady) getEngine();
    // Quit before it's answered, the next start asks again.
    else if (firstStart) chooseWork(null);
    else backendRecoveryTimer = setTimeout(() => { void showWork(1000); }, 5_000);
  }
  if (quitting) return;
  // Either way of working keeps the app up to date; a window the Mac app opens onto its host leaves that to the Mac app.
  if (clientBackend === null) appUpdater.start();
});

/** Downloads the engine, then starts Shifting again to run it; a download that stops waits for the window's Try again. */
function getEngine(): void {
  fetchPart('engine').then(startWithEngine).catch(failure => console.warn('Unable to get the engine', failure));
}

let startingAgain = false;
/** A start that had no engine to run starts again once it's there. Once, however many downloads finish: each relaunch call starts another copy. */
function startWithEngine(): void {
  if (!gettingReady || needsPart('engine') || quitting || startingAgain) return;
  if (chatFeed.sendingStill) {
    setTimeout(startWithEngine, 1_000);
    return;
  }
  startingAgain = true;
  app.relaunch();
  app.quit();
}

// A focused browser or editor view keeps its keys from the renderer, so ⌘J, ⇧⌘J, ⌘L and ⌃Tab are caught before any page sees them.
app.on('web-contents-created', (_event, contents) => {
  contents.on('before-input-event', (event, input) => {
    const window = mainWindow;
    const assistant = isAssistantShortcut(input);
    const starred = isStarredShortcut(input);
    const usedLast = isUsedLastShortcut(input);
    if ((!assistant && !starred && !usedLast && !isNextTaskShortcut(input)) || !window || window.isDestroyed() || !window.isFocused()) return;
    // The window's own page hears ⌃Tab itself.
    if (usedLast && contents === window.webContents) return;
    event.preventDefault();
    if (input.isAutoRepeat) return;
    // A page whose last key was kept from it hears no key let go until the next press, and ⌃ let go is what opens the row.
    if (usedLast) window.webContents.sendInputEvent({ type: 'keyDown', keyCode: 'Control', modifiers: ['control'] });
    // The composer can take focus only once the window's own page has it back from a native view.
    if (contents !== window.webContents) window.webContents.focus();
    if (assistant) window.webContents.send('assistant:toggle');
    else if (starred) window.webContents.send('starred:toggle');
    else if (usedLast) window.webContents.send('used-last:press', input.shift ? -1 : 1);
    else void appNotices.next().catch(error => console.warn('Unable to open the next waiting task', error));
  });
});

app.on('window-all-closed', () => {
  // A Cloud host's window is the whole of its process, so closing it ends the process too.
  if (process.platform !== 'darwin' || isClient) app.quit();
});
function stopDesktopServices(): void {
  if (quitting) return;
  quitting = true;
  clearTimeout(backendRecoveryTimer);
  pairingApproval.stop();
  companion.stop();
  appNotices.stop();
  clearInterval(prNotificationTimer);
  // Streams read from the backend, so they stop before it does.
  agentSubscriptions.stopAll();
  taskBrowser.dispose();
  codeTerminals.stopAll();
  dictation.clearRecordings();
}
let quitsAnyway = false;
/** Asks once before a chat message that's still on its way waits for the next start, or is lost with its files. */
function mayQuit(): boolean {
  if (!chatFeed.sendingStill) return true;
  return quitsAnyway ||= dialog.showMessageBoxSync({
    type: 'question', message: 'A chat message is still being sent.', detail: chatFeed.sendingFiles ? 'If you quit now, it won’t arrive.' : 'If you quit now, it’s sent the next time you open Shifting.', buttons: ['Keep sending', 'Quit'], defaultId: 0, cancelId: 0,
  }) === 1;
}
app.on('before-quit', event => {
  // An update asked already, and the backend is gone by now.
  if (appUpdater.read().status !== 'restarting' && !mayQuit()) {
    event.preventDefault();
    return;
  }
  appUpdater.stop();
  // Best effort: the last minute of your-time goes out while the backend is still up.
  void resourceIpc?.stop();
  stopDesktopServices();
  ideViews.dispose();
  slackGroup.dispose();
  browserTabs.dispose();
  clearInterval(hostStatusTimer);
  chatFeed.close();
  sharedWork.close();
  killBackend();
  cloudHostWindows.close();
  clientLink?.close();
});
app.on('activate', () => {
  companion.refreshHint();
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.focus();
  }
  else if (app.isReady()) {
    void openWindow();
  }
});
