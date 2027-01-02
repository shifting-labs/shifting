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

import { MoreMenu, SettingsCard, SettingsRow } from '@shifting/ui/settings';
import { Button, Failure, Loading, Spinner } from '@shifting/ui/slate';
import { pressedAway } from '@shifting/ui/usePopoverDismiss';
import { Ban, ChevronDown, CircleX, Clock, Cloud, Copy, Mail, Server, Trash2, TriangleAlert, User, UserCheck, UserMinus } from 'lucide-react';
import { Fragment, useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import {
  EMAIL, GITHUB_LOGIN, addressText, pageName, parseAddress, parseSignIn, serverName, signInState, taskHost, type RemoteAccount, type RemoteChoice, type RemoteDevice, type RemoteGitHubUser, type RemoteInvitation,
  type RemoteInviteCodes, type RemotePeople, type RemotePeopleAction, type RemoteServerCode, type RemoteServerJoin, type RemoteServerStatus,
} from '../contracts';
import {
  ContactLink, DeleteAccountDialog, GuideLink, OwnServerRow, SIGN_IN_OVER, SignInReview, SignOutDialog, StartCard, StartOverDialog, WaitingCard, signedOut,
} from './Hosted';
import { useRemoteHost } from './host';
import { InviteCodes } from './InviteCodes';
import { AskDialog, DeviceTile, FieldRow, Foot, Note, Outline, Primary, Quiet, SEEN, Section, SeveralDigits, Tile, TileRow, Under, ago, day, icon, listed, spaced } from './parts';

/** Each resolves true once the helper took it; a failure shows above the page, and in the dialog that asked for it. */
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
  /** An approval takes the digits the asking device shows, and a removal the others that go too. */
  decide: (deviceID: string, choice: RemoteChoice, digits?: string, also?: string[]) => Promise<boolean>;
  manage: (action: RemotePeopleAction, email: string, github?: RemoteGitHubUser) => Promise<boolean>;
  /** Makes invite codes, says one was copied, or deletes one. */
  inviteCodes: (change: RemoteInviteCodes) => Promise<boolean>;
  /** Opens a task host's own window; what went wrong shows above the page. */
  openHost: (deviceID: string) => Promise<void>;
  /** Opens a server's sign-in page in the browser, and says what its link will bring back; null when it didn't open. Sign in goes there from then on. */
  signIn: (host: string) => Promise<string | null>;
  /** These two ask first, and their dialogs say when it didn't happen. */
  startOver: () => Promise<boolean>;
  deleteAccount: () => Promise<boolean>;
};

/** A code the server took, and what joining with it makes this Mac. */
export type RemoteReview = RemoteServerCode & { invitation: RemoteInvitation };

/** How a page of the app's own draws signing in, in place of Settings' cards: each part gets what its buttons do, and wait for. */
export type SignInGuide = {
  /** `happened` says why this Mac has to sign in again. */
  start: (signIn: () => unknown, happened: string | null) => ReactNode;
  waiting: (openAgain: () => unknown, cancel: () => void) => ReactNode;
};

/** An invite asked for, and the invite this Mac had before, so a link shows only once it's the new one. */
type Asked = { email: string; before?: string };
type Asking = { kind: 'server' } | { kind: 'account' | 'startOver'; devices: string[] } | { kind: 'device'; device: RemoteDevice } | { kind: 'theirs'; deviceID: string; name: string } | { kind: 'admin'; email: string }
  | { kind: 'person'; email: string; devices: number } | { kind: 'invite'; email: string; login: string; asked: Asked | null } | { kind: 'github'; email: string; you: boolean };

/** What removing an iPhone can't do for its owner, said wherever one is removed. */
export function LostPhone() {
  return <p className="remote-text remote-quiet">If it’s lost, end its sign-ins on GitHub, GitLab and Jira too: it deletes them only once it’s online.</p>;
}

/** What removing a computer can't take back: it kept its own sign-ins, and with programs that it could run on a Cloud host it could read the host's. */
function LostComputer({ kind, hasHost }: { kind: RemoteDevice['kind']; hasHost: boolean }) {
  const holds = kind === 'host' || !hasHost ? 'It may still hold its own.' : `It could run any program on your server, so it may still hold ${kind === 'client' ? 'your server’s' : 'your server’s as well as its own'}.`;
  return <p className="remote-text remote-quiet">If it’s lost or isn’t yours, end your sign-ins on GitHub, GitLab and Jira, and your agents’, too. {holds}</p>;
}

/** What approving a client lets it do, said once wherever one asks. */
export const CLIENT_REACH = 'A client: it can do everything on your own server that your Macs can.';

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

/** An admin setup line can also reset an existing account. Warn before consuming it. */
export function JoinReview({ review, macName, busy, onCancel, onJoin }: {
  review: RemoteReview; macName: string; busy: boolean; onCancel: () => void; onJoin: () => void;
}) {
  const { email, admin, invitedBy, github, nextDevice = false } = review.invitation;
  const { client = false } = useRemoteHost();
  return <SettingsCard footer={<Foot>
    <span>{client ? '' : 'Your iPhones join through this Mac. Nothing to type on them.'}</span>
    <Outline busy={busy} onClick={onCancel}>Cancel</Outline>
    <Primary busy={busy} onClick={onJoin}>{admin ? 'Set up' : 'Join'}</Primary>
  </Foot>}>
    <TileRow tile={<Tile><Server {...icon} /></Tile>} title={addressText(review)}
      sub={admin ? `${macName} becomes the admin device for ${email}. If this account already exists, setup removes its other devices and linked sign-ins.`
        : `${macName} joins as ${email}${github === undefined ? '' : `, ${github.login} on GitHub`}${invitedBy === undefined ? '' : `, invited by ${invitedBy}`}${
          nextDevice ? ', once one of your devices there approves it' : ''}.`} />
    {admin && <SettingsRow title="Who gets in" subtitle="Only people you or another admin invite. Knowing the address lets nobody in." />}
    <SettingsRow title="What goes through it" subtitle="Messages between your devices, sealed so only the device each is for can open it." />
    <SettingsRow title="What the server can see" subtitle={SEEN} />
    <SettingsRow title="Where the work runs" subtitle={client ? 'On your own server. This computer keeps only its keys.'
      : 'On this Mac. What the iPhone shows travels through the server sealed, as it travels through iCloud today.'} />
    <SettingsRow title="Stopping" subtitle={client ? 'Any time, with Remove.' : 'Any time, with Remove. iCloud keeps working.'} />
  </SettingsCard>;
}

