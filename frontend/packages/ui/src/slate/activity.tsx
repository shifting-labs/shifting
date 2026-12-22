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

// Slate's activity pieces for decision cards: Timeline and its attachments, TimelineDecision, DiffStat, AgentLabel,
// AgentAvatar, ProviderMark, PullRequestSummary and ChoiceGroup, ported from the design system's bundle with the same class names and markup.
import { createContext, useContext, useLayoutEffect, useRef, useState, type ComponentProps, type KeyboardEvent, type ReactNode } from 'react';
import { cn } from 'cn';
import { Bot, ChevronDown, ChevronUp, CircleCheck, CircleDashed, CircleDot, CircleX, CornerDownRight, Eye, FileText, GitCommitHorizontal } from 'lucide-react';
import { Button } from './button';
import { StateBadge } from './state-badge';
import './activity.css';

type PullState = 'open' | 'draft' | 'merged' | 'closed';
const count = (value: number) => value.toLocaleString('en-US');

export function Timeline({ className, ...props }: ComponentProps<'ol'>) {
  return <ol data-slot="timeline" className={cn('slate-tl', className)} {...props} />;
}

export function TimelineGroup({ label, className, children, ...props }: ComponentProps<'li'> & { label?: ReactNode }) {
  return <li data-slot="timeline-group" className={cn('slate-tl-group', className)} {...props}>
    <span className="slate-tl-group-label">{label ?? children}</span>
  </li>;
}

export type TimelineTone = 'neutral' | 'success' | 'merged' | 'destructive' | 'warning' | 'brand' | 'decision' | 'running' | 'needs';

/** The exact time an event's relative time stands for, as its tooltip says it: "Tue, Dec 15, 17:31". */
function exactTime(dateTime: string | undefined): string | undefined {
  const at = dateTime === undefined ? NaN : Date.parse(dateTime);
  return Number.isFinite(at)
    ? new Date(at).toLocaleString('en-US', { weekday: 'short', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }) : dateTime;
}

/**
 * One event: actor + verb + object with its time in the sentence, then an inline `link`, something at the line's right (`aside`), and at
 * most one attachment as children.
 */
export function TimelineItem({ icon, tone = 'neutral', actor, action, time, dateTime, link, aside, current = false, className, children, ...props }:
  Omit<ComponentProps<'li'>, 'children'> & { icon?: ReactNode; tone?: TimelineTone; actor?: ReactNode; action: ReactNode;
    time?: ReactNode; dateTime?: string; link?: ReactNode; aside?: ReactNode; current?: boolean; children?: ReactNode }) {
  return <li data-slot="timeline-item" aria-current={current ? 'step' : undefined} className={cn('slate-tl-item', current && 'slate-tl-current', className)} {...props}>
    <span className="slate-tl-node" data-tone={current && tone === 'neutral' ? 'current' : tone} aria-hidden="true">{icon ?? <CircleDot />}</span>
    <div className="slate-tl-body">
      <div className="slate-tl-line">
        <p className="slate-tl-text">{actor !== undefined && <><span className="slate-tl-actor">{actor}</span>{' '}</>}
          <span className={cn('slate-tl-action', tone === 'running' && 'slate-shimmer')}>{action}</span>
          {time !== undefined && <>{' '}<time className="slate-tl-time" dateTime={dateTime} title={exactTime(dateTime)}>{time}</time></>}
          {link !== undefined && link !== null && link !== false && <>{' '}{link}</>}</p>
        {aside !== undefined && aside !== null && <span className="slate-tl-aside">{aside}</span>}
      </div>
      {children !== undefined && children !== null && children !== false && <div className="slate-tl-detail">{children}</div>}
    </div>
  </li>;
}

/** The fold in the middle of a timeline: a button that shows what it holds. */
export function TimelineMore({ count: hidden, onClick, children, className }: { count?: number; onClick?: () => void; children?: ReactNode; className?: string }) {
  return <li data-slot="timeline-more" className={cn('slate-tl-item', 'slate-tl-more', className)}>
    <span className="slate-tl-node" data-tone="more" aria-hidden="true" />
    <div className="slate-tl-body"><div className="slate-tl-line">
      <Button variant="outline" size="sm" type="button" onClick={onClick}>
        <ChevronDown aria-hidden="true" />{children ?? `Show ${hidden} earlier ${hidden === 1 ? 'event' : 'events'}`}
      </Button>
    </div></div>
  </li>;
}

