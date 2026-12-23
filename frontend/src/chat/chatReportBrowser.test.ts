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

it('reports a message or a person to the admins, keeps from you what you reported, blocked or may find offensive, and lets an admin decide', async () => {
  const result = await runBrowserFixture<{ passed: boolean }>({
    prefix: 'shifting-chat-report-', entry: 'src/chat/fixtures/chatReportBrowser.tsx', global: 'ChatReport', styles: true, width: 1384, height: 860,
    body: `const step = name => window.webContents.executeJavaScript('ChatReport.' + name + '()');
      const capture = async name => { if (!process.env.SHIFTING_CHAT_CAPTURE) return; await new Promise(shown => setTimeout(shown, 300)); require('fs').writeFileSync(process.env.SHIFTING_CHAT_CAPTURE + name + '.png', (await window.webContents.capturePage()).toPNG()); };
      const results = await step('run');
      await capture('report-menu');
      await step('ask');
      await capture('report-dialog');
      await step('sent');
      await capture('report-sent');
      await step('shown');
      await step('requests');
      await capture('report-request');
      await step('person');
      await step('admin');
      await capture('reports');
      await step('suspend');
      await capture('report-suspend');
      await step('decide');
      await step('settings');
      await capture('report-settings');
      await step('suspended');`,
  });
  expect(result).toEqual({ passed: true });
}, deadline(60_000));