const digitsIn = (text: string) => text.replace(/\D/g, '').slice(0, 6);

/**
 * A device asking to join: the digits to compare, which stay until this Mac's person goes on with Approve, then a field for the ones the other
 * shows. That those match is only the server's word: one that put a device of its own between the two would say so before anyone compared.
 * And never this Mac's own once it takes the others: they'd be typed from here.
 */
function AskingDevice({ device, most, now, busy, act }: {
  device: RemoteAccount['waiting'][number]; most: number | undefined; now: number; busy: boolean; act: RemoteActions;
}) {
  const [typed, setTyped] = useState('');
  const [wrong, setWrong] = useState(false);
  /** The digits its person compared: with others, as after a break, they compare again. */
  const [compared, setCompared] = useState<string>();
  /** The digits it was approved by, which are good for once: the row goes when the server has let it in. */
  const [sent, setSent] = useState<string>();
  const { name, kind, digits, confirmed } = device;
  const types = most === undefined && digits !== undefined && confirmed && compared === digits;
  const approve = () => {
    if (!types) { setTyped(''); setWrong(false); return setCompared(digits); }
    return typed === digits ? act.decide(device.deviceID, 'approve', typed).then(done => { if (done) setSent(digits); }) : setWrong(true);
  };
  return <TileRow tile={<DeviceTile kind={kind} />} title={`${name} wants to join your account`}
    sub={most !== undefined ? `Your account has ${most} devices, the most it can have. Remove one below to let it in.`
      : types && wrong ? <Note>These aren’t the right digits. Look at {name} again, and decline it if it really shows these.</Note>
        : <>{kind === 'client' && <>{CLIENT_REACH}<br /></>}
          {kind === 'host' && digits !== undefined && !confirmed ? <>On the host, run <code>docker compose exec host shifting-host confirm</code> and enter these digits when prompted.</>
            : `${types ? `Type the six digits ${name} shows` : confirmed ? `Approve it if ${name} shows the same digits` : `Choose They match on ${name} if it shows the same digits`} · asked ${ago(device.askedAt, now)}`}</>}>
    {types ? <input autoFocus className="setw-input remote-digits" inputMode="numeric" autoComplete="off" placeholder="000 000" aria-label={`The digits ${name} shows`}
      aria-invalid={wrong} value={typed.length > 3 ? spaced(typed) : typed} onChange={({ target, nativeEvent }) => {
        const next = digitsIn(target.value), before = digitsIn(target.value.slice(0, target.selectionStart ?? undefined)).length;
        // The space comes and goes by itself, and the caret would go to the end with it. ⌦ in front of it steps over it, as ⌫ does behind it.
        const caret = before > 3 || before === 3 && next.length > 3 && (nativeEvent as InputEvent).inputType === 'deleteContentForward' ? before + 1 : before;
        target.value = next.length > 3 ? spaced(next) : next;
        target.setSelectionRange(caret, caret);
        setTyped(next); setWrong(false);
      }}
      onKeyDown={event => { if (event.key === 'Enter' && !event.repeat) event.currentTarget.closest('.setw-row')?.querySelector<HTMLButtonElement>('.setw-btn-primary:not(:disabled)')?.click(); }} />
      : most === undefined && digits !== undefined && <output aria-label="Code" className="remote-code">{spaced(digits)}</output>}
    <Outline busy={busy} onClick={() => act.decide(device.deviceID, 'decline')}>Decline</Outline>
    <Primary busy={busy} disabled={most !== undefined || digits === undefined || !confirmed || sent === digits || types && typed.length < 6} onClick={approve}>Approve</Primary>
  </TileRow>;
}

/**
 * Whom this device let in, those that these let in, and so on: whoever has a stolen one may have let in others. That can be hidden behind a device that's
 * gone by now, or from the account's book, so they're those too of whom nobody here can say who let them in. Phones only it had go by themselves.
 */
function mayBeIn(devices: RemoteDevice[], { deviceID }: RemoteDevice): RemoteDevice[] {
  const found = new Set([deviceID]), known = new Set(devices.map(device => device.deviceID));
  for (let size = 0; size !== found.size;) {
    size = found.size;
    for (const { deviceID: id, letInBy = [], thisDevice, counts } of devices) {
      if (!thisDevice && (counts === false || letInBy.length > 0 && letInBy.every(by => found.has(by) || !known.has(by)))) found.add(id);
    }
  }
  return devices.filter(device => device.deviceID !== deviceID && found.has(device.deviceID) && device.kind !== 'phone');
}

/** Whether what this Mac's person removes goes from their other devices too: until it's in the account's book, only the server would hear of it. */
export function mayRemove({ hasBook, devices }: RemoteAccount): boolean {
  return hasBook !== true || devices.some(({ thisDevice, counts }) => thisDevice && counts === true);
}

