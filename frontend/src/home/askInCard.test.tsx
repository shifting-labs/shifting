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
import { ListChecks, ShieldAlert } from 'lucide-react';
import { describe, expect, it } from 'vitest';
import { ActionBar, CardRow, type AgentRequest } from '../assistant/Cards';
import type { AssistantItemDto } from '../types';
import { HoldContext, type HoldScope } from './hold';
import {
  ASSISTANT, CardThread, DEV, PICK_QUESTIONS, REVIEWER, ThreadLine, askAfter, askText, askedWords, namedFirst, pickQuestions, threadMessages, type CardAsk, type ThreadMessage,
} from './askInCard';
import { cardAgents } from './cardAgents';

describe('What is asked about', () => {
  it('is the card or comment entered, and nothing after Esc or Back to the card', () => {
    const inCard = askAfter(null, { type: 'enter', id: 'card-1' });
    expect(inCard).toBe('card-1');
    expect(askAfter(inCard, { type: 'enter', id: 'card-2' })).toBe('card-2');
    expect(askAfter(inCard, { type: 'leave' })).toBeNull();
  });

  it('ends when its card is resolved, or the card of its comment, and not with any other card', () => {
    expect(askAfter('card-1', { type: 'resolve', key: 'card-1' })).toBeNull();
    expect(askAfter('card-1:F-2', { type: 'resolve', key: 'card-1' })).toBeNull();
    expect(askAfter('card-1', { type: 'resolve', key: 'card-2' })).toBe('card-1');
    expect(askAfter(null, { type: 'resolve', key: 'card-1' })).toBeNull();
  });

  it('carries to another comment of the same review card, and nowhere else', () => {
    expect(askAfter('card-1:F-1', { type: 'header', card: 'card-1', finding: 'F-2' })).toBe('card-1:F-2');
    expect(askAfter('card-2:F-1', { type: 'header', card: 'card-1', finding: 'F-2' })).toBe('card-2:F-1');
    expect(askAfter(null, { type: 'header', card: 'card-1', finding: 'F-2' })).toBeNull();
  });
});

describe('Words as they are sent', () => {
  it('lead with the agent picked, and a name typed first wins over it', () => {
    expect(askText('Is it safe?', null, '')).toBe('Is it safe?');
    expect(askText(' Is it safe? ', 'reviewer', '')).toBe('@reviewer Is it safe?');
    expect(askText('@Dev Is it safe?', 'reviewer', '')).toBe('@dev Is it safe?');
  });

  // Only words that start with the name reach the agent, so a line put before it would send them to the Assistant.
  it('keep the agent’s name before the line they are about, picked or typed', () => {
    expect(askText('Why?', null, 'Failed check: catalog-tests')).toBe('> Failed check: catalog-tests\n\nWhy?');
    expect(askText('Why?', 'dev', 'Failed check: catalog-tests')).toBe('@dev > Failed check: catalog-tests\n\nWhy?');
    expect(askText('  @reviewer\nWhy?', null, 'sam: One line.\nAnother.')).toBe('@reviewer > sam: One line.\n> Another.\n\nWhy?');
  });

  it('name an agent only as the backend reads it', () => {
    expect(['@dev', '@dev now', ' @REVIEWER\nnow'].map(namedFirst)).toEqual(['dev', 'dev', 'reviewer']);
    expect(['@dev, now', '@developer now', '@dev-1', 'now @dev', '> @dev'].map(namedFirst)).toEqual([null, null, null, null, null]);
    expect(askText('@dev, now', null, '')).toBe('@dev, now');
  });

  it('show again as who they went to, the line, and what was said', () => {
    for (const [text, picked, line, to] of [['Why?', null, '', ASSISTANT], ['Why?', 'dev', 'A\n\nB', DEV], ['Why?\n\n> Because', 'reviewer', 'A', REVIEWER]] as const) {
      expect(askedWords(askText(text, picked, line))).toEqual({ to, line, words: text });
    }
    expect(askedWords('> Only a quote')).toEqual({ to: ASSISTANT, line: '', words: '> Only a quote' });
  });
});

