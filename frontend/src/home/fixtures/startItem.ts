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
import { PREVIEW_CATALOG } from '../../agents/fixtures/previewBridge';
import { button, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import { workspaceFixture } from '../../workspaces/fixtures/workspace';

export function startItemFixture(workspaceId: string): Partial<Bridge> {
  return {
    itemStartOptions: async ref => ({ kind: 'WORK', sourceId: ref.slice(5), label: 'Local work item', workspaceId, revision: 2, completionRule: 'MERGED_DELIVERY', closeRule: null }),
    listWorkspaces: async () => [workspaceFixture({ id: workspaceId })],
    getModelSettings: async () => PREVIEW_CATALOG,
    getDevelopmentAutomation: async () => ({ level: 'DRAFT_PR', ciLaneId: null }),
  };
}

export async function confirmStart(host: HTMLElement) {
  await until(() => host.querySelector('dialog[open] .sh-button--primary:enabled') !== null, 'The task can start after loading its workspace defaults');
  button('Start task', host).click();
}
