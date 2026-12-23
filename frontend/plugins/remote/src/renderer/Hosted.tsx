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

import { SettingsCard, SettingsRow } from '@shifting/ui/settings';
import { Badge } from '@shifting/ui/slate';
import { ArrowUpRight, CircleAlert, CircleX, Clock, Cloud, LoaderCircle, Server } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import type { RemoteAccount, RemoteInvitation, RemoteServerStatus } from '../contracts';
import { useRemoteHost } from './host';
import { Foot, Outline, Primary, SEEN, SeveralDigits, Tile, TileRow, icon, listed, spaced } from './parts';

const GUIDE = 'https://github.com/shifting-labs/shifting/tree/main/remote';
const CONTACT = 'https://github.com/shifting-labs/shifting/issues';

/** Why this Mac has to sign in again. */
type Happened = { tone: 'warning' | 'bad'; text: string };

/** A sign-in that ran out before it was used, or asking without one. */
export const SIGN_IN_OVER: Happened = { tone: 'warning', text: 'This Mac needs a new sign-in to join.' };

/** Why this Mac is out of its account on `service`; null while it's in it or on its way in, and on any other server. */
export function signedOut({ host, state, declinedBy, closeCode, joining }: RemoteServerStatus, service: string | null): Happened | null {
  if (host !== service) return null;
  const turnedAway = state === 'refused' && closeCode === 4403;
  return state === 'declined' ? { tone: 'bad', text: `${declinedBy ?? 'One of your devices'} declined this Mac.` }
    : state === 'expired' ? { tone: 'warning', text: 'No device approved this Mac within 24 hours.' }
      : state === 'removed' || turnedAway && !joining ? { tone: 'bad', text: 'This Mac isn’t in your account any more.' }
        : turnedAway ? SIGN_IN_OVER : null;
}

export function GuideLink() {
  const { openExternal } = useRemoteHost();
  return <a className="setw-link remote-link" href={GUIDE} onClick={event => { event.preventDefault(); void openExternal(GUIDE); }}>
    Run your own server<ArrowUpRight size={12} aria-hidden="true" />
  </a>;
}

export function ContactLink() {
  const { openExternal } = useRemoteHost();
  return <a className="remote-contact" href={CONTACT} onClick={event => { event.preventDefault(); void openExternal(CONTACT); }}>contact us</a>;
}

/** Leads the form that joins one, and names it under the server to sign in to. */
export function OwnServerRow({ sub, children }: { sub: string; children?: ReactNode }) {
  return <TileRow tile={<Tile><Server {...icon} /></Tile>} title={<>Your own server<Badge variant="outline">Work in progress</Badge></>} sub={sub}>{children}</TileRow>;
}

/** Without a server: the one to sign in to, with what happened there last, and a server of your own under it. */
export function StartCard({ service, happened, busy, onSignIn, onOwn }: {
  service: string; happened: Happened | null; busy: boolean; onSignIn: () => void; onOwn: () => void;
}) {
  return <SettingsCard footer={<Foot><span>Your work stays on this Mac either way, and iCloud keeps working underneath.</span><GuideLink /></Foot>}>
    <TileRow tile={happened === null ? <Tile><Cloud {...icon} /></Tile>
      : <Tile tone={happened.tone}>{happened.tone === 'bad' ? <CircleX {...icon} /> : <Clock {...icon} />}</Tile>} title={service}
      sub={happened?.text ?? 'Your iPhone and this Mac reach each other in under a second, instead of several through iCloud.'}>
      <Primary disabled={busy} onClick={onSignIn}>{happened === null ? 'Sign in' : 'Sign in again'}</Primary>
    </TileRow>
    <OwnServerRow sub="One that you or your company runs. Join with an invite or its setup line."><Outline disabled={busy} onClick={onOwn}>Join</Outline></OwnServerRow>
  </SettingsCard>;
}

/** While the person signs in, until the page hands its link to Shifting. */
export function BrowserCard({ service, onOpen, onCancel }: { service: string; onOpen: () => void; onCancel: () => void }) {
  return <SettingsCard>
    <TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={service} sub="Your browser opened to sign you in. This page moves on by itself." live>
      <Outline onClick={onOpen}>Open it again</Outline><Outline onClick={onCancel}>Cancel</Outline>
    </TileRow>
  </SettingsCard>;
}

/** What signing in for the first time means, before anything is sent. */
export function SignInReview({ service, invitation: { email, github }, busy, onCancel, onConnect }: {
  service: string; invitation: RemoteInvitation; busy: boolean; onCancel: () => void; onConnect: () => void;
}) {
  return <SettingsCard footer={<Foot>
    <span>Your iPhones join through this Mac. Nothing to type on them.</span>
    <Outline disabled={busy} onClick={onCancel}>Cancel</Outline><Primary disabled={busy} onClick={onConnect}>Connect</Primary>
  </Foot>}>
    <TileRow tile={<Tile><Cloud {...icon} /></Tile>} title={service} sub={`Signed in as ${email}${github === undefined ? '' : `, ${github.login} on GitHub`}`} />
    <SettingsRow title="What goes through it" subtitle="Messages between your devices, each sealed so only the device it’s for can open it." />
    <SettingsRow title="What it can see" subtitle={SEEN} />
    <SettingsRow title="Where your work runs" subtitle="On this Mac. What the iPhone shows passes through sealed, as it passes through iCloud today." />
    <SettingsRow title="Stopping" subtitle="Any time: sign out, or delete your account. iCloud keeps working." />
  </SettingsCard>;
}

