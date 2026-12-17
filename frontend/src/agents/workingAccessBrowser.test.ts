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
import { deadline, runBrowserFixture } from '../fixtures/browserFixture';

it('keeps a quick visit to linked work across renderer restarts without extending it on polls', async () => {
  expect(await runBrowserFixture<boolean>({
    prefix: 'shifting-working-access-', entry: 'src/agents/fixtures/workingAccessBrowser.tsx', global: 'WorkingAccessTests',
    body: `
      await window.webContents.executeJavaScript('WorkingAccessTests.open()');
      await window.loadURL(window.webContents.getURL());
      const results = await window.webContents.executeJavaScript('WorkingAccessTests.resume()');
    `,
  })).toBe(true);
}, deadline(30_000));
