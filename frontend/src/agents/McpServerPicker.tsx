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
import { Plug } from 'lucide-react';
import { usePopoverDismiss } from '@bytequay/ui/usePopoverDismiss';
import { plural } from '@bytequay/ui/displayText';
import { errorMessage } from '../errorMessage';
import { MCP_STATUSES } from '../settings/mcpContracts';
import { settingsRoute } from '../settings/routes';
import type { McpServerDto } from '../types';

export default function McpServerPicker({ workspaceId, selected, onChange, disabled }: {
  workspaceId: string; selected: string[]; onChange: (ids: string[]) => Promise<void> | void; disabled: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [servers, setServers] = useState<McpServerDto[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const id = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss(event => {
    setOpen(false);
    if (event.type === 'keydown') trigger.current?.focus();
  }, true, open);
  useEffect(() => {
    if (!open) return;
    let active = true;
    setServers(null);
    setError(null);
    window.bridge.getMcpServers(workspaceId)
      .then(rows => { if (active) setServers(rows); })
      .catch(failure => { if (active) setError(errorMessage(failure)); });
    return () => { active = false; };
  }, [open, workspaceId]);
  useEffect(() => {
    if (open && servers) ref.current?.querySelector<HTMLElement>('input:enabled, a')?.focus();
  }, [open, servers, ref]);

  const change = async (ids: string[]) => {
    setSaving(true);
    setError(null);
    try { await onChange(ids); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setSaving(false); }
  };
  return <div className="agt-picker" onMouseDown={e => e.stopPropagation()}>
    <button ref={trigger} type="button" className="agt-compose__chip" aria-label={`MCP servers, ${selected.length} selected`} aria-haspopup="dialog"
      aria-expanded={open} aria-controls={open ? id : undefined} disabled={disabled} onClick={() => setOpen(value => !value)}>
      <Plug size={13} aria-hidden="true" />MCP{selected.length > 0 && ` · ${selected.length}`}
    </button>
    {open && <div ref={ref} id={id} role="dialog" aria-label="MCP servers for this conversation" className="agt-picker__card agt-mcp-picker">
      <div className="agt-picker__heading">MCP servers for this conversation</div>
      {error && <div role="alert" className="agt-mcp-note">{error}</div>}
      {servers === null && !error && <div role="status" className="agt-mcp-note">Loading servers…</div>}
      {servers?.length === 0 && <div className="agt-mcp-note">No servers available for this repository.</div>}
      {servers?.map(server => {
        const checked = selected.includes(server.id);
        return <label key={server.id} className="agt-picker__row">
          <input type="checkbox" checked={checked} disabled={saving || disabled || (!checked && server.status !== 'CONNECTED')} onChange={e => {
            void change(e.target.checked ? [...selected, server.id] : selected.filter(value => value !== server.id));
          }} /><span>{server.name}<small>{server.status === 'CONNECTED' ? plural(server.tools.length, 'tool') : MCP_STATUSES[server.status]}</small></span>
        </label>;
      })}
      {servers !== null && selected.some(s => !servers.some(server => server.id === s)) && <button className="agt-action" type="button" disabled={saving || disabled}
        onClick={() => void change(selected.filter(s => servers.some(server => server.id === s)))}>Clear unavailable selections</button>}
      <a className="agt-action" href={settingsRoute('mcp')}>Manage MCP servers</a>
    </div>}
  </div>;
}
