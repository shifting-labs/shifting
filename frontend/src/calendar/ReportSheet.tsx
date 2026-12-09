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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Check, CircleCheck, CloudUpload, Copy, Eye, Pencil, RotateCcw, Sparkles, X } from 'lucide-react';
import Avatar from '../Avatar';
import { errorMessage } from '../errorMessage';
import { settingsRoute } from '../settings/routes';
import type { WeeklyReportDto } from '../types';
import { reportBlocks, savedAt, summaryChanged, type Block, type Segment } from './report';
import '../css/calendar.css';

/** The spinning ring the design draws while the Assistant writes. */
export function Spinner(): React.JSX.Element {
  return <span className="cal-spinner" aria-hidden="true" />;
}

/**
 * A span's report over the Calendar's grid: the Assistant's summary over lists read from the record, as it will read or as Markdown to change.
 * Copy as Markdown copies what is shown; nothing is sent anywhere. A change saves as it is typed.
 */
export default function ReportSheet({ report, onClose, onWriteAgain, onSaved }: {
  report: WeeklyReportDto;
  onClose: () => void;
  /** Drafts the week afresh, replacing its text. */
  onWriteAgain: () => Promise<void>;
  onSaved: (report: WeeklyReportDto) => void;
}) {
  const [mode, setMode] = useState<'preview' | 'edit'>('preview');
  const [text, setText] = useState(report.text);
  const [saving, setSaving] = useState(false);
  const [copied, setCopied] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const timer = useRef<number | undefined>(undefined);
  // The text typed but not yet sent; leaving the sheet sends it at once rather than dropping it.
  const pending = useRef<string | null>(null);
  const { span, start, drafting } = report;
  const save = (value: string) => {
    pending.current = null;
    window.bridge.saveReport(span, start, value).then(saved => { onSaved(saved); setSaving(false); },
      (failure: unknown) => { setError(errorMessage(failure)); setSaving(false); });
  };
  useEffect(() => () => {
    window.clearTimeout(timer.current);
    if (pending.current !== null) void window.bridge.saveReport(span, start, pending.current).catch(() => undefined);
  }, [span, start]);
  const change = (value: string) => {
    setText(value);
    setCopied(false);
    setSaving(true);
    setError(null);
    pending.current = value;
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => save(value), 700);
  };
  const edited = text !== report.drafted;
  const again = () => {
    setConfirm(false);
    onWriteAgain().catch((failure: unknown) => setError(errorMessage(failure)));
  };
  const writeAgain = () => {
    if (drafting) return;
    if (edited) setConfirm(true);
    else again();
  };
  const copy = () => {
    void navigator.clipboard.writeText(text).then(() => setCopied(true), (failure: unknown) => setError(errorMessage(failure)));
  };
  const changed = summaryChanged(report, text);
  const editing = mode === 'edit' && !drafting;
  const saveText = error !== null ? `Not saved: ${error}` : drafting ? 'Writing…' : saving ? 'Saving…' : `${edited ? 'Edited · saved ' : 'Saved '}${savedAt(report.savedAt, new Date())}`;
  return (
    <aside className="cal-sheet" aria-label="Report">
      <div className="cal-sheet__head">
        <button type="button" className="cal-sheet__close" title="Close" aria-label="Close" onClick={onClose}><X size={16} aria-hidden="true" /></button>
        <div className={`cal-seg${drafting ? ' is-waiting' : ''}`} role="tablist" aria-label="Report view">
          {([['preview', 'Preview', Eye], ['edit', 'Edit', Pencil]] as const).map(([each, label, Icon]) => (
            <button key={each} type="button" role="tab" aria-selected={mode === each} className="cal-seg__item" onClick={() => { if (!drafting) setMode(each); }}>
              <Icon size={14} aria-hidden="true" />{label}
            </button>
          ))}
        </div>
        <span className="cal-sheet__space" />
        <button type="button" className={`cal-again${drafting ? ' is-waiting' : ''}`} title="Draft it fresh from the record" onClick={writeAgain}>
          <RotateCcw size={14} aria-hidden="true" />Write again
        </button>
        <Button size="sm" type="button" onClick={copy}>
          {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}{copied ? 'Copied' : 'Copy as Markdown'}
        </Button>
      </div>
      {confirm && (
        <div className="cal-sheet__confirm" role="alertdialog" aria-label="Write again">
          <RotateCcw size={14} className="cal-sheet__confirm-icon" aria-hidden="true" />
          <span className="cal-sheet__confirm-text">A fresh draft replaces your changes.</span>
          <button type="button" className="cal-secondary" onClick={() => setConfirm(false)}>Keep mine</button>
          <Button size="sm" type="button" onClick={again}>Write again</Button>
        </div>
      )}
      <div className="cal-sheet__body">
        {editing
          ? <textarea className="cal-sheet__text" aria-label="Report" value={text} spellCheck={false} rows={text.split('\n').length + 2}
            onChange={event => change(event.target.value)} />
          : <div className="cal-report">{reportBlocks(report, text).map((block, index) => <BlockView key={index} block={block} onTryAgain={writeAgain} />)}</div>}
      </div>
      <div className="cal-sheet__foot">
        {changed !== null && !drafting && (
          <span className="cal-sheet__note" title="Drafted from the record on your model. The lists come straight from the record.">
            <Sparkles size={12} aria-hidden="true" />{changed ? 'Summary drafted by the Assistant, changed by you' : 'Summary drafted by the Assistant'}
          </span>
        )}
        <span className="cal-sheet__saved">
          {saving || drafting ? <CloudUpload size={12} aria-hidden="true" /> : <CircleCheck size={12} aria-hidden="true" />}{saveText}
        </span>
      </div>
    </aside>
  );
}

