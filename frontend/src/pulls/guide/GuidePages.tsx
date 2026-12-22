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
import { ArrowLeft, Check, ChevronRight, CircleAlert, LoaderCircle, LockKeyhole, MessageCircleQuestion, PencilLine, RotateCcw, Sparkle } from 'lucide-react';
import { useState, type KeyboardEvent, type ReactNode } from 'react';
import { ThinComposer } from '../../Composer';
import { forgetCached, getCached, setCached } from '../../dataCache';
import CodeExcerpt from '../CodeExcerpt';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideCue, GuideExchange, GuideLesson, GuideMoment, GuideRecall } from './contracts';
import GuideDiagram from './GuideDiagram';
import GuideEvidence from './GuideEvidence';
import { acrossPages, chapterPage, guidePages, ideaTitle, placeName, placeOf, sourceLabel, usesOf } from './pages';
import { lastOpenIdea, type GuidePlayer } from './player';

export const basis: Record<GuideCue['basis'], string> = {
  code: 'Code', author: 'Author’s description', 'test-source': 'Test source', example: 'Example', counterfactual: 'What if?', opinion: 'Guide’s assessment',
};

const BASES: [GuideCue['basis'], string][] = [
  ['code', 'Read in the changed files'], ['author', 'Said in the pull request, not checked'], ['test-source', 'What a test checks; the guide didn’t run it'],
  ['example', 'Made up to show one case'], ['counterfactual', 'What would happen if the code were different'], ['opinion', 'The guide’s own opinion'],
];

/** How much code a page prints before it sends the reader to its source; a line or two more is printed than left out. */
const PRINTED_LINES = 8;
const SPARE_LINES = 2;
const CODE_KINDS = ['code', 'removed', 'test-source', 'doc'];

/** What the pages of an open guide share, and what their controls do. */
export type Reading = {
  lesson: GuideLesson;
  /** The pull request, at the foot of each left-hand page. */
  subject: string;
  /** A guide of earlier commits can be read, but not asked, written in or added to. */
  closed: boolean;
  voice: boolean;
  /** An idea in the language it is read aloud in, when that is another one. */
  translate: (cue: GuideCue) => string | undefined;
  language: string;
  openPage: (page: number) => void;
  jump: (moment: GuideMoment) => void;
  openSource: (id: string) => void;
  ask: (anchor: Pick<GuideMoment, 'selected' | 'source' | 'line'>) => void;
  toIdea: (index: number) => void;
  predict: (index: number, choice: string) => void;
};

export function Page({ number, reading, title, children }: { number: number; reading: Reading; title?: string; children: ReactNode }) {
  return <section className="pg-leafside" aria-label={title}>
    <div className="pg-sheet">{children}</div>
    <footer className="pg-folio">{number % 2 ? <><span>{title}</span><b>{number}</b></> : <><b>{number}</b><span>{reading.subject}</span></>}</footer>
  </section>;
}

function Mark({ kind }: { kind: GuideCue['basis'] }) {
  return <span className={`pg-basis${kind === 'counterfactual' ? ' is-if' : ''}`}>{basis[kind]}{kind === 'opinion' && <Sparkle />}</span>;
}

export function ContentsPage({ reading, seen, chapterState, questions, notes }: {
  reading: Reading;
  seen: ReadonlySet<number>;
  chapterState: (key: string) => 'ready' | 'writing' | 'failed' | 'unwritten';
  questions: number;
  notes: number;
}) {
  const { lesson, openPage } = reading;
  const pages = guidePages(lesson.chapters.length);
  return <Page number={pages.contents} reading={reading} title="Contents">
    <h2>Contents</h2>
    <div>{lesson.chapters.map(({ key, title }, index) => {
      const state = chapterState(key);
      const ideas = lesson.scenes.find(scene => scene.key === key)?.cues.length ?? 0;
      const page = chapterPage(index);
      return <button type="button" className="pg-row is-chapter" key={key} onClick={() => openPage(page)}>
        <b>{page}</b><span><span className="pg-row__title">{title}</span><small>{state === 'ready' ? `${ideas} ${ideas === 1 ? 'idea' : 'ideas'} and a figure`
          : state === 'writing' ? 'Being written' : state === 'failed' ? 'Couldn’t be written' : 'Not written yet'}</small></span>
        <small>{state === 'ready' && seen.has(page) && 'Read'}</small>
      </button>;
    })}</div>
    <div className="pg-end"><h3>At the back</h3>
      {([[pages.sources, 'Sources', lesson.evidence.length], [pages.questions, 'Questions', questions], [pages.notes, 'Your notes', notes],
        [pages.recall, 'What to keep', lesson.recall ? 'Saved' : '']] as const).map(([page, title, state]) =>
        <button type="button" className="pg-row" key={page} onClick={() => openPage(page)}><b>{page}</b><span className="pg-row__title">{title}</span><small>{state}</small></button>)}
    </div>
  </Page>;
}

