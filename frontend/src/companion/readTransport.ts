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
import { companionID, fields, nullable, object, readChecks, UUID, type Parse } from './contracts';
import { parseAssistantDetails, parseAssistantHome } from './assistantReadTransport';
import { parseTaskRead, parseTaskStep, parseTaskTurnFile, parseTaskTurns } from './taskReadTransport';
import { parseWorkItemRead } from './workItemReadTransport';
import { signedRequests, type SignedRequest } from './requestTransport';

export const READ_BYTES = 128 * 1024;
export type ReadQuery = { kind: 'catalog' | 'conversations' | 'assistantHome' | 'repositories' }
  | { kind: 'messages'; conversationID: string; limit: number }
  | { kind: 'workItems' | 'taskResults'; workspaceID: string }
  | { kind: 'task'; workspaceID: string; taskID: string }
  | { kind: 'taskTurns'; workspaceID: string; taskID: string; before: string | null }
  | { kind: 'taskStep'; workspaceID: string; taskID: string; turnID: string; step: number }
  | { kind: 'taskTurnFile'; workspaceID: string; taskID: string; turnID: string; path: string }
  | { kind: 'workItem'; workspaceID: string; workItemID: string }
  // A linked Jira ticket for the phone's item sheet, as this Mac saved it.
  | { kind: 'jiraTicket'; cloudID: string; issueID: string }
  // The open tasks this Mac's snapshot leaves out, a page at a time; search covers every one of them.
  | { kind: 'openTasks'; page: number; pageSize: number; search: string | null }
  // A private review's findings, from the computer that ran it.
  | { kind: 'pullRequestReview'; workspaceID: string; number: number; expectedHead: string; page: number; pageSize: number }
  // A task host's pull requests, from its own data; the helper lets a phone ask only a host, since a Mac's phones read GitHub or GitLab themselves.
  | { kind: 'pullRequests'; workspaceID: string; page: number; pageSize: number }
  | { kind: 'pullRequest'; workspaceID: string; number: number }
  | { kind: 'pullRequestDiscussion' | 'pullRequestFiles'; workspaceID: string; number: number; expectedHead: string; page: number; pageSize: number }
  | { kind: 'pullRequestPatch'; workspaceID: string; number: number; expectedHead: string; path: string }
  // Every account's limits and balance, and this Mac's tokens by day and hour in the phone's time zone.
  | { kind: 'usage'; zone: string }
  // GitHub repositories the phone may add here; empty search lists the account's recently pushed ones.
  | { kind: 'repositorySearch'; search: string }
  | { kind: 'workLinkCandidates'; search: string }
  // New work the phone is drafting with this Mac's model, and for a Jira ticket the sites and one project's work types.
  | { kind: 'workDraft'; conversationID: string }
  | { kind: 'jiraSites' }
  | { kind: 'jiraIssueTypes'; connectionID: string; cloudID: string; project: string }
  // What adding one repository here does, read again from GitHub when the phone picks it.
  | { kind: 'repositoryPreview'; repositoryID: number }
  // A phone's pull request and issue lists, and an issue's page, read by a Cloud host from GitHub.com with its own sign-in.
  | { kind: 'pullRequestSearch'; repositories: string[]; involvement: string; closed: boolean; text: string; requester: boolean; after: string | null }
  | { kind: 'issueSearch'; repositories: string[]; involvement: string; closed: boolean; text: string; after: string | null }
  | { kind: 'issue'; repository: string; number: number }
  // A pull request's commits, a check's job and a link's lines of code, read the same way.
  | { kind: 'pullRequestCommits'; repository: string; number: number }
  | { kind: 'checkJob'; repository: string; number: number; job: number }
  | { kind: 'codeLines'; repository: string; path: string; ref: string; first: number; last: number };
export type ReadRequest = { request: SignedRequest; query: ReadQuery };

const { text, id, integer, flag: boolean, version, list, uuid, oneOf } = readChecks('companion display');
const number = integer();
const positive = integer(1);
const head = (value: unknown): string => {
  if (typeof value !== 'string' || !/^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$/.test(value)) throw new Error('Invalid observed pull request head.');
  return value;
};
const envelope = { version, generatedAt: number, truncated: boolean };
const decimal = (minimum: number): Parse => value => {
  if (typeof value !== 'number' || !Number.isFinite(value) || value < minimum || Math.abs(value) > 1e15) throw new Error('Invalid companion display number.');
  return value;
};
// The backend writes times as ISO text; the phone's reads carry epoch milliseconds, as every other read does.
const epoch: Parse = value => {
  const milliseconds = Date.parse(text(40)(value));
  if (!Number.isSafeInteger(milliseconds) || milliseconds < 0) throw new Error('Invalid companion display time.');
  return milliseconds;
};
const usageWindow = fields({ id, label: text(200), usedPercent: decimal(0), startsAt: nullable(epoch), resetsAt: nullable(epoch),
  readings: list(fields({ at: epoch, usedPercent: decimal(0) }), 96) });
