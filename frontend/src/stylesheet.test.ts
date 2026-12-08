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
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { compile } from '@tailwindcss/node';
import { expect, it } from 'vitest';

// Vite builds the app's styles with Tailwind's strict parser; a broken rule in any imported file blanks the whole window.
it('builds the app stylesheet with every file it imports', async () => {
  const path = resolve('src/index.css');
  await expect(compile(readFileSync(path, 'utf8'), { base: dirname(path), onDependency: () => {} })).resolves.toBeDefined();
}, 30_000);