/** Words in a box, clamped to a few lines with a link that shows them whole (`more`) when they run longer; not `boxed`, only the words. */
export function TimelineQuote({ lines = 2, more = 'Show more', boxed = true, children, className }:
  { lines?: number; more?: ReactNode; boxed?: boolean; children: ReactNode; className?: string }) {
  const [open, setOpen] = useState(false);
  const [clamped, setClamped] = useState(false);
  const text = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const element = text.current;
    if (element !== null && !open) setClamped(element.scrollHeight > element.clientHeight + 1);
  }, [open, children]);
  const Chevron = open ? ChevronUp : ChevronDown;
  return <div data-slot="timeline-quote" className={cn('slate-tl-quote', className)}>
    {/* The box pads the clamped words, so a clipped line never shows in its padding. */}
    <div className={boxed ? 'slate-tl-quote-box' : 'slate-tl-quote-bare'}>
      <div ref={text} className="slate-tl-quote-text" data-clamped={open ? undefined : ''} style={open ? undefined : { WebkitLineClamp: lines }}>{children}</div>
    </div>
    {(clamped || open) && <button type="button" className="slate-tl-link" aria-expanded={open} onClick={() => setOpen(!open)}>
      {open ? 'Show less' : more}<Chevron aria-hidden="true" />
    </button>}
  </div>;
}

/** What one event names several of, each by its short id and its title: the first `max`, the rest behind a link. */
export function TimelineRefs({ refs, max = 3, className }: { refs: { id: string; title: ReactNode }[]; max?: number; className?: string }) {
  const [all, setAll] = useState(false);
  return <div data-slot="timeline-refs" className={cn('slate-tl-refs', className)}>
    <ul>{(all ? refs : refs.slice(0, max)).map(({ id, title }) => <li key={id}>
      <code className="slate-tl-sha">{id}</code><span className="slate-tl-msg">{title}</span>
    </li>)}</ul>
    {refs.length > max && !all && <button type="button" className="slate-tl-link" onClick={() => setAll(true)}>
      Show {refs.length - max} more<ChevronDown aria-hidden="true" />
    </button>}
  </div>;
}

export function TimelineCommits({ commits, ...props }: Omit<ComponentProps<typeof TimelineRefs>, 'refs'> & { commits: { sha: string; message: ReactNode }[] }) {
  return <TimelineRefs refs={commits.map(({ sha, message }) => ({ id: sha.slice(0, 7), title: message }))} {...props} />;
}

export function TimelineCode({ className, ...props }: ComponentProps<'code'>) {
  return <code data-slot="timeline-code" className={cn('slate-tl-code', className)} {...props} />;
}

export function TimelineRef({ state, badge, title, number, className, ...props }:
  Omit<ComponentProps<'a'>, 'title'> & { state?: PullState; badge?: ReactNode; title: ReactNode; number?: ReactNode }) {
  return <a data-slot="timeline-ref" className={cn('slate-tl-ref', className)} {...props}>
    {badge !== undefined ? badge : state !== undefined && <StateBadge state={state} size="sm" />}
    <span className="slate-tl-ref-title">{title}</span>
    {number !== undefined && <span className="slate-tl-ref-num">{number}</span>}
  </a>;
}

/** A made decision: the question in muted text, then the answer, with an optional Recommended badge. */
export function TimelineDecision({ question, answer, badge, children, className }:
  { question?: ReactNode; answer?: ReactNode; badge?: ReactNode; children?: ReactNode; className?: string }) {
  return <div data-slot="timeline-decision" className={cn('slate-tl-decision', className)}>
    {question !== undefined && <p className="slate-tl-decision-q">{question}</p>}
    {answer !== undefined && answer !== null && <p className="slate-tl-decision-a">
      <CornerDownRight className="slate-tl-decision-arrow" aria-hidden="true" />
      <span>{answer}{badge !== undefined && badge !== null && <span className="slate-tl-decision-badge">{badge}</span>}</span>
    </p>}
    {children !== undefined && <div className="slate-tl-decision-note">{children}</div>}
  </div>;
}

