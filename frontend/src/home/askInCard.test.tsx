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
import { ShieldAlert } from 'lucide-react';
import { describe, expect, it, vi } from 'vitest';
import { ActionBar, CardRow } from '../assistant/Cards';
import type { AgentEventEnvelope } from '../agents/events';
import type { AssistantItemDto } from '../types';
import { HoldContext, type HoldScope } from './hold';
import {
  ASSISTANT, AskContext, AskPill, CardComposer, CardThread, DEV, PICK_QUESTIONS, askAfter, pickQuestions, readAnswer, threadMessages, type Ask, type ThreadMessage,
} from './askInCard';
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
    // The note that the words were sent is not an answer: the thread shows who is at work, then what it said.
    expect(threadMessages(sent).map(message => message.text)).toEqual(['@dev Are the comments reasonable?']);
    expect(threadMessages(sent, false, { 2: { ended: false, text: null, at: null } }).map(message => message.text)).toEqual(['@dev Are the comments reasonable?']);
    expect(threadMessages(sent, false, { 2: { ended: true, text: null, at: null } }).map(message => message.text))
      .toEqual(['@dev Are the comments reasonable?', 'Started the dev agent: “Share metadata”']);
    const answered = threadMessages(sent, false, { 2: { ended: true, text: 'Both are **reasonable**.', at: '2026-11-24T08:05:00Z' } });
    expect(answered.map(message => [message.mine, message.text, message.from?.name])).toEqual([[true, '@dev Are the comments reasonable?', undefined], [false, 'Both are **reasonable**.', 'Dev agent']]);
    const html = renderToStaticMarkup(<CardThread messages={answered} active waiting={DEV} answerer={ASSISTANT} />);
    expect(html).toContain('card-thread__tile is-dev');
    expect(html).toContain('<strong>reasonable</strong>');
    expect(html).toContain('Dev agent is working…');
    expect(html).not.toContain('Assistant is replying…');
  });

  it('shows the reviewer’s answer in place of the note that the words were sent', () => {
    const target = { kind: 'REVIEW', workspaceId: 'ws', repo: null, number: null, id: 'review-1', connectionId: null, cloudId: null } as const;
    const receipt = { operation: 'REPLY_TO_TASK', outcome: 'DONE', detail: null, page: null, fix: null, words: '@reviewer Is the lock needed?', turnId: null, target } as const;
    const sent = [item('1', 'USER', '@reviewer Is the lock needed?'), { ...item('2', 'RECEIPT', 'Sent to the reviewer'), receipt }];
    expect(threadMessages(sent).map(message => message.text)).toEqual(['@reviewer Is the lock needed?']);
    expect(threadMessages(sent, false, { 2: { ended: true, text: 'No, the caller **holds** it.', at: '2026-11-24T08:05:00Z' } }).map(message => [message.text, message.from?.name]))
      .toEqual([['@reviewer Is the lock needed?', undefined], ['No, the caller **holds** it.', 'Reviewer']]);
    // Words that started the review are answered by the review, so their note stays.
    const started = [sent[0], { ...item('2', 'RECEIPT', 'Started a review of owner/repo#7 with your words as its focus'), receipt: { ...receipt, operation: 'START_TASK' } as const }];
    expect(threadMessages(started).map(message => message.text)).toEqual(['@reviewer Is the lock needed?', 'Started a review of owner/repo#7 with your words as its focus']);
  });

  it('finds the reviewer’s turn by the words sent, once the reviewer rests', async () => {
    const event = (sequence: number, turnId: string, at: string, type: string, payload: unknown): AgentEventEnvelope => ({ schemaVersion: 2, eventId: `e${sequence}`, sequence,
      taskId: 'review-task', turnId, occurredAt: at, type, payload,
      source: { providerThreadId: null, parentProviderThreadId: null, logicalAgentPath: null, providerTurnId: null, providerItemId: `e${sequence}`, providerEventId: null } }) as AgentEventEnvelope;
    const turn = (first: number, turnId: string, at: string, answer: string) => [
      event(first, turnId, at, 'lifecycle', { phase: 'TURN_STARTED', message: 'Turn started' }),
      event(first + 1, turnId, at, 'user_message', { text: 'Is the lock needed?', attachments: [], deliveryKind: 'TURN' }),
      event(first + 2, turnId, at, 'assistant_message', { messageKind: 'ANSWER', phase: 'FINAL', text: answer }),
      event(first + 3, turnId, at, 'lifecycle', { phase: 'TURN_COMPLETED', message: 'Turn completed' }),
    ];
    // The same words asked an hour before this send are another turn's.
    let events = [...turn(1, 'before', '2026-11-24T07:00:00Z', 'It was then.'), ...turn(5, 'asked', '2026-11-24T08:00:01Z', 'No, the caller holds it.')];
    const review = { task: { id: 'review-task' }, activeTurn: null as { id: string } | null, queuedInputIds: [] as string[] };
    vi.stubGlobal('window', { bridge: { getAgentReview: async () => review,
      readAgentHistory: async () => ({ events, firstSequence: 1, lastSequence: events.length, beforeCursor: null, afterCursor: null, latestSequence: events.length }) } });
    try {
      const sent = { receipt: '2', reviewId: 'review-1', words: 'Is the lock needed?', since: '2026-11-24T08:00:02Z' };
      expect(await readAnswer(sent)).toEqual({ ended: true, text: 'No, the caller holds it.', at: '2026-11-24T08:00:01Z' });
      review.activeTurn = { id: 'asked' };
      expect(await readAnswer(sent)).toEqual({ ended: false, text: null, at: null });
      // Behind a turn that has ended, the words still wait in the queue; with nothing queued, their turn is out of reach.
      review.activeTurn = null;
      events = events.slice(0, 4);
      review.queuedInputIds = ['queued-1'];
      expect((await readAnswer(sent)).ended).toBe(false);
      review.queuedInputIds = [];
      expect(await readAnswer(sent)).toEqual({ ended: true, text: null, at: null });
    }
    finally { vi.unstubAllGlobals(); }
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

  it('puts the Ask box first in Up front, then the answer, Hold and Dismiss, and what to open last', () => {
    const scope: HoldScope = { hold: () => {}, holdButton: <button type="button">Hold</button>,
      ask: { active: false, pill: <AskPill id="c" placeholder="Ask about this…" />, thread: null, composer: null } };
    const html = renderToStaticMarkup(<HoldContext.Provider value={scope}>
      <ActionBar primary={{ id: 'approve', label: 'Approve', run: async () => {} }} secondary={[{ id: 'open-review', label: 'Open review', run: async () => {} }]} onClear={() => {}} />
    </HoldContext.Provider>);
    expect(html).toContain('class="assistant-actions is-sheet"');
    const at = (text: string) => html.indexOf(text);
    expect([at('upfront-ask'), at('>Approve<'), at('>Hold<'), at('Dismiss</button>'), at('assistant-spacer'), at('>Open review<')]).toEqual(
      [at('upfront-ask'), at('>Approve<'), at('>Hold<'), at('Dismiss</button>'), at('assistant-spacer'), at('>Open review<')].toSorted((left, right) => left - right));
    expect(at('upfront-ask')).toBeGreaterThan(-1);
  });
});

