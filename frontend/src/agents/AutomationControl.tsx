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
import { Check, GitCommitHorizontal, GitMerge, GitPullRequest, LoaderCircle, Lock, MessageSquareCheck, RotateCcw, Wrench, type LucideIcon } from 'lucide-react';
import { useEffect, useId, useRef, useState, type CSSProperties } from 'react';
import '../css/development-automation.css';
import { Chevron } from '../Chevron';
import type { AutomationLevel, DevelopmentAutomationDto, ModelProviderDto } from '../types';
import { providerAvailable } from '../settings/model';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { AUTOMATION_LEVELS } from './contracts';
import { AUTOMATION_STEPS, levelIndex, levelTitle, type StepStatus } from './developmentAutomation';

export function CiProviderSelect({ value, providers, disabled, onChange }: {
  value: string | null;
  providers: ModelProviderDto[];
  disabled?: boolean;
  onChange: (value: string | null) => void;
}) {
  const id = useId();
  const supported = providers.filter(provider => provider.capabilities.permissionPolicies.includes('CI_AUTOFIX'));
  const selected = supported.find(provider => provider.id === value);
  return <div className="agt-automation-ci">
    <label htmlFor={id}>CI repair agent</label>
    <select id={id} value={value ?? ''} disabled={disabled} onChange={event => onChange(event.target.value || null)}>
      <option value="">Same agent as development</option>
      {value !== null && selected === undefined && <option value={value}>{value} · Unavailable</option>}
      {supported.map(provider => <option key={provider.id} value={provider.id}>
        {provider.label}{providerAvailable(provider.readiness) ? '' : ' · Unavailable'}
      </option>)}
    </select>
    {value !== null && selected === undefined && <small>This agent does not support CI Autofix.</small>}
    {selected !== undefined && !providerAvailable(selected.readiness) && <small>{selected.diagnostic}</small>}
  </div>;
}

const ICONS: Record<AutomationLevel, LucideIcon> = {
  COMMIT: GitCommitHorizontal,
  DRAFT_PR: GitPullRequest,
  CI_FIX: Wrench,
  REVIEW_FIX: MessageSquareCheck,
  MERGE: GitMerge,
};

export function StepIcon({ level, size = 14 }: { level: AutomationLevel; size?: number }) {
  const Icon = ICONS[level];
  return <Icon size={size} aria-hidden="true" />;
}

/**
 * The scale as one slider. A native range input lies over the drawn track, so dragging, clicking a stop
 * and the arrow keys all come from the platform; its thumb is as wide as the track's end insets, which
 * puts each value exactly under its drawn stop.
 */
export function AutomationSlider({ value, onChange }: {
  value: AutomationLevel;
  onChange?: (level: AutomationLevel) => void;
}) {
  // Every task publishes at least a draft PR; only a task that started at Commit, such as one on someone else's PR, shows that stop.
  const levels = value === 'COMMIT' ? AUTOMATION_LEVELS : AUTOMATION_LEVELS.slice(1);
  const index = levels.indexOf(value);
  const last = levels.length - 1;
  const locked = onChange === undefined;
  return <div className={`agt-auto-slider${locked ? ' is-locked' : ''}`}
    style={{ '--stop': index, '--stops': last, '--end': index === last ? 1 : 0 } as CSSProperties}>
    <span className="agt-auto-slider__fill" />
    {levels.map((level, stop) => stop !== index && <span key={level}
      className={`agt-auto-slider__dot${stop < index ? ' is-filled' : ''}`} style={{ '--i': stop } as CSSProperties} />)}
    <span className="agt-auto-slider__knob">{locked ? <Lock size={14} aria-hidden="true" /> : <StepIcon level={value} />}</span>
    <input type="range" min={0} max={last} step={1} value={index} disabled={locked}
      aria-label="Automation" aria-valuetext={levelTitle(value)}
      onChange={event => onChange?.(levels[Number(event.target.value)])} />
  </div>;
}

