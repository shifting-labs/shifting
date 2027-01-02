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
import { JiraIcon } from '@shifting/jira/renderer';
import { Button } from '@shifting/ui/slate';
import { Mail, Ticket } from 'lucide-react';
import type { ReactNode } from 'react';
import { withHiddenMarks } from '../hiddenMarks';
import { SlackMark } from '../slack/SlackMark';
import { AskedText } from './ApprovalCard';
import type { ApprovalBlock } from './transcript';
import '../css/write-card.css';

/** Something an agent asks to write as the user: where, the words to the letter, and what the button does. */
export type WriteAsked = { icon: ReactNode; question: string; facts?: string; words: string; does: string; as: string };

/** Reads the card of a tool of Shifting's own that writes to people or into Jira. Any other card is not one, and shows as it is. */
export function writeAsked({ title, detail: written }: Pick<ApprovalBlock, 'title' | 'detail'>): WriteAsked | null {
  const detail = withHiddenMarks(written);
  switch (title) {
    case 'Comment on Jira ticket': {
      const [, key, site, user, words] = /^(\S+) · https?:\/\/([^/\s]+)\S* as ([^\n]+)\n\n([^]+)$/.exec(detail) ?? [];
      // Another site may have a ticket with the same key.
      return words === undefined ? null : { icon: <JiraIcon size={16} aria-hidden="true" />, question: `Comment on ${key}?`, facts: site, words, does: 'Post comment', as: `As ${user}, in Jira` };
    }
    case 'Send email': {
      const [, from, to, cc, words] = /^From: (\S+)\nTo: ([^\n]+)(?:\nCc: ([^\n]+))?\n(Subject: [^]+)$/.exec(detail) ?? [];
      return words === undefined ? null
        : { icon: <Mail size={16} aria-hidden="true" />, question: `Email ${to}?`, facts: cc === undefined ? undefined : `Copy to ${cc}`, words, does: 'Send email', as: `From ${from}` };
    }
    case 'Write in Slack': {
      // The workspace, and how a thread begins.
      const [, to, place, words] = /^([^\n]+?) · ([^\n]+)\n\n([^]+)$/.exec(detail) ?? [];
      return words === undefined ? null : { icon: <SlackMark size={16} aria-hidden="true" />, question: `Tell ${to}?`, facts: place, words, does: 'Post message', as: 'As you, in Slack' };
    }
    case 'Create Jira ticket': {
      const [, place, words] = /^([^\n]+)\n\n([^]+)$/.exec(detail) ?? [];
      return words === undefined ? null : { icon: <Ticket size={16} aria-hidden="true" />, question: 'Create this ticket?', facts: place, words, does: 'Create ticket', as: 'As you, in Jira' };
    }
    default: return null;
  }
}

/** The one line of a card that is answered: what it asked, and where. */
export const askedLine = ({ question, facts }: WriteAsked): string => [question.replace(/\?$/, ''), facts].filter(Boolean).join(' · ');

/** Asks before an agent writes as the user. */
export function WriteCard({ asked, label, left, sent, failure, children, onAllow, onDeny }: {
  asked: WriteAsked;
  label: string;
  /** How long the agent still waits. */
  left: ReactNode;
  /** The answer on its way: its button waits, and the other can't be pressed. */
  sent: 'allow' | 'deny' | null;
  /** Why the last answer did not get through. */
  failure: ReactNode;
  /** What the Assistant would say. */
  children?: ReactNode;
  onAllow: () => void;
  onDeny: () => void;
}) {
  const { icon, question, facts, words, does, as } = asked;
  return <div className="write-card" role="group" aria-label={`Approval: ${label}`}>
    <header>{icon}<span>{question}</span>{facts !== undefined && <small>{facts}</small>}{left}</header>
    <AskedText kind="words" text={words} />
    {children}
    <footer>
      <Button type="button" pending={sent === 'allow'} disabled={sent === 'deny'} onClick={onAllow}>{does}</Button>
      <Button variant="ghost" type="button" pending={sent === 'deny'} disabled={sent === 'allow'} onClick={onDeny}>Not now</Button>
      {failure}
      <small>{as}</small>
    </footer>
  </div>;
}
