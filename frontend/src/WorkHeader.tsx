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
import { Button, WorkStatus, type WorkStatusValue } from '@shifting/ui/slate';
import { FileDiff, GitPullRequest, ListChecks, type LucideIcon } from 'lucide-react';
import { useRef, useState, type ReactNode, type UIEvent } from 'react';
import { usePointTarget, type PointTarget } from './assistant/pointTargets';
import { MoreMenu, type MoreChoice } from './home/MoreMenu';
import StarButton from './starred/StarButton';
import type { StarCard } from './types';
import './css/work-head.css';

/** One side of the page: shown or folded away. */
export type PaneToggle = {
  shown: boolean;
  /** Absent while this is the only side there is to see. */
  onToggle?: () => void;
  /** Why there is nothing to show. */
  disabled?: string;
  /** The work's changes, until it has a pull request. */
  changes?: boolean;
  /** What a folded side is doing. */
  status?: WorkStatusValue | null;
};

/** A choice of the header's one menu, under the heading of what it is about. */
export type WorkChoice = MoreChoice & { section: 'Pull request' | 'Task'; title?: string };

/**
 * The one header over a pull request, its task, or both side by side: what the work is called, a line about it, and the few controls that
 * stay put while either side folds. `compact` keeps the title to one line, once the page is scrolled or two sides share the window.
 */
export default function WorkHeader({ title, compact, panes, star, menu, facts, live, actions, point = null }: {
  title: ReactNode;
  compact: boolean;
  panes?: { task: PaneToggle; pull: PaneToggle };
  star?: StarCard | null;
  menu: WorkChoice[];
  facts: ReactNode;
  /** What a run is using, or that it waits for the user; nothing at rest. */
  live?: ReactNode;
  /** A card's own controls, such as Close. */
  actions?: ReactNode;
  point?: PointTarget | null;
}): React.JSX.Element {
  const head = useRef<HTMLElement>(null);
  usePointTarget(head, point);
  return <header ref={head} className={`work-head${compact ? ' is-compact' : ''}`}>
    <div className="work-head__row">
      {title}
      <div className="work-head__tools">
        {panes !== undefined && <div className="work-head__panes" role="group" aria-label="Sides">
          <PaneButton name="task" icon={ListChecks} pane={panes.task} />
          <PaneButton name={panes.pull.changes ? 'changes' : 'pull request'} icon={panes.pull.changes ? FileDiff : GitPullRequest} pane={panes.pull} />
        </div>}
        {star != null && <StarButton card={star} />}
        {menu.length > 0 && <MoreMenu options={menu} />}
        {actions}
      </div>
    </div>
    <div className="work-head__facts">{facts}{live}</div>
  </header>;
}

function PaneButton({ name, icon: Icon, pane }: { name: string; icon: LucideIcon; pane: PaneToggle }) {
  const label = pane.disabled ?? (pane.onToggle === undefined ? `The ${name}` : `${pane.shown ? 'Hide' : 'Show'} the ${name}`);
  return <span className="work-head__pane">
    <Button variant="ghost" size="icon-sm" type="button" aria-label={label} title={label} aria-pressed={pane.shown}
      disabled={pane.disabled !== undefined} aria-disabled={pane.onToggle === undefined || undefined} onClick={pane.onToggle}><Icon aria-hidden="true" /></Button>
    {!pane.shown && pane.status != null && <WorkStatus className="work-head__status" status={pane.status} />}
  </span>;
}

const PAGE_SCROLLERS = '.pull-detail__body, .review-comment-scroll';

/**
 * Whether the pull request under the header is scrolled past its top. Scroll events do not bubble, so this listens as they go down. `view`
 * names what is shown: another pull request or view starts at its own top, which no scroll event says.
 */
export function useScrolled(view: string): { scrolled: boolean; onScrollCapture: (event: UIEvent<HTMLElement>) => void } {
  const [past, setPast] = useState<string | null>(null);
  return {
    scrolled: past === view,
    onScrollCapture: event => {
      // A wide code block scrolls too, and says nothing about the page.
      if (!(event.target instanceof Element) || !event.target.matches(PAGE_SCROLLERS)) return;
      const top = event.target.scrollTop;
      // The two bounds differ, so the header's own change of height cannot send it back and forth.
      setPast(current => top > (current === view ? 4 : 24) ? view : null);
    },
  };
}
