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
import { BookMarked, Check, ChevronRight, FileCode2, LockKeyhole, Map, MessagesSquare, NotebookPen, X } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { ThinComposer } from '../../Composer';
import { forgetCached, getCached, setCached } from '../../dataCache';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideExchange, GuideLesson, GuideMoment } from './contracts';
import GuideEvidence from './GuideEvidence';
import type { GuideSession } from './useGuideSession';

export const basis = {
  code: 'Code', author: 'Author’s description', 'test-source': 'Test source', example: 'Example',
  counterfactual: 'What if?', opinion: 'Guide’s assessment',
};

const tabs = { Map, Evidence: FileCode2, Questions: MessagesSquare, Notes: NotebookPen, Recall: BookMarked };
export type Panel = keyof typeof tabs | 'Ask';

export function GuideTabs({ panel, count, show }: { panel: Panel | null; count: number; show: (value: Panel | null) => void }) {
  return (Object.keys(tabs) as (keyof typeof tabs)[]).map(name => {
    const Icon = tabs[name];
    const selected = panel === name;
    return <button type="button" aria-pressed={selected} key={name} title={name} aria-label={name} className="pg-icon"
      onClick={() => show(selected ? null : name)}><Icon /><span>{name}</span>{name === 'Questions' && count > 0 && <small>{count}</small>}</button>;
  });
}

type Props = {
  panel: Panel;
  finished: boolean;
  session: GuideSession;
  scope: string;
  lesson: GuideLesson;
  moment: GuideMoment;
  answer?: GuideExchange;
  evidence?: string;
  onGuideDraft?: PendingReviewCommentChange;
  show: (value: Panel | null) => void;
  source: (id: string) => void;
  askLine: (source: string, line: number) => void;
  chapter: (key: string) => void;
  jump: (moment: GuideMoment, exchange?: GuideExchange) => void;
  ask: (value: string, draftKey: string) => void;
};

export function sourceLabel(item: GuideLesson['evidence'][number]) {
  if (item.kind === 'description') return 'PR description';
  return (item.path.split('/').at(-1) || item.kind) + ' · ' + item.startLine + '–' + item.endLine;
}

function location(lesson: GuideLesson, moment: GuideMoment) {
  const { scene, cue, selected, source, line } = moment;
  const chapter = lesson.scenes.find(item => item.key === scene) ?? lesson.exchanges.find(item => item.scene?.key === scene)?.scene;
  const evidence = lesson.evidence.find(item => item.id === source);
  if (evidence) return evidence.path.split('/').at(-1) + ' · line ' + line;
  const index = chapter?.cues.findIndex(item => item.id === cue) ?? -1;
  const edge = chapter?.cues[index]?.edges.find(item => item.id === selected);
  const object = edge ? edge.label || (edge.from + ' → ' + edge.to) : chapter?.nodes.find(item => item.id === selected)?.label;
  return [chapter?.title, 'Idea ' + (index + 1), object].filter(Boolean).join(' · ');
}

function draftId(props: Props) {
  const { scene, cue, selected, source, line } = props.moment;
  const anchor = props.panel === 'Recall' ? [] : [scene, cue, selected, source, line, props.panel === 'Ask' && props.answer?.id];
  return 'guide-entry:' + JSON.stringify([props.scope, props.panel, ...anchor]);
}

/** An editable suggestion from the prepared chapters. Only an explicit save can pass it to the agent. */
function recap(lesson: GuideLesson) {
  const lines: string[] = [];
  for (const [index, { key }] of lesson.chapters.entries()) {
    const cue = lesson.scenes.find(item => item.key === key)?.cues.at(-1);
    if (!cue) continue;
    const line = (index + 1) + ' · ' + basis[cue.basis] + ' — ' + cue.caption;
    if ([...lines, line].join('\n\n').length <= 2000) lines.push(line);
  }
  return lines.join('\n\n');
}

