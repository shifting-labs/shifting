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
import { Check, Copy, Ellipsis, Link, MessageSquare, Ticket, Trash2, UserCheck } from 'lucide-react';
import { useEffect, useState } from 'react';
import { MOST_CODES, webAddress, type RemoteGitHubUser, type RemoteInviteCode, type RemoteInviteCodes, type RemotePeople } from '../contracts';
import { useRemoteHost, type RemoteRowMenu } from './host';
import { Foot, Outline, Primary, Section, Tile, TileRow, ago, day, icon } from './parts';

const ONCE = 'Each code makes one account, once.';
/** Used codes show by themselves while there are this few. */
const FEW = 10;

type Change = (change: RemoteInviteCodes) => Promise<boolean>;

/**
 * Where a new account takes an invite code: an admin makes some, gives each out as a link, and sees whose account it made. `chatsAs` is
 * the admin's own email once they chat here: whoever comes with a code of theirs is their friend in chat.
 */
export function InviteCodes({ host, codes, chatsAs, now, busy, change }: {
  host: string; codes: NonNullable<RemotePeople['codes']>; chatsAs?: string; now: number; busy: boolean; change: Change;
}) {
  const { Dialog, RowMenu, openChats } = useRemoteHost();
  const [making, setMaking] = useState(false);
  const [deleting, setDeleting] = useState<string | null>(null);
  const [menu, setMenu] = useState<RemoteRowMenu | null>(null);
  const [usedShown, setUsedShown] = useState(codes.used <= FEW);
  const [copied, setCopied] = useState<string | null>(null);
  useEffect(() => {
    if (copied === null) return;
    const timer = setTimeout(() => setCopied(null), 1500);
    return () => clearTimeout(timer);
  }, [copied]);
  const { left, used, newest } = codes;
  const shown = newest.filter(code => usedShown || code.usedBy === undefined);
  const give = ({ code }: RemoteInviteCode, text: string) => void navigator.clipboard.writeText(text).then(() => {
    setCopied(code);
    void change({ action: 'copied', code });
  }, () => undefined);
  const more = (code: RemoteInviteCode, anchor: HTMLElement) => setMenu(menu === null ? { label: code.code, anchor, items: [
    { label: 'Copy code', icon: <Copy aria-hidden="true" />, run: () => give(code, code.code) },
    // One somebody has stops working for them, so that asks first.
    { label: 'Delete code', icon: <Trash2 aria-hidden="true" />, destructive: true,
      run: () => { if (code.copiedAt === undefined) void change({ action: 'delete', code: code.code }); else setDeleting(code.code); } },
  ] } : null);
  const none = left + used === 0;
  const mine = ({ madeBy }: RemoteInviteCode) => chatsAs !== undefined && madeBy === chatsAs;
  const Make = none ? Primary : Outline;
  return <>
    <Section>Invite codes</Section>
    <SettingsCard footer={<Foot>
      <span>{ONCE}{newest.some(mine) ? ' Whoever uses it is your friend in Chat.' : ''}{none ? '' : ` ${left === 0 ? 'None' : left} left${used === 0 ? '' : `, ${used} used`}.`}</span>
      {used > 0 && <Outline onClick={() => setUsedShown(!usedShown)}>{usedShown ? 'Hide used' : 'Show used'}</Outline>}
      <Make disabled={busy} onClick={() => setMaking(true)}>Make codes</Make>
    </Foot>}>
      {shown.length === 0 && <TileRow tile={<Tile><Ticket {...icon} /></Tile>} title={none ? 'No codes yet' : 'No codes left'}
        sub={`Make some${none ? ' now' : ''} and give them to friends whenever you like.`} />}
      {shown.map(code => code.usedBy === undefined
        ? <TileRow key={code.code} tile={<Tile><Ticket {...icon} /></Tile>} title={<span className="remote-invite-code">{code.code}</span>}
          sub={code.copiedAt === undefined ? 'Nobody has it yet' : `Copied ${ago(code.copiedAt, now)} · not used yet`}>
          <Outline label={copied === code.code ? undefined : `Copy link for ${code.code}`} onClick={() => give(code, `${webAddress(host)}/invite/${code.code}`)}>
            {copied === code.code ? <><Check size={14} aria-hidden="true" />Copied</> : <><Link size={14} aria-hidden="true" />Copy link</>}
          </Outline>
          <Button variant="ghost" size="icon-sm" type="button" aria-label={`More for ${code.code}`} aria-haspopup="menu" aria-expanded={menu?.label === code.code}
            onClick={event => more(code, event.currentTarget)}><Ellipsis /></Button>
        </TileRow>
        : <TileRow key={code.code} tile={<Tile tone="good"><UserCheck {...icon} /></Tile>} title={<span className="remote-invite-code">{code.code}</span>}
          sub={`Used by ${code.usedBy}${code.usedAt === undefined ? '' : ` · ${day(code.usedAt)}`}${mine(code) && code.friend === undefined ? ' · chat isn’t on yet' : ''}`}>
          {mine(code) && code.friend !== undefined ? <OpenChat friend={code.friend} open={openChats} /> : undefined}
        </TileRow>)}
    </SettingsCard>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    {making && <MakeCodes busy={busy} onClose={() => setMaking(false)} onMake={count => void change({ action: 'make', count }).then(() => setMaking(false))} />}
    {deleting !== null && <Dialog title="Delete this code?" confirmLabel="Delete code" danger confirmDisabled={busy} onCancel={() => setDeleting(null)}
      onConfirm={() => void change({ action: 'delete', code: deleting }).then(() => setDeleting(null))}>
      <p className="remote-text">Whoever you gave <span className="remote-invite-code">{deleting}</span> can’t make an account with it any more.</p>
    </Dialog>}
  </>;
}

function OpenChat({ friend, open }: { friend: RemoteGitHubUser; open: (githubID: number) => void }) {
  return <Outline label={`Open chat with ${friend.login}`} onClick={() => open(friend.id)}><MessageSquare size={14} aria-hidden="true" />Open chat</Outline>;
}

function MakeCodes({ busy, onMake, onClose }: { busy: boolean; onMake: (count: number) => void; onClose: () => void }) {
  const { Dialog } = useRemoteHost();
  const [typed, setTyped] = useState('3');
  const count = Number(typed);
  const fits = Number.isInteger(count) && count >= 1 && count <= MOST_CODES;
  return <Dialog title="Make invite codes" confirmLabel={!fits ? 'Make codes' : count === 1 ? 'Make 1 code' : `Make ${count} codes`} confirmDisabled={busy || !fits}
    onCancel={onClose} onConfirm={() => onMake(count)}>
    <p className="remote-text">{ONCE} A code works until someone uses it or you delete it.</p>
    <div className="remote-many">
      <label htmlFor="remote-many">How many</label>
      <input id="remote-many" type="number" min={1} max={MOST_CODES} value={typed} aria-describedby="remote-many-most" aria-invalid={!fits}
        onChange={event => setTyped(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && fits && !busy) onMake(count); }} />
      <span id="remote-many-most" className="remote-quiet">{MOST_CODES} at most</span>
    </div>
  </Dialog>;
}
