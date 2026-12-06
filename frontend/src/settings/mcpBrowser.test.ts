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
import { deadline, runBrowserFixture } from '../fixtures/browserFixture';

it('adds a server, signs each agent in and out, picks it for a task, and opens the picker with /mcp', async () => {
  expect(await runBrowserFixture({ prefix: 'shifting-mcp-', global: 'McpTests', entry: 'src/settings/fixtures/mcpBrowser.tsx', styles: true, width: 720 })).toBe(true);
}, deadline(30_000));
