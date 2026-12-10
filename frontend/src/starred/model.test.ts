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
import { expect, it } from 'vitest';
import { fadeOf, longAge, parseCard, shortAge, starKey } from './model';

const NOW = Date.parse('2026-12-10T12:00:00Z');
const ago = (minutes: number) => new Date(NOW - minutes * 60_000).toISOString();
const DAY = 24 * 60;

it('says how long ago, short on the card and in words on hover', () => {
  expect([0.5, 5, 180, 1.5 * DAY, 12 * DAY, 44 * DAY, 60 * DAY, 400 * DAY].map(minutes => shortAge(ago(minutes), NOW)))
    .toEqual(['now', '5m', '3h', '1d', '12d', '44d', '2mo', '1y']);
  expect([0.5, 1, 180, 1.5 * DAY, 12 * DAY, 60 * DAY].map(minutes => longAge(ago(minutes), NOW)))
    .toEqual(['just now', '1 minute ago', '3 hours ago', 'yesterday', '12 days ago', '2 months ago']);
});

it('grays a card from a week without a visit until it is fully gray at 30 days', () => {
  expect([0, 6, 7, 18.5, 30, 41].map(days => Number(fadeOf(ago(days * DAY), NOW).toFixed(2)))).toEqual([0, 0, 0, 0.5, 1, 1]);
});

it('keys a page by what it is, and keeps a pull request\'s author and state only on a pull request', () => {
  expect(starKey({ kind: 'circle', accountId: 3, circleId: 'c1' })).toBe('circle:3:c1');
  expect(parseCard({ target: { kind: 'pull', repo: 'owner/repo', number: 4 }, title: ' Fix ', meta: 'owner/repo #4', author: { login: 'octo' }, state: 'merged' }))
    .toEqual({ target: { kind: 'pull', repo: 'owner/repo', number: 4 }, title: 'Fix', meta: 'owner/repo #4', author: { login: 'octo', avatarUrl: null }, state: 'merged' });
  expect(parseCard({ target: { kind: 'page', page: 'slack' }, title: 'Slack', meta: 'Example', author: { login: 'octo' }, state: 'open' }))
    .toEqual({ target: { kind: 'page', page: 'slack' }, title: 'Slack', meta: 'Example' });
  expect(() => parseCard({ target: { kind: 'pull', repo: 'no-slash', number: 4 }, title: 'x' })).toThrow();
});
