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
import type { PullRequestDetailDto } from '../types';
import type { AgentReviewDto, ReviewFindingDto } from './agent-review/contracts';
import { draftItemFor, findingInResults, firstLine } from './agent-review/model';
import type { LocalReviewThreadDto } from './local-review/types';

type Activity = PullRequestDetailDto['recentActivity'][number];

/** One comment on the Changes page, as its list, stepper and counts see it. */
export type DiffComment = {
  /** Also the `data-comment-key` of the comment's place on the page. */
  key: string;
  path: string;
  startLine: number | null;
  line: number | null;
  resolved: boolean;
  /** Only the viewer sees it: a finding not on GitHub, or a question to the agent. */
  private: boolean;
  author: string;
  text: string;
  /** The finding a posted GitHub thread came from, such as F-9. */
  from: string | null;
};

export type CommentFilter = 'open' | 'resolved' | 'all';

export function threadRootId(activity: Activity): number | null {
  const { comments } = activity.payload;
  return (comments.find(comment => comment.inReplyToId === null) ?? comments[0])?.remoteId ?? null;
}

export const threadKey = (activity: Activity) => `thread:${activity.remoteId ?? threadRootId(activity)}`;
export const findingKey = (finding: ReviewFindingDto) => `finding:${finding.id}`;
export const localKey = (thread: LocalReviewThreadDto) => `local:${thread.id}`;

/** The finding each posted GitHub comment came from, by the comment's id. */
export function postedFindings(review: AgentReviewDto | undefined): ReadonlyMap<number, ReviewFindingDto> {
  const byComment = new Map<number, ReviewFindingDto>();
  for (const finding of review?.findings ?? []) {
    const item = draftItemFor(review?.draft ?? null, finding.id);
    const comment = item?.published ? item.publication?.remoteCommentId : null;
    if (comment != null) byComment.set(comment, finding);
  }
  return byComment;
}

/** Findings drawn as their GitHub thread, so they are listed and drawn once. */
export function findingsOnThreads(activities: readonly Activity[], posted: ReadonlyMap<number, ReviewFindingDto>): ReadonlySet<string> {
  const ids = new Set<string>();
  for (const activity of activities) {
    const root = activity.eventType === 'review_thread' ? threadRootId(activity) : null;
    const finding = root === null ? undefined : posted.get(root);
    if (finding !== undefined) ids.add(finding.id);
  }
  return ids;
}

/**
 * Every comment the Changes page can show, in page order: the diff's files as listed, then other files by path, each by line.
 * A finding posted as a GitHub thread is that thread.
 */
export function diffComments({ activities, review, localThreads, paths }: {
  activities: readonly Activity[];
  review?: AgentReviewDto;
  localThreads: readonly LocalReviewThreadDto[];
  paths: readonly string[];
}): DiffComment[] {
  const posted = postedFindings(review);
  const threads = activities.filter(activity => activity.eventType === 'review_thread' && activity.payload.path !== null);
  const onThreads = findingsOnThreads(threads, posted);
  const comments: DiffComment[] = [];
  for (const activity of threads) {
    const { payload } = activity;
    const root = payload.comments.find(comment => comment.inReplyToId === null) ?? payload.comments[0];
    const rootId = threadRootId(activity);
    comments.push({
      key: threadKey(activity),
      path: payload.path ?? '',
      startLine: payload.line === null ? payload.originalStartLine : payload.startLine,
      line: payload.line ?? payload.originalLine,
      resolved: payload.resolved,
      private: false,
      author: root?.actor ?? 'github',
      text: firstLine(root?.body ?? ''),
      from: rootId === null ? null : posted.get(rootId)?.label ?? null,
    });
  }
  if (review !== undefined) {
    for (const finding of review.findings) {
      if (finding.path === null || finding.state === 'WITHDRAWN' || onThreads.has(finding.id) || !findingInResults(review, finding)) continue;
      comments.push({
        key: findingKey(finding),
        path: finding.path,
        startLine: finding.startLine,
        line: finding.endLine,
        resolved: finding.state === 'RESOLVED',
        private: draftItemFor(review.draft, finding.id)?.published !== true,
        author: finding.label,
        text: firstLine(finding.body),
        from: null,
      });
    }
  }
  for (const thread of localThreads) {
    if (thread.learningAnchor != null) continue;
    comments.push({
      key: localKey(thread),
      path: thread.path,
      startLine: thread.startLine,
      line: thread.line,
      resolved: thread.resolved,
      private: true,
      author: 'Asked the agent',
      text: firstLine(thread.messages[0]?.body ?? ''),
      from: null,
    });
  }
  const order = new Map(paths.map((path, index) => [path, index]));
  const rank = (comment: DiffComment) => order.get(comment.path) ?? paths.length;
  return comments.sort((a, b) => rank(a) - rank(b) || (rank(a) === paths.length ? a.path.localeCompare(b.path) : 0)
    || (a.line ?? 0) - (b.line ?? 0));
}

export function filterComments(comments: readonly DiffComment[], filter: CommentFilter): DiffComment[] {
  return comments.filter(comment => filter === 'all' || comment.resolved === (filter === 'resolved'));
}

/** The comment one step from the current one, going round; the first or last when the current one is not in the list. */
export function stepComment<Comment extends { key: unknown }>(comments: readonly Comment[], current: Comment['key'] | null, step: 1 | -1): Comment | null {
  if (comments.length === 0) return null;
  const at = comments.findIndex(comment => comment.key === current);
  const next = at < 0 ? (step > 0 ? 0 : comments.length - 1) : (at + step + comments.length) % comments.length;
  return comments[next];
}

/** "L128–133" or "L42"; a comment on the whole file has none. */
export function commentLines(comment: Pick<DiffComment, 'startLine' | 'line'>): string {
  if (comment.line === null) return 'File';
  return comment.startLine !== null && comment.startLine !== comment.line ? `L${comment.startLine}–${comment.line}` : `L${comment.line}`;
}
