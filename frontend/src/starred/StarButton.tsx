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
import { Button } from '@shifting/ui/slate';
import { Star } from 'lucide-react';
import { useEffect, useRef } from 'react';
import { pullRequestState } from '../pulls/PullRequestStateIcon';
import type { PullRequestDto, StarCard, WorkspaceDto } from '../types';
import { starKey } from './model';
import { useStarredPages } from './useStarredPages';
import '../css/starred.css';

/** Starring a page while all eight slots are taken: the app opens ⌘L's box to pick one to remove, with this card waiting. */
export const STARRED_FULL = 'shifting:starred-full';

/** A pull request's card: its author and state come with it, and a queued one reads as open. */
export function pullCard(pr: PullRequestDto, title: string, workspaceId?: string | null): StarCard {
  const state = pullRequestState(pr);
  return {
    target: { kind: 'pull', repo: pr.repo, number: pr.number, ...(workspaceId ? { workspaceId } : {}) },
    title,
    meta: `${pr.repo} #${pr.number}`,
    ...(pr.author ? { author: { login: pr.author, avatarUrl: pr.authorAvatarUrl ?? null } } : {}),
    state: state === 'merged' || state === 'closed' || state === 'draft' ? state : 'open',
  };
}

/** An issue's card, with its author. */
export function issueCard(repo: string, issue: { number: number; title: string; author: string; authorAvatarUrl: string }, workspaceId: string): StarCard {
  return { target: { kind: 'issue', repo, number: issue.number, workspaceId }, title: issue.title, meta: `${repo} #${issue.number}`, author: { login: issue.author, avatarUrl: issue.authorAvatarUrl || null } };
}

/** A workspace's card, the same from its own bar and from its card on Workspaces. */
export function workspaceCard(workspace: WorkspaceDto): StarCard {
  return { target: { kind: 'workspace', workspaceId: workspace.id }, title: workspace.name.slice(workspace.name.lastIndexOf('/') + 1), meta: `Workspace · ${workspace.monitoredOwner}` };
}

/** The star right after a page's title: adds the page to ⌘L, or takes it off. A star shown away from its page passes `visits={false}`. */
export default function StarButton({ card, visits = true }: { card: StarCard; visits?: boolean }) {
  const list = useStarredPages();
  const key = starKey(card.target);
  const starred = list?.slots.some(page => page?.key === key) === true;
  const button = useRef<HTMLButtonElement>(null);
  const latest = useRef(card);
  latest.current = card;
  // The page is shown whenever its title is: each time the star comes into view counts as a visit, and brings the card the page's words.
  useEffect(() => {
    const element = button.current;
    if (!visits || !starred || element === null) return;
    let shown = false;
    const observer = new IntersectionObserver(entries => {
      const now = entries.some(entry => entry.isIntersecting);
      if (now && !shown) void window.bridge?.visitStarredPage?.(latest.current).catch(() => {});
      shown = now;
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [key, starred, visits]);
  const toggle = () => {
    if (starred) {
      void window.bridge.unstarPage(key).catch(() => {});
      return;
    }
    void window.bridge.starPage(card).then(({ full }) => {
      if (full) window.dispatchEvent(new CustomEvent<StarCard>(STARRED_FULL, { detail: card }));
    }).catch(() => {});
  };
  return (
    <Button ref={button} variant="ghost" size="icon-sm" type="button" className={starred ? 'star-button is-starred' : 'star-button'}
      aria-label="Star" aria-pressed={starred} title={starred ? 'Remove from Starred' : 'Star — open it from ⌘L'} onClick={toggle}>
      <Star aria-hidden="true" />
    </Button>
  );
}
