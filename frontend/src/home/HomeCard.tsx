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
import { Fragment, useContext, useState, type ComponentProps, type ReactNode } from 'react';
import { ArrowUpRight, Check, ChevronRight, CircleAlert, CircleCheck, CircleQuestionMark, CircleX, CornerDownRight, FolderPen, Loader, MessageCircleQuestion,
  MessageSquareText, RotateCcw, Sparkle, TriangleAlert, UserRound, type LucideIcon } from 'lucide-react';
import { ActivityTimeline, Button, Choice, ChoiceGroup, DecisionRequest, QuestionContext, TimelineDecision, TimelineItem, type ContextLogLine } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import RepoAvatar from '../RepoAvatar';
import UserAvatar, { ReadsAsYou } from '../UserAvatar';
import { stepTime } from './today';
import { useNow } from '../useNow';
import '../css/home-cards.css';

/** The header icon carries color only for a warning, failure or good news. */
export type CardKind = { label: string; icon: LucideIcon; tone?: 'warning' | 'bad' | 'good' };

/** A card's header: what it is, what it is about, which opens it, then how long it has waited or has left. */
export function CardHead({ kind, lead, source, tip, onOpen, children, meta }: {
  kind: CardKind;
  /** What stands between its kind and what it is about, such as which comment of how many. */
  lead?: ReactNode;
  /** None for a conversation, which is about nothing yet. */
  source?: ReactNode;
  /** The source in full. */
  tip?: string;
  onOpen?: () => void;
  /** Who or what made the card, such as its agent's logo and its rule. */
  children?: ReactNode;
  meta?: ReactNode;
}) {
  const Icon = kind.icon;
  return (
    <header className="home-head">
      <span className={`home-head__tile${kind.tone === undefined ? '' : ` is-${kind.tone}`}`} aria-hidden="true"><Icon size={16} /></span>
      <span className="home-head__kind">{kind.label}</span>
      {lead}
      {source !== undefined && (onOpen === undefined ? <span className="home-head__source" title={tip}>{source}</span>
        : <button type="button" className="home-head__source pick-number" title={`${tip} · Open it here`} onClick={onOpen}>{source}</button>)}
      {children}
      <span className="upfront__spacer" />
      {meta}
    </header>
  );
}

/**
 * The item a decision card's activity ends in: who waits on the user and since when, what led to it, and the answer step. Once the user
 * answers, and while that answer waits with Undo or runs, the decision and the agent's next step stand in its place.
 */
export type DecisionNow = {
  who: string; at: string; question: string;
  /** The agent's last words in the turn that asked, the tail of the question's context. */
  last: ReactNode | null;
  body: ReactNode;
  answered?: { answer: string; own: boolean; recommended: boolean; left: number | null };
};

/** One line of the task's log, as the question's context lists it. */
export type DecisionLogLine = ContextLogLine;

/** What others did on the work while the question waited, as its context lists it under its own heading. */
export type DecisionSince = ComponentProps<typeof QuestionContext>['since'];

/** How long the agent has waited for the user, as its line says it: "waiting 4 min", then "waiting 47 h", then "waiting 12 days". */
export function waited(at: string, now: number): string | undefined {
  const minutes = Math.floor((now - Date.parse(at)) / 60_000);
  if (!Number.isFinite(minutes) || minutes < 0) return undefined;
  const hours = Math.floor(minutes / 60);
  return `waiting ${minutes < 60 ? `${Math.max(minutes, 1)} min` : hours < 48 ? `${hours} h` : `${Math.floor(hours / 24)} days`}`;
}

/**
 * What waits on the user, which ends a card's activity: a box of its own, with how long it has waited. Its edge draws itself in amber once
 * the answer in it comes into view (`useAnswer`).
 */
export function WaitingItem({ since, now, children, ...event }: Pick<ComponentProps<typeof TimelineItem>, 'icon' | 'actor' | 'action' | 'time' | 'dateTime' | 'children'>
  & { since: string | null; now: number }) {
  const wait = since === null ? undefined : waited(since, now);
  return (
    <TimelineItem current tone="needs" className="decision-box" aside={wait !== undefined && <span className="decision-waiting">{wait}</span>} {...event}>
      <svg className="decision-box__edge" aria-hidden="true"><rect className="decision-box__line" x="0.75" y="0.75" rx="13.25" pathLength="100" /></svg>
      {children}
    </TimelineItem>
  );
}

/** When an event happened, as its sentence says it, in the pull request page's short form: "3d ago", "yesterday", "just now". */
export function eventTime(at: string): string {
  const text = relativeTime(at);
  return text === 'now' ? 'just now' : text;
}

