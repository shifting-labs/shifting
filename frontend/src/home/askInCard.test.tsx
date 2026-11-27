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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { ActionBar } from '../assistant/Cards';
import type { AssistantItemDto } from '../types';
import { HoldContext, type HoldScope } from './hold';
import { ASSISTANT, AskContext, AskPill, CardComposer, CardThread, DEV, PICK_QUESTIONS, askAfter, pickQuestions, threadMessages, type Ask, type ThreadMessage } from './askInCard';
import { cardAgents } from './cardAgents';

describe('Where the composer goes', () => {
  it('moves into the card asked about and back on Esc, Leave or the dashed bar', () => {
    const inCard = askAfter(null, { type: 'enter', id: 'card-1' });
    expect(inCard).toBe('card-1');
    expect(askAfter(inCard, { type: 'enter', id: 'card-2' })).toBe('card-2');
    expect(askAfter(inCard, { type: 'leave' })).toBeNull();
  });

  it('comes back when its card is resolved, or a finding of it, and stays for any other card', () => {
    expect(askAfter('card-1', { type: 'resolve', key: 'card-1' })).toBeNull();
    expect(askAfter('card-1:F-2', { type: 'resolve', key: 'card-1' })).toBeNull();
    expect(askAfter('card-1', { type: 'resolve', key: 'card-2' })).toBe('card-1');
    expect(askAfter(null, { type: 'resolve', key: 'card-1' })).toBeNull();
  });

  it('carries to another finding of the same review card, and nowhere else', () => {
    expect(askAfter('card-1:F-1', { type: 'header', card: 'card-1', finding: 'F-2' })).toBe('card-1:F-2');
    expect(askAfter('card-2:F-1', { type: 'header', card: 'card-1', finding: 'F-2' })).toBe('card-2:F-1');
    expect(askAfter(null, { type: 'header', card: 'card-1', finding: 'F-2' })).toBeNull();
  });
});

const item = (id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
  id, conversationId: 'c', at: '2026-11-24T08:00:00Z', kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null,
});

const messages: ThreadMessage[] = threadMessages([
  item('1', 'USER', 'Which tables does it touch?'), item('2', 'RECEIPT', 'Opened the task'), item('3', 'REPLY', 'The **four** in [#7](pr:owner/repo#7) written this month.'),
]);

describe('A card’s thread', () => {
  it('keeps the user’s words and the answers, in order', () => {
    expect(messages.map(message => [message.mine, message.text])).toEqual([[true, 'Which tables does it touch?'], [false, 'The **four** in [#7](pr:owner/repo#7) written this month.']]);
  });

  it('answers with the receipt where no reply came, as for words sent straight to an agent, once the Assistant is done', () => {
    const sent = [item('1', 'USER', '@dev Rerun the flaky test'), item('2', 'RECEIPT', 'Sent to the dev agent: “Cache block reads”')];
    expect(threadMessages(sent).map(message => [message.mine, message.text])).toEqual([[true, '@dev Rerun the flaky test'], [false, 'Sent to the dev agent: “Cache block reads”']]);
    expect(threadMessages([...sent, item('3', 'USER', 'And the docs?'), item('4', 'RECEIPT', 'Opened the task')], true).map(message => message.id)).toEqual(['1', '2', '3']);
  });

  it('shows the dev agent’s answer in its receipt’s place once its turn ends, and that it works until then', () => {
    const receipt = { operation: 'START_TASK', outcome: 'DONE', detail: null, page: null, fix: null, words: '@dev Are the comments reasonable?', turnId: 'turn-1',
      target: { kind: 'TASK', workspaceId: 'ws', repo: null, number: null, id: 'task-1', connectionId: null, cloudId: null } } as const;
    const sent = [item('1', 'USER', '@dev Are the comments reasonable?'), { ...item('2', 'RECEIPT', 'Started the dev agent: “Share metadata”'), receipt }];
    expect(threadMessages(sent, false, { 'turn-1': { ended: false, text: null, at: null } }).map(message => message.text))
      .toEqual(['@dev Are the comments reasonable?', 'Started the dev agent: “Share metadata”']);
    const answered = threadMessages(sent, false, { 'turn-1': { ended: true, text: 'Both are **reasonable**.', at: '2026-11-24T08:05:00Z' } });
    expect(answered.map(message => [message.mine, message.text, message.from?.name])).toEqual([[true, '@dev Are the comments reasonable?', undefined], [false, 'Both are **reasonable**.', 'Dev agent']]);
    const html = renderToStaticMarkup(<CardThread messages={answered} active waiting={DEV} answerer={ASSISTANT} />);
    expect(html).toContain('card-thread__tile is-dev');
    expect(html).toContain('<strong>reasonable</strong>');
    expect(html).toContain('Dev agent is working…');
    expect(html).not.toContain('Assistant is replying…');
  });

  it('folds to one line with the count and the last message once the composer leaves', () => {
    const html = renderToStaticMarkup(<CardThread messages={messages} active={false} waiting={null} answerer={ASSISTANT} />);
    expect(html).toContain('2 messages');
    expect(html).toContain('Assistant: The four in #7 written this month.');
    expect(html).not.toContain('role="log"');
  });

  it('shows every message while the composer is in the card, and that it is replying', () => {
    const html = renderToStaticMarkup(<CardThread messages={messages} active waiting={ASSISTANT} answerer={ASSISTANT} />);
    expect(html).toContain('role="log"');
    expect(html).toContain('<strong>four</strong>');
    expect(html).toContain('Assistant is replying…');
    expect(html).not.toContain('2 messages');
  });

  it('offers a pick’s questions only before the first question', () => {
    expect(pickQuestions({ messages: [], running: false })).toBe(PICK_QUESTIONS);
    expect(pickQuestions({ messages: [], running: true })).toEqual([]);
    expect(pickQuestions({ messages, running: false })).toEqual([]);
  });

  it('draws nothing before the first question', () => {
    expect(renderToStaticMarkup(<CardThread messages={[]} active={false} waiting={null} answerer={ASSISTANT} />)).toBe('');
  });
});

