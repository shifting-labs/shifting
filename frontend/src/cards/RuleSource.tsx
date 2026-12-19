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
import { createPortal } from 'react-dom';
import { ArrowUpRight, Workflow } from 'lucide-react';
import { anchorPanel } from '../ReferenceCard';
import { settingsRoute } from '../settings/routes';

/** What a rule did with one item, step by step, from the records Shifting keeps; a step nothing records is left out. */
export type RuleHistory = {
  rule: string;
  /** Every rule names its level, so a rule that only ever suggests reads like any other. */
  level: 'Watch' | 'Suggest' | 'Act';
  steps: { label: 'What happened' | 'Why' | 'What it did' | 'Your answer'; text: string }[];
};

const WIDTH = 300;
const HEAD = 40;
// A step's heading over about two lines of its text, so the panel opens where it fits.
const STEP = 52;

/**
 * The rule behind a card, named small; a click opens what the rule did, and where to switch it off. `children` name it within a sentence
 * instead, in the sentence's own words.
 */
export function RuleSource({ history, children }: { history: RuleHistory; children?: ReactNode }) {
  const [anchor, setAnchor] = useState<DOMRect | null>(null);
  const name = `${history.rule} · ${history.level}`;
  useEffect(() => {
    if (anchor === null) return undefined;
    const close = (event: KeyboardEvent) => { if (event.key === 'Escape') setAnchor(null); };
    window.addEventListener('keydown', close);
    return () => window.removeEventListener('keydown', close);
  }, [anchor]);
  return <>
    <button type="button" className={`rule-source${children === undefined ? '' : ' is-inline'}`} aria-haspopup="dialog" aria-expanded={anchor !== null}
      title={`What ${history.rule} did here`} onClick={event => { event.stopPropagation(); setAnchor(anchor === null ? event.currentTarget.getBoundingClientRect() : null); }}>
      {children ?? <><Workflow size={12} aria-hidden="true" /><span className="rule-source__name">{name}</span></>}
    </button>
    {anchor !== null && createPortal(
      // A portal's clicks still reach the label's React parents, such as a row that opens on click.
      <div className="atn-menu-catcher" onClick={event => { event.stopPropagation(); setAnchor(null); }}>
        <div className="rule-history" role="dialog" aria-label={`What ${history.rule} did`} onClick={event => event.stopPropagation()}
          style={anchorPanel(anchor, WIDTH, HEAD + STEP * history.steps.length, anchor.left)}>
          <div className="rule-history__head"><Workflow size={12} aria-hidden="true" />{name}</div>
          <dl className="rule-history__steps">
            {history.steps.map(step => <div key={step.label} className="rule-history__step"><dt>{step.label}</dt><dd>{step.text}</dd></div>)}
          </dl>
          <a className="rule-history__rules" href={settingsRoute('rules')} onClick={() => setAnchor(null)}>Rules<ArrowUpRight size={12} aria-hidden="true" /></a>
        </div>
      </div>,
      document.body,
    )}
  </>;
}
