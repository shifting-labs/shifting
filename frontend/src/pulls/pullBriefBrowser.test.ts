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
    name: 'writes a pull request brief on a click and lays its page beside the review in Chromium',
    expected: 6, timeout: 30_000,
    fixture: { prefix: 'shifting-pull-brief-', entry: 'src/pulls/fixtures/pullBriefBrowser.tsx', global: 'PullBriefTests', styles: true, charset: true, width: 1100, height: 700 },
  },
]);
