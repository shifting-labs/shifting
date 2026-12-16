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
import { Fragment, useMemo, useState, type ReactNode } from 'react';
import { Activity, AppWindow, ChevronDown, ChevronRight, Cpu, HardDrive, Laptop, MemoryStick, SquareTerminal } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { HISTORY, Spark, usePoll } from './live';
import { bytes, percent, share } from './model';
import { loadVerdict, type MacApp, type MacNow, type MacSort } from './thisMac';

const EVERY_MS = 2_000;
const SHOWN = 12;

const COLUMNS: Array<{ key: MacSort; label: string; title: string }> = [
  { key: 'cpu', label: 'CPU', title: 'Share of all cores, now' },
  { key: 'count', label: 'Processes', title: 'Processes it started, its own included' },
  { key: 'memory', label: 'Memory', title: 'Memory its processes hold, counted as Activity Monitor does' },
];
const PRESSURE_TONE = { normal: 'ok', warning: 'warn', critical: 'bad' } as const;

const load = (value: number) => value < 10 ? value.toFixed(1) : String(Math.round(value));
const whole = (value: number) => `${Math.round(value)}%`;

function sortValue(app: MacApp, sort: MacSort): number {
  return sort === 'cpu' ? app.cpu : sort === 'count' ? app.processes : app.memoryBytes;
}

function appIcon(kind: MacApp['kind']): ReactNode {
  switch (kind) {
    case 'shifting': return <Activity size={14} aria-hidden="true" />;
    case 'macos': return <Laptop size={14} aria-hidden="true" />;
    case 'app': return <AppWindow size={14} aria-hidden="true" />;
    case 'program': return <SquareTerminal size={14} aria-hidden="true" />;
  }
}

function Key({ parts }: { parts: Array<{ className: string; name: string; value: string }> }) {
  return (
    <div className="rs-dkey">
      {parts.map(part => <span key={part.name}><i className={part.className} /><span className="rs-cut">{part.name}</span><span className="rs-num rs-muted">{part.value}</span></span>)}
    </div>
  );
}

function Bar({ parts, label }: { parts: Array<{ className: string; name: string; amount: number }>; label: string }) {
  return (
    <div className="rs-dbar" role="img" aria-label={label}>
      {parts.filter(part => part.amount > 0).map(part => <i key={part.name} className={part.className} style={{ flex: part.amount }} />)}
    </div>
  );
}

