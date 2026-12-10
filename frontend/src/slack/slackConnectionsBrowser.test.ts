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
import { runBrowserFixture, deadline, type ScenarioResult } from '../fixtures/browserFixture';

it('adds Slack with Claude or Codex, picks each workspace agent, switches one off and turns Slack off in Chromium', async () => {
  const result = await runBrowserFixture<ScenarioResult[]>({
    prefix: 'shifting-slack-connections-', entry: 'src/slack/fixtures/slackConnectionsBrowser.tsx', global: 'SlackConnectionsTests',
    styles: true, charset: true, width: 900, height: 900,
  });
  expect(result.filter(value => value.error)).toEqual([]);
  expect(result).toHaveLength(5);
}, deadline(30_000));
