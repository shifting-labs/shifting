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
import { ChevronRight, CircleAlert } from 'lucide-react';
import type { ReactNode } from 'react';
import type { DiffFileDto } from '../../types';
import type { GuideLesson } from './contracts';
import { quotedFiles } from './pages';

/** What a guide is about, from its pull request. */
export type GuideWork = { title: string; repo: string; number: number; author: string | null; files: DiffFileDto[] | null };

/** Where the guide itself stands; a chapter or a question that fails shows on its own page. */
export type CoverState =
  | { kind: 'ready'; started: boolean; onStart: () => void }
  | { kind: 'opening' }
  | { kind: 'writing'; onStop?: () => void }
  | { kind: 'failed'; reason: string; onRetry: () => void }
  | { kind: 'moved'; head: string; onWrite: () => void }
  | { kind: 'stopped'; onWrite: () => void };

const SHOWN_FILES = 8;

const changed = (file: DiffFileDto) => file.additions + file.deletions;

/** Every file as a bar as long as its changed lines: the pull request drawn by its own shape. The guide quotes the stronger ones. */
function Files({ files, quoted }: { files: DiffFileDto[]; quoted: ReadonlySet<string> | null }) {
  const sorted = files.toSorted((a, b) => changed(b) - changed(a));
  const shown = sorted.slice(0, SHOWN_FILES);
  const longest = Math.max(1, changed(shown[0]));
  const inGuide = files.filter(file => quoted?.has(file.filename)).length;
  return <>
    <div className="pg-files" role="img" aria-label={`The files in this pull request by changed lines.${quoted ? ` ${inGuide} of ${files.length} are in this guide.` : ''}`}>
      {shown.map(file => <div key={file.filename} className={`pg-file${quoted?.has(file.filename) ? ' is-quoted' : ''}`} title={`${file.filename} · +${file.additions} −${file.deletions}`}>
        <span className="pg-file__added" style={{ width: 58 * file.additions / longest + '%' }} />
        {file.deletions > 0 && <span className="pg-file__removed" style={{ width: 58 * file.deletions / longest + '%' }} />}
        <code>{file.filename.split('/').at(-1)}</code>
      </div>)}
    </div>
    <p className="pg-quiet pg-note">Each bar is a file, as long as its changed lines.{quoted && ' The stronger ones are in this guide.'}
      {files.length > shown.length && ` ${files.length - shown.length} more ${files.length - shown.length === 1 ? 'file' : 'files'} not shown.`}</p>
  </>;
}

/** The front of the book, which is also where the guide says that it is being written, failed, or is about older commits. */
export default function GuideCover({ work, lesson, state, kept }: {
  work: GuideWork;
  lesson: GuideLesson | null;
  state: CoverState;
  /** What the user kept in the last guide, in place of the files where only one page fits. */
  kept?: ReactNode;
}) {
  const ready = state.kind === 'ready';
  const quoted = ready && lesson ? quotedFiles(lesson) : null;
  return <div className="pg-sheet pg-cover">
    <h1 data-long={work.title.length > 90 ? 'very' : work.title.length > 52 || undefined}>{work.title}</h1>
    {ready && lesson && <p className="pg-cover__line pg-quiet">{lesson.question}</p>}
    {state.kind === 'writing' && <p className="pg-cover__line" role="status"><span className="slate-shimmer">Reading the description, the code and the tests</span></p>}
    {state.kind === 'failed' && <div className="pg-alert pg-cover__line" role="alert"><CircleAlert /><p>The guide couldn’t be written.<small>{state.reason}</small></p></div>}
    {state.kind === 'moved' && <p className="pg-cover__line pg-quiet">New commits arrived. There’s no guide for revision <code>{shortSha(state.head)}</code> yet.</p>}
    {state.kind === 'stopped' && <p className="pg-cover__line pg-quiet">You stopped the guide before its first chapter.</p>}
    {kept ?? (work.files && work.files.length > 0 && <Files files={work.files} quoted={quoted} />)}
    <div className="pg-cover__foot">
      <span>{work.repo} <span className="pg-quiet">#{work.number}{work.author && ` by ${work.author}`}</span></span>
      {state.kind === 'ready' && <Button type="button" size="sm" onClick={state.onStart}>{state.started ? 'Keep reading' : 'Start reading'}</Button>}
      {state.kind === 'writing' && <span className="pg-cover__wait"><span className="pg-quiet">You can leave this page</span>
        {state.onStop && <Button type="button" size="sm" variant="outline" onClick={state.onStop}>Stop</Button>}</span>}
      {state.kind === 'failed' && <Button type="button" size="sm" onClick={state.onRetry}>Try again</Button>}
      {state.kind === 'moved' && <Button type="button" size="sm" onClick={state.onWrite}>Write a new guide</Button>}
      {state.kind === 'stopped' && <Button type="button" size="sm" onClick={state.onWrite}>Write the guide</Button>}
    </div>
  </div>;
}

/** The guide of an earlier revision, beside the cover of the one that would replace it. */
export function LastGuide({ lesson, onRead }: { lesson: GuideLesson; onRead?: () => void }) {
  return <section className="pg-sheet" aria-label="Your last guide">
    <h2>Your last guide</h2>
    <p className="pg-quiet">It’s about revision <code>{shortSha(lesson.head)}</code>. The pull request has changed since, so check these again.</p>
    <div className="pg-part"><h3>What you kept</h3><p className="pg-lead pg-words">{lesson.recall || 'Nothing yet.'}</p></div>
    {lesson.notes.length > 0 && <div className="pg-part"><h3>Your notes</h3>{lesson.notes.map((note, index) => <p key={index} className="pg-words">{note.text}</p>)}</div>}
    {onRead && <div className="pg-end"><Button type="button" size="sm" variant="outline" onClick={onRead}>Keep reading it</Button></div>}
  </section>;
}

export function KeptBefore({ lesson, onRead }: { lesson: GuideLesson; onRead?: () => void }) {
  return <div className="pg-part"><h3>What you kept last time</h3><p className="pg-lead pg-words">{lesson.recall || 'Nothing yet.'}</p>
    {onRead && <button type="button" className="pg-link" onClick={onRead}>Keep reading the last guide<ChevronRight /></button>}</div>;
}
