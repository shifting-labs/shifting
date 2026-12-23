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

it('turns chat on for someone who was invited, has GitHub say who they are first where Google let them in, and starts their chat', async () => {
  const result = await runBrowserFixture<{ passed: boolean }>({
    prefix: 'shifting-chat-meet-', entry: 'src/chat/fixtures/chatMeetBrowser.tsx', global: 'ChatMeet', styles: true, width: 1200, height: 860,
    body: `const step = name => window.webContents.executeJavaScript('ChatMeet.' + name + '()');
      const capture = async name => { if (!process.env.SHIFTING_CHAT_CAPTURE) return; await new Promise(shown => setTimeout(shown, 300)); require('fs').writeFileSync(process.env.SHIFTING_CHAT_CAPTURE + name + '.png', (await window.webContents.capturePage()).toPNG()); };
      const results = await step('run');
      await capture('invited');
      await step('turned');
      await capture('turned');
      await step('told');
      await capture('told');
      await step('google');
      await capture('google');
      await step('waiting');
      await capture('waiting');
      await step('taken');
      await capture('taken');
      await step('named');
      await step('unnamed');`,
  });
  expect(result).toEqual({ passed: true });
}, deadline(60_000));
