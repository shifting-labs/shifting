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

it('decides a reply, an agent’s question and a merge one card at a time with Undo, then starts Today’s next pick', async () => {
  // With a folder, each dark 2x frame is written there, plus holds.json with each frame's hold.
  const frames = process.env.SHIFTING_HOME_MOVIE_FRAMES;
  const results = await runBrowserFixture<[string, number][]>({
    prefix: 'shifting-home-movie-',
    entry: 'src/home/fixtures/homeMovieBrowser.tsx',
    global: 'HomeMovie',
    styles: true,
    beforeReady: frames === undefined ? undefined : "nativeTheme.themeSource = 'dark'; app.commandLine.appendSwitch('force-device-scale-factor', '2');",
    timeoutMs: 60_000,
    body: `
      const frames = ${JSON.stringify(frames ?? null)};
      const { mkdirSync, writeFileSync } = require('node:fs');
      const { join } = require('node:path');
      window.setContentSize(1100, 700);
      await untilWidth(1100);
      if (frames) mkdirSync(frames, { recursive: true });
      const results = [];
      for (;;) {
        const hold = await window.webContents.executeJavaScript('HomeMovie.next()');
        if (hold === null) break;
        const name = 'frame-' + String(results.length).padStart(2, '0') + '.png';
        if (frames) {
          // Let the card and countdown ring finish their CSS transitions before capturing the frame.
          await new Promise(resolve => setTimeout(resolve, 400));
          writeFileSync(join(frames, name), (await window.webContents.capturePage()).toPNG());
        }
        results.push([name, hold]);
      }
      if (frames) writeFileSync(join(frames, 'holds.json'), JSON.stringify(results));
    `,
  });
  expect(results).toHaveLength(15);
}, deadline(80_000));
