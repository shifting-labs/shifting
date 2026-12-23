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
import { useEffect, useState, type ReactNode } from 'react';
import { ArrowUpRight, Bell, BellRing, Bot, Check, ChevronDown, ChevronUp, CircleCheck, CircleDashed, CircleDot, CodeXml, MessageCircleQuestion, Sparkle, Undo2 } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { WrongDecision } from '../agents/AgentConversation';
import { IconButton } from '../cards/Card';
import { useAsk } from '../home/askInCard';
import { Fold } from '../home/Folds';
import { useFold } from '../home/foldState';
import { EventBody, PullParts, RequestLine, usePatchedActivity } from '../home/PullActivity';
import { pullEvents, readStoredPull, type StoredPull } from '../home/pullTimeline';
import { routeOf } from '../home/storedThreads';
import { stepTime } from '../home/today';
import { openTarget } from '../home/TodayList';
import { Mark, PullMark } from '../home/WorkRows';
import type { WorkPr } from '../home/work';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { repoShort } from '../reviews/model';
import { settingsRoute } from '../settings/routes';
import type { AgendaTargetDto, AssistantDidDto, AssistantQuietDto, AssistantWeekDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import '../css/my-work.css';
import '../css/reviews.css';
import '../css/assistant-line.css';
import { openAssistant } from './model';

const DAY = 24 * 60 * 60_000;
/** How many rows of the days before show until the rest is asked for. */
const EARLIER = 3;

/** The last day's part of the week, and the days before it. */
export function splitWeek({ did, quiet }: AssistantWeekDto, now: number): { day: AssistantWeekDto; earlier: AssistantWeekDto } {
  const fresh = ({ at }: { at: string }) => now - Date.parse(at) < DAY;
  const older = (row: { at: string }) => !fresh(row);
  return { day: { did: did.filter(fresh), quiet: quiet.filter(fresh) }, earlier: { did: did.filter(older), quiet: quiet.filter(older) } };
}

/** A wait in minutes, or hours and minutes. */
export const minutesText = (seconds: number): string => seconds < 60 ? 'under a minute' : seconds < 3600 ? `${Math.round(seconds / 60)} min`
  : `${Math.floor(seconds / 3600)} h ${Math.round((seconds % 3600) / 60)} min`;

/** "repo #12" for "owner/repo#12"; a repository alone, or a ticket's key, has no number. */
const where = (key: string): string => repoShort(key).replace('#', ' #');

/** What the next one of these comes to the user as, once its rule only watches. */
const NEXT: Record<string, string> = {
  'builtin-hand-off-chores': 'The next failed check or conflict comes to you, with Fix on its card.',
  'builtin-merge-when-ready': 'The next pull request that is ready comes to you, with Merge on its card.',
};

/** Names and what is said of each, in two columns. */
function Lines({ of }: { of: readonly { name: string; text: string }[] }) {
  return <dl className="handled__lines">{of.map(({ name, text }, index) => <div key={index}><dt>{name}</dt><dd>{text}</dd></div>)}</dl>;
}

/** One row: what it was about and where, then why; a click opens it to what happened. The bell has its own place, so it never opens the row. */
function Row({ icon, title, place, why, at, now, bell, open, onOpen, children }: {
  icon: ReactNode; title: string; place: string; why: string; at: string; now: number; bell?: ReactNode; open: boolean; onOpen: (open: boolean) => void; children: ReactNode;
}) {
  const Chevron = open ? ChevronUp : ChevronDown;
  return (
    <div role="listitem" className={`handled__item${open ? ' is-open' : ''}`}>
      <div className="handled__row">
        <button type="button" className="handled__hit" title={title} aria-label={`${title}. ${why}`} aria-expanded={open} onClick={() => onOpen(!open)} />
        <span className="handled__icon">{icon}</span>
        <span className="handled__title"><span>{title}</span> <small>{place}</small></span>
        <span className="handled__bell">{bell}</span>
        <time dateTime={at} title={new Date(at).toLocaleString()}>{relativeTime(at, { now, suffix: false })}</time>
        <Chevron size={14} aria-hidden="true" />
        <span className="handled__why">{why}</span>
      </div>
      {open && <div className="handled__more">{children}</div>}
    </div>
  );
}

/** What a row can do: its own button, the way to the item, and asking the Assistant about it. */
function Acts({ about, said, children, end, error }: {
  about: { title: string; key: string; target: AgendaTargetDto | null };
  /** What the Assistant made of it, as the words that go with a question say it. */
  said: string;
  children: ReactNode; end?: ReactNode; error: string | null;
}) {
  const { title, key, target } = about;
  const kind = target?.kind === 'PULL' ? 'pull' : target === null || target.kind === 'TASK' ? 'task' : 'issue';
  return <>
    <div className="handled__acts">
      {children}
      {target !== null && <Button variant="ghost" size="sm" type="button" onClick={() => openTarget(target)}>
        {target.kind === 'TASK' ? 'Open task' : target.number === null ? 'Open' : `Open #${target.number}`}<ArrowUpRight size={14} aria-hidden="true" /></Button>}
      <span className="upfront__spacer" />
      {end}
      <IconButton label="Ask about this" onClick={() => openAssistant({ about: { kind, name: title, detail: where(key),
        words: `About ${kind === 'task' ? 'the task ' : ''}“${title}” (${key}), ${said}: ` } })}><MessageCircleQuestion size={16} aria-hidden="true" /></IconButton>
    </div>
    {error !== null && <p className="handled__error" role="alert">{error}</p>}
  </>;
}

/** What is so once the user clicked, in place of the button they clicked. */
function Said({ icon, more, children }: { icon: ReactNode; more?: string; children: ReactNode }) {
  return <p className="handled__said" role="status">{icon}<span>{children}{more !== undefined && <small> {more}</small>}</span></p>;
}

const UndoButton = ({ disabled, onClick }: { disabled: boolean; onClick: () => void }) =>
  <Button variant="outline" size="sm" type="button" disabled={disabled} onClick={onClick}><Undo2 size={14} aria-hidden="true" />Undo</Button>;

/** One thing the Assistant did: what it was about, what it did and what came of it, and, for what it may still do alone, a way to be asked instead. */
function DidRow({ row, now }: { row: AssistantDidDto; now: number }) {
  const [open, setOpen] = useState(false);
  const { busy, error, run } = useAsyncAction();
  // The rule the user took back here, at the version its Undo turns on again.
  const [stopped, setStopped] = useState<{ id: string; version: number } | null>(null);
  const { acts } = row;
  const stop = (id: string) => void run(async () => {
    const rule = (await window.bridge.setAgentRuleLevel(id, 'WATCH')).find(each => each.id === id);
    if (rule === undefined) throw new Error('That rule is gone.');
    setStopped({ id, version: rule.version });
  });
  return (
    <Row icon={<Sparkle size={16} className="handled__mark" aria-hidden="true" />} title={row.title} place={where(row.key)} why={row.why} at={row.at} now={now} open={open || error !== null} onOpen={setOpen}>
      <Lines of={row.steps.map(({ at, text }) => ({ name: stepTime(at, now), text }))} />
      {row.waitRemovedSeconds !== null && <p className="handled__note">You usually take {minutesText(row.waitRemovedSeconds)} to answer these yourself.</p>}
      {stopped !== null && <Said icon={<Check size={16} aria-hidden="true" />} more={`${row.rule} is back on Watch.`}>{NEXT[stopped.id] ?? 'The next one comes to you.'}</Said>}
      <Acts about={row} said="which you handled for me" error={error}
        end={stopped === null && <a className="handled__rule" href={settingsRoute('rules')} title="The rule it acted on">{row.rule} · {row.level}</a>}>
        {stopped !== null ? <UndoButton disabled={busy} onClick={() => void run(async () => { await window.bridge.activateAgentRule(stopped.id, stopped.version); setStopped(null); })} />
          : acts !== null && <Button variant="outline" size="sm" type="button" disabled={busy} title="It stops doing this by itself" onClick={() => stop(acts)}>Ask me next time</Button>}
        {row.decided && (row.wrong ? <span className="handled__note">Marked wrong</span> : <WrongDecision target={{ approvalId: row.id }} />)}
      </Acts>
    </Row>
  );
}

/** What someone last did on a pull request by the time it was read, as its page draws it; without that, what the Assistant read. */
function PullWords({ row }: { row: AssistantQuietDto }) {
  const { target, at, what } = row;
  const viewer = useAsk().viewer?.login;
  const [stored, setStored] = useState<StoredPull | null>(null);
  useEffect(() => {
    let live = true;
    void readStoredPull(target).then(read => { if (live) setStored(read); });
    return () => { live = false; };
  }, [target]);
  const [activity, onUpdate] = usePatchedActivity(stored?.activity ?? NO_ACTIVITY);
  if (stored === null) return null;
  const { pull } = stored;
  const event = pull === null ? undefined : pullEvents({ pull, activity }).findLast(each => each.kind !== 'opened' && Date.parse(each.at) <= Date.parse(at));
  if (pull === null || event === undefined) return <p>{what}</p>;
  const drawing = { event, pull, viewer, webBaseUrl: undefined, onUpdate };
  return <PullParts target={target}><RequestLine {...drawing} /><EventBody {...drawing} /></PullParts>;
}

const NO_ACTIVITY: StoredPull['activity'] = [];

/** One thing that needed nothing from the user, and why. Its bell asks to be told the next time: a task's each finish, a pull request's new activity. */
function QuietRow({ row, now }: { row: AssistantQuietDto; now: number }) {
  const { kind, repo, number, id, workspaceId, accountId } = row.target;
  const route = routeOf(workspaceId ?? undefined, accountId ?? undefined);
  const pull = useStoredPullRequest(repo ?? '', kind === 'PULL' ? number : null, workspaceId ?? undefined, accountId ?? undefined);
  const [open, setOpen] = useState(false);
  const { busy, error, run } = useAsyncAction();
  const [changed, setChanged] = useState<boolean | null>(null);
  const told = changed ?? (kind === 'TASK' ? row.told : pull?.monitoredAt != null);
  const tell = kind === 'TASK' && id !== null ? (next: boolean) => window.bridge.tellTask(id, next)
    // Nothing more happens on a merged pull request that the user could be told.
    : kind === 'PULL' && pull !== null && pull.state !== 'merged' ? async (next: boolean) => {
      await window.bridge.setPrMonitored(pull.id, next, route);
      window.dispatchEvent(new CustomEvent('shifting:pr-monitor-changed'));
    } : null;
  const change = (next: boolean) => {
    if (tell === null) return;
    // The row opens on what the click did, with its Undo.
    if (next) setOpen(true);
    void run(async () => { await tell(next); setChanged(next); });
  };
  return (
    <Row title={row.title} place={where(row.key)} why={row.why} at={row.at} now={now} open={open || error !== null} onOpen={setOpen}
      icon={kind === 'ISSUE' ? <Mark icon={CircleDot} tone={row.state?.toLowerCase() === 'closed' ? 'merged' : 'open'} label="Issue" />
        : row.state === null ? <Mark icon={CodeXml} tone="quiet" label="Task" /> : <PullMark state={row.state as WorkPr['state']} />}
      bell={tell !== null && <IconButton label={told ? 'You will be told' : 'Tell me next time'} title={told ? 'You will be told. Click to stop' : 'Tell me next time'} tone={told ? 'active' : undefined}
        disabled={busy} onClick={() => change(!told)}>{told ? <BellRing size={16} aria-hidden="true" /> : <Bell size={16} aria-hidden="true" />}</IconButton>}>
      {kind === 'PULL' ? <PullWords row={row} /> : row.what !== row.why && <p>{row.what}</p>}
      {row.checked.length + row.notChecked.length > 0 && <ul className="handled__checks">
        {row.checked.map(line => <li key={line}><CircleCheck size={14} className="is-good" role="img" aria-label="Checked" />{line}</li>)}
        {row.notChecked.map(line => <li key={line}><CircleDashed size={14} role="img" aria-label="Not checked" />{line}</li>)}
      </ul>}
      {told && tell !== null && <Said icon={<BellRing size={16} aria-hidden="true" />} more={kind === 'TASK' ? 'The Assistant also remembers this for similar tasks.' : undefined}>
        {kind === 'TASK' ? 'You will be told each time this task finishes.' : `You will be told about new activity on #${number}.`}</Said>}
      <Acts about={row} said="which you said needs nothing from me" error={error}>
        {tell !== null && (told ? <UndoButton disabled={busy} onClick={() => change(false)} />
          : <Button variant="outline" size="sm" type="button" disabled={busy} onClick={() => change(true)}><Bell size={14} aria-hidden="true" />Tell me next time</Button>)}
      </Acts>
    </Row>
  );
}

/** What only bots wrote, in one row. */
function BotsRow({ rows, now }: { rows: readonly AssistantQuietDto[]; now: number }) {
  const [open, setOpen] = useState(false);
  const lines = rows.map(row => ({ name: where(row.key), text: row.what }));
  const rest = lines.length - 2;
  return (
    <Row icon={<Mark icon={Bot} tone="quiet" />} title={lines.length === 1 ? '1 update by a bot' : `${lines.length} updates by bots`}
      place={`${lines.slice(0, 2).map(line => line.name).join(', ')}${rest > 0 ? ` and ${rest} more` : ''}`} why="Automated reports only." at={rows[0].at} now={now} open={open} onOpen={setOpen}>
      <Lines of={lines} />
    </Row>
  );
}

/** What the Assistant did first, then what needed nothing, each newest first; what only bots wrote shares a row where its newest is. */
function rowsOf({ did, quiet }: AssistantWeekDto, now: number): ReactNode[] {
  const bots = quiet.filter(row => row.bots);
  return [...did.map(row => <DidRow key={`did:${row.id}`} row={row} now={now} />),
    ...quiet.flatMap(row => !row.bots ? [<QuietRow key={row.id} row={row} now={now} />] : row === bots[0] ? [<BotsRow key="bots" rows={bots} now={now} />] : [])];
}

/** The rows of what the Assistant handled in the last day. */
export function AssistantRows({ day, now }: { day: AssistantWeekDto; now: number }) {
  return <div role="list" aria-label="Handled by the Assistant in the last 24 hours">{rowsOf(day, now)}</div>;
}

function Earlier({ week, now }: { week: AssistantWeekDto; now: number }) {
  const [all, setAll] = useState(false);
  const rows = rowsOf(week, now);
  return <div role="list" aria-label="Handled by the Assistant earlier this week">
    {all ? rows : rows.slice(0, EARLIER)}
    {!all && rows.length > EARLIER && <Button variant="ghost" size="sm" type="button" className="handled__rest" onClick={() => setAll(true)}>Show {rows.length - EARLIER} more</Button>}
  </div>;
}

/**
 * Home's one line on what the Assistant handled in the last day: how much it did, how much needed nothing from the user, and the first of
 * them with its reason. It opens in place to a row each, and stays the way it was left; while nothing waits on the user it is open already.
 */
export default function AssistantLine({ day, earlier, now, free }: { day: AssistantWeekDto; earlier: AssistantWeekDto; now: number; /** Nothing waits on the user. */ free: boolean }) {
  const [shown, setShown] = useFold('assistant-line', 'open');
  const [hidden, setHidden] = useFold('assistant-line', 'hidden');
  const [first] = [...day.did, ...day.quiet];
  if (first === undefined) return null;
  const open = free ? !hidden : shown;
  const toggle = () => { if (free) setHidden(open); else setShown(!open); };
  const Chevron = open ? ChevronUp : ChevronDown;
  return (
    <section className={`rv-box handled${open ? '' : ' is-folded'}`} aria-label="What the Assistant handled">
      <div className="mw-home__line rv-line handled__line">
        <span className="handled__from"><Sparkle size={16} className="handled__mark" aria-hidden="true" />Assistant</span>
        {day.did.length > 0 && <span title="What the Assistant did by itself in the last 24 hours"><b>{day.did.length}</b>done for you</span>}
        {day.quiet.length > 0 && <span title="What it read in the last 24 hours and did not tell you, because nothing was asked of you"><b>{day.quiet.length}</b>needed nothing from you</span>}
        {open ? <small>last 24 hours</small>
          : <button type="button" className="rv-line__first" title={first.title} onClick={toggle}><span><b>{first.title}</b>: {first.why}</span></button>}
        <button type="button" className="rv-line__fold" aria-expanded={open} onClick={toggle}>{open ? 'Hide' : 'Show'}<Chevron size={14} aria-hidden="true" /></button>
      </div>
      {open && <>
        <AssistantRows day={day} now={now} />
        <Fold item="assistant-line" name="earlier" label="Earlier this week" count={earlier.did.length + earlier.quiet.length}>{() => <Earlier week={earlier} now={now} />}</Fold>
      </>}
    </section>
  );
}
