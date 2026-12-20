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

import { list, object, oneOf, optionalText, text, type WithOptional } from '../pulls/wireParse';
import type { IssueFilter, RepositoryIssueSnapshotDto, StoryLinkDto } from '../types';


export type WorkSource = 'LOCAL' | 'ISSUE' | 'JIRA';
export type HostingProviderName = 'GITHUB' | 'GITLAB';
export type UnifiedWorkItem = {
  id: string; source: WorkSource; title: string; description: string; status: string; closed: boolean; updatedAt: string;
  reference: { kind: GoalItemKind; key: string; label: string; title: string; addedAt: string } | null;
  work: WorkItemDto | null;
  /** The workspace that owns the work, or that a ticket is assigned to; null for a ticket no workspace has yet. */
  workspaceId?: string | null;
  /** The repositories the work touches: its issue's and linked pull requests', else its workspace's. */
  repositories?: string[];
  /** Who hosts an issue. */
  provider?: HostingProviderName | null;
};
/** What happens to a work item's issue or ticket once the work is done. `status` names the Jira status; null takes the one done status. */
export type CloseRule = { mode: 'ASK' | 'AUTO'; status: string | null; comment: boolean; includeUnmerged?: boolean };
export type WorkItemClosing = ReturnType<typeof parseClosing>;
/** Work the agent drafted from a conversation; only the user's Create makes it. */
export type WorkDraftDto = { title: string; description: string };
export type WorkDraftMessage = { role: 'USER' | 'AGENT'; text: string; draft?: WorkDraftDto };
/** Where drafted work goes; which provider an issue goes to is its repository's. */
export type WorkDraftDestination = 'LOCAL' | 'ISSUE' | 'JIRA';
export type WorkDraftRequest = {
  /** Names the answer, so `stopWorkDraft` can stop it. */
  key: string;
  /** The one workspace the work is for; null for any of them. */
  workspaceId: string | null;
  destination: WorkDraftDestination;
  repository: string | null;
  messages: WorkDraftMessage[];
};
/** `destination` and `repositories`, the main one first, are where the user's words put the work, with or without a draft. */
export type WorkDraftReply = { message: string; draft: WorkDraftDto | null; destination: WorkDraftDestination; repositories: string[] };