const usageAccount = fields({ id, label: text(200), usage: fields({ plan: nullable(text(64)), windows: list(usageWindow, 12),
  balances: list(fields({ amount: decimal(-1e15), currency: text(3) }), 4), checkedAt: epoch, message: nullable(text(500)) }) });
// A row holds one count per named model and one for the rest (1 to 4), or one per hour (exactly 24).
const counts = (minimum: number, maximum: number): Parse => value => {
  const values = list(number, maximum)(value) as unknown[];
  if (values.length < minimum) throw new Error('Too little companion display data.');
  return values;
};
const tokenRows = (minimum: number, width: number, maximum: number) => list(fields({ date: text(10), tokens: counts(minimum, width) }), maximum);
const conversation = fields({ id, title: text(2000), updatedAt: number, expiresAt: number, runningReplyID: nullable(id) });
const workspace = fields({ id, name: text(2000), repository: text(1600), watched: boolean, hostingAccountID: nullable(positive),
  hostingRepositoryID: nullable(positive), provider: text(32), serverHost: id, lastMetadataSyncAt: nullable(number), hostingLogin: nullable(id) });
const circle = fields({ id, hostingAccountID: positive, provider: text(32), serverHost: id, name: text(400), repositories: list(text(1600), 100), memberLogins: list(id, 200),
  hostingLogin: nullable(id) });
const absent: Parse = value => {
  if (value !== null) throw new Error('Unexpected navigation target field.');
  return null;
};
const choice = (...values: string[]): Parse => value => {
  if (typeof value !== 'string' || !values.includes(value)) throw new Error('Unsupported navigation destination.');
  return value;
};
const navigationTarget: Parse = value => {
  const source = object(value);
  const empty = { page: absent, workspaceID: absent, section: absent, taskID: absent, hostingAccountID: absent, hostingRepositoryID: absent, number: absent };
  switch (source.kind) {
    case 'page': return fields({ ...empty, kind: choice('page'), page: choice('pullRequests', 'recent', 'settings', 'circles', 'macs') })(source);
    case 'workspace': return fields({ ...empty, kind: choice('workspace'), workspaceID: id, section: choice('tasks', 'workItems', 'pullRequests') })(source);
    case 'task': return fields({ ...empty, kind: choice('task'), workspaceID: id, taskID: uuid })(source);
    case 'pullRequest': return fields({ ...empty, kind: choice('pullRequest'), workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, number: positive })(source);
    default: throw new Error('Unsupported navigation target.');
  }
};
const scope: Parse = value => {
  if (typeof value !== 'string' || !/^[0-9a-f]{64}$/.test(value)) throw new Error('Invalid navigation account.');
  return value;
};
const navigation = fields({ requestID: uuid, grantID: uuid, phoneID: uuid, macID: uuid, accountScope: scope, target: navigationTarget });
const messageFields = fields({ id, kind: text(32), text: text(16 * 1024), at: number, truncated: boolean, navigation: nullable(navigation) });
const message: Parse = value => {
  const parsed = object(messageFields(value));
  if (parsed.navigation !== null && parsed.kind !== 'RECEIPT') throw new Error('Only a receipt carries a navigation result.');
  return { ...parsed, ...parseAssistantDetails(value) };
};
const origin: Parse = value => {
  if (typeof value !== 'string' || !['github', 'gitlab', 'jira', 'local'].includes(value)) throw new Error('Invalid work item source.');
  return value;
};
const workItem = fields({ id, title: text(2000), kind: text(32), state: text(32), priority: text(32), revision: number, updatedAt: number, taskIDs: list(id, 100), truncated: boolean,
  source: origin, ref: nullable(text(256)), author: nullable(text(256)), labels: list(text(256), 16), comments: nullable(number),
  pullRequests: number, pullRequestsMerged: number, repositories: number, closeStage: nullable(text(32)) });
const taskResult = fields({ taskID: id, title: text(2000), state: text(32), turnID: nullable(id), text: nullable(text(16 * 1024)), updatedAt: number, expiresAt: number,
  cardExpiresAt: nullable(number), readyForDelivery: nullable(boolean), truncated: boolean });
