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
import { useEffect, useRef } from 'react';
import type { AgentAttachmentDto, AgentDraftAttachmentDto } from '../types';

const pending = new Map<string, { text: string; attachments: AgentAttachmentDto[] }>();
const CHANGED = 'shifting:prepared-agent-input';

/** Local draft handoff only. The existing composer retains its explicit Send/Queue/Steer actions. */
export function prepareAgentInput(taskId: string, text: string, attachments: AgentAttachmentDto[] = []): void {
  const previous = pending.get(taskId);
  pending.set(taskId, { text: [previous?.text, text].filter(Boolean).join('\n\n'), attachments: [...previous?.attachments ?? [], ...attachments] });
  window.dispatchEvent(new Event(CHANGED));
}

export function usePreparedAgentInput(taskId: string | null, append: (text: string, attachments: AgentAttachmentDto[]) => void): void {
  const receive = useRef(append);
  receive.current = append;
  useEffect(() => {
    if (!taskId) return;
    const take = () => {
      const draft = pending.get(taskId);
      if (draft === undefined) return;
      pending.delete(taskId);
      receive.current(draft.text, draft.attachments);
    };
    window.addEventListener(CHANGED, take); take();
    return () => window.removeEventListener(CHANGED, take);
  }, [taskId]);
}

/** What waits for a new task's composer: words to add, pictures kept as drafts, and long page text kept in main by id. */
export type NewTaskInput = { text: string; images: AgentDraftAttachmentDto[]; pageIds: string[] };
const pendingNew = new Map<string, NewTaskInput>();

/** Hands a new task's composer in this workspace what a web page attached; it adds it when it opens, or at once if it is open. */
export function prepareNewTaskInput(workspaceId: string, input: NewTaskInput): void {
  const previous = pendingNew.get(workspaceId);
  pendingNew.set(workspaceId, {
    text: [previous?.text, input.text].filter(Boolean).join('\n\n'),
    images: [...previous?.images ?? [], ...input.images],
    pageIds: [...previous?.pageIds ?? [], ...input.pageIds],
  });
  window.dispatchEvent(new Event(CHANGED));
}

export function usePreparedNewTaskInput(workspaceId: string | null, append: (input: NewTaskInput) => void): void {
  const receive = useRef(append);
  receive.current = append;
  useEffect(() => {
    if (workspaceId === null) return;
    const take = () => {
      const input = pendingNew.get(workspaceId);
      if (input === undefined) return;
      pendingNew.delete(workspaceId);
      receive.current(input);
    };
    window.addEventListener(CHANGED, take); take();
    return () => window.removeEventListener(CHANGED, take);
  }, [workspaceId]);
}