const item = (id: string, kind: AssistantItemDto['kind'], text: string): AssistantItemDto => ({
  id, conversationId: 'c', at: '2026-11-24T08:00:00Z', kind, text, targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null,
});

/** What became of the words under receipt 2. */
const said = (agent: 'DEVELOPER' | 'REVIEWER', ended: boolean, text: string | null) =>
  ({ answers: [{ receiptId: '2', agent, ended, text, at: ended ? '2026-11-24T08:05:00Z' : null }], shares: [] });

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
    // The note that the words were sent is not an answer: the thread shows who is at work, then what it said.
    expect(threadMessages(sent).map(message => message.text)).toEqual(['@dev Are the comments reasonable?']);
    expect(threadMessages(sent, false, said('DEVELOPER', false, null)).map(message => message.text)).toEqual(['@dev Are the comments reasonable?']);
    // One the backend knows nothing of anymore, such as a deleted task's, never gets an answer.
    expect(threadMessages(sent, false, { answers: [], shares: [] }, true).map(message => message.text))
      .toEqual(['@dev Are the comments reasonable?', 'Started the dev agent: “Share metadata”']);
    expect(threadMessages(sent, false, said('DEVELOPER', true, null)).map(message => message.text))
      .toEqual(['@dev Are the comments reasonable?', 'Started the dev agent: “Share metadata”']);
    const answered = threadMessages(sent, false, said('DEVELOPER', true, 'Both are **reasonable**.'));
    expect(answered.map(message => [message.mine, message.text, message.from?.name])).toEqual([[true, '@dev Are the comments reasonable?', undefined], [false, 'Both are **reasonable**.', 'Dev agent']]);
    const html = renderToStaticMarkup(<CardThread messages={answered} waiting={DEV} />);
    expect(html.match(/card-thread__mark is-dev/g)).toHaveLength(2);
    expect(html).toContain('<strong>reasonable</strong>');
    expect(html).toContain('<span class="sr-only">You, to the Dev agent: </span>Are the comments reasonable?</span>');
    expect(html).toContain('<span class="card-thread__who">Dev agent</span><span class="card-thread__typing">');
    expect(html).toContain('Working on it');
    expect(html).not.toContain('<span class="card-thread__who">Assistant</span>');
  });

  it('shows the reviewer’s answer in place of the note that the words were sent', () => {
    const target = { kind: 'REVIEW', workspaceId: 'ws', repo: null, number: null, id: 'review-1', connectionId: null, cloudId: null } as const;
    const receipt = { operation: 'REPLY_TO_TASK', outcome: 'DONE', detail: null, page: null, fix: null, words: '@reviewer Is the lock needed?', turnId: null, target } as const;
    const sent = [item('1', 'USER', '@reviewer Is the lock needed?'), { ...item('2', 'RECEIPT', 'Sent to the reviewer'), receipt }];
    expect(threadMessages(sent).map(message => message.text)).toEqual(['@reviewer Is the lock needed?']);
    expect(threadMessages(sent, false, said('REVIEWER', true, 'No, the caller **holds** it.')).map(message => [message.text, message.from?.name]))
      .toEqual([['@reviewer Is the lock needed?', undefined], ['No, the caller **holds** it.', 'Reviewer']]);
    // Words that started the review are answered by the review, so their note stays.
    const started = [sent[0], { ...item('2', 'RECEIPT', 'Started a review of owner/repo#7 with your words as its focus'), receipt: { ...receipt, operation: 'START_TASK' } as const }];
    expect(threadMessages(started).map(message => message.text)).toEqual(['@reviewer Is the lock needed?', 'Started a review of owner/repo#7 with your words as its focus']);
  });

  it('shows what the user’s words shared, which opens word for word', () => {
    const shared = { from: 'DEVELOPER' as const, messages: [
      { id: 'q', author: 'USER' as const, body: 'Why lock **here**?', createdAt: '2026-11-24T07:00:00Z' },
      { id: 'a', author: 'AGENT' as const, body: 'Two writers race.', createdAt: '2026-11-24T07:01:00Z' }] };
    const asked = threadMessages([item('1', 'USER', '@reviewer Do you agree?')], false, { answers: [], shares: [{ itemId: '1', ...shared }] });
    expect(asked[0].shared).toEqual(shared);
    const html = renderToStaticMarkup(<CardThread messages={asked} waiting={null} />);
    expect(html).toContain('aria-label="The reviewer also got 2 earlier messages"');
    // Closed, it is only a count.
    expect(html).not.toContain('Two writers race.');
    expect(renderToStaticMarkup(<CardThread messages={threadMessages([item('1', 'USER', '@reviewer Hi')])} waiting={null} />)).not.toContain('also got');
  });

  it('folds to one line with the count and the last message, or who is at work', () => {
    const html = renderToStaticMarkup(<ThreadLine id="card" messages={messages} waiting={null} />);
    expect(html).toContain('2 messages');
    expect(html).toContain('Assistant: The four in #7 written this month.');
    expect(html).not.toContain('role="log"');
    expect(renderToStaticMarkup(<ThreadLine id="card" messages={messages} waiting={DEV} />)).toContain('Dev agent is working on it');
    expect(renderToStaticMarkup(<ThreadLine id="card" messages={threadMessages([item('1', 'USER', askText('Why?', 'dev', 'A line'))])} waiting={null} />)).toContain('You: Why?');
  });

  it('shows every message with the line it is about, and that it is being answered', () => {
    const asked: ThreadMessage[] = [{ id: '0', mine: true, text: askText('Which one?', null, 'Failed check: catalog-tests'), at: '2026-11-24T08:00:00Z', failed: false }, ...messages];
    const html = renderToStaticMarkup(<CardThread messages={asked} waiting={ASSISTANT} />);
    expect(html).toContain('role="log"');
    expect(html).toContain('<span class="card-thread__quoted" title="Failed check: catalog-tests">Failed check: catalog-tests</span>');
    expect(html).toContain('</span>Which one?</span>');
    expect(html).toContain('<strong>four</strong>');
    expect(html).toContain('Working on it');
    expect(html).not.toContain('2 messages');
  });

  it('offers a pick’s questions only before the first question', () => {
    expect(pickQuestions({ messages: [], running: false })).toBe(PICK_QUESTIONS);
    expect(pickQuestions({ messages: [], running: true })).toEqual([]);
    expect(pickQuestions({ messages, running: false })).toEqual([]);
  });

  it('draws nothing before the first question', () => {
    expect(renderToStaticMarkup(<ThreadLine id="card" messages={[]} waiting={null} />)).toBe('');
  });
});