function Composer(props: Props) {
  const { panel, session, lesson, moment, answer, show, ask, source, jump } = props;
  const key = draftId(props);
  const recall = panel === 'Recall';
  const note = panel === 'Notes';
  const [value, setValue] = useState(() => getCached<string>(key) ?? (recall ? lesson.recall || (props.finished ? recap(lesson) : '') : ''));
  const [saved, setSaved] = useState(false);
  const change = (next: string) => {
    setValue(next);
    setSaved(false);
    setCached(key, next);
  };
  const limit = recall ? 2000 : 3000;
  const label = recall ? 'Save Recall' : note ? 'Save note' : 'Send question';
  const submitted = panel === 'Ask' && session.working && session.pending?.action === 'ask';
  const disabled = session.working || value.length > limit || (recall ? value === lesson.recall : !value.trim());
  const submit = async () => {
    if (disabled || !session.view) return;
    if (!recall && !note) return ask(value.trim(), key);
    const next = await session.save({
      version: session.view.version, moment, recall: recall ? value : lesson.recall,
      notes: note ? [...lesson.notes, { text: value.trim(), moment }] : undefined,
    });
    if (next?.lesson) {
      forgetCached(key);
      setSaved(true);
      if (note) setValue('');
    }
  };
  const suggestion = answer?.takeaway;
  const detour = answer?.scene;
  return <>
    {recall ? <p>{props.finished && !lesson.recall ? 'Edit the suggested recap from the prepared chapters.' : 'Save the short explanation you want to see next time.'} Only saved text goes to the guide on this revision.</p>
      : <div className="pg-anchor">{location(lesson, moment)}</div>}
    {panel === 'Ask' && answer && <div className="pg-answer">
      <strong>{answer.question}</strong>
      <p>{answer.answer}</p>
      {answer.sources.map(id => lesson.evidence.find(item => item.id === id)).map(item => item &&
        <button type="button" className="pg-link" key={item.id} onClick={() => source(item.id)}><FileCode2 />{sourceLabel(item)}</button>)}
      {detour && <button type="button" className="pg-link" onClick={() => jump({
        scene: detour.key, cue: detour.cues[0].id, progress: 0,
      })}>Open walkthrough <ChevronRight /></button>}
      {suggestion && <><blockquote>{suggestion}</blockquote>
        <button className="pg-link" type="button" onClick={() => show('Recall')}>Review for Recall <ChevronRight /></button></>}
    </div>}
    <ThinComposer field={<textarea className="agt-compose__input" aria-label={recall ? 'Recall' : note ? 'Private note' : 'Question'} value={value}
      disabled={session.sending || submitted} placeholder={recall ? 'What changed? What should I check again?' : note ? 'Write a private thought…'
        : answer ? 'Ask a follow-up…' : 'What would you like me to explain?'}
      rows={1} maxLength={limit} onChange={event => change(event.target.value)}
      onKeyDown={event => { if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) { event.preventDefault(); void submit(); } }} />}
      end={<span className="pg-small">{saved ? 'Saved' : recall ? value.length + ' / ' + limit : note ? <><LockKeyhole />Only on this Mac</> : '⌘ Enter to send'}</span>}>
      <Button type="button" size="sm" disabled={disabled} onClick={() => void submit()}>{label}</Button>
    </ThinComposer>
    {recall && suggestion && !value.includes(suggestion) && <button type="button" className="pg-link" disabled={value.length + suggestion.length + 2 > limit}
      onClick={() => change([value, suggestion].filter(Boolean).join('\n\n'))}>Add takeaway from this answer</button>}
    {panel === 'Ask' && <>
      <div className="pg-chips">{[answer ? 'I still don’t get it' : 'Why this approach?', 'Show a smaller example', 'Replay this step'].map(text =>
        <button type="button" key={text} onClick={() => change(value ? value + ' ' + text : text)} disabled={session.working || value.length + text.length + 1 > limit}>{text}</button>)}</div>
      <button type="button" className="pg-link" onClick={() => show('Notes')}><NotebookPen />Write a private note</button>
    </>}
    {note && <>
      <p>Notes stay out of the agent’s context. Open a note to return to its frame.</p>
      {lesson.notes.toReversed().map(({ text, moment }, index) => <button className="pg-item" key={index} type="button" onClick={() => jump(moment)}>
        <span>{text}<small>{location(lesson, moment)}</small></span><ChevronRight /></button>)}
    </>}
    {recall && <>
      <details open><summary>Saved Recall the agent sees</summary><blockquote>{lesson.recall || 'Nothing saved yet.'}</blockquote></details>
      {lesson.exchanges.length > 0 && <details><summary>Takeaways from questions</summary>
        {lesson.exchanges.map(({ id, takeaway }) => <button type="button" className="pg-item" key={id}
          disabled={value.includes(takeaway) || value.length + takeaway.length + 2 > limit}
          onClick={() => change([value, takeaway].filter(Boolean).join('\n\n'))}>{takeaway}<span>+</span></button>)}</details>}
      <button className="pg-link" type="button" onClick={() => show(null)}>Return to frame <ChevronRight /></button>
    </>}
  </>;
}

