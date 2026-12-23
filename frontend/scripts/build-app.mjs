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
// Builds .vite as packaging does, for `./dev.sh --light`: `electron .` then needs no Vite server. Forge offers this only as a step of
// packaging, so this calls its Vite plugin directly.
import { rm } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import forgeConfig from '@electron-forge/core/dist/util/forge-config.js';
import { Listr } from 'listr2';

const root = dirname(dirname(fileURLToPath(import.meta.url)));
const { plugins } = await forgeConfig.default(root);
const vite = plugins.find(plugin => plugin.name === 'vite');
vite.init(root);
vite.isProd = true;
await rm(join(root, '.vite'), { recursive: true, force: true });
const task = { newListr: (tasks, options) => new Listr(tasks, options) };
for (const build of await Promise.all([vite.build(task), vite.buildRenderer(task)])) await build.run();
process.exit(0);
