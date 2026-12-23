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

const SCREENSHOTS = process.env.SHIFTING_MY_WORK_SCREENSHOTS !== undefined;

it('groups My work by status, acts with Undo, replies in place and moves Jira tickets in Chromium', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-my-work-',
    entry: 'src/home/fixtures/myWorkBrowser.tsx',
    global: 'MyWorkTests',
    styles: true,
    width: 1200,
    height: 700,
    timeoutMs: SCREENSHOTS ? 60_000 : undefined,
    body: `
      const results = await window.webContents.executeJavaScript('MyWorkTests.run()');
      const screenshots = process.env.SHIFTING_MY_WORK_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        window.webContents.debugger.attach('1.3');
        const only = process.env.SHIFTING_MY_WORK_ONLY;
        for (const [name, show] of [['my-work', 'showPreview()'], ...['conflicts', 'checks', 'open'].map(which => ['stuck-' + which, 'showStuck("' + which + '")']), ...['top', 'end', 'pull'].map(which => ['issue-' + which, 'showIssue("' + which + '")']), ['jira', 'showJira("list")'], ['jira-out', 'showJira("out")'], ['jira-start', 'showJira("start")'],
          ...['details', 'corner', 'both', 'answers', 'sent', 'approval', 'finished', 'working'].map(which => ['ask-' + which, 'showAsk("' + which + '")'])].filter(([name]) => !only || name.startsWith(only))) {
          await window.webContents.executeJavaScript('MyWorkTests.' + show);
          for (const theme of ['light', 'dark']) {
            await window.webContents.debugger.sendCommand('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: theme }] });
            // The amber edge of a question takes a second and a half to draw.
            await new Promise(resolve => setTimeout(resolve, name.startsWith('ask-') && theme === 'light' ? 1800 : 400));
            await writeFile(join(screenshots, name + '-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          }
        }
      }
    `,
  });
  expect(results).toHaveLength(23);
  expect(results.filter(result => result.error !== undefined)).toEqual([]);
}, deadline(SCREENSHOTS ? 70_000 : 30_000));
