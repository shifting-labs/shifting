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

it('renders local descriptions and newest-first timeline Markdown with titled pull links and hover cards', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-work-markdown-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.markdownHistory()");' })).toBe(true);
}, deadline(30_000));

it('lists every source under one row of tabs and creates local work, issues and drafts', async () => {
  const result = await runBrowserFixture({ prefix: 'shifting-unified-work-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: `const results = await window.webContents.executeJavaScript('UnifiedWorkTests.run()');
      require('node:fs').writeFileSync('/tmp/shifting-unified-work.png', (await window.webContents.capturePage()).toPNG());` });
  expect(result).toEqual({ sources: 4, publications: 2, count: 5 });
}, deadline(30_000));

it('marks open and closed local work Finished with retry, pending protection and reopening', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-finish-work-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.finishLocalWork()");' })).toBe(true);
}, deadline(30_000));

it('marks local Epics, assigns work and preserves their identity through publication', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-local-epic-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.localEpic()");' })).toBe(true);
}, deadline(30_000));

it('scrolls expanded local Epic suggestions in the detail pane, modal and full screen', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-local-epic-scroll-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.localEpicScrolling()");' })).toBe(true);
}, deadline(30_000));

it('links local, GitHub and Jira context without changing ownership, Epic membership or blockers', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-work-context-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.contextLinks()");' })).toBe(true);
}, deadline(30_000));

it('pages every watched repository\'s open issues on Home and shows no Jira without an account', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-home-issues-', entry: 'src/workitems/fixtures/workItemsBrowser.tsx', global: 'UnifiedWorkTests',
    styles: true, charset: true, width: 1280, height: 850,
    body: 'const results = await window.webContents.executeJavaScript("UnifiedWorkTests.homeIssues()");' })).toBe(true);
}, deadline(30_000));
