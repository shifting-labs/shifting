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
import { Button } from '@shifting/ui/slate';
import { shortSha } from '@shifting/ui/displayText';
import {
  Check, ChevronDown, CircleAlert, CircleCheck, CircleX, FileText, GitCommitHorizontal, List, ListChecks, Maximize2, MessageSquare, Minimize2, PanelBottom, PanelRight, Plus,
  RefreshCw, Trash2, X,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ArtifactFrame, openArtifact } from '../artifacts/ArtifactsPage';
import type { ArtifactReaderState, BriefDto, BriefRulesDto, BriefSubject } from '../artifacts/contracts';
import { errorMessage } from '../errorMessage';
import { useNow } from '../useNow';
import { useResizablePane } from '../useResizablePane';
import type { SummaryBrief } from './agent-review/AgentReviewTab';
import { Tile } from './agent-review/parts';
import '../css/artifacts.css';

const POLL_MS = 2_000;
// The backend's limit on each list.
const MAXIMUM_RULES = 4_000;
// Under this width the review and the brief stack; beside each other the brief keeps its reading width and the review its cards.
const STACK_BELOW = 1000;
const BRIEF_WIDTH = { minimum: 560, maximum: 840 };
const REVIEW_MINIMUM = 360;
const WHAT = 'What it does, where it stands, your rules';

const rulesOf = (text: string) => [...new Set(text.split('\n').map(line => line.trim()).filter(line => line !== ''))];

/** How many rules the lists hold: one a line, blank lines aside. */
export function ruleCount(rules: BriefRulesDto | null): number {
  return rules === null ? 0 : rulesOf(`${rules.everywhere}\n${rules.repository}`).length;
}

/**
 * The Summary area of a pull request or of an agent task's work: its review, and beside it the brief that explains the change. Only a
 * click writes a brief; until then the review has the area and carries the offer. `children` draws the review and is told how the
 * brief sits beside it.
 */
