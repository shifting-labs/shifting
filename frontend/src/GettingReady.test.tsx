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
import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, expect, it } from 'vitest';
import GettingReady, { engineStatus } from './GettingReady';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
const MB = 1024 * 1024;

afterEach(() => { delete (globalThis as { window?: unknown }).window; });

it('gets this Mac ready with its engine, saying what downloads now and what later, with the Cloud host as the way out', () => {
  (globalThis as { window?: unknown }).window = { bridge: {} };
  const html = words(renderToStaticMarkup(<GettingReady />));
  expect(html).toContain('ON THIS MAC Getting this Mac ready Shifting downloads what runs your work here, once. Updates bring only what changed.');
  expect(html).toContain('Java and the backend Starting the download… Codex and the editor download the first time you use them. '
    + 'Each part is checked before it first runs. Use my Cloud host instead');
});

it('says how far the engine got, and how long the rest takes once there’s a pace to go by', () => {
  const at = (received: number, total = 175 * MB) => ({ name: 'engine' as const, state: 'downloading' as const, received, total });
  expect(engineStatus(null, null, 0)).toBe('Starting the download…');
  expect(engineStatus(at(0, 0), null, 0)).toBe('Starting the download…');
  expect(engineStatus(at(94 * MB), { at: 0, received: 10 * MB }, 1000)).toBe('94 MB of 175 MB');
  expect(engineStatus(at(94 * MB), { at: 0, received: 14 * MB }, 20_000)).toBe('94 MB of 175 MB · about 20 s left');
  expect(engineStatus(at(30 * MB), { at: 0, received: 0 }, 60_000)).toBe('30 MB of 175 MB · about 5 min left');
  expect(engineStatus({ ...at(175 * MB), state: 'checking' }, null, 0)).toBe('Checking it…');
  expect(engineStatus({ ...at(175 * MB), state: 'ready' }, null, 0)).toBe('Starting Shifting with it…');
  expect(engineStatus({ ...at(0, 0), state: 'failed', error: 'The download doesn’t match its release.' }, null, 0)).toBe('The download doesn’t match its release.');
});
