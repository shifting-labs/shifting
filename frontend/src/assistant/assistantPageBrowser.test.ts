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

const SCREENSHOTS = process.env.SHIFTING_ASSISTANT_PAGE_SCREENSHOTS !== undefined;

it('reads a conversation as a page, replies there, lists conversations by day and starts a new one', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-assistant-page-',
    entry: 'src/assistant/fixtures/assistantPageBrowser.tsx',
    global: 'AssistantPageTests',
    styles: true,
    width: 1280,
    height: 800,
    timeoutMs: SCREENSHOTS ? 60_000 : 30_000,
    body: `
      const results = await window.webContents.executeJavaScript('AssistantPageTests.run()');
      const screenshots = process.env.SHIFTING_ASSISTANT_PAGE_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        for (const theme of ['green-dark', 'green-light']) {
          for (const name of ['page', 'list']) {
            await window.webContents.executeJavaScript('AssistantPageTests.showPreview(' + JSON.stringify(name) + ', ' + JSON.stringify(theme) + ')');
            await writeFile(join(screenshots, 'assistant-page-' + name + '-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          }
        }
      }
    `,
  });
  expect(results.filter(result => result.error !== undefined)).toEqual([]);
  expect(results).toHaveLength(4);
}, deadline(SCREENSHOTS ? 90_000 : 45_000));
