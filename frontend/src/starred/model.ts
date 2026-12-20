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
const PAGES = ['gmail', 'calendar'] as const;
const PULL_STATES: readonly PullState[] = ['open', 'draft', 'merged', 'closed'];

/** One page's identity, the same however its card's words change. */
export function starKey(target: StarTarget): string {
  switch (target.kind) {
    case 'pull': return `pull:${target.repo}#${target.number}`;
    case 'issue': return `issue:${target.repo}#${target.number}`;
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
  if ((kind === 'pull' || kind === 'issue') && text(repo) && /^[^/\s]+\/[^/\s]+$/.test(repo) && Number.isInteger(number) && (number as number) > 0) {
    if (kind === 'pull') return { kind, repo, number: number as number, ...(text(workspaceId) ? { workspaceId } : {}) };
    if (text(workspaceId)) return { kind, repo, number: number as number, workspaceId };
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
    ...((target.kind === 'pull' || target.kind === 'issue') && author && text(author.login)
      ? { author: { login: author.login, avatarUrl: typeof author.avatarUrl === 'string' ? author.avatarUrl : null } }
      : {}),
    ...(target.kind === 'pull' && state ? { state } : {}),
  };
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** How long ago, as a card shows it: `now`, `5m`, `3h`, `12d`, `2mo`, `1y`. */
export function shortAge(at: string, now: number): string {
  const ago = Math.max(0, now - Date.parse(at));
  if (ago < MINUTE) return 'now';
  if (ago < HOUR) return `${Math.floor(ago / MINUTE)}m`;
  if (ago < DAY) return `${Math.floor(ago / HOUR)}h`;
  if (ago < 45 * DAY) return `${Math.floor(ago / DAY)}d`;
  if (ago < 365 * DAY) return `${Math.floor(ago / (30 * DAY))}mo`;
  return `${Math.floor(ago / (365 * DAY))}y`;
}

/** The same time in words, for the hover: "just now", "3 hours ago", "yesterday", "12 days ago". */
export function longAge(at: string, now: number): string {
  const ago = Math.max(0, now - Date.parse(at));
  const count = (value: number, unit: string) => `${value} ${unit}${value === 1 ? '' : 's'} ago`;
  if (ago < MINUTE) return 'just now';
  if (ago < HOUR) return count(Math.floor(ago / MINUTE), 'minute');
  if (ago < DAY) return count(Math.floor(ago / HOUR), 'hour');
  if (ago < 2 * DAY) return 'yesterday';
  if (ago < 45 * DAY) return count(Math.floor(ago / DAY), 'day');
  if (ago < 365 * DAY) return count(Math.floor(ago / (30 * DAY)), 'month');
  return count(Math.floor(ago / (365 * DAY)), 'year');
}

/** How gray a card is, 0 to 1: nothing for a week without a visit, then more each day until it is fully gray at 30 days. */
export function fadeOf(openedAt: string, now: number): number {
  const days = (now - Date.parse(openedAt)) / DAY;
  return Math.min(1, Math.max(0, (days - 7) / 23));
}
