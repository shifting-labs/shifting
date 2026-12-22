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
import { ARTIFACT_NOTICE, DECIDE_NOTICE, RULE_NOTICE, noticeLabel, type AppNotice } from '../notices/contracts';
import { standsForPullRequest, type RunningTask } from '../agents/runningTaskModel';
import type { AgendaTargetDto, DecisionEventDto, EventReadDto, WaitingDto } from '../types';
import type { WaitingCard } from '../assistant/model';
import type { WorkItem } from './work';

export type Trigger = { key: string; event?: DecisionEventDto };

export const workKey = (source: Trigger): string => source.event?.work ?? source.key;

const taskKey = (workspace: string, task: string) => `${workspace}:${task}`;

// Only explicit links join tasks. A work item can own many unrelated PRs and task attempts.
export function linkedPulls(cards: WaitingCard[], tasks: RunningTask[], work: WorkItem[]): Map<string, string> {
  const pulls = new Map<string, string>();
  for (const item of work) {
    const task = item.task;
    if (task?.pullRequest == null) continue;
    const pull = item.prs.find(pr => pr.workspaceId === task.workspaceId && pr.number === task.pullRequest?.number);
    if (pull) pulls.set(taskKey(task.workspaceId, task.id), `${pull.repo}#${pull.number}`);
  }
  for (const task of tasks) {
    // A review's workspace repository may differ from the PR it reviews. Its notice gives the exact repository.
    if (standsForPullRequest(task)) pulls.set(taskKey(task.workspaceId, task.id), `${task.repository}#${task.pullRequestNumber}`);
  }
  for (const card of cards) {
    if (!('notice' in card) || card.notice.pullRequest === null || !taskNotice(card.notice)) continue;
    pulls.set(taskKey(card.notice.workspaceId, card.notice.taskId), card.notice.pullRequest);
    const dev = card.digest?.review?.fixTask;
    if (dev) pulls.set(taskKey(card.notice.workspaceId, dev), card.notice.pullRequest);
  }
  return pulls;
}

function taskNotice(notice: AppNotice): boolean {
  return notice.kind !== 'NEXT_WORK' && notice.kind !== 'REMINDER' && !notice.id.startsWith(ARTIFACT_NOTICE)
    && !notice.taskId.startsWith(RULE_NOTICE) && !notice.taskId.startsWith(DECIDE_NOTICE);
}

export function noticeEvent(notice: AppNotice, links: ReadonlyMap<string, string>): DecisionEventDto | undefined {
  const { workspaceId, reviewId } = notice;
  const taskId = taskNotice(notice) ? notice.taskId : null;
  const pull = notice.pullRequest ?? (taskId && links.get(taskKey(workspaceId, taskId)));
  if (!taskId && !(pull && notice.ruleRun != null)) return undefined;
  const work = pull ? `pr:${workspaceId}:${pull.toLowerCase()}` : `task:${taskId}`;
  const label = notice.kind === 'QUESTION' ? 'Question' : notice.kind === 'APPROVAL' ? 'Approval requested' : noticeLabel(notice);
  const options = notice.kind === 'QUESTION' ? notice.report?.options ?? [] : [];
  const text = [notice.report?.assessment || notice.message, ...options.map((option, index) => `${index + 1}. ${option}`)].join('\n');
  return { work, workspaceId, taskId, reviewId, id: notice.id, at: notice.occurredAt, label, title: notice.pullRequestTitle ?? notice.title,
    text: text.slice(0, 65536) };
}

/**
 * Agenda refs name the work. A new request or a later comment on that same ref is a new event, but no comment makes a step of the user's own
 * pull request, such as its failed checks, a new one.
 */
export function agendaEvent(entry: WaitingDto, label: string, read?: EventReadDto, links?: ReadonlyMap<string, string>): DecisionEventDto | undefined {
  const { item } = entry;
  const { kind, repo, number, id, workspaceId, accountId } = item.target;
  const scope = workspaceId ?? `account-${accountId ?? 0}-${id ?? 0}`;
  const taskId = kind === 'TASK' && workspaceId !== null ? id : null;
  const pull = kind === 'PULL' && repo !== null && number !== null ? `${repo}#${number}` : taskId && links?.get(taskKey(scope, taskId));
  const work = pull ? `pr:${scope}:${pull.toLowerCase()}` : taskId && `task:${taskId}`;
  if (work === null) return undefined;
  const words = entry.chore ? undefined : read;
  const at = words?.newest && (!item.at || Date.parse(words.newest) > Date.parse(item.at)) ? words.newest : item.at;
  const time = at && Number.isFinite(Date.parse(at)) ? at : null;
  return { work, workspaceId, taskId, reviewId: null, title: item.title.slice(0, 1000), label,
    id: `agenda:${item.ref}:${item.action}:${time ?? item.why}`.slice(0, 1500),
    text: (words?.why || item.why).slice(0, 65536), at: time ?? new Date().toISOString() };
}

export function pullTarget(event: Pick<DecisionEventDto, 'work' | 'workspaceId'>): AgendaTargetDto | null {
  const match = /^pr:([^:]+):(.+)#(\d+)$/.exec(event.work);
  if (!match) return null;
  const account = event.workspaceId === null ? /^account-(\d+)-(\d+)$/.exec(match[1]) : null;
  return { kind: 'PULL', repo: match[2], number: Number(match[3]), workspaceId: event.workspaceId, accountId: Number(account?.[1]) || null,
    id: account?.[2] ?? null, connectionId: null, cloudId: null };
}
