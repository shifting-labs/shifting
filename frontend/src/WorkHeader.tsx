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
import { PanelRight } from 'lucide-react';
import { useRef, useState, type ReactNode, type UIEvent } from 'react';
import { createPortal } from 'react-dom';
import { usePointTarget, type PointTarget } from './assistant/pointTargets';
import { MoreMenu, type MoreChoice } from './home/MoreMenu';
import StarButton from './starred/StarButton';
import type { StarCard } from './types';
import './css/work-head.css';

/** The details beside the page: shown or put away. */
export type DetailsToggle = {
  shown: boolean;
  onToggle: () => void;
  /** What the task listed there is doing, while they are put away. */
  status?: WorkStatusValue | null;
};

/** A choice of the header's one menu, under the heading of what it is about. */
export type WorkChoice = MoreChoice & { section: 'Pull request' | 'Issue' | 'Task'; title?: string };

/**
 * The header over a pull request or an issue, which stays put while the page scrolls. On a page of its own it names the work, and the title
 * heads the page itself. Beside a task it holds the title too, and `compact` folds it to that one line once the page is scrolled.
 */
export default function WorkHeader({ beside, compact, mark, lead, title, facts, act, star, menu, details, actions, views, heading, point = null }: {
  beside: boolean;
  compact: boolean;
  /** What the work is at, which stays beside its name in one line. */
  mark: ReactNode;
  /** The work's place and name, or whose work it is. */
  lead: ReactNode;
  title: ReactNode;
  facts: ReactNode;
  /** What can be done to it now. */
  act?: ReactNode;
  star?: StarCard | null;
  menu: WorkChoice[];
  /** On its own page the header has their button; beside a task the tabs above it do. */
  details?: DetailsToggle;
  /** A card's own controls, such as Close. */
  actions?: ReactNode;
  /** The page's views, in the header's last row. */
  views?: ReactNode;
  /** Where the page keeps its title, when the header does not. */
  heading?: HTMLElement | null;
  point?: PointTarget | null;
}): React.JSX.Element {
  const head = useRef<HTMLElement>(null);
  usePointTarget(head, point);
  const small = beside && compact;
  const named = <>{title}<div className="work-head__facts">{facts}</div></>;
  return <header ref={head} className={`work-head ${beside ? 'is-beside' : 'is-page'}${small ? ' is-compact' : ''}`}>
    <div className="work-head__row">
      {small ? <>{mark}{title}</> : lead}
      <div className="work-head__tools">
        {act}
        {star != null && <StarButton card={star} />}
        {menu.length > 0 && <MoreMenu options={menu} />}
        {!beside && details !== undefined && <DetailsButton {...details} />}
        {actions}
      </div>
    </div>
    {beside && !small && named}
    {views}
    {!beside && heading != null && createPortal(named, heading)}
  </header>;
}

/** Shows or puts away the details beside a pull request. */
export function DetailsButton({ shown, onToggle, status = null }: DetailsToggle) {
  const label = shown ? 'Hide details' : 'Show details';
  return <span className="work-head__details">
    <Button variant="ghost" size="icon-sm" type="button" aria-label={label} title={label} aria-pressed={shown} onClick={onToggle}><PanelRight aria-hidden="true" /></Button>
    {!shown && status !== null && <WorkStatus className="work-head__status" status={status} />}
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
      const { scrollTop, scrollHeight, clientHeight } = event.target;
      // Folding gives the header's height to the page. A page with less than that to scroll would then fit, land back at its top and unfold it.
      const keepsPlace = scrollHeight - clientHeight > (event.currentTarget.querySelector<HTMLElement>('.work-head')?.offsetHeight ?? 0);
      // The two bounds differ, so the header's own change of height cannot send it back and forth.
      setPast(current => (current === view ? scrollTop > 4 : scrollTop > 24 && keepsPlace) ? view : null);
    },
  };
}
