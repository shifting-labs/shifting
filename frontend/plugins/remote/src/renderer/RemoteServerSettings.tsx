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

import { SettingsCard } from '@shifting/ui/settings';
import { Button } from '@shifting/ui/slate';
import { ArrowUpRight, CircleAlert, CircleX, Clock, Copy, Laptop, LoaderCircle, Pause, Server, TriangleAlert } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { EMAIL, addressText, parseAddress, type RemoteChoice, type RemoteRoster, type RemoteServerJoin, type RemoteServerStatus } from '../contracts';
import { useRemoteHost } from './host';

const GUIDE = 'https://github.com/shifting-labs/shifting/tree/main/remote';
const icon = { size: 16, strokeWidth: 1.7, 'aria-hidden': true } as const;

/** Each resolves true once the helper took it; a failure shows above the page. */
export type RemoteActions = {
  join: (join: RemoteServerJoin) => Promise<boolean>;
  leave: () => Promise<boolean>;
  retry: () => Promise<boolean>;
  decide: (macID: string, choice: RemoteChoice) => Promise<boolean>;
};

type Member = RemoteRoster['members'][number];

function Tile({ tone, spin, children }: { tone?: 'good' | 'warning' | 'bad'; spin?: boolean; children: ReactNode }) {
  return <span className={`setw-tile${tone === undefined ? '' : ` is-${tone}`}`} aria-hidden="true">
    {spin === true ? <span className="sh-spinner is-spinning">{children}</span> : children}
  </span>;
}

/** A row led by a tile: the server, a request or a Mac. */
function TileRow({ tile, title, sub, live, children }: { tile: ReactNode; title: ReactNode; sub: ReactNode; live?: boolean; children?: ReactNode }) {
  return <div className="setw-row">
    {tile}
    <div className="setw-row-main">
      <div className="setw-row-title">{title}</div>
      <div className="setw-row-sub" role={live === true ? 'status' : undefined}>{sub}</div>
    </div>
    {children !== undefined && <div className="setw-row-controls">{children}</div>}
  </div>;
}

function Outline({ children, disabled, onClick }: { children: ReactNode; disabled?: boolean; onClick: () => void }) {
  return <Button variant="outline" type="button" className="setw-btn" disabled={disabled} onClick={onClick}>{children}</Button>;
}

function Danger({ children, disabled, onClick }: { children: ReactNode; disabled?: boolean; onClick: () => void }) {
  return <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={disabled} onClick={onClick}>{children}</Button>;
}

function Foot({ children }: { children: ReactNode }) {
  return <div className="setw-foot-row">{children}</div>;
}

function Note({ children }: { children: ReactNode }) {
  return <div className="setw-row-sub setw-note is-bad"><CircleAlert size={13} strokeWidth={2} aria-hidden="true" /><span>{children}</span></div>;
}

