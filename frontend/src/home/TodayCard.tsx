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
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { AlarmClock, ArrowUpRight, BookOpen, CalendarDays, Check, ChevronDown, CircleMinus, FlaskConical, Loader, LockOpen, Map as MapIcon, Sparkle, SlidersHorizontal, Sun, Users, type LucideIcon } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import { HoldStatus, StatePill } from '../assistant/Cards';
import { RuleSource } from '../cards/RuleSource';
import type { RunningTask } from '../agents/runningTaskModel';
import { useSeeded } from '../dataCache';
import MarkdownBody from '../pulls/MarkdownBody';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, AreaOfferDto, PickGainDto, PickReadDto, PlanDto, PlanGroupDto, RecapDto } from '../types';
import { AimDialog, FirstAims, MakeAim } from './Aims';
import { useAsk, useCardAsk, type CardAsk } from './askInCard';
import { cardAgents } from './cardAgents';
import { useFold } from './foldState';
import { Fold, Folds } from './Folds';
import { undoSeconds, type Held, type HoldWords, type Holding, type useHolds } from './hold';
import { CardHead, FailTile, type CardKind } from './HomeCard';
import { TicketFolds } from './KindFacts';
import { MoreMenu } from './MoreMenu';
import { PickNote, pickHistory, reasonTag } from './PickParts';
import { ownNames, sortFiles, useStoredFiles, whereOf } from './pullFiles';
import { PullFolds, TalkFold, describe } from './PullFolds';
import { DayRecap } from './Recaps';
import { ItemFacts, pickRefs, repoKey } from './RefChips';
import { doneText, freeText, pickKey, shortDay } from './today';
import { openTarget, pullTask, usePickStep, workState } from './TodayList';
import { useReloads, type TodayAgenda } from './useTodayAgenda';
import type { WorkItem } from './work';
import '../css/upfront.css';
import '../css/today-card.css';

export const PICK_WORDS: Record<'done' | 'tomorrow' | 'less', HoldWords> = {
  done: { pending: 'Marking done', done: 'Done', icon: Check, tone: 'success' },
  tomorrow: { pending: 'Setting aside', done: 'Tomorrow', icon: AlarmClock, tone: 'muted' },
  less: { pending: 'Fewer like this', done: 'Less like this', icon: CircleMinus, tone: 'muted' },
};

/** What a held action's card shows in place of its buttons. */
const holdingOf = (held: Held | null, now: number, label: string, onUndo: () => void): Holding | undefined =>
  held === null ? undefined : { label, left: undoSeconds(held, now), onUndo };

/**
 * The pick Today shows as its card: the one whose action waits out its hold, else the one the user chose, else the first nothing works on.
 * A pick under way, such as its review, steps behind the next so the card is always something to do; it leads again once the work ends.
 */
export function todayHead(open: AgendaItemDto[], held: (item: AgendaItemDto) => boolean, chosen: string | null,
  busy: (item: AgendaItemDto) => boolean): AgendaItemDto | undefined {
  return open.find(held) ?? open.find(item => item.ref === chosen) ?? open.find(item => !busy(item)) ?? open[0];
}

/**
 * The day's picks still open, and how many the user handled: every one answered, Tomorrow and Less like this too, and every open one an
 * agent runs, since starting it was the user's decision as well.
 */
export function todayProgress(picks: AgendaItemDto[], ran: (key: string) => boolean, busy: (item: AgendaItemDto) => boolean):
  { open: AgendaItemDto[]; handled: number; running: number } {
  const open = picks.filter(item => item.status === 'open' && !ran(`pick:${item.ref}`));
  const running = open.filter(busy).length;
  return { open, handled: picks.length - open.length + running, running };
}

/** A pick's key without its owner, "repo#34", as rows show it; a key with no number stays whole. */
export const pickShort = (item: AgendaItemDto, key: string): string => item.target.repo !== null && item.target.number !== null ? repoKey(item.target.repo, item.target.number) : key;

/** What the composer's About tag says of an item: its number, or its whole key when it has none. */
export const aboutItem = (item: AgendaItemDto, key: string) => item.target.number === null ? key : `#${item.target.number}`;

