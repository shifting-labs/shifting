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
import { testBrowserScenarios } from './fixtures/browserScenarios';

testBrowserScenarios([{
  name: 'opens your menu from your photo: a sign-in that needs you, plan limits at a glance, and every page it leads to', expected: 3, timeout: 20_000,
  fixture: { prefix: 'shifting-account-menu-', entry: 'src/fixtures/accountMenuBrowser.tsx', global: 'AccountMenuTests', styles: true, width: 900, height: 700 },
}]);
