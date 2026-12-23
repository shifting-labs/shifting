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
import { Button } from '@shifting/ui/slate';
import { Ban, ChevronDown, CircleX, Clock, Cloud, Copy, LoaderCircle, Mail, Server, TriangleAlert, User, X } from 'lucide-react';
import { Fragment, useCallback, useEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import {
  EMAIL, GITHUB_LOGIN, addressText, parseAddress, parseSignIn, type RemoteChoice, type RemoteGitHubUser, type RemoteInvitation, type RemoteInviteCodes, type RemotePeople,
  type RemotePeopleAction, type RemoteServerCode, type RemoteServerJoin, type RemoteServerStatus,
} from '../contracts';
import {
  BrowserCard, ContactLink, DeleteAccountDialog, GuideLink, OwnServerRow, SIGN_IN_OVER, SignInReview, SignOutDialog, StartCard, StartOverDialog, WaitingCard, signedOut,
} from './Hosted';
import { useRemoteHost } from './host';
import { InviteCodes } from './InviteCodes';
import { Danger, DeviceTile, FieldRow, Foot, Note, Outline, Primary, SEEN, Section, SeveralDigits, Tile, TileRow, ago, day, icon, listed, spaced } from './parts';

/** Each resolves true once the helper took it; a failure shows above the page. */
export type RemoteActions = {
  join: (join: RemoteServerJoin) => Promise<boolean>;
  leave: () => Promise<boolean>;
  retry: () => Promise<boolean>;
  /** What a code is for: null when the server turns it away, which shows under the field; undefined when it couldn't be asked. */
  check: (code: RemoteServerCode) => Promise<RemoteInvitation | null | undefined>;
  /** Starts comparing digits with a device asking to join, quietly: false when it couldn't. */
  compare: (deviceID: string) => Promise<boolean>;
  /** While this Mac asks to join: its person says the digits it shows match. */
  confirm: (digits: string) => Promise<boolean>;
  decide: (deviceID: string, choice: RemoteChoice) => Promise<boolean>;
  manage: (action: RemotePeopleAction, email: string, github?: RemoteGitHubUser) => Promise<boolean>;
  /** Makes invite codes, says one was copied, or deletes one. */
  inviteCodes: (change: RemoteInviteCodes) => Promise<boolean>;
  /** Opens a task host's own window; what went wrong shows above the page. */
  openHost: (deviceID: string) => Promise<void>;
  /** Opens a server's sign-in page in the browser, with the invite code of a link pasted here; Sign in goes there from then on. */
  signIn: (host: string, inviteCode?: string) => Promise<boolean>;
  /** These two ask first, and their dialogs say when it didn't happen. */
  startOver: () => Promise<boolean>;
  deleteAccount: () => Promise<boolean>;
};

/** A code the server took, and what joining with it makes this Mac. */
export type RemoteReview = RemoteServerCode & { invitation: RemoteInvitation };

/** An invite asked for, and the invite this Mac had before, so a link shows only once it's the new one. */
type Asked = { email: string; before?: string };
type Asking = { kind: 'server' } | { kind: 'account' | 'startOver'; devices: string[] } | { kind: 'device'; deviceID: string; name: string; phone?: boolean } | { kind: 'admin'; email: string }
  | { kind: 'person'; email: string; devices: number } | { kind: 'invite'; email: string; login: string; asked: Asked | null } | { kind: 'github'; email: string; you: boolean };

/** What removing an iPhone can't do for its owner, said wherever one is removed. */
export function LostPhone() {
  return <p className="remote-text remote-quiet">If it’s lost, end its sign-ins on GitHub, GitLab and Jira too: it deletes them only once it’s online.</p>;
}

/** What approving a client lets it do, said once wherever one asks. */
export const CLIENT_REACH = 'A client: it can do everything on your Cloud host that your Macs can.';

function devicesText(count: number): string {
  return count === 0 ? 'no devices' : count === 1 ? '1 device' : `${count} devices`;
}

/** The server keeps emails as people type them; the same person may come back in other capitals. */
function same(one: string, other: string): boolean {
  return one.toLowerCase() === other.toLowerCase();
}

/** An invite still open, which the server counts as having its GitHub user. */
function open(invite: RemotePeople['invites'][number], now: number): boolean {
  return invite.usedAt === undefined && invite.expiresAt > now;
}

/**
 * The GitHub person a typed username names, for this email, or what to say under the field. GitHub gives their account's ID, which
 * a rename keeps; one person here has each, so a GitHub user someone else has, or an open invite for someone else, is refused.
 */
export async function lookUpGitHubUser(typed: string, email: string, people: RemotePeople | undefined, now: number,
  find: (login: string) => Promise<RemoteGitHubUser | null>): Promise<RemoteGitHubUser | string> {
  const login = typed.trim().replace(/^@/, '');
  if (!GITHUB_LOGIN.test(login)) return 'Enter their GitHub username, like octocat.';
  let user: RemoteGitHubUser | null;
  try { user = await find(login); }
  catch { return `GitHub couldn’t be asked about ${login}. Try again.`; }
  if (user === null) return `GitHub has no person named ${login}.`;
  const found = user;
  const other = [...people?.people ?? [], ...people?.invites.filter(invite => open(invite, now)) ?? []]
    .find(one => one.github?.id === found.id && !same(one.email, email));
  return other === undefined ? found : `${found.login} is ${other.email} here already.`;
}

/** What joining with a code the server took means, before anything is sent: an invite's, or the setup line that makes the first admin. */
export function JoinReview({ review, macName, busy, onCancel, onJoin }: {
  review: RemoteReview; macName: string; busy: boolean; onCancel: () => void; onJoin: () => void;
}) {
  const { email, admin, invitedBy, github, nextDevice = false } = review.invitation;
  const { client = false } = useRemoteHost();
  return <SettingsCard footer={<Foot>
    <span>{client ? '' : 'Your iPhones join through this Mac. Nothing to type on them.'}</span>
    <Outline disabled={busy} onClick={onCancel}>Cancel</Outline>
    <Primary disabled={busy} onClick={onJoin}>{admin ? 'Set up' : 'Join'}</Primary>
  </Foot>}>
    <TileRow tile={<Tile><Server {...icon} /></Tile>} title={addressText(review)}
      sub={admin ? `From the setup line. You become its first admin, ${email}, with ${macName} as your first device.`
        : `${macName} joins as ${email}${github === undefined ? '' : `, ${github.login} on GitHub`}${invitedBy === undefined ? '' : `, invited by ${invitedBy}`}${
          nextDevice ? ', once one of your devices there approves it' : ''}.`} />
    {admin && <SettingsRow title="Who gets in" subtitle="Only people you or another admin invite. Knowing the address lets nobody in." />}
    <SettingsRow title="What goes through it" subtitle="Messages between your devices, sealed so only the device each is for can open it." />
    <SettingsRow title="What the server can see" subtitle={SEEN} />
    <SettingsRow title="Where the work runs" subtitle={client ? 'On your Cloud host. This computer keeps only its keys.'
      : 'On this Mac. What the iPhone shows travels through the server sealed, as it travels through iCloud today.'} />
    <SettingsRow title="Stopping" subtitle={client ? 'Any time, with Remove.' : 'Any time, with Remove. iCloud keeps working.'} />
  </SettingsCard>;
}

/** Everyone with an account here, a person's devices when opened, and the open invites, for an admin. */
function People({ people, you, now, busy, act, ask, newLink }: {
  people: RemotePeople; you: string; now: number; busy: boolean; act: RemoteActions; ask: (asking: Asking) => void;
  newLink: (email: string, github?: RemoteGitHubUser) => void;
}) {
  const [opened, setOpened] = useState<string | null>(null);
  // The server always keeps one admin, so the last one can't step down.
  const admins = people.people.filter(person => person.admin).length;
  return <>
    <Section>People</Section>
    <SettingsCard footer={<Foot>
      <span>{people.total !== undefined && people.total > people.people.length
        ? <>The newest {people.people.length} of {people.total} people. On the server, <code>shifting-server people</code> lists everyone.</>
        : `${people.codes === undefined ? 'Invites work once, for 7 days, for the email and GitHub username you name.' : 'New people come in with a code.'} Admins never see anyone’s tasks, prompts or code.`}</span>
      {people.codes === undefined && <Outline disabled={busy} onClick={() => ask({ kind: 'invite', email: '', login: '', asked: null })}>Invite someone</Outline>}
    </Foot>}>
      {people.people.map(person => {
        const me = same(person.email, you);
        const opens = !me && person.devices.length > 0;
        const unfolded = opens && opened === person.email;
        const handle = person.github === undefined ? undefined : `@${person.github.login}`;
        return <Fragment key={person.email}>
          <TileRow tile={<Tile><User {...icon} /></Tile>}
            title={opens ? <button type="button" className="remote-person" aria-expanded={unfolded} onClick={() => setOpened(unfolded ? null : person.email)}>
              {person.email}{unfolded && <ChevronDown {...icon} />}
            </button> : person.email}
            sub={me ? `You · ${handle ?? 'no GitHub username'} · ${person.admin ? 'admin' : 'member'} · ${devicesText(person.devices.length)}`
              : `${handle ?? 'No GitHub username'} · ${person.admin ? 'Admin' : 'Member'} · ${devicesText(person.devices.length)} · joined ${day(person.joinedAt)}`}>
            {/* The setup line names nobody on GitHub, so the first admin adds their own. */}
            {person.github === undefined && <Outline disabled={busy} onClick={() => ask({ kind: 'github', email: person.email, you: me })}>Add GitHub username</Outline>}
            {me ? person.admin && admins > 1 ? <Outline disabled={busy} onClick={() => void act.manage('member', person.email)}>Step down</Outline> : undefined : <>
              {person.admin ? <Outline disabled={busy} onClick={() => void act.manage('member', person.email)}>Make member</Outline>
                : <Outline disabled={busy} onClick={() => ask({ kind: 'admin', email: person.email })}>Make admin</Outline>}
              <Outline disabled={busy} onClick={() => ask({ kind: 'person', email: person.email, devices: person.devices.length })}>Remove</Outline>
            </>}
          </TileRow>
          {unfolded && person.devices.map(device => <TileRow key={device.deviceID} indent tile={<DeviceTile kind={device.kind} />} title={device.name}
            sub={`Joined ${day(device.joinedAt)}`}>
            <Outline disabled={busy} onClick={() => ask({ kind: 'device', deviceID: device.deviceID, name: device.name })}>Remove</Outline>
          </TileRow>)}
        </Fragment>;
      })}
      {people.invites.filter(invite => open(invite, now)).map(invite =>
        <TileRow key={invite.email} tile={<Tile><Mail {...icon} /></Tile>} title={invite.email}
          sub={`${invite.github === undefined ? '' : `@${invite.github.login} · `}Invited ${day(invite.madeAt)} · ends ${day(invite.expiresAt)}`}>
          <Outline disabled={busy} onClick={() => newLink(invite.email, invite.github)}>New link</Outline>
          <Outline disabled={busy} onClick={() => void act.manage('uninvite', invite.email)}>Cancel invite</Outline>
        </TileRow>)}
    </SettingsCard>
  </>;
}

/**
 * Makes an invite for an email and a GitHub username, then shows its link to send. Only this Mac ever has the link: the server keeps
 * a hash. Its own dialog, since once the invite is made the only way on is Done, and a Cancel there would read as cancelling the invite.
 */
function InviteDialog({ start, people, invited, now, busy, act, onClose }: {
  start: { email: string; login: string; asked: Asked | null }; people?: RemotePeople; invited: RemoteServerStatus['invited']; now: number; busy: boolean;
  act: RemoteActions; onClose: () => void;
}) {
  const { findGitHubUser } = useRemoteHost();
  const dialog = useRef<HTMLDialogElement>(null);
  const [email, setEmail] = useState(start.email);
  const [login, setLogin] = useState(start.login);
  const [asked, setAsked] = useState(start.asked);
  const [looking, setLooking] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    const shown = dialog.current;
    shown?.showModal();
    return () => shown?.close();
  }, []);
  const made = asked !== null && invited !== undefined && same(invited.email, asked.email) && invited.code !== asked.before ? invited : null;
  const make = () => {
    const mail = email.trim();
    if (mail.length > 254 || !EMAIL.test(mail)) return setNote('Enter their email, like name@example.com.');
    // The server makes no invite for someone with devices here already; they add a device by asking instead.
    if (people?.people.some(person => same(person.email, mail) && person.devices.length > 0)) return setNote(`${mail} has an account here already.`);
    setNote(null);
    setLooking(true);
    const before = invited?.code;
    void lookUpGitHubUser(login, mail, people, now, findGitHubUser).then(found => typeof found === 'string' ? setNote(found)
      : act.manage('invite', mail, found).then(sent => sent ? setAsked({ email: mail, before }) : setNote('That invite wasn’t made. Try again.')))
      .finally(() => setLooking(false));
  };
  const enter = (event: KeyboardEvent<HTMLInputElement>) => { if (event.key === 'Enter' && asked === null && !busy && !looking) make(); };
  return <dialog ref={dialog} className="setw-dialog remote-dialog" aria-labelledby="remote-invite-title" onCancel={event => { event.preventDefault(); onClose(); }}>
    <div className="setw-dialog-head">
      <span id="remote-invite-title">Invite someone</span>
      <button type="button" className="setw-dialog-close" aria-label="Close" onClick={onClose}><X size={16} color="var(--muted-foreground)" /></button>
    </div>
    <div className="setw-dialog-body">
      <label className="setw-field-label" htmlFor="remote-invite-email">Their email</label>
      <input id="remote-invite-email" type="email" placeholder="name@example.com" value={email} readOnly={asked !== null} spellCheck={false} aria-invalid={note !== null}
        onChange={event => { setEmail(event.target.value); setNote(null); }} onKeyDown={enter} />
      <label className="setw-field-label" htmlFor="remote-invite-github">Their GitHub username</label>
      <input id="remote-invite-github" placeholder="octocat" value={login} readOnly={asked !== null} spellCheck={false} autoCapitalize="off" autoCorrect="off"
        aria-invalid={note !== null} onChange={event => { setLogin(event.target.value); setNote(null); }} onKeyDown={enter} />
      {note !== null && <Note>{note}</Note>}
      {made !== null && <>
        <label className="setw-field-label" htmlFor="remote-invite-link">Invite link</label>
        <div className="remote-invite-link">
          <input id="remote-invite-link" className="remote-mono" readOnly value={made.link} />
          <Outline onClick={() => void navigator.clipboard.writeText(made.link).then(() => setCopied(true), () => setCopied(false))}>{copied ? 'Copied' : 'Copy'}</Outline>
        </div>
        <p className="remote-text remote-quiet">Works once, for 7 days, for {made.email}. Send it however you like; Shifting sends no email.</p>
      </>}
    </div>
    <div className="setw-dialog-foot">
      {made !== null ? <Primary onClick={onClose}>Done</Primary> : <>
        <Outline onClick={onClose}>Cancel</Outline>
        <Primary disabled={busy || looking || asked !== null} onClick={make}>Make invite</Primary>
      </>}
    </div>
  </dialog>;
}