export function parseWorkDraftReply(value: unknown): WorkDraftReply {
  const reply = object(value, 'work draft reply');
  const draft = reply.draft == null ? null : object(reply.draft, 'work draft');
  return {
    message: text(reply.message, 'work draft message'),
    draft: draft === null ? null : { title: text(draft.title, 'work draft title'), description: typeof draft.description === 'string' ? draft.description : '' },
    destination: oneOf(reply.destination, ['LOCAL', 'ISSUE', 'JIRA'] as const, 'work draft destination'),
    repositories: list(reply.repositories, 'work draft repositories', entry => text(entry, 'work draft repository')),
  };
}
export type Publication = {
  source: 'ISSUE' | 'JIRA'; expectedRevision: number; connectionId?: string; cloudId?: string; project?: string; issueTypeId?: string;
};
export type WorkItemContextLink = {
  targetId: string; id: string; source: WorkSource; title: string; status: string; available: boolean;
  reference: { kind: 'ISSUE' | 'JIRA'; key: string; label: string } | null;
};
export type WorkItemBridge = {
  listUnifiedWorkItems: (workspaceId: string, localOnly?: boolean) => Promise<UnifiedWorkItem[]>;
  listWorkItemContextLinks: (workspaceId: string, itemId: string) => Promise<WorkItemContextLink[]>;
  linkWorkItemContext: (workspaceId: string, itemId: string, expectedRevision: number, targetId: string) => Promise<WorkItemDto>;
  unlinkWorkItemContext: (workspaceId: string, itemId: string, expectedRevision: number, targetId: string) => Promise<WorkItemDto>;
  publishWorkItem: (workspaceId: string, id: string, request: Publication) => Promise<WorkItemDto>;
  reconcileWorkItem: (workspaceId: string, id: string, destination: Publication, key: string) => Promise<WorkItemDto>;
  workItemJiraTypes: (workspaceId: string, connectionId: string, cloudId: string, project: string) => Promise<{ id: string; name: string }[]>;
  specWorkItem: (workspaceId: string, checkId: string, candidateId: string) => Promise<WorkItemDto>;
  /** Every workspace's work and the issues and tickets it tracks, with the user's tickets that no work has yet. */
  listEveryWorkItem: () => Promise<UnifiedWorkItem[]>;
  /** A page of the stored open issues of every watched repository this provider hosts that match the filter, the most recently updated first. */
  listEveryIssue: (provider: HostingProviderName, page: number, size: number, filter?: IssueFilter) => Promise<IssueCardPage>;
  linkWorkItem: (workspaceId: string, itemId: string, expectedRevision: number, kind: 'PULL_REQUEST' | 'TASK', key: string) => Promise<WorkItemDto>;
  unlinkWorkItem: (workspaceId: string, itemId: string, expectedRevision: number, kind: 'PULL_REQUEST' | 'TASK', key: string) => Promise<WorkItemDto>;
  /** Pull requests and agent tasks of every workspace that a work item can link. */
  workItemLinkCandidates: (query: string) => Promise<GoalItemDto[]>;
  setWorkItemCloseRule: (workspaceId: string, itemId: string, expectedRevision: number, rule: CloseRule | null) => Promise<WorkItemDto>;
  closeWorkItemSource: (workspaceId: string, itemId: string) => Promise<WorkItemDto>;
  dismissWorkItemClose: (workspaceId: string, itemId: string) => Promise<WorkItemDto>;
  /** Work whose issue or ticket waits on the user: ready while its rule asks first, or a close that failed. */
  workItemsReadyToClose: () => Promise<WorkItemDto[]>;
  /** The agent's next reply about new work. `files` are drafts that wait in main, each with the place of its message. */
  draftWork: (request: WorkDraftRequest, files: { id: string; title: string; message: number }[]) => Promise<WorkDraftReply>;
  stopWorkDraft: (key: string) => Promise<void>;
};
export function parseWorkItemContextLink(value: unknown): WorkItemContextLink {
  if (value === null || typeof value !== 'object') throw new Error('Malformed context link');
  const link = value as Record<string, unknown>;
  if (typeof link.targetId !== 'string' || typeof link.id !== 'string' || typeof link.title !== 'string' || typeof link.status !== 'string'
      || typeof link.available !== 'boolean' || !['LOCAL', 'ISSUE', 'JIRA'].includes(String(link.source))) throw new Error('Malformed context link');
  let reference: WorkItemContextLink['reference'] = null;
  if (link.reference != null) {
    if (typeof link.reference !== 'object') throw new Error('Malformed context link source');
    const ref = link.reference as Record<string, unknown>;
    if ((ref.kind !== 'ISSUE' && ref.kind !== 'JIRA') || typeof ref.key !== 'string' || typeof ref.label !== 'string') throw new Error('Malformed context link source');
    reference = { kind: ref.kind, key: ref.key, label: ref.label };
  }
  return { targetId: link.targetId, id: link.id, source: link.source as WorkSource, title: link.title, status: link.status, available: link.available, reference };
}
export function parseUnifiedWorkItem(value: unknown): UnifiedWorkItem {
  if (value === null || typeof value !== 'object') throw new Error('Malformed work item');
  const v = value as Record<string, unknown>;
  if (typeof v.id !== 'string' || typeof v.title !== 'string' || typeof v.description !== 'string' || typeof v.status !== 'string'
      || typeof v.closed !== 'boolean' || typeof v.updatedAt !== 'string' || !['LOCAL', 'ISSUE', 'JIRA'].includes(String(v.source))) throw new Error('Malformed work item');
  let reference: UnifiedWorkItem['reference'] = null;
  if (v.reference != null) {
    const r = v.reference as Record<string, unknown>;
    if (!['ISSUE', 'JIRA'].includes(String(r.kind)) || typeof r.key !== 'string' || typeof r.label !== 'string' || typeof r.title !== 'string' || typeof r.addedAt !== 'string') throw new Error('Malformed work item source');
    reference = { kind: r.kind as GoalItemKind, key: r.key, label: r.label, title: r.title, addedAt: r.addedAt };
  }
  return { id: v.id, source: v.source as WorkSource, title: v.title, description: v.description, status: v.status, closed: v.closed,
    updatedAt: v.updatedAt, reference, work: v.work == null ? null : parseWorkItem(v.work),
    workspaceId: typeof v.workspaceId === 'string' ? v.workspaceId : null,
    repositories: Array.isArray(v.repositories) ? v.repositories.filter((repo): repo is string => typeof repo === 'string') : [],
    provider: v.provider === 'GITHUB' || v.provider === 'GITLAB' ? v.provider : null };
}

