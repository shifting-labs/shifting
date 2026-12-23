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

const SCREENSHOTS = process.env.SHIFTING_ASSISTANT_SCREENSHOTS !== undefined;

it('asks from the bar at the top right, picks items and repositories, queues and stops replies, draws lists, follows opens, completes tasks, creates drafted Epics, reports what its tasks raised, keeps rule receipts apart, opens Growth and Finished on Home, and answers in Home’s cards', async () => {
  const results = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-assistant-',
    entry: 'src/assistant/fixtures/assistantBrowser.tsx',
    global: 'AssistantTests',
    styles: true,
    width: 1000,
    height: 800,
    // The scenarios take about 30 s on a developer Mac, past the fixture's 20 s default.
    timeoutMs: SCREENSHOTS ? 150_000 : 60_000,
    body: `
      // A hidden window has no focus, and the words box shows its words until focus puts the caret in them.
      window.webContents.debugger.attach('1.3');
      await window.webContents.debugger.sendCommand('Emulation.setFocusEmulationEnabled', { enabled: true });
      // As on a Mac with Reduce Motion, which CI's has: the bar folds at once, so each scenario reads it right after. One scenario turns
      // motion back on in the page to watch the fold.
      await window.webContents.debugger.sendCommand('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
      const results = await window.webContents.executeJavaScript('AssistantTests.run()');
      const screenshots = process.env.SHIFTING_ASSISTANT_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        // Tall enough for a whole Home card; the scenarios above ran at the usual size.
        window.setContentSize(1200, 1900);
        for (const theme of ['light', 'dark']) {
          // A hidden window does not follow the system theme; the page's media query is emulated instead.
          await window.webContents.debugger.sendCommand('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: theme },
            { name: 'prefers-reduced-motion', value: 'reduce' }] });
          await window.webContents.executeJavaScript('AssistantTests.showPreview()');
          await writeFile(join(screenshots, 'assistant-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          for (const name of ['files-bar', 'files-sent', 'files-card', 'landing', 'medal', 'running', 'upfront', 'upfront-today', 'upfront-approval', 'upfront-moveup', 'upfront-delivered', 'upfront-stuck', 'upfront-checks', 'upfront-request', 'upfront-week', 'upfront-aside', 'upfront-ask', 'upfront-queue', 'upfront-reply', 'upfront-history', 'upfront-timeline', 'upfront-merged', 'upfront-chore', 'upfront-finished', 'ask-who', 'ask-automation', 'ask-narrow', 'ask-approval', 'ask-reply', 'ask-line', 'code-reply', 'code-changes', 'comment-list', 'comment-open', 'comment-talk', 'comment-evidence', 'comment-narrow', 'thread-open', 'thread-narrow', 'share-note', 'share-off', 'share-sent', 'share-narrow', 'share-fresh', 'share-thread', 'updates', 'upfront-caught', 'handled-line', 'handled-open', 'handled-narrow', 'handled-free', 'handled-told', 'upfront-changes', 'upfront-moved']) {
            await window.webContents.executeJavaScript('AssistantTests.showViewPreview(' + JSON.stringify(name) + ')');
            await writeFile(join(screenshots, 'assistant-view-' + name + '-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          }
          for (const style of ['ROWS', 'CARDS', 'TIMELINE', 'tasks', 'draft', 'receipts', 'reports', 'history']) {
            await window.webContents.executeJavaScript('AssistantTests.showListPreview(' + JSON.stringify(style) + ')');
            await writeFile(join(screenshots, 'assistant-list-' + style.toLowerCase() + '-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
          }
          await window.webContents.executeJavaScript('AssistantTests.showRulesPreview()');
          await writeFile(join(screenshots, 'assistant-rules-' + theme + '.png'), (await window.webContents.capturePage()).toPNG());
        }
      }
    `,
  });
  expect(results.filter(result => result.error !== undefined)).toEqual([]);
  expect(results).toHaveLength(73);
}, deadline(SCREENSHOTS ? 180_000 : 80_000));