function path(value: unknown): string {
  const result = text(2048)(value);
  if (!result || /\p{Cc}/u.test(result)) throw new Error('Invalid companion file path.');
  return result;
}
const reviewSummary = fields({ id, state: text(32), taskID: id, updatedAt: number, observedHead: nullable(head), active: boolean, runState: nullable(text(32)) });
// A finding's actions on the phone need its revision and version, where it stands in the review draft, and its questions; a
// backend from before them sends none.
const absentAsNull = (parse: Parse): Parse => value => value === undefined || value === null ? null : parse(value);
const findingMessage = fields({ mine: boolean, text: text(4000), at: number });
const finding = fields({ id, title: text(2000), body: text(8192), severity: nullable(text(32)), state: text(32), validatedHead: head, outdated: boolean,
  path: nullable(path), side: nullable(text(5)), startLine: nullable(positive), endLine: nullable(positive), code: nullable(text(512)), truncated: boolean,
  revision: absentAsNull(number), version: absentAsNull(number), draft: absentAsNull(text(16)), messages: absentAsNull(list(findingMessage, 6)),
  replying: absentAsNull(boolean) });
const person = fields({ name: text(200) });
const jiraTicket = fields({ version, generatedAt: number, cloudID: id, issueID: id, key: text(64), url: text(2000), title: text(2000), status: text(100), category: text(32),
  reporter: nullable(person), assignee: nullable(person), priority: nullable(text(100)), description: text(4000),
  comments: list(fields({ author: text(200), body: text(2000), at: number }), 10), updatedAt: number });
const openTask = fields({ workspaceID: id, taskID: uuid, title: text(2000), repository: text(1600), agent: text(64), line: text(300), at: number });
const visibility = oneOf('public', 'private', 'internal');
const foundRepository = fields({ repositoryID: positive, fullName: id, owner: id, description: nullable(text(2000)), visibility, yours: boolean,
  workspaceID: nullable(id), pushedAt: nullable(number) });
const hostRepository = fields({ workspaceID: id, fullName: id, owner: id, yours: boolean, visibility: oneOf('public', 'private', 'internal', 'unknown'),
  tasks: number, running: number });
// Words a person typed to find a repository: maybe none, never padded or with control characters.
const repositorySearch = (value: unknown): string => {
  const search = text(200)(value);
  if (search !== search.trim() || /\p{Cc}/u.test(search)) throw new Error('Invalid companion repository search.');
  return search;
};
const workLink = fields({ kind: choice('PULL_REQUEST', 'TASK'), key: text(512), title: text(2000), state: choice('WORKING', 'MERGED', 'IDLE', 'ENDED', 'UNKNOWN'),
  status: text(256) });
const jiraProject = (value: unknown): string => {
  if (typeof value !== 'string' || !/^[A-Z][A-Z0-9_]{0,31}$/.test(value)) throw new Error('Invalid Jira project.');
  return value;
};
const draft = fields({ title: text(2000), description: text(8000), destination: oneOf('LOCAL', 'ISSUE', 'JIRA'), repositories: list(text(256), 10) });
/** GitHub.com's owner/name, never a "." or ".." for either part. */
const fullName = (value: unknown): string => {
  const name = text(200)(value);
  const parts = name.split('/');
  if (parts.length !== 2 || parts.some(part => !/^[A-Za-z0-9._-]+$/.test(part) || part === '.' || part === '..')) throw new Error('Invalid companion repository.');
  return name;
};
const words = (value: unknown): string => {
  const result = text(256)(value);
  if (/\p{Cc}/u.test(result)) throw new Error('Invalid companion search.');
  return result;
};
const cursor = (value: unknown): string => {
  const result = text(200)(value);
  if (!result || /\p{Cc}/u.test(result)) throw new Error('Invalid companion search cursor.');
  return result;
};
/** A file in a repository, never with an empty, "." or ".." step. */
const filePath = (value: unknown): string => {
  const result = text(1024)(value);
  if (!result || /\p{Cc}/u.test(result) || result.split('/').some(part => !part || part === '.' || part === '..')) throw new Error('Invalid companion file path.');
  return result;
};
const gitRef = (value: unknown): string => {
  const result = text(256)(value);
  if (!result || /\p{Cc}/u.test(result)) throw new Error('Invalid companion git ref.');
  return result;
};
const searched = (value: unknown): string[] => {
  const names = list(fullName, 50)(value) as string[];
  if (names.length === 0) throw new Error('Invalid companion search.');
  return names;
};
const foundPullRequest = fields({ repository: fullName, number: positive, title: text(2000), author: text(256), state: oneOf('open', 'closed', 'merged'),
  draft: boolean, updatedAt: number, endedAt: nullable(number), headSha: text(64), requestedReviewers: list(text(256), 20), viewerRequested: boolean,
  reviewRequester: nullable(text(256)), checks: nullable(oneOf('passing', 'failing', 'pending')),
  checkCounts: nullable(fields({ passed: number, failed: number, pending: number })), comments: nullable(number), labels: list(text(200), 5),
  reviewDecision: nullable(text(32)) });