/** An open issue with the workspace that watches its repository, as the list's card draws it. */
export type IssueCard = RepositoryIssueSnapshotDto['issues'][number] & { workspaceId: string; repository: string };
/** One page of open issues; `syncedAt` is the oldest last full sync of the repositories it covers. */
export type IssueCardPage = { issues: IssueCard[]; page: number; totalIssues: number; hasMore: boolean; syncedAt: string | null };

function parseClosing(value: unknown) {
  const closing = object(value, 'work item closing');
  const rule = object(closing.rule, 'close rule');
  return {
    rule: { mode: oneOf(rule.mode, ['ASK', 'AUTO'] as const, 'close rule mode'), status: optionalText(rule.status), comment: rule.comment === true, includeUnmerged: rule.includeUnmerged === true } satisfies CloseRule,
    /** What the rule closes: a ticket's key or an issue's number. */
    source: text(closing.source, 'closing source'),
    stage: oneOf(closing.stage, ['WAITING', 'READY', 'CLOSED', 'FAILED'] as const, 'closing stage'),
    /** What it waits on, what was done, or why closing failed. */
    detail: text(closing.detail, 'closing detail'),
    /** The user chose Not now, so no card asks until the rule changes. */
    dismissed: closing.dismissed === true,
  };
}
export function workItemRoute(workspaceId: string, id?: string): string {
  return `#/workspaces/${encodeURIComponent(workspaceId)}/issues?source=local${id ? `&work=${encodeURIComponent(id)}` : ''}`;
}

export const GOAL_ITEM_KINDS = ['PULL_REQUEST', 'ISSUE', 'JIRA', 'TASK'] as const;

export type GoalItemKind = typeof GOAL_ITEM_KINDS[number];

/** A goal item, or a candidate for one, as the backend read it from local stores. */
export type GoalItemDto = Omit<ReturnType<typeof parseGoalItem>, 'priority'> & { priority?: string | null };

export function parseGoalItem(value: unknown) {
  const source = object(value, 'goal item');
  const activity = source.activity === null || source.activity === undefined ? null : object(source.activity, 'goal item activity');
  if (typeof source.blocked !== 'boolean') throw new Error('Malformed goal item blocked');
  return {
    kind: oneOf(source.kind, GOAL_ITEM_KINDS, 'goal item kind'),
    /** owner/repo#number, connection:cloud:issue for a Jira ticket, or the task id. */
    key: text(source.key, 'goal item key'),
    /** The display reference, such as #123, ENG-412 or Task. */
    label: text(source.label, 'goal item label'),
    title: text(source.title, 'goal item title'),
    state: oneOf(source.state, ['IDLE', 'WORKING', 'MERGED', 'ENDED', 'UNKNOWN'] as const, 'goal item state'),
    /** The item's own status, such as Merged, In Progress or Running. */
    status: text(source.status, 'goal item status'),
    blocked: source.blocked,
    url: optionalText(source.url),
    activity: activity === null ? null : { text: text(activity.text, 'goal activity text'), at: text(activity.at, 'goal activity time') },
    /** Candidates have no addition time. */
    addedAt: optionalText(source.addedAt),
    /** The source’s own priority, without mapping it to the work item’s. */
    ...(typeof source.priority === 'string' ? { priority: source.priority } : {}),
  };
}

export const parseList = <T>(value: unknown, parse: (entry: unknown) => T, what: string): T[] => list(value, what, parse);

