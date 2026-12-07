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

testBrowserScenarios([
  {
    name: 'preserves a failed instruction and serializes settings saves',
    expected: 3, timeout: 30_000,
    fixture: { prefix: 'shifting-settings-saves-', entry: 'src/settings/fixtures/settingsSavesBrowser.tsx', global: 'SettingsSavesTests' },
  },
  {
    name: 'adds and edits instructions, and shows and switches built-in ones, on the Rules page through the Settings controls in Chromium',
    expected: 3, timeout: 30_000,
    fixture: {
      prefix: 'shifting-skill-scopes-',
      entry: 'src/settings/fixtures/skillScopesBrowser.tsx',
      global: 'SkillScopesTests',
    },
  },
  {
    name: 'lists the built-in rules, adds rules from the form, pastes, checks, saves, pauses, edits, activates and removes rules, keeps pull request rules, and shows records, through the Settings controls in Chromium',
    expected: 13, timeout: 30_000,
    fixture: { prefix: 'shifting-rules-', entry: 'src/settings/fixtures/rulesBrowser.tsx', global: 'RulesTests' },
  },
  {
    name: 'keeps workspace settings loaded when the picker is used in Chromium',
    expected: 7, timeout: 30_000,
    fixture: {
      prefix: 'shifting-workspace-picker-',
      entry: 'src/settings/fixtures/workspacePickerBrowser.tsx',
      global: 'WorkspacePickerTests',
      styles: true,
    },
  },
]);