export default function GuidePanels(props: Props) {
  const { panel, lesson, session, moment, jump, chapter, show, evidence, source } = props;
  const item = lesson.evidence.find(entry => entry.id === evidence);
  let body: ReactNode;
  switch (panel) {
    case 'Map':
      body = <>
        <p>{lesson.question}</p>
        {lesson.chapters.map(({ key, title }, index) => {
          const ready = lesson.scenes.some(scene => scene.key === key);
          return <button type="button" className="pg-item" key={key} aria-current={moment.scene === key} disabled={!ready && session.working} onClick={() => chapter(key)}>
            <b>{index + 1}</b><span>{title}<small>{moment.scene === key ? 'Current chapter' : ready ? 'Ready' : 'Prepare on selection'}</small></span>
            {ready && <Check />}</button>;
        })}
      </>;
      break;
    case 'Questions':
      body = <>
        {lesson.exchanges.length === 0 && <p>Select any box, arrow or code line to ask about it.</p>}
        {lesson.exchanges.toReversed().map(exchange => <button type="button" key={exchange.id} className="pg-item" onClick={() => jump(exchange.moment, exchange)}>
          <span>{exchange.question}<small>{location(lesson, exchange.moment)}</small></span><ChevronRight /></button>)}
        <button type="button" className="pg-link" onClick={() => show('Ask')}>Ask about this frame <ChevronRight /></button>
      </>;
      break;
    case 'Evidence':
      body = <>
        {item && <GuideEvidence source={item} head={lesson.head} draftKey={props.scope} onAsk={props.askLine}
          selectedLine={moment.source === item.id ? moment.line : undefined} onGuideDraft={props.onGuideDraft} />}
        <details open={!item}><summary>Evidence for this PR ({lesson.evidence.length})</summary>
          {lesson.evidence.map(entry => <button type="button" className="pg-item" key={entry.id} aria-current={entry === item} onClick={() => source(entry.id)}>
            <span>{sourceLabel(entry)}<small>{entry.kind} · {entry.path}</small></span><ChevronRight /></button>)}</details>
        {lesson.gaps.length > 0 && <details><summary>Limits of this review</summary>{lesson.gaps.map((gap, index) => <p key={index}>{gap}</p>)}</details>}
      </>;
      break;
    default:
      body = <Composer key={draftId(props)} {...props} />;
  }
  return <aside className="pg-drawer" aria-label={panel}>
    <div className="pg-inline pg-drawer-head"><strong>{panel === 'Ask' ? 'Ask the guide' : panel}</strong>
      <button type="button" className="pg-icon" aria-label="Close panel" onClick={() => show(null)}><X /></button>
    </div>
    <div className="pg-drawer-body" key={panel + (evidence ?? '')}>{body}</div>
  </aside>;
}
