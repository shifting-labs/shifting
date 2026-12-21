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
import { ChevronDown, ChevronLeft, ChevronRight, Globe, Pencil, Plus, SquareTerminal, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { McpLaneDto, McpServerDto, McpServerInput, WorkspaceDto } from '../types';
import { errorMessage } from '../errorMessage';
import { useAsyncAction } from '../useAsyncAction';
import { Dialog, Segmented } from './primitives';
import { mcpArguments, mcpEnvironment } from './mcpContracts';
import { plural } from '@shifting/ui/displayText';
import { settingsRoute } from './routes';
import { AgentMark, LaneIcon, type LaneKind, type LaneRow, laneName, laneRow, useMcpLanes } from './mcpLanes';

function names(rows: { lane: McpLaneDto }[]) {
  const all = rows.map(row => laneName(row.lane).name);
  return all.length === 1 ? all[0] : `${all.slice(0, -1).join(', ')} and ${all[all.length - 1]}`;
}

/** One chip per kind of answer, its sentence as the title, so a long list of accounts stays one line. */
function chips(rows: { lane: McpLaneDto; row: LaneRow }[]) {
  const order: LaneKind[] = ['connected', 'signin', 'waiting', 'failed', 'checking', 'unknown', 'unsupported', 'unavailable'];
  return order.flatMap(kind => {
    const matched = rows.filter(entry => entry.row.kind === kind);
    if (matched.length === 0) return [];
    const say = kind === 'connected' ? `${plural(matched.length, 'account')} connected`
      : kind === 'signin' ? `${names(matched)} ${matched.length === 1 ? 'needs' : 'need'} a sign-in`
      : kind === 'failed' || kind === 'unavailable' ? matched.map(({ lane, row }) => `${laneName(lane).name}: ${row.say || row.word}`).join('\n')
      : `${names(matched)}: ${matched[0].row.word.toLowerCase()}`;
    return [{ kind, count: matched.length, say }];
  });
}

function repositories(server: McpServerDto, workspaces: WorkspaceDto[]) {
  if (server.allRepositories) return { short: 'All repositories', full: '' };
  const chosen = workspaces.filter(w => server.workspaceIds.includes(w.id)).map(w => `${w.selectedOwner}/${w.selectedRepo}`);
  return { short: plural(server.workspaceIds.length, 'repository', 'repositories'), full: chosen.join(', ') };
}

function where(server: McpServerDto) {
  if (server.transport === 'STDIO') return { short: [server.target, ...server.args].join(' '), full: [server.target, ...server.args].join(' ') };
  try { return { short: new URL(server.target).host, full: server.target }; }
  catch { return { short: server.target, full: server.target }; }
}

function signInWords(server: McpServerDto) {
  if (server.transport === 'STDIO' || server.auth === 'NONE') return 'None';
  return server.auth === 'OAUTH' ? 'Browser sign-in' : server.hasToken ? 'Header token, saved' : 'Header token, not set';
}

function ServerTile({ server }: { server: McpServerDto }) {
  return <span className="mcp-tile">{server.transport === 'STDIO' ? <SquareTerminal size={16} aria-hidden="true" /> : <Globe size={16} aria-hidden="true" />}</span>;
}

export default function McpServersPage({ workspaces, currentWorkspaceId }: { workspaces: WorkspaceDto[]; currentWorkspaceId?: string }) {
  const [servers, setServers] = useState<McpServerDto[] | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const [editing, setEditing] = useState<McpServerDto | 'new' | null>(null);
  const [removing, setRemoving] = useState<McpServerDto | null>(null);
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
  const lanes = useMcpLanes(servers?.map(server => server.id) ?? null);
  const apply = (rows: McpServerDto[]) => {
    ++version.current;
    setServers(rows);
  };
  const open = servers?.find(server => server.id === openId) ?? null;
  const rowsFor = (server: McpServerDto) => (lanes.lanes ?? []).map(lane => ({ lane, row: laneRow(server, lane, lanes.isChecking(server.id, lane.laneId)) }));
  const shownError = error ?? lanes.error;

  return <div className="setw-page mcp-page">
    {open === null ? <>
      <div className="mcp-head"><h1>MCP servers</h1>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => setEditing('new')}><Plus size={16} aria-hidden="true" />Add server</Button></div>
      {shownError && <div className="setw-error" role="alert">{shownError} <Button variant="outline" type="button" className="setw-btn" onClick={() => void read()}>Refresh</Button></div>}
      {(servers !== null || shownError === null) && <section className="mcp-card">
        {servers?.map(server => {
          const target = where(server);
          const repos = repositories(server, workspaces);
          return <button key={server.id} type="button" className="mcp-row is-link" onClick={() => setOpenId(server.id)}>
            <ServerTile server={server} />
            <span className="mcp-main">
              <span className="mcp-title"><span className="mcp-cut">{server.name}</span></span>
              <span className="mcp-sub"><span className="mcp-cut" title={target.full}>{target.short}</span><span aria-hidden="true">·</span><span className="mcp-fixed" title={repos.full || undefined}>{repos.short}</span></span>
            </span>
            <span className="mcp-chips">{chips(rowsFor(server)).map(chip =>
              <span key={chip.kind} className="mcp-chip" title={chip.say}><LaneIcon kind={chip.kind} size={14} /><span aria-hidden="true">{chip.count}</span><span className="sr-only">{chip.say}</span></span>)}</span>
            <ChevronRight size={16} className="mcp-icon is-idle" aria-hidden="true" />
          </button>;
        })}
        {servers === null && <div className="mcp-row"><span className="mcp-main is-muted">Loading servers…</span></div>}
        {servers?.length === 0 && <div className="mcp-row"><span className="mcp-main is-muted">No servers yet. Add one and every agent gets its tools.</span></div>}
      </section>}
    </> : <ServerPage server={open} workspaces={workspaces} rows={rowsFor(open)} error={shownError} lanes={lanes} onBack={() => setOpenId(null)}
      onEdit={() => setEditing(open)} onRemove={() => setRemoving(open)} />}
    {editing && <ServerEditor server={editing === 'new' ? null : editing} workspaces={workspaces} currentWorkspaceId={currentWorkspaceId} onCancel={() => setEditing(null)}
      onSave={async input => {
        const before = new Set(servers?.map(server => server.id));
        const rows = await window.bridge.saveMcpServer(editing === 'new' ? null : editing.id, input);
        apply(rows);
        setEditing(null);
        if (editing === 'new') setOpenId(rows.find(server => !before.has(server.id))?.id ?? null);
        else void lanes.recheck([editing.id]);
      }} />}
    {removing && <Dialog title={`Remove ${removing.name}?`} confirmLabel="Remove server" confirmDisabled={busy}
      onCancel={() => setRemoving(null)} onConfirm={() => {
        const id = removing.id;
        setRemoving(null);
        void run(async () => { apply(await window.bridge.removeMcpServer(id)); setOpenId(null); });
      }}>
      <p className="mcp-hint">Every agent loses its tools and signs out of it. Tasks that use it keep running without it.</p>
    </Dialog>}
  </div>;
}

