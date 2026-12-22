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

it('draws what a chat links as cards and in its panel, picks an item after #, and shares a review comment', async () => {
  const result = await runBrowserFixture<{ passed: boolean }>({
    prefix: 'shifting-chat-links-', entry: 'src/chat/fixtures/chatLinksBrowser.tsx', global: 'ChatLinks', styles: true, width: 1440, height: 1000,
    body: `const step = name => window.webContents.executeJavaScript('ChatLinks.' + name + '()');
      const capture = async name => { if (process.env.SHIFTING_CHAT_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_CHAT_CAPTURE + name + '.png', (await window.webContents.capturePage()).toPNG()); };
      const results = await step('run');
      await capture('cards');
      window.setSize(760, 1000);
      await step('narrow');
      await capture('narrow');
      window.setSize(1440, 1000);
      await step('pick');
      await capture('pick');
      await step('picked');
      await step('share');
      await capture('share');
      await step('shared');`,
  });
  expect(result).toEqual({ passed: true });
}, deadline(60_000));