const foundIssue = fields({ repository: fullName, number: positive, title: text(2000), author: text(256), closed: boolean, updatedAt: number,
  labels: list(text(200), 5), comments: nullable(number), linkedPullRequests: nullable(number) });
const pullRequestScope = { workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive };
const pullRequestRow = fields({ id: positive, number: positive, repository: text(1600), title: text(2000), author: id, state: text(32), draft: boolean,
  updatedAt: number, expiresAt: nullable(number), origin: text(32), requestedReviewers: list(id, 200), ciStatus: nullable(text(32)), expectedHead: nullable(head),
  truncated: boolean, comments: nullable(number), labels: list(text(200), 20), reviewDecision: nullable(text(32)) });
const check = fields({ id: nullable(positive), name: text(1000), status: nullable(text(100)), conclusion: nullable(text(100)), startedAt: nullable(number),
  completedAt: nullable(number) });
const facts = fields({ additions: nullable(number), deletions: nullable(number), approvals: nullable(number), labels: list(text(200), 50), url: nullable(text(2048)),
  merge: oneOf('now', 'queue'), mergePending: boolean, mergeState: nullable(text(64)), assignees: list(id, 50), milestone: nullable(text(256)) });
const pullRequest = fields({ ...envelope, ...pullRequestScope, provider: text(32), serverHost: id, id: positive, number: positive, title: text(2000), author: text(256),
  state: text(32), draft: boolean, body: text(16 * 1024), expectedHead: nullable(head), requestedReviewers: list(id, 200), requestedReviewersComplete: boolean,
  viewerCanWrite: nullable(boolean), validatedAt: number, permissionsValidatedAt: number, checksValidatedAt: number, checks: list(check, 100), checksComplete: boolean,
  stale: boolean, headRef: nullable(text(1000)), baseRef: nullable(text(1000)),
  linkedTask: nullable(fields({ ...pullRequestScope, number: positive, taskID: uuid, title: text(2000), state: oneOf('OPEN', 'COMPLETED', 'FAILED'),
    computerID: nullable(uuid) })),
  linksComplete: boolean, cardExpiresAt: nullable(number), facts });
const section = { ...envelope, ...pullRequestScope, number: positive, expectedHead: head, validatedAt: number, stale: boolean };
const discussionComment = fields({ id: nullable(positive), actor: text(256), at: nullable(number), body: text(2048), truncated: boolean, bot: nullable(boolean) });
const discussionThread = fields({ path, line: nullable(positive), side: nullable(oneOf('LEFT', 'RIGHT')), resolved: boolean, outdated: boolean,
  comments: list(discussionComment, 50), truncated: boolean, hunk: nullable(text(64 * 1024)), originalLine: nullable(positive), originalStartLine: nullable(positive) });
const discussionEvent = fields({ id: positive, event: text(100), actor: nullable(text(256)), at: nullable(number), body: text(4096), thread: nullable(discussionThread),
  truncated: boolean, subject: nullable(text(256)), review: nullable(text(256)), bot: nullable(boolean), url: nullable(text(2048)) });