export default function PullBrief({ workspaceId, repo, number, taskId, headSha, active, children }: {
  /** The watched repository's workspace, where the brief is kept; without one there is no brief. */
  workspaceId: string | undefined;
  repo: string;
  /** The pull request, once the work has one. */
  number?: number;
  /** The agent task that did the work, when one did; its brief stays the work's brief after it opens a pull request. */
  taskId?: string;
  /** The head of the pull request, else of the task's working copy. */
  headSha: string | null;
  /** Whether the Summary is showing and its subject is settled; otherwise it neither reads, polls nor writes. */
  active: boolean;
  children: (brief: SummaryBrief | undefined) => ReactNode;
}) {
  const [brief, setBrief] = useState<BriefDto | null>(null);
  const [rules, setRules] = useState<BriefRulesDto | null>(null);
  const [editing, setEditing] = useState(false);
  const [starting, setStarting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [dismissed, setDismissed] = useState<string | null>(null);
  const [layout, setLayout] = useState<'split' | 'reading' | 'collapsed'>('split');
  const [versions, setVersions] = useState(false);
  const [picked, setPicked] = useState<string | null>(null);
  const [reader, setReader] = useState<ArtifactReaderState>({ section: '', index: false });
  const [stacked, setStacked] = useState(false);
  const live = useRef(true);
  useEffect(() => {
    live.current = true;
    return () => { live.current = false; };
  }, []);
  const subject = useMemo<BriefSubject>(() => ({ taskId, pull: number === undefined ? undefined : { repo, number } }), [taskId, repo, number]);
  // A read that fails stays quiet: the brief shows as it was, and the next read or a click says more.
  const read = useCallback(async () => {
    if (workspaceId === undefined) return;
    try {
      const value = await window.bridge.getBrief(workspaceId, subject);
      if (live.current) setBrief(value);
    }
    catch { /* shown as it was */ }
  }, [workspaceId, subject]);
  useEffect(() => {
    if (!active || workspaceId === undefined) return;
    void read();
    void (async () => {
      try {
        const value = await window.bridge.getBriefRules(workspaceId);
        if (live.current) setRules(value);
      }
      catch { /* the rules button stays off until they load */ }
    })();
  }, [active, read, workspaceId]);
  const writingSince = brief?.writingSince ?? null;
  const writing = starting || writingSince !== null;
  useEffect(() => {
    if (!active || writingSince === null) return;
    const timer = window.setInterval(() => { void read(); }, POLL_MS);
    return () => window.clearInterval(timer);
  }, [active, writingSince, read]);
  useEffect(() => window.bridge.onArtifactReader?.(setReader), []);
  // The clock runs from when the page was asked for, so leaving the Summary and coming back does not restart it.
  const clicked = useRef(0);
  const now = useNow(writing);
  const seconds = !writing ? 0 : Math.max(0, Math.floor((now - (writingSince === null ? clicked.current : Date.parse(writingSince))) / 1000));
  const elapsed = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;

  const area = useRef<HTMLDivElement>(null);
  const pane = useRef<HTMLElement>(null);
  useEffect(() => {
    const element = area.current;
    if (element === null) return;
    const observer = new ResizeObserver(() => setStacked(element.clientWidth < STACK_BELOW));
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  // Until dragged, the stylesheet gives the brief half the area within its reading width.
  const { width, setWidth, startResize } = useResizablePane(null, BRIEF_WIDTH.minimum,
    () => Math.max(BRIEF_WIDTH.minimum, Math.min(BRIEF_WIDTH.maximum, (area.current?.clientWidth ?? STACK_BELOW) - REVIEW_MINIMUM - 1)), 'start');

  const write = () => {
    if (writing || workspaceId === undefined || !active) return;
    clicked.current = Date.now();
    setStarting(true);
    setError(null);
    setDismissed(null);
    window.bridge.writeBrief(workspaceId, subject).then(value => { if (live.current) setBrief(value); }, failure => { if (live.current) setError(errorMessage(failure)); })
      .finally(() => { if (live.current) setStarting(false); });
  };
  const pages = brief?.pages ?? [];
  const newest = pages.at(-1) ?? null;
  const page = pages.find(item => item.id === picked) ?? newest;
  const failure = error ?? brief?.failure ?? null;
  const count = ruleCount(rules);
  const scope = rules === null ? '' : `${rulesOf(rules.everywhere).length} for every repository, ${rulesOf(rules.repository).length} for ${repo}`;
  const behind = newest !== null && headSha !== null && newest.commit !== headSha;
  // The work is a pull request once it has one; until then it is the task's.
  const noun = number === undefined ? 'task' : 'pull request';
  const work = number === undefined ? 'a task’s work' : 'a pull request';
  // The pane opens with the first click and stays: a page, a page being written, the reason one was not, or the rules being edited.
  const exists = workspaceId !== undefined && (newest !== null || writing || failure !== null || editing);
  const kind = editing ? 'rules' : page !== null ? 'page' : writing ? 'writing' : 'failed';
  const shown = exists && layout !== 'collapsed';
  const next = (newest?.version ?? 0) + 1;

  const rulesButton = count > 0
    ? <button type="button" className="sm-ibc" disabled={rules === null} title={`Your rules: ${scope}`} onClick={() => setEditing(true)}>
      <ListChecks size={14} strokeWidth={1.5} aria-hidden="true" />{count}</button>
    : <button type="button" className="sm-tl" disabled={rules === null} title={`Write what makes ${work} not good for you. Then the brief gives a verdict.`}
      onClick={() => setEditing(true)}><Plus size={12} strokeWidth={1.5} aria-hidden="true" />Rules</button>;
  const row = (start: boolean) => exists || workspaceId === undefined ? null : start ? <div className="sm-row" key="brief">
    <Tile tone="neutral" size="lg"><FileText size={15} strokeWidth={1.5} aria-hidden="true" /></Tile>
    <div className="sm-start__txt">
      <div className="sm-start__name"><span>Brief</span><span className="sm-muted sm-small">{WHAT}</span></div>
      <div className="sm-start__ctl">
        <button type="button" className="sm-pick" disabled={rules === null} title={count === 0 ? `Write what makes ${work} not good for you` : `${count} rules: ${scope}`}
          onClick={() => setEditing(true)}>
          <ListChecks size={13} strokeWidth={1.5} aria-hidden="true" />{count === 0 ? 'Add rules' : `${count} ${count === 1 ? 'rule' : 'rules'}`}</button>
        <span className="sm-dim sm-small">· 1–2 min</span>
      </div>
    </div>
    <Button variant="outline" size="sm" type="button" className="sm-btn is-lg" onClick={write}>Write brief</Button>
  </div> : <div className="sm-row">
    <Tile tone="neutral"><FileText size={12} strokeWidth={1.5} aria-hidden="true" /></Tile>
    <span>Brief</span><span className="sm-muted sm-small sm-ell sm-gap">{WHAT}</span>
    {rulesButton}
    <Button variant="outline" size="xs" type="button" className="sm-btn" onClick={write}>Write brief</Button>
  </div>;

  const review = children(workspaceId === undefined ? undefined
    : { row, beside: shown && layout !== 'reading', folded: shown && layout === 'reading', onUnfold: () => setLayout('split') });
  if (workspaceId === undefined) return <div ref={area} className="sm-area">{review}</div>;

  const verdict = newest?.verdict ?? null;
  const reading = layout === 'reading';
  const updateFailed = kind === 'page' && failure !== null && failure !== dismissed && !writing;
  return <div ref={area} className={`sm-area${stacked && exists && !reading ? ' is-stacked' : ''}`}>
    {review}
    {shown && !reading && <div className="sm-divider" role="separator" aria-orientation={stacked ? 'horizontal' : 'vertical'} aria-label="Resize the brief"
      title={stacked ? undefined : 'Drag to resize · double-click to reset'}
      onMouseDown={stacked ? undefined : event => startResize(event, pane.current?.getBoundingClientRect().width)} onDoubleClick={() => setWidth(null)} />}
    {exists && (shown || stacked) && <section ref={pane} className={`sm-col sm-brief${reading ? ' is-reading' : ''}${shown ? '' : ' is-collapsed'}`} aria-label="Brief"
      style={reading || stacked ? undefined : { width: width ?? undefined }}>
      <div className="bb">
        {kind === 'page' && page !== null && <>
          {shown && <button type="button" className={`sm-ib${reader.index ? ' is-on' : ''}`} aria-label="Index" aria-pressed={reader.index} title="Sections · opens inside the page"
            onClick={() => { void window.bridge.toggleArtifactIndex(); }}><List size={14} strokeWidth={1.5} aria-hidden="true" /></button>}
          {page.verdict !== null && <span className={`sm-verdict is-${page.verdict === 'GOOD' ? 'good' : 'bad'}`}
            title={page !== newest ? `What version ${page.version} concluded` : page.verdict === 'GOOD' ? 'Meets your rules' : 'Breaks one or more of your rules'}>
            {page.verdict === 'GOOD' ? <CircleCheck size={12} strokeWidth={1.5} aria-hidden="true" /> : <CircleX size={12} strokeWidth={1.5} aria-hidden="true" />}
            {page.verdict === 'GOOD' ? 'Good' : 'Not good'}
          </span>}
          <span className="bb__title" title={page.title}><span>{page.title}</span>{shown && reader.section !== '' && <span className="bb__section">{reader.section}</span>}</span>
          {shown && <>
            <button type="button" className="bb__ver" aria-expanded={versions} onClick={() => setVersions(value => !value)}
              title={`Version ${page.version}, written from ${shortSha(page.commit)} at ${new Date(page.writtenAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}. Older versions stay.`}>
              v{page.version}{page === newest ? <span className="sm-mono sm-dim">{shortSha(page.commit)}</span> : ' · older'}<ChevronDown size={12} strokeWidth={1.5} aria-hidden="true" />
            </button>
            {writing ? <span className="sm-ib" role="status" aria-label={`Writing version ${next}`} title={`Writing v${next} · ${elapsed}`}><span className="agr-spinner" aria-hidden="true" /></span>
              : behind && headSha !== null && newest !== null ? <>
                <span className="sm-behind" title={`Written from ${shortSha(newest.commit)}. The ${noun} is now at ${shortSha(headSha)}.`}>
                  <GitCommitHorizontal size={12} strokeWidth={1.5} aria-hidden="true" />Behind</span>
                <Button variant="outline" size="xs" type="button" className="sm-btn" title={`Write v${next} from ${shortSha(headSha)}`} onClick={write}>Update</Button>
              </> : <button type="button" className="sm-ib" aria-label="Update" title={`Update · write v${next} from the ${noun} as it is`} onClick={write}>
                <RefreshCw size={14} strokeWidth={1.5} aria-hidden="true" /></button>}
            {rulesButton}
          </>}
          <button type="button" className="sm-ib" aria-label="Ask about it" title="Ask about it · opens the brief’s conversation in Artifacts"
            onClick={() => openArtifact(workspaceId, brief?.artifactId ?? '')}><MessageSquare size={14} strokeWidth={1.5} aria-hidden="true" /></button>
          {shown && <button type="button" className="sm-ib" aria-label={reading ? 'Back to side by side' : 'Read the brief in the whole area'}
            title={reading ? 'Back to side by side' : 'Read the brief in the whole area'} onClick={() => setLayout(reading ? 'split' : 'reading')}>
            {reading ? <Minimize2 size={14} strokeWidth={1.5} aria-hidden="true" /> : <Maximize2 size={14} strokeWidth={1.5} aria-hidden="true" />}</button>}
        </>}
        {kind === 'writing' && <>
          <Tile tone="info"><span className="agr-spinner" aria-hidden="true" /></Tile><span role="status">Writing brief</span>
          <span className="sm-dim sm-small" style={{ fontVariantNumeric: 'tabular-nums' }}>{elapsed}</span><span className="sm-gap" />{shown && rulesButton}
        </>}
        {kind === 'failed' && <>
          <Tile tone="neutral"><FileText size={12} strokeWidth={1.5} aria-hidden="true" /></Tile><span>Brief</span><span className="sm-gap" />{shown && rulesButton}
        </>}
        {kind === 'rules' && <>
          <Tile tone="neutral"><ListChecks size={12} strokeWidth={1.5} aria-hidden="true" /></Tile><span>Rules</span>
          <span className="sm-dim sm-small sm-ell">{work} that breaks one is Not good</span><span className="sm-gap" />
          <button type="button" className="sm-ib" aria-label="Close rules" onClick={() => setEditing(false)}><X size={14} strokeWidth={1.5} aria-hidden="true" /></button>
        </>}
        {kind !== 'rules' && <button type="button" className="sm-ib" aria-label={shown ? 'Collapse the brief' : 'Show the brief'} title={shown ? 'Collapse the brief' : 'Show the brief'}
          onClick={() => setLayout(shown ? 'collapsed' : 'split')}>
          {stacked ? <PanelBottom size={14} strokeWidth={1.5} aria-hidden="true" /> : <PanelRight size={14} strokeWidth={1.5} aria-hidden="true" />}</button>}
      </div>
      {shown && kind === 'page' && versions && <div className="sm-drawer" role="listbox" aria-label="Versions">
        {[...pages].reverse().map(item => <button key={item.id} type="button" role="option" aria-selected={item === page} className={`sm-menu__i${item === page ? ' is-current' : ''}`}
          onClick={() => { setPicked(item === newest ? null : item.id); setVersions(false); }}>
          <span className="sm-menu__check">{item === page && <Check size={14} strokeWidth={1.5} aria-hidden="true" />}</span>
          <span>v{item.version}</span><span className="sm-mono sm-dim">{shortSha(item.commit)}</span>
          <span className="sm-muted">{new Date(item.writtenAt).toLocaleString([], { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })}</span>
          {item.verdict !== null && <span className="sm-menu__meta" style={{ color: item.verdict === 'GOOD' ? 'var(--success-text)' : 'var(--destructive)' }}>{item.verdict === 'GOOD' ? 'Good' : 'Not good'}</span>}
        </button>)}
      </div>}
      {shown && updateFailed && <div className="sm-drawer is-failed" role="alert">
        <Tile tone="bad" size="sm"><CircleAlert size={10} strokeWidth={1.75} aria-hidden="true" /></Tile>
        <span className="sm-ell sm-gap" title={failure}>Couldn’t write v{next}: {failure}</span>
        <Button variant="outline" size="xs" type="button" className="sm-btn" onClick={write}>Try again</Button>
        <button type="button" className="sm-ib" aria-label="Dismiss" onClick={() => { setDismissed(failure); setError(null); }}><X size={14} strokeWidth={1.5} aria-hidden="true" /></button>
      </div>}
      {shown && kind === 'page' && page !== null && brief?.artifactId != null && <div className="sm-rect">
        <ArtifactFrame bare workspaceId={workspaceId} artifactId={brief.artifactId} pageId={page.id} pages={pages} />
      </div>}
      {shown && kind === 'writing' && <div className="sm-rect"><div className="sm-writing" aria-hidden="true">
        <span className="sm-skel" style={{ width: '38%', height: 8 }} /><span className="sm-skel" style={{ width: '82%', height: 18 }} />
        <span className="sm-skel" style={{ width: '64%', height: 18, marginBottom: 12 }} />
        <span className="sm-skel" style={{ width: '100%', height: 56, borderRadius: 8 }} /><span className="sm-skel" style={{ width: '92%' }} />
        <span className="sm-skel" style={{ width: '86%' }} /><span className="sm-skel" style={{ width: '58%' }} />
        <span className="sm-dim sm-small" style={{ paddingTop: 8 }}>Usually 1–2 min. Keep working; it appears here.</span>
      </div></div>}
      {shown && kind === 'failed' && <div className="sm-rect"><div className="sm-failed" role="alert">
        <Tile tone="bad" size="lg"><CircleAlert size={15} strokeWidth={1.75} aria-hidden="true" /></Tile>
        <span>Couldn’t write the brief</span><span className="sm-muted" style={{ fontSize: 12 }}>{failure}</span>
        <Button variant="outline" size="sm" type="button" className="sm-btn is-lg" onClick={write}>Try again</Button>
      </div></div>}
      {shown && kind === 'rules' && rules !== null && <RulesEditor workspaceId={workspaceId} repo={repo} rules={rules}
        onSaved={saved => { setRules(saved); setEditing(false); }} onCancel={() => setEditing(false)} />}
    </section>}
    {exists && !shown && !stacked && <aside className="sm-rail" aria-label="Brief, collapsed">
      <button type="button" className="sm-ib" aria-label="Show the brief" title="Show the brief" onClick={() => setLayout('split')}><PanelRight size={14} strokeWidth={1.5} aria-hidden="true" /></button>
      {writing ? <Tile tone="info" title={`Writing brief · ${elapsed}`}><span className="agr-spinner" aria-hidden="true" /></Tile>
        : newest === null ? <Tile tone="bad" title="Couldn’t write the brief"><CircleAlert size={12} strokeWidth={1.75} aria-hidden="true" /></Tile>
          : verdict === null ? <Tile tone="neutral" title={`Brief v${newest.version}`}><FileText size={12} strokeWidth={1.5} aria-hidden="true" /></Tile>
            : <Tile tone={verdict === 'GOOD' ? 'ok' : 'bad'} title={`Brief v${newest.version} · ${verdict === 'GOOD' ? 'Good' : 'Not good'}`}>
              {verdict === 'GOOD' ? <CircleCheck size={12} strokeWidth={1.75} aria-hidden="true" /> : <CircleX size={12} strokeWidth={1.75} aria-hidden="true" />}</Tile>}
      {brief?.artifactId != null && <button type="button" className="sm-ib" aria-label="Ask about the brief" title="Ask about it · opens in Artifacts"
        onClick={() => openArtifact(workspaceId, brief.artifactId ?? '')}><MessageSquare size={14} strokeWidth={1.5} aria-hidden="true" /></button>}
    </aside>}
  </div>;
}

/** The user's rules, one a line in two lists; it takes the page's place while open, because nothing may be drawn over the page. */
function RulesEditor({ workspaceId, repo, rules, onSaved, onCancel }: {
  workspaceId: string; repo: string; rules: BriefRulesDto; onSaved: (rules: BriefRulesDto) => void; onCancel: () => void;
}) {
  const [lists, setLists] = useState(() => ({ everywhere: rulesOf(rules.everywhere), repository: rulesOf(rules.repository) }));
  const [added, setAdded] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const text = (list: string[]) => list.map(rule => rule.trim()).filter(rule => rule !== '').join('\n');
  const tooLong = [lists.everywhere, lists.repository].some(list => text(list).length > MAXIMUM_RULES);
  const save = () => {
    setBusy(true);
    setError(null);
    window.bridge.saveBriefRules(workspaceId, { everywhere: text(lists.everywhere), repository: text(lists.repository) })
      .then(onSaved, failure => { setError(errorMessage(failure)); setBusy(false); });
  };
  const list = (name: 'everywhere' | 'repository', title: string) => {
    const change = (items: string[]) => setLists(current => ({ ...current, [name]: items }));
    const items = lists[name];
    return <section className="sm-rules__list" aria-label={`Rules for ${title}`}>
      <div className="sm-rules__head"><span className="sm-label">{title}</span><span className="sm-dim sm-small">{items.filter(rule => rule.trim() !== '').length}</span></div>
      {items.map((rule, index) => <div className="sm-rules__item" key={index}>
        <input className="sm-input" value={rule} disabled={busy} aria-label="Rule" autoFocus={added === `${name}:${index}`}
          onChange={event => change(items.map((item, position) => position === index ? event.target.value : item))}
          onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); change([...items.slice(0, index + 1), '', ...items.slice(index + 1)]); setAdded(`${name}:${index + 1}`); } }} />
        <button type="button" className="sm-ib" aria-label="Remove rule" title="Remove" disabled={busy} onClick={() => change(items.filter((_, position) => position !== index))}>
          <Trash2 size={13} strokeWidth={1.5} aria-hidden="true" /></button>
      </div>)}
      <div><button type="button" className="fc-act" disabled={busy} onClick={() => { change([...items, '']); setAdded(`${name}:${items.length}`); }}>
        <Plus size={12} strokeWidth={1.5} aria-hidden="true" />Add a rule</button></div>
    </section>;
  };
  return <div className="sm-rules">
    {list('everywhere', 'Every repository')}
    {list('repository', `${repo} only`)}
    {error !== null && <div className="sm-error" role="alert">{error}</div>}
    <div className="sm-rules__foot">
      <Button variant="outline" size="sm" type="button" className="sm-btn is-lg" disabled={busy || tooLong} title={tooLong ? 'A list holds up to 4,000 characters' : undefined} onClick={save}>Save</Button>
      <button type="button" className="fc-act" disabled={busy} onClick={onCancel}>Cancel</button>
      <span className="sm-gap" /><span className="sm-dim sm-small">Counts from the next write</span>
    </div>
  </div>;
}
