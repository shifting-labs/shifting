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
import { ChevronDown, ChevronUp, Loader } from 'lucide-react';
import { createContext, useContext, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type ReactNode, type Ref } from 'react';
import { ago } from '@shifting/ui/relativeTime';
import { AgentAvatar, Button } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import Avatar from '../Avatar';
import '../css/review-comment-index.css';
import { plainWords } from './agent-review/model';
import { fileName } from './code-tests/codeModel';
import CommentRow, { commentStepOf } from './CommentRow';
import { stepComment } from './diffComments';

const IndexedPage = createContext(false);

/** The list's order. The page names `mine`, the user's private questions, by what stands beside them. */
const GROUPS = ['Findings', 'On GitHub', 'mine'] as const;

type IndexedComment = {
  group: typeof GROUPS[number];
  lead: { finding: string } | { login: string; avatarUrl: string | null; bot: boolean } | { answering: boolean };
  place: string;
  /** `place` is a file and its line, not words. */
  code: boolean;
  /** Short facts after the place, such as "Outdated"; an empty one is left out. */
  notes: string[];
};

/** Lists the element's conversation in the page's comment index, once for all its replies. */
export function commentIndexTarget(comment: IndexedComment, body: string): Record<`data-${string}`, string> {
  return { 'data-review-comment': JSON.stringify({ ...comment, notes: comment.notes.filter(Boolean), text: plainWords(body).slice(0, 240) }) };
}

export function codePlace(path: string | null, line: number | null): Pick<IndexedComment, 'place' | 'code'> {
  return path === null ? { place: 'Whole change', code: false } : { place: `${fileName(path)}${line === null ? '' : `:${line}`}`, code: true };
}

/** How far the agent is with a private question; without a state, the last message tells whether it answered. */
export function agentAnswer(state: 'Answering' | 'Queued' | null, last: { author: 'USER' | 'AGENT'; createdAt: string } | undefined): Pick<IndexedComment, 'lead'> & { answer: string } {
  return { lead: { answering: state === 'Answering' }, answer: state ?? (last?.author === 'AGENT' ? `Answered ${ago(last.createdAt)}` : '') };
}

type Entry = { key: HTMLElement; json: string; comment: IndexedComment & { text: string } };

/** Under this far below the page's top, a conversation has been scrolled to. */
const IN_VIEW = 96;

function Lead({ lead }: { lead: IndexedComment['lead'] }) {
  if ('finding' in lead) return <span className="review-comment-index__finding">{lead.finding}</span>;
  if ('login' in lead && !lead.bot) return <Avatar login={lead.login} avatarUrl={lead.avatarUrl} size={20} />;
  return <AgentAvatar size={20} providerMark={null} icon={'answering' in lead && lead.answering ? <Loader className="is-turning" /> : undefined} />;
}