const changedFile = fields({ path, status: text(32), additions: number, deletions: number, patchAvailable: boolean });
const schemas: Record<ReadQuery['kind'], Parse> = {
  assistantHome: parseAssistantHome,
  task: parseTaskRead,
  taskTurns: parseTaskTurns,
  taskStep: parseTaskStep,
  taskTurnFile: parseTaskTurnFile,
  workItem: parseWorkItemRead,
  jiraTicket,
  pullRequestReview: fields({ ...envelope, workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, number: positive, expectedHead: head,
    validatedAt: nullable(number), stale: boolean, page: positive, pageSize: positive, hasNext: boolean, review: nullable(reviewSummary), findings: list(finding, 50) }),
  catalog: fields({ ...envelope, workspaces: list(workspace, 100), circles: list(circle, 100), mac: fields({ model: nullable(text(64)), version: text(32) }) }),
  conversations: fields({ ...envelope, conversations: list(conversation, 50) }),
  messages: fields({ ...envelope, conversation, messages: list(message, 50) }),
  workItems: fields({ ...envelope, workspaceID: id, workItems: list(workItem, 100) }),
  taskResults: fields({ ...envelope, workspaceID: id, results: list(taskResult, 100) }),
  openTasks: fields({ ...envelope, page: positive, pageSize: positive, search: nullable(text(200)), tasks: list(openTask, 50), total: number, hasNext: boolean }),
  usage: fields({ ...envelope, accounts: list(usageAccount, 20), tokens: fields({ models: list(text(200), 3), days: tokenRows(1, 4, 30), hours: tokenRows(24, 24, 7) }),
    modelNames: list(text(200), 3) }),
  repositorySearch: fields({ ...envelope, search: repositorySearch, repositories: list(foundRepository, 20) }),
  workLinkCandidates: fields({ ...envelope, search: repositorySearch, candidates: list(workLink, 30) }),
  workDraft: fields({ version, generatedAt: number, conversationID: uuid, state: oneOf('drafting', 'ready', 'failed', 'created'),
    messages: list(fields({ role: oneOf('user', 'agent'), text: text(4000) }), 12), draft: nullable(draft), error: nullable(text(2000)),
    workspaceID: nullable(id), workItemID: nullable(id) }),
  jiraSites: fields({ version, generatedAt: number, sites: list(fields({ connectionID: id, cloudID: id, name: text(256) }), 30) }),
  jiraIssueTypes: fields({ version, generatedAt: number, connectionID: id, cloudID: id, project: jiraProject, types: list(fields({ id, name: text(256) }), 30) }),
  repositoryPreview: fields({ version, generatedAt: number, repositoryID: positive, fullName: id, owner: id, visibility, yours: boolean, fork: nullable(id),
    forkRequired: boolean, workspaceID: nullable(id) }),
  repositories: fields({ ...envelope, repositories: list(hostRepository, 100) }),
  pullRequests: fields({ ...envelope, ...pullRequestScope, provider: text(32), serverHost: id, lastMetadataSyncAt: nullable(number), page: positive, pageSize: positive,
    pullRequests: list(pullRequestRow, 100), hasNext: boolean }),
  pullRequest,
  pullRequestDiscussion: fields({ ...section, page: positive, pageSize: positive, events: list(discussionEvent, 50), hasNext: boolean,
    threads: nullable(list(discussionThread, 100)) }),
  pullRequestFiles: fields({ ...section, page: positive, pageSize: positive, files: list(changedFile, 50), hasNext: boolean }),
  pullRequestPatch: fields({ ...section, path, patch: nullable(text(64 * 1024)), unavailableReason: nullable(text(256)) }),
  pullRequestSearch: fields({ ...envelope, viewer: text(256), pullRequests: list(foundPullRequest, 25), next: nullable(cursor) }),
  issueSearch: fields({ ...envelope, issues: list(foundIssue, 25), next: nullable(cursor) }),
  issue: fields({ ...envelope, repository: fullName, number: positive, issue: foundIssue, body: text(16 * 1024), url: nullable(text(2048)),
    comments: list(fields({ author: text(256), at: nullable(number), body: text(2048) }), 30), assignees: list(text(256), 20), milestone: nullable(text(256)),
    linked: list(fields({ number: positive, title: text(2000), closed: boolean }), 10) }),
  pullRequestCommits: fields({ ...envelope, repository: fullName, number: positive,
    commits: list(fields({ sha: text(64), title: text(256), author: text(256), at: nullable(number) }), 250) }),
  checkJob: fields({ ...envelope, repository: fullName, number: positive, job: positive, log: text(8192),
    steps: list(fields({ name: text(200), status: text(32), conclusion: nullable(text(32)), startedAt: nullable(number), completedAt: nullable(number) }), 100) }),
  codeLines: fields({ ...envelope, repository: fullName, path: filePath, ref: gitRef, first: positive, lines: list(text(2048), 4) }),
};

