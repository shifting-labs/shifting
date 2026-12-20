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
import { useEffect, useId, useRef, useState } from 'react';
import { Plug } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { errorMessage } from '../errorMessage';
import { settingsRoute } from '../settings/routes';
import { AgentMark, LaneIcon, laneName, laneRow, useMcpLanes } from '../settings/mcpLanes';
import type { McpServerDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';

export default function McpServerPicker({ workspaceId, laneId, selected, onChange, disabled, open: shown, onOpenChange }: {
  workspaceId: string; laneId: string; selected: string[]; onChange: (ids: string[]) => Promise<void> | void; disabled: boolean;
  /** Given when the host also opens the picker, as /mcp in the composer does. */
  open?: boolean; onOpenChange?: (open: boolean) => void;
}) {
  const [ownOpen, setOwnOpen] = useState(false);
  const open = shown ?? ownOpen;
  const setOpen = (next: boolean) => {
    setOwnOpen(next);
    onOpenChange?.(next);
  };
  const id = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss(event => {
    setOpen(false);
    if (event.type === 'keydown') trigger.current?.focus();
  }, true, open);
  return <div className="agt-picker" onMouseDown={e => e.stopPropagation()}>
    <button ref={trigger} type="button" className="agt-compose__chip agt-mcp-chip" aria-label={`MCP servers, ${selected.length} selected`}
      title={selected.length === 0 ? 'MCP servers' : `MCP servers: ${selected.length} on`} aria-haspopup="dialog"
      aria-expanded={open} aria-controls={open ? id : undefined} disabled={disabled} onClick={() => setOpen(!open)}>
      <Plug size={16} aria-hidden="true" />{selected.length > 0 && selected.length}
    </button>
    {open && <div ref={ref} id={id} role="dialog" aria-label="MCP servers for this task" className="agt-picker__card agt-mcp-picker">
      <PickerCard workspaceId={workspaceId} laneId={laneId} selected={selected} onChange={onChange} disabled={disabled} />
    </div>}
  </div>;
}

/** Mounted only while open, so each opening asks the task's agent afresh. */
function PickerCard({ workspaceId, laneId, selected, onChange, disabled }: {
  workspaceId: string; laneId: string; selected: string[]; onChange: (ids: string[]) => Promise<void> | void; disabled: boolean;
}) {
  const [servers, setServers] = useState<McpServerDto[] | null>(null);
  const { busy: saving, error, setError, run } = useAsyncAction();
  const card = useRef<HTMLDivElement>(null);
  useEffect(() => {
    let active = true;
    window.bridge.getMcpServers(workspaceId)
      .then(rows => { if (active) setServers(rows); })
      .catch(failure => { if (active) setError(errorMessage(failure)); });
    return () => { active = false; };
  }, [workspaceId, setError]);
  const lanes = useMcpLanes(servers?.map(server => server.id) ?? null, laneId);
  const lane = lanes.lanes?.find(entry => entry.laneId === laneId) ?? null;
  const loaded = servers !== null;
  useEffect(() => {
    if (loaded) card.current?.querySelector<HTMLElement>('input:enabled, button:enabled, a')?.focus();
  }, [loaded]);

  const change = (ids: string[]) => run(() => onChange(ids));
  const availableSelection = servers && selected.filter(id => servers.some(server => server.id === id));
  const shownError = error ?? lanes.error;
  return <div ref={card} className="agt-mcp-card">
    <div className="agt-mcp-group"><span className="agt-mcp-grow">MCP for this task</span>
      {lane && <><AgentMark lane={lane} size={14} /><span className="agt-mcp-account">{laneName(lane).name}</span></>}</div>
    {shownError && <div role="alert" className="agt-mcp-note">{shownError}</div>}
    {lane?.unavailable && <div className="agt-mcp-note">{lane.unavailable}</div>}
    {servers === null && !error && <div role="status" className="agt-mcp-note">Loading servers…</div>}
    {servers?.length === 0 && <div className="agt-mcp-note">No servers available for this repository.</div>}
    {servers?.map(server => {
      const row = lane === null ? null : laneRow(server, lane, lanes.isChecking(server.id, laneId));
      const kind = row?.kind ?? 'checking';
      const locked = kind === 'signin' || kind === 'waiting' || kind === 'unsupported';
      const checked = selected.includes(server.id) && !locked;
      const action = row?.action === 'Sign out' ? null : row?.action ?? null;
      return <div key={server.id} className="agt-mcp-pick" title={row?.say || undefined}>
        <label className="agt-mcp-grow agt-mcp-label">
          <input type="checkbox" checked={checked} disabled={saving || disabled || locked} onChange={e => {
            void change(e.target.checked ? [...selected, server.id] : selected.filter(value => value !== server.id));
          }} /><span className="agt-mcp-cut">{server.name}</span>
        </label>
        <span className="agt-mcp-state"><LaneIcon kind={kind} size={14} />{kind === 'connected' ? `${row?.tools.length} ${row?.tools.length === 1 ? 'tool' : 'tools'}`
          : kind === 'waiting' ? 'Waiting' : row?.word ?? 'Checking'}</span>
        {action && <Button variant={action === 'Cancel' ? 'ghost' : 'outline'} size="sm" className="agt-action" type="button" disabled={lanes.isPending(server.id, laneId)}
          aria-label={`${action} ${server.name}`} onClick={() => void lanes.act(server.id, laneId, action)}>{action}</Button>}
        {kind === 'signin' && row?.detail && <div role="alert" className="agt-mcp-reason">{row.detail}</div>}
      </div>;
    })}
    {availableSelection && availableSelection.length < selected.length && <Button variant="outline" size="sm" className="agt-action" type="button" disabled={saving || disabled}
      onClick={() => void change(availableSelection)}>Clear unavailable selections</Button>}
    <div className="agt-mcp-foot"><span className="agt-mcp-grow">Changes apply from your next message.</span><a className="agt-mcp-link" href={settingsRoute('mcp')}>Manage</a></div>
  </div>;
}
