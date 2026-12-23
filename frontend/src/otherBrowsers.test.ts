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
import { beforeEach, expect, it, vi } from 'vitest';

const openExternal = vi.hoisted(() => vi.fn(async (_url: string) => {}));
vi.mock('electron', () => ({ app: { isDefaultProtocolClient: () => false }, shell: { openExternal } }));

import { openOutside } from './otherBrowsers';

beforeEach(() => { openExternal.mockClear(); });

it('opens web pages, and starts an email with only who it goes to filled in', async () => {
  for (const url of ['https://example.com/a?b=c', 'mailto:admins@example.com']) await openOutside(url);
  expect(openExternal.mock.calls.flat()).toEqual(['https://example.com/a?b=c', 'mailto:admins@example.com']);
  for (const url of ['mailto:admins@example.com?bcc=other@example.com', 'mailto:admins@example.com&cc=other@example.com', 'mailto:', 'file:///etc/hosts', 'slack://open', null]) {
    await expect(openOutside(url)).rejects.toThrow();
  }
  expect(openExternal).toHaveBeenCalledTimes(2);
});
