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
import { count, flag, object, text } from '../../pulls/wireParse';


/** One discussion as the backend projects it. The seed and provider session are not sent. */
export type TaskDiscussionDto = {
  id: string;
  taskId: string;
  turnId: string;
  quote: string;
  occurrence: number;
  resolved: boolean;
  pending: boolean;
  providerLane: string;
  messages: DiscussionMessageDto[];
  version: number;
  createdAt: string;
  updatedAt: string;
  /** The pull request comment a private thread is about; null on a passage discussion. */
  comment: DiscussionCommentDto | null;
  replyDraft: string | null;
  replyDraftError: string | null;
};

export type DiscussionCommentDto = { repo: string; number: number; key: string };

/** The two agents a comment or a card can be talked over with. */
export type TalkAgent = 'DEVELOPER' | 'REVIEWER';

export type SharedMessageDto = { id: string; author: 'USER' | 'AGENT'; body: string; createdAt: string };

/** What a question shared of the talk with the other agent, which wrote the answers. The copy never changes. */
export type TalkShareDto = { from: TalkAgent; messages: SharedMessageDto[] };

/**
 * What the next question to one agent would share of the talk with the other: the newest whole questions and answers that fit, how many
 * messages are new to it in all, and the account it runs on where they were written on another.
 */
export type TalkOfferDto = { to: TalkAgent; messages: SharedMessageDto[]; total: number; receiver: string | null };

/** `taskId` is the task the question would go to, where there is one. */
export type CommentTalkQuery = { workspaceId: string; repo: string; number: number; key: string; to: TalkAgent; taskId: string | null };

export type DiscussionMessageDto = {
  id: string;
  author: 'USER' | 'AGENT';
  body: string;
  createdAt: string;
  error: string | null;
  /** What a question shared; absent where it shared nothing. */
  shared?: TalkShareDto;
};

export type DiscussionQuery = { taskId: string; workspaceId: string };
export type OpenDiscussionRequest = DiscussionQuery & {
  turnId: string; quote: string; occurrence: number; question: string;
};
export type AskDiscussionRequest = DiscussionQuery & { discussionId: string; question: string };
export type ResolveDiscussionRequest = DiscussionQuery & { discussionId: string; resolved: boolean; expectedVersion: number };
export type RetryDiscussionRequest = DiscussionQuery & { discussionId: string; messageId: string };
export type AskCommentDiscussionRequest = DiscussionQuery & { repo: string; number: number; key: string; question: string; shared?: string[] };
export type DraftDiscussionReplyRequest = DiscussionQuery & { discussionId: string };

/** Why a question cannot be sent while another discussion on the task is being answered. */
export const ANSWERING_ELSEWHERE = 'The agent is answering another question on this task';

/** Mirrors DiscussionPrompt.SUMMARY_REQUEST: the hidden question a private thread's summary answers. */
export const SUMMARY_REQUEST = 'Summarize this review comment.';

export function isSummaryRequest(message: DiscussionMessageDto): boolean {
  return message.author === 'USER' && message.body === SUMMARY_REQUEST;
}

export type CommentSummaryDto = {
  ask: string;
  valid: 'yes' | 'partly' | 'no' | 'unsure';
  why: string;
  do: 'yes' | 'no' | 'your_call';
  plan: string;
  size: '' | 'trivial' | 'small' | 'big';
};

const SUMMARY_VALUES: { [K in keyof CommentSummaryDto]: readonly string[] | null } = {
  ask: null, valid: ['yes', 'partly', 'no', 'unsure'], why: null, do: ['yes', 'no', 'your_call'], plan: null, size: ['', 'trivial', 'small', 'big'],
};

/** The verdict the backend stored as an agent message, or null when the body is anything else. */
export function parseCommentSummary(body: string): CommentSummaryDto | null {
  let value: unknown;
  try {
    value = JSON.parse(body);
  }
  catch {
    return null;
  }
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return null;
  const row = value as Record<string, unknown>;
  const keys = Object.keys(SUMMARY_VALUES) as (keyof CommentSummaryDto)[];
  if (Object.keys(row).length !== keys.length) return null;
  for (const key of keys) {
    const field = row[key];
    const allowed = SUMMARY_VALUES[key];
    if (typeof field !== 'string' || (allowed !== null && !allowed.includes(field))) return null;
  }
  return row as CommentSummaryDto;
}

/** A stored verdict in words, or null when the body is anything else. */
export function commentSummaryText(body: string): string | null {
  const summary = parseCommentSummary(body);
  return summary === null ? null : [summary.ask, `Valid: ${summary.valid}`, `Why: ${summary.why}`, `Change it: ${summary.do === 'your_call' ? 'your call' : summary.do}`,
    ...summary.plan === '' ? [] : [`Plan: ${summary.plan}`], ...summary.size === '' ? [] : [`Size: ${summary.size}`]].join('\n');
}

export function parseDiscussionReplyDraft(value: unknown): string {
  return text(object(value).text);
}

function comment(value: unknown): DiscussionCommentDto | null {
  if (value == null) return null;
  const row = object(value);
  return { repo: text(row.repo), number: count(row.number), key: text(row.key) };
}
function said(value: unknown): SharedMessageDto {
  const row = object(value);
  const author = text(row.author);
  if (author !== 'USER' && author !== 'AGENT') throw new Error('Invalid discussion author');
  return { id: text(row.id), author, body: text(row.body), createdAt: text(row.createdAt) };
}

function talkAgent(value: unknown): TalkAgent {
  if (value !== 'DEVELOPER' && value !== 'REVIEWER') throw new Error('Invalid agent');
  return value;
}

function messages(value: unknown): SharedMessageDto[] {
  if (!Array.isArray(value)) throw new Error('Invalid shared messages');
  return value.map(said);
}

function message(value: unknown): DiscussionMessageDto {
  const row = object(value);
  const shared = row.shared == null ? null : object(row.shared);
  return {
    ...said(value),
    error: row.error == null ? null : text(row.error),
    ...shared === null ? {} : { shared: { from: talkAgent(shared.from), messages: messages(shared.messages) } },
  };
}

export function parseTalkOffer(value: unknown): TalkOfferDto {
  const row = object(value);
  return { to: talkAgent(row.to), messages: messages(row.messages), total: count(row.total), receiver: row.receiver == null ? null : text(row.receiver) };
}

export function parseTaskDiscussion(value: unknown): TaskDiscussionDto {
  const row = object(value);
  if (!Array.isArray(row.messages)) throw new Error('Invalid discussion messages');
  return {
    id: text(row.id),
    taskId: text(row.taskId),
    turnId: text(row.turnId),
    quote: text(row.quote),
    occurrence: count(row.occurrence),
    resolved: flag(row.resolved),
    pending: flag(row.pending),
    providerLane: text(row.providerLane),
    messages: row.messages.map(message),
    version: count(row.version),
    createdAt: text(row.createdAt),
    updatedAt: text(row.updatedAt),
    comment: comment(row.comment),
    replyDraft: row.replyDraft == null ? null : text(row.replyDraft),
    replyDraftError: row.replyDraftError == null ? null : text(row.replyDraftError),
  };
}

export function parseTaskDiscussions(value: unknown): TaskDiscussionDto[] {
  if (!Array.isArray(value)) throw new Error('Invalid discussion list');
  return value.map(parseTaskDiscussion);
}