/** Says who someone with an account is on GitHub, as an invite does for someone new. */
function GitHubDialog({ email, you, people, now, busy, act, onClose }: {
  email: string; you: boolean; people?: RemotePeople; now: number; busy: boolean; act: RemoteActions; onClose: () => void;
}) {
  const { Dialog, findGitHubUser } = useRemoteHost();
  const [login, setLogin] = useState('');
  const [looking, setLooking] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const save = () => {
    setLooking(true);
    void lookUpGitHubUser(login, email, people, now, findGitHubUser).then(found => typeof found === 'string' ? setNote(found)
      : act.manage('github', email, found).then(sent => sent ? onClose() : setNote('That wasn’t saved. Try again.')))
      .finally(() => setLooking(false));
  };
  return <Dialog title={you ? 'Add your GitHub username' : `Add ${email}’s GitHub username`} confirmLabel="Add" confirmDisabled={busy || looking} onCancel={onClose} onConfirm={save}>
    <label className="setw-field-label" htmlFor="remote-github">GitHub username</label>
    <input id="remote-github" placeholder="octocat" value={login} spellCheck={false} autoCapitalize="off" autoCorrect="off" aria-invalid={note !== null}
      onChange={event => { setLogin(event.target.value); setNote(null); }} onKeyDown={event => { if (event.key === 'Enter' && !busy && !looking) save(); }} />
    {note !== null && <Note>{note}</Note>}
  </Dialog>;
}