/** What automation is doing now, as one pill whose square at the end stops it. */
export function AutomationPill({ label, title, tone, stopLabel, stopTitle, stopDisabled, onStop }: {
  label: string;
  title?: string;
  tone: 'blue' | 'amber';
  stopLabel: string;
  stopTitle: string;
  stopDisabled: boolean;
  onStop: () => void;
}) {
  return <span className={`agt-auto-pill is-${tone}`}>
    <span className="agt-auto-pill__label" role="status" title={title}><span className="sh-spinner is-spinning"><LoaderCircle className="agt-auto-pill__spin" size={12} aria-hidden="true" /></span>{label}</span>
    <button type="button" className="agt-auto-pill__stop" aria-label={stopLabel} title={stopTitle} disabled={stopDisabled} onClick={onStop}>
      <span aria-hidden="true" />
    </button>
  </span>;
}

/** A step's icon on a tile coloured by its status; the hover text says the status in words. */
function StepTile({ level, status }: { level: AutomationLevel; status?: StepStatus }) {
  return <span className={`agt-auto-chip__step${status === undefined ? '' : ` is-${status.state}`}`}
    title={status === undefined ? undefined : `${levelTitle(level)} · ${status.note}`}>
    <StepIcon level={level} size={status === undefined ? 16 : 14} />
  </span>;
}

/**
 * A composer's automation: one icon per step that is on. A new task's opens the list of steps, where one brings every step before it along;
 * a started task's automation is fixed, so its icons carry each step's status and its list says it in words.
 */
export function AutomationControl({ value, defaultValue, disabled = false, status, onChange }: {
  value: DevelopmentAutomationDto;
  /** The Settings default that reset returns to. */
  defaultValue?: DevelopmentAutomationDto;
  disabled?: boolean;
  status?: Partial<Record<AutomationLevel, StepStatus>>;
  onChange?: (value: DevelopmentAutomationDto) => void;
}) {
  const [open, setOpen] = useState(false);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss<HTMLDivElement>(event => {
    setOpen(false);
    if (event.type === 'keydown') triggerRef.current?.focus();
  }, false, open);
  const cardId = useId();
  const locked = onChange === undefined;
  const title = levelTitle(value.level);
  const last = levelIndex(value.level);
  useEffect(() => { if (open) ref.current?.querySelector<HTMLInputElement>('input:checked')?.focus(); }, [open, ref]);
  return <div ref={ref} className="agt-auto" onMouseDown={event => event.stopPropagation()}>
    <button ref={triggerRef} type="button" className={`agt-compose__chip agt-auto-chip${locked ? ' is-locked' : ''}`}
      aria-label={`Automation: ${title}`} title={title} aria-expanded={open} aria-controls={open ? cardId : undefined}
      disabled={disabled} onClick={() => setOpen(current => !current)}>
      {AUTOMATION_STEPS.slice(0, last + 1).map(step => <StepTile key={step.level} level={step.level} status={status?.[step.level]} />)}
      {!locked && <Chevron open size={12} />}
    </button>
    {open && <div id={cardId} className="agt-auto-card" role={locked ? 'group' : 'radiogroup'} aria-label="Automation">
      {AUTOMATION_STEPS.map((step, index) => locked
        ? index <= last && <div key={step.level} className="agt-auto-card__row is-on" title={step.description}>
          <StepTile level={step.level} status={status?.[step.level]} /><span>{step.title}</span><span className="agt-auto-card__note">{status?.[step.level]?.note}</span>
        </div>
        : <label key={step.level} className={`agt-auto-card__row${index <= last ? ' is-on' : ''}`} title={step.description}>
          {/* Every task publishes at least a draft PR; only one that already stops at Commit, such as on someone else's PR, can go back to it. */}
          <input type="radio" name={cardId} aria-label={step.title} checked={step.level === value.level} disabled={step.level === 'COMMIT' && value.level !== 'COMMIT'}
            onChange={() => onChange({ ...value, level: step.level })} />
          <StepIcon level={step.level} size={16} /><span>{step.title}</span>{index <= last && <Check size={16} className="agt-auto-card__check" aria-hidden="true" />}
        </label>)}
      {!locked && defaultValue !== undefined && defaultValue.level !== value.level && <button type="button" className="agt-auto-card__reset"
        onClick={() => onChange({ ...value, level: defaultValue.level })}><RotateCcw size={16} aria-hidden="true" />Reset to default</button>}
    </div>}
  </div>;
}