/**
 * What waits on the user, as Slate's DecisionRequest in its box: what the task did just before, its last words and what others did
 * since, built from the task's log when the card shows and never saved, then the answers and actions. After Send it is the decision and the
 * agent's next step.
 */
export function DecisionNowItem({ now, log = [], since }: { now: DecisionNow; log?: DecisionLogLine[]; since?: DecisionSince }) {
  const clock = useNow(true);
  const { answered } = now;
  if (answered !== undefined) {
    return <>
      <TimelineItem icon={answered.own ? <MessageSquareText /> : <CircleCheck />} tone="decision" actor="You"
        action={answered.own ? 'answered in your own words' : 'decided'} time="just now">
        <TimelineDecision question={now.question} answer={answered.answer}
          badge={answered.recommended ? <><Sparkle aria-hidden="true" />Recommended</> : undefined} />
      </TimelineItem>
      <TimelineItem icon={<span className="slate-spin"><Loader /></span>} tone="running" actor={now.who}
        action={answered.left === null ? 'is working on your answer' : `gets your answer in ${answered.left}s`} />
    </>;
  }
  const context = <QuestionContext askedAt={now.at} log={log} since={since}
    last={now.last === null ? undefined : { text: now.last, time: stepTime(now.at), dateTime: now.at }} />;
  return (
    <WaitingItem icon={<CircleQuestionMark />} actor={now.who} action="needs your decision" time={eventTime(now.at)} dateTime={now.at} since={now.at} now={clock}>
      <DecisionRequest context={context}>{now.body}</DecisionRequest>
    </WaitingItem>
  );
}

/**
 * A decision's activity under its heading, as Slate's ActivityTimeline: the first events, the middle folded, as many of the latest as
 * fit with the question on screen, then what it waits on.
 */
export function ActivitySection({ meta, notes, pinned, refit, hold, children }: { meta?: string; notes?: ReactNode; pinned: ReactNode; refit?: unknown; hold?: boolean; children?: ReactNode }) {
  return (
    <section className="decision-activity" aria-label="Activity">
      <div className="decision-activity__head"><h3>Activity</h3>{meta !== undefined && <span>{meta}</span>}</div>
      {notes}
      <ActivityTimeline className="decision-timeline" aria-label="Activity, oldest first" fitRoot=".assistant-card, .upfront-pick" refitKey={refit} hold={hold} pinned={pinned}>
        {children}
      </ActivityTimeline>
    </section>
  );
}

/** Words an agent wrote about the change, named as such. */
export function AiSummary({ children }: { children: ReactNode }) {
  return <div className="home-summary"><span className="home-summary__label"><Sparkle size={14} aria-hidden="true" />AI summary</span><p>{children}</p></div>;
}

/**
 * A person, wherever a card names one: their name in the brand's green, underlined, which opens their profile where the card is about
 * something on their host. A Slack or Jira name opens nothing. The user and agents are never drawn so.
 */
export function PersonName({ login }: { login: string }) {
  return useContext(ReadsAsYou) === null ? <span className="person-name">{login}</span> : <UserAvatar login={login} inline />;
}

/** Where an item lives: its repository's avatar, then its name or its key there, which `onOpen` opens. */
export function RepoName({ repo, children = repo, title, onOpen }: { repo: string; children?: ReactNode; title?: string; onOpen?: () => void }) {
  const [owner, name = ''] = repo.split('/');
  const body = <><RepoAvatar owner={owner} repo={name} size={16} radius={4} />{children}</>;
  return onOpen === undefined ? <span className="decision-card__repo">{body}</span>
    : <button type="button" className="decision-card__repo" title={title} onClick={onOpen}>{body}</button>;
}

const escaped = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** Words with every one of `people` they name drawn as a PersonName; leave the user out of `people`. */
export function withPeople(text: string, people: readonly (string | null | undefined)[]): ReactNode {
  const names = [...new Set(people.filter((name): name is string => name != null && name !== ''))];
  if (names.length === 0 || text === '') return text;
  // A capture group keeps each name between the words around it, at the odd places.
  return text.split(new RegExp(`(?<![\\w-])(${names.map(escaped).join('|')})(?![\\w-])`, 'i'))
    .map((part, index) => index % 2 === 1 ? <PersonName key={index} login={part} /> : part);
}

/** What a decision card's ask says and how it is marked: amber while it waits on the user, red for a failure, green for good news. */
export type DecisionAsk = { icon: LucideIcon; tone: 'needs' | 'bad' | 'good' | 'muted'; text: string };

