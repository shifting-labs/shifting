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
import { useState, type ReactNode } from 'react';
import { Ban, ChevronRight, ExternalLink, Flag, UserPlus, Users } from 'lucide-react';
import type { ChatJudged, ChatReport } from '@shifting/remote/contracts';
import { plural, shortDate } from '@shifting/ui/displayText';
import { ago } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { useChat, useChatAct } from './chatStore';
import { BackToChats } from './DirectChat';
import { dayLabel, listTime, topicShort } from './model';
import { openProfile, PersonCard } from './PersonCard';
import { REASONS } from './Report';
import { AskedDialog, type Asked } from './Talk';

/** Where what's reported was, as far as an admin may know. */
function placeOf({ subject, where, by }: ChatReport): string | null {
  if (where !== undefined) return `${where.group}, ${topicShort(where.topic)}`;
  return subject === 'person' ? null : `a ${subject === 'request' ? 'friend request' : 'message'} to ${by[0].github.login}`;
}

const DID = { delete: 'deleted the message', suspend: 'suspended them', dismiss: 'dismissed it' };

/** "today", "yesterday", "on Monday" or "on Dec 19". */
function day(at: number, now: number): string {
  const label = dayLabel(at, now);
  return label === 'Today' || label === 'Yesterday' ? label.toLowerCase() : `on ${label}`;
}

/** What people here reported, for the server's admins: what waits for them, and what they decided. The one picked shows beside it. */
export default function Reports() {
  const people = useChat(state => state.people);
  const you = useChat(state => Object.values(state.conversations)[0]?.members[0]?.github.id);
  const { act, error } = useChatAct();
  const [picked, setPicked] = useState<string | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const { waiting, done } = people?.reports ?? { waiting: [], done: [] };
  const chosen = waiting.find(report => report.id === picked) ?? waiting[0];
  const now = Date.now();
  const canSuspend = ({ about, suspended }: ChatReport | ChatJudged) => !suspended && people?.admins?.includes(about.id) !== true;
  const suspend = ({ id, about }: ChatReport | ChatJudged) => <Button type="button" variant="outline" size="sm" onClick={() => setAsked({ title: `Suspend ${about.login}?`, confirm: 'Suspend account',
    body: 'They’re signed out everywhere until you let them back in. What they wrote stays.', action: { kind: 'judge', report: id, verdict: 'suspend' } })}>Suspend account</Button>;

  return <>
    <section className="chat-requests" aria-label="Reports">
      <div className="chat-reports__head"><div className="chat-title"><BackToChats /><h1>Reports</h1></div><span className="chat-muted">You see only the message and the 5 before it.</span></div>
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {waiting.length === 0 && <p className="chat-muted">No report is waiting.</p>}
      {waiting.length > 0 && <div className="chat-group">
        <h2>Waiting <span className="chat-muted">{waiting.length}</span></h2>
        {waiting.map(report => <article key={report.id} className="chat-request" data-picked={report === chosen ? '' : undefined}>
          <button type="button" className="chat-request__who" aria-pressed={report === chosen} onClick={() => setPicked(report.id)}>
            <Avatar login={report.about.login} size={32} />
            <span className="chat-two"><span>{report.about.login}</span><span className="chat-muted chat-small">
              {[[...new Set(report.by.map(each => REASONS[each.reason]))].join(', '), placeOf(report), ago(report.by[0].at)].filter(part => part !== null).join(' · ')}</span></span>
          </button>
          <Said report={report} now={now} />
          <div className="chat-reports__by">
            {report.by.map(({ github, note }) => <span key={github.id}>Reported by {github.login}{note !== undefined && `: “${note}”`}</span>)}
            {report.subject === 'deleted' && <span>The message is deleted already.</span>}
          </div>
          <div className="chat-request__actions">
            {report.subject === 'message' && <Button type="button" variant="outline" size="sm" onClick={() => setAsked({ title: `Delete this message from ${report.about.login}?`, body: 'It goes for everyone.', confirm: 'Delete',
              action: { kind: 'judge', report: report.id, verdict: 'delete' } })}>Delete message</Button>}
            {canSuspend(report) && suspend(report)}
            <Button type="button" variant="ghost" size="sm" onClick={() => void act({ kind: 'judge', report: report.id, verdict: 'dismiss' })}>Dismiss</Button>
          </div>
        </article>)}
      </div>}
      {done.length > 0 && <div className="chat-group chat-reports__done">
        <h2>Done</h2>
        {done.map((report, index) => <div key={report.id} className="chat-server">
          <Avatar login={report.about.login} size={24} />
          <span className="chat-two"><span>{report.about.login} <span className="chat-muted">· {report.by.id === you ? 'you' : report.by.login} {DID[report.verdict]} {day(report.at, now)}</span></span></span>
          {/* The newest about someone says what can still be done about them. */}
          {done.findIndex(each => each.about.id === report.about.id) !== index ? null
            : report.suspended ? <Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'judge', report: report.id, verdict: 'letIn' })}>Let back in</Button>
              : report.verdict === 'delete' && canSuspend(report) && suspend(report)}
        </div>)}
      </div>}
    </section>
    {chosen !== undefined && <aside className="chat-side" aria-label={chosen.about.login}>
      <PersonCard login={chosen.about.login}>
        <OnThisServer report={chosen} before={done.filter(each => each.about.id === chosen.about.id)} now={now} />
        <Button type="button" variant="outline" size="sm" onClick={() => openProfile(chosen.about.login)}><ExternalLink size={14} aria-hidden="true" />Open GitHub profile</Button>
      </PersonCard>
    </aside>}
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
  </>;
}

