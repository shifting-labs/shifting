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
import { object, UUID } from './contracts';
import { parseAssistantDetails, parseAssistantToday } from './assistantReadTransport';
import { parseTaskRead } from './taskReadTransport';
import { parseWorkItemRead } from './workItemReadTransport';
import { signedRequests, type SignedRequest } from './requestTransport';

export const READ_BYTES = 128 * 1024;
export type ReadQuery = { kind: 'catalog' | 'conversations' | 'assistantToday' }
  | { kind: 'messages'; conversationID: string; limit: number }
  | { kind: 'pullRequests'; workspaceID: string; page: number; pageSize: number }
  | { kind: 'pullRequest'; workspaceID: string; number: number }
  | { kind: 'workItems' | 'taskResults'; workspaceID: string }
  | { kind: 'task'; workspaceID: string; taskID: string }
  | { kind: 'workItem'; workspaceID: string; workItemID: string }
  | { kind: 'pullRequestDiscussion' | 'pullRequestFiles' | 'pullRequestReview'; workspaceID: string; number: number; expectedHead: string; page: number; pageSize: number }
  | { kind: 'pullRequestPatch'; workspaceID: string; number: number; expectedHead: string; path: string };
export type ReadRequest = { request: SignedRequest; query: ReadQuery };

type Parse = (value: unknown) => unknown;
function string(value: unknown, maximum: number): string {
  if (typeof value !== 'string' || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) throw new Error('Invalid companion display text.');
  return value;
}
function id(value: unknown): string {
  const result = string(value, 256);
  if (!result || /\s/u.test(result) || Array.from(result).some(character => character.charCodeAt(0) < 32
    || character.charCodeAt(0) >= 127 && character.charCodeAt(0) <= 159)) throw new Error('Invalid companion display identifier.');
  return result;
}
function integer(value: unknown, minimum = 0, maximum = Number.MAX_SAFE_INTEGER): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum || value > maximum) throw new Error('Invalid companion display number.');
  return value;
}
function boolean(value: unknown): boolean {
  if (typeof value !== 'boolean') throw new Error('Invalid companion display flag.');
  return value;
}
function version(value: unknown): 1 {
  if (value !== 1) throw new Error('Unsupported companion display version.');
  return value;
}
const text = (maximum: number): Parse => value => string(value, maximum);
const number: Parse = value => integer(value);
const positive: Parse = value => integer(value, 1);
const nullable = (parse: Parse): Parse => value => value === null ? null : parse(value);
const list = (parse: Parse, maximum: number): Parse => value => {
  if (!Array.isArray(value) || value.length > maximum) throw new Error('Too much companion display data.');
  return value.map(parse);
};
const fields = (schema: Record<string, Parse>): Parse => value => {
  const source = object(value);
  return Object.fromEntries(Object.entries(schema).map(([key, parse]) => [key, parse(source[key])]));
};
const head = (value: unknown): string => {
  if (typeof value !== 'string' || !/^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$/.test(value)) throw new Error('Invalid observed pull request head.');
  return value;
};
const envelope = { version, generatedAt: number, truncated: boolean };
const conversation = fields({ id, title: text(2000), updatedAt: number, expiresAt: number, runningReplyID: nullable(id) });
const workspace = fields({ id, name: text(2000), repository: text(1600), watched: boolean, hostingAccountID: nullable(positive),
  hostingRepositoryID: nullable(positive), provider: text(32), serverHost: id, lastMetadataSyncAt: nullable(number), hostingLogin: nullable(id) });
const circle = fields({ id, hostingAccountID: positive, provider: text(32), serverHost: id, name: text(400), repositories: list(text(1600), 100), memberLogins: list(id, 200),
  hostingLogin: nullable(id) });
const pullRequest = fields({ id: positive, number: positive, repository: text(1600), title: text(2000), author: id, state: text(32), draft: boolean,
  updatedAt: number, expiresAt: nullable(number), origin: text(32), requestedReviewers: list(id, 200), reviewRequester: nullable(id), ciStatus: nullable(text(32)), expectedHead: nullable(head), truncated: boolean });
const check = fields({ id: nullable(positive), name: text(1000), status: nullable(text(100)), conclusion: nullable(text(100)), startedAt: nullable(number), completedAt: nullable(number) });
const uuid: Parse = value => {
  const result = id(value);
  if (!UUID.test(result)) throw new Error('Invalid navigation device or request.');
  return result;
};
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
const workItem = fields({ id, title: text(2000), kind: text(32), state: text(32), priority: text(32), revision: number, updatedAt: number, taskIDs: list(id, 100), truncated: boolean });
const taskResult = fields({ taskID: id, title: text(2000), state: text(32), turnID: nullable(id), text: nullable(text(16 * 1024)), updatedAt: number, expiresAt: number,
  cardExpiresAt: nullable(number), readyForDelivery: nullable(boolean), truncated: boolean });