const bare = (text: string) => text.replace(/[`*]/g, '').replace(/\s+/g, ' ').trim().replace(/[.!?…]+$/, '').toLowerCase();

/** What `needs` says beyond the ask: the Assistant's read often opens with the ask's own words, which a card says once. */
export function beyondAsk(ask: string, needs: string): string {
  const said = bare(ask);
  if (said.includes(bare(needs))) return '';
  const end = [...needs.matchAll(/[.!?](?=\s|$)/g)].map(match => match.index + 1).find(at => bare(needs.slice(0, at)) === said);
  return end === undefined ? needs : needs.slice(end).trim();
}

/** Words in a card's head: the people they name as people, and what stands between backticks as code. */
const headWords = (text: string, people: readonly (string | null | undefined)[]): ReactNode =>
  text.split(/`([^`\n]+)`/).map((part, index) => index % 2 === 1 ? <code key={index}>{part}</code> : <Fragment key={index}>{withPeople(part, people)}</Fragment>);

const wordCount = (text: string): number => text.match(/\S+/g)?.length ?? 0;

/** The text's first `limit` words. A code span cut in two reads as plain words. */
export function firstWords(text: string, limit: number): string {
  const next = [...text.matchAll(/\S+/g)].at(limit);
  if (next === undefined) return text;
  const cut = text.slice(0, next.index).trimEnd();
  return `${(cut.match(/`/g)?.length ?? 0) % 2 === 0 ? cut : cut.replace(/`(?=[^`]*$)/, '')}…`;
}

/** About how many words of the ask the pinned bar shows until the rest is asked for; a few more show rather than a link for them. */
const BAR_WORDS = 100;
const BAR_SLACK = 10;

/** Tells Home's column how tall the pinned bar is, so nothing it scrolls to ends up under it. */
function keepClear(bar: HTMLDivElement | null) {
  const column = bar?.closest<HTMLElement>('.home-main');
  if (bar === null || column == null) return;
  const sized = new ResizeObserver(() => column.style.setProperty('--card-bar', `${bar.offsetHeight}px`));
  sized.observe(bar);
  return () => {
    sized.disconnect();
    column.style.removeProperty('--card-bar');
  };
}

/**
 * A decision card's head: what it is about (an icon for its kind, with a you-mark on the user's own pull request, its title and the arrow
 * that opens it), one line of facts, then the ask and what it did not say itself. It scrolls away with the card; from then
 * on its title, and under it the ask, stay at the top of the window.
 */
export function DecisionHead({ mark: Mark, kind, yours = false, title, tip, open, facts, ask, needs, people = [], side }: {
  mark: LucideIcon;
  /** What the icon stands for, as its tooltip says it, such as Pull request or Task. */
  kind: string;
  yours?: boolean;
  title: ReactNode;
  tip?: string;
  open?: { label: string; run: () => void };
  /** Led by the item's state and who made it. */
  facts?: ReactNode;
  ask: DecisionAsk;
  /** What it needs from the user, in whole sentences. */
  needs?: string;
  /** The people its words may name; never the user. */
  people?: readonly (string | null | undefined)[];
  /** Before the arrow, such as Back while the user asks about it. */
  side?: ReactNode;
}) {
  const named = yours ? 'Your pull request' : kind;
  const Ask = ask.icon;
  const mark = <span className="decision-card__mark" role="img" aria-label={named} title={named}>
    <Mark size={16} aria-hidden="true" />{yours && <span className="decision-card__yours" aria-hidden="true"><UserRound /></span>}
  </span>;
  const arrow = open !== undefined && <Button variant="ghost" size="icon-sm" type="button" aria-label={open.label} title={open.label} onClick={open.run}>
    <ArrowUpRight aria-hidden="true" />
  </Button>;
  const name = open === undefined ? title : <button type="button" className="decision-card__open" aria-description={open.label} onClick={open.run}>{title}</button>;
  const asks = <Ask size={16} className={`decision-card__ask-icon is-${ask.tone}`} aria-hidden="true" />;
  const rest = needs === undefined ? '' : beyondAsk(ask.text, needs);
  const words = (text: string, more: string) => <>
    <span className="decision-card__question">{headWords(text, people)}</span>
    {more !== '' && <>{/[.!?…:]$/.test(text) ? ' ' : '. '}<span className="decision-card__rest">{headWords(more, people)}</span></>}
  </>;
  const [all, setAll] = useState(false);
  const asked = wordCount(ask.text);
  const long = asked + wordCount(rest) > BAR_WORDS + BAR_SLACK;
  const cut = long && !all;
  return <>
    <div className="decision-card__head">
      <header className="decision-card__about">
        <div className="decision-card__title">
          {mark}
          <h2 className="decision-card__name" title={tip}>{name}</h2>
          {side}
          {arrow}
        </div>
        {facts !== undefined && facts !== null && facts !== false && <div className="decision-card__facts">{facts}</div>}
      </header>
      <div className="decision-card__ask">
        {asks}
        <p className="decision-card__ask-words">{words(ask.text, rest)}</p>
      </div>
    </div>
    <div className="decision-card__bar">
      <div ref={keepClear}>
        <div className="decision-card__bar-line">{mark}<span className="decision-card__bar-title">{name}</span>{arrow}</div>
        <div className="decision-card__bar-ask">
          {asks}
          <p className="decision-card__ask-words">
            {cut ? words(firstWords(ask.text, BAR_WORDS), asked < BAR_WORDS ? firstWords(rest, BAR_WORDS - asked) : '') : words(ask.text, rest)}
            {long && <>{' '}<button type="button" className="slate-tl-link" aria-expanded={all} onClick={() => setAll(!all)}>{all ? 'Show less' : 'Show all'}</button></>}
          </p>
        </div>
      </div>
    </div>
  </>;
}

/**
 * The one-line field of a card's answer, which grows with its words, such as optional words for an action that starts an agent. Enter does
 * what the card's main button does.
 */
export function AnswerField({ value, label, placeholder, disabled = false, maxLength, className, onChange, onEnter }: {
  value: string;
  label: string;
  placeholder?: string;
  disabled?: boolean;
  maxLength?: number;
  className?: string;
  onChange: (text: string) => void;
  onEnter?: () => void;
}) {
  return (
    <div className="answer-field">
      <textarea className={className} rows={1} aria-label={label} placeholder={placeholder} value={value} disabled={disabled} maxLength={maxLength}
        onChange={event => onChange(event.target.value)}
        onKeyDown={event => {
          if (onEnter === undefined || event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing) return;
          event.preventDefault();
          onEnter();
        }} />
    </div>
  );
}

/** Asks about one line of a card: the composer shows the line over the words. */
export function AskLine({ label, onAsk }: { label: string; onAsk: () => void }) {
  return (
    <Button variant="ghost" size="icon-sm" type="button" className="ask-line" aria-label={label} title={label} onClick={onAsk}>
      <MessageCircleQuestion size={16} aria-hidden="true" />
    </Button>
  );
}

/** Why a card's last action failed, which brought it back, in a tinted tile: nothing was done, and the card's own buttons still work. */
export function FailTile({ why, onRetry }: { why: string; onRetry?: () => void }) {
  return (
    <div className="home-fail" role="alert">
      <span className="home-head__tile is-bad" aria-hidden="true"><TriangleAlert size={16} /></span>
      <div className="home-fail__body">
        <p>{why}</p>
        {onRetry !== undefined && <span className="home-fail__actions">
          <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={onRetry}><RotateCcw size={14} aria-hidden="true" />Try again</Button>
        </span>}
      </div>
    </div>
  );
}

/** The checks that fail, a line each, with a link to where its log is. */
export function FailedChecks({ checks, onAsk, onLog }: {
  checks: readonly string[];
  /** Asks about a failed check. */
  onAsk?: (line: string) => void;
  /** Opens where a failed check's log is: its own page, or the pull request. */
  onLog?: (check: string) => void;
}) {
  if (checks.length === 0) return null;
  return (
    <ul className="home-checklist" aria-label="Failed checks">
      {checks.map(check => <li key={check} className="home-ci__check" title={check}><CircleX size={14} className="is-bad" aria-hidden="true" /><span>{check}</span>
        {onLog !== undefined && <button type="button" className="slate-tl-link" onClick={() => onLog(check)}>Show the log<ChevronRight aria-hidden="true" /></button>}
        {onAsk !== undefined && <AskLine label={`Ask about ${check}`} onAsk={() => onAsk(`Failed check: ${check}`)} />}</li>)}
    </ul>
  );
}

/** What a merge needs and has, only as stored; a number shows only where one is known. */
export function MergeFacts({ facts }: { facts: readonly { value?: string; name: string }[] }) {
  if (facts.length === 0) return null;
  return (
    <div className="home-merge" role="list" aria-label="What a merge needs">
      {facts.map(fact => (
        <div key={fact.name} role="listitem"><CircleCheck size={16} aria-hidden="true" />
          <span>{fact.value !== undefined && <span className="home-merge__value">{fact.value} </span>}<span className={fact.value === undefined ? undefined : 'home-merge__name'}>{fact.name}</span></span>
        </div>
      ))}
    </div>
  );
}

const DELIVERED = { changed: { label: 'Changed', icon: FolderPen }, checked: { label: 'Checked', icon: CircleCheck }, unchecked: { label: 'Not checked', icon: CircleAlert } } as const;

const lines = (values: readonly string[]) => values.length === 1 ? values[0] : <ul>{values.map(line => <li key={line}>{line}</li>)}</ul>;

/** What finished work changed, how it was checked and what was not, a row each; a row with nothing stored is left out. */
export function Delivered({ changed, checked, notChecked = [], onAsk }: {
  changed?: ReactNode;
  checked: readonly string[];
  notChecked?: readonly string[];
  onAsk?: (line: string) => void;
}) {
  if (changed === undefined && checked.length === 0 && notChecked.length === 0) return null;
  const row = (key: keyof typeof DELIVERED, body: ReactNode, ask?: ReactNode) => {
    const Icon = DELIVERED[key].icon;
    return <div className={`home-delivered__row is-${key}`}><dt><Icon size={16} aria-hidden="true" />{DELIVERED[key].label}</dt><dd>{body}</dd>{ask}</div>;
  };
  return (
    <dl className="home-delivered">
      {changed !== undefined && row('changed', changed)}
      {checked.length > 0 && row('checked', lines(checked))}
      {notChecked.length > 0 && row('unchecked', lines(notChecked),
        onAsk !== undefined && <AskLine label="Ask about what was not checked" onAsk={() => onAsk(`Not checked: ${notChecked.join('; ')}`)} />)}
    </dl>
  );
}

const LEVELS = [
  { name: 'Watch', about: 'Only notes what it would have done' },
  { name: 'Suggest', about: 'Prepares the work for you to check' },
  { name: 'Act', about: 'Acts without asking' },
] as const;

type LevelName = typeof LEVELS[number]['name'];

/**
 * An agent's answers, each over what it means when the agent said. A click picks one; the card's main button sends it. A single answer is
 * the one way forward the agent proposes: nothing to pick, the main button agrees to it.
 */
export function Answers({ options, label, value, recommended, disabled, who, onPick }: {
  options: readonly { label: string; title?: string }[];
  label: string;
  value: number;
  recommended: number;
  disabled: boolean;
  /** Who proposes them, as the single answer names it. */
  who: string;
  onPick: (index: number) => void;
}) {
  if (options.length === 1) {
    return (
      <div className="decision-proposal" role="group" aria-label={label}>
        <CornerDownRight size={16} className="decision-proposal__icon" aria-hidden="true" />
        <span className="decision-proposal__words"><span>{options[0].label}</span><span className="decision-proposal__note">The one way forward {who} proposes.</span></span>
        <span className="decision-proposal__tag"><Sparkle size={14} aria-hidden="true" />Proposed</span>
      </div>
    );
  }
  return (
    <ChoiceGroup aria-label={label} value={String(value)} disabled={disabled} onValueChange={index => onPick(Number(index))}>
      {options.map((option, index) => <Choice key={option.label} value={String(index)} title={option.label} description={option.title}
        badge={index === recommended ? <><Sparkle aria-hidden="true" />Recommended</> : undefined} />)}
    </ChoiceGroup>
  );
}

/** How often it was right, as a number when its record counts, over the three levels with where it is and where it would go. */
export function MoveUp({ record, from, to, about = {} }: {
  record: string;
  from: LevelName;
  to: LevelName;
  /** What a level means here, where it differs. */
  about?: Partial<Record<LevelName, string>>;
}) {
  const counted = /(\d+) of (\d+) times/.exec(record);
  return (
    <div className="home-levels">
      {record !== '' && (counted === null ? <p>{record}</p>
        : <div className="home-levels__record" title={record}><span className="home-levels__count">{counted[1]}/{counted[2]}</span><span>{record}</span></div>)}
      <div className="home-levels__steps" role="list" aria-label="Levels">
        {LEVELS.map(level => (
          <div key={level.name} role="listitem" className={level.name === to ? 'is-next' : undefined} aria-current={level.name === from ? 'step' : undefined}>
            <span className="home-levels__name">{level.name}{level.name === from ? <small>Now</small> : level.name === to ? <Check size={16} aria-hidden="true" /> : null}</span>
            <span className="home-levels__about">{about[level.name] ?? level.about}</span>
          </div>
        ))}
      </div>
    </div>
  );
}