/** The longer work today's picks belong to, read again whenever the picks are. */
function usePlan(agenda: AgendaDto | null): PlanDto {
  const { value, run, request } = useSeeded<PlanDto>('seed:plan');
  // A failed read keeps the plan on screen, and without one the picks stand alone.
  const load = useCallback(() => run(() => window.bridge.getPlan()).catch(() => false), [run]);
  useReloads(load, request);
  useEffect(() => { if (agenda !== null) void load(); }, [agenda, load]);
  return value ?? NO_PLAN;
}

const NO_PLAN: PlanDto = { groups: [], offers: [], picks: {} };

const TODAY: CardKind = { label: 'Today', icon: Sun };

/**
 * Today as one card: on the left the pick it leads with, why it is here and what it is; on the right the longer work it belongs to, with
 * what is behind and what comes after. A pick keeps its place while its action waits out its hold.
 */
export function Today({ today, picks, tasks, now, hold, undo, heldOf, heldRow, ran, recap, rate, work, date, quiet, onWeek, onDecide, onPlan }: {
  today: TodayAgenda;
  picks: AgendaItemDto[];
  tasks: RunningTask[];
  now: number;
  hold: ReturnType<typeof useHolds>['hold'];
  undo: (key: string) => void;
  heldOf: (key: string) => Held | null;
  /** The pick an action just left, with its Undo. */
  heldRow: ReactNode;
  ran: (key: string) => boolean;
  recap: RecapDto | null;
  rate: (worth: boolean | null) => void;
  work: WorkItem[];
  date: string;
  /** Nothing waits in Decide either. */
  quiet: boolean;
  onWeek: () => void;
  onDecide: () => void;
  /** Opens how picks are chosen. */
  onPlan: () => void;
}) {
  const [headRef, setHeadRef] = useState<string | null>(null);
  const { groups, offers, picks: about } = usePlan(today.agenda);
  // The area whose aim is open; null once the user picks another area first.
  const [aiming, setAiming] = useState<{ area: string | null } | null>(null);
  const busy = (item: AgendaItemDto) => pullTask(tasks, item.target)?.status === 'RUNNING';
  const { open, handled } = todayProgress(picks, ran, busy);
  // A task waiting on the user keeps its pick in front.
  const head = todayHead(open, item => heldOf(`pick:${item.ref}`) !== null, headRef, busy);
  const done = picks.filter(item => item.status === 'done').length;
  const tomorrow = picks.filter(item => item.status === 'tomorrow').length;
  const free = freeText(today.agenda?.calendar ?? null, now);
  const cardHead = (back: ReactNode = null) => (
    <CardHead kind={TODAY} lead={<>
      <span className="home-today__date">{date}</span>
      {picks.length > 0 && <span className="home-today__count">
        <span className="home-today__pips" aria-hidden="true">{picks.map((item, index) => <i key={item.ref} className={index < handled ? 'is-on' : undefined} />)}</span>
        {handled} of {picks.length} {handled === done ? 'done' : 'handled'}
      </span>}
    </>} meta={back ?? <>
      {free !== null && <span className="home-today__free"><CalendarDays size={16} aria-hidden="true" />{free}</span>}
      <Button variant="ghost" size="sm" type="button" aria-haspopup="dialog" aria-label="Aims and picks" title="Aims and picks: set what you aim at, and see how picks are chosen" onClick={onPlan}>
        <SlidersHorizontal size={16} aria-hidden="true" /><span className="home-today__plan">Aims and picks</span>
      </Button>
    </>} />
  );
  const aim = aiming !== null && <AimDialog area={aiming.area} onClose={() => setAiming(null)} />;
  const side = (picks.length > 0 || groups.length > 0) && (
    <Plan groups={groups} offers={offers} onAim={area => setAiming({ area })} picks={picks} head={head} word={item => heldOf(`pick:${item.ref}`)?.pending ?? null} tasks={tasks} ran={ran} onHead={item => setHeadRef(item.ref)} />
  );
  if (head !== undefined) {
    const held = heldOf(`pick:${head.ref}`);
    return <>
      {aim}
      <PickHead key={head.ref} item={head} group={groups.find(group => group.picks.includes(head.ref))} about={about[head.ref]} today={today} hold={hold} cardHead={cardHead} heldRow={heldRow} plan={side}
        holding={holdingOf(held, now, `${held?.pending ?? ''} · ${head.title}`, () => undo(`pick:${head.ref}`))} />
    </>;
  }
  return (
    <article className="home-today" aria-label="Today">
      {aim}
      {cardHead()}
      <div className={`home-today__split${side === false ? ' is-alone' : ''}`}>
        <div className="home-today__pick">
          {heldRow}
          {picks.length === 0 ? (
            <div className="upfront-quiet">
              <span className="upfront-quiet__title">No picks for today</span>
              {quiet ? <Button variant="outline" size="sm" type="button" onClick={onWeek}>See this week</Button>
                : <Button size="sm" type="button" onClick={onDecide}>View pending decisions</Button>}
            </div>
          ) : heldRow === null && <>
            <div className="upfront-caught" role="status">
              <span className="upfront-caught__tile" aria-hidden="true"><Check size={14} /></span>
              <span className="upfront-caught__title">All caught up</span>
              <span className="upfront-caught__facts">{[done > 0 ? `${done} finished` : '', tomorrow > 0 ? `${tomorrow} tomorrow` : ''].filter(Boolean).join(' · ')}</span>
            </div>
            {recap?.day != null && <DayRecap day={recap.day} today={today} work={work} onRate={rate} onOpen={openTarget} stories={recap.stories} />}
          </>}
        </div>
        {side}
      </div>
    </article>
  );
}