export type WorkItemDto = Omit<ReturnType<typeof parseWorkItem>, 'epicId' | 'closing'> & { epicId?: string | null; closing?: WorkItemClosing | null };
export type WorkItemState = WorkItemDto['state'];
export type WorkItemKind = WorkItemDto['kind'];
export type CompletionRule = WorkItemDto['completionRule'];
export type WorkItemPriority = WorkItemDto['priority'];
export type CreateWorkItem = Pick<WorkItemDto, 'id' | 'title' | 'kind' | 'acceptanceCriteria' | 'completionRule' | 'epicId'>;
/** Work an Epic took in, and the other Epic it left, if any. */
export type EpicJoinDto = { item: WorkItemDto; movedFrom: string | null };
/** A provider's child issue or Jira child ticket an Epic's source reports, as Shifting last read it. */
export type EpicChildDto = ReturnType<typeof parseEpicChild>;
/** Work the Development model proposed for an Epic, waiting until the user accepts or dismisses it. */
export type EpicProposalDto = EpicRecordDto['proposals'][number];
/** An Epic the Development model drafted from a conversation; only the user's approval creates it. */
export type EpicDraftDto = { title: string; description: string; context: string };
/** One turn of the Create Epic conversation; an agent turn keeps the draft it showed, so the model knows what the user answers. */
export type EpicDraftMessage = { role: 'USER' | 'AGENT'; text: string; draft?: EpicDraftDto };
/** `create`: the user's latest message approved the draft shown before this reply. */
export type EpicDraftReply = { message: string; draft: EpicDraftDto | null; create: boolean };
/** An Epic's children: which were synced into work, which the source dropped since, and whether to offer syncing. */
export type EpicRecordDto = WithOptional<ReturnType<typeof parseEpicRecord>, 'breakdownNote'>;
export type WorkItemDecision = {
  operationId: string;
  expectedRevision: number;
  action: 'EDIT' | 'BEGIN' | 'ACCEPT' | 'FINISH' | 'DROP' | 'REOPEN' | 'PRIORITIZE' | 'BLOCK' | 'UNBLOCK';
  title?: string;
  acceptanceCriteria?: string;
  completionRule?: CompletionRule;
  detail: string;
  priority?: WorkItemPriority;
  /** The work BLOCK makes this item wait on, or UNBLOCK stops it waiting on. */
  blocker?: string;
  /** Dropping work others wait on also stops them waiting on it. */
  releaseDependents?: boolean;
};

export function parseWorkItem(value: unknown) {
  const item = object(value, 'work item');
  if (!Number.isSafeInteger(item.revision) || (item.revision as number) < 0) throw new Error('Malformed work item revision');
  return {
    id: text(item.id, 'work item id'),
    isEpic: item.isEpic === true,
    workspaceId: text(item.workspaceId, 'work item workspace'),
    title: text(item.title, 'work item title'),
    kind: oneOf(item.kind, ['LEARN', 'INVESTIGATE', 'DEVELOP'] as const, 'work item kind'),
    acceptanceCriteria: text(item.acceptanceCriteria, 'work item criteria'),
    completionRule: oneOf(item.completionRule, ['MERGED_DELIVERY', 'ACCEPTED_RESULT'] as const, 'completion rule'),
    state: oneOf(item.state, ['PLANNED', 'WORKING', 'DONE', 'DROPPED'] as const, 'work item state'),
    revision: item.revision as number,
    links: parseList<GoalItemDto>(item.links, parseGoalItem, 'work item links'),
    /** Work items used as reference context without changing source or development ownership. */
    contextLinks: item.contextLinks == null ? [] : parseList(item.contextLinks, value => {
      const link = object(value, 'work item context link');
      return { targetId: text(link.targetId, 'context link target'), title: text(link.title, 'context link title') };
    }, 'work item context links'),
    history: parseList(item.history, (value) => {
      const event = object(value, 'work item history');
      return { operationId: text(event.operationId, 'operation'), action: text(event.action, 'action'), detail: text(event.detail, 'detail'), at: text(event.at, 'time') };
    }, 'work item history'),
    createdAt: text(item.createdAt, 'work item created'),
    updatedAt: text(item.updatedAt, 'work item updated'),
    priority: oneOf(item.priority, ['HIGH', 'NORMAL', 'LOW'] as const, 'work item priority'),
    /** The same Epic’s work this item waits on. */
    blockedBy: parseList(item.blockedBy, (value) => text(value, 'work item blocker'), 'work item blockers'),
    /** Local item, issue or Jira ticket identifying the Epic. Lower ranks come first, with ties in creation order. */
    ...(item.epicId == null ? {} : { epicId: text(item.epicId, 'work item Epic'), epicRank: Number.isSafeInteger(item.epicRank) ? item.epicRank as number : 0 }),
    /** Where the close rule stands; absent without one. */
    ...(item.closing == null ? {} : { closing: parseClosing(item.closing) }),
  };
}