/** Lines added and removed, with GitHub's five-block bar. */
export function DiffStat({ additions = 0, deletions = 0, bar = true, className, ...props }: ComponentProps<'span'> & { additions?: number; deletions?: number; bar?: boolean }) {
  const total = additions + deletions; const blocks = 5;
  let added = total === 0 ? 0 : Math.round(additions / total * blocks);
  if (additions > 0 && added === 0) added = 1;
  let removed = total === 0 ? 0 : Math.round(deletions / total * blocks);
  if (deletions > 0 && removed === 0) removed = 1;
  if (added + removed > blocks) { if (added > removed) added = blocks - removed; else removed = blocks - added; }
  return <span data-slot="diff-stat" role="img" aria-label={`${count(additions)} lines added, ${count(deletions)} removed`} className={cn('slate-diffstat', className)} {...props}>
    <span className="slate-diffstat-add">+{count(additions)}</span><span className="slate-diffstat-del">{'−'}{count(deletions)}</span>
    {bar && <span className="slate-diffstat-bar">{Array.from({ length: blocks }, (_, index) =>
      <i key={index} data-k={index < added ? 'add' : index < added + removed ? 'del' : 'none'} />)}</span>}
  </span>;
}

/** A provider's own logo; without `src` or children, its initial as a placeholder. */
export function ProviderMark({ name, src, size = 14, decorative = false, children, className }:
  { name: string; src?: string; size?: number; decorative?: boolean; children?: ReactNode; className?: string }) {
  if (src !== undefined) return <img src={src} alt={decorative ? '' : name} width={size} height={size} data-slot="provider-mark" className={cn('slate-provmark', className)} style={{ width: size, height: size }} />;
  const a11y = decorative ? { 'aria-hidden': true } : { role: 'img', 'aria-label': name };
  if (children !== undefined) return <span data-slot="provider-mark" className={cn('slate-provmark', className)} style={{ width: size, height: size }} {...a11y}>{children}</span>;
  return <span data-slot="provider-mark" data-placeholder="" className={cn('slate-provmark', className)} style={{ width: size, height: size, fontSize: Math.round(size * 0.62) }} title={name} {...a11y}>
    {name.charAt(0).toUpperCase()}
  </span>;
}

/** Who is acting: the agent's name, its provider's mark, then provider, model and effort in muted text. */
export function AgentLabel({ name, provider, model, effort, icon, providerLogo, providerMark, className, ...props }:
  Omit<ComponentProps<'span'>, 'children'> & { name: ReactNode; provider?: string; model?: string; effort?: string; icon?: ReactNode;
    providerLogo?: string; /** Replaces the provider's mark; null leaves it out. */ providerMark?: ReactNode | null }) {
  const meta = [provider, model, effort === undefined ? undefined : `${effort} effort`].filter(Boolean).join(' · ');
  const mark = providerMark !== undefined ? providerMark : provider ? <ProviderMark name={provider} src={providerLogo} decorative /> : null;
  return <span data-slot="agent-label" className={cn('slate-agent', className)} {...props}>
    <span className="slate-agent-avatar" aria-hidden="true">{icon ?? <Bot />}</span>
    <span className="slate-agent-name">{name}</span>
    {mark !== null && <span className="slate-agent-prov" title={provider}>{mark}</span>}
    {meta !== '' && <span className="slate-agent-meta">{meta}</span>}
  </span>;
}

/** An agent at avatar size: the robot, with its provider's mark on the corner. */
export function AgentAvatar({ name, provider, providerMark, size, icon, className }:
  { name?: string; provider?: string | { name: string; logo?: string }; providerMark?: ReactNode | null; size?: number; icon?: ReactNode; className?: string }) {
  const providerName = typeof provider === 'string' ? provider : provider?.name;
  const mark = providerMark !== undefined ? providerMark
    : providerName ? <ProviderMark name={providerName} src={typeof provider === 'string' ? undefined : provider?.logo} size={12} decorative /> : null;
  return <span data-slot="agent-avatar" role="img" aria-label={[name ?? 'Agent', providerName].filter(Boolean).join(', ')}
    className={cn('slate-chavatar', 'slate-agentav', className)} style={size === undefined ? undefined : { width: size, height: size }}>
    {icon ?? <Bot />}
    {mark !== null && <span className="slate-agentav-badge" aria-hidden="true">{mark}</span>}
  </span>;
}

