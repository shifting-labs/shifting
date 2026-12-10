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
import { deadline, runBrowserFixture, type ScenarioResult } from '../fixtures/browserFixture';

it('shows starred pages in their slots, opens and removes them from the keyboard, and grays what waits', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-starred-box-', entry: 'src/starred/fixtures/starredBoxBrowser.tsx', global: 'StarredBoxTests', styles: true,
  });
  expect(results.filter(result => result.error)).toEqual([]);
  expect(results).toHaveLength(5);
}, deadline(30_000));