const asking = (active: boolean): CardAsk => ({ active, messages: [], line: active ? null : <span>2 messages</span>, thread: active ? <div>The conversation</div> : null,
  back: active ? <button type="button">Back to the card</button> : null, quote: () => {}, talk: { count: 2, last: 'Reviewer', messages: null, open: () => {} } });

describe('A card’s footer', () => {
  const footer = (scope: HoldScope | null) => renderToStaticMarkup(<HoldContext.Provider value={scope}><ActionBar onAsk={() => {}} /></HoldContext.Provider>);
  const asks = (html: string) => html.match(/>Ask</g)?.length ?? 0;

  it('offers its own Ask outside Up front, and leaves asking to Home’s composer inside', () => {
    expect(asks(footer(null))).toBe(1);
    expect(asks(footer({ hold: () => {}, ask: asking(false) }))).toBe(0);
  });

  it('puts the answer first in Up front, then Hold and Dismiss, and what to open last', () => {
    const scope: HoldScope = { hold: () => {}, holdButton: <button type="button">Hold</button>, ask: asking(false) };
    const html = renderToStaticMarkup(<HoldContext.Provider value={scope}>
      <ActionBar primary={{ id: 'approve', label: 'Approve', run: async () => {} }} secondary={[{ id: 'open-review', label: 'Open review', run: async () => {} }]} onClear={() => {}} />
    </HoldContext.Provider>);
    expect(html).toContain('class="assistant-actions is-sheet"');
    const at = (text: string) => html.indexOf(text);
    expect([at('>Approve<'), at('>Hold<'), at('Dismiss</button>'), at('assistant-spacer'), at('>Open review<')]).toEqual(
      [at('>Approve<'), at('>Hold<'), at('Dismiss</button>'), at('assistant-spacer'), at('>Open review<')].toSorted((left, right) => left - right));
    expect(at('>Approve<')).toBeGreaterThan(-1);
  });
});