function ServerPage({ server, workspaces, rows, error, lanes, onBack, onEdit, onRemove }: {
  server: McpServerDto; workspaces: WorkspaceDto[]; rows: { lane: McpLaneDto; row: LaneRow }[]; error: string | null;
  lanes: ReturnType<typeof useMcpLanes>; onBack: () => void; onEdit: () => void; onRemove: () => void;
}) {
  const [folded, setFolded] = useState<string | null>(null);
  const repos = repositories(server, workspaces);
  const facts: [string, string, boolean][] = server.transport === 'STDIO'
    ? [['Command', server.target, true], ...(server.args.length > 0 ? [['Arguments', server.args.join(' '), true] as [string, string, boolean]] : []),
      ['Variables', server.hasEnvironment ? 'Saved' : 'None', false], ['Sign-in', 'None', false]]
    : [['URL', server.target, true], ['Sign-in', signInWords(server), false],
      ...(server.clientId ? [['Client ID', server.clientId, true] as [string, string, boolean]] : []),
      ...(server.hasClientSecret ? [['Client secret', 'Saved', false] as [string, string, boolean]] : []),
      ...(server.callbackPort !== null ? [['Callback port', String(server.callbackPort), false] as [string, string, boolean]] : [])];
  facts.push(['Repositories', repos.full || repos.short, false]);
  return <>
    <button type="button" className="mcp-crumb" onClick={onBack}><ChevronLeft size={16} aria-hidden="true" />MCP servers</button>
    <div className="mcp-head">
      <ServerTile server={server} />
      <h1 className="mcp-cut" title={server.name}>{server.name}</h1>
      <Button variant="outline" type="button" className="setw-btn" onClick={onEdit}><Pencil size={16} aria-hidden="true" />Edit</Button>
      <Button variant="outline" type="button" className="setw-btn mcp-remove" onClick={onRemove}><Trash2 size={16} aria-hidden="true" />Remove</Button>
    </div>
    {error && <div className="setw-error" role="alert">{error}</div>}
    <section className="mcp-card">
      {facts.map(([key, value, mono]) => <div key={key} className="mcp-kv"><span>{key}</span><span className={`mcp-cut${mono ? ' is-mono' : ''}`} title={value}>{value}</span></div>)}
    </section>
    <h2 className="setw-section">Agents</h2>
    <section className="mcp-card">
      {lanes.lanes === null && <div className="mcp-row"><span className="mcp-main is-muted">Checking agents…</span></div>}
      {lanes.lanes?.length === 0 && <div className="mcp-row"><span className="mcp-main is-muted">No agents are set up yet.</span></div>}
      {rows.map(({ lane, row }) => {
        const { name, via } = laneName(lane);
        const open = row.kind === 'connected' && folded === lane.laneId;
        const pending = lanes.isPending(server.id, lane.laneId);
        const action = row.action;
        return <div key={lane.laneId} className="mcp-lane">
          <div className="mcp-row">
            <span className={`mcp-tile${row.kind === 'failed' ? ' is-bad' : ''}`}><AgentMark lane={lane} /></span>
            <span className="mcp-main">
              <span className="mcp-title"><span className="mcp-cut">{name}</span>{via && <span className="mcp-cut is-muted">{via}</span>}</span>
              <span className="mcp-state" title={row.say || undefined}><LaneIcon kind={row.kind} size={14} /><span className={row.kind === 'unavailable' ? 'mcp-cut' : 'mcp-fixed'}>{row.word}</span>
                {row.kind === 'connected' && <><span aria-hidden="true">·</span><button type="button" className="mcp-twist" aria-expanded={open}
                  onClick={() => setFolded(open ? null : lane.laneId)}>{plural(row.tools.length, 'tool')}{open ? <ChevronDown size={14} aria-hidden="true" /> : <ChevronRight size={14} aria-hidden="true" />}</button></>}
                {row.detail && <><span aria-hidden="true">·</span><span className="mcp-cut">{row.detail}</span></>}
              </span>
            </span>
            {action && <Button variant="outline" size="sm" type="button"
              className={`setw-btn mcp-sm${action === 'Cancel' || action === 'Sign out' ? ' mcp-quiet' : ''}`} disabled={pending} aria-label={`${action} ${name}`} onClick={() => void lanes.act(server.id, lane.laneId, action)}>{action}</Button>}
            {row.kind === 'unavailable' && <a className="mcp-link" href={settingsRoute('models')}>Set up in Models<ChevronRight size={14} aria-hidden="true" /></a>}
          </div>
          {open && <div className="mcp-fold">{row.tools.map(tool => <span key={tool} className="mcp-tool">{tool}</span>)}</div>}
        </div>;
      })}
    </section>
  </>;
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
  const [advanced, setAdvanced] = useState(Boolean(server?.clientId) || server?.callbackPort != null);
  const [token, setToken] = useState('');
  const [clientSecret, setClientSecret] = useState('');
  const [environment, setEnvironment] = useState('');
  const [all, setAll] = useState(server?.allRepositories ?? true);
  const [selected, setSelected] = useState(server?.workspaceIds ?? (currentWorkspaceId ? [currentWorkspaceId] : []));
  const { run, busy, error } = useAsyncAction();
  const http = transport === 'HTTP';
  const target = (http ? url : command).trim();
  const bearer = http && auth === 'BEARER';
  const tokenKept = bearer && server?.auth === 'BEARER' && target === server.target && server.hasToken;
  const client = http && auth === 'OAUTH' ? clientId.trim() : '';
  // The backend keeps a secret only for the same address and client, as it keeps a token.
  const secretKept = client !== '' && server?.auth === 'OAUTH' && target === server.target && client === server.clientId && server.hasClientSecret;
  const port = /^\d+$/.test(callbackPort.trim()) ? callbackPort.trim() : null;
  return <Dialog title={server ? `Edit ${server.name}` : 'Add server'} confirmLabel={server ? 'Save' : 'Add server'}
    confirmDisabled={busy || !name.trim() || !target || (bearer && !tokenKept && !token.trim()) || (!all && selected.length === 0)}
    onCancel={() => { if (!busy) onCancel(); }}
    onConfirm={() => void run(() => onSave({ name: name.trim(), transport, target, args: http ? [] : mcpArguments(args),
      auth: http ? auth : 'NONE', clientId: client || null,
      callbackPort: http && auth === 'OAUTH' && port !== null ? Number(port) : null,
      ...(bearer && token.trim() ? { token: token.trim() } : {}), ...(client && clientSecret.trim() ? { clientSecret: clientSecret.trim() } : {}), ...(!http && environment.trim() ? { environment: mcpEnvironment(environment) } : {}),
      allRepositories: all, workspaceIds: all ? [] : selected }))}>
    {error && <div className="setw-error" role="alert">{error}</div>}
    <fieldset className="mcp-fields" disabled={busy}>
      <label className="mcp-field"><span className="mcp-label">Name</span><input value={name} maxLength={100} onChange={e => setName(e.target.value)} autoFocus /></label>
      <div className="mcp-field"><span className="mcp-label">Kind</span><Segmented label="Kind" value={transport}
        options={[{ value: 'HTTP', label: 'Remote URL' }, { value: 'STDIO', label: 'Local command' }]} onChange={setTransport} /></div>
      {http ? <>
        <label className="mcp-field"><span className="mcp-label">URL</span><input type="url" placeholder="https://example.com/mcp" value={url} onChange={e => setUrl(e.target.value)} /></label>
        <div className="mcp-field"><span className="mcp-label">Sign-in</span><Segmented label="Sign-in" value={auth}
          options={[{ value: 'OAUTH', label: 'Browser' }, { value: 'BEARER', label: 'Header token' }, { value: 'NONE', label: 'None' }]} onChange={setAuth} /></div>
        {bearer && <label className="mcp-field"><span className="mcp-label">Token</span>
          <input autoComplete="new-password" type="password" value={token} placeholder={tokenKept ? '••••••••••••••••••••' : ''} onChange={e => setToken(e.target.value)} />
          {tokenKept && <span className="mcp-hint">Saved. Enter a new one to replace it.</span>}</label>}
        {auth === 'OAUTH' && <div className="mcp-field">
          <button type="button" className="mcp-twist is-strong" aria-expanded={advanced} onClick={() => setAdvanced(!advanced)}>
            {advanced ? <ChevronDown size={14} aria-hidden="true" /> : <ChevronRight size={14} aria-hidden="true" />}Advanced</button>
          {advanced && <>
            <div className="mcp-pair">
              <label className="mcp-field"><span className="mcp-label">Client ID</span><input className="is-mono" value={clientId} onChange={e => setClientId(e.target.value)} /></label>
              <label className="mcp-field"><span className="mcp-label">Callback port</span><input type="number" min={1} max={65535} value={callbackPort} onChange={e => setCallbackPort(e.target.value)} /></label>
            </div>
            <label className="mcp-field"><span className="mcp-label">Client secret</span>
              <input autoComplete="new-password" type="password" value={clientSecret} disabled={!client} placeholder={secretKept ? '••••••••••••••••••••' : ''}
                onChange={e => setClientSecret(e.target.value)} />
              <span className="mcp-hint">{secretKept ? 'Saved. Enter a new one to replace it.' : 'Leave empty unless the client has one.'} Claude signs in with it; Codex can’t.</span></label>
            {port !== null && <span className="mcp-hint">Register <span className="is-mono">http://localhost:{port}/callback</span> for Claude.
              Codex adds its own path after <span className="is-mono">http://127.0.0.1:{port}/callback/</span>.</span>}
          </>}
        </div>}
      </> : <>
        <label className="mcp-field"><span className="mcp-label">Command</span><input className="is-mono" value={command} placeholder="/path/to/mcp-server" onChange={e => setCommand(e.target.value)} />
          <span className="mcp-hint">Runs on this Mac with your access.</span></label>
        <label className="mcp-field"><span className="mcp-label">Arguments</span><textarea className="is-mono" rows={3} value={args} onChange={e => setArgs(e.target.value)} />
          <span className="mcp-hint">One per line.</span></label>
        <label className="mcp-field"><span className="mcp-label">Variables</span><textarea className="is-mono" rows={2} spellCheck={false} autoComplete="off" value={environment}
          placeholder={server?.hasEnvironment ? 'Saved. Entering any replaces them all.' : ''} onChange={e => setEnvironment(e.target.value)} />
          <span className="mcp-hint">One NAME=value per line.</span></label>
      </>}
      <div className="mcp-field"><span className="mcp-label">Repositories</span><Segmented label="Repositories" value={all ? 'all' : 'chosen'}
        options={[{ value: 'all', label: 'All repositories' }, { value: 'chosen', label: 'Chosen' }]} onChange={v => setAll(v === 'all')} />
        {!all && <div className="mcp-repos">
          {workspaces.map(w => <label key={w.id} className="mcp-opt"><input type="checkbox" checked={selected.includes(w.id)}
            onChange={e => setSelected(e.target.checked ? [...selected, w.id] : selected.filter(id => id !== w.id))} /><span className="mcp-cut">{w.selectedOwner}/{w.selectedRepo}</span></label>)}
        </div>}
      </div>
    </fieldset>
  </Dialog>;
}