/** "just now", "2 min ago", "3 h ago", then the day. */
function ago(at: number, now: number): string {
  const minutes = Math.floor((now - at) / 60_000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes} min ago`;
  if (minutes < 24 * 60) return `${Math.floor(minutes / 60)} h ago`;
  return day(at);
}

function day(at: number): string {
  return new Date(at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
}

/** 482913 as 482 913, easier to read aloud. */
function spaced(code: string): string {
  return `${code.slice(0, 3)} ${code.slice(3)}`;
}

/**
 * The Remote server page for one helper status. `retrying` says the Mac has failed to connect since its last answer, so a
 * connection in progress reads "trying now" rather than "Connecting".
 */
export function RemoteServerContents({ status, now, macName, busy, retrying, act }: {
  status: RemoteServerStatus | null; now: number; macName: string; busy: boolean; retrying: boolean; act: RemoteActions;
}) {
  const { Dialog, openExternal, openIPhoneAccess } = useRemoteHost();
  const [address, setAddress] = useState('');
  const [email, setEmail] = useState('');
  const [note, setNote] = useState<'address' | 'email' | null>(null);
  const [review, setReview] = useState<RemoteServerJoin | null>(null);
  const [removing, setRemoving] = useState<{ member?: Member } | null>(null);
  const [copied, setCopied] = useState(false);
  // A server set before, such as one whose key didn't match, fills the form to correct.
  const savedAddress = status === null ? null : addressText(status);
  const savedEmail = status?.email ?? null;
  useEffect(() => {
    if (savedAddress !== null) setAddress(savedAddress);
    if (savedEmail !== null) setEmail(savedEmail);
  }, [savedAddress, savedEmail]);

  const setupRefused = status?.state === 'refused' && status.closeCode === 4403 && status.setup;
  const shown = status === null ? '' : addressText(status);
  const again = () => {
    if (status === null) return;
    void act.join({ host: status.host, ...(status.fingerprint === undefined ? {} : { fingerprint: status.fingerprint }), email: status.email, name: status.name });
  };
  const remove = <Danger disabled={busy} onClick={() => setRemoving({})}>Remove</Danger>;
  const plainRemove = <Outline disabled={busy} onClick={() => setRemoving({})}>Remove</Outline>;
  const onICloud = <Foot><span>Your iPhones still reach this Mac through iCloud meanwhile.</span></Foot>;

  const next = () => {
    const parsed = parseAddress(address);
    const mail = email.trim();
    if (parsed === null) return setNote('address');
    if (mail.length > 254 || !EMAIL.test(mail)) return setNote('email');
    setNote(null);
    setReview({ ...parsed, email: mail, name: macName });
  };

  let body: ReactNode;
  if (review !== null) {
    const admin = review.setupCode !== undefined;
    body = <SettingsCard footer={<Foot>
      <span>Your iPhones join through this Mac. Nothing to type on them.</span>
      <Outline disabled={busy} onClick={() => setReview(null)}>Cancel</Outline>
      <Button type="button" className="setw-btn-primary" disabled={busy} onClick={() => void act.join(review).then(joined => { if (joined) setReview(null); })}>
        {admin ? 'Set up' : 'Ask to join'}
      </Button>
    </Foot>}>
      <TileRow tile={<Tile><Server {...icon} /></Tile>} title={addressText(review)}
        sub={admin ? `From the setup line. ${review.name} becomes the admin, ${review.email}.` : `${review.name} asks to join as ${review.email}. The admin decides.`} />
      {admin && <TextRow title="Who gets in" sub="Only Macs you approve here. Anyone with the address can ask; nobody joins by themselves." />}
      <TextRow title="What goes through it" sub={`Messages between ${review.name} and its paired iPhones, sealed so only the device each is for can open it.`} />
      <TextRow title="What the server can see" sub="Your email, this Mac’s name, which devices talk, when, and how big each message is. It can’t read them." />
      <TextRow title="Where the work runs" sub="On this Mac. What the iPhone shows travels through the server sealed, as it travels through iCloud today." />
      <TextRow title="Stopping" sub="Any time, with Remove. iCloud keeps working." />
    </SettingsCard>;
  }
  else if (status === null || status.state === 'wrongKey' || setupRefused) {
    const addressNote = note === 'address' ? 'Enter the address your admin gave you, like shifting.example.com or 10.0.4.20 · 7F3A-91C2.'
      : status?.state === 'wrongKey' ? `The server at ${status.host} isn’t ${status.fingerprint ?? 'the one named'}. Check the address with your admin.`
        : setupRefused ? 'That setup line or email isn’t this server’s. Check both with whoever runs it.' : null;
    body = <form noValidate onSubmit={event => { event.preventDefault(); next(); }}>
      <SettingsCard footer={<Foot>
        <span>With a server, your iPhone and this Mac reach each other in under a second instead of several. iCloud keeps working underneath.</span>
        <a className="setw-link remote-guide" href={GUIDE} onClick={event => { event.preventDefault(); void openExternal(GUIDE); }}>
          Run your own server<ArrowUpRight size={12} strokeWidth={2} aria-hidden="true" />
        </a>
        <Button type="submit" className="setw-btn-primary" disabled={busy}>Continue</Button>
      </Foot>}>
        <div className="setw-row">
          <div className="setw-row-main">
            <label className="setw-row-title" htmlFor="remote-address">Server address</label>
            {addressNote === null ? <div className="setw-row-sub">From whoever runs the server. If that’s you, paste the setup line it printed.</div> : <Note>{addressNote}</Note>}
          </div>
          <div className="setw-row-controls">
            <input id="remote-address" className={`setw-input remote-address${addressNote === null ? '' : ' is-invalid'}`} aria-invalid={addressNote !== null}
              placeholder="shifting.example.com" value={address} spellCheck={false} autoCapitalize="off" autoCorrect="off"
              onChange={event => { setAddress(event.target.value); if (note === 'address') setNote(null); }} />
          </div>
        </div>
        <div className="setw-row">
          <div className="setw-row-main">
            <label className="setw-row-title" htmlFor="remote-email">Your email</label>
            {note === 'email' ? <Note>Enter your email, like you@example.com.</Note> : <div className="setw-row-sub">Your admin sees it with your request.</div>}
          </div>
          <div className="setw-row-controls">
            <input id="remote-email" type="email" className={`setw-input remote-email${note === 'email' ? ' is-invalid' : ''}`} aria-invalid={note === 'email'}
              placeholder="you@example.com" value={email} spellCheck={false}
              onChange={event => { setEmail(event.target.value); if (note === 'email') setNote(null); }} />
          </div>
        </div>
      </SettingsCard>
    </form>;
  }
  else if (status.state === 'paused') {
    body = <SettingsCard>
      <TileRow tile={<Tile><Pause {...icon} /></Tile>} title={shown} sub="Paused while iPhone access is off">
        <Outline onClick={openIPhoneAccess}>Open iPhone access</Outline>{remove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'connecting') {
    const left = status.nextTryAt === undefined ? 0 : Math.ceil((status.nextTryAt - now) / 1000);
    body = !retrying && status.nextTryAt === undefined
      ? <SettingsCard><TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={shown} sub="Connecting…" live>{remove}</TileRow></SettingsCard>
      : <SettingsCard footer={onICloud}>
        <TileRow tile={left > 0 ? <Tile tone="warning"><Server {...icon} /></Tile> : <Tile tone="warning" spin><LoaderCircle {...icon} /></Tile>} title={shown}
          sub={left > 0 ? `Can’t reach it · trying again in ${left} s` : 'Can’t reach it · trying now'} live>
          <Outline disabled={busy || left <= 0} onClick={() => void act.retry()}>Try now</Outline>{remove}
        </TileRow>
      </SettingsCard>;
  }
  else if (status.state === 'waiting') {
    body = <SettingsCard footer={<Foot><span>Requests last 24 hours. This page moves on by itself once the admin answers.</span></Foot>}>
      <TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={shown} sub="Waiting for the admin to approve" live>
        <Outline disabled={busy} onClick={() => void act.leave()}>Cancel request</Outline>
      </TileRow>
      <div className="setw-row">
        <div className="setw-row-main">
          <div className="setw-row-title">Your code</div>
          <div className="setw-row-sub">The admin sees the same code with your request.</div>
        </div>
        <div className="setw-row-controls"><output aria-label="Request code" className="remote-code">{spaced(status.requestCode ?? '')}</output></div>
      </div>
    </SettingsCard>;
  }
  else if (status.state === 'declined' || status.state === 'expired') {
    body = <SettingsCard>
      <TileRow tile={status.state === 'declined' ? <Tile tone="bad"><CircleX {...icon} /></Tile> : <Tile tone="warning"><Clock {...icon} /></Tile>} title={shown}
        sub={status.state === 'declined' ? 'The admin declined this request.' : 'No answer within 24 hours.'}>
        <Outline disabled={busy} onClick={again}>Ask again</Outline>{plainRemove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'removed') {
    body = <SettingsCard footer={<Foot><span>Your iPhones still reach this Mac through iCloud.</span></Foot>}>
      <TileRow tile={<Tile tone="bad"><CircleX {...icon} /></Tile>} title={shown} sub="The admin removed this Mac.">
        <Outline disabled={busy} onClick={again}>Ask again</Outline>{plainRemove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'refused') {
    body = <SettingsCard>{status.closeCode === 4426
      ? <TileRow tile={<Tile tone="warning"><TriangleAlert {...icon} /></Tile>} title={shown} sub="Update Shifting or the server so they match">{remove}</TileRow>
      : status.closeCode === 4409
        ? <TileRow tile={<Tile tone="warning"><Copy {...icon} /></Tile>} title={shown} sub="Another copy of Shifting on this Mac is using this server">{remove}</TileRow>
        : status.closeCode === 4429
          ? <TileRow tile={<Tile tone="warning"><Clock {...icon} /></Tile>} title={shown} sub="Too many requests from here. Ask again in an hour.">
            <Outline disabled={busy} onClick={again}>Ask again</Outline>{plainRemove}
          </TileRow>
          : <TileRow tile={<Tile tone="bad"><CircleX {...icon} /></Tile>} title={shown} sub="That server didn’t accept this Mac">{remove}</TileRow>}
    </SettingsCard>;
  }
  else {
    const roster = status.admin === true ? status.roster ?? { requests: [], members: [] } : null;
    const members = roster === null ? [] : [...roster.members].sort((a, b) => Number(b.admin) - Number(a.admin) || a.joinedAt - b.joinedAt);
    body = <>
      <SettingsCard>
        <TileRow tile={<Tile tone="good"><Server {...icon} /></Tile>} title={shown} sub={roster === null ? 'Connected' : 'Connected · you’re the admin'}>{remove}</TileRow>
      </SettingsCard>
      {roster !== null && <>
        <div className="setw-section"><span className="setw-section-title">Requests</span></div>
        <SettingsCard>
          {roster.requests.length === 0 ? <div className="setw-row-empty">No requests waiting.</div> : roster.requests.map(request =>
            <TileRow key={request.macID} tile={<Tile><Laptop {...icon} /></Tile>} title={request.name}
              sub={`${request.email} · code ${spaced(request.code)} · ${ago(request.askedAt, now)}`}>
              <Outline disabled={busy} onClick={() => void act.decide(request.macID, 'decline')}>Decline</Outline>
              <Button type="button" className="setw-btn-primary" disabled={busy} onClick={() => void act.decide(request.macID, 'approve')}>Approve</Button>
            </TileRow>)}
        </SettingsCard>
        <div className="setw-section"><span className="setw-section-title">Members</span></div>
        <SettingsCard footer={<Foot>
          <span>Share the address so people can ask: {shown}. Only you let them in.</span>
          <Outline onClick={() => void navigator.clipboard.writeText(shown).then(() => setCopied(true), () => setCopied(false))}>{copied ? 'Copied' : 'Copy address'}</Outline>
        </Foot>}>
          {members.map(member => <TileRow key={member.macID} tile={<Tile><Laptop {...icon} /></Tile>} title={member.name}
            sub={member.admin ? `${member.email} · this Mac · admin` : `${member.email} · joined ${day(member.joinedAt)}`}>
            {member.admin ? undefined : <Outline disabled={busy} onClick={() => setRemoving({ member })}>Remove</Outline>}
          </TileRow>)}
        </SettingsCard>
      </>}
    </>;
  }

  const member = removing?.member;
  return <>
    {body}
    {removing !== null && (member === undefined
      ? <Dialog title={`Remove ${shown}?`} confirmLabel="Remove server" danger onCancel={() => setRemoving(null)}
        onConfirm={() => void act.leave().then(() => setRemoving(null))}>
        <p className="remote-text">{status?.name ?? macName} stops using this server and forgets it. Your iPhones keep reaching it through iCloud and the Wi-Fi link.</p>
        <p className="remote-text remote-quiet">{status?.admin === true ? 'To use it again, set it up with a new setup line from the server.'
          : 'To join again, ask again and wait for the admin to approve.'}</p>
      </Dialog>
      : <Dialog title={`Remove ${member.name}?`} confirmLabel="Remove Mac" danger onCancel={() => setRemoving(null)}
        onConfirm={() => void act.decide(member.macID, 'remove').then(() => setRemoving(null))}>
        <p className="remote-text">It can’t use this server any more, and its iPhones go back to iCloud.</p>
        <p className="remote-text remote-quiet">To come back, {member.email} asks again and you approve.</p>
      </Dialog>)}
  </>;
}

/** A row with only a title and one line under it. */
function TextRow({ title, sub }: { title: string; sub: string }) {
  return <div className="setw-row"><div className="setw-row-main"><div className="setw-row-title">{title}</div><div className="setw-row-sub">{sub}</div></div></div>;
}

/** Still failing to connect since the last answer, so a new try reads "trying now". */
function stillRetrying(was: boolean, next: RemoteServerStatus | null): boolean {
  return next?.state === 'connecting' && (was || next.nextTryAt !== undefined);
}

function failureText(failure: unknown): string {
  return failure instanceof Error ? failure.message : String(failure);
}

/** Reads the helper's status every second while open, so the page moves on by itself as the server answers. */
export default function RemoteServerSettings() {
  const { bridge, macName } = useRemoteHost();
  const [status, setStatus] = useState<RemoteServerStatus | null | undefined>(undefined);
  const [retrying, setRetrying] = useState(false);
  const [name, setName] = useState('My Mac');
  const [busy, setBusy] = useState(false);
  const [readError, setReadError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    let active = true;
    // The server allows 64 characters; iPhone access allows more.
    void macName().then(value => { if (active && value?.trim()) setName(Array.from(value.trim()).slice(0, 64).join('').trim()); }).catch(() => {});
    const read = () => void bridge.getRemoteServer().then(next => {
      if (!active) return;
      setReadError(null);
      setStatus(next);
      setRetrying(was => stillRetrying(was, next));
    }).catch(failure => { if (active) setReadError(failureText(failure)); });
    read();
    const timer = setInterval(() => { setNow(Date.now()); read(); }, 1000);
    return () => { active = false; clearInterval(timer); };
  }, [bridge, macName]);
  const run = (work: () => Promise<RemoteServerStatus | null>) => {
    setBusy(true);
    setActionError(null);
    return work().then(next => {
      setStatus(next);
      setRetrying(was => stillRetrying(was, next));
      return true;
    }, failure => {
      setActionError(failureText(failure));
      return false;
    }).finally(() => setBusy(false));
  };
  const act: RemoteActions = {
    join: join => run(() => bridge.setRemoteServer(join)),
    leave: () => run(() => bridge.setRemoteServer(null)),
    retry: () => run(() => bridge.retryRemoteServer()),
    decide: (macID, choice) => run(() => bridge.decideRemoteServer(macID, choice)),
  };
  const error = actionError ?? readError;
  return <div className="setw-page remote-page">
    <h1>Remote server</h1>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {status === undefined
      ? error === null && <div className="setw-row-empty">Loading…</div>
      : <RemoteServerContents status={status} now={now} macName={name} busy={busy} retrying={retrying} act={act} />}
  </div>;
}