const GAINS: Record<PickGainDto['kind'], LucideIcon> = { PLAN: MapIcon, UNBLOCKS: LockOpen, FILES: BookOpen, PERSON: Users };
const NO_NOTES: PickReadDto['notes'] = [];

/** The pick Today leads with: what it is, why it is here, what it changes with its long parts folded, and its buttons. */
function PickHead({ item, group, about, today, hold, holding, cardHead, heldRow, plan }: {
  item: AgendaItemDto;
  /** The longer work it is a piece of. */
  group: PlanGroupDto | undefined;
  about: PlanDto['picks'][string];
  today: TodayAgenda;
  hold: ReturnType<typeof useHolds>['hold'];
  /** The pick's action while it waits out its hold, in place of the buttons. */
  holding?: Holding;
  /** The card's header, with Back while the user asks. */
  cardHead: (back?: ReactNode) => ReactNode;
  heldRow: ReactNode;
  plan: ReactNode;
}) {
  const key = pickKey(item.target, 'global', item.where);
  const step = usePickStep(item, key, openTarget, today.start, today.agenda?.generatedAt);
  // Why it is a step of the plan, once written; before that, what a read that needs the user says, else the rule's own line.
  const read = today.agenda?.reads[item.ref];
  const running = step.rerunning ? 'Its checks are rerunning.' : item.running ?? null;
  const written = about?.written ?? null;
  const why = written?.why ?? read?.why ?? item.why;
  const tag = reasonTag(item, group !== undefined);
  const subject = { verdict: item.title, itemKey: pickShort(item, key), by: [tag.label, item.size === null ? null : `size ${item.size}`, key].filter(Boolean).join(' · '), refs: pickRefs(item, key) };
  const held = (words: HoldWords, run: () => Promise<void>) => hold(`pick:${item.ref}`, words, subject, run);
  const { viewer } = useAsk();
  const ask = useCardAsk({ id: `pick:${item.ref}`, itemRef: item.ref, visible: `pick:${item.ref}`,
    agents: cardAgents(item.ref, item.author != null && item.author.toLowerCase() === viewer?.login.toLowerCase()), about: aboutItem(item, key) });
  const primary = () => {
    if (step.opens) { step.run(); return; }
    // A started review keeps its pick: it waits behind the next one while the review runs, then leads again to open what it found.
    step.begin(run => held({ pending: step.reviews ? 'Starting review' : step.reruns ? 'Rerunning checks' : 'Starting', done: step.reviews ? 'Review started' : step.reruns ? 'Checks rerun' : 'Started',
      icon: step.icon, tone: 'link', returns: step.reviews }, run));
  };
  const state = step.working ? <StatePill text={step.state} spinning /> : running !== null && <span title={running}><StatePill text="Running" tone="accent" spinning /></span>;
  const Step = step.icon;
  return (
    <article className={`home-today${ask.active ? ' is-asking' : ''}`} aria-label="Today">
      {step.dialog}
      {cardHead(ask.active ? ask.back : undefined)}
      <div className="home-today__split">
        <div className="home-today__pick" role="group" aria-label={item.title}>
          {heldRow}
          {step.refusal !== null && <FailTile why={step.refusal} onRetry={primary} />}
          <div className="home-today__top">
            <h2 className="home-today__title"><button type="button" className="pick-open" title={`${key} · Open it here`} onClick={() => openTarget(item.target)}>{item.title}</button></h2>
            <div className="decision-card__facts home-today__facts"><ItemFacts target={item.target} text={key} author={item.author} viewer={viewer?.login} onOpen={() => openTarget(item.target)} /></div>
            {(state !== false || item.note != null) && <div className="home-today__state">{state}{item.note != null && <PickNote note={item.note} />}</div>}
          </div>
          {ask.active ? <div className="home-today__talk">{ask.thread}</div> : <>
            <section>
              <div className="home-today__label">
                <h3>Why this one</h3>{(written !== null || read !== undefined) && <Sparkle size={14} className="home-today__ai" aria-label="Written by AI" role="img" />}
                <RuleSource history={pickHistory(item, read)}><tag.icon size={14} aria-hidden="true" />{tag.label}</RuleSource>
              </div>
              {why !== '' && <p className="home-today__why">{why}</p>}
            </section>
            {about !== undefined && about.gains.length > 0 && <section>
              <div className="home-today__label"><h3>What you gain</h3></div>
              <ul className="home-today__gains">{about.gains.map(gain => {
                const Gain = GAINS[gain.kind];
                return <li key={gain.text}><Gain size={16} aria-hidden="true" />{gain.text}</li>;
              })}</ul>
            </section>}
            <PickWork item={item} intent={written?.what ?? read?.intent ?? null} notes={written?.notes ?? NO_NOTES} talk={ask.talk} />
          </>}
          <footer className="home-today__foot">
            {holding !== undefined ? <HoldStatus {...holding} /> : <>
              <Button size="sm" type="button" disabled={step.starting || step.rerunning} title={step.title} onClick={primary}><Step size={16} aria-hidden="true" />{step.label}</Button>
              <Button variant="ghost" size="sm" type="button" title="Set aside until tomorrow" onClick={() => held(PICK_WORDS.tomorrow, async () => today.mark(item.ref, 'TOMORROW'))}>
                <AlarmClock size={16} aria-hidden="true" />Tomorrow
              </Button>
              <MoreMenu options={[
                { id: 'done', label: 'Done', icon: <Check size={14} aria-hidden="true" />, hint: 'leaves today',
                  run: () => held(PICK_WORDS.done, async () => today.mark(item.ref, 'DONE')) },
                { id: 'less', label: 'Less like this', icon: <CircleMinus size={14} aria-hidden="true" />, hint: 'fewer like it',
                  run: () => held(PICK_WORDS.less, async () => today.mark(item.ref, 'LESS')) },
              ]} />
              <span className="upfront__spacer" />
              {!step.opens && (
                <Button variant="ghost" size="sm" type="button" title={`Open ${key}`} onClick={() => openTarget(item.target)}>
                  Open{item.target.number === null ? '' : ` #${item.target.number}`}<ArrowUpRight size={16} aria-hidden="true" />
                </Button>
              )}
            </>}
          </footer>
        </div>
        {plan}
      </div>
    </article>
  );
}

