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
import AssistantLine, { minutesText, splitWeek } from './AssistantLine';
import type { AgendaTargetDto, AssistantDidDto, AssistantQuietDto } from '../types';

const NOW = Date.parse('2026-12-23T12:00:00Z');
const hoursAgo = (hours: number) => new Date(NOW - hours * 3_600_000).toISOString();
const target = (kind: AgendaTargetDto['kind'], fields: Partial<AgendaTargetDto>): AgendaTargetDto =>
  ({ kind, workspaceId: 'ws', repo: null, number: null, id: null, connectionId: null, cloudId: null, ...fields });

const did = (fields: Partial<AssistantDidDto> = {}): AssistantDidDto => ({ id: 'run', title: 'Rename the retry setting', key: 'owner/repo#21', why: 'Sent its failed check to the task.',
  steps: [{ at: hoursAgo(1), text: 'A check failed on your last push' }], at: hoursAgo(1), target: null, rule: 'Hand off chores', level: 'Act', acts: 'builtin-hand-off-chores', decided: false,
  wrong: false, waitRemovedSeconds: null, ...fields });
const quiet = (id: string, hours: number, fields: Partial<AssistantQuietDto> = {}): AssistantQuietDto => ({ id, title: `Task ${id}`, key: 'owner/repo', state: null, why: `Nothing is left in ${id}.`,
  what: 'It ran the tests.', checked: [], notChecked: [], at: hoursAgo(hours), target: target('TASK', { id }), bots: false, told: false, ...fields });
const bot = (number: number, hours: number) => quiet(`pr:owner/repo#${number}`, hours, { title: `Change ${number}`, key: `owner/repo#${number}`, state: 'open', what: `Coverage of ${number}`,
  target: target('PULL', { repo: 'owner/repo', number }), bots: true });

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
const line = (rows: { did?: AssistantDidDto[]; quiet?: AssistantQuietDto[] }, free = false) =>
  renderToStaticMarkup(<AssistantLine {...splitWeek({ did: rows.did ?? [], quiet: rows.quiet ?? [] }, NOW)} now={NOW} free={free} />);

describe('The Assistant’s line on Home', () => {
  it('counts the last day and names the first with its reason', () => {
    expect(words(line({ did: [did()], quiet: [quiet('a', 2), quiet('b', 3), quiet('old', 30)] })))
      .toBe('Assistant 1 done for you 2 needed nothing from you Rename the retry setting : Sent its failed check to the task. Show');
    expect(words(line({ quiet: [quiet('a', 2)] }))).toBe('Assistant 1 needed nothing from you Task a : Nothing is left in a. Show');
  });

  it('stays away when the last day has nothing, whatever the days before had', () => {
    expect(line({ quiet: [quiet('old', 30)] })).toBe('');
  });

  it('is open while nothing waits on the user, what it did first, with what only bots wrote in one row and the days before in a fold', () => {
    const text = words(line({ did: [did({ at: hoursAgo(5) })], quiet: [quiet('a', 1), bot(31, 2), quiet('b', 3), bot(32, 4), quiet('old', 30)] }, true));
    const order = ['last 24 hours', 'Rename the retry setting', 'Task a', '2 updates by bots repo #31, repo #32', 'Task b', 'Earlier this week 1'].map(each => text.indexOf(each));
    expect(order.every(at => at >= 0)).toBe(true);
    expect(order).toEqual(order.toSorted((left, right) => left - right));
    // What the bots wrote, and the days before, show once opened.
    expect(text).not.toContain('Coverage of 31');
    expect(text).not.toContain('Task old');
  });

  it('says a wait in minutes, or hours and minutes', () => {
    expect([minutesText(20), minutesText(960), minutesText(4500)]).toEqual(['under a minute', '16 min', '1 h 15 min']);
  });
});
