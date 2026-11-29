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
import { testBrowserScenarios } from '../fixtures/browserScenarios';

testBrowserScenarios([{
  name: 'pairs only after explicit approval, renames the Mac and its phones, and allows disabling during a connection check', expected: 4, timeout: 20_000,
  fixture: { prefix: 'shifting-companion-settings-', entry: 'src/settings/fixtures/remoteAccessBrowser.tsx', global: 'RemoteAccessTests', styles: true, width: 1000, height: 800 },
}]);