function parseEpicChild(value: unknown) {
  const child = object(value, 'Epic child');
  return {
    identity: text(child.identity, 'Epic child identity'),
    kind: oneOf(child.kind, ['ISSUE', 'JIRA'] as const, 'Epic child kind'),
    key: text(child.key, 'Epic child key'),
    label: text(child.label, 'Epic child label'),
    title: typeof child.title === 'string' ? child.title : '',
    status: typeof child.status === 'string' ? child.status : '',
    closed: child.closed === true,
    url: optionalText(child.url),
  };
}

export function parseEpicRecord(value: unknown) {
  const record = object(value, 'Epic');
  return {
    id: text(record.id, 'Epic id'),
    children: parseList(record.children, parseEpicChild, 'Epic children'),
    synced: parseList(record.synced, (identity) => text(identity, 'synced child'), 'synced children'),
    /** Previously synced children that the source no longer reports. */
    former: parseList(record.former, parseEpicChild, 'former Epic children'),
    childrenReadAt: optionalText(record.childrenReadAt),
    childrenTruncated: record.childrenTruncated === true,
    offered: record.offered === true,
    /** A concluded Epic leaves the drawer. */
    concludedAt: optionalText(record.concludedAt),
    /** What the user accepted the Epic delivered. */
    outcome: typeof record.outcome === 'string' ? record.outcome : '',
    proposals: parseList(record.proposals, (value) => {
      const proposal = object(value, 'Epic proposal');
      return {
        id: text(proposal.id, 'Epic proposal id'), title: text(proposal.title, 'Epic proposal title'),
        /** The check that tells the work is done. */
        doneWhen: text(proposal.doneWhen, 'Epic proposal done-when'),
        /** Initial context for the agent. Proposals saved before this was recorded have an empty description. */
        description: typeof proposal.description === 'string' ? proposal.description : '', background: optionalText(proposal.background),
        evidence: optionalText(proposal.evidence), reproduceSteps: optionalText(proposal.reproduceSteps),
      };
    }, 'Epic proposals'),
    breakingDown: record.breakingDown === true,
    breakdownError: optionalText(record.breakdownError),
    /** The last breakdown’s explanation when it found no more work. */
    breakdownNote: optionalText(record.breakdownNote),
    story: record.story === undefined || record.story === null ? null : (() => {
      const story = object(record.story, 'Epic story');
      return { workspaceId: text(story.workspaceId, 'story workspace'), artifactId: text(story.artifactId, 'story conversation') } satisfies StoryLinkDto;
    })(),
  };
}

function parseEpicDraft(value: unknown): EpicDraftDto {
  const draft = object(value, 'Epic draft');
  return { title: text(draft.title, 'Epic draft title'), description: typeof draft.description === 'string' ? draft.description : '',
    context: typeof draft.context === 'string' ? draft.context : '' };
}

export function parseEpicDraftReply(value: unknown): EpicDraftReply {
  const reply = object(value, 'Epic draft reply');
  return { message: text(reply.message, 'Epic draft message'), draft: reply.draft == null ? null : parseEpicDraft(reply.draft), create: reply.create === true };
}

export function parseConcludedEpics(value: unknown): string[] {
  return parseList(value, (id) => text(id, 'concluded Epic'), 'concluded Epics');
}

export function parseEpicJoin(value: unknown): EpicJoinDto {
  const join = object(value, 'Epic join');
  return { item: parseWorkItem(join.item), movedFrom: optionalText(join.movedFrom) };
}
