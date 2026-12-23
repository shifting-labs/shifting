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

import { afterAll, beforeAll, expect, it } from 'vitest';
import { buildBrowserFixture, deadline } from '../fixtures/browserFixture';

let fixture: Awaited<ReturnType<typeof buildBrowserFixture>>;
beforeAll(async () => {
  fixture = await buildBrowserFixture({
    prefix: 'shifting-unified-work-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, width: 1280, height: 850,
  });
}, deadline(30_000));
afterAll(() => fixture?.dispose());

it('lists every source under one row of tabs and creates local work and issues', async () => {
  expect(await fixture.run()).toEqual({ sources: 4, publications: 2, count: 5 });
}, deadline(30_000));

it.each([
  ['renders local descriptions and newest-first timeline Markdown with titled pull links and hover cards', 'markdownHistory'],
  ['marks open and closed local work Finished with retry, pending protection and reopening', 'finishLocalWork'],
  ['marks local Epics, assigns work and preserves their identity through publication', 'localEpic'],
  ['scrolls expanded local Epic suggestions in the detail pane, modal and full screen', 'localEpicScrolling'],
  ['links local, GitHub and Jira context without changing ownership, Epic membership or blockers', 'contextLinks'],
  ['talks an issue through with the agent, and creates it only once the user confirms the draft', 'agentIssue'],
  ['finds issues with work by label and author, keeps one row once pushed, and keeps the tab an issue opens in', 'trackedIssues'],
  ['pages every watched repository\'s open issues on Home and shows no Jira without an account', 'homeIssues'],
])('%s', async (_name, scenario) => {
  expect(await fixture.run<boolean>({
    body: `const results = await window.webContents.executeJavaScript('UnifiedWorkTests.${scenario}()');`,
  })).toBe(true);
}, deadline(30_000));
