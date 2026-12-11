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
import WorkChoice from './WorkChoice';
import { PartRows, WorkPlaceCard } from './settings/WorkPlaceCard';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
const withBridge = (bridge: object) => { (globalThis as { window?: unknown }).window = { bridge }; };

afterEach(() => { delete (globalThis as { window?: unknown }).window; });

it('asks a first start where work runs: this Mac, or your Cloud host', () => {
  withBridge({});
  const html = words(renderToStaticMarkup(<WorkChoice />));
  expect(html).toContain('WELCOME Where should your work run? Your pull requests, tasks and settings live where the work runs.');
  expect(html).toContain('On this Mac Tasks run here, with your code and agents on this Mac. Shifting downloads its engine first: Java and the '
    + 'backend, about 140 MB. Codex and the editor come the first time you use them. Use this Mac');
  expect(html).toContain('On your Cloud host Your own server runs tasks, even while this Mac sleeps. This Mac keeps only its keys, so there’s nothing more '
    + 'to download. You join your account next. Use my Cloud host');
});

it('shows in General where work runs, with the switch to the other place, and nothing in the Mac’s window onto its host', () => {
  withBridge({ workRuns: 'host' });
  expect(words(renderToStaticMarkup(<WorkPlaceCard />))).toContain('Where work runs On this Mac Tasks run here, with your code and agents Switch '
    + 'On your Cloud host Your server runs tasks; this Mac keeps only its keys In use Switching starts Shifting again the other way.');
  withBridge({ workRuns: 'mac' });
  expect(words(renderToStaticMarkup(<WorkPlaceCard />))).toContain('On this Mac Tasks run here, with your code and agents In use On your Cloud host');
  withBridge({ workRuns: null });
  expect(renderToStaticMarkup(<WorkPlaceCard />)).toBe('');
  // Linux's app works with your Cloud host only: nothing to switch.
  withBridge({ workRuns: 'host', canWorkHere: false });
  expect(renderToStaticMarkup(<WorkPlaceCard />)).toBe('');
});

it('lists the parts on this Mac with their size or when they come, the engine staying and the others free to go', () => {
  const MB = 1024 * 1024;
  const html = words(renderToStaticMarkup(<PartRows busy={false} onRemove={() => {}} parts={[
    { name: 'engine', ready: true, installed: 174 * MB, progress: null },
    { name: 'editor', ready: false, installed: null, progress: null },
    { name: 'codex', ready: true, installed: 327 * MB, progress: null },
  ]} />));
  expect(html).toBe('Engine Java and the backend · 174 MB In use Codex 327 MB · for Codex and DeepSeek Remove '
    + 'Editor Not downloaded · comes the first time you open code '
    + 'Parts update with Shifting. Removing one frees its space; it downloads again when you use it.');
  expect(words(renderToStaticMarkup(<PartRows busy={false} onRemove={() => {}} parts={[
    { name: 'editor', ready: false, installed: null, progress: { name: 'editor', state: 'downloading', received: 94 * MB, total: 250 * MB } },
  ]} />))).toContain('Editor Downloading · 94 MB of 250 MB Parts update');
});
