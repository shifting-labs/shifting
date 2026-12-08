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
import { SquareLibrary } from 'lucide-react';
import { OfferForm } from './Cards';
import type { AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

// Twin of AssistantShow.PREFERENCE_TEXT.
const MAXIMUM = 500;

/**
 * A standing choice the user stated, which the assistant offered to keep. The user may reword it in place; Save preference keeps it as a
 * Global skill, which every task and the Assistant follow, and Not now leaves it unsaved. The assistant saves nothing; once answered, the
 * receipt says what became of it and the card goes.
 */
export default function PreferenceOfferCard({ item, answered, onAnswered }: {
  item: AssistantItemDto;
  answered: boolean;
  onAnswered: () => void;
}): React.JSX.Element | null {
  const [text, setText] = useState(item.text);
  const { busy, error, run } = useAsyncAction();
  if (answered) return null;
  const answer = (preference: string | null) => run(async () => {
    await window.bridge.answerAssistantPreference(item.conversationId, item.id, preference);
    onAnswered();
  });
  return (
    <OfferForm label="Offered preference" busy={busy} error={error} ready={text.trim() !== ''} save="Save preference"
      onSave={() => void answer(text.trim())} onNotNow={() => void answer(null)}
      head={<div className="assistant-draft__head"><SquareLibrary size={14} aria-hidden="true" /><span>Preference</span></div>}
      note={<span className="assistant-draft__note" title="Saved in Settings → Rules, under How you work">Every task and the Assistant follow it</span>}>
      <textarea className="assistant-draft__body" aria-label="Preference" value={text} maxLength={MAXIMUM} disabled={busy}
        onChange={event => setText(event.target.value)} />
    </OfferForm>
  );
}