function query(value: unknown): ReadQuery {
  const row = object(value);
  switch (row.kind) {
    case 'catalog': case 'conversations': case 'assistantHome': case 'repositories': case 'jiraSites': return { kind: row.kind };
    case 'workDraft': return { kind: row.kind, conversationID: uuid(row.conversationID) };
    case 'jiraIssueTypes': return { kind: row.kind, connectionID: id(row.connectionID), cloudID: id(row.cloudID), project: jiraProject(row.project) };
    case 'messages': {
      const conversationID = id(row.conversationID);
      if (!UUID.test(conversationID)) throw new Error('Invalid companion conversation.');
      return { kind: row.kind, conversationID, limit: integer(1, 50)(row.limit) };
    }
    case 'workItem': return { kind: row.kind, workspaceID: id(row.workspaceID), workItemID: id(row.workItemID) };
    case 'jiraTicket': return { kind: row.kind, cloudID: id(row.cloudID), issueID: id(row.issueID) };
    case 'task': {
      const taskID = id(row.taskID);
      if (!UUID.test(taskID)) throw new Error('Invalid companion task.');
      return { kind: row.kind, workspaceID: id(row.workspaceID), taskID };
    }
    case 'taskTurns': {
      const taskID = id(row.taskID);
      const before = row.before === undefined || row.before === null ? null : id(row.before);
      if (!UUID.test(taskID) || before !== null && !UUID.test(before)) throw new Error('Invalid companion task.');
      return { kind: row.kind, workspaceID: id(row.workspaceID), taskID, before };
    }
    case 'taskStep': {
      const taskID = id(row.taskID);
      const turnID = id(row.turnID);
      if (!UUID.test(taskID) || !UUID.test(turnID)) throw new Error('Invalid companion task.');
      return { kind: row.kind, workspaceID: id(row.workspaceID), taskID, turnID, step: integer(1)(row.step) };
    }
    case 'taskTurnFile': {
      const taskID = id(row.taskID);
      const turnID = id(row.turnID);
      const path = row.path;
      // A repository path the turn changed: relative, without parent steps or control characters.
      if (!UUID.test(taskID) || !UUID.test(turnID) || typeof path !== 'string' || path.length === 0 || path.length > 1024 || path.startsWith('/')
        || path.split('/').includes('..') || /\p{Cc}/u.test(path)) throw new Error('Invalid companion task file.');
      return { kind: row.kind, workspaceID: id(row.workspaceID), taskID, turnID, path };
    }
    case 'pullRequestReview': case 'pullRequestDiscussion': case 'pullRequestFiles':
      return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(1, 2_147_483_647)(row.number), expectedHead: head(row.expectedHead),
        page: integer(1, 10000)(row.page), pageSize: integer(1, 50)(row.pageSize) };
    case 'workItems': case 'taskResults': return { kind: row.kind, workspaceID: id(row.workspaceID) };
    case 'pullRequests': return { kind: row.kind, workspaceID: id(row.workspaceID), page: integer(1, 10000)(row.page), pageSize: integer(1, 100)(row.pageSize) };
    case 'pullRequest': return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(1, 2_147_483_647)(row.number) };
    case 'pullRequestPatch': return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(1, 2_147_483_647)(row.number),
      expectedHead: head(row.expectedHead), path: path(row.path) };
    case 'openTasks': {
      const search = row.search === undefined || row.search === null ? null : text(200)(row.search);
      if (search !== null && (!search || search !== search.trim() || /\p{Cc}/u.test(search))) throw new Error('Invalid companion task search.');
      return { kind: row.kind, page: integer(1, 10000)(row.page), pageSize: integer(1, 50)(row.pageSize), search };
    }
    case 'usage': {
      // The same characters the phone allows; the backend then checks it names a real zone.
      const zone = text(64)(row.zone);
      if (!/^[A-Za-z0-9_+\-/]{1,64}$/.test(zone)) throw new Error('Invalid companion time zone.');
      return { kind: row.kind, zone };
    }
    case 'repositorySearch': case 'workLinkCandidates': return { kind: row.kind, search: repositorySearch(row.search) };
    case 'repositoryPreview': return { kind: row.kind, repositoryID: positive(row.repositoryID) };
    case 'pullRequestSearch': return { kind: row.kind, repositories: searched(row.repositories),
      involvement: oneOf('any', 'authored', 'reviewRequested')(row.involvement) as string, closed: boolean(row.closed), text: words(row.text),
      requester: boolean(row.requester), after: row.after === undefined || row.after === null ? null : cursor(row.after) };
    case 'issueSearch': return { kind: row.kind, repositories: searched(row.repositories),
      involvement: oneOf('assigned', 'created', 'mentioned')(row.involvement) as string, closed: boolean(row.closed), text: words(row.text),
      after: row.after === undefined || row.after === null ? null : cursor(row.after) };
    case 'issue': case 'pullRequestCommits': return { kind: row.kind, repository: fullName(row.repository), number: integer(1, 2_147_483_647)(row.number) };
    case 'checkJob': return { kind: row.kind, repository: fullName(row.repository), number: integer(1, 2_147_483_647)(row.number), job: positive(row.job) };
    case 'codeLines': {
      const first = integer(1, 2_147_483_647)(row.first);
      return { kind: row.kind, repository: fullName(row.repository), path: filePath(row.path), ref: gitRef(row.ref), first,
        last: integer(first, 2_147_483_647)(row.last) };
    }
    default: throw new Error('Unsupported companion read query.');
  }
}

