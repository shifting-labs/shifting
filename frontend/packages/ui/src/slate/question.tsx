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

// Slate's open-question pieces: what a person needs to answer an agent's question without opening the task, and the
// task's history folded so the question stays on screen. Ported from the design system's bundle with the same class names and markup.
import { Children, isValidElement, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { cn } from 'cn';
import { ArrowUpRight, ChevronDown, ChevronRight, CircleCheck, CircleX, FileCode, FilePen, FileText, FlaskConical, History, Loader, MessageSquareText, Search,
  Sparkle, SquareTerminal, Wrench, type LucideIcon } from 'lucide-react';
import { DiffStat, TimelineGroup, TimelineMore } from './activity';
import './question.css';

/** A file and line range: the last two path segments, the full path on hover. */
export function CodeRef({ path, lines, href, onOpen, full = false, className }:
  { path: string; lines?: string; href?: string; /** Opens it inside the app, in place of following `href`. */ onOpen?: () => void; full?: boolean; className?: string }) {
  const parts = path.split('/');
  const body = <>
    <FileCode />
    <span className="slate-coderef-path">{full || parts.length <= 2 ? path : `…/${parts.slice(-2).join('/')}`}</span>
    {lines !== undefined && <span className="slate-coderef-lines">:{lines}</span>}
  </>;
  const title = path + (lines === undefined ? '' : `:${lines}`);
  return onOpen === undefined
    ? <a href={href} data-slot="code-ref" className={cn('slate-coderef', className)} title={title}>{body}</a>
    : <button type="button" data-slot="code-ref" className={cn('slate-coderef', className)} title={title} onClick={onOpen}>{body}</button>;
}

/** One line of the task's log: the agent's own update, a command or path, a search, a test, an edit with its diff, or another party's event. */
export type ContextLogLine = {
  time: string; dateTime: string; kind: 'message' | 'command' | 'read' | 'edit' | 'search' | 'test' | 'tool' | 'event'; text: ReactNode;
  result?: ReactNode; additions?: number; deletions?: number; status?: 'ok' | 'failed' | 'running'; actor?: string;
};

// The icon for each kind, and whether its text is a command or path shown in mono; anything else draws as a tool.
const TOOL: [LucideIcon, boolean] = [Wrench, false];
const KIND: Partial<Record<ContextLogLine['kind'], [LucideIcon, boolean]>> = {
  command: [SquareTerminal, true], read: [FileText, true], edit: [FilePen, true], search: [Search, false], test: [FlaskConical, false], tool: TOOL, message: [MessageSquareText, false],
};

type BriefProps = { text?: ReactNode; children?: ReactNode; by?: string; sources?: string; updated?: string; refs?: ReactNode; title?: ReactNode; lines?: number;
  loading?: boolean; loadingLabel?: ReactNode; className?: string };

/** Why the agent is asking: a few sentences by the agent or the Assistant, clamped to `lines` with Show more. */
export function ContextBrief({ text, children, by, sources, updated, refs, title, lines, loading = false, loadingLabel, className }: BriefProps) {
  const [open, setOpen] = useState(false);
  const [clamped, setClamped] = useState(false);
  const ref = useRef<HTMLParagraphElement>(null);
  const content = children ?? text;
  useLayoutEffect(() => {
    const element = ref.current;
    if (element !== null && lines !== undefined && !open) setClamped(element.scrollHeight > element.clientHeight + 1);
  }, [open, lines, content]);
  const meta = loading ? '' : [by, sources && `from ${sources}`, updated && `updated ${updated}`].filter(Boolean).join(' · ');
  const clamp = lines !== undefined && !open;
  return <div data-slot="context-brief" className={cn('slate-qctx-brief', className)}>
    <p className="slate-qctx-head"><Sparkle className="slate-qctx-ai" />
      <span className={loading ? 'slate-shimmer' : undefined}>{loading ? loadingLabel ?? 'Summarizing what happened…' : title ?? 'Why it’s asking'}</span>
      {meta !== '' && <span className="slate-qctx-meta" title={meta}>{meta}</span>}</p>
    {loading
      ? <div className="slate-qctx-skel" aria-hidden="true"><i style={{ width: '94%' }} /><i style={{ width: '72%' }} /></div>
      : <p ref={ref} className="slate-qctx-text" data-clamped={clamp ? '' : undefined} style={clamp ? { WebkitLineClamp: lines } : undefined}>{content}</p>}
    {!loading && lines !== undefined && (clamped || open)
      && <button type="button" className="slate-tl-link slate-qctx-toggle" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? 'Show less' : 'Show more'}</button>}
    {!loading && refs !== undefined && refs !== null && <div className="slate-qctx-refs">{refs}</div>}
  </div>;
}

