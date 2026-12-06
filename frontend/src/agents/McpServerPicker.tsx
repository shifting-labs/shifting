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
import { Button, buttonVariants } from '@shifting/ui/slate';
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { Plug } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { errorMessage } from '../errorMessage';
import { settingsRoute } from '../settings/routes';
import type { McpServerDto } from '../types';

export default function McpServerPicker({ workspaceId, selected, onChange, disabled, open: shown, onOpenChange }: {
  workspaceId: string; selected: string[]; onChange: (ids: string[]) => Promise<void> | void; disabled: boolean;
  /** Given when the host also opens the picker, as /mcp in the composer does. */
  open?: boolean; onOpenChange?: (open: boolean) => void;
}) {
  const [ownOpen, setOwnOpen] = useState(false);
  const open = shown ?? ownOpen;
  const setOpen = (next: boolean) => {
    setOwnOpen(next);
    onOpenChange?.(next);
  };
  const [saving, setSaving] = useState(false);
  const [servers, setServers] = useState<McpServerDto[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss(event => {
    setOpen(false);
    if (event.type === 'keydown') trigger.current?.focus();
  }, true, open);
  const read = useCallback(() => window.bridge.getMcpServers(workspaceId), [workspaceId]);
  useEffect(() => {
    if (!open) return;
    let active = true;
    setServers(null);
    setError(null);
    read()
      .then(rows => { if (active) setServers(rows); })
      .catch(failure => { if (active) setError(errorMessage(failure)); });
    return () => { active = false; };
  }, [open, read]);
  const loaded = servers !== null;
  useEffect(() => {
    if (open && loaded) ref.current?.querySelector<HTMLElement>('input:enabled, button:enabled, a')?.focus();
  }, [open, loaded, ref]);

  const change = async (ids: string[]) => {
    setSaving(true);
    setError(null);
    try { await onChange(ids); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setSaving(false); }
  };
  return <div className="agt-picker" onMouseDown={e => e.stopPropagation()}>
    <button ref={trigger} type="button" className="agt-compose__chip" aria-label={`MCP servers, ${selected.length} selected`} aria-haspopup="dialog"
      aria-expanded={open} aria-controls={open ? id : undefined} disabled={disabled} onClick={() => setOpen(!open)}>
      <Plug size={13} aria-hidden="true" />MCP{selected.length > 0 && ` · ${selected.length}`}
    </button>
    {open && <div ref={ref} id={id} role="dialog" aria-label="MCP servers for this conversation" className="agt-picker__card agt-mcp-picker">
      <div className="agt-picker__heading">MCP servers for this conversation</div>
      {error && <div role="alert" className="agt-mcp-note">{error}</div>}
      {servers === null && !error && <div role="status" className="agt-mcp-note">Loading servers…</div>}
      {servers?.length === 0 && <div className="agt-mcp-note">No servers available for this repository.</div>}
      {servers?.map(server => {
        const checked = selected.includes(server.id);
        return <div key={server.id} className="agt-mcp-row">
          <label className="agt-picker__row">
            <input type="checkbox" checked={checked} disabled={saving || disabled} onChange={e => {
              void change(e.target.checked ? [...selected, server.id] : selected.filter(value => value !== server.id));
            }} /><span>{server.name}</span>
          </label>
        </div>;
      })}
      {servers !== null && selected.some(s => !servers.some(server => server.id === s)) && <Button variant="outline" size="sm" className="agt-action" type="button" disabled={saving || disabled}
        onClick={() => void change(selected.filter(s => servers.some(server => server.id === s)))}>Clear unavailable selections</Button>}
      <a data-slot="button" className={buttonVariants({ variant: 'outline', size: 'sm', className: 'agt-action' })} href={settingsRoute('mcp')}>Manage MCP servers</a>
    </div>}
  </div>;
}
