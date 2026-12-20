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
import type { ReactNode } from 'react';
import { ChevronDown, ChevronRight, Lock } from 'lucide-react';
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { plainLine } from '../agents/markdown';
import { IconButton } from '../cards/Card';
import { CardThread, askedWords, type Answerer, type ThreadMessage, type UseWords } from './askInCard';

/** A private talk in a card: one line with its newest words when folded, or every message. It stays open without `onOpen`. */
export function PrivateTalk({ name, tip, messages, waiting = null, only, use, open = true, onOpen, children }: {
  name: string;
  /** Who sees it. */
  tip: string;
  messages: ThreadMessage[];
  waiting?: Answerer | null;
  /** Who answers, unless a message says which agent did. */
  only: Answerer;
  use?: UseWords;
  open?: boolean;
  onOpen?: (open: boolean) => void;
  children?: ReactNode;
}) {
  const last = messages.at(-1);
  if (!open && last !== undefined) {
    const words = last.mine ? askedWords(last.text).words : last.text;
    return (
      <button type="button" className="private-comment__fold" aria-expanded="false" title={tip} onClick={() => onOpen?.(true)}>
        <ChevronRight size={16} aria-hidden="true" /><Lock size={16} aria-hidden="true" /><span className="private-comment__fold-name">{name}</span>
        <span className="private-comments__dim">{plural(messages.length, 'message')}</span>
        <span className="private-comment__last">{waiting !== null ? `${waiting.name} is working on it`
          : `${last.mine ? 'You' : (last.from ?? only).name}: ${plainLine(words.split('\n').find(line => line.trim() !== '') ?? '')}`}</span>
        <span className="private-comments__dim">{relativeTime(last.at)}</span>
      </button>
    );
  }
  return (
    <section className="private-comment__talk" aria-label={name}>
      <div className="private-comment__talk-head">
        {onOpen !== undefined && <IconButton label={`Fold ${name.toLowerCase()}`} onClick={() => onOpen(false)}><ChevronDown size={16} aria-hidden="true" /></IconButton>}
        <Lock size={16} aria-hidden="true" /><span>{name}</span>
        <span className="private-comments__dim" title={tip}>Never posted</span>
      </div>
      <CardThread messages={messages} waiting={waiting} only={only} label={name} use={use} />
      {children}
    </section>
  );
}