/** What the pick changes, or what a piece of work asks for, then its long parts. */
function PickWork({ item, intent, notes, talk }: { item: AgendaItemDto; intent: string | null; notes: PickReadDto['notes']; talk: CardAsk['talk'] }) {
  const { target } = item;
  switch (target.kind) {
    case 'PULL': return <PullWork item={item.ref} target={target} intent={intent} notes={notes} talk={talk} />;
    case 'JIRA': return <div className="home-today__work"><TicketFolds item={item.ref} target={target} /><Talk item={item.ref} talk={talk} /></div>;
    case 'ISSUE': return <IssueWork item={item.ref} target={target} talk={talk} />;
    case 'WORK': return <CriteriaWork item={item.ref} target={target} talk={talk} />;
    default: return talk.count === 0 ? null : <div className="home-today__work"><Talk item={item.ref} talk={talk} /></div>;
  }
}

/** The conversation alone, for a pick with no other long part. */
const Talk = ({ item, talk }: { item: string; talk: CardAsk['talk'] }) => talk.count === 0 ? null : <Folds><TalkFold item={item} talk={talk} /></Folds>;

function PullWork({ item, target, intent, notes, talk }: { item: string; target: AgendaTargetDto; intent: string | null; notes: PickReadDto['notes']; talk: CardAsk['talk'] }) {
  const where = whereOf(target);
  // Writing about the change reads its files first, so they are looked up again with the words.
  const files = useStoredFiles(where, intent ?? '');
  const sorted = useMemo(() => {
    const { main, ...rest } = sortFiles(files ?? []);
    const place = (path: string) => { const at = notes.findIndex(note => note.path === path); return at < 0 ? notes.length : at; };
    return { ...rest, main: main.toSorted((left, right) => place(left.filename) - place(right.filename)) };
  }, [files, notes]);
  if (where === null) return null;
  return (
    <section className="home-today__work">
      {(intent !== null || sorted.count > 0) && <div className="home-today__label"><h3>What it changes</h3>{sorted.count > 0 && <span>{plural(sorted.count, 'file')}</span>}</div>}
      {intent !== null && <p>{intent}</p>}
      {sorted.count > 0 && <PickFiles item={item} notes={notes} {...sorted} />}
      <PullFolds item={item} target={target} talk={talk} />
    </section>
  );
}

