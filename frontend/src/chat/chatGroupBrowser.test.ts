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

it('draws a group’s topics and threads, answers a review comment on GitHub only when asked, and starts, joins and runs a group', async () => {
  const result = await runBrowserFixture<{ passed: boolean }>({
    prefix: 'shifting-chat-group-', entry: 'src/chat/fixtures/chatGroupBrowser.tsx', global: 'ChatGroup', styles: true, width: 1440, height: 900,
    body: `const step = name => window.webContents.executeJavaScript('ChatGroup.' + name + '()');
      const capture = async name => { if (process.env.SHIFTING_CHAT_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_CHAT_CAPTURE + name + '.png', (await window.webContents.capturePage()).toPNG()); };
      const results = await step('run');
      await capture('group');
      await step('sides');
      await step('mention');
      await capture('mention');
      await step('thread');
      await capture('thread');
      window.setSize(760, 900);
      await step('narrow');
      await capture('thread-narrow');
      window.setSize(1440, 900);
      await step('details');
      await capture('details');
      await step('start');
      await capture('new-topic');
      await step('started');
      await step('group');
      await capture('new-group');
      await step('join');
      await capture('join');
      await step('joined');`,
  });
  expect(result).toEqual({ passed: true });
}, deadline(60_000));