/** Asks before a device goes, and which of those it let in go too. */
export function RemoveDevice({ device, account, act, ...ask }: {
  device: RemoteDevice; account: RemoteAccount; busy: boolean; act: Pick<RemoteActions, 'decide'>; failure: string | null; onClose: () => void;
}) {
  const { client = false } = useRemoteHost();
  const [also, setAlso] = useState<string[]>([]);
  const isPhone = device.kind === 'phone';
  const others = mayBeIn(account.devices, device);
  const isSure = others.every(({ counts, letInBy = [] }) => counts !== false && letInBy.every(by => account.devices.some(({ deviceID }) => deviceID === by)));
  // They hear of it by the account's book, and end their pairing with it.
  const phones = account.hasBook === true ? account.devices.filter(({ kind, letInBy }) => kind === 'phone' && letInBy?.includes(device.deviceID) === true).length : 0;
  // Each computer shuts it out by the book it has, and one that's away, or that the server doesn't tell, has the one from before.
  const late = account.hasBook === true ? account.devices.filter(one => one.kind !== 'phone' && !one.thisDevice && one.deviceID !== device.deviceID && one.counts !== false && (!one.online || one.late === true)) : [];
  return <AskDialog title={`Remove ${device.name}?`} confirmLabel={isPhone ? 'Remove iPhone' : 'Remove device'} danger
    work={() => act.decide(device.deviceID, 'remove', undefined, also)} {...ask}>
    <p className="remote-text">{late.length > 0 ? `The server ${client ? 'cuts' : 'and this Mac cut'} it off at once. ${new Intl.ListFormat('en-GB').format(late.map(({ name }) => name))} ${late.length > 1 ? 'shut it out only once they hear' : 'shuts it out only once it hears'} of this.`
      : `It’s cut off at once${!isPhone || client ? '' : ', and can’t use this Mac any more'}.`}{isPhone && account.hasBook !== true && account.devices.some(({ kind, thisDevice }) => kind === 'mac' && !thisDevice)
      && ` Remove it on your ${client ? '' : 'other '}Macs too: this server doesn’t tell them.`}{phones > 0 && ` Your iPhone${phones > 1 ? 's stop' : ' stops'} using it too.`}</p>
    {others.length > 0 && <fieldset className="remote-also">
      <legend>It {isSure ? 'let' : 'may have let'} {others.length === 1 ? 'this device' : 'these devices'} in. Tick what you don’t know, to remove it too.</legend>
      {others.map(({ deviceID, name, joinedAt, hidden, counts }) => <label key={deviceID}>
        <input type="checkbox" checked={also.includes(deviceID)} disabled={ask.busy}
          onChange={event => setAlso(was => event.target.checked ? [...was, deviceID] : was.filter(id => id !== deviceID))} />
        <span>{name}</span><span className="remote-quiet">{hidden === true ? 'not on the server’s list' : counts === false ? `this ${client ? 'computer' : 'Mac'} doesn’t know it` : `joined ${day(joinedAt)}`}</span>
      </label>)}
    </fieldset>}
    {isPhone ? <LostPhone /> : <LostComputer kind={device.kind} hasHost={account.devices.some(({ kind, deviceID }) => kind === 'host' && deviceID !== device.deviceID)} />}
  </AskDialog>;
}

/** What stands under a device's name; one that this Mac doesn't take for its person's says so, and what to do. */
function deviceText({ kind, thisDevice, approvedBy, letInBy, joinedAt, online, counts, hidden, late }: RemoteDevice, here: string, hasBook = false): ReactNode {
  // It was asleep as it was let in, and the device that did that has been away since; or that's an iPhone whose app knows no book yet.
  if (hasBook && thisDevice && counts === undefined) return <Note>Your other devices haven’t told it who’s in. If this stays, sign out here, sign in again and approve it on another Mac.</Note>;
  if (counts === false) return <Note>{thisDevice ? 'Another of your devices removed it.' : `${here} doesn’t know it. Remove it, and ${kind === 'phone' ? 'pair it' : 'let it in'} again if it’s yours.`}</Note>;
  if (hidden === true) return <Note>Not on the server’s list. Remove it if you don’t use it any more.</Note>;
  // One that is only asleep is nothing wrong.
  if (late === true) return online ? <Note>Hasn’t heard yet that a device was removed, and may still work with that one. If this stays, the server isn’t telling it.</Note>
    : 'Offline. Hasn’t heard yet that a device was removed, and may still work with that one.';
  if (kind === 'host') return `On your server · ${online ? 'online' : 'offline'} · runs tasks while your Macs sleep`;
  const joined = `joined ${day(joinedAt)}`;
  // One that another device let in isn't the first because that one is gone, and while nobody told this Mac who's in, it knows of no first one.
  const isFirst = letInBy === undefined ? !hasBook && approvedBy === undefined : letInBy.length === 0;
  if (thisDevice) return `${here} · ${isFirst ? 'first device' : joined}`;
  const how = isFirst ? 'first device' : approvedBy !== undefined ? `approved by ${approvedBy}` : letInBy === undefined ? undefined : 'approved by a device that’s gone';
  const line = [...kind === 'client' ? ['Client'] : [], ...how === undefined ? [] : [how], joined].join(' · ');
  return `${line[0].toUpperCase()}${line.slice(1)}`;
}

/** Everyone with an account here, a person's devices when opened, and the open invites, for an admin. */
function People({ people, you, now, busy, act, ask, newLink }: {
  people: RemotePeople; you: string; now: number; busy: boolean; act: RemoteActions; ask: (asking: Asking) => void;
  newLink: (email: string, github?: RemoteGitHubUser) => void;
}) {
  const [opened, setOpened] = useState<string | null>(null);
  // The server always keeps one admin, so the last one can't step down.
  const admins = people.people.filter(person => person.admin).length;
  const note = people.total !== undefined && people.total > people.people.length
    ? <>The newest {people.people.length} of {people.total} people. On the server, <code>shifting-server people</code> lists everyone.</>
    : `${people.codes === undefined ? 'Invites work once, for 7 days, for the email and GitHub username you name.' : 'New people come in with a code.'} Admins never see anyone’s tasks, prompts or code.`;
  return <>
    <Section>People</Section>
    <SettingsCard footer={people.codes === undefined ? <Foot>
      <span>{note}</span>
      <Outline busy={busy} onClick={() => ask({ kind: 'invite', email: '', login: '', asked: null })}>Invite someone</Outline>
    </Foot> : undefined}>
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
            {person.github === undefined && <Outline busy={busy} onClick={() => ask({ kind: 'github', email: person.email, you: me })}>Add GitHub username</Outline>}
            {me ? person.admin && admins > 1 && <Outline busy={busy} onClick={() => act.manage('member', person.email)}>Step down</Outline>
              : <MoreMenu label={`More for ${person.email}`} busy={busy} items={[
                person.admin ? { label: 'Make member', icon: <UserMinus aria-hidden="true" />, run: () => act.manage('member', person.email) }
                  : { label: 'Make admin…', icon: <UserCheck aria-hidden="true" />, run: () => ask({ kind: 'admin', email: person.email }) },
                { label: 'Remove…', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => ask({ kind: 'person', email: person.email, devices: person.devices.length }) },
              ]} />}
          </TileRow>
          {unfolded && person.devices.map(device => <TileRow key={device.deviceID} indent tile={<DeviceTile kind={device.kind} />} title={device.name}
            sub={`Joined ${day(device.joinedAt)}`}>
            <Quiet busy={busy} onClick={() => ask({ kind: 'theirs', deviceID: device.deviceID, name: device.name })}>Remove</Quiet>
          </TileRow>)}
        </Fragment>;
      })}
      {people.invites.filter(invite => open(invite, now)).map(invite =>
        <TileRow key={invite.email} tile={<Tile><Mail {...icon} /></Tile>} title={invite.email}
          sub={`${invite.github === undefined ? '' : `@${invite.github.login} · `}Invited ${day(invite.madeAt)} · ends ${day(invite.expiresAt)}`}>
          <Outline busy={busy} onClick={() => newLink(invite.email, invite.github)}>New link</Outline>
          <MoreMenu label={`More for ${invite.email}`} busy={busy} items={[
            { label: 'Cancel invite', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => act.manage('uninvite', invite.email) },
          ]} />
        </TileRow>)}
    </SettingsCard>
    {people.codes !== undefined && <Under>{note}</Under>}
  </>;
}