describe('A card as a sheet in Up front', () => {
  const row = (scope: HoldScope | null) => renderToStaticMarkup(<HoldContext.Provider value={scope}>
    <CardRow verdict="Submit your review. 1 finding." source="PR #42 Add rate limits per API key · owner/repo" evidence={<span>6/6 files</span>} />
  </HoldContext.Provider>);

  it('says what it is and what it is about, then its title, its verdict and its evidence', () => {
    const html = row({ hold: () => {}, brief: { source: 'repo#42', title: 'Add rate limits per API key' } });
    expect(html).toContain('class="assistant-card is-sheet"');
    expect(html).toContain('<span class="home-head__kind">Result</span>');
    // The header names the pull request by its key; everything else about it stays on hover.
    expect(html).toContain('<span class="home-head__source" title="PR #42 Add rate limits per API key · owner/repo">repo#42</span>');
    expect(html).toContain('<h3 class="sheet__title">Add rate limits per API key</h3>');
    expect(html).toContain('<p class="sheet__verdict assistant-card__verdict">Submit your review. 1 finding.</p><div class="assistant-evidence"><span>6/6 files</span></div>');
  });

  it('shows its own kind and middle on Home, and its usual look elsewhere', () => {
    const card = <CardRow verdict="Codex asks to run a command." source="Task" evidence={<span>mvn test</span>} state={<span>Approval</span>}
      home={{ kind: { label: 'Approval', icon: ShieldAlert, tone: 'warning' }, body: <code>mvn test</code> }} />;
    const home = renderToStaticMarkup(<HoldContext.Provider value={{ hold: () => {} }}>{card}</HoldContext.Provider>);
    expect(home).toContain('class="home-head__tile is-warning"');
    expect(home).toContain('<span class="home-head__kind">Approval</span>');
    expect(home).toContain('<code>mvn test</code>');
    expect(home).not.toContain('assistant-evidence');
    const panel = renderToStaticMarkup(card);
    expect(panel).toContain('<div class="assistant-evidence"><span>mvn test</span></div>');
    expect(panel).not.toContain('home-head');
  });

  it('opens its pull request from the title and the number, also while asking and after an action failed', () => {
    const open = () => {};
    const brief = { source: 'repo#42', title: 'Add rate limits per API key', open };
    const buttons = ['<button type="button" class="home-head__source pick-number" title="PR #42 Add rate limits per API key · owner/repo · Open it here">repo#42</button>',
      '<h3 class="sheet__title"><button type="button" class="pick-open" title="Open it here">Add rate limits per API key</button></h3>'];
    const asked: HoldScope = { hold: () => {}, brief, ask: { active: true, pill: null, thread: null, composer: <textarea /> } };
    const failed: HoldScope = { hold: () => {}, brief, failed: 'Couldn’t finish “Submitting”: no connection' };
    for (const scope of [{ hold: () => {}, brief }, asked, failed]) {
      const html = row(scope);
      for (const button of buttons) expect(html).toContain(button);
    }
    expect(row(failed)).toContain('<p class="assistant-card__fail" role="alert">Couldn’t finish “Submitting”: no connection</p>');
    // With no title to lead with, the header still opens what the card is about.
    expect(row({ hold: () => {}, brief: { source: 'Rename the retry setting', open } })).toContain('>Rename the retry setting</button>');
  });

  it('takes the verdict as its title when the card names no pull request, and stays a plain card outside Home', () => {
    const html = row({ hold: () => {} });
    expect(html).toContain('<h3 class="sheet__title assistant-card__verdict">Submit your review. 1 finding.</h3>');
    expect(html).not.toContain('sheet__verdict');
    expect(row(null)).toContain('class="assistant-card__verdict"');
    expect(row(null)).not.toContain('sheet__');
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
