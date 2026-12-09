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
import { OfferForm } from './Cards';
import { SlackMark } from '../slack/SlackMark';
import { useSlackWorkspaceNames } from '../slack/slackWorkspaces';
import type { AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

// Twin of AssistantSlack.TEXT.
const MAXIMUM = 5000;

/**
 * A Slack message the assistant offered, with where it goes. The user may change the words in place; Send posts them as the user, and
 * Not now posts nothing. The assistant posts nothing; once answered, the receipt says what became of it and the card goes.
 */
export default function SlackSendCard({ item, answered, onAnswered }: {
  item: AssistantItemDto;
  answered: boolean;
  onAnswered: () => void;
}): React.JSX.Element | null {
  const [text, setText] = useState(item.text);
  const { busy, error, run } = useAsyncAction();
  const workspaces = useSlackWorkspaceNames();
  if (item.slack == null || answered) return null;
  const to = [item.slack.to, workspaces.get(item.slack.serverId), item.slack.threadTs != null ? 'in its thread' : undefined]
    .filter(part => part !== undefined).join(' · ');
  const answer = (words: string | null) => run(async () => {
    await window.bridge.answerAssistantSlack(item.conversationId, item.id, words);
    onAnswered();
  });
  return (
    <OfferForm label="Offered Slack message" busy={busy} error={error} ready={text.trim() !== ''} save="Send" saving="Sending…"
      onSave={() => void answer(text.trim())} onNotNow={() => void answer(null)}
      head={<div className="assistant-draft__head"><SlackMark size={14} /><span>To {to}</span></div>}
      note={<span className="assistant-draft__note">Posts as you in Slack</span>}>
      <textarea className="assistant-draft__body" aria-label="Slack message" value={text} maxLength={MAXIMUM} disabled={busy}
        onChange={event => setText(event.target.value)} />
    </OfferForm>
  );
}