function minutes(from: string, to: string) {
  const start = Date.parse(from); const end = Date.parse(to);
  return Number.isFinite(start) && Number.isFinite(end) ? (end - start) / 60000 : null;
}

function Entry({ line, showTime }: { line: ContextLogLine; showTime: boolean }) {
  const [Icon, mono] = KIND[line.kind] ?? TOOL;
  const running = line.status === 'running';
  const icon = running ? <Loader className="slate-spin" /> : line.status === 'failed' ? <CircleX /> : line.status === 'ok' ? <CircleCheck /> : <Icon />;
  const who = line.actor ? <span className="slate-qctx-actor">{`${line.actor} `}</span> : null;
  const body = line.kind === 'message' ? <span className="slate-qctx-msg">{who}{line.text}</span>
    : mono ? <code className={running ? 'slate-shimmer' : undefined}>{line.text}</code>
      : <span className={cn('slate-qctx-logtext', running && 'slate-shimmer')}>{who}{line.text}</span>;
  const result = line.additions !== undefined || line.deletions !== undefined
    ? <DiffStat additions={line.additions} deletions={line.deletions} bar={false} /> : line.result;
  return <li className="slate-qctx-entry" data-kind={line.kind} data-status={line.status}>
    <time className="slate-qctx-time" dateTime={line.dateTime} aria-hidden={showTime ? undefined : true}>{showTime ? line.time : ''}</time>
    {icon}{body}<span className="slate-qctx-result">{result}</span>
  </li>;
}

/**
 * The context of an open question: why it's asking, its latest log (at least `lines`, plus every line from `windowMinutes` before
 * `askedAt`, up to `maxLines`), and anything new since. Built when shown; never saved with the answer.
 */
export function QuestionContext({ brief, log = [], askedAt, lines, windowMinutes, maxLines, total, href, onOpen, waiting, density = 'full', newLabel, logTitle,
  loading = false, loadingLabel, empty, 'aria-label': label, className }: {
    brief?: Omit<BriefProps, 'children' | 'lines' | 'loading' | 'loadingLabel'> & { text: ReactNode }; log?: ContextLogLine[]; askedAt?: string; lines?: number;
    windowMinutes?: number; maxLines?: number; total?: number; href?: string; /** Opens the whole task inside the app, in place of following `href`. */ onOpen?: () => void;
    waiting?: ReactNode; density?: 'full' | 'brief'; newLabel?: ReactNode; logTitle?: ReactNode; loading?: boolean; loadingLabel?: ReactNode; empty?: ReactNode;
    'aria-label'?: string; className?: string }) {
  const [all, setAll] = useState(false);
  const dense = density === 'brief';
  const before: ContextLogLine[] = []; const after: ContextLogLine[] = [];
  for (const line of log) {
    const since = askedAt !== undefined && line.dateTime ? minutes(askedAt, line.dateTime) : null;
    (since !== null && since > 0 ? after : before).push(line);
  }
  const least = lines ?? (dense ? 3 : 5); const span = windowMinutes ?? (dense ? 0 : 15); const most = maxLines ?? (dense ? 3 : 12);
  let inWindow = 0;
  for (let index = before.length - 1; index >= 0; index--) {
    const ago = askedAt !== undefined && before[index].dateTime ? minutes(before[index].dateTime, askedAt) : null;
    if (ago === null || ago > span) break;
    inWindow++;
  }
  const earlier = before.length - Math.min(before.length, most, Math.max(least, inWindow));
  const rows: ReactNode[] = [];
  let previous: string | null = null;
  (all ? before : before.slice(earlier)).forEach((line, index) => { rows.push(<Entry key={`b${index}`} line={line} showTime={line.time !== previous} />); previous = line.time; });
  if (after.length > 0) {
    rows.push(<li key="new" className="slate-qctx-new" role="separator">{newLabel ?? 'New since it asked'}</li>);
    previous = null;
    after.forEach((line, index) => { rows.push(<Entry key={`a${index}`} line={line} showTime={line.time !== previous} />); previous = line.time; });
  }
  const Chevron = all ? ChevronDown : ChevronRight;
  const toTask = <>All {total} events in the task<ArrowUpRight className="slate-tl-chevron" /></>;
  return <section aria-label={label ?? 'What led to this question'} data-slot="question-context" data-density={dense ? 'brief' : 'full'} className={cn('slate-qctx', className)}>
    {(brief !== undefined || loading) && <ContextBrief lines={dense ? 2 : undefined} loading={loading} loadingLabel={loadingLabel} {...brief}>{brief?.text}</ContextBrief>}
    {rows.length > 0
      ? <div className="slate-qctx-turns">
        <p className="slate-qctx-head"><History className="slate-qctx-hist" /><span>{logTitle ?? 'Latest activity'}</span>
          {waiting !== undefined && waiting !== null && <span className="slate-qctx-meta">{waiting}</span>}</p>
        <ol className="slate-qctx-entries" aria-label="Latest activity">{rows}</ol>
        {(earlier > 0 || Boolean(total)) && <div className="slate-qctx-foot">
          {earlier > 0 && <button type="button" className="slate-tl-link" aria-expanded={all} onClick={() => setAll(!all)}>
            <Chevron className="slate-tl-chevron" />{all ? 'Hide earlier lines' : `Show ${earlier} earlier ${earlier === 1 ? 'line' : 'lines'}`}
          </button>}
          {Boolean(total) && (onOpen === undefined ? <a href={href} className="slate-tl-link">{toTask}</a>
            : <button type="button" className="slate-tl-link" onClick={onOpen}>{toTask}</button>)}
        </div>}
      </div>
      : empty !== undefined && empty !== null && <p className="slate-qctx-empty">{empty}</p>}
  </section>;
}