export function BeforePage({ reading }: { reading: Reading }) {
  const { lesson } = reading;
  return <Page number={guidePages(lesson.chapters.length).before} reading={reading} title="Before you read">
    <h2>Before you read</h2>
    <p className="pg-lead">This guide follows one question: {lesson.question} It was written from the code, the tests and the author’s description.</p>
    <div className="pg-part"><h3>Where each idea comes from</h3>
      <dl className="pg-legend">{BASES.map(([kind, meaning]) => <div key={kind}><dt><Mark kind={kind} /></dt><dd>{meaning}</dd></div>)}</dl></div>
    <div className="pg-part pg-end"><h3>What this guide can’t tell you</h3>
      <p>It ran nothing, so a test it shows may still fail.</p>
      {lesson.gaps.map((gap, index) => <p key={index}>{gap}</p>)}</div>
  </Page>;
}

/** An idea as the chapter prints it: its words, where they come from, and its question if it asks one. */
function Idea({ reading, player, index, lead }: { reading: Reading; player: GuidePlayer; index: number; lead: boolean }) {
  const { lesson, translate, language, openSource, toIdea, predict } = reading;
  const cue = player.scene.cues[index];
  const current = player.index === index;
  const translated = translate(cue);
  const choice = player.choices.get(cue.id);
  const question = cue.predict;
  const right = choice === question?.expected;
  return <>
    <div className={`pg-idea${current ? ' is-current' : ''}${lead ? ' is-lead' : ''}`} data-idea={cue.id}>
      <button type="button" className="pg-idea__words" title="Show this in the figure" aria-current={current || undefined} onClick={() => toIdea(index)}>
        {translated ? <><span lang={language}>{translated}</span>{current && <span className="pg-original">{cue.caption}</span>}</> : cue.caption}</button>
      <div className="pg-by"><Mark kind={cue.basis} />
        {cue.sources.map(id => lesson.evidence.find(item => item.id === id)).map(item => item &&
          <button type="button" className="pg-link" key={item.id} title={item.path} onClick={() => openSource(item.id)}>{sourceLabel(item)}</button>)}</div>
    </div>
    {question && <div className="pg-question">
      <h3>{question.question}</h3>
      <div className="pg-choices">{question.choices.map(option => <Button key={option.id} type="button" size="sm" variant={choice === option.id ? 'secondary' : 'outline'}
        disabled={choice !== undefined && choice !== option.id} aria-pressed={choice === option.id} onClick={() => { if (choice === undefined) predict(index, option.id); }}>{option.label}</Button>)}</div>
      {choice !== undefined && <div className="pg-feedback" role="status">{right ? <Check className="is-right" /> : <RotateCcw className="is-wrong" />}
        <p><span className="sr-only">{right ? 'Right. ' : 'Not this one. '}</span>{question.choices.find(option => option.id === choice)?.feedback}</p></div>}
    </div>}
  </>;
}

/** The code the current idea talks about, cut to what a page can hold. */
function PrintedCode({ reading, player }: { reading: Reading; player: GuidePlayer }) {
  const { lesson, ask, openSource, closed } = reading;
  const cue = player.scene.cues[player.index];
  const source = cue.sources.map(id => lesson.evidence.find(item => item.id === id)).find(item => item && CODE_KINDS.includes(item.kind));
  if (!source) return null;
  const lines = source.excerpt.split('\n').map((text, index) => ({ lineNumber: source.startLine + index, text, prefix: source.kind === 'removed' ? '-' as const : ' ' as const }));
  const cut = lines.length > PRINTED_LINES + SPARE_LINES;
  return <div className="pg-code">
    <button type="button" className="pg-code__file" title={source.path} onClick={() => openSource(source.id)}><code>{source.path.split('/').at(-1)}</code>
      <span>{cut ? `${PRINTED_LINES} of ${lines.length} lines` : `${source.startLine}–${source.endLine}`}<ChevronRight /></span></button>
    <div className="comment-excerpt"><CodeExcerpt path={source.path} lines={cut ? lines.slice(0, PRINTED_LINES) : lines} renderLineNumber={line =>
      <button type="button" disabled={closed} aria-label={`Ask about line ${line}`} onClick={() => ask({ source: source.id, line })}>{line}</button>} /></div>
  </div>;
}