describe('An agent’s card on Home', () => {
  const request: AgentRequest = { mark: ListChecks, kind: 'Task', title: 'Cache parsed manifests', open: { label: 'Open task', run: () => {} },
    facts: <span>owner/repo</span>, ask: { icon: ShieldAlert, tone: 'needs', text: 'Dev agent wants to run a command.' }, needs: 'Your OK: no allow rule covers it.',
    event: { icon: ShieldAlert, actor: 'Dev agent', action: 'asked to run a command', at: '2026-12-18T18:38:00Z', body: <code>npm run build</code> } };
  const row = (scope: HoldScope | null) => renderToStaticMarkup(<HoldContext.Provider value={scope}>
    <CardRow strip="decide" verdict="Codex asks to run a command." source="Task" evidence={<span>npm run build</span>} request={request}
      actions={<button type="button">Allow once</button>}><span>Its answer</span></CardRow>
  </HoldContext.Provider>);

  it('heads with what it is about and its ask, and ends its activity in its event, which holds what it shows over the answer', () => {
    const html = row({ hold: () => {} });
    expect(html).toContain('class="assistant-card is-sheet is-request"');
    expect(html).toContain('role="img" aria-label="Task" title="Task"');
    expect(html).toContain('<h2 class="decision-card__name" title="Task">Cache parsed manifests</h2>');
    expect(html).toContain('<p class="decision-card__question">Dev agent wants to run a command.</p>');
    expect(html).toContain('<dt>Needs you</dt><dd>Your OK: no allow rule covers it.</dd>');
    expect(html).toMatch(/aria-current="step" class="slate-tl-item slate-tl-current".*Dev agent.*asked to run a command.*class="decision-waiting">waiting/);
    expect(html).toMatch(/<div class="request-body"><code>npm run build<\/code><div class="decision-answer"><span>Its answer<\/span><button type="button">Allow once<\/button><\/div><\/div>/);
    expect(html).not.toContain('assistant-evidence');
    // Elsewhere it keeps its usual look.
    const panel = row(null);
    expect(panel).toContain('<div class="assistant-evidence"><span>npm run build</span></div>');
    expect(panel).not.toContain('decision-card__');
  });

  it('opens what it is about from its head, also while asking and after an action failed', () => {
    const failed = row({ hold: () => {}, ask: asking(true), failed: 'Couldn’t finish “Approving”: no connection' });
    expect(failed).toContain('aria-label="Open task" title="Open task"');
    expect(failed).toContain('Back to the card');
    expect(failed).toMatch(/<div class="home-fail" role="alert">.*<p>Couldn’t finish “Approving”: no connection<\/p>/);
  });

  it('shows its conversation in its answer, over the buttons', () => {
    expect(row({ hold: () => {}, ask: asking(false) })).toContain('<div class="decision-answer"><span>2 messages</span><span>Its answer</span>');
    expect(row({ hold: () => {}, ask: asking(true) })).toContain('<div class="decision-answer"><div>The conversation</div><span>Its answer</span><button type="button">Allow once</button>');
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
