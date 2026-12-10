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
import type { InlineReviewCommentDto } from '../types';

export type PendingCommentChange =
  | { kind: 'add'; comment: InlineReviewCommentDto }
  | { kind: 'edit'; id: string; expectedBody: string; body: string }
  | { kind: 'remove'; id: string; expectedBody: string };

export function changeSavedComment(comment: InlineReviewCommentDto, body: string | null): PendingCommentChange {
  const id = comment.draftItemId;
  if (!id) throw new Error('Reload the saved review comment and try again.');
  if (body === null) return { kind: 'remove', id, expectedBody: comment.body };
  if (!body.trim()) throw new Error('Enter a comment before saving.');
  return { kind: 'edit', id, expectedBody: comment.body, body: body.trim() };
}

export function pendingCommentScope(target: { repo: string; number: number; workspaceId?: string; accountId?: number }): string {
  return JSON.stringify([target.workspaceId ?? target.accountId ?? null, target.repo.toLowerCase(), target.number]);
}