/** Each chapter's ideas by name. The one being read has a line over it, which fills as it is read aloud. */
function Steps({ reading, player }: { reading: Reading; player: GuidePlayer }) {
  const last = lastOpenIdea(player);
  const { cues } = player.scene;
  return <ol className="pg-steps">
    {cues.slice(0, last + 1).map((cue, index) => {
      const current = index === player.index;
      return <li key={cue.id}><button type="button" aria-current={current ? 'step' : undefined} onClick={() => reading.toIdea(index)}>
        {current && <i style={{ transform: `scaleX(${player.paused === null ? player.progress : 1})` }} />}<b>{index + 1}</b><span>{ideaTitle(cue)}</span></button></li>;
    })}
    {last < cues.length - 1 && <li className="pg-steps__closed"><b>{last + 2}</b><span>Answer the question to read on</span></li>}
  </ol>;
}

type ChapterProps = {
  reading: Reading;
  chapter: number;
  /** The chapter as it is being read; null until it is written. */
  player: GuidePlayer | null;
  counts: ReadonlyMap<string, number>;
};

function Figure({ reading, player, counts, part }: { reading: Reading; player: GuidePlayer; counts: ReadonlyMap<string, number>; part?: number }) {
  return <div className="pg-figure"><div><GuideDiagram player={player} voice={reading.voice} counts={counts} part={part}
    onSelect={reading.closed ? undefined : selected => reading.ask({ selected })} /></div></div>;
}

/** How many of a chapter's ideas go on its left page when its figure takes both. */
const firstHalf = (player: GuidePlayer) => Math.ceil(player.scene.cues.length / 2);

export function ChapterText({ reading, chapter, player, counts, state, failure, waiting, onWrite, onStop }: ChapterProps & {
  state: 'ready' | 'writing' | 'failed' | 'unwritten';
  failure: string | null;
  /** Another step of the guide is being written, so this one can't start yet. */
  waiting: boolean;
  onWrite: () => void;
  onStop?: () => void;
}) {
  const { title } = reading.lesson.chapters[chapter];
  const across = player !== null && acrossPages(player.scene);
  const last = player === null ? 0 : lastOpenIdea(player);
  return <Page number={chapterPage(chapter)} reading={reading} title={title}>
    <h2>{title}</h2>
    {player !== null ? <>
      {player.scene.cues.slice(0, Math.min(last + 1, across ? firstHalf(player) : last + 1)).map((cue, index) =>
        <Idea key={cue.id} reading={reading} player={player} index={index} lead={index === 0} />)}
      <div className="pg-end">{across ? <Figure reading={reading} player={player} counts={counts} part={0} /> : <PrintedCode reading={reading} player={player} />}</div>
    </> : state === 'writing' ? <>
      <div className="pg-writing" role="status"><LoaderCircle className="pg-spin" /><span>Writing this chapter…</span>
        {onStop && <button type="button" className="pg-link" onClick={onStop}>Stop</button>}</div>
      <div className="pg-bones" aria-hidden="true"><i style={{ width: '96%' }} /><i style={{ width: '88%' }} /><i style={{ width: '60%' }} /></div>
    </> : <>
      {state === 'failed' ? <div className="pg-alert pg-lead" role="alert"><CircleAlert /><p>This chapter couldn’t be written.<small>{failure}</small></p></div>
        : <p className="pg-lead pg-quiet">{reading.closed ? 'This chapter was never written.' : 'The guide hasn’t written this chapter yet. It writes one when you ask for it.'}</p>}
      {!reading.closed && <div><Button type="button" disabled={waiting} title={waiting ? 'The guide is still working on something else' : undefined} onClick={onWrite}>
        {state === 'failed' ? <><RotateCcw />Try again</> : <><PencilLine />Write this chapter</>}</Button></div>}
    </>}
  </Page>;
}

