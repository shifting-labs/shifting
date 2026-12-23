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
import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { Check, CircleCheck, CircleQuestionMark, Loader, TriangleAlert, type LucideIcon } from 'lucide-react';
import { WaitingEdge, beyondAsk, headWords, type DecisionAsk } from '../home/HomeCard';
import { HoldContext, actingOf, holdOver, useHoldScope, useHolds, type Held, type HoldScope } from '../home/hold';
import type { AppNotice } from '../notices/contracts';
import { useNow } from '../useNow';
import { inDecision } from './results';
import '../css/small-card.css';

type Shared = ReturnType<typeof useHolds> & {
  /** The notice whose question the details beside My work show. */
  beside: string | null;
  setBeside: (id: string | null) => void;
};

const SmallCardsContext = createContext<Shared | null>(null);

/** What every small card of the window shares. It outlives them, so an answer still goes out when its card closes before Undo runs out. */
export function SmallCards({ children }: { children: ReactNode }) {
  const holds = useHolds();
  const [beside, setBeside] = useState<string | null>(null);
  return <SmallCardsContext.Provider value={{ ...holds, beside, setBeside }}>{children}</SmallCardsContext.Provider>;
}

function useSmallCards(): Shared {
  const shared = useContext(SmallCardsContext);
  if (shared === null) throw new Error('A small card needs SmallCards around it');
  return shared;
}

/** A notice's own action, until it no longer says where the notice stands. */
const heldFor = (holds: readonly Held[], { id, occurredAt }: AppNotice): Held | undefined => holds.find(each => each.key === id && !holdOver(each, occurredAt));

/** Draws a notice's card small. What the user clicks on it waits five seconds with Undo, as on Home. */
export function SmallCard({ notice, place, children }: { notice: AppNotice; place: 'panel' | 'corner'; children: ReactNode }) {
  const { holds, hold, undo } = useSmallCards();
  const held = heldFor(holds, notice);
  const now = useNow(held?.phase === 'held');
  // The notice goes with the next read, and until then it must not ask again.
  if (held?.phase === 'done') return <div className="small-card" role="status"><p className="small-card__line"><Check aria-hidden="true" />{held.done}</p></div>;
  const acting = held === undefined || held.phase === 'failed' ? undefined : actingOf(held, now, undo);
  const scope: HoldScope = {
    small: place, acting, fyi: !inDecision(notice), failed: held?.phase === 'failed' ? held.error ?? undefined : undefined,
    clear: () => void window.bridge.removeAppNotice(notice.id, true),
    hold: (words, run, subject) => { if (acting === undefined) hold(notice.id, words, { verdict: notice.title, itemKey: notice.id, by: '', ...subject }, run); },
  };
  return <HoldContext.Provider value={scope}>{children}</HoldContext.Provider>;
}

/** Says that the details show this notice's question, so the task's own card sends the user there instead of asking twice. */
export function useShownBeside(id: string | null): void {
  const { setBeside } = useSmallCards();
  useEffect(() => { setBeside(id); return () => setBeside(null); }, [id, setBeside]);
}

/** A task's question on its own card, unless the details beside My work already ask it. */
export function UnlessBeside({ notice, onAnswer, children }: { notice: AppNotice; onAnswer: () => void; children: ReactNode }) {
  const { holds, beside } = useSmallCards();
  if (beside !== notice.id) return <>{children}</>;
  const answered = heldFor(holds, notice);
  return <p className="small-card__line small-card__beside">
    <CircleQuestionMark className="is-needs" aria-hidden="true" />
    {answered === undefined || answered.phase === 'failed'
      ? <><span>Its question is open in the details</span><button type="button" className="slate-tl-link small-card__end" onClick={() => { onAnswer(); focusAnswer(); }}>Answer it</button></>
      : <span>You answered it in the details</span>}
  </p>;
}

/** Puts the caret in the details' answer, or on its button where nothing is written. */
export const focusAnswer = (): void => document.querySelector<HTMLElement>('.mw-agent :is(textarea, .assistant-button.is-primary)')?.focus();

/**
 * One question, approval or result, small: who it is from and since when, what it asks and why, what stands behind it, then the answer.
 * While the answer waits or runs, only that shows, with Undo.
 */
export function SmallAsk({ id, icon: Icon, tone, who, action, side, text, needs = '', body, waits, answered, actions, children }: {
  id?: string;
  icon: LucideIcon;
  tone: DecisionAsk['tone'];
  who?: string;
  action: ReactNode;
  /** When it asked, or how long it still waits. */
  side: ReactNode;
  text: string;
  needs?: string;
  body?: ReactNode;
  waits: boolean;
  answered?: { answer: string; own: boolean };
  actions?: ReactNode;
  children?: ReactNode;
}) {
  const { acting, failed } = useHoldScope() ?? {};
  const undo = acting?.left != null && <button type="button" className="slate-tl-link small-card__end" title="Take it back before anything happens" onClick={acting.onUndo}>Undo · {acting.left}s</button>;
  const spinner = <span className="slate-spin"><Loader aria-hidden="true" /></span>;
  if (acting !== undefined && answered !== undefined) {
    return (
      <section className="small-card" data-card={id}>
        <div className="small-card__line"><CircleCheck className="is-good" aria-hidden="true" /><span><span className="small-card__who">You</span> {answered.own ? 'answered in your own words' : 'decided'}</span>{undo}</div>
        <div className="small-card__words"><p>{headWords(text)}</p><p>{answered.answer}</p></div>
        <div className="small-card__line" role="status">{spinner}<span>{acting.left === null ? `Sending it to ${who}` : `${who} gets your answer in ${acting.left}s`}</span></div>
      </section>
    );
  }
  const why = beyondAsk(text, needs);
  return (
    // Before the field, whose own Enter does nothing while it is empty.
    <section className="small-card" data-card={id} onKeyDownCapture={event => {
      if (!event.metaKey || event.key !== 'Enter') return;
      event.preventDefault();
      event.stopPropagation();
      event.currentTarget.querySelector<HTMLButtonElement>('.assistant-button.is-primary:not(:disabled)')?.click();
    }}>
      {waits && <WaitingEdge />}
      <div className="small-card__line"><Icon className={`is-${tone}`} aria-hidden="true" /><span>{who !== undefined && <span className="small-card__who">{who} </span>}{action}</span><span className="small-card__end">{side}</span></div>
      <div className="small-card__words"><p>{headWords(text)}</p>{why !== '' && <p className="small-card__why">{headWords(why)}</p>}</div>
      {body}
      {failed !== undefined && <p className="small-card__fail" role="alert"><TriangleAlert aria-hidden="true" /><span>{failed}</span></p>}
      {acting === undefined ? <>{children}{actions}</> : <div className="small-card__line" role="status">{spinner}<span>{acting.label}</span>{undo}</div>}
    </section>
  );
}