/** An open question: the question, its QuestionContext, the answers as children, then actions. Replaced by TimelineDecision once answered. */
export function DecisionRequest({ question, context, actions, children, className }:
  { question?: ReactNode; context?: ReactNode; actions?: ReactNode; children?: ReactNode; className?: string }) {
  return <div data-slot="decision-request" className={cn('slate-dreq', className)}>
    {question !== undefined && question !== null && <p className="slate-dreq-q">{question}</p>}
    {context}
    {children !== undefined && children !== null && <div className="slate-dreq-answer">{children}</div>}
    {actions !== undefined && actions !== null && <div className="slate-dreq-actions">{actions}</div>}
  </div>;
}

export type ActivityFit = { visible: number; latest: number; hidden: number; total: number; expanded: boolean; measuring: boolean };
type Fit = { mode: 'measure' | 'measure2' } | { mode: 'fit'; all: true } | { mode: 'fit'; all: false; headEnd: number; start: number; label: number };
const MEASURE: Fit = { mode: 'measure' };

function scrollParent(element: Element | null) {
  let node = element?.parentElement ?? null;
  while (node !== null && node !== document.body && node !== document.documentElement) {
    const overflow = getComputedStyle(node).overflowY;
    if (overflow === 'auto' || overflow === 'scroll') return node;
    node = node.parentElement;
  }
  return null;
}

function isGroup(node: ReactNode) {
  return isValidElement<Record<string, unknown>>(node) && (node.type === TimelineGroup || node.props['data-group'] !== undefined && node.props['data-group'] !== null);
}

/**
 * A task's history above an open question, like GitHub's: keep the first `head` events, fold the middle, and show as many of the latest
 * as fit with the whole `pinned` question on screen (at least `minTail`). Show N more events reveals the rest and moves focus to the first of them.
 */
