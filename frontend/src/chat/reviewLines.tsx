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
import { CircleCheck, FileDiff, GitMerge } from 'lucide-react';
import type { ChatMessage } from '@shifting/remote/contracts';
import { clock } from '@shifting/ui/displayText';
import { SystemMessage } from '@shifting/ui/slate';
import type { GitHubReference, GitHubReferencePreview } from '../githubReference';
import { ReferenceLink } from '../pulls/MarkdownBody';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { pullState } from './LinkCards';
import { chatLinks, itemKey, topicAbout } from './links';

/**
 * Someone approved, asked for changes on or merged a pull request the chat mentions. Each app adds these itself from what it reads on
 * GitHub, so the server never learns of a review, and nobody sees one of a pull request they can't open.
 */
export type ReviewLine = { id: string; who: string; did: keyof typeof DID; at: number; reference: GitHubReference; pull: { state: string; draft: boolean };
  /** An approval that doesn't count toward merging, from someone who can't push. */ uncounted: boolean };

const DID = {
  APPROVED: { words: 'approved', Icon: CircleCheck, tone: 'success' },
  CHANGES_REQUESTED: { words: 'asked for changes on', Icon: FileDiff, tone: 'destructive' },
  MERGED: { words: 'merged', Icon: GitMerge, tone: 'merged' },
} as const;

/** What these messages mention on GitHub, and since when; what a topic is about counts from its first message. */
export function mentions(messages: readonly ChatMessage[], topic?: string): Map<string, { reference: GitHubReference; since: number }> {
  const found = new Map<string, { reference: GitHubReference; since: number }>();
  const about = topic === undefined ? null : topicAbout(topic);
  if (about !== null && messages.length > 0) found.set(itemKey(about.reference), { reference: about.reference, since: messages[0].sentAt });
  for (const { text, sentAt } of messages) {
    for (const link of chatLinks(text)) if (link.kind !== 'page' && !found.has(itemKey(link.reference))) found.set(itemKey(link.reference), { reference: link.reference, since: sentAt });
  }
  return found;
}

/** What happened to them after that and up to `until`, in order, as far as they were read. */
export function reviewLines(mentioned: ReturnType<typeof mentions>, previewOf: (reference: GitHubReference) => GitHubReferencePreview | null | undefined, until = Infinity): ReviewLine[] {
  return [...mentioned].flatMap(([key, { reference: { owner, repo, number }, since }]) => {
    const preview = previewOf({ kind: 'pull', owner, repo, number, href: '' });
    if (preview?.kind !== 'pull') return [];
    const { detail } = preview;
    return detail.recentActivity.flatMap(({ actor, eventType, timestamp, payload }): ReviewLine[] => {
      const did = (eventType === 'merged' ? 'MERGED' : eventType === 'reviewed' ? payload.state?.toUpperCase() : undefined) as keyof typeof DID;
      const at = Date.parse(timestamp ?? '');
      return !Object.hasOwn(DID, did) || !(at > since && at <= until) ? [] : [{ id: `${key}:${did}:${actor}:${at}`, who: actor, did, at,
        reference: { kind: 'pull', owner, repo, number, href: `https://github.com/${owner}/${repo}/pull/${number}` }, pull: { state: pullState(detail), draft: detail.draft }, uncounted: payload.authorCanPush === false }];
    });
  }).sort((one, next) => one.at - next.at);
}

export function ReviewRow({ line: { who, did, at, reference, pull, uncounted }, you }: { line: ReviewLine; you: string }) {
  const { words, Icon, tone } = DID[did];
  return <SystemMessage icon={<Icon className={uncounted ? undefined : `chat-did is-${tone}`} />} time={clock(at)} dateTime={new Date(at).toISOString()}>
    <span title={did === 'APPROVED' && uncounted ? 'Approved without write access' : undefined}>{who.toLowerCase() === you.toLowerCase() ? 'You' : who} {words} </span>
    <ReferenceLink reference={reference} icon={false}><PullRequestStateIcon size={14} pullRequest={pull} />#{reference.number}</ReferenceLink>
  </SystemMessage>;
}
