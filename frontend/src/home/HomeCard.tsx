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
import type { ComponentProps, CSSProperties, ReactNode } from 'react';
import { Check, CircleAlert, CircleCheck, CircleQuestionMark, CircleX, CornerDownRight, FolderPen, GitCommitHorizontal, Loader, MessageCircleQuestion, MessageSquareText,
  RotateCcw, Sparkle, TriangleAlert, type LucideIcon } from 'lucide-react';
import { ActivityTimeline, Button, Choice, ChoiceGroup, DecisionRequest, QuestionContext, TimelineDecision, TimelineItem, type ContextLogLine } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { stepTime } from './today';
import Avatar from '../Avatar';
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

/** How long the agent has waited for the user, as its line says it: "waiting 4 min", then "waiting 51 h". */
export function waited(at: string, now: number): string | undefined {
  const minutes = Math.floor((now - Date.parse(at)) / 60_000);
  if (!Number.isFinite(minutes) || minutes < 0) return undefined;
  return `waiting ${minutes < 60 ? `${Math.max(minutes, 1)} min` : `${Math.floor(minutes / 60)} h`}`;
}

/** When an event happened, as its sentence says it: "3 days ago", "yesterday", "just now". */
export function eventTime(at: string): string {
  const text = relativeTime(at, { style: 'long' });
  return text === 'now' ? 'just now' : text;
}

/**
 * What waits on the user, as Slate's DecisionRequest under an amber node: what the task did just before, its last words and what others did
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
      <TimelineItem icon={<Loader className="slate-spin" />} tone="running" actor={now.who}
        action={answered.left === null ? 'is working on your answer' : `gets your answer in ${answered.left}s`} />
    </>;
  }
  const context = <QuestionContext askedAt={now.at} log={log} since={since}
    last={now.last === null ? undefined : { text: now.last, time: stepTime(now.at), dateTime: now.at }} />;
  const wait = waited(now.at, clock);
  return (
    <TimelineItem current tone="needs" icon={<CircleQuestionMark />} actor={now.who} action="needs your decision" time={eventTime(now.at)} dateTime={now.at}
      aside={wait !== undefined && <span className="decision-waiting">{wait}</span>}>
      <DecisionRequest context={context}>{now.body}</DecisionRequest>
    </TimelineItem>
  );
}

/**
 * A decision's activity under its heading, as Slate's ActivityTimeline: the first events, the middle folded, as many of the latest as
 * fit with the question on screen, then what it waits on.
 */
export function ActivitySection({ meta, notes, pinned, refit, children }: { meta?: string; notes?: ReactNode; pinned: ReactNode; refit?: unknown; children?: ReactNode }) {
  return (
    <section className="decision-activity" aria-label="Activity">
      <div className="decision-activity__head"><h3>Activity</h3>{meta !== undefined && <span>{meta}</span>}</div>
      {notes}
      <ActivityTimeline className="decision-timeline" aria-label="Activity, oldest first" fitRoot=".assistant-card" refitKey={refit} pinned={pinned}>
        {children}
      </ActivityTimeline>
    </section>
  );
}

/** Words an agent wrote about the change, named as such. */
export function AiSummary({ children }: { children: ReactNode }) {
  return <div className="home-summary"><span className="home-summary__label">AI summary</span><p>{children}</p></div>;
}

/** Asks about one line of a card: the composer shows the line over the words. */
export function AskLine({ label, onAsk }: { label: string; onAsk: () => void }) {
  return (
    <Button variant="ghost" size="icon-sm" type="button" className="ask-line" aria-label={label} title={label} onClick={onAsk}>
      <MessageCircleQuestion size={16} aria-hidden="true" />
    </Button>
  );
}

/** What a person said, as a bubble beside their picture, under who said it and where. */
export function Quote({ login, avatarUrl, where, range = null, text, onAsk }: {
  login: string;
  avatarUrl?: string | null;
  where: string | null;
  /** The lines they are about, when their diff says. */
  range?: string | null;
  text: string;
  /** Asks about these words. */
  onAsk?: (line: string) => void;
}) {
  return (
    <div className="home-quote">
      <Avatar login={login} avatarUrl={avatarUrl ?? null} size={24} />
      <div className="home-quote__said">
        <span className="home-quote__who" title={where === null ? login : `${login} on ${where}${range === null ? '' : `, ${range}`}`}>
          {where === null ? login : <>
            <span>{`${login} on `}</span><code>{where.slice(where.lastIndexOf('/') + 1)}</code>{range !== null && <span>{`, ${range}`}</span>}
          </>}
        </span>
        <p className="home-quote__text">{text}</p>
      </div>
      {onAsk !== undefined && <AskLine label="Ask about this comment" onAsk={() => onAsk(`${login}: ${text}`)} />}
    </div>
  );
}

const leftText = (left: number): string => {
  const seconds = Math.ceil(left / 1000);
  return left <= 0 ? '0:00' : seconds >= 3600 ? `${Math.ceil(seconds / 60)}m` : `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
};

/** How much of the wait for an answer is left, 0 to 1; null when the times do not make a wait. */
export function waitLeft(since: string, expiresAt: string, now: number): number | null {
  const whole = Date.parse(expiresAt) - Date.parse(since);
  return Number.isFinite(whole) && whole > 0 ? Math.max(0, Math.min(1, (Date.parse(expiresAt) - now) / whole)) : null;
}

/** The time left to answer, as a ring that empties from when the agent asked. */
export function DeadlineRing({ since, expiresAt }: { since: string; expiresAt: string }) {
  const now = useNow(true);
  const share = waitLeft(since, expiresAt, now);
  if (share === null) return null;
  const left = Date.parse(expiresAt) - now;
  return (
    <div className={`home-ring${left < 120_000 ? ' is-urgent' : ''}`} role="timer" title="The agent stops waiting when the time is up" style={{ '--left': share } as CSSProperties}>
      <svg viewBox="0 0 136 136" aria-hidden="true"><circle cx="68" cy="68" r="62" pathLength="1" /><circle className="home-ring__left" cx="68" cy="68" r="62" pathLength="1" /></svg>
      <span className="home-ring__text"><span className="home-ring__time">{leftText(left)}</span><span>{left <= 0 ? 'expired' : 'left'}</span></span>
    </div>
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

/** The newest commits, then the checks that fail on them; either side alone takes the whole row. */
export function CommitsAndChecks({ commits, checks, onAsk }: {
  commits: readonly { sha: string; message: string }[];
  checks: readonly string[];
  /** Asks about a failed check. */
  onAsk?: (line: string) => void;
}) {
  if (commits.length === 0 && checks.length === 0) return null;
  return (
    <div className="home-ci">
      {commits.length > 0 && (
        <div className="home-ci__box">
          <span className="home-ci__label">Newest commits</span>
          {commits.slice(0, 3).map(commit => (
            <span key={commit.sha} className="home-ci__commit" title={`${commit.sha.slice(0, 7)} ${commit.message}`}><GitCommitHorizontal size={14} aria-hidden="true" />
              <code>{commit.sha.slice(0, 7)}</code><span>{commit.message}</span></span>
          ))}
        </div>
      )}
      {checks.length > 0 && (
        <div className="home-ci__box is-failed">
          <span className="home-ci__label">Failed checks</span>
          {checks.map(check => <span key={check} className="home-ci__check" title={check}><CircleX size={16} aria-hidden="true" /><span>{check}</span>
            {onAsk !== undefined && <AskLine label={`Ask about ${check}`} onAsk={() => onAsk(`Failed check: ${check}`)} />}</span>)}
        </div>
      )}
    </div>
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