/**
 * Makes an invite for an email and a GitHub username, then shows its link to send. Only this Mac ever has the link: the server keeps
 * a hash. Once the invite is made the only way on is Done: a Cancel there would read as cancelling the invite.
 */
function InviteDialog({ start, people, invited, now, busy, act, onClose }: {
  start: { email: string; login: string; asked: Asked | null }; people?: RemotePeople; invited: RemoteServerStatus['invited']; now: number; busy: boolean;
  act: RemoteActions; onClose: () => void;
}) {
  const { Dialog, copied, findGitHubUser } = useRemoteHost();
  const [email, setEmail] = useState(start.email);
  const [login, setLogin] = useState(start.login);
  const [asked, setAsked] = useState(start.asked);
  const [looking, setLooking] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [taken, setTaken] = useState(false);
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
  return <Dialog title="Invite someone" confirmLabel={made === null ? 'Make invite' : 'Done'} cancelLabel={made === null ? 'Cancel' : null} pending={busy || looking} error={note}
    confirmDisabled={asked !== null && made === null} onCancel={onClose} onConfirm={made === null ? make : onClose}>
    <label className="setw-field-label" htmlFor="remote-invite-email">Their email</label>
    <input id="remote-invite-email" type="email" placeholder="name@example.com" value={email} readOnly={asked !== null} spellCheck={false} aria-invalid={note !== null}
      onChange={event => { setEmail(event.target.value); setNote(null); }} />
    <label className="setw-field-label" htmlFor="remote-invite-github">Their GitHub username</label>
    <input id="remote-invite-github" placeholder="octocat" value={login} readOnly={asked !== null} spellCheck={false} autoCapitalize="off" autoCorrect="off"
      aria-invalid={note !== null} onChange={event => { setLogin(event.target.value); setNote(null); }} />
    {made !== null && <>
      <label className="setw-field-label" htmlFor="remote-invite-link">Invite link</label>
      <div className="remote-invite-link">
        <input id="remote-invite-link" className="remote-mono" readOnly value={made.link} />
        <Outline onClick={() => copied(made.link, null).then(setTaken)}>{taken ? 'Copied' : 'Copy'}</Outline>
      </div>
      <p className="remote-text remote-quiet">Works once, for 7 days, for {made.email}. Send it however you like; Shifting sends no email.</p>
    </>}
  </Dialog>;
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
    setNote(null);
    setLooking(true);
    void lookUpGitHubUser(login, email, people, now, findGitHubUser).then(found => typeof found === 'string' ? setNote(found)
      : act.manage('github', email, found).then(sent => sent ? onClose() : setNote('That wasn’t saved. Try again.')))
      .finally(() => setLooking(false));
  };
  return <Dialog title={you ? 'Add your GitHub username' : `Add ${email}’s GitHub username`} confirmLabel="Add" pending={busy || looking} error={note} onCancel={onClose} onConfirm={save}>
    <label className="setw-field-label" htmlFor="remote-github">GitHub username</label>
    <input id="remote-github" placeholder="octocat" value={login} spellCheck={false} autoCapitalize="off" autoCorrect="off" aria-invalid={note !== null}
      onChange={event => { setLogin(event.target.value); setNote(null); }} />
  </Dialog>;
}

/**
 * The Remote server page for one helper status. `retrying` says the Mac has failed to connect since its last answer, so a
 * connection in progress reads "trying now" rather than "Connecting".
 */
