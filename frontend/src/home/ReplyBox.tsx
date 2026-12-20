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
import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ChevronLeft, ChevronRight, LoaderCircle, Sparkle } from 'lucide-react';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import MarkdownEditor from '../pulls/MarkdownEditor';
import type { AgendaTargetDto, CommentWordChoice } from '../types';
import { AI_DRAFT, YOU, pickedWording, whoseWords, withWording, type CommentWords } from './commentWords';

/**
 * A reply that posts to the pull request or issue a card is about, in the comment box every page has. Every wording of it is kept, and it
 * says whose they are until the user changes them.
 */
export function ReplyBox({ label, placeholder, target: { repo, number, workspaceId }, words, onWords, busy = false, inputRef, onSubmit, children }: {
  label: string;
  placeholder: string;
  target: AgendaTargetDto;
  words: CommentWords;
  onWords: (next: CommentWords) => void;
  busy?: boolean;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  onSubmit: () => void;
  children?: ReactNode;
}) {
  const { versions, at } = words;
  const { by, text } = versions[at];
  const whose = whoseWords(by);
  const better = useBetterWords({ text, locked: busy,
    load: current => repo === null || number === null ? Promise.resolve([]) : window.bridge.commentWords(current, repo, number, workspaceId ?? undefined),
    onPick: next => { onWords(pickedWording(words, { by: AI_DRAFT, text: next }, null)); caretAtEnd(inputRef); } });
  return (
    <MarkdownEditor value={text} onChange={next => onWords(withWording(words, { by: YOU, text: next }, null))} repository={repo ?? undefined} textareaRef={inputRef}
      ariaLabel={label} placeholder={placeholder} busy={busy} onSubmit={() => { if (text.trim() !== '') onSubmit(); }}
      betterWords={<>
        {better.button}
        {(whose !== null || versions.length > 1) && <span className="comment-box__versions">
          {whose !== null && <span className="comment-box__whose" title="Not posted until you send it"><Sparkle size={14} aria-hidden="true" />{whose}</span>}
          {versions.length > 1 && <>
            <IconButton label="Earlier words" disabled={busy || at === 0} onClick={() => onWords({ ...words, at: at - 1 })}><ChevronLeft size={16} aria-hidden="true" /></IconButton>
            <span className="comment-box__count" title="Every version of these words is kept">{at + 1} of {versions.length}</span>
            <IconButton label="Later words" disabled={busy || at === versions.length - 1} onClick={() => onWords({ ...words, at: at + 1 })}><ChevronRight size={16} aria-hidden="true" /></IconButton>
          </>}
        </span>}
        {better.choices}
      </>}>
      {children}
    </MarkdownEditor>
  );
}

/** Puts the caret after the words of a box that is about to show them. */
export function caretAtEnd(box: RefObject<HTMLTextAreaElement | null>): void {
  window.setTimeout(() => {
    const { current } = box;
    current?.focus();
    current?.setSelectionRange(current.value.length, current.value.length);
  });
}

const STYLES = {
  LIKE_YOU: { tag: 'Like you', tip: 'Based on review comments you typed yourself in this repository' },
  SHORTER: { tag: 'Shorter', tip: 'Puts these words in the box. Nothing is posted.' },
  CLEARER: { tag: 'Clearer', tip: 'Puts these words in the box. Nothing is posted.' },
} as const;

/**
 * Better words for what is in the box. They are offered under it, and only picking one changes it. What arrives for words the user has
 * changed since is left out.
 */
function useBetterWords({ text, locked, load, onPick }: {
  text: string;
  locked: boolean;
  load: (text: string) => Promise<CommentWordChoice[]>;
  onPick: (words: string) => void;
}): { button: ReactNode; choices: ReactNode } {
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
    button: (
      <button type="button" className="agt-compose__chip pr-better-words" aria-expanded={choosing} disabled={locked || working || text.trim() === ''}
        title="Other ways to say it, one of them the way you write here. Nothing is posted." onClick={choosing ? close : ask}>
        {working ? <LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" /> : <Sparkle size={14} aria-hidden="true" />}
        {choosing ? 'Keep mine' : working ? 'Finding words' : 'Better words'}
      </button>
    ),
    choices: choosing ? (
      <div ref={list} className="comment-choices" role="group" aria-label="Better words">
        {now.choices?.map(({ style, text: words }) => (
          <button key={style} type="button" title={STYLES[style].tip} onClick={() => { close(); onPick(words); }}>
            <span className="comment-choices__text">{words}</span><span className="comment-choices__tag">{STYLES[style].tag}</span>
          </button>
        ))}
      </div>
    ) : now !== null && now.error !== null ? <p className="comment-choices__error" role="alert">{now.error}</p> : null,
  };
}
