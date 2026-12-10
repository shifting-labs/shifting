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
import {
  Calendar, Eye, FolderGit2, GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft, Mail, SquareCheck, Star, Users, X,
} from 'lucide-react';
import { useEffect, useRef, useState, type CSSProperties, type KeyboardEvent, type ReactNode } from 'react';
import Avatar from '../Avatar';
import RepoAvatar from '../RepoAvatar';
import type { ZoomedReference } from '../githubReference';
import { SlackMark } from '../slack/SlackMark';
import type { StarCard, StarredList, StarredPage, StarTarget, WorkspaceDto } from '../types';
import { useModalDialog } from '../useModalDialog';
import { workspaceAgentTaskRoute, workspaceRoute } from '../workspaces/model';
import { STAR_SLOTS, fadeOf, longAge, shortAge } from './model';
import '../css/starred.css';

/** Where a star leads: a pull request opens over the page, everything else is a page of its own. */
export function starLink(target: StarTarget): ZoomedReference | string {
  switch (target.kind) {
    case 'pull': return { kind: 'pull', repo: target.repo, number: target.number, ...(target.workspaceId ? { workspaceId: target.workspaceId } : {}) };
    case 'task': return workspaceAgentTaskRoute(target.workspaceId, target.taskId);
    case 'workspace': return workspaceRoute(target.workspaceId);
    case 'circle': return `#/teams?account=${target.accountId}&circle=${encodeURIComponent(target.circleId)}`;
    case 'page': return `#/${target.page}`;
  }
}

const PULL_ICONS = { open: GitPullRequest, draft: GitPullRequestDraft, merged: GitMerge, closed: GitPullRequestClosed };

function Mark({ page, workspace }: { page: StarredPage; workspace: WorkspaceDto | undefined }) {
  const { target } = page;
  if (target.kind === 'pull') {
    const state = page.state ?? 'open';
    const State = PULL_ICONS[state];
    return (
      <span className="starred-mark">
        {page.author
          ? <Avatar login={page.author.login} avatarUrl={page.author.avatarUrl} size={28} />
          : <span className="starred-mark__tile"><GitPullRequest size={16} aria-hidden="true" /></span>}
        <span className={`starred-mark__badge is-${state}`} aria-hidden="true"><State size={11} strokeWidth={2.5} /></span>
      </span>
    );
  }
  if (target.kind === 'workspace' && workspace) {
    return (
      <span className="starred-mark">
        <RepoAvatar owner={workspace.monitoredOwner} repo={workspace.monitoredRepo} size={28} radius={7} github={workspace.hostingServer.provider !== 'GITLAB'} />
      </span>
    );
  }
  const icon: ReactNode = target.kind === 'task' ? <SquareCheck size={16} aria-hidden="true" />
    : target.kind === 'circle' ? <Users size={16} aria-hidden="true" />
    : target.kind === 'workspace' ? <FolderGit2 size={16} aria-hidden="true" />
    : target.page === 'gmail' ? <Mail size={16} aria-hidden="true" />
    : target.page === 'calendar' ? <Calendar size={16} aria-hidden="true" />
    : <SlackMark size={16} />;
  return <span className="starred-mark"><span className="starred-mark__tile">{icon}</span></span>;
}

type Props = {
  list: StarredList;
  /** A page starred while all eight slots were taken: removing a card puts it in that slot. */
  pending: StarCard | null;
  onOpen: (link: ZoomedReference | string) => void;
  onClose: () => void;
};

