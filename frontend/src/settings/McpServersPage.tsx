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
import { useCallback, useEffect, useRef, useState } from 'react';
import type { McpServerAction, McpServerDto, McpServerInput, WorkspaceDto } from '../types';
import { errorMessage } from '../errorMessage';
import { useAsyncAction } from '../useAsyncAction';
import { AddAction, Dialog, Segmented, SettingsCard, SettingsRow, StatusDot } from './primitives';
import { MCP_STATUSES, mcpArguments, mcpEnvironment } from './mcpContracts';

export default function McpServersPage({ workspaces, currentWorkspaceId, onUse }: {
  workspaces: WorkspaceDto[]; currentWorkspaceId?: string; onUse?: (workspaceId: string, serverId: string) => void;
}) {
  const [servers, setServers] = useState<McpServerDto[] | null>(null);
  const [editing, setEditing] = useState<McpServerDto | 'new' | null>(null);
  const [removing, setRemoving] = useState<McpServerDto | null>(null);
  const [using, setUsing] = useState<McpServerDto | null>(null);
  const [repo, setRepo] = useState('');
  const [details, setDetails] = useState<string | null>(null);
  const { busy, error, setError, run } = useAsyncAction();
  const version = useRef(0);
  const read = useCallback(async () => {
    const ticket = ++version.current;
    try {
      const rows = await window.bridge.getMcpServers();
      if (ticket === version.current) { setServers(rows); setError(null); }
    } catch (failure) { if (ticket === version.current) setError(errorMessage(failure)); }
  }, [setError]);
  useEffect(() => { void read(); }, [read]);
  const waiting = servers?.some(s => s.status === 'AUTHENTICATING' || s.status === 'CONNECTING');
  useEffect(() => {
    if (!waiting || busy) return;
    let active = true;
    const poll = async () => {
      await read();
      if (active) timer = window.setTimeout(poll, 1500);
    };
    let timer = window.setTimeout(poll, 1500);
    return () => { active = false; window.clearTimeout(timer); };
  }, [waiting, busy, read]);

  const apply = (rows: McpServerDto[]) => {
    ++version.current;
    setServers(rows);
  };
  const change = (id: string, action: McpServerAction) => void run(async () => apply(await window.bridge.changeMcpConnection(id, action)));
  const authenticate = (id: string) => void run(async () => {
    try {
      await window.bridge.authenticateMcpServer(id);
    } finally {
      await read();
    }
  });
  const eligible = (server: McpServerDto) => workspaces.filter(w => server.allRepositories || server.workspaceIds.includes(w.id));
  return <div className="setw-page">
    <h1>MCP servers</h1>
    {error && <div className="setw-error" role="alert">{error} <Button variant="outline" type="button" className="setw-btn" onClick={() => void read()}>Refresh</Button></div>}
    <SettingsCard footer={<AddAction label="Add server" onClick={() => setEditing('new')} />}>
      {servers?.map(server => {
        const connected = server.status === 'CONNECTED';
        const pending = server.status === 'AUTHENTICATING' || server.status === 'CONNECTING';
        const repos = eligible(server);
        return <div key={server.id} className="setw-mcp-server">
          <SettingsRow title={server.name} subtitle={<>
            <span className="setw-mcp-target">{server.target}</span>
            <StatusDot tone={connected ? 'ok' : server.status === 'ERROR' ? 'bad' : server.status === 'AUTH_REQUIRED' ? 'warn' : 'idle'} />{' '}{MCP_STATUSES[server.status]}
            {connected && ` · ${server.tools.length} ${server.tools.length === 1 ? 'tool' : 'tools'}`}
            {' · '}{server.allRepositories ? 'All repositories' : `${server.workspaceIds.length} selected ${server.workspaceIds.length === 1 ? 'repository' : 'repositories'}`}
          </>}>
            {connected && onUse && <Button variant="outline" type="button" className="setw-btn" disabled={busy || repos.length === 0} onClick={() => {
              if (repos.length === 1) { onUse(repos[0].id, server.id); return; }
              setRepo(repos.find(w => w.id === currentWorkspaceId)?.id ?? repos[0]?.id ?? ''); setUsing(server);
            }}>Use in composer</Button>}
            {!connected && !pending && (server.status === 'AUTH_REQUIRED' && server.auth === 'OAUTH'
              ? <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => authenticate(server.id)}>Authenticate</Button>
              : server.status === 'AUTH_REQUIRED' && server.auth === 'BEARER'
                ? <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => setEditing(server)}>Set token</Button>
                : <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => change(server.id, 'connect')}>{server.status === 'ERROR' ? 'Retry' : 'Connect'}</Button>)}
            <Button variant="ghost" type="button" className="setw-btn is-quiet" aria-label={`Details for ${server.name}`} aria-expanded={details === server.id} onClick={() => setDetails(details === server.id ? null : server.id)}>Details</Button>
          </SettingsRow>
          {server.error && <div className="setw-mcp-error" role="alert">{server.error}</div>}
          {details === server.id && <div className="setw-mcp-details">
            <div>{server.transport === 'HTTP' ? 'Streamable HTTP' : 'Local command (stdio)'}{server.auth === 'OAUTH' ? ' · Browser sign-in' : server.auth === 'BEARER' ? ' · Bearer token' : ''}{server.hasEnvironment ? ' · Environment saved' : ''}</div>
            {connected && <div className="setw-mcp-tools">{server.tools.map(tool => <code key={tool}>{tool}</code>)}</div>}
            <div className="setw-mcp-actions">
              {connected && <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => change(server.id, 'connect')}>Reconnect</Button>}
              {server.status !== 'DISCONNECTED' && <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => change(server.id, 'disconnect')}>Disconnect</Button>}
              {server.auth === 'OAUTH' && !pending && server.status !== 'AUTH_REQUIRED' && <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => change(server.id, 'sign-out')}>Sign out</Button>}
              <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={() => setEditing(server)}>Edit</Button>
              <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy} onClick={() => setRemoving(server)}>Remove</Button>
            </div>
          </div>}
        </div>;
      })}
      {(servers === null || servers.length === 0) && <div className="setw-row-empty">{servers === null ? 'Loading servers…' : 'No MCP servers added'}</div>}
    </SettingsCard>
    {editing && <ServerEditor server={editing === 'new' ? null : editing} workspaces={workspaces} currentWorkspaceId={currentWorkspaceId} onCancel={() => setEditing(null)}
      onSave={async input => { apply(await window.bridge.saveMcpServer(editing === 'new' ? null : editing.id, input)); setEditing(null); }} />}
    {removing && <Dialog title={`Remove ${removing.name}?`} confirmLabel="Remove server" confirmDisabled={busy}
      onCancel={() => setRemoving(null)} onConfirm={() => { const id = removing.id; setRemoving(null); void run(async () => apply(await window.bridge.removeMcpServer(id))); }}>
      <p>This removes the connection and its saved credentials from Shifting.</p>
    </Dialog>}
    {using && <Dialog title={`Use ${using.name} in composer`} confirmLabel="Open composer" confirmDisabled={!repo} onCancel={() => setUsing(null)} onConfirm={() => { onUse?.(repo, using.id); setUsing(null); }}>
      <label className="setw-field-label" htmlFor="mcp-use-repo">Repository</label>
      <select className="setw-mcp-select" id="mcp-use-repo" value={repo} onChange={e => setRepo(e.target.value)}>{eligible(using).map(w => <option key={w.id} value={w.id}>{w.selectedOwner}/{w.selectedRepo}</option>)}</select>
    </Dialog>}
  </div>;
}