export function ChapterFigure({ reading, chapter, player, counts, writing }: ChapterProps & { writing: boolean }) {
  const { title } = reading.lesson.chapters[chapter];
  const across = player !== null && acrossPages(player.scene);
  const last = player === null ? 0 : lastOpenIdea(player);
  return <Page number={chapterPage(chapter) + 1} reading={reading} title={title}>
    {player === null ? <div className="pg-figure is-empty">{writing ? 'Drawing the figure…' : 'The figure goes here'}</div>
      : across ? <>
        <Steps reading={reading} player={player} />
        {player.scene.cues.slice(firstHalf(player), last + 1).map((cue, index) =>
          <Idea key={cue.id} reading={reading} player={player} index={firstHalf(player) + index} lead={index === 0} />)}
        <div className="pg-end"><Figure reading={reading} player={player} counts={counts} part={1} /></div>
      </> : <>
        <Figure reading={reading} player={player} counts={counts} />
        <div className="pg-end"><Steps reading={reading} player={player} /></div>
      </>}
  </Page>;
}

/** A smaller example the guide drew for one question, folded out of the page the question was asked on. */
export function CloserLook({ reading, player, exchange, page, kept, onBack, onKeep }: {
  reading: Reading;
  player: GuidePlayer;
  exchange: GuideExchange;
  /** The page it folds back into; null inside another closer look. */
  page: number | null;
  kept: boolean;
  onBack: () => void;
  onKeep?: () => void;
}) {
  const { cues } = player.scene;
  const last = lastOpenIdea(player);
  return <section className="pg-leafside" aria-label="Closer look">
    <div className="pg-sheet">
      <h2>{player.scene.title}</h2>
      <div className="pg-between"><span className="pg-quiet pg-clip" title={exchange.question}>You asked: {exchange.question}</span>
        <button type="button" className="pg-link" onClick={onBack}><ArrowLeft />{page === null ? 'Back' : `Back to page ${page}`}</button></div>
      <Figure reading={reading} player={player} counts={new Map()} />
      <div className="pg-told">{cues.slice(0, last + 1).map((cue, index) => <Idea key={cue.id} reading={reading} player={player} index={index} lead={false} />)}</div>
      <div className="pg-part pg-end pg-between"><p>{exchange.takeaway}</p>
        {kept ? <button type="button" className="pg-link" onClick={() => reading.openPage(guidePages(reading.lesson.chapters.length).recall)}>Kept on page {guidePages(reading.lesson.chapters.length).recall}<ChevronRight /></button>
          : onKeep && <Button type="button" size="sm" variant="outline" onClick={onKeep}>Keep this</Button>}</div>
    </div>
    <footer className="pg-folio"><span>Closer look</span>{page !== null && <b>{page}a</b>}</footer>
  </section>;
}

export function SourcesPage({ reading, open }: { reading: Reading; open: string | undefined }) {
  const { lesson, openSource } = reading;
  const uses = new Map(lesson.evidence.map(item => [item.id, usesOf(lesson, item.id)]));
  const rows = (items: GuideLesson['evidence']) => items.map(item => {
    const pages = [...new Set((uses.get(item.id) ?? []).map(use => chapterPage(use.chapter)))];
    return <button type="button" className="pg-row is-source" key={item.id} aria-current={item.id === open || undefined} title={item.path} onClick={() => openSource(item.id)}>
      <span><span className="pg-row__title">{sourceLabel(item)}</span><small>{item.kind === 'removed' ? 'Removed code' : item.kind === 'description' ? basis.author : item.kind === 'test-source' ? basis['test-source'] : item.kind === 'doc' ? 'Documentation' : basis.code}</small></span>
      <small>{pages.length > 0 && `${pages.length === 1 ? 'Page' : 'Pages'} ${pages.join(', ')}`}</small></button>;
  });
  const quoted = lesson.evidence.filter(item => uses.get(item.id)?.length);
  const rest = lesson.evidence.filter(item => !uses.get(item.id)?.length);
  return <Page number={guidePages(lesson.chapters.length).sources} reading={reading} title="Sources">
    <h2>Sources</h2>
    <p className="pg-quiet">What the guide quotes on its pages.</p>
    <div>{rows(quoted)}</div>
    {rest.length > 0 && <details className="pg-more" open={rest.some(item => item.id === open) || undefined}><summary>Also read, and not quoted ({rest.length})</summary>{rows(rest)}</details>}
  </Page>;
}

