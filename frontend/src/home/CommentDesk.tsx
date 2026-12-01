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
import { useId, type ReactNode } from 'react';
import { Check, ChevronLeft, ChevronRight, Lock, Sparkles } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { IconButton } from '../cards/Card';
import { CommentExcerpt } from '../pulls/CodeExcerpt';
import type { CommentDiff } from '../pulls/commentDiff';
import { CardThread, type Answerer, type ThreadMessage } from './askInCard';
import { CardHead, type CardKind } from './HomeCard';
import { YOU, type CommentWords } from './commentWords';

/** What an open comment shows besides its words: one at a time, so its words always have room. */
export type CommentDetail = 'code' | 'evidence' | null;

/**
 * An open comment in the window. What can be posted is on the left, and only its buttons post it. The private talk is on the right, and
 * nothing in it is ever posted. Talking never hides or changes the words on the left.
 */
export function CommentDesk({ kind, pager, source, tip, onOpen, include, back, words, talk, footer }: {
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
}) {
  return (
    <article className="comment-desk" aria-label={kind.label}>
      <CardHead kind={kind} lead={pager} source={source} tip={tip} onOpen={onOpen} meta={<>
        {include}
        <Button variant="ghost" size="sm" type="button" className="ask-back" title={`${back.label} (Esc)`} onClick={back.onBack}>{back.label}</Button>
      </>} />
      <div className="comment-desk__sides">
        <section className="comment-desk__words" aria-label="Words that can be posted">{words}</section>
        <section className="comment-desk__talk" aria-label="Private talk">{talk}</section>
      </div>
      <footer className="comment-desk__foot">{footer}</footer>
    </article>
  );
}

/** Where the comment is, with its code or its evidence folded behind a word. */
export function CommentPlace({ diff, whole, level, onOpen, detail, evidence, onDetail }: {
  /** Null when it is about no lines. */
  diff: CommentDiff | null;
  /** What it is about then. */
  whole: string;
  level?: ReactNode;
  onOpen?: () => void;
  detail: CommentDetail;
  evidence?: ReactNode;
  onDetail: (next: CommentDetail) => void;
}) {
  const file = diff?.path?.slice(diff.path.lastIndexOf('/') + 1);
  const toggle = (which: 'code' | 'evidence', label: string, title?: string) => (
    <button type="button" className="comment-desk__toggle" aria-expanded={detail === which} title={title} onClick={() => onDetail(detail === which ? null : which)}>{label}</button>
  );
  return <>
    <div className="comment-desk__place">
      {file !== undefined && (onOpen === undefined ? <code title={diff?.path ?? undefined}>{file}</code>
        : <button type="button" className="comment-desk__file" title={`${diff?.path ?? ''} · View in Changes`} onClick={onOpen}><code>{file}</code></button>)}
      <span className="comment-desk__range">{diff?.range ?? whole}</span>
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

/** The only words that can be posted, whose they are, and every other wording of them. */
export function WordsBox({ label, words, locked, why, onWrite, onTurn, children }: {
  label: string;
  words: CommentWords;
  locked: boolean;
  /** Why it cannot be changed now. */
  why?: string;
  onWrite: (text: string) => void;
  onTurn: (at: number) => void;
  children?: ReactNode;
}) {
  const id = useId();
  const { versions, at } = words;
  const { by, text } = versions[at];
  return (
    <div className="comment-words" title={why}>
      <label htmlFor={id}>
        <span className="comment-words__label">{label}</span>
        <span className={by === YOU ? undefined : 'is-ai'}>{by !== YOU && <Sparkles size={14} aria-hidden="true" />}{by === YOU ? 'Your words' : `${by}’s words`}</span>
      </label>
      <textarea id={id} value={text} rows={1} disabled={locked} onChange={event => onWrite(event.target.value)} />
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

/** Private talk about the comment, or what to ask first. */
export function PrivateTalk({ tip, with: agent, messages, waiting, starters, disabled, note, onAsk }: {
  tip: string;
  with: Answerer;
  messages: ThreadMessage[];
  waiting: Answerer | null;
  starters: readonly string[];
  disabled: boolean;
  note?: string;
  onAsk: (question: string) => void;
}) {
  return <>
    <div className="comment-desk__private" title={tip}><Lock size={16} aria-hidden="true" /><span>Private talk</span><span className="comment-desk__never">Never posted</span></div>
    {messages.length === 0 && waiting === null ? (
      <div className="comment-desk__starters">
        {starters.map(question => <button key={question} type="button" disabled={disabled} onClick={() => onAsk(question)}>{question}</button>)}
      </div>
    ) : <CardThread messages={messages} waiting={waiting} only={agent} label="Private talk" />}
    {note !== undefined && <p className="comment-desk__note" role="status">{note}</p>}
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
      <span className="review-tick__box" aria-hidden="true">{on && <Check size={12} strokeWidth={3} />}</span>{children}
    </Button>
  );
}
