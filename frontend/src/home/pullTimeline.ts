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
import { shortSha } from '@shifting/ui/displayText';
import type { AgendaTargetDto, TimelineEntry } from '../types';
import { routeOf } from './storedThreads';

// A diff can be missing while the discussion is already cached, or the other way around.
async function cached<T>(read: () => Promise<T>): Promise<T | null> {
  try { return await read(); }
  catch { return null; }
}

function reviewLabel(state: string | null): string {
  switch (state?.toUpperCase()) {
    case 'APPROVED': return 'Approved';
    case 'CHANGES_REQUESTED': return 'Changes requested';
    case 'DISMISSED': return 'Review dismissed';
    default: return 'Review';
  }
}

/** The pull request's part of a Decide timeline. All four reads use local snapshots and leave the pull request unviewed. */
export async function pullTimeline({ kind, repo, number, workspaceId, accountId }: AgendaTargetDto): Promise<TimelineEntry[]> {
  if (kind !== 'PULL' || repo === null || number === null) return [];
  const route = routeOf(workspaceId ?? undefined, accountId ?? undefined);
  const [pull, comments, threads, commits] = await Promise.all([
    cached(() => window.bridge.findStoredPullRequest(repo, number, route)),
    cached(() => window.bridge.findStoredComments(repo, number, route)),
    cached(() => window.bridge.findStoredReviewThreads(repo, number, route)),
    cached(() => window.bridge.fetchPrDiffCommits(repo, number, route)),
  ]);
  const entries = new Map<string, TimelineEntry>();
  const add = (key: string, at: string | null | undefined, actor: string | null, action: string, text: string | null) => {
    if (!at || !Number.isFinite(Date.parse(at))) return;
    const id = `pull:${key}`;
    entries.set(id, { id, at, label: actor ? `${actor} · ${action}` : action, text: text?.trim() ?? '' });
  };
  if (pull != null) {
    add('opened', pull.createdAt, pull.author, 'Opened pull request', pull.title);
    add('request', pull.reviewRequestedAt, null, 'Review requested', null);
    add('merged', pull.mergedAt, null, 'Merged', null);
    const pushed = pull.headPushedAt;
    if (pushed && !commits?.some(commit => commit.authoredAt && Date.parse(commit.authoredAt) === Date.parse(pushed))) {
      add('push', pushed, null, 'Branch updated', pull.headRef);
    }
  }
  for (const commit of commits ?? []) {
    add(`commit:${commit.sha}`, commit.authoredAt, commit.author, `Commit ${shortSha(commit.sha)}`, commit.message);
  }
  comments?.forEach(({ eventType, remoteId, timestamp, actor, body, payload }, index) => {
    const action = eventType === 'reviewed' ? reviewLabel(payload.state) : 'Comment';
    // An empty comment review only groups its inline threads on the pull request page.
    if (action === 'Review' && !body?.trim()) return;
    add(`${eventType}:${remoteId ?? `${timestamp}:${index}`}`, timestamp, actor, action, body);
  });
  threads?.forEach(({ payload, remoteId }, threadIndex) => {
    const line = payload.line ?? payload.originalLine;
    const where = payload.path ? ` on ${payload.path}${line == null ? '' : `:${line}`}` : '';
    payload.comments.forEach(({ remoteId: id, timestamp, actor, body, inReplyToId }, index) => {
      const action = index === 0 && inReplyToId === null ? 'Comment' : 'Reply';
      add(`inline:${id ?? `${remoteId ?? threadIndex}:${index}`}`, timestamp, actor, `${action}${where}`, body);
    });
  });
  return [...entries.values()].sort((left, right) => Date.parse(left.at) - Date.parse(right.at));
}