export function RemoteServerContents({ status, now, macName, busy, error = null, retrying, act, invite = null, usedInvite = () => undefined, signInServer = null, guide }: {
  status: RemoteServerStatus | null; now: number; macName: string; busy: boolean; retrying: boolean; act: RemoteActions;
  /** Why the last action failed, for the dialog that asked for it. */
  error?: string | null;
  /** An invite link clicked in another app, which fills the field and is checked at once; `usedInvite` hears it was. */
  invite?: string | null; usedInvite?: () => void;
  /** The server people sign in to, which Sign in uses; none leaves only servers of one's own. */
  signInServer?: string | null;
  guide?: SignInGuide;
}) {
  const { client = false, service: ours } = useRemoteHost();
  const here = client ? 'this computer' : 'this Mac';
  const Here = client ? 'This computer' : 'This Mac';
  const [form, setForm] = useState<'invite' | 'device' | null>(null);
  const [entry, setEntry] = useState('');
  const [address, setAddress] = useState('');
  const [email, setEmail] = useState('');
  const [note, setNote] = useState<'entry' | 'code' | 'address' | 'email' | null>(null);
  const [review, setReview] = useState<RemoteReview | null>(null);
  const [asking, setAsking] = useState<Asking | null>(null);
  /** The account as last known. The helper says nothing of it while its connection is away, and a question about one of its devices goes on. */
  const known = useRef<RemoteAccount>(undefined);
  known.current = status?.account ?? (status?.state === 'connecting' ? known.current : undefined);
  const service = client ? null : signInServer;
  const hosted = status !== null && status.host === service;
  // Out of any account on it, one signs in to that server, or joins their own instead.
  const happened = status === null ? null : signedOut(status, service);
  const out = status === null || happened !== null;
  const [step, setStep] = useState<'start' | 'browser' | 'over' | 'own'>('start');
  useEffect(() => { if (out) setAsking(null); else setStep('start'); }, [out]);
  useEffect(() => {
    if (step !== 'browser') return;
    inBrowser++;
    return () => { inBrowser--; };
  }, [step]);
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
  const full = most !== undefined && (status?.account?.devices.filter(device => device.hidden !== true).length ?? 0) >= most;
  useEffect(() => {
    for (const device of waiting) if (!full && device.digits === undefined) void act.compare(device.deviceID);
  });

  const codeRefused = !hosted && status?.state === 'refused' && status.closeCode === 4403 && status.joining === 'code';
  const shown = status === null ? '' : hosted ? serverName(status.host, ours) : addressText(status);
  const close = () => setAsking(null);
  const mark = hosted ? <Cloud {...icon} /> : <Server {...icon} />;
  const leave = () => setAsking({ kind: 'server' });
  const remove = <Outline busy={busy} onClick={leave}>{hosted ? 'Sign out' : 'Remove'}</Outline>;
  const askAgain = status !== null && status.email !== '' && <Outline busy={busy} onClick={() => act.join({ host: status.host,
    ...(status.fingerprint === undefined ? {} : { fingerprint: status.fingerprint }), email: status.email, name: status.name })}>Ask again</Outline>;
  const show = (next: 'invite' | 'device') => { setForm(next); setNote(null); };
  /** What the link of each sign-in page this Mac opened brings back; whichever its person finishes in counts. */
  const opened = useRef<string[]>([]);
  const openSignIn = async (host: string) => {
    const state = await act.signIn(host);
    if (state !== null) opened.current.push(state);
    return state !== null;
  };
  // A Mac turned away before asks anew, so it forgets that first.
  const signIn = async (host: string) => {
    opened.current = [];
    setStep('browser');
    pressedAway();
    if (status !== null && !await act.leave() || !await openSignIn(host)) setStep('start');
  };

  // An account with devices there has to let this Mac in, so it asks them.
  const join = ({ invitation, ...code }: RemoteReview) => act.join({ ...code, ...(invitation.nextDevice === true ? { email: invitation.email } : {}), name: macName });

  const check = (text = entry) => {
    const parsed = parseAddress(text);
    if (parsed === null || parsed.code === undefined) return setNote('entry');
    const code = { ...parsed, code: parsed.code };
    // This Mac's person chose to sign in to that server just now, on a page it opened. Any other link may be a stranger's, so it only shows
    // what it would do.
    const expected = step === 'browser' && code.host === service && opened.current.includes(signInState(text) ?? '');
    setNote(null);
    void act.check(code).then(async invitation => {
      if (invitation === null) setNote('code');
      else if (invitation !== undefined && expected) await join({ ...code, invitation });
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

  const own = () => { setStep('own'); show('invite'); };
  let body: ReactNode;
  if (review !== null) {
    const { invitation } = review;
    const cancel = () => setReview(null);
    const go = () => join(review).then(joined => { if (joined) { setReview(null); setEntry(''); } });
    body = review.host === service && !invitation.admin && invitation.invitedBy === undefined
      ? <SignInReview service={serverName(service, ours)} invitation={invitation} busy={busy} onCancel={cancel} onConnect={go} />
      : <JoinReview review={review} macName={macName} busy={busy} onCancel={cancel} onJoin={go} />;
  }
  else if (out && service !== null && step === 'browser') {
    const again = () => openSignIn(service);
    const cancel = () => { setStep('start'); pressedAway(); };
    body = guide?.waiting(again, cancel) ?? <StartCard service={serverName(service, ours)} happened={null} busy={busy} onSignIn={again} onCancel={cancel} onOwn={own} />;
  }
  else if (out && service !== null && step !== 'own') {
    const why = step === 'over' ? SIGN_IN_OVER : happened;
    const go = () => signIn(service);
    body = guide?.start(go, why?.text ?? null) ?? <StartCard service={serverName(service, ours)} happened={why} busy={busy} onSignIn={go} onOwn={own} />;
  }
  else if (out || status.state === 'wrongKey' || codeRefused) {
    const wrongKey = status?.state === 'wrongKey' ? `The server at ${status.host} isn’t ${status.fingerprint ?? 'the one named'}. Check the address with your admin.` : null;
    const spoilt = 'That invite or setup line isn’t good any more. Ask an admin for a new one.';
    if ((form ?? (status?.joining === 'ask' ? 'device' : 'invite')) === 'invite') {
      const entryNote = note === 'entry' ? 'Paste the whole invite link or setup line.' : note === 'code' ? spoilt : wrongKey ?? (codeRefused ? spoilt : null);
      body = <form noValidate onSubmit={event => { event.preventDefault(); check(); }}>
        <SettingsCard footer={<Foot>
          <span>{client || service !== null ? '' : 'With a server, your iPhone and this Mac reach each other in under a second instead of several. iCloud keeps working underneath.'}</span>
          <GuideLink />
          {service !== null && <Outline onClick={() => { setStep('start'); setNote(null); if (!out) void act.leave(); }}>Cancel</Outline>}
          <Button type="submit" className="setw-btn-primary" pending={busy}>Continue</Button>
        </Foot>}>
          {service !== null && <OwnServerRow sub="One that you or your company runs." />}
          <FieldRow id="remote-invite" label="Invite or setup line" sub="Paste your invite. If you run the server, use the line from shifting-server setup within 15 minutes." note={entryNote}>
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
      const addressNote = note === 'address' ? 'Enter the server’s address, like shifting.example.com or 10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC.' : wrongKey;
      const emailNote = note === 'email' ? 'Enter your email, like you@example.com.' : null;
      body = <form noValidate onSubmit={event => { event.preventDefault(); ask(); }}>
        <SettingsCard footer={<Foot>
          <span>A device already in your account approves {here}. Nobody else can.</span>
          <a className="setw-link remote-link" href="#" onClick={event => { event.preventDefault(); show('invite'); }}>Join with an invite instead</a>
          <Button type="submit" className="setw-btn-primary" pending={busy}>Continue</Button>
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
      ? <SettingsCard><TileRow tile={<Tile><Spinner size={16} /></Tile>} title={shown} sub="Connecting…" live>{remove}</TileRow></SettingsCard>
      : <>
        <SettingsCard>
          <TileRow tile={left > 0 ? <Tile tone="warning">{mark}</Tile> : <Tile tone="warning"><Spinner size={16} /></Tile>} title={shown}
            sub={left > 0 ? `Can’t reach it · trying again in ${left} s` : 'Can’t reach it · trying now'} live>
            <Outline busy={busy} disabled={left <= 0} onClick={() => act.retry()}>Try now</Outline>{remove}
          </TileRow>
        </SettingsCard>
        {!client && !hosted && <Under>Your iPhones still reach this Mac through iCloud meanwhile.</Under>}
      </>;
  }
  else if (status.state === 'waiting' && hosted) {
    body = <WaitingCard service={shown} page={pageName(ours)} status={status} busy={busy} onCancel={act.leave} onConfirm={act.confirm}
      onStartOver={() => setAsking({ kind: 'startOver', devices: status.devices ?? [] })} />;
  }
  else if (status.state === 'waiting') {
    // The digits come once a device of the account starts comparing with this Mac; this Mac's person says they match first.
    const { comparisons = [] } = status;
    const one = comparisons.at(0);
    body = <>
      <SettingsCard>
        <TileRow tile={<Tile><Spinner size={16} /></Tile>} title={shown} sub={`Waiting for you to approve it on ${one === undefined ? 'one of your devices' : listed(comparisons.map(({ name }) => name), 'disjunction')}`} live>
          <Outline busy={busy} onClick={() => act.leave()}>Cancel request</Outline>
        </TileRow>
        {comparisons.length > 1 ? <SeveralDigits comparisons={comparisons} busy={busy} onConfirm={act.confirm} />
          : <SettingsRow title="Your code" subtitle={one === undefined ? `Open Settings → ${pageName(ours)} on one of your devices.`
            : one.confirmed ? `Now type them on ${one.name}.` : `Does ${one.name} show the same digits? Tap They match, then type them there.`}>
            {one !== undefined && <output aria-label="Request code" className="remote-code">{spaced(one.digits)}</output>}
            {one?.confirmed === false && <Primary busy={busy} onClick={() => act.confirm(one.digits)}>They match</Primary>}
          </SettingsRow>}
      </SettingsCard>
      <Under>Requests last 24 hours. This page moves on by itself once you approve.</Under>
    </>;
  }
  else if (status.state === 'declined' || status.state === 'expired') {
    body = <SettingsCard>
      <TileRow tile={status.state === 'declined' ? <Tile tone="bad"><CircleX {...icon} /></Tile> : <Tile tone="warning"><Clock {...icon} /></Tile>} title={shown}
        sub={status.state === 'expired' ? 'No answer within 24 hours.' : status.declinedBy === undefined ? 'This request was declined.' : `${status.declinedBy} declined this request.`}>
        {askAgain}{remove}
      </TileRow>
    </SettingsCard>;
  }
  else if (status.state === 'removed') {
    body = <>
      <SettingsCard>
        <TileRow tile={<Tile tone="bad"><CircleX {...icon} /></Tile>} title={shown} sub={`${Here} was removed from your account.`}>
          {askAgain}{remove}
        </TileRow>
      </SettingsCard>
      {!client && <Under>Your iPhones still reach this Mac through iCloud.</Under>}
    </>;
  }
  else if (status.state === 'refused') {
    body = <SettingsCard>{status.closeCode === 4426
      ? <TileRow tile={<Tile tone="warning"><TriangleAlert {...icon} /></Tile>} title={shown}
        sub={hosted ? 'Update Shifting to connect again.' : 'Update Shifting or the server so they match.'}>{remove}</TileRow>
      : status.closeCode === 4409
        ? <TileRow tile={<Tile tone="warning"><Copy {...icon} /></Tile>} title={shown} sub={`Another copy of Shifting on ${here} is using this server.`}>{remove}</TileRow>
        : status.closeCode === 4429
          ? <TileRow tile={<Tile tone="warning"><Clock {...icon} /></Tile>} title={shown} sub="Too many requests from here. Ask again in an hour.">
            {askAgain}{remove}
          </TileRow>
          : status.closeCode === 4423
            ? <TileRow tile={<Tile tone="bad"><Ban {...icon} /></Tile>} title={shown}
              sub={hosted ? <>Your account is blocked. If that’s a mistake, <ContactLink />.</> : 'An admin suspended your account.'}>
              <Outline busy={busy} onClick={() => act.retry()}>Try again</Outline>{remove}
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
        <TileRow tile={<Tile tone="good">{mark}</Tile>} title={shown}
          sub={`${hosted ? ['On', ...account?.github === undefined ? [] : [account.github.login], you].join(' · ') : `Connected as ${you}`}${admin ? ' · admin' : ''}`}>{remove}</TileRow>
      </SettingsCard>
      {waiting.length > 0 && <>
        <Section>Waiting for you</Section>
        <SettingsCard>{waiting.map(device => <AskingDevice key={device.deviceID} device={device} most={full ? most : undefined} now={now} busy={busy} act={act} />)}</SettingsCard>
      </>}
      {admin && status.people?.codes !== undefined
        && <InviteCodes server={shown} host={status.host} codes={status.people.codes} people={status.people.people}
          chatsAs={status.chat === true && status.account?.github !== undefined ? you : undefined} now={now} busy={busy} error={error} change={act.inviteCodes} />}
      {account !== undefined && <>
        <Section>Your devices</Section>
        <SettingsCard>
          {devices.map(device =>
            <TileRow key={device.deviceID} tile={<DeviceTile kind={device.kind} />} title={device.name} sub={deviceText(device, Here, account.hasBook)}>
              {/* A client opens onto its Cloud host by itself. */}
              {device.kind === 'host' && !client && <Outline busy={busy} disabled={!taskHost(status, device.deviceID)?.online} onClick={() => act.openHost(device.deviceID)}>Open window</Outline>}
              {device.thisDevice ? undefined : <Quiet busy={busy} disabled={!mayRemove(account)} onClick={() => setAsking({ kind: 'device', device })}>Remove</Quiet>}
            </TileRow>)}
        </SettingsCard>
        <Under>Every device here reaches every computer in your account, until you remove it.</Under>
      </>}
      {hosted && !admin && <SettingsCard>
        <SettingsRow title="Delete your account" subtitle={`${shown} forgets you and all your devices.`}>
          <Outline busy={busy} onClick={() => setAsking({ kind: 'account', devices: devices.map(device => device.name) })}>Delete</Outline>
        </SettingsRow>
      </SettingsCard>}
      {admin && status.people !== undefined
        && <People people={status.people} you={you} now={now} busy={busy} act={act} ask={setAsking} newLink={newLink} />}
    </>;
  }

  return <>
    {body}
    {asking?.kind === 'server' && hosted && <SignOutDialog service={shown} name={status.name} account={status.account} busy={busy} failure={error} work={act.leave} onClose={close} />}
    {asking?.kind === 'startOver' && hosted
      && <StartOverDialog name={status.name} devices={asking.devices} busy={busy} work={act.startOver} onClose={close} />}
    {asking?.kind === 'account' && hosted && <DeleteAccountDialog service={shown} devices={asking.devices} chat={status.hasChat === true} busy={busy} work={act.deleteAccount} onClose={close} />}
    {asking?.kind === 'server' && !hosted && <AskDialog title={`Remove ${shown}?`} confirmLabel="Remove server" danger busy={busy} failure={error}
      work={act.leave} onClose={close}>
      <p className="remote-text">{status?.name ?? macName} stops using this server and forgets it.{client ? '' : ' Your iPhones keep reaching it through iCloud and the Wi-Fi link.'}</p>
      <p className="remote-text remote-quiet">To join again, add {here} to your account, or use a new invite.</p>
    </AskDialog>}
    {asking?.kind === 'theirs' && <AskDialog title={`Remove ${asking.name}?`} confirmLabel="Remove device" danger busy={busy} failure={error}
      work={() => act.decide(asking.deviceID, 'remove')} onClose={close}>
      <p className="remote-text">The server cuts it off at once. Their other devices still take it for theirs until they remove it there.</p>
    </AskDialog>}
    {asking?.kind === 'device' && known.current !== undefined && <RemoveDevice device={asking.device} account={known.current} busy={busy} failure={error} act={act} onClose={close} />}
    {asking?.kind === 'admin' && <AskDialog title={`Make ${asking.email} an admin?`} confirmLabel="Make admin" busy={busy} failure={error}
      work={() => act.manage('admin', asking.email)} onClose={close}>
      <p className="remote-text">Admins invite and remove people, make other admins, and see everyone’s devices here.</p>
      <p className="remote-text remote-quiet">They never see anyone’s tasks, prompts or code through Shifting.</p>
    </AskDialog>}
    {asking?.kind === 'person' && <AskDialog title={`Remove ${asking.email}?`} confirmLabel="Remove person" danger busy={busy} failure={error}
      work={() => act.manage('remove', asking.email)} onClose={close}>
      <p className="remote-text">{asking.devices === 0 ? 'Their account is removed at once.' : asking.devices === 1 ? 'Their device is cut off at once, and their iPhones go back to iCloud.'
        : `Their ${asking.devices} devices are cut off at once, and their iPhones go back to iCloud.`}</p>
      <p className="remote-text remote-quiet">To come back, they need a new invite{status?.people?.codes === undefined ? '' : ' code'}.</p>
    </AskDialog>}
    {asking?.kind === 'invite'
      && <InviteDialog start={asking} people={status?.people} invited={status?.invited} now={now} busy={busy} act={act} onClose={close} />}
    {asking?.kind === 'github' && <GitHubDialog email={asking.email} you={asking.you} people={status?.people} now={now} busy={busy} act={act} onClose={close} />}
  </>;
}

let inBrowser = 0;
/** A page here waits for its person to come back from the browser, and takes the link they come with. */
export const waitsForBrowser = (): boolean => inBrowser > 0;

const SIGN_IN_KEY = 'shifting.remote.sign-in-server';

/** The server this Mac signed in to last, so it can again once it's out of its account there. */
export function lastSignedIn(): string | null {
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
  const { bridge, macName, service: ours, client = false } = useRemoteHost();
  const [status, setStatus] = useState<RemoteServerStatus | null | undefined>(undefined);
  const [retrying, setRetrying] = useState(false);
  const [name, setName] = useState(client ? 'My computer' : 'My Mac');
  const [busy, setBusy] = useState(false);
  const [readError, setReadError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const read = useCallback(() => bridge.getRemoteServer().then(next => {
    setReadError(null);
    setStatus(next);
    setRetrying(was => stillRetrying(was, next));
  }).catch(failure => setReadError(failureText(failure))), [bridge]);
  useEffect(() => {
    let active = true;
    // The server allows 64 characters; iPhone access allows more.
    void macName().then(value => { if (active && value?.trim()) setName(Array.from(value.trim()).slice(0, 64).join('').trim()); }).catch(() => {});
    void read();
    const timer = setInterval(() => { setNow(Date.now()); void read(); }, 1000);
    return () => { active = false; clearInterval(timer); };
  }, [macName, read]);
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
  const [signInServer, setSignInServer] = useState(() => ours ?? lastSignedIn());
  const remember = (host: string) => {
    setSignInServer(host);
    try { window.localStorage.setItem(SIGN_IN_KEY, host); }
    catch { /* Until the app starts again, then. */ }
  };
  /** On its way into an account, and whether on the server this Mac signs in to, as opposed to one of its person's own. */
  const [arriving, setArriving] = useState<{ signsIn: boolean } | null>(null);
  const act: RemoteActions = {
    join: join => { setArriving({ signsIn: join.host === signInServer }); return run(() => bridge.setRemoteServer(join)); },
    leave: () => run(() => bridge.setRemoteServer(null)),
    retry: () => run(() => bridge.retryRemoteServer()),
    check: code => {
      setBusy(true);
      setActionError(null);
      return bridge.checkRemoteCode(code).catch(failure => { setActionError(failureText(failure)); return undefined; }).finally(() => setBusy(false));
    },
    compare: deviceID => bridge.compareRemoteDevice(deviceID).then(() => true, () => false),
    confirm: digits => run(() => bridge.confirmRemoteDigits(digits)),
    decide: (deviceID, choice, digits, also) => run(() => bridge.decideRemoteDevice(deviceID, choice, digits, also)),
    manage: (action, email, github) => run(() => bridge.manageRemotePerson(action, email, github)),
    // One copied is copied, whether or not the server hears it.
    inviteCodes: change => change.action === 'copied' ? bridge.changeRemoteInviteCodes(change).then(() => true, () => false) : run(() => bridge.changeRemoteInviteCodes(change)),
    openHost: deviceID => {
      setActionError(null);
      return bridge.openRemoteHost(deviceID).catch(failure => setActionError(failureText(failure)));
    },
    signIn: host => {
      setActionError(null);
      remember(host);
      return bridge.signInToRemote(host).catch(failure => { setActionError(failureText(failure)); return null; });
    },
    startOver: () => run(() => bridge.startRemoteAccountOver(), true),
    deleteAccount: () => run(() => bridge.deleteRemoteAccount(), true),
  };
  // An invite link clicked in another app goes to the join form; a Mac on a server says so until it leaves.
  const [invite, setInvite] = useState<string | null>(null);
  useEffect(() => {
    const take = () => void bridge.takeRemoteInvite().then(link => { if (link !== null) setInvite(link); }).catch(() => undefined);
    take();
    return bridge.onRemoteInvite(take);
  }, [bridge]);
  const usedInvite = useCallback(() => setInvite(null), []);
  // Only an account on a server where people sign in has a most of devices, however this Mac joined.
  const signsIn = status?.account?.mostDevices === undefined ? null : status.host;
  useEffect(() => { if (signsIn !== null) remember(signsIn); }, [signsIn]);
  const service = signsIn ?? signInServer;
  // Whoever signs in has chat at once, as their account comes with it, unless GitHub has to say who they are first.
  // The server says whose account it is, which decides this, only after it let this Mac in.
  const letIn = arriving !== null && status?.state === 'connected';
  const arrived = letIn && status.account !== undefined;
  useEffect(() => {
    if (!arrived) return;
    const chats = arriving.signsIn && status.hasChat !== false && status.account?.connectsGitHub !== true && status.chat !== true;
    void (chats ? run(() => bridge.turnChat(true)) : Promise.resolve()).then(() => setArriving(null));
  }, [arrived]); // eslint-disable-line react-hooks/exhaustive-deps -- once for each join, not at each reading of the status
  const on = status && signedOut(status, service) === null ? status : null;
  // Where a link says to sign in is where Sign in goes from now on, in place of a server this Mac is out of.
  const link = invite === null ? null : parseSignIn(invite);
  const linked = status === undefined || on !== null ? null : link;
  useEffect(() => {
    if (linked === null) return;
    setSignInServer(linked);
    if (status !== null) void act.leave();
  }, [linked]); // eslint-disable-line react-hooks/exhaustive-deps -- once for each link, not at each reading of the status
  // A sign-in's link opened again, after it did its work, or one to the server this Mac is on.
  const spent = invite !== null && on !== null && (link === null ? on.host === service && parseAddress(invite)?.host === service : link === on.host);
  useEffect(() => { if (spent) setInvite(null); }, [spent]);
  const unread = status === undefined ? readError : null;
  const error = actionError ?? (status === undefined ? null : readError) ?? (invite === null || on === null || spent ? null
    : `${client ? 'This computer' : 'This Mac'} is on ${on.host === service ? serverName(on.host, ours) : addressText(on)} already. To ${
      link === null ? 'join with the invite' : `sign in to ${serverName(link, ours)}`}, ${on.host === service ? 'sign out' : 'remove it'} first.`);
  // Takes a moment, as opposed to a server that can't be reached.
  const connecting = letIn || status?.state === 'connecting' && status.nextTryAt === undefined && !retrying;
  return { status, now, name, busy, retrying, connecting, act, error, unread, read, invite: on === null ? invite : null, usedInvite, signInServer: service };
}

/** In place of what a page says of the server until this Mac was asked: that it takes a moment, or why it could not be told. */
export function ServerUnread({ server: { unread, read }, line, children }: {
  server: Pick<ReturnType<typeof useRemoteServer>, 'unread' | 'read'>; /** Beside other parts of a page. */ line?: boolean; /** Quieter ways on. */ children?: ReactNode;
}) {
  return unread === null ? <Loading className="px-0">Loading your account…</Loading>
    : <Failure title="Couldn’t load your account" why={unread} line={line} onRetry={read}>{children}</Failure>;
}

export default function RemoteServerSettings() {
  const { service, client = false } = useRemoteHost();
  const server = useRemoteServer();
  const { status, now, name, busy, retrying, act, error, invite, usedInvite, signInServer } = server;
  return <div className="setw-page remote-page">
    <h1>{pageName(client ? null : service)}</h1>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {status === undefined ? <ServerUnread server={server} />
      : <RemoteServerContents status={status} now={now} macName={name} busy={busy} error={error} retrying={retrying} act={act} invite={invite} usedInvite={usedInvite}
        signInServer={signInServer} />}
  </div>;
}
