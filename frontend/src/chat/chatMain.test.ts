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
import { expect, it, vi } from 'vitest';
import type { BrowserWindow } from 'electron';
import { startChat } from './chatMain';

vi.mock('electron', () => ({ Notification: { isSupported: () => false } }));

it('opens what a link or notification names now, or once a page still loading listens', async () => {
  const page = { isDestroyed: () => false, isLoading: vi.fn(() => true), send: vi.fn() };
  const window = { isDestroyed: () => false, isFocused: () => true, webContents: page } as unknown as BrowserWindow;
  const { feed, open } = startChat({ helper: async () => ({}), workspaces: async () => [], window: () => window, reveal: async () => undefined });
  try {
    open('join/AbCdEfGhIjKlMnOpQrStUv');
    await Promise.resolve();
    expect(page.send).not.toHaveBeenCalled();
    feed.snapshot();
    feed.snapshot();
    expect(page.send.mock.calls).toEqual([['chat:open', 'join/AbCdEfGhIjKlMnOpQrStUv']]);
    page.isLoading.mockReturnValue(false);
    open('general');
    await vi.waitFor(() => expect(page.send).toHaveBeenLastCalledWith('chat:open', 'general'));
  }
  finally { feed.close(); }
});
