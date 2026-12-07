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

it('switches a built-in rule off, picks two suggestions, adds a rule of its own with Enter, takes one out, and saves the rest as rules of their own', async () => {
  // With a folder, each dark 2x frame is written there, plus holds.json with each frame's hold.
  const frames = process.env.SHIFTING_RULES_MOVIE_FRAMES;
  const results = await runBrowserFixture<[string, number][]>({
    prefix: 'shifting-rules-movie-',
    entry: 'src/rules/fixtures/rulesMovieBrowser.tsx',
    global: 'RulesMovie',
    styles: true,
    beforeReady: frames === undefined ? undefined : "nativeTheme.themeSource = 'dark'; app.commandLine.appendSwitch('force-device-scale-factor', '2');",
    body: `
      const frames = ${JSON.stringify(frames ?? null)};
      const { mkdirSync, writeFileSync } = require('node:fs');
      const { join } = require('node:path');
      window.setContentSize(1100, 960);
      await untilWidth(1100);
      if (frames) mkdirSync(frames, { recursive: true });
      const results = [];
      for (;;) {
        const hold = await window.webContents.executeJavaScript('RulesMovie.next()');
        if (hold === null) break;
        const name = 'frame-' + String(results.length).padStart(2, '0') + '.png';
        if (frames) writeFileSync(join(frames, name), (await window.webContents.capturePage()).toPNG());
        results.push([name, hold]);
      }
      if (frames) writeFileSync(join(frames, 'holds.json'), JSON.stringify(results));
    `,
  });
  expect(results).toHaveLength(10);
}, deadline(40_000));
