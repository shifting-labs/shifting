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
import { useState } from 'react';
import { ConfirmDialog } from '../ConfirmDialog';
import { errorMessage } from '../errorMessage';
import { setPinned } from '../home/pinned';
import type { AgentTaskDto } from '../types';
import '../css/agents.css';

/** Asks before tasks are deleted, naming what goes with them and what stays on the host. */
export function DeleteTasksDialog({ tasks, busy, onConfirm, onCancel }: {
  tasks: AgentTaskDto[];
  busy: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  return (
    <ConfirmDialog
      title={tasks.length === 1 ? 'Delete this task?' : `Delete ${tasks.length} tasks?`}
      confirmLabel={busy ? 'Deleting…' : tasks.length === 1 ? 'Delete task' : `Delete ${tasks.length} tasks`}
      busy={busy}
      destructive
      onConfirm={onConfirm}
      onCancel={onCancel}
    >
      <p>
        This permanently removes everything Shifting stored for {tasks.length === 1 ? `“${tasks[0].title}”` : 'these tasks'}.
        Remote branches and pull requests are not touched.
      </p>
      <ul className="agt-del-list">
        <li>Transcript, events, approvals and queued inputs</li>
        <li>Image attachments and runtime logs</li>
        {tasks.map(task => task.generatedBranch === null ? null : (
          <li key={task.id}>Generated branch <code>{task.generatedBranch}</code> and its worktree</li>
        ))}
      </ul>
      {tasks.some(task => task.developmentCi != null) && <>
        <p>Linked CI tasks and their local worktrees are also removed after their agents stop. These remote results are kept:</p>
        <ul className="agt-del-list">
          {tasks.map(task => task.developmentCi == null ? null : <li key={task.id}>
            <a href={task.developmentCi.pullRequestUrl}>PR #{task.developmentCi.pullRequestNumber}</a>{' · '}
            branch <code>{task.developmentCi.headRef}</code>
          </li>)}
        </ul>
      </>}
    </ConfirmDialog>
  );
}

/**
 * The work list's Delete task…: reads the task for what the dialog names, deletes it once you confirm, and takes its pin
 * with it, since a pin to a deleted task would open nothing.
 */
export function useDeleteTask(onDeleted: (taskId: string) => void) {
  const [asking, setAsking] = useState<{ task: AgentTaskDto; workspaceId: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const request = (taskId: string, workspaceId: string) => {
    setError(null);
    window.bridge.getAgentTask(taskId, workspaceId).then(task => setAsking({ task, workspaceId }), (failure: unknown) => setError(errorMessage(failure)));
  };
  const confirm = () => {
    if (asking === null || busy) return;
    const { task, workspaceId } = asking;
    setBusy(true);
    window.bridge.deleteAgentTask(task.id, workspaceId)
      .then(() => {
        setPinned({ key: `task:${task.id}`, title: task.title, target: { kind: 'task', workspaceId, taskId: task.id } }, false);
        setAsking(null);
        onDeleted(task.id);
      }, (failure: unknown) => { setAsking(null); setError(errorMessage(failure)); })
      .finally(() => setBusy(false));
  };
  const dialog = asking === null ? null
    : <DeleteTasksDialog tasks={[asking.task]} busy={busy} onConfirm={confirm} onCancel={() => setAsking(null)} />;
  return { request, dialog, error };
}
