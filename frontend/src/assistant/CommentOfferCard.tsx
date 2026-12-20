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
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import BetterWordsButton from '../pulls/BetterWordsButton';
import MarkdownEditor from '../pulls/MarkdownEditor';
import { OfferForm } from './Cards';
import type { AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

// Twin of AssistantActions.COMMENT.
const MAXIMUM = 16 * 1024;

/**
 * A comment the assistant offered on a pull request, in words the user did not write. The user may change them in place; Comment posts them
 * as the user, and Not now posts nothing. Once answered, the receipt says what became of it and the card goes.
 */
export default function CommentOfferCard({ item, answered, onAnswered }: {
  item: AssistantItemDto;
  answered: boolean;
  onAnswered: () => void;
}): React.JSX.Element | null {
  const [text, setText] = useState(item.text);
  const { busy, error, setError, run } = useAsyncAction();
  const box = useRef<HTMLTextAreaElement>(null);
  const pr = Object.values(item.targets)[0];
  if (pr === undefined || answered) return null;
  const answer = (words: string | null) => run(async () => {
    await window.bridge.answerAssistantComment(item.conversationId, item.id, words);
    onAnswered();
  });
  const post = () => { if (text.trim() !== '') void answer(text.trim()); };
  return (
    <OfferForm label="Offered comment" busy={busy} error={error} ready={text.trim() !== ''} save="Comment" saving="Commenting…"
      onSave={post} onNotNow={() => void answer(null)}
      head={<div className="assistant-draft__head">
        <SourceIcon source="pr" />
        <span>Comment on #{pr.number}</span>
        <span className="assistant-spacer" />
        <span className="assistant-draft__repo">{pr.repo}</span>
      </div>}
      note={<span className="assistant-draft__note">Posts as you</span>}>
      <MarkdownEditor value={text} onChange={next => setText(next.slice(0, MAXIMUM))} repository={pr.repo ?? undefined} textareaRef={box} ariaLabel="Comment"
        placeholder="Add your comment here…" busy={busy} onSubmit={post}
        betterWords={<BetterWordsButton text={text} textareaRef={box} repository={pr.repo ?? undefined} disabled={busy} onError={failure => setError(failure === null ? null : errorMessage(failure))} />}>
        {null}
      </MarkdownEditor>
    </OfferForm>
  );
}
