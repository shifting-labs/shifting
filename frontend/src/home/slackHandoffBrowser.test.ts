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

import { testBrowserScenarios } from '../fixtures/browserScenarios';

testBrowserScenarios([
  {
    name: 'hands a Slack card\'s question to the Assistant, mentions people as Slack does, and shows where the hand-off stands in Chromium',
    expected: 5, timeout: 30_000,
    fixture: { prefix: 'shifting-slack-handoff-', entry: 'src/home/fixtures/slackHandoffBrowser.tsx', global: 'SlackHandoffTests', styles: true, width: 960, height: 900,
      body: `
        window.webContents.debugger.attach('1.3');
        await window.webContents.debugger.sendCommand('Emulation.setFocusEmulationEnabled', { enabled: true });
        const results = await window.webContents.executeJavaScript('SlackHandoffTests.run()');
        if (process.env.SHIFTING_HANDOFF_SCREENSHOTS) {
          const { writeFile } = require('node:fs/promises');
          for (const state of ['running', 'answered', 'asking', 'ticket']) {
            await window.webContents.executeJavaScript('SlackHandoffTests.showPreview(' + JSON.stringify(state) + ')');
            await writeFile(process.env.SHIFTING_HANDOFF_SCREENSHOTS + '/' + state + '.png', (await window.webContents.capturePage()).toPNG());
          }
        }
      `,
    },
  },
]);
