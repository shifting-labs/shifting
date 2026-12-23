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
import { expect, it } from 'vitest';
import type { ChatMessage } from '@shifting/remote/contracts';
import { prDetail, timelineActivity } from '../pulls/fixtures/pullRequest';
import { mentions, reviewLines } from './reviewLines';
import { excerpt, Marked } from './search';

const SAM = { id: 1003, login: 'sam-example' };
const say = (number: number, text: string): ChatMessage => ({ id: `message-${number}`, number, change: number, from: SAM, text, sentAt: number * 1000, deleted: false, reaches: [], reactions: [] });

it('marks each word of a search, as it’s typed, and starts a long message near the first', () => {
  const marked = (text: string, query: string) => renderToStaticMarkup(<Marked text={text} query={query} />);
  expect(marked('Backoff, then back off', 'back backoff')).toBe('<mark>Backoff</mark>, then <mark>back</mark> off');
  expect(marked('a+b (or a*b)', 'A+B')).toBe('<mark>a+b</mark> (or a*b)');
  expect(marked('as it is', ' ')).toBe('as it is');
  const long = say(1, 'Please put **full jitter** on top of the backoff, not instead');
  expect(excerpt(long, 'backoff', 20)).toBe('…on top of the backoff, not instead');
  expect(excerpt(long, 'please', 20)).toBe('Please put full jitter on top of the backoff, not instead');
  expect(excerpt(say(1, 'See [the plan](https://example.com/backoff)'), 'backoff', 60)).toBe('See [the plan](https://example.com/backoff)');
  expect(excerpt(say(1, `${'x'.repeat(80)}backoff`), 'backoff', 20)).toBe('…backoff');
});

it('looks through each message for links once, however many come after it', () => {
  const read: number[] = [];
  const counted = (number: number, text: string): ChatMessage => ({ ...say(number, ''), get text() { read.push(number); return text; } });
  const one = counted(1, 'See harbor/mirror#481');
  expect([...mentions([one, counted(2, 'And harbor/mirror#482')]).keys()]).toEqual(['harbor/mirror#481', 'harbor/mirror#482']);
  // An edited one is another object.
  expect([...mentions([one, counted(2, 'No, harbor/mirror#483'), counted(3, 'Right')]).keys()]).toEqual(['harbor/mirror#481', 'harbor/mirror#483']);
  expect(read).toEqual([1, 2, 2, 3]);
});

it('tells what happened to a pull request after the chat first mentioned it', () => {
  const messages = [say(10, 'Morning'), say(20, 'See harbor/mirror#482'), say(30, 'And https://github.com/harbor/mirror/pull/482 again, `harbor/mirror#9` not')];
  const review = (at: number, actor: string, state: string, more = {}) => timelineActivity({ eventType: 'reviewed', actor, timestamp: new Date(at * 1000).toISOString() }, { state, ...more });
  const detail = prDetail({ repo: 'harbor/mirror', number: 482, state: 'merged', mergedAt: '2026-12-21T17:20:00Z', recentActivity: [
    timelineActivity({ eventType: 'merged', actor: 'dana-example', timestamp: new Date(50_000).toISOString() }), review(15, 'kim-example', 'CHANGES_REQUESTED'), review(25, 'kim-example', 'changes_requested'),
    review(35, 'kim-example', 'COMMENTED'), review(40, 'kim-example', 'APPROVED'), review(45, 'lee-example', 'APPROVED', { authorCanPush: false }), timelineActivity()] });
  const lines = (topic?: string, until?: number) => reviewLines(mentions(messages, topic), ({ number }) => number === 482 ? { kind: 'pull', detail } : undefined, until).map(({ who, did, at, uncounted }) => [who, did, at / 1000, uncounted]);
  expect(lines()).toEqual([['kim-example', 'CHANGES_REQUESTED', 25, false], ['kim-example', 'APPROVED', 40, false], ['lee-example', 'APPROVED', 45, true], ['dana-example', 'MERGED', 50, false]]);
  // A topic about it tells everything since it started; a stretch further back only what came before its end.
  expect(lines('harbor/mirror#482 Cap the wait').map(([, , at]) => at)).toEqual([15, 25, 40, 45, 50]);
  expect(lines(undefined, 41_000).map(([, , at]) => at)).toEqual([25, 40]);
});
