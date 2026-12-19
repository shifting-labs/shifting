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
import type { Bridge } from '../types';

/** What the buttons under a composer read as it mounts, for a fixture whose checks are about something else: no model is set up. */
export const composerReads: Pick<Bridge, 'getModelSettings' | 'getDevelopmentAutomation'> = {
  getModelSettings: async () => ({ agents: [], providers: [], apiKeys: [], keyProviders: [] }),
  getDevelopmentAutomation: async () => ({ level: 'DRAFT_PR', ciLaneId: null }),
};