/**
 * The Remote server page for one helper status. `retrying` says the Mac has failed to connect since its last answer, so a
 * connection in progress reads "trying now" rather than "Connecting".
 */
export function RemoteServerContents({ status, now, macName, busy, retrying, act, invite = null, usedInvite = () => undefined, signInServer = null }: {
  status: RemoteServerStatus | null; now: number; macName: string; busy: boolean; retrying: boolean; act: RemoteActions;
  /** An invite link clicked in another app, which fills the field and is checked at once; `usedInvite` hears it was. */
  invite?: string | null; usedInvite?: () => void;
  /** The server anyone may sign up to, which Sign in uses; none leaves only servers of one's own. */
  signInServer?: string | null;
}) {
  const { Dialog, client = false } = useRemoteHost();
  const here = client ? 'this computer' : 'this Mac';
  const Here = client ? 'This computer' : 'This Mac';
  const [form, setForm] = useState<'invite' | 'device' | null>(null);
  const [entry, setEntry] = useState('');
  const [address, setAddress] = useState('');
  const [email, setEmail] = useState('');
  const [note, setNote] = useState<'entry' | 'code' | 'address' | 'email' | null>(null);
  const [review, setReview] = useState<RemoteReview | null>(null);
  const [asking, setAsking] = useState<Asking | null>(null);
  const service = client ? null : signInServer;
  const hosted = status !== null && status.host === service;
  // Out of any account on it, one signs in to that server, or joins their own instead.
  const happened = status === null ? null : signedOut(status, service);
  const out = status === null || happened !== null;
  const [step, setStep] = useState<'start' | 'browser' | 'over' | 'own'>('start');
  useEffect(() => { if (out) setAsking(null); else setStep('start'); }, [out]);
  // Let in meanwhile, it has nothing to start over.
  const joined = status?.state === 'connected';
  useEffect(() => { if (joined) setAsking(was => was?.kind === 'startOver' ? null : was); }, [joined]);
  // A server set before, such as one whose key didn't match, fills the form to correct.
  const savedAddress = status === null ? null : addressText(status);
  const savedEmail = status?.email || null;
  useEffect(() => {
    if (savedAddress !== null && !hosted) setAddress(savedAddress);
    if (savedEmail !== null) setEmail(savedEmail);
  }, [savedAddress, savedEmail, hosted]);

  // A device asking to join compares digits while it shows here, asked at each read until they're in.
  const waiting = joined ? status.account?.waiting ?? [] : [];
  // One more than the account may have can't be let in, so there's nothing to compare until one is removed.
  const most = status?.account?.mostDevices;
  const full = most !== undefined && (status?.account?.devices.length ?? 0) >= most;
  useEffect(() => {
    for (const device of waiting) if (!full && device.digits === undefined) void act.compare(device.deviceID);
  });

  const codeRefused = !hosted && status?.state === 'refused' && status.closeCode === 4403 && status.joining === 'code';
  const shown = status === null ? '' : addressText(status);
  const close = () => setAsking(null);
  const mark = hosted ? <Cloud {...icon} /> : <Server {...icon} />;
  const leave = () => setAsking({ kind: 'server' });
  const plainRemove = <Outline disabled={busy} onClick={leave}>{hosted ? 'Sign out' : 'Remove'}</Outline>;
  const remove = hosted ? plainRemove : <Danger disabled={busy} onClick={leave}>Remove</Danger>;
  const askAgain = status !== null && status.email !== '' && <Outline disabled={busy} onClick={() => void act.join({ host: status.host,
    ...(status.fingerprint === undefined ? {} : { fingerprint: status.fingerprint }), email: status.email, name: status.name })}>Ask again</Outline>;
  const onICloud = client || hosted ? undefined : <Foot><span>Your iPhones still reach this Mac through iCloud meanwhile.</span></Foot>;
  const show = (next: 'invite' | 'device') => { setForm(next); setNote(null); };
  // A Mac turned away before asks anew, so it forgets that first.
  const signIn = async (host: string, inviteCode?: string) => {
    setStep('browser');
    if (status !== null && !await act.leave() || !await act.signIn(host, inviteCode)) setStep('start');
  };

  const check = (text = entry) => {
    // An invite code's link says where to sign in, and the code goes along.
    const link = client ? null : parseSignIn(text);
    if (link !== null) {
      setEntry('');
      return void signIn(link.host, link.code);
    }
    const parsed = parseAddress(text);
    if (parsed === null || parsed.code === undefined) return setNote('entry');
    const code = { ...parsed, code: parsed.code };
    // This Mac's person chose Sign in for that server just now. Any other link may be a stranger's, so it only shows what it would do.
    const expected = step === 'browser' && code.host === service;
    setNote(null);
    void act.check(code).then(async invitation => {
      if (invitation === null) setNote('code');
      // Someone with devices there signed in to add this Mac, so it asks them at once.
      else if (invitation?.nextDevice === true && expected) await act.join({ ...code, email: invitation.email, name: macName });
      else if (invitation !== undefined) setReview({ ...code, invitation });
      if (code.host === service) setStep(invitation === null ? 'over' : 'start');
    });
  };
  // The newest check, so an invite runs it without starting again at every render.
  const checking = useRef(check);
  checking.current = check;
  useEffect(() => {
    if (invite === null) return;
    usedInvite();
    setReview(null);
    // One that only says where to sign in shows that server first, and Sign in goes there.
    if (parseSignIn(invite) !== null) return setStep('start');
    if (parseAddress(invite)?.host !== service) {
      setStep('own');
      setForm('invite');
      setEntry(invite);
    }
    checking.current(invite);
  }, [invite, usedInvite, service]);
  const ask = () => {
    const parsed = parseAddress(address);
    const mail = email.trim();
    if (parsed === null || parsed.code !== undefined) return setNote('address');
    if (mail.length > 254 || !EMAIL.test(mail)) return setNote('email');
    setNote(null);
    void act.join({ ...parsed, email: mail, name: macName });
  };
  const newLink = (mail: string, github?: RemoteGitHubUser) => {
    setAsking({ kind: 'invite', email: mail, login: github?.login ?? '', asked: { email: mail, before: status?.invited?.code } });
    void act.manage('invite', mail, github).then(sent => { if (!sent) close(); });
  };

  let body: ReactNode;
  if (review !== null) {
    const { invitation, ...code } = review;
    const cancel = () => setReview(null);
    // An account with devices there has to let this Mac in, so it asks them.
    const join = () => void act.join({ ...code, ...(invitation.nextDevice === true ? { email: invitation.email } : {}), name: macName })
      .then(joined => { if (joined) { setReview(null); setEntry(''); } });
    body = review.host === service && !invitation.admin && invitation.invitedBy === undefined
      ? <SignInReview service={service} invitation={invitation} busy={busy} onCancel={cancel} onConnect={join} />
      : <JoinReview review={review} macName={macName} busy={busy} onCancel={cancel} onJoin={join} />;
  }
  else if (out && service !== null && step === 'browser') {
    body = <BrowserCard service={service} onOpen={() => void act.signIn(service)} onCancel={() => setStep('start')} />;
  }
  else if (out && service !== null && step !== 'own') {
    body = <StartCard service={service} happened={step === 'over' ? SIGN_IN_OVER : happened} busy={busy} onSignIn={() => void signIn(service)}
      onOwn={() => { setStep('own'); show('invite'); }} />;
  }
  else if (out || status.state === 'wrongKey' || codeRefused) {
    const wrongKey = status?.state === 'wrongKey' ? `The server at ${status.host} isn’t ${status.fingerprint ?? 'the one named'}. Check the address with your admin.` : null;
    const spoilt = 'That invite or setup line isn’t good any more. Ask an admin for a new one.';
    if ((form ?? (status?.joining === 'ask' ? 'device' : 'invite')) === 'invite') {
      const entryNote = note === 'entry' ? 'Paste the whole invite link or setup line.' : note === 'code' ? spoilt : wrongKey ?? (codeRefused ? spoilt : null);
      body = <form noValidate onSubmit={event => { event.preventDefault(); check(); }}>
        <SettingsCard footer={<Foot>
          <span>{client || service !== null ? '' : 'With a server, your iPhone and this Mac reach each other in under a second instead of several. iCloud keeps working underneath.'}</span>
          {service === null ? <GuideLink /> : <Outline onClick={() => { setStep('start'); setNote(null); if (!out) void act.leave(); }}>Cancel</Outline>}
          <Button type="submit" className="setw-btn-primary" disabled={busy}>Continue</Button>
        </Foot>}>
          {service !== null && <OwnServerRow sub="One that you or your company runs." />}
          <FieldRow id="remote-invite" label="Invite or setup line" sub="From whoever runs the server. If that’s you, paste the setup line it printed." note={entryNote}>
            <input id="remote-invite" className={`setw-input remote-mono${entryNote === null ? '' : ' is-invalid'}`} aria-invalid={entryNote !== null}
              placeholder="shifting://join?server=…" value={entry} spellCheck={false} autoCapitalize="off" autoCorrect="off"
              onChange={event => { setEntry(event.target.value); setNote(null); }} />
          </FieldRow>
          <SettingsRow title={`Joined already, on ${client ? 'a' : 'another'} Mac or your iPhone?`} subtitle={`Add ${here} to your account; a device you have approves it.`}>
            <Outline onClick={() => show('device')}>Add {here}</Outline>
          </SettingsRow>
        </SettingsCard>
      </form>;
    }
    else {
      const addressNote = note === 'address' ? 'Enter the server’s address, like shifting.example.com or 10.0.4.20 · 7F3A-91C2.' : wrongKey;
      const emailNote = note === 'email' ? 'Enter your email, like you@example.com.' : null;
      body = <form noValidate onSubmit={event => { event.preventDefault(); ask(); }}>
        <SettingsCard footer={<Foot>
          <span>A device already in your account approves {here}. Nobody else can.</span>
          <a className="setw-link remote-link" href="#" onClick={event => { event.preventDefault(); show('invite'); }}>Join with an invite instead</a>
          <Button type="submit" className="setw-btn-primary" disabled={busy}>Continue</Button>
        </Foot>}>
          <FieldRow id="remote-address" label="Server address" sub="The server your account is on." note={addressNote}>
            <input id="remote-address" className={`setw-input remote-mono${addressNote === null ? '' : ' is-invalid'}`} aria-invalid={addressNote !== null}
              placeholder="shifting.example.com" value={address} spellCheck={false} autoCapitalize="off" autoCorrect="off"
              onChange={event => { setAddress(event.target.value); if (note === 'address') setNote(null); }} />
          </FieldRow>
          <FieldRow id="remote-email" label="Your email" sub="The email you joined with." note={emailNote}>
            <input id="remote-email" type="email" className={`setw-input${emailNote === null ? '' : ' is-invalid'}`} aria-invalid={emailNote !== null}
              placeholder="you@example.com" value={email} spellCheck={false}
              onChange={event => { setEmail(event.target.value); if (note === 'email') setNote(null); }} />
          </FieldRow>
        </SettingsCard>
      </form>;
    }
  }
  else if (status.state === 'connecting') {
    const left = status.nextTryAt === undefined ? 0 : Math.ceil((status.nextTryAt - now) / 1000);
    body = !retrying && status.nextTryAt === undefined
      ? <SettingsCard><TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={shown} sub="Connecting…" live>{remove}</TileRow></SettingsCard>
      : <SettingsCard footer={onICloud}>
        <TileRow tile={left > 0 ? <Tile tone="warning">{mark}</Tile> : <Tile tone="warning" spin><LoaderCircle {...icon} /></Tile>} title={shown}
          sub={left > 0 ? `Can’t reach it · trying again in ${left} s` : 'Can’t reach it · trying now'} live>
          <Outline disabled={busy || left <= 0} onClick={() => void act.retry()}>Try now</Outline>{remove}
        </TileRow>
      </SettingsCard>;
  }
  else if (status.state === 'waiting' && hosted) {
    body = <WaitingCard status={status} busy={busy} onCancel={() => void act.leave()} onConfirm={digits => void act.confirm(digits)}
      onStartOver={() => setAsking({ kind: 'startOver', devices: status.devices ?? [] })} />;
  }
  else if (status.state === 'waiting') {
    // The digits come once a device of the account starts comparing with this Mac; this Mac's person says they match first.
    const { comparisons = [] } = status;
    const one = comparisons.at(0);
    const confirm = (digits: string) => void act.confirm(digits);
    body = <SettingsCard footer={<Foot><span>Requests last 24 hours. This page moves on by itself once you approve.</span></Foot>}>
      <TileRow tile={<Tile spin><LoaderCircle {...icon} /></Tile>} title={shown} sub={`Waiting for you to approve it on ${one === undefined ? 'one of your devices' : listed(comparisons.map(({ name }) => name), 'disjunction')}`} live>
        <Outline disabled={busy} onClick={() => void act.leave()}>Cancel request</Outline>
      </TileRow>
      {comparisons.length > 1 ? <SeveralDigits comparisons={comparisons} busy={busy} onConfirm={confirm} />
        : <SettingsRow title="Your code" subtitle={one === undefined ? 'Open Settings → Remote server on one of your devices.'
          : one.confirmed ? `Now approve it on ${one.name}.` : `Does ${one.name} show the same digits? Tap They match, then approve it there.`}>
          {one !== undefined && <output aria-label="Request code" className="remote-code">{spaced(one.digits)}</output>}
          {one?.confirmed === false && <Primary disabled={busy} onClick={() => confirm(one.digits)}>They match</Primary>}
        </SettingsRow>}
    </SettingsCard>;
  }
  else if (status.state === 'declined' || status.state === 'expired') {
    body = <SettingsCard>
      <TileRow tile={status.state === 'declined' ? <Tile tone="bad"><CircleX {...icon} /></Tile> : <Tile tone="warning"><Clock {...icon} /></Tile>} title={shown}
        sub={status.state === 'expired' ? 'No answer within 24 hours.' : status.declinedBy === undefined ? 'This request was declined.' : `${status.declinedBy} declined this request.`}>
        {askAgain}{plainRemove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'removed') {
    body = <SettingsCard footer={client ? undefined : <Foot><span>Your iPhones still reach this Mac through iCloud.</span></Foot>}>
      <TileRow tile={<Tile tone="bad"><CircleX {...icon} /></Tile>} title={shown} sub={`${Here} was removed from your account.`}>
        {askAgain}{plainRemove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'refused') {
    body = <SettingsCard>{status.closeCode === 4426
      ? <TileRow tile={<Tile tone="warning"><TriangleAlert {...icon} /></Tile>} title={shown}
        sub={hosted ? 'Update Shifting to connect again.' : 'Update Shifting or the server so they match.'}>{remove}</TileRow>
      : status.closeCode === 4409
        ? <TileRow tile={<Tile tone="warning"><Copy {...icon} /></Tile>} title={shown} sub={`Another copy of Shifting on ${here} is using this server.`}>{remove}</TileRow>
        : status.closeCode === 4429
          ? <TileRow tile={<Tile tone="warning"><Clock {...icon} /></Tile>} title={shown} sub="Too many requests from here. Ask again in an hour.">
            {askAgain}{plainRemove}
          </TileRow>
          : status.closeCode === 4423
            ? <TileRow tile={<Tile tone="bad"><Ban {...icon} /></Tile>} title={shown}
              sub={hosted ? <>Your account is blocked. If that’s a mistake, <ContactLink />.</> : 'An admin suspended your account.'}>
              <Outline disabled={busy} onClick={() => void act.retry()}>Try again</Outline>{plainRemove}
            </TileRow>
            : <TileRow tile={<Tile tone="bad"><CircleX {...icon} /></Tile>} title={shown}
              sub={status.closeCode === 4403 && !status.joining ? `${Here} isn’t in an account here any more.` : `That server didn’t accept ${here}.`}>{remove}</TileRow>}
    </SettingsCard>;
  }
  else {
    const account = status.account;
    const you = account?.email ?? status.email;
    const admin = account?.admin ?? status.admin === true;
    const devices = [...account?.devices ?? []].sort((a, b) => Number(b.thisDevice) - Number(a.thisDevice));
    body = <>
      <SettingsCard>
        <TileRow tile={<Tile tone="good">{mark}</Tile>} title={shown} sub={`Connected as ${you}${admin ? ' · admin' : ''}`}>{remove}</TileRow>
      </SettingsCard>
      {waiting.length > 0 && <>
        <Section>Waiting for you</Section>
        {/* A host has nothing to tap: its person types these digits into it. */}
        <SettingsCard>{waiting.map(device => <TileRow key={device.deviceID} tile={<DeviceTile kind={device.kind} />} title={`${device.name} wants to join your account`}
          sub={full ? `Your account has ${most} devices, the most it can have. Remove one below to let it in.`
            : device.kind === 'host' && device.digits !== undefined && !device.confirmed
              ? <>On the host, run <code>docker compose exec host shifting-host confirm {device.digits}</code></>
              : <>{device.kind === 'client' && <>{CLIENT_REACH}<br /></>}
                {`${device.confirmed ? `${device.name} says` : `Approve once ${device.name} says`} these digits match · asked ${ago(device.askedAt, now)}`}</>}>
          {!full && device.digits !== undefined && <output aria-label="Code" className="remote-code">{spaced(device.digits)}</output>}
          <Outline disabled={busy} onClick={() => void act.decide(device.deviceID, 'decline')}>Decline</Outline>
          <Primary disabled={busy || full || device.digits === undefined || !device.confirmed} onClick={() => void act.decide(device.deviceID, 'approve')}>Approve</Primary>
        </TileRow>)}</SettingsCard>
      </>}
      {account !== undefined && <>
        <Section>Your devices</Section>
        <SettingsCard footer={<Foot><span>Every device here reaches every computer in your account. Removing one cuts it off at once.</span></Foot>}>
          {devices.map(device =>
            <TileRow key={device.deviceID} tile={<DeviceTile kind={device.kind} />} title={device.name}
              sub={device.kind === 'host' ? `On your server · ${device.online ? 'online' : 'offline'} · runs tasks while your Macs sleep`
                : device.thisDevice ? `${Here} · ${device.approvedBy === undefined ? 'first device' : `joined ${day(device.joinedAt)}`}`
                : device.kind === 'client' ? `Client · ${device.approvedBy === undefined ? 'first device' : `approved by ${device.approvedBy}`} · joined ${day(device.joinedAt)}`
                : `${device.approvedBy === undefined ? 'First device' : `Approved by ${device.approvedBy}`} · joined ${day(device.joinedAt)}`}>
              {/* A client opens onto its Cloud host by itself. */}
              {device.kind === 'host' && !client && <Outline disabled={busy || !device.online} onClick={() => void act.openHost(device.deviceID)}>Open window</Outline>}
              {device.thisDevice ? undefined : <Outline disabled={busy} onClick={() => setAsking({ kind: 'device', deviceID: device.deviceID, name: device.name, phone: device.kind === 'phone' })}>Remove</Outline>}
            </TileRow>)}
        </SettingsCard>
      </>}
      {hosted && !admin && <SettingsCard>
        <SettingsRow title="Delete your account" subtitle={`${status.host} forgets you and all your devices.`}>
          <Outline disabled={busy} onClick={() => setAsking({ kind: 'account', devices: devices.map(device => device.name) })}>Delete</Outline>
        </SettingsRow>
      </SettingsCard>}
      {admin && status.people !== undefined
        && <People people={status.people} you={you} now={now} busy={busy} act={act} ask={setAsking} newLink={newLink} />}
      {admin && status.people?.codes !== undefined
        && <InviteCodes host={status.host} codes={status.people.codes} chatsAs={status.chat === true && status.account?.github !== undefined ? you : undefined}
          now={now} busy={busy} change={act.inviteCodes} />}
    </>;
  }

  return <>
    {body}
    {asking?.kind === 'server' && hosted && <SignOutDialog service={shown} name={status.name} account={status.account} busy={busy} onClose={close}
      onSignOut={() => void act.leave().then(close)} />}
    {asking?.kind === 'startOver' && hosted
      && <StartOverDialog service={shown} name={status.name} devices={asking.devices} busy={busy} work={act.startOver} onClose={close} />}
    {asking?.kind === 'account' && hosted && <DeleteAccountDialog service={shown} devices={asking.devices} busy={busy} work={act.deleteAccount} onClose={close} />}
    {asking?.kind === 'server' && !hosted && <Dialog title={`Remove ${shown}?`} confirmLabel="Remove server" danger confirmDisabled={busy} onCancel={close}
      onConfirm={() => void act.leave().then(close)}>
      <p className="remote-text">{status?.name ?? macName} stops using this server and forgets it.{client ? '' : ' Your iPhones keep reaching it through iCloud and the Wi-Fi link.'}</p>
      <p className="remote-text remote-quiet">To join again, add {here} to your account, or use a new invite.</p>
    </Dialog>}
    {asking?.kind === 'device' && <Dialog title={`Remove ${asking.name}?`} confirmLabel="Remove device" danger confirmDisabled={busy} onCancel={close}
      onConfirm={() => void act.decide(asking.deviceID, 'remove').then(close)}>
      <p className="remote-text">It’s cut off at once{asking.phone === true ? ', and can’t use your Macs any more' : ''}.</p>
      {asking.phone === true && <LostPhone />}
    </Dialog>}
    {asking?.kind === 'admin' && <Dialog title={`Make ${asking.email} an admin?`} confirmLabel="Make admin" confirmDisabled={busy} onCancel={close}
      onConfirm={() => void act.manage('admin', asking.email).then(close)}>
      <p className="remote-text">Admins invite and remove people, make other admins, and see everyone’s devices here.</p>
      <p className="remote-text remote-quiet">They never see anyone’s tasks, prompts or code through Shifting.</p>
    </Dialog>}
    {asking?.kind === 'person' && <Dialog title={`Remove ${asking.email}?`} confirmLabel="Remove person" danger confirmDisabled={busy} onCancel={close}
      onConfirm={() => void act.manage('remove', asking.email).then(close)}>
      <p className="remote-text">{asking.devices === 0 ? 'Their account is removed at once.' : asking.devices === 1 ? 'Their device is cut off at once, and their iPhones go back to iCloud.'
        : `Their ${asking.devices} devices are cut off at once, and their iPhones go back to iCloud.`}</p>
      <p className="remote-text remote-quiet">To come back, they need a new invite{status?.people?.codes === undefined ? '' : ' code'}.</p>
    </Dialog>}
    {asking?.kind === 'invite'
      && <InviteDialog start={asking} people={status?.people} invited={status?.invited} now={now} busy={busy} act={act} onClose={close} />}
    {asking?.kind === 'github' && <GitHubDialog email={asking.email} you={asking.you} people={status?.people} now={now} busy={busy} act={act} onClose={close} />}
  </>;
}

const SIGN_IN_KEY = 'shifting.remote.sign-in-server';

/** The server this Mac signed in to last, so it can again once it's out of its account there. */
function lastSignedIn(): string | null {
  try { return window.localStorage.getItem(SIGN_IN_KEY); }
  catch { return null; }
}

/** Still failing to connect since the last answer, so a new try reads "trying now". */
function stillRetrying(was: boolean, next: RemoteServerStatus | null): boolean {
  return next?.state === 'connecting' && (was || next.nextTryAt !== undefined);
}

function failureText(failure: unknown): string {
  return failure instanceof Error ? failure.message : String(failure);
}

/** The page's state: the helper's status, read every second while it shows so it moves on by itself as the server answers, and what it does. */
export function useRemoteServer() {
  const { bridge, macName, openChats, client = false } = useRemoteHost();
  const [status, setStatus] = useState<RemoteServerStatus | null | undefined>(undefined);
  const [retrying, setRetrying] = useState(false);
  const [name, setName] = useState(client ? 'My computer' : 'My Mac');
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
  /** `quiet` leaves a failure to whoever asked. */
  const run = (work: () => Promise<RemoteServerStatus | null>, quiet = false) => {
    setBusy(true);
    setActionError(null);
    return work().then(next => {
      setStatus(next);
      setRetrying(was => stillRetrying(was, next));
      return true;
    }, failure => {
      if (!quiet) setActionError(failureText(failure));
      return false;
    }).finally(() => setBusy(false));
  };
  const [signInServer, setSignInServer] = useState<string | null | undefined>(undefined);
  useEffect(() => {
    void bridge.remoteSignInServer().then(server => setSignInServer(server ?? lastSignedIn()), () => setSignInServer(lastSignedIn()));
  }, [bridge]);
  const remember = (host: string) => {
    setSignInServer(host);
    try { window.localStorage.setItem(SIGN_IN_KEY, host); }
    catch { /* Until the app starts again, then. */ }
  };
  // Whoever just came in goes on to where chat with the person who invited them turns on.
  const [joining, setJoining] = useState(false);
  const joined = joining && status?.state === 'connected' ? status.account : undefined;
  useEffect(() => {
    if (joined === undefined) return;
    setJoining(false);
    if (joined.invitedBy !== undefined && status?.chat !== true) openChats();
  }, [joined === undefined]); // eslint-disable-line react-hooks/exhaustive-deps -- once for each join, not at each reading of the status
  const act: RemoteActions = {
    join: join => { setJoining(true); return run(() => bridge.setRemoteServer(join)); },
    leave: () => run(() => bridge.setRemoteServer(null)),
    retry: () => run(() => bridge.retryRemoteServer()),
    check: code => {
      setBusy(true);
      setActionError(null);
      return bridge.checkRemoteCode(code).catch(failure => { setActionError(failureText(failure)); return undefined; }).finally(() => setBusy(false));
    },
    compare: deviceID => bridge.compareRemoteDevice(deviceID).then(() => true, () => false),
    confirm: digits => run(() => bridge.confirmRemoteDigits(digits)),
    decide: (deviceID, choice) => run(() => bridge.decideRemoteDevice(deviceID, choice)),
    manage: (action, email, github) => run(() => bridge.manageRemotePerson(action, email, github)),
    // One copied is copied, whether or not the server hears it.
    inviteCodes: change => change.action === 'copied' ? bridge.changeRemoteInviteCodes(change).then(() => true, () => false) : run(() => bridge.changeRemoteInviteCodes(change)),
    openHost: deviceID => {
      setActionError(null);
      return bridge.openRemoteHost(deviceID).catch(failure => setActionError(failureText(failure)));
    },
    signIn: (host, inviteCode) => {
      setActionError(null);
      remember(host);
      return bridge.signInToRemote(host, inviteCode).then(() => true, failure => { setActionError(failureText(failure)); return false; });
    },
    startOver: () => run(() => bridge.startRemoteAccountOver(), true),
    deleteAccount: () => run(() => bridge.deleteRemoteAccount(), true),
  };
  // The page waits for both: whose server a link names decides what it does here.
  const known = signInServer === undefined ? undefined : status;
  // An invite link clicked in another app goes to the join form; a Mac on a server says so until it leaves.
  const [invite, setInvite] = useState<string | null>(null);
  useEffect(() => {
    const take = () => void bridge.takeRemoteInvite().then(link => { if (link !== null) setInvite(link); }).catch(() => undefined);
    take();
    return bridge.onRemoteInvite(take);
  }, [bridge]);
  const usedInvite = useCallback(() => setInvite(null), []);
  // Only an account on a server where people sign in has a most of devices, however this Mac joined.
  const signsIn = known?.account?.mostDevices === undefined ? null : known.host;
  useEffect(() => { if (signsIn !== null) remember(signsIn); }, [signsIn]);
  const service = signsIn ?? signInServer ?? null;
  const on = known && signedOut(known, service) === null ? known : null;
  // Where a link says to sign in is where Sign in goes from now on, in place of a server this Mac is out of.
  const link = invite === null ? null : parseSignIn(invite);
  const linked = known === undefined || on !== null || link === null ? null : link.host;
  useEffect(() => {
    if (linked === null) return;
    setSignInServer(linked);
    if (known !== null) void act.leave();
  }, [linked]); // eslint-disable-line react-hooks/exhaustive-deps -- once for each link, not at each reading of the status
  // A sign-in's link opened again, after it did its work, or one to the server this Mac is on.
  const spent = invite !== null && on !== null && (link === null ? on.host === service && parseAddress(invite)?.host === service : link.host === on.host);
  useEffect(() => { if (spent) setInvite(null); }, [spent]);
  const error = actionError ?? readError ?? (invite === null || on === null || spent ? null
    : `${client ? 'This computer' : 'This Mac'} is on ${addressText(on)} already. To ${link === null ? 'join with the invite' : `sign in to ${link.host}`}, ${on.host === service ? 'sign out' : 'remove it'} first.`);
  return { status: known, now, name, busy, retrying, act, error, invite: on === null ? invite : null, usedInvite, signInServer: service };
}

export default function RemoteServerSettings() {
  const { status, now, name, busy, retrying, act, error, invite, usedInvite, signInServer } = useRemoteServer();
  return <div className="setw-page remote-page">
    <h1>Remote server</h1>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {status === undefined
      ? error === null && <div className="setw-row-empty">Loading…</div>
      : <RemoteServerContents status={status} now={now} macName={name} busy={busy} retrying={retrying} act={act} invite={invite} usedInvite={usedInvite}
        signInServer={signInServer} />}
  </div>;
}
