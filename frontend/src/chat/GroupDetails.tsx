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
import { useState } from 'react';
import { Copy, Ellipsis, ExternalLink, Link, MessageSquare, Shield, ShieldOff, UserMinus, UserPlus, X } from 'lucide-react';
import { MOST_PEOPLE, type ChatGroup, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { plural, shortDate } from '@shifting/ui/displayText';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { Segmented } from '../settings/primitives';
import { RowMenu, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { AddPeople } from './ChatDialogs';
import { useChat, useChatAct } from './chatStore';
import { chatRoute, groupLink } from './model';
import { openProfile } from './PersonCard';
import { AskedDialog, type Asked } from './Talk';

/** Who is in a group, and what an admin does about it: add and remove people, name admins, and give out a link. */
export default function GroupDetails({ group, you, admin, onClose }: { group: ChatGroup; you: number; admin: boolean; onClose: () => void }) {
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const [adding, setAdding] = useState(false);
  const { act, error } = useChatAct();
  const oneAdmin = group.people.filter(each => each.admin).length === 1;
  const menuOf = (github: RemoteGitHubUser, isAdmin: boolean): RowMenuItem[] => [
    ...(github.id === you ? [] : [{ label: 'Message', icon: <MessageSquare aria-hidden="true" />, run: () => { window.location.hash = chatRoute(github); } }]),
    { label: 'Open GitHub profile', icon: <ExternalLink aria-hidden="true" />, run: () => openProfile(github.login) },
    ...(!admin ? [] : [
      { label: isAdmin ? 'Stop being an admin' : 'Make admin', icon: isAdmin ? <ShieldOff aria-hidden="true" /> : <Shield aria-hidden="true" />,
        ...(isAdmin && oneAdmin ? { disabled: 'A group always has an admin' } : {}), run: () => void act({ kind: 'admin', group: group.id, githubID: github.id, on: !isAdmin }) },
      ...(github.id === you ? [] : ['separator', { label: 'Remove from group', icon: <UserMinus aria-hidden="true" />, destructive: true, run: () => setAsked({ title: `Remove ${github.login} from ${group.name}?`,
        body: 'Their messages stay. The group’s link stops working, so they can’t come back with it.', confirm: 'Remove', action: { kind: 'removePerson', group: group.id, githubID: github.id } }) }] satisfies RowMenuItem[]),
    ] satisfies RowMenuItem[]),
  ];
  return <aside className="chat-side chat-beside" aria-label="Group details">
    <header className="chat-beside__head">
      <div className="chat-two"><h2>Group details</h2></div>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Close details" title="Close details" onClick={onClose}><X size={16} aria-hidden="true" /></Button>
    </header>
    <div className="chat-beside__body">
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {admin && <GroupLink group={group} act={act} />}
      <section className="chat-links__group">
        <div className="chat-title"><h2>People <span className="chat-muted">{group.people.length}</span></h2>
          {admin && group.people.length < MOST_PEOPLE && <Button type="button" variant="outline" size="sm" onClick={() => setAdding(true)}><UserPlus size={14} aria-hidden="true" />Add people</Button>}</div>
        {group.people.map(({ github, admin: isAdmin }) => <div key={github.id} className="chat-member">
          <Avatar login={github.login} size={24} />
          <span className="chat-cut">{github.login}</span>
          <span className="chat-muted chat-small">{[github.id === you ? 'You' : null, isAdmin ? 'Admin' : null].filter(word => word !== null).join(' · ')}</span>
          <Button type="button" variant="ghost" size="icon-sm" aria-label={`More about ${github.login}`} title="More" aria-haspopup="menu"
            onClick={event => setMenu(menu === null ? { label: github.login, items: menuOf(github, isAdmin), anchor: event.currentTarget } : null)}><Ellipsis size={16} aria-hidden="true" /></Button>
        </div>)}
      </section>
    </div>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
    {adding && <AddPeople group={group} onClose={() => setAdding(false)} />}
  </aside>;
}

const DAYS = [{ value: '1', label: '1 day' }, { value: '7', label: '7 days' }, { value: '30', label: '30 days' }] as const;
const USES = [{ value: 'one', label: 'One person' }, { value: 'many', label: 'Anyone who has it' }] as const;

/** The group's one link. The server keeps only its hash, so whoever made it copies it on the Mac they made it on. */
function GroupLink({ group, act }: { group: ChatGroup; act: ReturnType<typeof useChatAct>['act'] }) {
  // ponytail: a link made since on another of your devices leaves this one's old one here to copy.
  const linked = useChat(state => state.linked);
  const [days, setDays] = useState<typeof DAYS[number]['value']>('7');
  const [uses, setUses] = useState<typeof USES[number]['value']>('many');
  const [copied, setCopied] = useState(false);
  const { link } = group;
  const code = link !== undefined && linked?.group === group.id ? linked.code : null;
  const copy = (text: string) => void navigator.clipboard.writeText(text).then(() => setCopied(true), () => undefined);
  if (link === undefined) return <section className="chat-links__group">
    <h2>Link to join</h2>
    <div className="chat-link-form">
      <Segmented label="How long it works" value={days} options={[...DAYS]} onChange={setDays} />
      <Segmented label="How many can join" value={uses} options={[...USES]} onChange={setUses} />
      <Button type="button" variant="outline" size="sm" onClick={() => { setCopied(false); void act({ kind: 'link', group: group.id, days: Number(days), ...(uses === 'one' ? { uses: 1 } : {}) }); }}><Link size={14} aria-hidden="true" />Make a link</Button>
    </div>
  </section>;
  return <section className="chat-links__group">
    <h2>Link to join</h2>
    <div className="chat-link-form">
      <span className="chat-muted chat-small">{[`Works until ${shortDate(link.expiresAt)}`, link.uses === undefined ? null : `${plural(link.uses, 'more person', 'more people')}`, `made by ${link.from.login}`].filter(part => part !== null).join(' · ')}</span>
      {code === null && <span className="chat-muted chat-small">Only the Mac it was made on can copy it. Stop it to make another.</span>}
      <div className="chat-request__actions">
        {code !== null && <Button type="button" variant="outline" size="sm" onClick={() => copy(groupLink(code))}><Copy size={14} aria-hidden="true" />{copied ? 'Copied' : 'Copy link'}</Button>}
        <Button type="button" variant="ghost" size="sm" onClick={() => void act({ kind: 'unlink', group: group.id })}>Stop link</Button>
      </div>
    </div>
  </section>;
}
