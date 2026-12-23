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

const SCREENSHOTS = process.env.SHIFTING_TODAY_SCREENSHOTS !== undefined;

it('draws the pick with the plan beside it in Chromium', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-today-card-',
    entry: 'src/home/fixtures/todayCardBrowser.tsx',
    global: 'TodayCardTests',
    styles: true,
    charset: true,
    width: 960,
    height: 1100,
    timeoutMs: SCREENSHOTS ? 90_000 : undefined,
    body: `
      const results = await window.webContents.executeJavaScript('TodayCardTests.run()');
      const screenshots = process.env.SHIFTING_TODAY_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        window.webContents.debugger.attach('1.3');
        for (const theme of ['light', 'dark']) {
          // A hidden window does not follow the system theme; the page's media query is emulated instead.
          await window.webContents.debugger.sendCommand('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: theme }] });
          for (const name of ['day', 'open', 'piece', 'running', 'narrow', 'first', 'outside', 'aim', 'finished']) {
            await window.webContents.executeJavaScript('TodayCardTests.preview(' + JSON.stringify(name) + ')');
            await new Promise(resolve => setTimeout(resolve, 150));
            await writeFile(join(screenshots, 'card-' + name + '-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          }
        }
      }
    `,
  });
  expect(results).toHaveLength(9);
  expect(results.filter(result => result.error !== undefined)).toEqual([]);
}, deadline(SCREENSHOTS ? 120_000 : 30_000));
