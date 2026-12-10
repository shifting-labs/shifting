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
import type { PullState, StarCard, StarTarget } from '../types';

/** How many pages can be starred; starring one more means removing one first. */
export const STAR_SLOTS = 8;

const TEXT_LIMIT = 300;
const PAGES = ['gmail', 'calendar', 'slack'] as const;
const PULL_STATES: readonly PullState[] = ['open', 'draft', 'merged', 'closed'];

/** One page's identity, the same however its card's words change. */
export function starKey(target: StarTarget): string {
  switch (target.kind) {
    case 'pull': return `pull:${target.repo}#${target.number}`;
    case 'task': return `task:${target.workspaceId}:${target.taskId}`;
    case 'workspace': return `workspace:${target.workspaceId}`;
    case 'circle': return `circle:${target.accountId}:${target.circleId}`;
    case 'page': return `page:${target.page}`;
  }
}

const text = (value: unknown): value is string => typeof value === 'string' && value.trim() !== '';

function parseTarget(value: unknown): StarTarget {
  const target = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  const { kind, repo, number, workspaceId, taskId, accountId, circleId, page } = target;
  if (kind === 'pull' && text(repo) && /^[^/\s]+\/[^/\s]+$/.test(repo) && Number.isInteger(number) && (number as number) > 0) {
    return { kind, repo, number: number as number, ...(text(workspaceId) ? { workspaceId } : {}) };
  }
  if (kind === 'task' && text(workspaceId) && text(taskId)) return { kind, workspaceId, taskId };
  if (kind === 'workspace' && text(workspaceId)) return { kind, workspaceId };
  if (kind === 'circle' && Number.isInteger(accountId) && text(circleId)) return { kind, accountId: accountId as number, circleId };
  if (kind === 'page' && PAGES.includes(page as typeof PAGES[number])) return { kind, page: page as typeof PAGES[number] };
  throw new Error('This page can\'t be starred.');
}

/** A card as a page described itself; anything else is refused or dropped. */
export function parseCard(value: unknown): StarCard {
  const card = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  const target = parseTarget(card.target);
  if (!text(card.title)) throw new Error('A starred page needs a title.');
  const meta = typeof card.meta === 'string' ? card.meta.trim().slice(0, TEXT_LIMIT) : '';
  const author = card.author && typeof card.author === 'object' ? card.author as Record<string, unknown> : null;
  const state = PULL_STATES.find(candidate => candidate === card.state);
  return {
    target,
    title: card.title.trim().slice(0, TEXT_LIMIT),
    meta,
    ...(target.kind === 'pull' && author && text(author.login)
      ? { author: { login: author.login, avatarUrl: typeof author.avatarUrl === 'string' ? author.avatarUrl : null } }
      : {}),
    ...(target.kind === 'pull' && state ? { state } : {}),
  };
}
