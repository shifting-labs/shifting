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
import { Pencil, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { SpaceTile } from '../BrowserTiles';
import { GroupMark, NewGroupDialog } from '../BrowserGroup';
import { GROUP_TYPES } from '../browserGroups';
import type { BrowserSpace, InAppBrowserState } from '../types';
import { AddAction, Dialog, SelectPill, SettingsCard, SettingsRow } from './primitives';

const LAST_USED = 'last';

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'Unable to update spaces.';
}

/** Names a new space or renames one. */
function NameDialog({ space, onSave, onCancel }: { space: BrowserSpace | null; onSave: (name: string) => Promise<void>; onCancel: () => void }) {
  const [name, setName] = useState(space?.name ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const save = () => {
    setBusy(true);
    setError(null);
    void onSave(name).catch(cause => { setError(message(cause)); setBusy(false); });
  };
  return <Dialog title={space ? `Rename ${space.name}` : 'Add a space'} confirmLabel={space ? 'Rename' : 'Add space'}
    confirmDisabled={busy || name.trim() === ''} onConfirm={save} onCancel={onCancel}>
    <label className="setw-field-label" htmlFor="browser-space-name">Name</label>
    <input id="browser-space-name" placeholder="Work or Personal" maxLength={40} value={name} disabled={busy} autoFocus
      onChange={event => setName(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && name.trim()) save(); }} />
    {!space && <div className="setw-dialog-hint">A new space starts signed out of every site, so a second account on a site can stay signed in beside the first.</div>}
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
  </Dialog>;
}

/** Settings → Browser → Sign-in spaces: each space keeps its own sign-ins. */
export function BrowserSpacesCard() {
  const [state, setState] = useState<InAppBrowserState | null>(null);
  const [naming, setNaming] = useState<BrowserSpace | 'new' | null>(null);
  const [removing, setRemoving] = useState<BrowserSpace | null>(null);
  const [makingGroup, setMakingGroup] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let current = true;
    void window.bridge.getInAppBrowserState().then(next => { if (current) setState(next); }, cause => setError(message(cause)));
    const off = window.bridge.onInAppBrowserState(next => setState(next));
    return () => { current = false; off(); };
  }, []);

  if (state === null) return null;
  // Groups are spaces with a type: they have their own section, and links never open in one.
  const spaces = state.spaces.filter(space => !space.type);
  const groups = state.spaces.filter(space => space.type);
  const { tabs } = state;
  const pagesIn = (space: BrowserSpace) => tabs.filter(tab => tab.spaceId === space.id && tab.url).length;
  const act = (action: Promise<void>) => {
    setError(null);
    void action.catch(cause => setError(message(cause)));
  };
  return <>
    <div className="setw-section">
      <span className="setw-section-title">Sign-in spaces</span>
      <span className="setw-section-note">Each space keeps its own sign-ins, so two accounts on one site can stay signed in.</span>
    </div>
    <SettingsCard footer={<AddAction label="Add a space" onClick={() => setNaming('new')} />}>
      {spaces.map(space => {
        const count = pagesIn(space);
        return <SettingsRow key={space.id} title={<span className="setw-space-name"><SpaceTile space={space} spaces={spaces} />{space.name}</span>}
          subtitle={count === 1 ? '1 page' : `${count} pages`}>
          <Button variant="ghost" size="icon" type="button" aria-label={`Rename ${space.name}`} title="Rename" onClick={() => setNaming(space)}><Pencil size={16} /></Button>
          {spaces.length > 1 && <Button variant="ghost" size="icon" type="button" aria-label={`Delete ${space.name}`} title="Delete"
            onClick={() => setRemoving(space)}><Trash2 size={16} /></Button>}
        </SettingsRow>;
      })}
      <SettingsRow title="Links open in" subtitle="Links from Shifting and from other apps. Links on a page stay in its space.">
        <SelectPill ariaLabel="Links open in" value={state.linksSpace ?? LAST_USED}
          label={spaces.find(space => space.id === state.linksSpace)?.name ?? 'Last space used'}
          options={[{ value: LAST_USED, label: 'Last space used' }, ...spaces.map(space => ({ value: space.id, label: space.name }))]}
          onSelect={value => act(window.bridge.setBrowserLinksSpace(value === LAST_USED ? null : value))} />
      </SettingsRow>
    </SettingsCard>
    <div className="setw-section">
      <span className="setw-section-title">Groups</span>
      <span className="setw-section-note">A group is one row in the column. Its pages stay pinned and keep their own sign-ins; a Slack group's pages are read for Home.</span>
    </div>
    <SettingsCard footer={<AddAction label="Add a group" onClick={() => setMakingGroup(true)} />}>
      {groups.map(group => {
        const count = pagesIn(group);
        return <SettingsRow key={group.id} title={<span className="setw-space-name">{group.type && <GroupMark type={group.type} />}{group.name}</span>}
          subtitle={`${group.type ? GROUP_TYPES[group.type].label : ''} · ${count === 1 ? '1 page' : `${count} pages`}`}>
          <Button variant="ghost" size="icon" type="button" aria-label={`Rename ${group.name}`} title="Rename" onClick={() => setNaming(group)}><Pencil size={16} /></Button>
          <Button variant="ghost" size="icon" type="button" aria-label={`Delete ${group.name}`} disabled={count > 0}
            title={count > 0 ? `Remove its ${count === 1 ? 'page' : `${count} pages`} in the group first` : 'Delete'} onClick={() => setRemoving(group)}><Trash2 size={16} /></Button>
        </SettingsRow>;
      })}
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {makingGroup && <NewGroupDialog onCancel={() => setMakingGroup(false)} onMade={() => setMakingGroup(false)} />}
    {naming !== null && <NameDialog space={naming === 'new' ? null : naming} onCancel={() => setNaming(null)}
      onSave={async name => {
        await (naming === 'new' ? window.bridge.addBrowserSpace(name) : window.bridge.renameBrowserSpace(naming.id, name));
        setNaming(null);
      }} />}
    {removing !== null && <Dialog title={`Delete the ${removing.name} ${removing.type ? 'group' : 'space'}?`} confirmLabel={busy ? 'Deleting…' : removing.type ? 'Delete group' : 'Delete space'} danger
      confirmDisabled={busy} onCancel={() => { if (!busy) setRemoving(null); }}
      onConfirm={() => {
        setBusy(true);
        void window.bridge.removeBrowserSpace(removing.id).then(() => setRemoving(null), cause => setError(message(cause))).finally(() => setBusy(false));
      }}>
      <p>{pagesIn(removing) === 0 ? 'It has no open pages.' : `Its ${pagesIn(removing) === 1 ? 'page closes' : `${pagesIn(removing)} pages close`}.`} You're signed out of every site in it, and its site data is deleted.</p>
    </Dialog>}
  </>;
}
