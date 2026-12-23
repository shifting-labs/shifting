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
import { describe, expect, it } from 'vitest';
import type { AgendaItemDto, WaitingDto } from '../types';
import { requestAsk } from './requestAsk';

const card = (group: WaitingDto['group'], action: AgendaItemDto['action'], fixable = false, kind: AgendaItemDto['target']['kind'] = 'PULL'): WaitingDto =>
  ({ group, checks: null, fixable, chore: false, item: { action, author: 'sam', target: { kind } } } as unknown as WaitingDto);

describe('What a request card asks', () => {
  it('says whose review is late, and asks to do it now', () => {
    expect(requestAsk(card('people', 'review'))).toBe('sam still waits for your review. Do it now?');
  });

  it('follows the button: a drafted reply is sent, whatever else the card could do', () => {
    expect(requestAsk(card('people', 'reply'), { drafted: true, from: 'riley' })).toBe('Send this reply to riley? You can change it first.');
    expect(requestAsk(card('people', 'reply'), { inThread: true, from: 'riley' })).toBe('Write a reply to riley.');
    expect(requestAsk(card('people', 'reply'))).toBe('Open it and reply.');
    expect(requestAsk(card('people', 'reply'), { fyi: true })).toBe('You don’t need to do anything.');
  });

  it('offers an agent’s fix only where the card has the button', () => {
    expect(requestAsk(card('work', 'reply', true))).toBe('Should an agent fix what the review asks for?');
    expect(requestAsk(card('work', 'reply'))).toBe('Open it and answer the review.');
    expect(requestAsk(card('work', 'rerun', true))).toBe('Run the failed checks again, or let an agent fix them?');
    expect(requestAsk(card('work', 'rerun'))).toBe('Run the failed checks again?');
    expect(requestAsk(card('people', 'start', false, 'JIRA'))).toBe('Should an agent start on this ticket?');
  });
});
