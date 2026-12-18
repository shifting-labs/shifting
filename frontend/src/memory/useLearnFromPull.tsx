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
import { useState, type ReactNode } from 'react';
import { Zap } from 'lucide-react';
import Toast from '../Toast';
import { errorMessage } from '../errorMessage';
import type { MoreChoice } from '../home/MoreMenu';
import { plural } from '../repository-context/model';
import { MEMORY_CHANGED } from './model';

/** Learn from this PR: one harvest run over a closed pull request's maintainer threads, saving rules to the workspace's Memory. */
export function useLearnFromPull(workspaceId: string | undefined, repo: string, number: number): { choice: MoreChoice | null; toast: ReactNode } {
  const [busy, setBusy] = useState(false);
  const [toast, setToast] = useState<{ id: number; text: string } | null>(null);
  const learn = async (id: string): Promise<void> => {
    setBusy(true);
    try {
      const build = await window.bridge.getRepositoryContextBuild(id);
      const started = await window.bridge.startMemoryHarvest(id, { requestKey: crypto.randomUUID(), expectedBuildSequence: build.buildRequestSequence,
        pull: number, repo });
      window.dispatchEvent(new CustomEvent(MEMORY_CHANGED, { detail: id }));
      setToast({ id: Date.now(), text: started.started ? `Learning from #${number} · ${plural(started.threads, 'maintainer thread')} · follow it in Memory`
        : `#${number} has no new maintainer threads to learn from` });
    }
    catch (cause) {
      setToast({ id: Date.now(), text: errorMessage(cause) });
    }
    finally {
      setBusy(false);
    }
  };
  return {
    choice: workspaceId === undefined ? null : { id: 'learn', label: 'Learn from this PR', icon: <Zap aria-hidden="true" />, disabled: busy,
      hint: '', run: () => { void learn(workspaceId); } },
    toast: toast !== null && <Toast key={toast.id} text={toast.text} onDismiss={() => setToast(null)} />,
  };
}
