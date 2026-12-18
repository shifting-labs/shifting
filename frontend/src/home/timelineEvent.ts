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

import type { TimelineTone } from '@shifting/ui/slate';
import type { TimelineEntry } from '../types';

/** Which Lucide icon a node draws; a person who said something is drawn with their avatar instead. */
export type EventIcon = 'ask' | 'agent' | 'assistant' | 'question' | 'approval' | 'decided' | 'denied' | 'stopped' | 'review' | 'commands'
  | 'plan' | 'opened' | 'merged' | 'commit' | 'comment' | 'approved' | 'changes' | 'push' | 'notice';

export type EventAttachment =
  | { kind: 'quote'; text: string }
  | { kind: 'code'; text: string }
  | { kind: 'commits'; commits: { sha: string; message: string }[] }
  | { kind: 'decision'; answer: string }
  | { kind: 'commands'; lines: string[] };

/** One Slate timeline event: actor + verb + object, then the time, with at most one attachment. */
export type TimelineEventView = {
  icon: EventIcon;
  tone: TimelineTone;
  /** A person's login, drawn as their avatar. */
  person?: string;
  actor?: string;
  action: string;
  attachment?: EventAttachment;
};

const quote = (text: string): EventAttachment | undefined => text.trim() === '' ? undefined : { kind: 'quote', text: text.trim() };
const lower = (text: string) => text.charAt(0).toLowerCase() + text.slice(1);

/**
 * Rows keep their kind in the id's prefix and their actor in the label; the backend stores label and text. Rows this does not know
 * read as their label with the text quoted, as before.
 */
export function timelineEvent({ id, label, text }: TimelineEntry): TimelineEventView {
  const prefix = id.slice(0, id.indexOf(':') + 1);
  switch (prefix) {
    case 'request:': return { icon: 'ask', tone: 'neutral', actor: 'You', action: 'asked Dev agent', attachment: quote(text) };
    case 'finished:':
      return label === 'Review finished'
        ? { icon: 'review', tone: 'neutral', actor: 'Reviewer', action: 'finished a review', attachment: quote(text) }
        : { icon: 'agent', tone: 'neutral', actor: label === 'Dev agent' ? 'Dev agent' : label, action: 'answered', attachment: quote(text) };
    case 'report:': return { icon: 'agent', tone: 'neutral', actor: 'Dev agent', action: 'reported', attachment: quote(text) };
    case 'question:': return { icon: 'question', tone: 'neutral', actor: 'Dev agent', action: 'asked a question', attachment: quote(text) };
    case 'failed:': return { icon: 'stopped', tone: 'destructive', actor: 'Dev agent', action: 'stopped', attachment: quote(text) };
    case 'approval:':
      return label === 'Question'
        ? { icon: 'question', tone: 'neutral', actor: 'Dev agent', action: 'asked a question', attachment: quote(text) }
        : { icon: 'approval', tone: 'neutral', actor: 'Dev agent', action: 'wants to run a command', attachment: { kind: 'code', text: firstLine(text) } };
    case 'resolved:': return resolved(label, text);
    case 'decision:': return receipt(label, text);
    case 'discussion:':
    case 'review-message:':
    case 'talk:': return message(label, text);
    case 'review-stopped:': return { icon: 'stopped', tone: 'destructive', actor: 'Reviewer', action: 'stopped a review', attachment: quote(text) };
    case 'review-result:': return { icon: 'review', tone: 'neutral', actor: 'Reviewer', action: 'finished a review', attachment: quote(text) };
    case 'activity:': return activity(label, text);
    case 'pull:': return pull(label, text);
    default: return notice(label, text);
  }
}

function firstLine(text: string): string {
  return text.split('\n').find(line => line.trim() !== '')?.trim() ?? text;
}

function resolved(label: string, text: string): TimelineEventView {
  if (label === 'You answered') return { icon: 'decided', tone: 'decision', actor: 'You', action: 'decided', attachment: { kind: 'decision', answer: text } };
  if (label === 'Denied') return { icon: 'denied', tone: 'decision', actor: 'You', action: 'denied a command', attachment: { kind: 'code', text: firstLine(text) } };
  if (label === 'Allowed once') return { icon: 'approval', tone: 'decision', actor: 'You', action: 'allowed a command once', attachment: { kind: 'code', text: firstLine(text) } };
  if (label === 'Allowed for this task') {
    return { icon: 'approval', tone: 'decision', actor: 'You', action: 'allowed a command for this task', attachment: { kind: 'code', text: firstLine(text) } };
  }
  if (label.startsWith('Allowed by ')) {
    return { icon: 'approval', tone: 'neutral', action: `Your rule ${label.slice('Allowed by '.length)} allowed a command automatically`,
      attachment: { kind: 'code', text: firstLine(text) } };
  }
  if (label === 'Cancelled') return { icon: 'notice', tone: 'neutral', action: 'The request was cancelled', attachment: quote(text) };
  if (label === 'Expired') return { icon: 'notice', tone: 'neutral', action: 'The request expired unanswered', attachment: quote(text) };
  return notice(label, text);
}

