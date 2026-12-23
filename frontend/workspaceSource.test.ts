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
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { resolveConfig } from 'vite';
import { expect, it } from 'vitest';

// A removed package can leave its ignored build folder behind.
const packages = ['packages', 'plugins'].flatMap(parent => readdirSync(join(__dirname, parent)).map(name => join(__dirname, parent, name)))
  .filter(directory => existsSync(join(directory, 'package.json')));
const entries = packages.flatMap(directory => {
  const { name, exports } = JSON.parse(readFileSync(join(directory, 'package.json'), 'utf8')) as { name: string; exports: Record<string, string> };
  return Object.entries(exports).map(([entry, built]) => ({ name: join(name, entry), built: join(directory, built) }));
});

it.each(['vite.renderer.config.ts', 'vite.main.config.ts'])('%s reads the packages from source in development only', async (file) => {
  const resolver = async (mode: string) => (await resolveConfig({ configFile: join(__dirname, file), root: __dirname, logLevel: 'silent' }, 'serve', mode, mode)).createResolver();
  const [development, production] = await Promise.all([resolver('development'), resolver('production')]);
  expect(entries.length).toBeGreaterThan(0);
  for (const { name, built } of entries) {
    const source = await development(name, __filename) ?? '';
    expect(statSync(source).isFile(), name).toBe(true);
    expect(source.replace(/\.tsx?$/, '')).toBe(built.replace('/dist/', '/src/').replace(/\.js$/, ''));
    expect(await production(name, __filename)).toBe(built);
  }
});