export function SourcePage({ reading, open, line, draftKey, onGuideDraft }: {
  reading: Reading;
  open: string | undefined;
  line?: number;
  draftKey: string;
  onGuideDraft?: PendingReviewCommentChange;
}) {
  const { lesson, closed, ask, jump } = reading;
  const item = lesson.evidence.find(entry => entry.id === open);
  return <Page number={guidePages(lesson.chapters.length).source} reading={reading} title="Sources">
    {item ? <>
      <GuideEvidence source={item} head={lesson.head} draftKey={draftKey} selectedLine={line} onAsk={closed ? undefined : (source, at) => ask({ source, line: at })} onGuideDraft={closed ? undefined : onGuideDraft} />
      {closed && <p className="pg-quiet">Asking and commenting are off in an older guide.</p>}
      {usesOf(lesson, item.id).length > 0 && <div><h3>Where the guide uses it</h3>{usesOf(lesson, item.id).map(({ chapter, idea, title }) => {
        const { key } = lesson.chapters[chapter];
        const cue = lesson.scenes.find(scene => scene.key === key)?.cues[idea];
        return cue && <button type="button" className="pg-row" key={`${chapter}:${idea}`} onClick={() => jump({ scene: key, cue: cue.id, progress: 1 })}>
          <b>{chapterPage(chapter)}</b><span className="pg-row__title">{title}</span></button>;
      })}</div>}
    </> : <p className="pg-quiet">Pick a source to read it here.</p>}
  </Page>;
}

export function QuestionsPage({ reading, onAsk, onFold }: { reading: Reading; onAsk?: () => void; onFold: (exchange: GuideExchange) => void }) {
  const { lesson, jump } = reading;
  return <Page number={guidePages(lesson.chapters.length).questions} reading={reading} title="Questions">
    <h2>Questions</h2>
    {lesson.exchanges.length === 0 && <p className="pg-quiet">No questions yet. Pick a box in a figure or a line number to ask about it.</p>}
    {lesson.exchanges.toReversed().map(exchange => <article className="pg-part" key={exchange.id}>
      <p className="pg-lead pg-words">{exchange.question}</p>
      <p className="pg-quiet pg-words">{exchange.answer}</p>
      <div className="pg-by">
        <button type="button" className="pg-link" onClick={() => jump(exchange.moment)}>{placeName(placeOf(lesson, exchange.moment))}</button>
        {exchange.scene && <button type="button" className="pg-link" onClick={() => onFold(exchange)}>Open the closer look<ChevronRight /></button>}
      </div></article>)}
    {onAsk && <div className="pg-part"><Button type="button" size="sm" variant="outline" onClick={onAsk}><MessageCircleQuestion />Ask a question</Button></div>}
  </Page>;
}

type Save = (memory: Omit<GuideRecall, 'version'>) => Promise<boolean>;

/** A box for the reader's own words, which wait in it until they are saved. */
function Words({ cacheKey, initial, label, placeholder, limit, big = false, disabled, action, end, save }: {
  cacheKey: string; initial: string; label: string; placeholder: string; limit: number; big?: boolean; disabled: boolean; action: string;
  end?: (value: string, saved: boolean) => ReactNode; save: (value: string) => Promise<boolean>;
}) {
  const [value, setValue] = useState(() => getCached<string>(cacheKey) ?? initial);
  const [saved, setSaved] = useState(false);
  const ready = !disabled && value.length <= limit && (big ? value !== initial : value.trim() !== '');
  const change = (next: string) => { setValue(next); setSaved(false); setCached(cacheKey, next); };
  const submit = async () => {
    if (!ready || !await save(big ? value : value.trim())) return;
    forgetCached(cacheKey);
    setSaved(true);
    if (!big) setValue('');
  };
  return <ThinComposer className={big ? 'pg-keep' : undefined} field={<textarea className="agt-compose__input" aria-label={label} placeholder={placeholder} rows={1} value={value} maxLength={limit} disabled={disabled}
    onChange={event => change(event.target.value)} onKeyDown={(event: KeyboardEvent) => {
      if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) { event.preventDefault(); void submit(); }
    }} />} end={end && <span className="pg-quiet pg-note" role="status">{end(value, saved)}</span>}>
    <Button type="button" size="sm" disabled={!ready} onClick={() => void submit()}>{action}</Button>
  </ThinComposer>;
}

