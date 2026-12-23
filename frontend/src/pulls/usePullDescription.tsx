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
import { Button } from '@shifting/ui/slate';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { errorMessage } from '../errorMessage';
import { pullRequestAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import type { PullRequestDetailDto, PullRequestDto } from '../types';
import BetterWordsButton from './BetterWordsButton';
import MarkdownBody, { toggleMarkdownTask } from './MarkdownBody';
import MarkdownEditor from './MarkdownEditor';
import type { PullDetailUpdater } from './pullDetail';
import { usePullRequestBridge } from './PullRequestWorkspace';

/** The pull request's description: `text` draws it, with its task list to tick, and `edit` puts `editor` in its place for whoever may change it. */
export function usePullDescription(pr: Pick<PullRequestDto, 'origin'>, detail: PullRequestDetailDto, onDetailUpdate: PullDetailUpdater):
{ body: string; text: ReactNode; editor: ReactNode; edit: (() => void) | undefined; error: ReactNode } {
  const bridge = usePullRequestBridge();
  const key = `${detail.repo.toLowerCase()}#${detail.number}`;
  const serverBody = detail.body ?? '';
  const [localBody, setLocalBody] = useState<{ key: string; value: string } | null>(null);
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState('');
  const [editBase, setEditBase] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const writeInFlight = useRef(false);
  const body = localBody?.key === key ? localBody.value : serverBody;
  const [preview, setPreview] = useState(false);
  const editorRef = useRef<HTMLTextAreaElement>(null);
  const canEdit = detail.viewerCanWrite || pr.origin === 'AUTHORED';

  useEffect(() => {
    if (!saving && localBody?.key === key && localBody.value === serverBody) setLocalBody(null);
  }, [key, localBody, saving, serverBody]);

  useEffect(() => {
    setEditing(false);
    setDraft('');
    setEditBase('');
    setError(null);
    writeInFlight.current = false;
    setSaving(false);
  }, [key]);

  const persistBody = async (nextBody: string) => {
    if (writeInFlight.current || nextBody === body) return false;
    const previousLocal = localBody?.key === key ? localBody : null;
    const previousBody = previousLocal?.value ?? detail.body;
    writeInFlight.current = true;
    setSaving(true);
    setError(null);
    setLocalBody({ key, value: nextBody });
    onDetailUpdate(detail.repo, detail.number, current => ({ ...current, body: nextBody }));
    try {
      await bridge.updatePrDescription(detail.repo, detail.number, nextBody);
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      onDetailUpdate(detail.repo, detail.number, current => ({ ...current, body: nextBody }));
      return true;
    }
    catch (failure) {
      onDetailUpdate(detail.repo, detail.number, current => current.body === nextBody
        ? { ...current, body: previousBody }
        : current);
      setLocalBody(current => current?.key === key && current.value === nextBody
        ? previousLocal
        : current);
      setError(`Could not update description. ${errorMessage(failure)}`);
      return false;
    }
    finally {
      writeInFlight.current = false;
      setSaving(false);
    }
  };

  const saveEdit = async () => {
    if (body !== editBase) {
      setError('The description changed while you were editing. Reopen the editor to use the latest version.');
      return;
    }
    setEditing(false);
    if (!await persistBody(draft)) setEditing(true);
  };

  return {
    body,
    text: <MarkdownBody body={body || 'No description provided.'} repository={detail.repo} tasksDisabled={saving}
      onTaskToggle={canEdit ? (taskIndex, checked) => {
        const nextBody = toggleMarkdownTask(body, taskIndex, checked);
        if (nextBody !== body) void persistBody(nextBody);
      } : undefined} />,
    editor: editing && <MarkdownEditor className="pr-description-editor" ariaLabel="Pull request description"
      value={draft} onChange={setDraft} repository={detail.repo} busy={saving} autoFocus
      textareaRef={editorRef} preview={preview} onPreviewChange={setPreview} onSubmit={() => { void saveEdit(); }}
      betterWords={<BetterWordsButton text={draft} textareaRef={editorRef} repository={detail.repo} disabled={saving || preview}
        onError={failure => setError(failure === null ? null : errorMessage(failure))} />}>
      <Button variant="ghost" type="button" disabled={saving} onClick={() => {
        setEditing(false);
        setError(null);
      }}>Cancel</Button>
      <Button type="button" disabled={saving || draft === body} onClick={() => { void saveEdit(); }}>Save</Button>
    </MarkdownEditor>,
    edit: canEdit ? () => {
      setDraft(body);
      setEditBase(body);
      setError(null);
      setPreview(false);
      setEditing(true);
    } : undefined,
    error: error && <div className="pr-description__error" role="alert">{error}</div>,
  };
}
