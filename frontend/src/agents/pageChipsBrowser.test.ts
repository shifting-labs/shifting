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
import { runBrowserFixture, deadline } from '../fixtures/browserFixture';

it('shows what web pages attached as chips in task composers and sent messages', async () => {
  const result = await runBrowserFixture<string>({ prefix: 'shifting-page-chips-', entry: 'src/agents/fixtures/pageChipsBrowser.tsx',
    global: 'PageChipsTests', styles: true, charset: true, width: 1280, height: 900, timeoutMs: 30_000 });
  expect(result).toBe('a task composer shows page chips and sends their lines; a model without pictures refuses a page picture; '
    + 'a new task takes a page and sends its text with it; a composer takes the user’s own files');
}, deadline(45_000));