/** How many changed files show before the rest fold. */
const SHOWN_FILES = 5;

/** The changed files, those with a note first and then the largest change, each by its own name; the tests share the last line. */
function PickFiles({ item, notes, main, tests }: { item: string; notes: PickReadDto['notes'] } & Omit<ReturnType<typeof sortFiles>, 'count'>) {
  const [all, setAll] = useFold(item, 'files:all');
  const names = ownNames(main.map(file => file.filename));
  const said = (paths: string[]) => { const note = notes.find(each => paths.includes(each.path))?.text; return <span className="home-today__note" title={note}>{note}</span>; };
  const size = (additions: number, deletions: number) => <span className="home-today__size">
    {additions > 0 && <span className="is-add">+{additions}</span>}{deletions > 0 && <span className="is-del">−{deletions}</span>}</span>;
  return <>
    <ol className="home-today__files">
      {(all ? main : main.slice(0, SHOWN_FILES)).map((file, index) => (
        <li key={file.filename} title={file.filename}><span className="home-today__no">{index + 1}</span><code>{names(file.filename)}</code>{said([file.filename])}{size(file.additions, file.deletions)}</li>
      ))}
      {tests.length > 0 && <li title={tests.map(file => file.filename).join('\n')}><FlaskConical size={14} aria-hidden="true" /><span>{plural(tests.length, 'test file')}</span>{said(tests.map(file => file.filename))}
        {size(tests.reduce((sum, file) => sum + file.additions, 0), tests.reduce((sum, file) => sum + file.deletions, 0))}</li>}
    </ol>
    {main.length > SHOWN_FILES && <Button variant="ghost" size="sm" type="button" className="home-fold__more" aria-expanded={all} onClick={() => setAll(!all)}>
      {all ? 'Fewer files' : plural(main.length - SHOWN_FILES, 'more file')}
    </Button>}
  </>;
}

