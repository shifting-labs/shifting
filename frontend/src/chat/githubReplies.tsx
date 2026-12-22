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
import { useSyncExternalStore } from 'react';
import { MessageSquare } from 'lucide-react';
import type { ChatMessage } from '@shifting/remote/contracts';
import { SystemMessage } from '@shifting/ui/slate';
import { errorMessage } from '../errorMessage';
import { openWebLink, type GitHubReference } from '../githubReference';
import type { PullRequestDetailDto, PullTimelinePayloadDto } from '../types';
import { whenSent } from './chatStore';

/** Where a chat message's reply on GitHub stands. Kept here, so leaving the chat doesn't lose it. ponytail: closing the window does. */
type Reply = { posting: true } | { url: string } | { failure: string };
const replies = new Map<string, Reply>();
const listeners = new Set<() => void>();

function hold(id: string, reply: Reply): void {
  replies.set(id, reply);
  for (const listener of [...listeners]) listener();
}

/** The comment a review thread starts with, which is the one GitHub takes replies to. */
export const threadStart = (payload: PullTimelinePayloadDto | undefined): number | null => (payload?.comments.find(comment => comment.inReplyToId === null) ?? payload?.comments[0])?.remoteId ?? null;

/** Posts what you wrote in a chat thread to the review thread it's about too, with your own GitHub sign-in, once the chat has it. */
export async function replyOnGitHub(id: string, text: string, { owner, repo, number }: GitHubReference, start: number): Promise<void> {
  if (await whenSent(id) === null) return;
  hold(id, { posting: true });
  let detail: PullRequestDetailDto;
  try { detail = await window.bridge.replyToReviewComment(`${owner}/${repo}`, number, start, text); }
  catch (failure) {
    hold(id, { failure: errorMessage(failure) });
    return;
  }
  const words = (body: string | null) => body?.replace(/\r\n/g, '\n').trim();
  const mine = detail.recentActivity.flatMap(({ payload }) => payload.comments.some(comment => comment.remoteId === start) ? payload.comments : [])
    .filter(comment => comment.remoteId !== null && words(comment.body) === words(text)).map(comment => comment.remoteId ?? 0);
  const url = `https://github.com/${owner}/${repo}/pull/${number}#discussion_r${mine.length === 0 ? start : Math.max(...mine)}`;
  hold(id, { url });
  // ponytail: with chat gone meanwhile only this window says so; the others see it once this is sent again.
  await window.bridge.chat({ kind: 'posted', id, url }).catch(() => undefined);
}

const subscribe = (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; };

/** Under a message in a thread: that it's on GitHub too, or why it isn't. */
export function GitHubReplyLine({ message, you }: { message: ChatMessage; you: number }) {
  const reply = useSyncExternalStore(subscribe, () => replies.get(message.id));
  const url = message.posted ?? (reply !== undefined && 'url' in reply ? reply.url : undefined);
  if (message.deleted || url === undefined && reply === undefined) return null;
  return <SystemMessage icon={<MessageSquare />}>{url !== undefined
    ? <>{message.from.id === you ? 'You' : message.from.login} also posted this to the review thread on <a href={url} onClick={event => { event.preventDefault(); void openWebLink(url); }}>#{/\/pull\/(\d+)/.exec(url)?.[1]}</a></>
    : reply !== undefined && 'failure' in reply ? <span className="chat-error" role="alert">Not posted on GitHub: {reply.failure}</span> : 'Posting on GitHub…'}</SystemMessage>;
}
