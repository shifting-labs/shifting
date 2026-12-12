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
import { deadline, runBrowserFixture, type ScenarioResult } from './fixtures/browserFixture';

it('moves, pins and mutes pages, groups them by space, names icons and pops the column out', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-browser-rail-', entry: 'src/fixtures/browserRail.tsx', global: 'BrowserRail',
    styles: true, width: 900, height: 700,
    // :focus-visible needs a focused window, which a hidden fixture window never is.
    body: `
      window.webContents.debugger.attach('1.3');
      await window.webContents.debugger.sendCommand('Emulation.setFocusEmulationEnabled', { enabled: true });
      const results = await window.webContents.executeJavaScript('BrowserRail.run()');
    `,
  });
  expect(results).toHaveLength(16);
  expect(results.filter(result => result.error)).toEqual([]);
}, deadline(30_000));