/** Reads one stored thing again whenever `read` changes; nothing here reaches a host. */
function useStored<T>(read: () => Promise<T>): T | null {
  const [found, setFound] = useState<{ read: () => Promise<T>; value: T } | null>(null);
  useEffect(() => {
    let current = true;
    // A pick whose words are not kept here shows without them.
    Promise.resolve().then(read).then(value => { if (current) setFound({ read, value }); }, () => {});
    return () => { current = false; };
  }, [read]);
  return found?.read === read ? found.value : null;
}

function IssueWork({ item, target, talk }: { item: string; target: AgendaTargetDto; talk: CardAsk['talk'] }) {
  const { workspaceId, number, repo } = target;
  const issue = useStored(useCallback(async () => workspaceId === null || number === null ? null : await window.bridge.fetchWorkspaceIssue(workspaceId, number), [workspaceId, number]));
  const body = issue?.body.trim() ?? '';
  if (body === '' && talk.count === 0) return null;
  return (
    <div className="home-today__work"><Folds>
      {body !== '' && <Fold item={item} name="description" icon={BookOpen} label="Description" hint={describe(body)}>
        {() => <div className="home-fold__description"><MarkdownBody body={body} repository={repo ?? undefined} /></div>}
      </Fold>}
      <TalkFold item={item} talk={talk} />
    </Folds></div>
  );
}

function CriteriaWork({ item, target, talk }: { item: string; target: AgendaTargetDto; talk: CardAsk['talk'] }) {
  const { workspaceId, id } = target;
  const criteria = useStored(useCallback(async () => workspaceId === null ? ''
    : (await window.bridge.listWorkItems(workspaceId)).find(each => each.id === id)?.acceptanceCriteria.trim() ?? '', [workspaceId, id]));
  if ((criteria ?? '') === '' && talk.count === 0) return null;
  return (
    <section className="home-today__work">
      {criteria !== null && criteria !== '' && <><div className="home-today__label"><h3>What it asks for</h3></div><MarkdownBody body={criteria} /></>}
      <Talk item={item} talk={talk} />
    </section>
  );
}

type PlanState = { groups: PlanGroupDto[]; offers: AreaOfferDto[]; onAim: (area: string | null) => void; picks: AgendaItemDto[]; head: AgendaItemDto | undefined; tasks: RunningTask[];
  /** What a pick's held action is about to do. */
  word: (item: AgendaItemDto) => string | null; ran: (key: string) => boolean; onHead: (item: AgendaItemDto) => void };

/**
 * The longer work beside the pick: each group with how far it is, the last thing finished, today's picks and what comes next, then the picks
 * that belong to none, and what else was finished today.
 */
function Plan({ groups, offers, onAim, ...state }: PlanState) {
  const { picks } = state;
  const placed = new Set(groups.flatMap(group => group.picks));
  const others = picks.filter(item => !placed.has(item.ref));
  const open = others.filter(item => item.status !== 'done');
  const done = others.filter(item => item.status === 'done');
  const aims = groups.some(group => group.aim);
  const rest = aims ? 'Outside your aims' : groups.length === 0 ? 'Today' : 'Also today';
  return (
    <aside className="home-plan" aria-label="Your plan">
      {groups.map(group => (
        <section key={group.key} aria-label={group.title}>
          <PlanHead group={group} onAim={onAim} />
          <ul>
            {group.last !== null && <li className="home-plan__step is-past"><i className="home-plan__node"><Check aria-hidden="true" /></i><span>{group.last}</span></li>}
            {picks.filter(item => group.picks.includes(item.ref)).map(item => <PickStep key={item.ref} item={item} {...state} />)}
            {group.next !== null && <li className="home-plan__step is-next"><i className="home-plan__node" /><span>{group.next}</span></li>}
          </ul>
        </section>
      ))}
      {open.length > 0 && <section aria-label={rest}>
        <div className="home-plan__head">{rest}</div>
        <ul>{open.map(item => <PickStep key={item.ref} item={item} {...state} />)}</ul>
        {aims && <MakeAim offers={offers} picks={open} onAim={onAim} />}
      </section>}
      {!aims && <FirstAims offers={offers} onAim={onAim} />}
      {done.length > 0 && <section aria-label="Done today">
        <div className="home-plan__head is-quiet">Done today</div>
        <ul>{done.map(item => (
          <li key={item.ref}><button type="button" className="home-plan__step is-past" title={`${doneText(item)} · Open it here`} onClick={() => openTarget(item.target)}>
            <i className="home-plan__node"><Check aria-hidden="true" /></i><span>{item.title}</span>
          </button></li>
        ))}</ul>
      </section>}
    </aside>
  );
}

