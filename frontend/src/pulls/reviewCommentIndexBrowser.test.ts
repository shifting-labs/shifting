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
import { runBrowserFixture, deadline, type ScenarioResult } from '../fixtures/browserFixture';

it('lists each open conversation of a PR and its review once, and goes to it', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-comment-index-', entry: 'src/pulls/fixtures/reviewCommentIndexBrowser.tsx',
    global: 'ReviewCommentIndexTests', styles: true, width: 1000, height: 800,
  });
  expect(results).toHaveLength(4);
  expect(results.filter(result => result.error !== undefined)).toEqual([]);
}, deadline(30_000));