export function BlockView({ block, onTryAgain }: { block: Block; onTryAgain: () => void }): React.JSX.Element {
  const settings = settingsRoute('models');
  switch (block.kind) {
    case 'h1': return <h2 className="cal-report__title">{block.text}</h2>;
    case 'note': return <div className="cal-report__note">{block.text}</div>;
    case 'drafting': return (
      <div className="cal-report__skel">
        <span style={{ width: '96%' }} /><span style={{ width: '88%' }} /><span style={{ width: '54%' }} />
        <span className="cal-report__writing"><Spinner />Writing the summary. You can leave this page; it keeps going.</span>
      </div>
    );
    case 'no-model': return (
      <div className="cal-report__quiet">
        No summary: sign in to a model to have one drafted. <a href={settings} onClick={event => { event.preventDefault(); window.location.hash = settings; }}>Settings</a>
      </div>
    );
    case 'failed': return (
      <div className="cal-report__quiet is-row"><span>The summary couldn’t be drafted.</span><button type="button" className="cal-report__retry" onClick={onTryAgain}>Try again</button></div>
    );
    case 'summary': return (
      <div className="cal-report__p">
        {block.drafted && <span className="cal-report__drafted" title={block.changed ? 'Drafted by the Assistant, changed by you' : 'Drafted by the Assistant'}>
          <Sparkles size={12} aria-hidden="true" />
        </span>}
        {block.bullets
          ? <ul className="cal-report__bullets">{block.lines.map((line, index) => <li key={index}><Segments segments={line} /></li>)}</ul>
          : block.lines.map((line, index) => <p key={index}><Segments segments={line} /></p>)}
      </div>
    );
    case 'p': return <div className="cal-report__p"><Segments segments={block.segments} /></div>;
    case 'h2': return <div className="cal-report__h2"><span>{block.text}</span><span className="cal-report__count">{block.count > 1 ? block.count : ''}</span></div>;
    case 'li': return <div className="cal-report__li"><span className="cal-report__dot" /><span className="cal-report__line"><Segments segments={block.segments} /></span></div>;
  }
}

function Segments({ segments }: { segments: Segment[] }): ReactNode {
  return segments.map((segment, index) => {
    if (segment.kind === 'muted') return <span key={index} className="cal-report__lead">{segment.text}</span>;
    if (segment.kind === 'link') {
      const href = segment.href ?? '';
      return <a key={index} href={href} onClick={event => { event.preventDefault(); void window.bridge.openInAppBrowser(href); }}>{segment.text}</a>;
    }
    if (segment.kind === 'person') return <span key={index} className="cal-person"><Avatar login={segment.text} size={16} className="cal-avatar" />{segment.text}</span>;
    return <span key={index}>{segment.text}</span>;
  });
}
