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

it('shows tasks, their details, the clean-up and this Mac, keeps unpushed work unticked, and fits light, dark and narrow', async () => {
  const results = await runBrowserFixture<{ groups: boolean; details: boolean; trash: boolean; mac: boolean }>({
    prefix: 'shifting-resources-', entry: 'src/resources/resourcesBrowser.tsx', global: 'ResourcesTests', styles: true, width: 1200, height: 1000,
    setup: "require('electron').nativeTheme.themeSource = 'light';",
    body: `const results = await window.webContents.executeJavaScript('ResourcesTests.run()');
      if (process.env.SHIFTING_RESOURCES_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_RESOURCES_CAPTURE + '-light.png', (await window.webContents.capturePage()).toPNG());
      require('electron').nativeTheme.themeSource = 'dark';
      await window.webContents.executeJavaScript('ResourcesTests.checkLayout()');
      if (process.env.SHIFTING_RESOURCES_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_RESOURCES_CAPTURE + '-dark.png', (await window.webContents.capturePage()).toPNG());
      window.setSize(700, 1000);
      await untilWidth(700);
      await window.webContents.executeJavaScript('ResourcesTests.checkLayout()');
      if (process.env.SHIFTING_RESOURCES_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_RESOURCES_CAPTURE + '-narrow.png', (await window.webContents.capturePage()).toPNG());
      window.setSize(620, 1000);
      await untilWidth(620);
      await window.webContents.executeJavaScript('ResourcesTests.checkLayout()');
      window.setSize(700, 1000);
      await untilWidth(700);
      await window.webContents.executeJavaScript("ResourcesTests.showTab('Shifting').then(() => ResourcesTests.checkLayout())");
      if (process.env.SHIFTING_RESOURCES_CAPTURE) require('fs').writeFileSync(process.env.SHIFTING_RESOURCES_CAPTURE + '-narrow-shifting.png', (await window.webContents.capturePage()).toPNG());`,
  });
  expect(results).toMatchObject({ groups: true, details: true, trash: true, mac: true });
}, deadline(40_000));
