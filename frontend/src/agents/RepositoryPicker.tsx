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
import { useEffect, useId, useRef, useState } from 'react';
import { Check, FolderGit2 } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { Chevron } from '../Chevron';
import RepoAvatar from '../RepoAvatar';

export type RepositoryChoice = { id: string; name: string };

/** The watched repository a message runs in, as a button that lists the others. With `none`, it can name no repository at all. */
export default function RepositoryPicker({ selected, none, disabled = false, onSelect }: {
  /** "owner/repo", or null for `none`. */
  selected: string | null;
  none?: string;
  disabled?: boolean;
  onSelect: (choice: RepositoryChoice | null) => void;
}) {
  const [open, setOpen] = useState(false);
  const [choices, setChoices] = useState<RepositoryChoice[] | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss(event => {
    setOpen(false);
    if (event.type === 'keydown') trigger.current?.focus();
  }, true, open);
  const id = useId();
  useEffect(() => {
    if (!open) return;
    let live = true;
    void window.bridge.listWorkspaces().then(list => { if (live) setChoices(list.map(each => ({ id: each.id, name: `${each.monitoredOwner}/${each.monitoredRepo}` }))); },
      () => { if (live) setChoices([]); });
    return () => { live = false; };
  }, [open]);
  const pick = (choice: RepositoryChoice | null) => {
    setOpen(false);
    trigger.current?.focus();
    onSelect(choice);
  };
  const mark = (name: string, size: number) => {
    const [owner, repo = ''] = name.split('/');
    return <RepoAvatar owner={owner} repo={repo} size={size} />;
  };
  return <div className="agt-picker" onMouseDown={event => event.stopPropagation()}>
    <button ref={trigger} type="button" className="agt-compose__chip agt-repo-button" aria-label={`Repository: ${selected ?? none ?? 'none'}`} title={selected ?? none}
      aria-haspopup="dialog" aria-expanded={open} aria-controls={open ? id : undefined} disabled={disabled} onClick={() => setOpen(now => !now)}>
      {selected === null ? <FolderGit2 size={16} aria-hidden="true" /> : mark(selected, 16)}<span>{selected ?? none}</span><Chevron open size={12} />
    </button>
    {open && <div ref={ref} id={id} className="agt-picker__card agt-repo-card" role="dialog" aria-label="Choose a repository">
      {none !== undefined && <button type="button" className="agt-picker__row" onClick={() => pick(null)}>
        <FolderGit2 size={16} aria-hidden="true" /><span>{none}</span>{selected === null && <Check size={16} className="agt-picker__check" aria-label="Chosen" />}
      </button>}
      {choices === null ? <div className="agt-picker__single" role="status">Loading repositories…</div>
        : choices.length === 0 ? <div className="agt-picker__single">No watched repositories.</div>
          : choices.map(choice => <button key={choice.id} type="button" className="agt-picker__row" onClick={() => pick(choice)}>
            {mark(choice.name, 16)}<span>{choice.name}</span>{choice.name === selected && <Check size={16} className="agt-picker__check" aria-label="Chosen" />}
          </button>)}
    </div>}
  </div>;
}
