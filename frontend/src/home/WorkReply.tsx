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
import { useState, type ReactNode, type RefObject } from 'react';
import { Sparkle } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { renderMarkdown } from '../agents/markdown';
import { errorMessage } from '../errorMessage';
import type { AgendaTargetDto } from '../types';
import { AI_DRAFT, YOU, dropWords, keepWords, pickedWording, useCommentWords } from './commentWords';
import { ReplyBox, caretAtEnd } from './ReplyBox';

/** What someone wrote, with who and when over it. `children` stand after those, such as the line it is about. */
export function Said({ who, avatarUrl, at, text, repo, on = false, children }: {
  who: string;
  avatarUrl: string | null;
  at: string | null;
  text: string;
  repo: string;
  on?: boolean;
  children?: ReactNode;
}) {
  return (
    <article className={`mw-ask${on ? ' is-on' : ''}`}>
      <Avatar login={who} avatarUrl={avatarUrl} size={24} />
      <div>
        <div className="mw-ask__head"><span>{who}</span><time dateTime={at ?? undefined}>{relativeTime(at, { suffix: false })}</time>{children}</div>
        <div className="mw-ask__text">{renderMarkdown(text, repo)}</div>
      </div>
    </article>
  );
}

/** The box beside the list that posts the user's words, and keeps them until they are sent. */
export function WorkReply({ id, label, placeholder, submit, target, place, viewer, draft = null, inputRef, post }: {
  /** What the words answer: they are kept under it, so they can never be sent anywhere else. */
  id: string;
  label: string;
  placeholder: string;
  /** What the button that posts them says. */
  submit: string;
  target: AgendaTargetDto;
  /** Where they are posted, as "Posts on … as …" says it. */
  place: string;
  viewer: string | null;
  /** The reply Shifting drafted, which goes in the box when asked for. */
  draft?: string | null;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  post: (text: string) => Promise<void>;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const words = useCommentWords(id, { by: YOU, text: '' }, null);
  const text = words.versions[words.at].text.trim();
  const send = async () => {
    if (text === '' || busy) return;
    setBusy(true);
    setError(null);
    try {
      await post(text);
      dropWords(id);
    }
    catch (cause) { setError(errorMessage(cause)); }
    finally { setBusy(false); }
  };
  return <>
    <ReplyBox label={label} placeholder={placeholder} target={target} words={words} busy={busy} inputRef={inputRef} onWords={next => keepWords(id, next)} onSubmit={() => { void send(); }}>
      {viewer !== null && <span className="mw-posts mw-cut">Posts on {place} as {viewer}</span>}
      {draft !== null && <Button variant="ghost" size="sm" type="button" disabled={busy} title="Puts the reply Shifting drafted in the box. Nothing is posted."
        onClick={() => { keepWords(id, pickedWording(words, { by: AI_DRAFT, text: draft }, null)); caretAtEnd(inputRef); }}><Sparkle aria-hidden="true" />Draft reply</Button>}
      <Button size="sm" type="button" disabled={text === '' || busy} aria-busy={busy || undefined} onClick={() => { void send(); }}>{busy ? 'Sending…' : submit}</Button>
    </ReplyBox>
    {error !== null && <p className="mw-error" role="alert">{error}</p>}
  </>;
}