function path(value: unknown): string {
  const result = string(value, 2048);
  if (!result || Array.from(result).some(character => /[\p{Cc}]/u.test(character))) throw new Error('Invalid companion file path.');
  return result;
}
const prSection = { ...envelope, workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, number: positive,
  expectedHead: head, validatedAt: nullable(number), stale: boolean };
const pagedSection = { ...prSection, page: positive, pageSize: positive, hasNext: boolean };
const discussionComment = fields({ id: nullable(positive), actor: text(256), at: nullable(number), body: text(2048), truncated: boolean });
const discussionThread = fields({ path, line: nullable(positive), side: nullable(text(5)), resolved: boolean, outdated: boolean,
  comments: list(discussionComment, 10), truncated: boolean });
const discussionEvent = fields({ id: positive, event: text(100), actor: nullable(text(256)), at: nullable(number), body: text(4096),
  thread: nullable(discussionThread), truncated: boolean });
const diffFile = fields({ path, status: text(32), additions: number, deletions: number, patchAvailable: boolean });
const reviewSummary = fields({ id, state: text(32), taskID: id, updatedAt: number, observedHead: nullable(head), active: boolean, runState: nullable(text(32)) });
const finding = fields({ id, title: text(2000), body: text(8192), severity: nullable(text(32)), state: text(32), validatedHead: head, outdated: boolean,
  path: nullable(path), side: nullable(text(5)), startLine: nullable(positive), endLine: nullable(positive), truncated: boolean });
const prLinkScope = { workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, number: positive };
const prTaskLink = fields({ ...prLinkScope, taskID: uuid, title: text(2000), state: choice('OPEN', 'COMPLETED', 'FAILED') });
const prReviewLink = fields({ ...prLinkScope, reviewID: id, taskID: uuid, state: choice('OPEN'), observedHead: nullable(head), updatedAt: number });
const schemas: Record<ReadQuery['kind'], Parse> = {
  assistantToday: parseAssistantToday,
  task: parseTaskRead,
  workItem: parseWorkItemRead,
  pullRequestDiscussion: fields({ ...pagedSection, events: list(discussionEvent, 50) }),
  pullRequestFiles: fields({ ...pagedSection, files: list(diffFile, 50) }),
  pullRequestPatch: fields({ ...prSection, path, patch: nullable(text(64 * 1024)), unavailableReason: nullable(text(256)) }),
  pullRequestReview: fields({ ...pagedSection, review: nullable(reviewSummary), findings: list(finding, 50) }),
  catalog: fields({ ...envelope, workspaces: list(workspace, 100), circles: list(circle, 100) }),
  conversations: fields({ ...envelope, conversations: list(conversation, 50) }),
  messages: fields({ ...envelope, conversation, messages: list(message, 50) }),
  pullRequests: fields({ ...envelope, workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, provider: text(32), serverHost: id,
    lastMetadataSyncAt: nullable(number), page: positive, pageSize: positive, pullRequests: list(pullRequest, 100), hasNext: boolean }),
  pullRequest: fields({ ...envelope, workspaceID: id, hostingAccountID: positive, hostingRepositoryID: positive, provider: text(32), serverHost: id,
    id: nullable(positive), number: positive, title: text(2000), author: text(256), state: text(32), draft: boolean, body: text(16 * 1024), expectedHead: nullable(head),
    requestedReviewers: list(id, 200), requestedReviewersComplete: boolean, viewerCanWrite: nullable(boolean), validatedAt: number, permissionsValidatedAt: nullable(number),
    checksValidatedAt: nullable(number), checks: list(check, 100), checksComplete: boolean,
    headRef: nullable(text(1000)), baseRef: nullable(text(1000)), linkedTask: nullable(prTaskLink), privateReview: nullable(prReviewLink), linksComplete: boolean, stale: boolean,
    cardExpiresAt: nullable(number) }),
  workItems: fields({ ...envelope, workspaceID: id, workItems: list(workItem, 100) }),
  taskResults: fields({ ...envelope, workspaceID: id, results: list(taskResult, 100) }),
};

function query(value: unknown): ReadQuery {
  const row = object(value);
  switch (row.kind) {
    case 'catalog': case 'conversations': case 'assistantToday': return { kind: row.kind };
    case 'messages': {
      const conversationID = id(row.conversationID);
      if (!UUID.test(conversationID)) throw new Error('Invalid companion conversation.');
      return { kind: row.kind, conversationID, limit: integer(row.limit, 1, 50) };
    }
    case 'pullRequests': return { kind: row.kind, workspaceID: id(row.workspaceID), page: integer(row.page, 1, 10000), pageSize: integer(row.pageSize, 1, 100) };
    case 'pullRequest': return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(row.number, 1, 2_147_483_647) };
    case 'workItem': return { kind: row.kind, workspaceID: id(row.workspaceID), workItemID: id(row.workItemID) };
    case 'task': {
      const taskID = id(row.taskID);
      if (!UUID.test(taskID)) throw new Error('Invalid companion task.');
      return { kind: row.kind, workspaceID: id(row.workspaceID), taskID };
    }
    case 'pullRequestDiscussion': case 'pullRequestFiles': case 'pullRequestReview':
      return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(row.number, 1, 2_147_483_647), expectedHead: head(row.expectedHead),
        page: integer(row.page, 1, 10000), pageSize: integer(row.pageSize, 1, 50) };
    case 'pullRequestPatch': return { kind: row.kind, workspaceID: id(row.workspaceID), number: integer(row.number, 1, 2_147_483_647),
      expectedHead: head(row.expectedHead), path: path(row.path) };
    case 'workItems': case 'taskResults': return { kind: row.kind, workspaceID: id(row.workspaceID) };
    default: throw new Error('Unsupported companion read query.');
  }
}