/** A pull request at a glance; stats it doesn't have are left out rather than shown as zeros. */
export function PullRequestSummary({ state = 'open', title, number, repo, author, base, head, additions, deletions, files, commits, checks, reviews, href, onOpen, className, ...props }:
  Omit<ComponentProps<'div'>, 'title'> & { state?: PullState; title: ReactNode; number: number; repo: ReactNode; author?: ReactNode; base: string; head: string;
    additions?: number; deletions?: number; files?: number; commits?: number; checks?: { passed: number; total: number; running?: number }; reviews?: ReactNode; href?: string;
    /** Opens it inside the app, in place of following `href`. */
    onOpen?: () => void }) {
  const running = checks?.running ?? 0;
  const failing = checks === undefined ? 0 : checks.total - checks.passed - running;
  const stats: ReactNode[] = [];
  if (additions !== undefined || deletions !== undefined) stats.push(<li key="diff"><DiffStat additions={additions} deletions={deletions} /></li>);
  if (files !== undefined) stats.push(<li key="files"><FileText aria-hidden="true" /><span><b>{count(files)}</b>{files === 1 ? ' file' : ' files'}</span></li>);
  if (commits !== undefined) stats.push(<li key="commits"><GitCommitHorizontal aria-hidden="true" /><span><b>{count(commits)}</b>{commits === 1 ? ' commit' : ' commits'}</span></li>);
  if (checks !== undefined) stats.push(<li key="checks" data-tone={failing > 0 ? 'destructive' : running > 0 ? undefined : 'success'}>
    {failing > 0 ? <CircleX aria-hidden="true" /> : running > 0 ? <CircleDashed aria-hidden="true" /> : <CircleCheck aria-hidden="true" />}
    <span>{failing > 0 ? `${failing} failing` : running > 0 ? `${running} running` : 'Checks passed'}<span className="slate-prs-dim"> {checks.passed}/{checks.total}</span></span>
  </li>);
  if (reviews !== undefined && reviews !== null) stats.push(<li key="reviews"><Eye aria-hidden="true" /><span>{reviews}</span></li>);
  return <div data-slot="pull-request-summary" className={cn('slate-prs', className)} {...props}>
    <div className="slate-prs-head"><StateBadge state={state} size="sm" />
      {onOpen === undefined ? <a className="slate-prs-title" href={href}>{title} <span className="slate-prs-num">#{number}</span></a>
        : <button type="button" className="slate-prs-title" onClick={onOpen}>{title} <span className="slate-prs-num">#{number}</span></button>}</div>
    <p className="slate-prs-meta">{repo}{author !== undefined
      ? <>{' · '}<span className="slate-prs-author">{author}</span>{state === 'merged' ? ' merged into ' : ' wants to merge into '}</>
      : ' · into '}<code>{base}</code> from <code>{head}</code></p>
    {stats.length > 0 && <ul className="slate-prs-stats">{stats}</ul>}
  </div>;
}

const ChoiceContext = createContext<{ value: string | undefined; set: (value: string) => void; disabled: boolean } | null>(null);

/** A single choice between two to four answers; arrow keys move the selection. */
export function ChoiceGroup({ value, defaultValue, onValueChange, disabled = false, className, children, ...props }:
  Omit<ComponentProps<'div'>, 'defaultValue'> & { value?: string; defaultValue?: string; onValueChange?: (value: string) => void; disabled?: boolean }) {
  const [own, setOwn] = useState(defaultValue);
  const group = useRef<HTMLDivElement>(null);
  const current = value !== undefined ? value : own;
  const set = (next: string) => { if (value === undefined) setOwn(next); onValueChange?.(next); };
  const move = (event: KeyboardEvent<HTMLDivElement>) => {
    const step = ({ ArrowDown: 1, ArrowRight: 1, ArrowUp: -1, ArrowLeft: -1 } as Record<string, number>)[event.key];
    if (step === undefined || group.current === null) return;
    const items = [...group.current.querySelectorAll<HTMLElement>('[role=radio]')];
    const index = items.indexOf(document.activeElement as HTMLElement);
    if (index < 0) return;
    event.preventDefault();
    const next = items[(index + step + items.length) % items.length];
    next.focus(); next.click();
  };
  return <ChoiceContext.Provider value={{ value: current, set, disabled }}>
    <div ref={group} role="radiogroup" data-slot="choice-group" className={cn('slate-choices', className)} onKeyDown={move} {...props}>{children}</div>
  </ChoiceContext.Provider>;
}

export function Choice({ value, title, description, badge, className }: { value: string; title: ReactNode; description?: ReactNode; badge?: ReactNode; className?: string }) {
  const group = useContext(ChoiceContext);
  const on = group?.value === value;
  return <button type="button" role="radio" aria-checked={on} tabIndex={on || group?.value === undefined ? 0 : -1} data-slot="choice" data-checked={on ? '' : undefined}
    disabled={group?.disabled} className={cn('slate-choice', className)} onClick={() => group?.set(value)}>
    <span className="slate-choice-dot" aria-hidden="true" />
    <span className="slate-choice-body"><span className="slate-choice-title">{title}</span>
      {description !== undefined && <span className="slate-choice-desc">{description}</span>}</span>
    {badge !== undefined && <span className="slate-choice-badge">{badge}</span>}
  </button>;
}