export function ActivityTimeline({ children, pinned, head = 2, minTail = 2, refitKey, fitRoot, bottomGap = 24, defaultExpanded = false, 'aria-label': label, className }: {
  children: ReactNode; pinned?: ReactNode | ((fit: ActivityFit) => ReactNode); head?: number; minTail?: number; refitKey?: unknown; fitRoot?: string; bottomGap?: number;
  defaultExpanded?: boolean; 'aria-label'?: string; className?: string }) {
  const items = Children.toArray(children);
  const events = items.filter(item => !isGroup(item)).length;
  const [fit, setFit] = useState<Fit>(MEASURE);
  const [expanded, setExpanded] = useState(defaultExpanded);
  const ref = useRef<HTMLOListElement>(null);
  const first = useRef(true);
  const focusAt = useRef<number | null>(null);
  const signature = `${items.map(item => isValidElement(item) ? item.key : '').join('|')}#${refitKey === undefined || refitKey === null ? '' : String(refitKey)}`;

  useLayoutEffect(() => {
    if (first.current) { first.current = false; return; }
    if (!expanded) setFit(MEASURE);
  }, [signature, expanded]);

  useLayoutEffect(() => {
    const at = focusAt.current;
    if (!expanded || at === null || ref.current === null) return;
    focusAt.current = null;
    const element = ref.current.children[at];
    if (element instanceof HTMLElement) { element.setAttribute('tabindex', '-1'); element.focus({ preventScroll: true }); }
  }, [expanded]);

  useLayoutEffect(() => {
    if (expanded || fit.mode === 'fit') return;
    // Measure on the second pass, after the events' own layout updates (clamped quotes adding "Show more") have settled.
    if (fit.mode === 'measure') { setFit({ mode: 'measure2' }); return; }
    const list = ref.current;
    if (list === null) return;
    const count = items.length;
    const heights = [...list.children].slice(0, count).map(child => child.getBoundingClientRect().height);
    const root = (fitRoot !== undefined ? list.closest(fitRoot) : null) ?? list.closest('[data-slot=card]') ?? list.parentElement ?? list;
    const scroller = scrollParent(root);
    const box = root.getBoundingClientRect();
    const viewHeight = scroller !== null ? scroller.clientHeight : window.innerHeight;
    const top = scroller !== null ? box.top - scroller.getBoundingClientRect().top + scroller.scrollTop : box.top + window.scrollY;
    const sum = (from: number, to: number) => { let total = 0; for (let index = from; index < to; index++) total += heights[index]; return total; };
    const room = viewHeight - top - (box.height - sum(0, count)) - bottomGap;
    if (sum(0, count) <= room) { setFit({ mode: 'fit', all: true }); return; }
    const free = room - 44; // the fold row
    let headEnd = 0;
    for (let seen = 0; headEnd < count && seen < head; headEnd++) if (!isGroup(items[headEnd])) seen++;
    const tail = (budget: number, floor: number) => {
      let used = 0; let start = count; let shown = 0;
      for (let index = count - 1; index >= floor; index--) {
        if (used + heights[index] > budget) break;
        used += heights[index]; start = index;
        if (!isGroup(items[index])) shown++;
      }
      // The latest events keep their day label; drop events from the top of the tail until it fits.
      let groupLabel = -1;
      if (start < count && !isGroup(items[start])) for (let index = start - 1; index >= floor; index--) if (isGroup(items[index])) { groupLabel = index; break; }
      if (groupLabel >= 0 && used + heights[groupLabel] > budget) {
        while (start < count && used + heights[groupLabel] > budget && !isGroup(items[start])) { used -= heights[start]; shown--; start++; }
        if (start < count && isGroup(items[start])) groupLabel = -1;
      }
      return { start, label: groupLabel, shown };
    };
    let latest = tail(free - sum(0, headEnd), headEnd);
    if (latest.shown < minTail) {
      // Too little room: still keep the first and the latest events, and let the page scroll.
      let start = count; let shown = 0;
      while (start > headEnd && shown < minTail) { start--; if (!isGroup(items[start])) shown++; }
      let groupLabel = -1;
      for (let index = start - 1; index >= headEnd; index--) if (isGroup(items[index])) { groupLabel = index; break; }
      latest = { start, label: groupLabel, shown };
    }
    let hidden = 0;
    for (let index = headEnd; index < latest.start; index++) if (!isGroup(items[index]) && index !== latest.label) hidden++;
    setFit(hidden === 0 ? { mode: 'fit', all: true } : { mode: 'fit', all: false, headEnd, start: latest.start, label: latest.label });
  }, [expanded, fit.mode, items, fitRoot, bottomGap, minTail, head]);

  useEffect(() => {
    let frame = 0;
    const refit = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => setFit(current => current.mode === 'fit' ? MEASURE : current));
    };
    window.addEventListener('resize', refit);
    const scroller = scrollParent(ref.current);
    let lastHeight = scroller?.clientHeight ?? 0;
    const observer = scroller === null ? null : new ResizeObserver(() => { if (scroller.clientHeight !== lastHeight) { lastHeight = scroller.clientHeight; refit(); } });
    if (scroller !== null) observer?.observe(scroller);
    return () => { window.removeEventListener('resize', refit); observer?.disconnect(); cancelAnimationFrame(frame); };
  }, []);

  const measuring = !expanded && fit.mode !== 'fit';
  let shown: ReactNode[] = items; let hidden = 0; let latest = events;
  if (!expanded && fit.mode === 'fit' && !fit.all) {
    shown = items.slice(0, fit.headEnd); latest = 0;
    for (let index = fit.headEnd; index < fit.start; index++) if (!isGroup(items[index]) && index !== fit.label) hidden++;
    const at = shown.length;
    shown.push(<TimelineMore key="more" count={hidden} onClick={() => { focusAt.current = at; setExpanded(true); }}>
      {`Show ${hidden}${fit.headEnd > 0 ? ' more' : ' earlier'}${hidden === 1 ? ' event' : ' events'}`}
    </TimelineMore>);
    if (fit.label >= 0) shown.push(items[fit.label]);
    for (let index = fit.start; index < items.length; index++) { shown.push(items[index]); if (!isGroup(items[index])) latest++; }
  }
  const pin = typeof pinned === 'function' ? pinned({ visible: events - hidden, latest, hidden, total: events, expanded, measuring }) : pinned;
  return <ol ref={ref} data-slot="timeline" data-fit={measuring ? 'measuring' : expanded ? 'expanded' : fit.mode === 'fit' && fit.all ? 'all' : 'fit'} aria-label={label}
    className={cn('slate-tl', className)}>{shown}{pin}</ol>;
}
