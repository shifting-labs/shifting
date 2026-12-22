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

it('finds messages everywhere and in one chat, goes to one far back and on from there, and keeps chats and messages pinned', async () => {
  const result = await runBrowserFixture<{ passed: boolean }>({
    prefix: 'shifting-chat-find-', entry: 'src/chat/fixtures/chatFindBrowser.tsx', global: 'ChatFind', styles: true, width: 1384, height: 860,
    body: `const step = name => window.webContents.executeJavaScript('ChatFind.' + name + '()');
      const capture = async name => { if (process.env.SHIFTING_CHAT_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_CHAT_CAPTURE + name + '.png', (await window.webContents.capturePage()).toPNG()); };
      const results = await step('run');
      await step('pins');
      await capture('pins');
      await step('menus');
      await capture('pin-menu');
      await step('unpin');
      await step('search');
      await capture('search');
      await step('onward');
      await step('within');
      await capture('search-chat');
      await step('quoted');
      await step('latest');
      await step('inThread');
      await capture('search-thread');
      await step('busy');
      await step('gone');
      await capture('gone');
      window.setSize(760, 860);
      await step('narrow');
      await capture('search-narrow');`,
  });
  expect(result).toEqual({ passed: true });
}, deadline(60_000));
