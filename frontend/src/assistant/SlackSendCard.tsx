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

import { useRef, useState } from 'react';
import { OfferForm } from './Cards';
import { SlackMark } from '../slack/SlackMark';
import { useSlackGroupWorkspaces, useSlackView, useSlackWorkspaceNames } from '../slack/slackWorkspaces';
import type { AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

// Twin of AssistantSlack.TEXT.
const MAXIMUM = 5000;

/**
 * A Slack message the assistant offered, with where it goes. The user may change the words in place; Send posts them as the user through
 * the page of the same workspace in the Slack group, and Not now posts nothing. The assistant posts nothing; once answered, the receipt
 * says what became of it and the card goes.
 */
export default function SlackSendCard({ item, answered, onAnswered }: {
  item: AssistantItemDto;
  answered: boolean;
  onAnswered: () => void;
}): React.JSX.Element | null {
  const [text, setText] = useState(item.text);
  const { busy, error, run } = useAsyncAction();
  const workspaces = useSlackWorkspaceNames();
  const view = useSlackView();
  const groups = useSlackGroupWorkspaces();
  // Once posted, a failed answer is only told again: the message never goes twice.
  const posted = useRef(false);
  if (item.slack == null || answered) return null;
  const { serverId, channelId, threadTs } = item.slack;
  // @Slack reads through a Settings → Slack sign-in; the same workspace in the Slack group, matched by its name, posts.
  const name = view?.workspaces.find(workspace => workspace.serverId === serverId)?.profile?.workspace;
  const team = groups.find(workspace => name !== undefined && name !== '' && workspace.name === name)?.team ?? null;
  const to = [item.slack.to, workspaces.get(item.slack.serverId), item.slack.threadTs != null ? 'in its thread' : undefined]
    .filter(part => part !== undefined).join(' · ');
  const answer = (words: string | null) => run(async () => {
    if (words !== null && !posted.current) {
      if (team === null) throw new Error('Add this workspace\'s page to a Slack group to send from here.');
      await window.bridge.sendSlack({ team, channelId, threadTs, text: words });
      posted.current = true;
    }
    await window.bridge.answerAssistantSlack(item.conversationId, item.id, words !== null);
    onAnswered();
  });
  return (
    <OfferForm label="Offered Slack message" busy={busy} error={error} ready={text.trim() !== '' && team !== null} save="Send" saving="Sending…"
      onSave={() => void answer(text.trim())} onNotNow={() => void answer(null)}
      head={<div className="assistant-draft__head"><SlackMark size={14} /><span>To {to}</span></div>}
      note={<span className="assistant-draft__note">{team === null ? 'Add this workspace’s page to a Slack group to send' : 'Posts as you in Slack'}</span>}>
      <textarea className="assistant-draft__body" aria-label="Slack message" value={text} maxLength={MAXIMUM} disabled={busy}
        onChange={event => setText(event.target.value)} />
    </OfferForm>
  );
}