/** The words reported, as they were written, and what came before them. */
function Said({ report: { said }, now }: { report: ChatReport; now: number }) {
  if (said.length === 0) return null;
  if (said.length === 1) return <p className="chat-note">{said[0].text}</p>;
  const row = ({ from, text, sentAt }: ChatReport['said'][number], index: number) => <div key={index} className="chat-hit" aria-current={index === said.length - 1 || undefined}>
    <Avatar login={from.login} size={24} />
    <span className="chat-two"><span className="chat-hit__head"><span className="chat-cut">{from.login}</span><time className="chat-muted chat-small" dateTime={new Date(sentAt).toISOString()}>{listTime(sentAt, now)}</time></span>
      <span className="chat-reports__words">{text}</span></span>
  </div>;
  return <div className="chat-reports__said">
    <details open><summary><ChevronRight size={16} aria-hidden="true" />{plural(said.length - 1, 'message')} before it</summary>{said.slice(0, -1).map(row)}</details>
    {row(said[said.length - 1], said.length - 1)}
  </div>;
}

function OnThisServer({ report: { joinedAt, groups, suspended }, before, now }: { report: ChatReport; before: ChatJudged[]; now: number }) {
  const fact = (icon: ReactNode, words: string, under?: string) => <div>{icon}<span className="chat-two"><span>{words}</span>{under !== undefined && <span className="chat-muted chat-small">{under}</span>}</span></div>;
  return <div className="chat-reports__facts">
    <h2>On this server</h2>
    {fact(<UserPlus size={16} aria-hidden="true" />, `Joined ${shortDate(joinedAt, new Date(joinedAt).getFullYear() !== new Date(now).getFullYear())}`)}
    {fact(<Users size={16} aria-hidden="true" />, groups === 0 ? 'In no groups' : `In ${plural(groups, 'group')}`)}
    {suspended && fact(<Ban size={16} aria-hidden="true" />, 'Suspended')}
    {before.length > 0 && fact(<Flag size={16} aria-hidden="true" />, `Reported ${before.length === 1 ? 'once' : `${before.length} times`} before`,
      `An admin ${before[0].verdict === 'delete' ? 'deleted that message' : DID[before[0].verdict]} ${day(before[0].at, now)}`)}
  </div>;
}