/** Signed in, until a device of the account lets this Mac in: which can, then the digits both show. */
export function WaitingCard({ status, busy, onCancel, onConfirm, onStartOver }: {
  status: RemoteServerStatus; busy: boolean; onCancel: () => void; onConfirm: (digits: string) => void; onStartOver: () => void;
}) {
  const { host, email, devices, comparisons = [] } = status;
  const one = comparisons.at(0);
  return <SettingsCard footer={devices === undefined ? undefined : <Foot>
    <span>Lost all your devices? Start over with only this Mac.</span><Outline disabled={busy} onClick={onStartOver}>Start over</Outline>
  </Foot>}>
    <TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={host} sub={`Signed in as ${email}`}><Outline disabled={busy} onClick={onCancel}>Cancel</Outline></TileRow>
    {one === undefined
      ? <SettingsRow title={`Approve this Mac on ${devices === undefined || devices.length === 0 ? 'one of your devices' : listed(devices, 'disjunction')}`}
        subtitle="On a Mac, open Settings → Remote server. On an iPhone, open Shifting. This page moves on by itself." />
      : comparisons.length > 1 ? <SeveralDigits comparisons={comparisons} busy={busy} onConfirm={onConfirm} />
        : <SettingsRow title={one.confirmed ? `Now choose Approve on ${one.name}` : `Does ${one.name} show the same digits?`}
          subtitle={one.confirmed ? 'This page moves on by itself.' : 'If it does, choose They match here, then Approve there.'}>
          <output aria-label="Request code" className="remote-code">{spaced(one.digits)}</output>
          {!one.confirmed && <Primary disabled={busy} onClick={() => onConfirm(one.digits)}>They match</Primary>}
        </SettingsRow>}
  </SettingsCard>;
}

export function SignOutDialog({ service, name, account, busy, onSignOut, onClose }: {
  service: string; name: string; account?: RemoteAccount; busy: boolean; onSignOut: () => void; onClose: () => void;
}) {
  const { Dialog } = useRemoteHost();
  // Its own phones leave with it, and a task host has nothing to approve on.
  const others = account?.devices.filter(device => !device.thisDevice && device.kind !== 'host' && !(device.kind === 'phone' && device.approvedBy === name)) ?? [];
  return <Dialog title={`Sign out of ${service}?`} confirmLabel="Sign out" confirmDisabled={busy} onCancel={onClose} onConfirm={onSignOut}>
    <p className="remote-text">{name} leaves your account. Your iPhones keep reaching it through iCloud.</p>
    <p className="remote-text remote-quiet">Your account stays. To come back, sign in{others.length === 0 ? ''
      : ` and approve this Mac on ${listed(others.map(device => device.name), 'disjunction')}`}.</p>
  </Dialog>;
}

/** Asks before what only the server can do; without its answer the dialog says so and stays, to try again. */
function ServerDialog({ service, title, confirmLabel, undone, busy, work, onClose, children }: {
  service: string; title: string; confirmLabel: string; undone: string; busy: boolean; work: () => Promise<boolean>; onClose: () => void; children: ReactNode;
}) {
  const { Dialog } = useRemoteHost();
  const [failed, setFailed] = useState(false);
  return <Dialog title={title} confirmLabel={failed ? 'Try again' : confirmLabel} danger confirmDisabled={busy} onCancel={onClose}
    onConfirm={() => void work().then(done => { if (done) onClose(); else setFailed(true); })}>
    {failed && <div className="setw-error remote-undone" role="alert"><CircleAlert {...icon} />
      <div><b>{undone}</b><div className="remote-quiet">{service} didn’t answer. Check your connection, then try again.</div></div>
    </div>}
    {children}
  </Dialog>;
}

/** `devices` by name, this Mac first. */
export function DeleteAccountDialog({ service, devices, ...dialog }: { service: string; devices: string[]; busy: boolean; work: () => Promise<boolean>; onClose: () => void }) {
  return <ServerDialog service={service} title={`Delete your ${service} account?`} confirmLabel="Delete account" undone="Your account wasn’t deleted" {...dialog}>
    <p className="remote-text">{devices.length === 1 ? `${devices[0]} leaves` : `${listed(devices, 'conjunction')} leave`} at once. {service} deletes your email, {
      devices.length === 1 ? 'its name' : 'their names'} and any message still waiting. This can’t be undone.</p>
    <p className="remote-text remote-quiet">Your work stays on your Macs, and your iPhones keep reaching them through iCloud.</p>
  </ServerDialog>;
}

/** `devices` by name: the ones that leave. A Mac set up anew often has the name of the one it replaces, so then it's "this Mac". */
export function StartOverDialog({ service, name, devices, ...dialog }: {
  service: string; name: string; devices: string[]; busy: boolean; work: () => Promise<boolean>; onClose: () => void;
}) {
  const me = devices.includes(name) ? 'this Mac' : name;
  // None are left when the last one signed out while this Mac waited.
  const others = devices.length === 0 ? ['Every other device'] : devices;
  const one = others.length === 1;
  return <ServerDialog service={service} title={`Start over with ${me}?`} confirmLabel="Start over" undone="Your account wasn’t started over" {...dialog}>
    <p className="remote-text">{listed(others, 'conjunction')} {one ? 'leaves' : 'leave'} your account, and {me} becomes its only device. Do this only if you can’t open {
      one ? 'it' : `${others.length === 2 ? 'either' : 'any'} of them`}.</p>
    <p className="remote-text remote-quiet">Nothing on {one ? 'it' : 'them'} is deleted, and iCloud keeps working. To add {one ? 'it' : 'one'} back, sign in on it.</p>
  </ServerDialog>;
}