/** One of today's picks in the plan. An open one takes the card; one already answered opens on its own page. */
function PickStep({ item, head, tasks, word, ran, onHead }: { item: AgendaItemDto } & Omit<PlanState, 'groups' | 'picks' | 'offers' | 'onAim'>) {
  const task = pullTask(tasks, item.target);
  const on = item === head;
  const sent = ran(`pick:${item.ref}`);
  const running = item.status === 'open' && (task?.status === 'RUNNING' || sent);
  const said = item.status === 'done' ? 'Done' : item.status === 'tomorrow' ? 'Tomorrow' : item.status === 'less' ? 'Less like this'
    : task !== undefined ? workState(task) : on ? null : word(item);
  const Icon = item.status === 'done' ? Check : running ? Loader : Sun;
  return (
    <li><button type="button" className={`home-plan__step is-now${on ? ' is-on' : ''}`} aria-current={on ? 'true' : undefined}
      title={`${pickKey(item.target, 'global', item.where)} · ${item.status === 'open' ? 'Show it here' : 'Open it here'}`}
      onClick={() => { if (item.status === 'open') onHead(item); else openTarget(item.target); }}>
      <i className={`home-plan__node${running ? ' is-spinning' : ''}`}><Icon aria-hidden="true" /></i><span>{item.title}</span>{said !== null && <small>{said}</small>}
    </button></li>
  );
}

type PlanPart = PlanGroupDto['parts'][number];

/** A group's name and how far it is; its bar opens the list of its parts. */
function PlanHead({ group, onAim }: { group: PlanGroupDto; onAim: (area: string) => void }) {
  const [open, setOpen] = useFold(`plan:${group.key}`, 'parts');
  const known = group.parts.filter(part => part.level > 0).length;
  const tone = (part: PlanPart) => `${part.level > 0 ? `is-known-${part.level}` : ''}${part.today ? ' is-today' : ''}`;
  // What the user did in a part, or when a piece was finished.
  const note = (part: PlanPart) => part.today ? 'Today' : part.done !== null ? shortDay(part.done) : part.level > 0
    ? [part.merged > 0 ? `${part.merged} merged` : '', part.reviews > 0 ? plural(part.reviews, 'review') : ''].filter(Boolean).join(', ') : part.name === group.next ? 'Next' : '';
  return (
    <div className="home-plan__head">
      {group.aim ? <button type="button" className="home-plan__title" aria-haspopup="dialog" title="Change this aim" onClick={() => onAim(group.key.slice('aim:'.length))}>{group.title}</button>
        : <span>{group.title}</span>}
      {group.parts.length > 0 && <button type="button" className="home-plan__bar" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className="home-plan__segs" aria-hidden="true">{group.parts.map((part, index) => <i key={index} className={tone(part)} />)}</span>
        <span>{known} of {plural(group.parts.length, group.aim ? 'part' : 'piece')} {group.aim ? 'known' : 'done'}</span><ChevronDown size={14} aria-hidden="true" />
      </button>}
      {open && <ul className="home-plan__parts">{group.parts.map((part, index) => (
        <li key={index} className={part.level === 0 && !part.today ? 'is-ahead' : undefined}><i className={tone(part)} aria-hidden="true" /><span title={part.name}>{part.name}</span>
          <small>{note(part)}</small></li>
      ))}</ul>}
    </div>
  );
}