export function NotesPage({ reading, moment, scope, busy, save }: { reading: Reading; moment: GuideMoment; scope: string; busy: boolean; save: Save }) {
  const { lesson, closed, jump } = reading;
  const earlier = lesson.earlier?.notes.filter(text => !lesson.notes.some(note => note.text === text)) ?? [];
  const keep = (texts: string[]) => save({ recall: lesson.recall, notes: [...lesson.notes, ...texts.map(text => ({ text, moment }))] });
  return <Page number={guidePages(lesson.chapters.length).notes} reading={reading} title="Your notes">
    <h2>Your notes</h2>
    <p className="pg-quiet pg-private"><LockKeyhole />Only on this Mac. The guide never reads them.</p>
    {!closed && <Words cacheKey={`guide-entry:${scope}:note`} initial="" label="Private note" placeholder="Write a private thought…" limit={3000} disabled={busy} action="Save note"
      end={(_value, saved) => saved ? 'Saved' : placeName(placeOf(lesson, moment))} save={text => keep([text])} />}
    {lesson.notes.toReversed().map((note, index) => <article className="pg-part" key={index}><p className="pg-lead pg-words">{note.text}</p>
      <div><button type="button" className="pg-link" onClick={() => jump(note.moment)}>{placeName(placeOf(lesson, note.moment))}</button></div></article>)}
    {earlier.length > 0 && !closed && <div className="pg-part"><h3>From your last guide</h3>{earlier.map((text, index) => <p className="pg-quiet pg-words" key={index}>{text}</p>)}
      <div><Button type="button" size="sm" variant="outline" disabled={busy} onClick={() => void keep(earlier)}>Keep these</Button></div></div>}
  </Page>;
}

/** An editable suggestion from the written chapters. Only saving it gives it to the agent. */
export function recap(lesson: GuideLesson) {
  const lines: string[] = [];
  for (const [index, { key }] of lesson.chapters.entries()) {
    const cue = lesson.scenes.find(item => item.key === key)?.cues.at(-1);
    if (!cue) continue;
    const line = (index + 1) + ' · ' + basis[cue.basis] + ' — ' + cue.caption;
    if ([...lines, line].join('\n\n').length <= RECALL_LIMIT) lines.push(line);
  }
  return lines.join('\n\n');
}

const RECALL_LIMIT = 2000;

export const recallKey = (scope: string) => `guide-entry:${scope}:recall`;

export function RecallPage({ reading, scope, busy, save }: { reading: Reading; scope: string; busy: boolean; save: Save }) {
  const { lesson, closed } = reading;
  const key = recallKey(scope);
  const [used, setUsed] = useState(0);
  const finished = lesson.chapters.every(chapter => lesson.scenes.some(scene => scene.key === chapter.key));
  const earlier = lesson.earlier?.recall ?? '';
  const draft = getCached<string>(key) ?? lesson.recall;
  const add = (text: string) => {
    setCached(key, [getCached<string>(key) ?? lesson.recall, text].filter(Boolean).join('\n\n').slice(0, RECALL_LIMIT));
    setUsed(now => now + 1);
  };
  const takeaways = lesson.exchanges.map(exchange => exchange.takeaway).filter(text => !draft.includes(text));
  return <Page number={guidePages(lesson.chapters.length).recall} reading={reading} title="What to keep">
    <h2>What to keep</h2>
    <p className="pg-quiet">You’ll see this on the Summary next time, and the guide starts from it.</p>
    <Words key={`${used}:${lesson.recall}`} cacheKey={key} initial={lesson.recall} big label="What to keep" placeholder="What changed? What should I check again?" limit={RECALL_LIMIT} disabled={busy || closed}
      action="Save" end={(value, saved) => saved || (value === lesson.recall && value !== '') ? 'Saved' : value === '' ? '' : `${value.length} of 2,000`} save={recall => save({ recall })} />
    {!closed && <>
      {draft === '' && finished && <div><Button type="button" size="sm" variant="outline" onClick={() => add(recap(lesson))}>Suggest a recap</Button></div>}
      {takeaways.length > 0 && <div className="pg-part"><h3>From your questions</h3>{takeaways.map((text, index) => <div className="pg-between" key={index}><p className="pg-quiet">{text}</p>
        <button type="button" className="pg-link" onClick={() => add(text)}>Add</button></div>)}</div>}
      {earlier !== '' && !draft.includes(earlier) && <div className="pg-part"><h3>From your last guide</h3><p className="pg-quiet pg-words">{earlier}</p>
        <div><Button type="button" size="sm" variant="outline" onClick={() => add(earlier)}>Use this again</Button></div></div>}
    </>}
  </Page>;
}