/** ⌘L: the starred pages in their eight slots, in the ⌘J box's place. */
export default function StarredBox({ list, pending, onOpen, onClose }: Props) {
  const firstCard = useRef<HTMLButtonElement>(null);
  const dialog = useModalDialog(firstCard);
  const cards = useRef<Array<HTMLButtonElement | null>>([]);
  const [workspaces, setWorkspaces] = useState<WorkspaceDto[]>([]);
  const [now] = useState(() => Date.now());
  // The card a waiting page took the place of, so Undo can put it back.
  const [swap, setSwap] = useState<{ slot: number; previous: StarredPage } | null>(null);
  const waiting = pending !== null && swap === null;
  useEffect(() => { void window.bridge.listWorkspaces().then(setWorkspaces).catch(() => {}); }, []);

  const count = list.slots.filter(Boolean).length;
  const firstFilled = list.slots.findIndex(Boolean);
  const open = (page: StarredPage) => { if (!page.gone) onOpen(starLink(page.target)); };
  const remove = (page: StarredPage, slot: number) => {
    if (!waiting || pending === null) { void window.bridge.unstarPage(page.key).catch(() => {}); return; }
    void window.bridge.replaceStarredPage(slot, pending).then(() => setSwap({ slot, previous: page })).catch(() => {});
  };
  const undo = () => {
    if (swap) void window.bridge.replaceStarredPage(swap.slot, swap.previous).then(() => setSwap(null)).catch(() => {});
  };
  const focusFrom = (at: number, step: number) => {
    for (let next = at + step; next >= 0 && next < STAR_SLOTS; next += step) {
      if (list.slots[next]) { cards.current[next]?.focus(); return true; }
    }
    return false;
  };

  const handleKey = (event: KeyboardEvent<HTMLDialogElement>) => {
    if (event.metaKey || event.ctrlKey || event.altKey) return;
    const digit = Number(event.key);
    if (Number.isInteger(digit) && digit >= 1 && digit <= STAR_SLOTS) {
      const page = list.slots[digit - 1];
      if (page) { event.preventDefault(); open(page); }
      return;
    }
    const at = cards.current.findIndex(card => card !== null && card === document.activeElement);
    const page = list.slots[at];
    if (at < 0 || !page) return;
    if (event.key === 'Backspace' || event.key === 'Delete') {
      event.preventDefault();
      if (!waiting && !focusFrom(at, 1)) focusFrom(at, -1);
      remove(page, at);
      return;
    }
    const step = ({ ArrowLeft: -1, ArrowRight: 1, ArrowUp: -4, ArrowDown: 4 } as Record<string, number>)[event.key];
    if (step === undefined) return;
    event.preventDefault();
    focusFrom(at, step);
  };

  return (
    <dialog ref={dialog} className={waiting ? 'starred-box is-full' : 'starred-box'} aria-label="Starred" onKeyDown={handleKey}
      onCancel={event => { event.preventDefault(); onClose(); }}
      onMouseDown={event => { if (event.target === event.currentTarget) onClose(); }}>
      <div className="starred-box__head">
        <Star size={16} className="starred-box__star" aria-hidden="true" />
        <h2>{waiting ? 'Starred is full' : 'Starred'}</h2>
        <span className="starred-box__count">{count} of {STAR_SLOTS}</span>
        <Button variant="ghost" size="icon-sm" aria-label="Close" onClick={onClose}><X aria-hidden="true" /></Button>
      </div>
      {pending !== null && (
        <div className="starred-box__pending">
          <span>{waiting ? 'Remove one to add' : 'Added'}</span>
          <span className="starred-box__chip">{pending.title}</span>
          {swap && <span className="starred-box__replaced">in place of {swap.previous.title}</span>}
          <span className="starred-box__spacer" />
          {waiting
            ? <Button variant="outline" size="sm" onClick={onClose}>Cancel</Button>
            : <><Button variant="outline" size="sm" onClick={undo}>Undo</Button><Button size="sm" onClick={onClose}>Done</Button></>}
        </div>
      )}
      {count === 0 ? (
        <div className="starred-box__empty">
          <span className="starred-box__empty-title">No starred pages</span>
          <span>Click the star next to a page’s title to keep it here. You can star up to {STAR_SLOTS}.</span>
        </div>
      ) : (
        <div className="starred-box__grid">
          {list.slots.map((page, index) => page === null
            ? <div key={`empty-${index}`} className="starred-slot">Empty</div>
            : (
              <div key={page.key} className={page.gone ? 'starred-card is-gone' : 'starred-card'}
                style={{ '--fade': page.gone ? 1 : fadeOf(page.openedAt, now) } as CSSProperties}>
                <button
                  ref={element => {
                    cards.current[index] = element;
                    if (index === firstFilled) firstCard.current = element;
                  }}
                  type="button" className="starred-card__open" aria-label={page.title} aria-keyshortcuts={String(index + 1)}
                  aria-disabled={page.gone === true || undefined} onClick={() => open(page)}>
                  <span className="starred-card__top">
                    <Mark page={page} workspace={page.target.kind === 'workspace' ? workspaces.find(each => each.id === (page.target as { workspaceId: string }).workspaceId) : undefined} />
                    <kbd aria-hidden="true">{index + 1}</kbd>
                  </span>
                  <span className="starred-card__title">{page.title}</span>
                  <span className="starred-card__meta">{page.meta}</span>
                  <span className="starred-card__ages">
                    <span title={`Starred ${longAge(page.starredAt, now)}`}><Star size={12} aria-hidden="true" />{shortAge(page.starredAt, now)}</span>
                    <span title={`Last opened ${longAge(page.openedAt, now)}`}><Eye size={12} aria-hidden="true" />{shortAge(page.openedAt, now)}</span>
                  </span>
                </button>
                <button type="button" className="starred-card__remove" aria-label={`Remove ${page.title} from Starred`}
                  title={waiting ? `Remove, and add ${pending?.title ?? 'the new page'} here` : 'Remove from Starred'} onClick={() => remove(page, index)}>
                  <X size={16} aria-hidden="true" />
                </button>
              </div>
            ))}
        </div>
      )}
      <div className="starred-box__foot">
        <span><kbd>1–{STAR_SLOTS}</kbd> Open</span>
        <span><kbd>←→</kbd> Move</span>
        <span><kbd>⌫</kbd> {waiting ? 'Remove and add here' : 'Remove'}</span>
        <span><kbd>esc</kbd> {waiting ? 'Cancel, the page stays unstarred' : 'Close'}</span>
      </div>
    </dialog>
  );
}