/** The whole Mac: load, CPU, memory and disk, and every process counted under the app that started it. */
export default function ThisMacTab() {
  const [mac, setMac] = useState<MacNow | null>(null);
  const [loadHistory, setLoadHistory] = useState<number[]>([]);
  const [sort, setSort] = useState<MacSort>('cpu');
  const [open, setOpen] = useState<string | null>(null);
  const [all, setAll] = useState(false);

  usePoll(() => window.bridge.getMacNow(open ? { app: open, sort } : null), EVERY_MS, value => {
    setMac(value);
    setLoadHistory(history => [...history, value.load[0]].slice(-HISTORY));
  }, open);

  const sorted = useMemo(() => [...mac?.apps ?? []].sort((a, b) => sortValue(b, sort) - sortValue(a, sort) || b.memoryBytes - a.memoryBytes), [mac, sort]);
  const shown = all ? sorted : sorted.slice(0, SHOWN);
  const largest = { cpu: Math.max(0, ...sorted.map(app => app.cpu)), memory: Math.max(0, ...sorted.map(app => app.memoryBytes)) };
  const verdict = mac ? loadVerdict(mac.load[0], mac.cores, mac.cpu?.idle ?? null) : null;
  const cpu = mac?.cpu ?? null;
  const memory = mac?.memory ?? null;
  const disk = mac?.disk ?? null;
  const memoryParts = memory ? [
    { className: 'rs-m1', name: 'Apps', amount: memory.appBytes },
    { className: 'rs-m2', name: 'Wired', amount: memory.wiredBytes },
    { className: 'rs-m3', name: 'Compressed', amount: memory.compressedBytes },
    { className: 'rs-m4', name: 'Cached', amount: memory.cachedBytes },
    { className: 'rs-mfree', name: 'Free', amount: memory.freeBytes },
  ] : [];
  const cpuParts = cpu ? [
    { className: 'rs-c-user', name: 'Apps', amount: cpu.apps },
    { className: 'rs-c-sys', name: 'macOS', amount: cpu.system },
    { className: 'rs-c-idle', name: 'Idle', amount: cpu.idle },
  ] : [];
  const diskParts = disk ? [
    { className: 'rs-m2', name: 'Used', amount: disk.totalBytes - disk.freeBytes },
    { className: 'rs-mfree', name: 'Free', amount: disk.freeBytes },
  ] : [];

  return (
    <>
      <section className="rs-card rs-tiles" aria-label="This Mac now">
        <div className="rs-tile" title="Processes running or waiting for a core, averaged over the last minute">
          <div className="rs-tile__row">
            <div className="rs-tile__head"><Activity size={14} aria-hidden="true" />Load</div>
            {verdict && <span className={`rs-chip is-${verdict.tone}`}>{verdict.label}</span>}
          </div>
          <div className="rs-tile__value"><b>{mac ? load(mac.load[0]) : '—'}</b>{mac && <span className="rs-sub">on {mac.cores} cores</span>}</div>
          {mac && <div className="rs-loads rs-num"><span title="Average over 5 minutes">5 min {load(mac.load[1])}</span><span title="Average over 15 minutes">15 min {load(mac.load[2])}</span></div>}
          <Spark values={loadHistory} top={Math.max(mac?.cores ?? 1, ...loadHistory) * 1.1} />
        </div>
        <div className="rs-tile" title="Share of all cores busy, split into apps and the macOS kernel">
          <div className="rs-tile__head"><Cpu size={14} aria-hidden="true" />CPU</div>
          <div className="rs-tile__value"><b>{cpu ? whole(cpu.apps + cpu.system) : '—'}</b><span className="rs-sub">busy</span></div>
          <Bar parts={cpuParts} label={cpuParts.map(part => `${part.name} ${whole(part.amount)}`).join(', ')} />
          <Key parts={cpuParts.map(part => ({ ...part, value: whole(part.amount) }))} />
        </div>
        <div className="rs-tile rs-tile--wide" title="Memory apps can still get without macOS swapping, and how hard macOS is working to free memory">
          <div className="rs-tile__row">
            <div className="rs-tile__head"><MemoryStick size={14} aria-hidden="true" />Memory</div>
            {mac?.pressure && <span className={`rs-chip is-${PRESSURE_TONE[mac.pressure]}`}>Pressure {mac.pressure}</span>}
          </div>
          <div className="rs-tile__value">
            <b>{memory ? bytes(memory.availableBytes) || '0 MB' : '—'}</b>
            {memory && <span className="rs-sub">available of {bytes(memory.totalBytes)}{mac && mac.swapUsedBytes > 0 ? ` · swap ${bytes(mac.swapUsedBytes)} used` : ''}</span>}
          </div>
          <Bar parts={memoryParts} label={memoryParts.map(part => `${part.name} ${bytes(part.amount) || 'none'}`).join(', ')} />
          <Key parts={memoryParts.map(part => ({ ...part, value: bytes(part.amount) || '—' }))} />
        </div>
        <div className="rs-tile" title="Free space on the disk that holds your home folder">
          <div className="rs-tile__head"><HardDrive size={14} aria-hidden="true" />Disk</div>
          <div className="rs-tile__value"><b>{disk ? bytes(disk.freeBytes) || '0 MB' : '—'}</b>{disk && <span className="rs-sub">free of {bytes(disk.totalBytes)}</span>}</div>
          <Bar parts={diskParts} label={diskParts.map(part => `${bytes(part.amount)} ${part.name.toLowerCase()}`).join(', ')} />
          <Key parts={diskParts.map(part => ({ ...part, value: bytes(part.amount) || '—' }))} />
        </div>
      </section>

      <section className="rs-card" aria-label="Apps using this Mac">
        <div className="rs-chead">
          <h2>Apps using this Mac</h2>
          {mac && <span className="rs-sub rs-num">{mac.processCount.toLocaleString()} processes · each counts under the app that started it</span>}
        </div>
        <div className="rs-scroll" tabIndex={0} role="region" aria-label="App resource columns">
          <div className="rs-apps" role="table" aria-label="Apps and what they use">
            <div className="rs-ar rs-th2" role="row">
              <span role="columnheader" style={{ gridColumn: '1 / span 3', paddingLeft: 70 }}>App</span>
              {COLUMNS.map(column => (
                <span key={column.key} role="columnheader" aria-sort={sort === column.key ? 'descending' : 'none'}>
                  <button type="button" className={`rs-sort${sort === column.key ? ' is-on' : ''}`} title={column.title} onClick={() => setSort(column.key)}>
                    {column.label}<ChevronDown size={14} aria-hidden="true" />
                  </button>
                </span>
              ))}
            </div>
            {mac === null && <div className="rs-empty">Reading this Mac…</div>}
            {shown.map(app => {
              const isOpen = open === app.name;
              const processes = isOpen && mac?.open?.name === app.name ? mac.open.processes : null;
              return (
                <Fragment key={app.name}>
                  <div className={`rs-ar rs-row${isOpen ? ' is-open' : ''}`} role="row">
                    <span role="cell">
                      <button type="button" className="rs-rchev" aria-label={`${isOpen ? 'Hide' : 'Show'} the busiest processes of ${app.name}`} aria-expanded={isOpen}
                        onClick={() => setOpen(isOpen ? null : app.name)}>
                        <ChevronRight size={14} className={`rs-chev${isOpen ? ' is-on' : ''}`} aria-hidden="true" />
                      </button>
                    </span>
                    <span role="cell"><span className="rs-tile-icon is-app">{appIcon(app.kind)}</span></span>
                    <span role="cell" className="rs-name">
                      <span className="rs-title rs-cut" title={app.name}>{app.name}{app.kind === 'shifting' && <span className="rs-mine">This app</span>}</span>
                      <span className="rs-sub rs-cut" title={app.sub}>{app.sub}</span>
                    </span>
                    <span role="cell" className="rs-c">{percent(app.cpu) || '0%'}<i className="rs-mini" style={{ width: share(app.cpu, largest.cpu) }} /></span>
                    <span role="cell" className="rs-c">{app.processes.toLocaleString()}</span>
                    <span role="cell" className="rs-c">{bytes(app.memoryBytes)}<i className="rs-mini" style={{ width: share(app.memoryBytes, largest.memory) }} /></span>
                  </div>
                  {isOpen && (
                    <div className="rs-procs" role="rowgroup" aria-label={`Busiest processes of ${app.name}`}>
                      {processes === null && <div className="rs-ar rs-proc" role="row"><span role="cell" className="rs-muted" style={{ gridColumn: 3 }}>Reading…</span></div>}
                      {processes?.map(process => (
                        <div key={process.pid} className="rs-ar rs-proc" role="row">
                          <span role="cell" className="rs-cut" style={{ gridColumn: 3 }} title={process.name}>{process.name}</span>
                          <span role="cell" className="rs-c">{percent(process.cpu) || '0%'}</span>
                          <span role="cell" />
                          <span role="cell" className="rs-c">{bytes(process.memoryBytes)}</span>
                        </div>
                      ))}
                    </div>
                  )}
                </Fragment>
              );
            })}
            {sorted.length > SHOWN && (
              <div className="rs-more">
                <Button variant="ghost" size="sm" onClick={() => setAll(current => !current)}>{all ? 'Show fewer apps' : `Show ${sorted.length - SHOWN} more apps`}</Button>
              </div>
            )}
          </div>
        </div>
      </section>
    </>
  );
}
