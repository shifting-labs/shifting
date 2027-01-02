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
import { testBrowserScenarios } from './fixtures/browserScenarios';

testBrowserScenarios([
  {
    name: 'answers CI approvals, approves the squash and confirms abort in a cherry-pick task in Chromium',
    expected: 8, timeout: 30_000,
    fixture: {
      prefix: 'shifting-cherry-pick-task-',
      entry: 'src/commits/fixtures/cherryPickTaskBrowser.tsx',
      global: 'CherryPickTaskTests',
      styles: true,
      width: 1200,
      height: 800,
    },
  },
  {
    name: 'browses the repo line, cherry-picks and backports a merged pull request in Chromium',
    expected: 11, timeout: 30_000,
    fixture: {
      prefix: 'shifting-commits-repo-line-',
      entry: 'src/commits/fixtures/repoLineBrowser.tsx',
      global: 'RepoLineTests',
      styles: true,
      width: 1200,
      height: 800,
    },
  },
  {
    name: 'shares safe keyboard submission across message composers',
    expected: 12, timeout: 120_000,
    fixture: {
      prefix: 'shifting-composer-', entry: 'src/fixtures/composerBrowser.tsx', global: 'ComposerTests', styles: true, timeoutMs: 60_000,
    },
  },
  {
    name: 'handles attention visits, actions, global pins and timed reminders in Chromium',
    expected: 14, timeout: 70_000,
    fixture: {
      prefix: 'shifting-attention-lifecycle-',
      entry: 'src/home/fixtures/attentionLifecycleBrowser.tsx',
      global: 'AttentionLifecycleTests',
      styles: true,
      charset: true,
      width: 1300,
      height: 900,
      body: `
      const results = await window.webContents.executeJavaScript('AttentionLifecycleTests.run()');
      const screenshots = process.env.SHIFTING_ATTENTION_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        for (const width of [1300, 900]) {
          window.setContentSize(width, 780);
          await window.webContents.executeJavaScript('AttentionLifecycleTests.showPreview()');
          await writeFile(join(screenshots, 'attention-' + width + '.png'), (await window.webContents.capturePage()).toPNG());
        }
      }
    `,
    },
  },
  {
    name: 'sets up Google Workspace and reads, writes and reviews Gmail and Calendar in Chromium',
    expected: 21, timeout: 60_000,
    fixture: { prefix: 'shifting-google-', entry: 'src/integrations/fixtures/googleBrowser.tsx', global: 'GoogleTests', styles: true, width: 1120, height: 820 },
  },
  {
    name: 'turns the service on through the browser, from Settings and from Chats, or signs in where a link says, joins a server of your own with a code, a clicked invite link or by asking, starts the account over, signs out or deletes it, and lets a device approve the next one and an admin manage people and invite codes in Chromium',
    expected: 19, timeout: 70_000,
    fixture: { prefix: 'shifting-remote-server-', entry: 'src/settings/fixtures/remoteServerBrowser.tsx', global: 'RemoteServerTests', styles: true, width: 1000, height: 800, timeoutMs: 60_000 },
  },
  {
    name: 'completes and resumes setup, turns on the rules left on, and does not show it again after completion',
    expected: 13, timeout: 60_000,
    fixture: {
      prefix: 'shifting-setup-', entry: 'src/onboarding/fixtures/setupBrowser.tsx', global: 'SetupTests', styles: true, width: 1180, height: 860,
    },
  },
  {
    name: 'preserves Recent across navigation and loads pages without redundant requests in Chromium',
    expected: 15, timeout: 30_000,
    fixture: {
      prefix: 'shifting-recent-loading-',
      entry: 'src/recent/fixtures/loadingBrowser.tsx',
      global: 'RecentLoadingTests',
      styles: true,
      width: 1100,
      height: 600,
      preload: `const {contextBridge, ipcRenderer} = require('electron');
        contextBridge.exposeInMainWorld('pressRecentKey', (key, shift) => ipcRenderer.invoke('test:recent-key', key, shift));`,
      setup: `ipcMain.handle('test:recent-key', (event, keyCode, shift) => {
        const key = {keyCode, modifiers: shift ? ['shift'] : []};
        event.sender.sendInputEvent({ type: 'keyDown', ...key });
        if (keyCode === 'Enter') event.sender.sendInputEvent({ type: 'char', keyCode: '\\r' });
        event.sender.sendInputEvent({ type: 'keyUp', ...key });
      });`,
      body: `window.webContents.debugger.attach('1.3');
        await window.webContents.debugger.sendCommand('Emulation.setFocusEmulationEnabled', { enabled: true });
        const results = await window.webContents.executeJavaScript('RecentLoadingTests.run()');`,
    },
  },
  {
    name: 'finds work and web pages in one search in Chromium',
    expected: 6, timeout: 30_000,
    fixture: {
      prefix: 'shifting-search-', entry: 'src/recent/fixtures/searchBrowser.tsx', global: 'SearchTests', styles: true, width: 900, height: 800,
    },
  },
  {
    name: 'manages private circles and inspects recorded activity in Chromium',
    expected: 15, timeout: 90_000,
    fixture: {
      prefix: 'shifting-teams-',
      entry: 'src/teams/fixtures/teamsBrowser.tsx',
      global: 'TeamsBrowserTests',
      styles: true,
      charset: true,
      width: 1500,
      height: 900,
      timeoutMs: 60_000,
      body: `
      const results = await window.webContents.executeJavaScript('TeamsBrowserTests.run()');
      const hover = await window.webContents.executeJavaScript('TeamsBrowserTests.hoverTarget()');
      window.webContents.sendInputEvent({ type: 'mouseMove', x: hover.x, y: hover.y });
      await new Promise(resolve => setTimeout(resolve, 200));
      const unfolded = await window.webContents.executeJavaScript('TeamsBrowserTests.commentShown()');
      results.push(unfolded ? { name: 'commentOnHover' } : { name: 'commentOnHover', error: 'Hovering the latest line must unfold the comment under the row’s actions too' });
      const screenshots = process.env.SHIFTING_TEAMS_SCREENSHOTS;
      if (screenshots) {
        const { mkdir, writeFile } = require('node:fs/promises');
        const { join } = require('node:path');
        await mkdir(screenshots, { recursive: true });
        for (const width of [1500, 1100]) {
          window.setContentSize(width, 900);
          for (const view of ['needs', 'switcher', 'activity', 'members', 'insights', 'person', 'create', 'edit', 'empty', 'remove']) {
            await window.webContents.executeJavaScript('TeamsBrowserTests.showPreview(' + JSON.stringify(view) + ')');
            await new Promise(resolve => setTimeout(resolve, 150));
            await writeFile(join(screenshots, 'shifting-circles-' + view + '-' + width + '.png'), (await window.webContents.capturePage()).toPNG());
          }
          const point = await window.webContents.executeJavaScript('TeamsBrowserTests.hoverTarget()');
          window.webContents.sendInputEvent({ type: 'mouseMove', x: point.x, y: point.y });
          await new Promise(resolve => setTimeout(resolve, 200));
          await writeFile(join(screenshots, 'shifting-circles-comment-' + width + '.png'), (await window.webContents.capturePage()).toPNG());
        }
      }
    `,
    },
  },
  {
    name: 'aligns page headers and draws the most recently opened layer on top in the running app',
    expected: 7, timeout: 30_000,
    fixture: {
      prefix: 'shifting-zoom-over-jira-',
      entry: 'src/fixtures/zoomOverJiraBrowser.tsx',
      global: 'ZoomOverJiraTests',
      styles: true,
      width: 1460,
      height: 900,
    },
  },
]);