/** What the user did on a card, written when its action settled. */
function receipt(label: string, text: string): TimelineEventView {
  if (label === 'You answered') return { icon: 'decided', tone: 'decision', actor: 'You', action: 'decided', attachment: { kind: 'decision', answer: text } };
  if (label === 'Action failed') return { icon: 'stopped', tone: 'destructive', action: 'Your action failed', attachment: quote(text) };
  return { icon: 'decided', tone: 'decision', actor: 'You', action: lower(label), attachment: text === label ? undefined : quote(text) };
}

function message(label: string, text: string): TimelineEventView {
  if (label === 'You asked privately') return { icon: 'ask', tone: 'neutral', actor: 'You', action: 'asked privately', attachment: quote(text) };
  if (label === 'Reply failed') return { icon: 'stopped', tone: 'destructive', action: 'A private reply failed', attachment: quote(text) };
  const from = label.endsWith(' · Private reply') ? label.slice(0, -' · Private reply'.length) : label === 'Private reply' ? 'Dev agent' : label;
  const assistant = from === 'Assistant';
  return { icon: assistant ? 'assistant' : 'agent', tone: assistant ? 'brand' : 'neutral', actor: from, action: 'replied privately', attachment: quote(text) };
}

function activity(label: string, text: string): TimelineEventView {
  if (label === 'Plan') return { icon: 'plan', tone: 'neutral', actor: 'Dev agent', action: 'updated its plan', attachment: quote(text) };
  if (label === 'Agent update') return { icon: 'agent', tone: 'neutral', actor: 'Dev agent', action: 'posted an update', attachment: quote(text) };
  const lines = text.split('\n').map(line => line.trim()).filter(Boolean);
  return { icon: 'commands', tone: 'neutral', actor: 'Dev agent', action: lower(label), attachment: lines.length === 0 ? undefined : { kind: 'commands', lines } };
}

/** Pull request rows name their actor before " · ". */
function pull(label: string, text: string): TimelineEventView {
  const split = label.indexOf(' · ');
  const person = split < 0 ? undefined : label.slice(0, split);
  const what = split < 0 ? label : label.slice(split + 3);
  if (what === 'Opened pull request') return { icon: 'opened', tone: 'success', person, actor: person, action: 'opened the pull request' };
  if (what === 'Review requested') return { icon: 'review', tone: 'neutral', action: 'Review requested' };
  if (what === 'Merged') return { icon: 'merged', tone: 'merged', person, actor: person, action: person === undefined ? 'Merged' : 'merged the pull request' };
  if (what === 'Branch updated') return { icon: 'push', tone: 'neutral', action: 'The branch was updated', attachment: text ? { kind: 'code', text } : undefined };
  if (what.startsWith('Commit ')) {
    return { icon: 'commit', tone: 'neutral', person, actor: person, action: 'committed',
      attachment: { kind: 'commits', commits: [{ sha: what.slice('Commit '.length), message: firstLine(text) }] } };
  }
  if (what === 'Approved') return { icon: 'approved', tone: 'success', person, actor: person, action: 'approved', attachment: quote(text) };
  if (what === 'Changes requested') return { icon: 'changes', tone: 'destructive', person, actor: person, action: 'requested changes', attachment: quote(text) };
  if (what === 'Review dismissed') return { icon: 'review', tone: 'neutral', person, actor: person, action: 'had a review dismissed', attachment: quote(text) };
  if (what === 'Review') return { icon: 'review', tone: 'neutral', person, actor: person, action: 'reviewed', attachment: quote(text) };
  const inline = /^(Comment|Reply) on (.+)$/.exec(what);
  if (inline) return { icon: 'comment', tone: 'neutral', person, actor: person, action: `${inline[1] === 'Reply' ? 'replied' : 'commented'} on ${inline[2]}`, attachment: quote(text) };
  if (what === 'Comment' || what === 'Reply') return { icon: 'comment', tone: 'neutral', person, actor: person, action: what === 'Reply' ? 'replied' : 'commented', attachment: quote(text) };
  return { icon: 'notice', tone: 'neutral', person, actor: person, action: lower(what), attachment: quote(text) };
}

function notice(label: string, text: string): TimelineEventView {
  const failed = /fail|stopped|error/i.test(label);
  return { icon: failed ? 'stopped' : 'notice', tone: failed ? 'destructive' : 'neutral', action: label, attachment: quote(text) };
}
