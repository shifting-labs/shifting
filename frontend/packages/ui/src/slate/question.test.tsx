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
import { QuestionContext, type ContextLogLine } from './question';
import { WorkNav, type WorkItemData } from './work';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
const line = (time: string, text: string): ContextLogLine => ({ time, dateTime: `2026-12-18T${time}:00Z`, kind: 'tool', text });
const log = [...['a', 'b', 'c', 'd', 'e', 'f', 'g'].map(text => line('09:00', text)), line('10:10', 'h'), line('10:15', 'i'), line('10:19', 'j'), line('10:21', 'k')];

it('shows at least five lines before the question, its earlier steps behind a link above them, each time once', () => {
  const html = words(renderToStaticMarkup(<QuestionContext log={log} askedAt="2026-12-18T10:20:00Z" />));
  expect(html).toBe('Latest steps Show 6 earlier steps 09:00 g 10:10 h 10:15 i 10:19 j 10:21 k');
});

it('keeps every line from the window before the question', () => {
  const recent = [...log.slice(0, 7), ...['10:06', '10:08', '10:10', '10:12', '10:14', '10:16'].map(time => line(time, time))];
  expect(words(renderToStaticMarkup(<QuestionContext log={recent} askedAt="2026-12-18T10:20:00Z" />))).toContain('Show 7 earlier steps');
});

it('ends in the agent’s last message, then what others did while it waited, with what they wrote under each', () => {
  const html = words(renderToStaticMarkup(<QuestionContext log={log.slice(-2)} askedAt="2026-12-18T10:20:00Z"
    last={{ text: 'Publishing was refused.', time: '10:20', dateTime: '2026-12-18T10:20:00Z' }}
    since={{ title: 'On #12 while it waited', meta: 'others, not Dev agent', events: [
      { time: '11:05', dateTime: '2026-12-18T11:05:00Z', icon: null, actor: 'sam', action: 'commented', body: <p>Wait for my test fix.</p> },
    ] }} />));
  expect(html).toBe('Latest steps 10:19 j 10:21 k Its last message 10:20 Publishing was refused. '
    + 'On #12 while it waited others, not Dev agent 11:05 sam commented Wait for my test fix.');
});

it('draws no box when nothing led to the question', () => {
  expect(renderToStaticMarkup(<QuestionContext askedAt="2026-12-18T10:20:00Z" since={{ title: 'While it waited', events: [] }} />)).toBe('');
  expect(words(renderToStaticMarkup(<QuestionContext empty="No steps yet" />))).toBe('No steps yet');
});

it('groups work by what needs attention, counting a sub-task’s status', () => {
  const items: WorkItemData[] = [
    { id: '1', kind: 'pr', title: 'Quiet', number: 1 },
    { id: '2', kind: 'pr', title: 'Asks', number: 2, tasks: [{ kind: 'code', title: 'Fix' }], children: [{ id: '2a', kind: 'task', title: 'Check', status: 'needs-you' }] },
    { id: '3', kind: 'task', title: 'Busy', status: 'running' },
  ];
  const html = words(renderToStaticMarkup(<WorkNav items={items} mode="attention" />));
  expect(html.indexOf('Needs you 1')).toBeLessThan(html.indexOf('Running 1'));
  expect(html.indexOf('Running 1')).toBeLessThan(html.indexOf('Everything else 1 Quiet'));
  expect(words(renderToStaticMarkup(<WorkNav items={items} mode="attention" filter="nothing" />))).toContain('Quiet');
});
