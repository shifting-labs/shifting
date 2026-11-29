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
import { useState } from 'react';
import { Clock } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../../Avatar';
import MarkdownBody from '../MarkdownBody';
import { commentIndexTarget } from '../ReviewCommentIndex';
import { ProviderAvatar } from '../../agents/ProviderIcon';
import type { AgentReviewDto, ReviewMessageDto } from './contracts';
import { queued } from './model';

/**
 * One private discussion, on the whole review or on a finding.
 *
 * A question the agent has not started yet is marked queued, because the alternative is a message
 * that looks sent and silently is not.
 */
export default function ReviewThread({ review, messages, viewerLogin, viewerAvatarUrl }: {
  review: AgentReviewDto;
  messages: ReviewMessageDto[];
  viewerLogin: string;
  viewerAvatarUrl: string | null;
}) {
  const [expanded, setExpanded] = useState(false);
  if (messages.length === 0) return null;
  // A long discussion keeps its opening question and latest exchange in view; the rounds between fold.
  const hidden = expanded || messages.length <= 4 ? 0 : messages.length - 3;
  const render = (message: ReviewMessageDto) => {
    const mine = message.author === 'USER';
    // A development agent answers a finding from its own task, so its reply must not read as the reviewer's.
    const developer = message.developerTaskId != null;
    const author = mine ? viewerLogin || 'You' : developer ? 'Developer' : 'Reviewer';
    return (
      <div className="sm-msg" key={message.id} {...commentIndexTarget(mine ? 'human' : 'agent', author, message.body)}>
        <span className={`sm-avatar${mine ? '' : ' is-agent'}`}>
          {mine ? <Avatar login={viewerLogin || 'You'} avatarUrl={viewerAvatarUrl} size={20} allowGitHubFallback={false} />
            : developer ? <Avatar login="Agent" size={20} allowGitHubFallback={false} /> : <ProviderAvatar id={review.task.laneId} size={20} />}
        </span>
        <div className="sm-msg__body">
          <div className="sm-msg__who">
            <span>{author}</span>
            <time>{relativeTime(message.createdAt)}</time>
            {queued(review, message) && (review.queuePause === null
              ? <span className="sm-queued" title="The reviewer is busy. It answers when its current turn ends."><Clock size={11} strokeWidth={1.5} aria-hidden="true" />Queued</span>
              // A paused question waits for Resume in the conversation; it does not run by itself.
              : <span className="sm-queued" title={`${review.queuePause} Resume it in the reviewer's conversation.`}><Clock size={11} strokeWidth={1.5} aria-hidden="true" />Paused</span>)}
          </div>
          <MarkdownBody body={message.body} repository={review.repo} />
        </div>
      </div>
    );
  };
  return (
    <div className="sm-msgs">
      {hidden === 0 ? messages.map(render) : <>
        {render(messages[0])}
        <button type="button" className="sm-tl" onClick={() => setExpanded(true)}>Show {hidden} more replies</button>
        {messages.slice(-2).map(render)}
      </>}
    </div>
  );
}