export function readRequests(value: unknown): ReadRequest[] {
  if (value === undefined || value === null) return [];
  if (!Array.isArray(value) || value.length > 4) throw new Error('Too many companion read queries.');
  return value.map(value => {
    const row = object(value);
    return { request: signedRequests([row.request])[0], query: query(row.query) };
  });
}

/** Reads phones watch on the link or the server, each until its time in epoch milliseconds. */
export type WatchedRead = ReadRequest & { phoneID: string; until: number };

export function watchedReads(value: unknown): WatchedRead[] {
  if (value === undefined || value === null) return [];
  if (!Array.isArray(value) || value.length > 64) throw new Error('Too many watched companion reads.');
  return value.map(value => {
    const row = object(value);
    if (!Number.isSafeInteger(row.until)) throw new Error('Invalid watched companion read.');
    return { request: signedRequests([row.request])[0], query: query(row.query), phoneID: companionID(row.phoneID), until: row.until as number };
  });
}

/** An interest never supplies a URL, verb, or backend path. Only these local read routes can be selected. */
export function readRoute(query: ReadQuery): string {
  switch (query.kind) {
    case 'catalog': return '/catalog';
    case 'assistantHome': return '/assistant/home';
    case 'conversations': return '/conversations';
    case 'messages': return `/conversations/${encodeURIComponent(query.conversationID)}?limit=${query.limit}`;
    case 'workItem': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/work-items/${encodeURIComponent(query.workItemID)}`;
    case 'jiraTicket': return `/jira-tickets/${encodeURIComponent(query.cloudID)}/${encodeURIComponent(query.issueID)}`;
    case 'task': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/tasks/${encodeURIComponent(query.taskID)}`;
    case 'taskTurns': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/tasks/${encodeURIComponent(query.taskID)}/turns${query.before === null ? ''
      : `?${new URLSearchParams({ before: query.before })}`}`;
    case 'taskStep': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/tasks/${encodeURIComponent(query.taskID)}/turns/${encodeURIComponent(query.turnID)}`
      + `/steps/${query.step}`;
    case 'taskTurnFile': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/tasks/${encodeURIComponent(query.taskID)}/turns/`
      + `${encodeURIComponent(query.turnID)}/file?${new URLSearchParams({ path: query.path })}`;
    case 'pullRequestReview': return `/pull-requests/${query.number}/review?${new URLSearchParams({ workspaceID: query.workspaceID,
      expectedHead: query.expectedHead, page: String(query.page), pageSize: String(query.pageSize) })}`;
    case 'workItems': return `/work-items?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
    case 'taskResults': return `/task-results?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
    case 'usage': return `/usage?${new URLSearchParams({ zone: query.zone })}`;
    case 'openTasks': return `/open-tasks?${new URLSearchParams({ page: String(query.page), pageSize: String(query.pageSize),
      ...query.search === null ? {} : { search: query.search } })}`;
    case 'repositorySearch': return `/repository-search?${new URLSearchParams({ search: query.search })}`;
    case 'workLinkCandidates': return `/work-items/link-candidates?${new URLSearchParams({ search: query.search })}`;
    case 'workDraft': return `/work-drafts/${encodeURIComponent(query.conversationID)}`;
    case 'jiraSites': return '/jira-sites';
    case 'jiraIssueTypes': return `/jira-types?${new URLSearchParams({ connectionID: query.connectionID, cloudID: query.cloudID, project: query.project })}`;
    case 'repositoryPreview': return `/repository-preview?${new URLSearchParams({ repositoryID: String(query.repositoryID) })}`;
    case 'repositories': return '/repositories';
    case 'pullRequests': return `/pull-requests?${new URLSearchParams({ workspaceID: query.workspaceID, page: String(query.page), pageSize: String(query.pageSize) })}`;
    case 'pullRequest': return `/pull-requests/${query.number}?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
    case 'pullRequestDiscussion': case 'pullRequestFiles':
      return `/pull-requests/${query.number}/${query.kind === 'pullRequestFiles' ? 'files' : 'discussion'}?${new URLSearchParams({ workspaceID: query.workspaceID,
        expectedHead: query.expectedHead, page: String(query.page), pageSize: String(query.pageSize) })}`;
    case 'pullRequestPatch': return `/pull-requests/${query.number}/patch?${new URLSearchParams({ workspaceID: query.workspaceID,
      expectedHead: query.expectedHead, path: query.path })}`;
    case 'pullRequestSearch': case 'issueSearch': return `/github/${query.kind === 'issueSearch' ? 'issues' : 'pull-requests'}?${new URLSearchParams([
      ...query.repositories.map(name => ['repository', name]), ['involvement', query.involvement], ['closed', String(query.closed)], ['text', query.text],
      ...query.kind === 'pullRequestSearch' ? [['requester', String(query.requester)]] : [], ...query.after === null ? [] : [['after', query.after]]])}`;
    case 'issue': return `/github/issues/${query.number}?${new URLSearchParams({ repository: query.repository })}`;
    case 'pullRequestCommits': return `/github/pull-requests/${query.number}/commits?${new URLSearchParams({ repository: query.repository })}`;
    case 'checkJob': return `/github/pull-requests/${query.number}/jobs/${query.job}?${new URLSearchParams({ repository: query.repository })}`;
    case 'codeLines': return `/github/code-lines?${new URLSearchParams({ repository: query.repository, path: query.path, ref: query.ref, first: String(query.first),
      last: String(query.last) })}`;
  }
}