describe('A card’s footer', () => {
  const footer = (scope: HoldScope | null) => renderToStaticMarkup(<HoldContext.Provider value={scope}><ActionBar onAsk={() => {}} /></HoldContext.Provider>);
  const asks = (html: string) => html.match(/>Ask</g)?.length ?? 0;

  it('offers one Ask: its own outside Up front, and only the card’s Ask box inside', () => {
    expect(asks(footer(null))).toBe(1);
    const html = footer({ hold: () => {}, ask: { active: false, pill: <AskPill id="c" placeholder="Ask about this…" />, thread: null, composer: null } });
    expect(html).toContain('upfront-ask');
    expect(asks(html)).toBe(0);
  });
});

describe('The composer in a card', () => {
  const ask: Ask = { id: 'pick:pr:owner/repo#12', move: () => {}, enter: () => {}, leave: () => {}, viewer: null };

  it('says who answers and about what, offers a pick’s questions, and leaves with Esc', () => {
    const html = renderToStaticMarkup(
      <AskContext.Provider value={ask}>
        <CardComposer id={ask.id ?? ''} answerer={ASSISTANT} about="repo#12" placeholder="Ask about this pick…" quick={PICK_QUESTIONS} error={null} busy={false}
          onSend={async () => true} />
      </AskContext.Provider>);
    expect(html).toContain('>To<');
    expect(html).toContain('Assistant');
    expect(html).toContain('repo#12');
    expect(PICK_QUESTIONS.every(question => html.includes(question.replace('’', '&#x27;')) || html.includes(question))).toBe(true);
    expect(html).toContain('Leave<kbd>Esc</kbd>');
    expect(html).toContain('Enter to send · Shift+Enter for a new line');
  });

  it('offers the card’s own agents by name', () => {
    const html = renderToStaticMarkup(
      <AskContext.Provider value={ask}>
        <CardComposer id={ask.id ?? ''} answerer={ASSISTANT} agents={cardAgents('pr:owner/repo#12', true)} about="repo#12" placeholder="Ask about this pick…" error={null}
          busy={false} onSend={async () => true} />
      </AskContext.Provider>);
    expect(html).toContain('Type @dev or @reviewer to send straight to it · Enter to send');
  });
});

describe('A card’s own agents', () => {
  const offered = (ref: string | null, mine: boolean) => cardAgents(ref, mine).map(agent => agent.mention);

  it('are the dev agent and the reviewer on the user’s own pull request, the reviewer on another’s, and the dev agent on a task', () => {
    expect(offered('pr:owner/repo#12', true)).toEqual(['dev', 'reviewer']);
    expect(offered('pr:owner/repo#12', false)).toEqual(['reviewer']);
    expect(offered('task:7f1c', true)).toEqual(['dev']);
    expect(offered('issue:owner/repo#3', true)).toEqual([]);
    expect(offered(null, true)).toEqual([]);
  });
});
