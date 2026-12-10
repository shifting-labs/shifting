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
import { useEffect, useId, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { Check, ChevronLeft, ChevronRight, LoaderCircle, Lock, Sparkles } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { CommentExcerpt } from '../pulls/CodeExcerpt';
import MarkdownBody, { type SuggestionBase } from '../pulls/MarkdownBody';
import type { CommentDiff } from '../pulls/commentDiff';
import type { CommentWordChoice } from '../types';
import { CardThread, type Answerer, type ThreadMessage } from './askInCard';
import { CardHead, type CardKind } from './HomeCard';
import { YOU, whoseWords, type CommentWords } from './commentWords';
import { showCommentIn } from './askTarget';

/** What an open comment shows besides its words: one at a time, so its words always have room. */
export type CommentDetail = 'code' | 'evidence' | null;

/**
 * An open comment in the window. What can be posted is on the left, and only its buttons post it. The private talk is on the right, and
 * nothing in it is ever posted. Talking never hides or changes the words on the left.
 */
export function CommentDesk({ kind, pager, source, tip, onOpen, include, back, words, talk, footer, inline = false }: {
  kind: CardKind;
  /** Which comment of how many, with the way to the others. */
  pager?: ReactNode;
  source: ReactNode;
  tip: string;
  onOpen: () => void;
  /** Whether it goes out with the user's review. */
  include?: ReactNode;
  back: { label: string; onBack: () => void };
  words: ReactNode;
  talk: ReactNode;
  footer: ReactNode;
  /** Open under its comment in a card, which already shows what it is and its code: no header of its own, and Close at its end. */
  inline?: boolean;
}) {
  const backButton = <Button variant="ghost" size="sm" type="button" className="ask-back" title={`${back.label} (Esc)`} onClick={back.onBack}>{back.label}</Button>;
  return (
    <article className={`comment-desk${inline ? ' is-inline' : ''}`} aria-label={kind.label}>
      {!inline && <CardHead kind={kind} lead={pager} source={source} tip={tip} onOpen={onOpen} meta={<>{include}{backButton}</>} />}
      <div className="comment-desk__sides">
        <section className="comment-desk__words" aria-label="Words that can be posted">{words}</section>
        <section className="comment-desk__talk" aria-label="Private talk">{talk}</section>
      </div>
      <footer className="comment-desk__foot">{footer}{inline && backButton}</footer>
    </article>
  );
}

/** Where an open comment shows: right under it, in the card, which grows to hold it. */
export function DeskSlot() {
  return <div className="home-desk" ref={showCommentIn} />;
}

/** Where the comment is, with its code or its evidence folded behind a word. */
export function CommentPlace({ diff, level, onOpen, detail, evidence, onDetail }: {
  /** Null when it is about the whole change. */
  diff: CommentDiff | null;
  level?: ReactNode;
  onOpen?: () => void;
  detail: CommentDetail;
  evidence?: ReactNode;
  onDetail: (next: CommentDetail) => void;
}) {
  const path = diff?.path ?? undefined;
  const file = path?.slice(path.lastIndexOf('/') + 1);
  const toggle = (which: 'code' | 'evidence', label: string, title?: string) => (
    <button type="button" className="comment-desk__toggle" aria-expanded={detail === which} title={title} onClick={() => onDetail(detail === which ? null : which)}>{label}</button>
  );
  return <>
    <div className="comment-desk__place">
      {file !== undefined && (onOpen === undefined ? <code title={path}>{file}</code>
        : <button type="button" className="comment-desk__file" title={`${path ?? ''} · View in Changes`} onClick={onOpen}><code>{file}</code></button>)}
      <span className="comment-desk__range">{diff?.range ?? 'Whole change'}</span>
      {level}
      <span className="comment-desk__toggles">
        {evidence !== undefined && toggle('evidence', detail === 'evidence' ? 'Hide evidence' : 'Evidence', 'How the reviewer got here and what it read. Never posted.')}
        {diff !== null && toggle('code', detail === 'code' ? 'Hide code' : 'Show code')}
      </span>
    </div>
    {detail === 'evidence' && evidence !== undefined && <div className="comment-desk__evidence" role="group" aria-label="Evidence, never posted" tabIndex={0}>{evidence}</div>}
    {detail === 'code' && diff !== null && <CommentExcerpt diff={diff} />}
  </>;
}

/** The only words that can be posted, whose they are, and every other wording of them. They show as they post until the user writes. */
export function WordsBox({ label, words, locked, why, repository, suggestion, onWrite, onTurn, children }: {
  label: string;
  words: CommentWords;
  locked: boolean;
  /** Why it cannot be changed now. */
  why?: string;
  repository?: string;
  /** The lines a suggestion in the words would replace. */
  suggestion?: SuggestionBase;
  onWrite: (text: string) => void;
  onTurn: (at: number) => void;
  children?: ReactNode;
}) {
  const id = useId();
  const box = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const [writing, setWriting] = useState(false);
  const { versions, at } = words;
  const { by, text } = versions[at];
  const pressed = useRef(false);
  const shown = !writing && text.trim() !== '';
  // A click that takes the focus from the words lands before they change height under it.
  useEffect(() => {
    if (!writing) return;
    const down = () => { pressed.current = true; };
    const up = () => {
      pressed.current = false;
      window.setTimeout(() => { if (!box.current?.contains(document.activeElement)) setWriting(false); });
    };
    window.addEventListener('pointerdown', down, true);
    window.addEventListener('pointerup', up, true);
    return () => {
      window.removeEventListener('pointerdown', down, true);
      window.removeEventListener('pointerup', up, true);
    };
  }, [writing]);
  return (
    <div ref={box} className="comment-words" title={why}
      onBlur={event => { if (!pressed.current && !event.currentTarget.contains(event.relatedTarget)) setWriting(false); }}>
      <label htmlFor={id}>
        <span className="comment-words__label">{label}</span>
        <span className={by === YOU ? undefined : 'is-ai'}>{by !== YOU && <Sparkles size={14} aria-hidden="true" />}{whoseWords(by)}</span>
      </label>
      <textarea ref={input} id={id} className={shown ? 'is-behind' : undefined} value={text} rows={1} disabled={locked} onFocus={() => setWriting(true)}
        onChange={event => onWrite(event.target.value)} />
      {shown && (
        <div className="comment-words__shown" onClick={event => { if (event.target instanceof Element && event.target.closest('a, button, summary') === null) input.current?.focus(); }}>
          <MarkdownBody body={text} repository={repository} suggestion={suggestion} />
        </div>
      )}
      {(children !== undefined || versions.length > 1 && !locked) && (
        <div className="comment-words__row">
          {children}
          <span className="upfront__spacer" />
          {versions.length > 1 && !locked && <>
            <IconButton label="Earlier words" title="Earlier words" disabled={at === 0} onClick={() => onTurn(at - 1)}><ChevronLeft size={16} aria-hidden="true" /></IconButton>
            <span className="comment-words__count" title="Every version of these words is kept">{at + 1}/{versions.length}</span>
            <IconButton label="Later words" title="Later words" disabled={at === versions.length - 1} onClick={() => onTurn(at + 1)}><ChevronRight size={16} aria-hidden="true" /></IconButton>
          </>}
        </div>
      )}
    </div>
  );
}

const STYLES = {
  LIKE_YOU: { tag: 'Like you', tip: 'Based on review comments you typed yourself in this repository' },
  SHORTER: { tag: 'Shorter', tip: 'Puts these words in the box. Nothing is posted.' },
  CLEARER: { tag: 'Clearer', tip: 'Puts these words in the box. Nothing is posted.' },
} as const;

/**
 * Better words for what is in the box. They are offered beside it, and only picking one changes it. What arrives for words the user has
 * changed since is left out.
 */
export function useBetterWords({ text, locked, load, onPick }: {
  text: string;
  locked: boolean;
  load: (text: string) => Promise<CommentWordChoice[]>;
  onPick: (words: string) => void;
}): { button: ReactNode; choices: ReactNode; choosing: boolean; close: () => void } {
  const [asked, setAsked] = useState<{ text: string; choices: CommentWordChoice[] | null; error: string | null } | null>(null);
  const request = useRef(0);
  const list = useRef<HTMLDivElement>(null);
  const now = locked || asked?.text !== text ? null : asked;
  const choosing = now !== null && now.choices !== null;
  const working = now !== null && now.choices === null && now.error === null;
  useEffect(() => { if (choosing) list.current?.scrollIntoView({ block: 'nearest' }); }, [choosing]);
  const close = () => {
    request.current += 1;
    setAsked(null);
  };
  const ask = () => {
    const mine = ++request.current;
    const answer = (choices: CommentWordChoice[] | null, error: string | null) => { if (request.current === mine) setAsked({ text, choices, error }); };
    answer(null, null);
    void load(text).then(choices => answer(choices, null), (cause: unknown) => answer(null, errorMessage(cause)));
  };
  return {
    choosing,
    close,
    button: (
      <Button variant="ghost" size="sm" type="button" aria-expanded={choosing} disabled={locked || working || text.trim() === ''}
        title="Other ways to say it, one of them the way you write here. Nothing is posted." onClick={choosing ? close : ask}>
        {working ? <LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" /> : <Sparkles size={14} aria-hidden="true" />}
        {choosing ? 'Keep mine' : working ? 'Finding words' : 'Better words'}
      </Button>
    ),
    choices: choosing ? (
      <div ref={list} className="comment-choices" role="group" aria-label="Better words">
        {now.choices?.map(({ style, text: words }) => (
          <button key={style} type="button" title={STYLES[style].tip} onClick={() => { close(); onPick(words); }}>
            <span className="comment-choices__text">{words}</span><span className="comment-choices__tag">{STYLES[style].tag}</span>
          </button>
        ))}
      </div>
    ) : now !== null && now.error !== null ? <p className="comment-desk__error" role="alert">{now.error}</p> : null,
  };
}

/** Puts the caret in the words of the open comment. */
export function focusWords(): void {
  window.setTimeout(() => document.querySelector<HTMLTextAreaElement>('.comment-desk .comment-words textarea')?.focus());
}

/** Private talk about the comment, or what to ask first. */
export function PrivateTalk({ tip, with: agent, messages, waiting, starters, disabled, note, use, onAsk }: {
  tip: string;
  with: Answerer;
  messages: ThreadMessage[];
  waiting: Answerer | null;
  starters: readonly string[];
  disabled: boolean;
  note?: ReactNode;
  use: ComponentProps<typeof CardThread>['use'];
  onAsk: (question: string) => void;
}) {
  return <>
    <div className="comment-desk__private" title={tip}><Lock size={16} aria-hidden="true" /><span>Private talk</span><span className="comment-desk__never">Never posted</span></div>
    {messages.length === 0 && waiting === null ? (
      <div className="comment-desk__starters">
        {starters.map(question => <button key={question} type="button" disabled={disabled} onClick={() => onAsk(question)}>{question}</button>)}
      </div>
    ) : <CardThread messages={messages} waiting={waiting} only={agent} label="Private talk" use={use} />}
    {note !== undefined && <div className="comment-desk__note" role="status">{note}</div>}
  </>;
}

/** A box to tick: whether a comment goes out with the user's review. */
export function ReviewTick({ on, disabled, title, label, onToggle, children }: {
  on: boolean;
  disabled: boolean;
  title: string;
  /** Its name where no words show. */
  label?: string;
  onToggle: () => void;
  children?: ReactNode;
}) {
  return (
    <Button variant="ghost" size={children === undefined ? 'icon-sm' : 'sm'} type="button" className="review-tick" aria-pressed={on} aria-label={label} disabled={disabled} title={title}
      onClick={onToggle}>
      <span className="review-tick__box" aria-hidden="true">{on && <Check size={12} />}</span>{children}
    </Button>
  );
}
