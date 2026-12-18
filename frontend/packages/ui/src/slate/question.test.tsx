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

it('shows at least five lines before the question, then what came after it', () => {
  const html = words(renderToStaticMarkup(<QuestionContext log={log} askedAt="2026-12-18T10:20:00Z" total={40} />));
  expect(html).toBe('Latest activity 09:00 f g 10:10 h 10:15 i 10:19 j New since it asked 10:21 k Show 5 earlier lines All 40 events in the task');
});

it('keeps every line from the window before the question, and three lines when brief', () => {
  const recent = [...log.slice(0, 7), ...['10:06', '10:08', '10:10', '10:12', '10:14', '10:16'].map(time => line(time, time))];
  expect(words(renderToStaticMarkup(<QuestionContext log={recent} askedAt="2026-12-18T10:20:00Z" />))).toContain('Show 7 earlier lines');
  expect(words(renderToStaticMarkup(<QuestionContext log={recent} askedAt="2026-12-18T10:20:00Z" density="brief" />))).toContain('Show 10 earlier lines');
});

it('groups work by what needs attention, counting a sub-task’s status', () => {
  const items: WorkItemData[] = [
    { id: '1', kind: 'pr', title: 'Quiet', number: 1 },
    { id: '2', kind: 'pr', title: 'Asks', number: 2, tasks: [{ kind: 'code', title: 'Fix', subtasks: [{ kind: 'review', title: 'Check', status: 'needs-you' }] }] },
    { id: '3', kind: 'task', title: 'Busy', status: 'running' },
  ];
  const html = words(renderToStaticMarkup(<WorkNav items={items} mode="attention" />));
  expect(html.indexOf('Needs you 1')).toBeLessThan(html.indexOf('Running 1'));
  expect(html.indexOf('Running 1')).toBeLessThan(html.indexOf('Everything else 1 Quiet'));
  expect(words(renderToStaticMarkup(<WorkNav items={items} mode="attention" filter="nothing" />))).toContain('Quiet');
});