function ServerEditor({ server, workspaces, currentWorkspaceId, onSave, onCancel }: {
  server: McpServerDto | null; workspaces: WorkspaceDto[]; currentWorkspaceId?: string; onSave: (input: McpServerInput) => Promise<void>; onCancel: () => void;
}) {
  const [name, setName] = useState(server?.name ?? '');
  const [transport, setTransport] = useState<McpServerInput['transport']>(server?.transport ?? 'HTTP');
  const [url, setUrl] = useState(server?.transport === 'HTTP' ? server.target : '');
  const [command, setCommand] = useState(server?.transport === 'STDIO' ? server.target : '');
  const [args, setArgs] = useState(server?.args.join('\n') ?? '');
  const [auth, setAuth] = useState<McpServerInput['auth']>(server?.auth ?? 'OAUTH');
  const [clientId, setClientId] = useState(server?.clientId ?? '');
  const [callbackPort, setCallbackPort] = useState(server?.callbackPort?.toString() ?? '');
  const [token, setToken] = useState('');
  const [environment, setEnvironment] = useState('');
  const [all, setAll] = useState(server?.allRepositories ?? false);
  const [selected, setSelected] = useState(server?.workspaceIds ?? (currentWorkspaceId ? [currentWorkspaceId] : []));
  const { run, busy, error } = useAsyncAction();
  const http = transport === 'HTTP';
  const target = (http ? url : command).trim();
  const bearer = http && auth === 'BEARER';
  const needsToken = bearer && (server?.auth !== 'BEARER' || target !== server?.target || server?.status === 'AUTH_REQUIRED');
  return <Dialog title={server ? 'Edit MCP server' : 'Add MCP server'} confirmLabel={server ? 'Save changes' : 'Add server'}
    confirmDisabled={busy || !name.trim() || !target || (needsToken && !token.trim())} onCancel={() => { if (!busy) onCancel(); }}
    onConfirm={() => void run(() => onSave({ name: name.trim(), transport, target, args: http ? [] : mcpArguments(args),
      auth: http ? auth : 'NONE', clientId: http && auth === 'OAUTH' ? clientId.trim() || null : null,
      callbackPort: http && auth === 'OAUTH' && callbackPort.trim() ? Number(callbackPort) : null,
      ...(bearer && token.trim() ? { token: token.trim() } : {}), ...(!http && environment.trim() ? { environment: mcpEnvironment(environment) } : {}),
      allRepositories: all, workspaceIds: all ? [] : selected }))}>
    {error && <div className="setw-error" role="alert">{error}</div>}
    <fieldset className="setw-mcp-fields" disabled={busy}>
      <label><span className="setw-field-label">Name</span><input value={name} maxLength={100} onChange={e => setName(e.target.value)} autoFocus /></label>
      <label><span className="setw-field-label">Transport</span><select value={transport} onChange={e => setTransport(e.target.value as McpServerInput['transport'])}>
        <option value="HTTP">Remote (Streamable HTTP)</option><option value="STDIO">Local command (stdio)</option></select></label>
      {http ? <>
        <label><span className="setw-field-label">Server URL</span><input type="url" placeholder="https://example.com/mcp" value={url} onChange={e => setUrl(e.target.value)} /></label>
        <label><span className="setw-field-label">Authentication</span><select value={auth} onChange={e => setAuth(e.target.value as McpServerInput['auth'])}>
          <option value="OAUTH">Browser sign-in (OAuth)</option><option value="BEARER">Bearer token</option><option value="NONE">None</option></select></label>
        {auth === 'OAUTH' && <label><span className="setw-field-label">OAuth client ID (optional)</span><input value={clientId} onChange={e => setClientId(e.target.value)} placeholder="For a pre-registered application" /></label>}
        {auth === 'OAUTH' && <label><span className="setw-field-label">Callback port (optional)</span><input type="number" min={1} max={65535} value={callbackPort} onChange={e => setCallbackPort(e.target.value)} placeholder="Any free port" />
          {/^\d+$/.test(callbackPort.trim()) && <span className="setw-dialog-hint">Register http://127.0.0.1:{callbackPort.trim()}/oauth/callback as the redirect URI.</span>}</label>}
        {bearer && <label><span className="setw-field-label">Bearer token</span><input autoComplete="new-password" type="password" value={token} placeholder={needsToken ? '' : 'Leave blank to keep the saved token'} onChange={e => setToken(e.target.value)} /></label>}
      </> : <>
        <p className="setw-dialog-hint">Connecting runs this command on your Mac with your user’s access. Repository access controls which conversations can use its tools.</p>
        <label><span className="setw-field-label">Command</span><input value={command} placeholder="/path/to/mcp-server" onChange={e => setCommand(e.target.value)} /></label>
        <label><span className="setw-field-label">Arguments (one per line)</span><textarea rows={2} value={args} onChange={e => setArgs(e.target.value)} /></label>
        <label><span className="setw-field-label">Environment variables (one NAME=value per line)</span><textarea rows={2} spellCheck={false} autoComplete="off" value={environment}
          placeholder={server?.hasEnvironment ? 'Saved variables are kept; entering any replaces them all' : 'DB_PASSWORD=…'} onChange={e => setEnvironment(e.target.value)} /></label>
      </>}
      <div><div className="setw-field-label">Repository access</div><Segmented label="Repository access" value={all ? 'all' : 'selected'}
        options={[{ value: 'all', label: 'All repositories' }, { value: 'selected', label: 'Selected repositories' }]} onChange={v => setAll(v === 'all')} /></div>
      {!all && <div className="setw-mcp-repos">
        {workspaces.map(w => <label key={w.id}><input type="checkbox" checked={selected.includes(w.id)} onChange={e => setSelected(e.target.checked ? [...selected, w.id] : selected.filter(id => id !== w.id))} />{w.selectedOwner}/{w.selectedRepo}</label>)}
        {selected.length === 0 && <span className="setw-dialog-hint">Choose a repository to make this server available in its composer.</span>}
      </div>}
    </fieldset>
  </Dialog>;
}