/** Index the rendered conversations so filtering and nested review panels share the page's actual destinations. */
export default function ReviewCommentIndex({ children, className, mine, ref, ...attributes }: {
  children: ReactNode;
  className?: string;
  /** What this page calls the user's private questions. */
  mine: string;
  ref?: Ref<HTMLDivElement>;
  hidden?: boolean;
}) {
  const indexed = useContext(IndexedPage);
  const active = !indexed;
  const content = useRef<HTMLDivElement>(null);
  const marks = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLElement>(null);
  const rows = useRef<HTMLDivElement>(null);
  const [entries, setEntries] = useState<Entry[]>([]);
  const [here, setHere] = useState<HTMLElement | null>(null);
  /** Where in the window the list opened; by keyboard, with the pointed row focused. */
  const [open, setOpen] = useState<{ y: number; focus: boolean } | null>(null);
  const [pointed, setPointed] = useState<HTMLElement | null>(null);
  /** Where a jump is scrolling to, which stays in view although a card below it may pass the line too. */
  const jumping = useRef(false);
  const current = entries.findIndex(entry => entry.key === here);

  useEffect(() => {
    const root = content.current;
    if (!active || root === null) return;
    const read = () => {
      const next = Array.from(root.querySelectorAll<HTMLElement>('[data-review-comment]'))
        .filter(target => {
          for (let ancestor: HTMLElement | null = target; ancestor !== null && ancestor !== root; ancestor = ancestor.parentElement) {
            if (ancestor.hidden || ancestor.dataset.reviewClosed !== undefined) return false;
          }
          return true;
        })
        .map(key => {
          const json = key.dataset.reviewComment ?? '';
          return { key, json, comment: JSON.parse(json) as Entry['comment'] };
        })
        .sort((left, right) => GROUPS.indexOf(left.comment.group) - GROUPS.indexOf(right.comment.group));
      setEntries(previous => previous.length === next.length
        && previous.every((entry, index) => entry.key === next[index].key && entry.json === next[index].json) ? previous : next);
    };
    read();
    const observer = new MutationObserver(read);
    observer.observe(root, { subtree: true, childList: true, attributes: true, attributeFilter: ['hidden', 'data-review-closed', 'data-review-comment'] });
    return () => observer.disconnect();
  }, [active]);

  useEffect(() => {
    const page = content.current?.parentElement;
    if (!page || entries.length === 0) return;
    const look = () => {
      // A page kept mounted behind another tab has no box to measure.
      if (jumping.current || page.offsetParent === null) return;
      const pane = page.getBoundingClientRect();
      const tops = entries.filter(entry => entry.key.checkVisibility()).map(entry => ({ key: entry.key, top: entry.key.getBoundingClientRect().top - pane.top }))
        .sort((left, right) => left.top - right.top);
      const seen = tops.findLast(entry => entry.top <= IN_VIEW) ?? tops.find(entry => entry.top < pane.height);
      setHere(seen?.key ?? null);
    };
    const settle = () => { jumping.current = false; };
    look();
    page.addEventListener('scroll', look, { passive: true });
    page.addEventListener('scrollend', settle);
    return () => { page.removeEventListener('scroll', look); page.removeEventListener('scrollend', settle); };
  }, [entries, attributes.hidden]);

  // The row for the mark under the pointer opens at the pointer.
  useLayoutEffect(() => {
    const row = rows.current?.querySelector<HTMLElement>('.is-pointed');
    const pane = list.current?.offsetParent;
    if (open === null || !row || rows.current === null || list.current === null || !pane) return;
    rows.current.scrollTop = row.offsetTop - rows.current.offsetTop + row.offsetHeight / 2 - rows.current.clientHeight / 2;
    const top = open.y - pane.getBoundingClientRect().top - (row.offsetTop - rows.current.scrollTop + row.offsetHeight / 2);
    list.current.style.top = `${Math.max(8, Math.min(top, pane.clientHeight - list.current.offsetHeight - 8))}px`;
    if (open.focus) row.focus();
  }, [open]);

  useEffect(() => {
    list.current?.querySelector('[aria-current]')?.scrollIntoView({ block: 'nearest' });
  }, [here]);

  const go = (target: HTMLElement, focus: boolean) => {
    for (let ancestor: HTMLElement | null = target; ancestor !== null && ancestor !== content.current; ancestor = ancestor.parentElement) {
      if (ancestor instanceof HTMLDetailsElement) ancestor.open = true;
    }
    if (focus) {
      target.tabIndex = -1;
      target.focus({ preventScroll: true });
    }
    setHere(target);
    setPointed(target);
    const page = content.current?.parentElement;
    if (!page) return;
    // scrollIntoView also scrolls clipped review cards, hiding their headers and leaving space below Reply.
    const top = Math.max(0, Math.min(page.scrollHeight - page.clientHeight,
      page.scrollTop + target.getBoundingClientRect().top - page.getBoundingClientRect().top - parseFloat(getComputedStyle(target).scrollMarginTop)));
    // Only a page that moves says when it has stopped.
    jumping.current = Math.abs(top - page.scrollTop) >= 1;
    page.scrollTo({ top, behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' });
  };
  const pick = (target: HTMLElement) => { setOpen(null); go(target, true); };
  const step = (by: 1 | -1) => {
    const next = stepComment(entries, here, by);
    if (next !== null) go(next.key, open === null);
  };

  useEffect(() => {
    if (!active || entries.length === 0) return;
    const onKeyDown = (event: KeyboardEvent) => {
      const by = commentStepOf(event);
      if (by === null || content.current?.offsetParent == null) return;
      event.preventDefault();
      step(by);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  });

  const nav = usePopoverDismiss<HTMLElement>(event => {
    if (event instanceof KeyboardEvent && nav.current?.contains(document.activeElement)) marks.current?.focus();
    setOpen(null);
  }, false, open !== null);

  if (!active) return <div className={className} ref={ref} {...attributes}>{children}</div>;
  const openAt = (y: number | null) => {
    const middles = Array.from(marks.current?.children ?? [], mark => { const box = mark.getBoundingClientRect(); return box.top + box.height / 2; });
    const at = y === null ? Math.max(0, current)
      : middles.reduce((best, middle, index) => Math.abs(middle - y) < Math.abs(middles[best] - y) ? index : best, 0);
    setPointed(entries[at].key);
    setOpen({ y: y ?? middles[at], focus: y === null });
  };
  const moveFocus = (event: ReactKeyboardEvent) => {
    const by = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0;
    if (by === 0 || rows.current === null) return;
    event.preventDefault();
    const buttons = Array.from(rows.current.querySelectorAll('button'));
    const at = buttons.findIndex(button => button.classList.contains('is-pointed'));
    buttons[Math.max(0, Math.min(buttons.length - 1, at + by))].focus();
  };
  return <IndexedPage.Provider value>
    <div className={`${className ?? ''} review-comment-layout`} ref={ref} {...attributes}>
      {entries.length > 0 && <nav ref={nav} className="review-comment-index" aria-label="Comment index" onKeyDown={moveFocus}
        onMouseLeave={() => setOpen(null)} onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(null); }}>
        <div className="review-comment-index__rail">
          <button ref={marks} type="button" className="review-comment-index__marks" aria-label={`Comment index, ${entries.length} open`} aria-expanded={open !== null}
            onMouseEnter={event => { if (open === null) openAt(event.clientY); }}
            onClick={event => {
              // The strip left of the open rows belongs to the pointed one. A key press has no pointer to open at.
              if (open !== null && pointed !== null && event.detail > 0) pick(pointed);
              else openAt(event.detail === 0 ? null : event.clientY);
            }}>
            {entries.map((entry, index) => <span key={index}
              className={`${index === current ? 'is-here' : ''}${index > 0 && entries[index - 1].comment.group !== entry.comment.group ? ' is-first' : ''}`} />)}
          </button>
        </div>
        {open !== null && <section ref={list} className="review-comment-index__list" aria-label="Comments">
          <header>
            <span><b>{entries.length}</b> open</span>
            <Button variant="ghost" size="icon-sm" type="button" aria-label="Previous comment" title="Previous comment (Shift N)" aria-keyshortcuts="Shift+N"
              onClick={() => step(-1)}><ChevronUp aria-hidden="true" /></Button>
            <Button variant="ghost" size="icon-sm" type="button" aria-label="Next comment" title="Next comment (N)" aria-keyshortcuts="N"
              onClick={() => step(1)}><ChevronDown aria-hidden="true" /></Button>
          </header>
          <div ref={rows} className="review-comment-index__rows">
            {[...Map.groupBy(entries, entry => entry.comment.group)].map(([group, listed]) => <section key={group}>
              <h3>{group === 'mine' ? mine : group} · {listed.length}</h3>
              {listed.map(({ key, comment }) => <CommentRow key={entries.findIndex(entry => entry.key === key)} aria-current={key === here || undefined}
                className={key === pointed ? 'is-pointed' : undefined} onMouseEnter={() => setPointed(key)} onFocus={() => setPointed(key)} onClick={() => pick(key)}
                lead={<Lead lead={comment.lead} />} text={comment.text}
                meta={<>
                  {'login' in comment.lead && <span>{comment.lead.login}</span>}
                  <span className={`review-comment-index__place${comment.code ? ' is-code' : ''}`}>{comment.place}</span>
                  {comment.notes.map(note => <span key={note}>{note}</span>)}
                  {key === here && <span className="review-comment-index__here">In view</span>}
                </>} />)}
            </section>)}
          </div>
        </section>}
      </nav>}
      <div className="review-comment-scroll">
        <div className="review-comment-content" ref={content}>{children}</div>
      </div>
    </div>
  </IndexedPage.Provider>;
}