/** Select public fields before serialization. No future backend fields automatically become cloud data. */
export function readProjection(query: ReadQuery, value: unknown): string {
  const projection = object(schemas[query.kind](value));
  if ('workspaceID' in query && projection.workspaceID !== query.workspaceID
    || query.kind === 'messages' && object(projection.conversation).id !== query.conversationID
    || 'number' in query && projection.number !== query.number
    || 'expectedHead' in query && projection.expectedHead !== query.expectedHead
    || 'page' in query && (projection.page !== query.page || projection.pageSize !== query.pageSize)
    || (query.kind === 'task' || query.kind === 'taskTurns' || query.kind === 'taskStep' || query.kind === 'taskTurnFile') && projection.taskID !== query.taskID
    || query.kind === 'taskStep' && (projection.turnID !== query.turnID || projection.step !== query.step)
    || query.kind === 'taskTurnFile' && (projection.turnID !== query.turnID || projection.path !== query.path)
    || query.kind === 'workItem' && projection.workItemID !== query.workItemID
    || query.kind === 'pullRequestPatch' && projection.path !== query.path
    || query.kind === 'jiraTicket' && (projection.cloudID !== query.cloudID || projection.issueID !== query.issueID)
    || (query.kind === 'openTasks' || query.kind === 'repositorySearch' || query.kind === 'workLinkCandidates') && projection.search !== query.search
    || query.kind === 'repositoryPreview' && projection.repositoryID !== query.repositoryID
    || (query.kind === 'issue' || query.kind === 'pullRequestCommits' || query.kind === 'checkJob' || query.kind === 'codeLines') && projection.repository !== query.repository
    || query.kind === 'checkJob' && projection.job !== query.job
    || query.kind === 'codeLines' && (projection.path !== query.path || projection.ref !== query.ref || projection.first !== query.first)
    || query.kind === 'workDraft' && projection.conversationID !== query.conversationID
    || query.kind === 'jiraIssueTypes' && (projection.connectionID !== query.connectionID || projection.cloudID !== query.cloudID || projection.project !== query.project)) throw new Error('The projection does not match the selected query.');
  if (query.kind === 'messages' && (projection.messages as unknown[]).length > query.limit
    || query.kind === 'pullRequestReview' && (projection.findings as unknown[]).length > query.pageSize
    || query.kind === 'pullRequests' && (projection.pullRequests as unknown[]).length > query.pageSize
    || query.kind === 'pullRequestDiscussion' && (projection.events as unknown[]).length > query.pageSize
    || query.kind === 'pullRequestFiles' && (projection.files as unknown[]).length > query.pageSize
    || query.kind === 'openTasks' && (projection.tasks as unknown[]).length > query.pageSize) throw new Error('The projection exceeds the selected page.');
  if (query.kind === 'pullRequest' && projection.linkedTask !== null) {
    const task = object(projection.linkedTask);
    if (task.workspaceID !== projection.workspaceID || task.hostingAccountID !== projection.hostingAccountID
      || task.hostingRepositoryID !== projection.hostingRepositoryID || task.number !== projection.number) throw new Error('The linked task belongs to another pull request.');
  }
  const encoded = Buffer.from(JSON.stringify(projection));
  if (encoded.length > READ_BYTES) throw new Error('The projection exceeds the companion display limit.');
  return encoded.toString('base64');
}
