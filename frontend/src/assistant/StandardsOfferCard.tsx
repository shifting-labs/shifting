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
import { Button, Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from '@shifting/ui/slate';
import { useState } from 'react';
import { ListChecks, LoaderCircle, TriangleAlert, X } from 'lucide-react';
import { ProposalLabel } from './Cards';
import type { AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

/**
 * The rules the user said make a pull request good, which the assistant offered to keep for briefs to check. Each is its own item the user
 * may take out; Save keeps the rest, for every repository or the one the offer names, and Not now leaves them unsaved. The assistant saves
 * nothing; once answered, the receipt says what became of them and the card goes.
 */
export default function StandardsOfferCard({ item, answered, onAnswered }: {
  item: AssistantItemDto;
  answered: boolean;
  onAnswered: () => void;
}): React.JSX.Element | null {
  const [rules, setRules] = useState(() => item.text.split('\n').map(line => line.trim()).filter(line => line !== ''));
  const { busy, error, run } = useAsyncAction();
  if (answered) return null;
  const answer = (kept: string[] | null) => run(async () => {
    await window.bridge.answerAssistantStandards(item.conversationId, item.id, kept);
    onAnswered();
  });
  const repository = item.standards?.repository ?? null;
  return (
    <form className="assistant-draft" aria-label="Offered pull request rules" onSubmit={event => { event.preventDefault(); void answer(rules); }}>
      <ProposalLabel />
      <div className="assistant-draft__head">
        <ListChecks size={14} aria-hidden="true" />
        <span>A pull request is good if…</span>
      </div>
      <div className="assistant-draft__fields">
        <ItemGroup className="assistant-standards" aria-label="Rules to add">
          {rules.map(rule => <Item key={rule} role="listitem" variant="outline" size="sm">
            <ItemContent><ItemTitle>{rule}</ItemTitle></ItemContent>
            <ItemActions>
              <Button variant="ghost" size="icon-xs" type="button" aria-label={`Remove ${rule}`} disabled={busy}
                onClick={() => setRules(list => list.filter(each => each !== rule))}><X aria-hidden="true" /></Button>
            </ItemActions>
          </Item>)}
        </ItemGroup>
        {error !== null && <p className="assistant-draft__error" role="alert"><TriangleAlert size={14} aria-hidden="true" />{error}</p>}
      </div>
      <div className="assistant-draft__actions">
        <span className="assistant-draft__note" title="Saved in Settings → Rules, under What makes a pull request good; each brief checks them">
          {repository === null ? 'For every repository' : `For ${repository} only`}
        </span>
        <span className="assistant-spacer" />
        <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} onClick={() => void answer(null)}>Not now</Button>
        <Button size="sm" type="submit" className="assistant-button is-primary" aria-busy={busy} disabled={busy || rules.length === 0}>
          {busy && <span className="sh-spinner is-spinning"><LoaderCircle className="agt-spin" size={12} aria-hidden="true" /></span>}
          {busy ? 'Saving…' : rules.length > 1 ? `Save ${rules.length} rules` : 'Save rule'}
        </Button>
      </div>
    </form>
  );
}
