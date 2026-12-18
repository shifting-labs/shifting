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
import { useAgentAvailability } from '../agents/availability';
import { useState, type ReactNode } from 'react';
import { History } from 'lucide-react';
import Toast from '../Toast';
import { errorMessage } from '../errorMessage';
import type { MoreChoice } from '../home/MoreMenu';

/** Replay review: Agent Review twice on a merged pull request at the head its maintainers first reviewed, with memory and without. Nothing is posted. */
export function useReplayReview(workspaceId: string | undefined, repo: string, number: number): { choice: MoreChoice | null; toast: ReactNode } {
  const availability = useAgentAvailability(workspaceId);
  const [busy, setBusy] = useState(false);
  const [toast, setToast] = useState<{ id: number; text: string } | null>(null);
  const replay = async (id: string): Promise<void> => {
    setBusy(true);
    try {
      const started = await window.bridge.startReviewReplay(id, { repo, number });
      setToast({ id: Date.now(), text: `Replaying #${number} at ${started.head.slice(0, 7)} · 2 reviews · compare them in Memory` });
    }
    catch (cause) {
      setToast({ id: Date.now(), text: errorMessage(cause) });
    }
    finally {
      setBusy(false);
    }
  };
  return {
    choice: workspaceId === undefined || !availability.review ? null : { id: 'replay', label: 'Replay review', icon: <History aria-hidden="true" />,
      disabled: busy, hint: '', run: () => { void replay(workspaceId); } },
    toast: toast !== null && <Toast key={toast.id} text={toast.text} onDismiss={() => setToast(null)} />,
  };
}