export function readRequests(value: unknown): ReadRequest[] {
  if (value === undefined || value === null) return [];
  if (!Array.isArray(value) || value.length > 1) throw new Error('Too many companion read queries.');
  return value.map(value => {
    const row = object(value);
    return { request: signedRequests([row.request])[0], query: query(row.query) };
  });
}

/** An interest never supplies a URL, verb, or backend path. Only these local read routes can be selected. */
export function readRoute(query: ReadQuery): string {
  switch (query.kind) {
    case 'catalog': return '/catalog';
    case 'assistantToday': return '/assistant/today';
    case 'conversations': return '/conversations';
    case 'messages': return `/conversations/${encodeURIComponent(query.conversationID)}?limit=${query.limit}`;
    case 'pullRequests': return `/pull-requests?${new URLSearchParams({ workspaceID: query.workspaceID, page: String(query.page), pageSize: String(query.pageSize) })}`;
    case 'pullRequest': return `/pull-requests/${query.number}?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
    case 'workItem': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/work-items/${encodeURIComponent(query.workItemID)}`;
    case 'task': return `/read/workspaces/${encodeURIComponent(query.workspaceID)}/tasks/${encodeURIComponent(query.taskID)}`;
    case 'pullRequestDiscussion': case 'pullRequestFiles': case 'pullRequestReview': {
      const section = { pullRequestDiscussion: 'discussion', pullRequestFiles: 'files', pullRequestReview: 'review' }[query.kind];
      return `/pull-requests/${query.number}/${section}?${new URLSearchParams({ workspaceID: query.workspaceID, expectedHead: query.expectedHead,
        page: String(query.page), pageSize: String(query.pageSize) })}`;
    }
    case 'pullRequestPatch': return `/pull-requests/${query.number}/patch?${new URLSearchParams({ workspaceID: query.workspaceID,
      expectedHead: query.expectedHead, path: query.path })}`;
    case 'workItems': return `/work-items?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
    case 'taskResults': return `/task-results?${new URLSearchParams({ workspaceID: query.workspaceID })}`;
  }
}

/** Select public fields before serialization. No future backend fields automatically become cloud data. */
export function readProjection(query: ReadQuery, value: unknown): string {
  const projection = object(schemas[query.kind](value));
  if ('workspaceID' in query && projection.workspaceID !== query.workspaceID
    || query.kind === 'messages' && object(projection.conversation).id !== query.conversationID
    || query.kind === 'pullRequests' && (projection.page !== query.page || projection.pageSize !== query.pageSize)
    || 'number' in query && projection.number !== query.number
    || 'expectedHead' in query && projection.expectedHead !== query.expectedHead
    || 'page' in query && (projection.page !== query.page || projection.pageSize !== query.pageSize)
    || query.kind === 'pullRequestPatch' && projection.path !== query.path
    || query.kind === 'task' && projection.taskID !== query.taskID
    || query.kind === 'workItem' && projection.workItemID !== query.workItemID) throw new Error('The projection does not match the selected query.');
  if (query.kind === 'messages' && (projection.messages as unknown[]).length > query.limit
    || query.kind === 'pullRequests' && (projection.pullRequests as unknown[]).length > query.pageSize
    || query.kind === 'pullRequestDiscussion' && (projection.events as unknown[]).length > query.pageSize
    || query.kind === 'pullRequestFiles' && (projection.files as unknown[]).length > query.pageSize
    || query.kind === 'pullRequestReview' && (projection.findings as unknown[]).length > query.pageSize) throw new Error('The projection exceeds the selected page.');
  if (query.kind === 'pullRequest') {
    for (const linked of [projection.linkedTask, projection.privateReview]) {
      if (linked === null) continue;
      const target = object(linked);
      if (target.workspaceID !== projection.workspaceID || target.hostingAccountID !== projection.hostingAccountID
        || target.hostingRepositoryID !== projection.hostingRepositoryID || target.number !== projection.number) throw new Error('Linked work belongs to another pull request scope.');
    }
  }
  const encoded = Buffer.from(JSON.stringify(projection));
  if (encoded.length > READ_BYTES) throw new Error('The projection exceeds the companion display limit.');
  return encoded.toString('base64');
}
