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
import { runBrowserFixture, type ScenarioResult } from './fixtures/browserFixture';

it('goes through what was used last with ⌃Tab', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-used-last-', entry: 'src/fixtures/usedLastBrowser.tsx', global: 'UsedLast', styles: true, width: 1280, height: 800, timeoutMs: 40_000,
  });
  expect(results).toEqual(['nothing to go to', 'quick press', 'web page', 'switch button', 'the list', 'staying and a lost key', 'closed pages, the pointer and cards', 'tasks'].map(name => ({ name })));
}, 90_000);
