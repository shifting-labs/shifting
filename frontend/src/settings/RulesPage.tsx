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
import { Fragment, useCallback, useEffect, useRef, useState } from 'react';
import { Check, CircleSlash, Clock, Eye, Minus, Pencil, PencilLine, ShieldCheck, X } from 'lucide-react';
import { plural, shortDate } from '@shifting/ui/displayText';
import type { BriefRulesDto, BuiltInRuleDto } from '../artifacts/contracts';
import { errorMessage } from '../errorMessage';
import AddRuleDialog, { changeStandards, FOLLOWERS, instructionName, RULE_EVENTS, RULE_KINDS, ruleLines, type RuleKind, type RuleWorkspace } from '../rules/AddRuleDialog';
import { useAsyncAction } from '../useAsyncAction';
import type {
  AgentRuleAction, AgentRuleAgreement, AgentRuleDefinitionDto, AgentRuleDto, AgentRuleLevel, AgentRuleMode, AgentRuleRunDto, AgentRuleVerdict,
  AgentSkillDto, AgentSkillInput, AgentSkillScope, AssistantDecisionLevel, AssistantDecisionRecordDto, AssistantPermissionsDto,
} from '../types';
import { AddAction, Badge, Dialog, Segmented, SelectPill, SettingsCard, SettingsRow, Toggle, type PillOption, type SegmentedOption } from './primitives';
import { settingsRoute } from './routes';

const RULE_ACTIONS: Record<AgentRuleAction, string> = {
  REVIEW: 'Reviews the pull request',
  TASK: 'Starts a task',
  REBASE: 'Rebases the branch',
  BACKPORT: 'Prepares the backport',
  ALLOW: 'Allows the matching request once',
  MERGE: 'Merges your approved pull request when checks pass',
  FIX: 'Sends the fix to your pull request’s task',
  CHECK: 'Checks the task’s work against your rules and sends back what fails',
};

/** What a built-in rule's row says it does, shorter than the Activate dialog's words. */
const BUILT_IN_DOES: Partial<Record<AgentRuleAction, string>> = {
  REVIEW: 'prepares a review, drafts only',
  TASK: 'starts a task that commits on this Mac',
  MERGE: 'merges it',
  FIX: 'hands the fix to its task',
  CHECK: 'sends back what breaks your rules',
};

/** The built-in rules that are Shifting's own behavior rather than rule files, in the order the page lists them. */
const BEHAVIORS: { key: 'todayPicks' | 'readAsks' | 'decideForMe' | 'quietFinishes'; title: string; subtitle: string }[] = [
  { key: 'todayPicks', title: 'Today’s picks', subtitle: 'Each morning · picks a few things to do first' },
  { key: 'readAsks', title: 'Read what people ask', subtitle: 'Someone asks, mentions you or replies · says whether it needs you and drafts the reply' },
  { key: 'decideForMe', title: 'Decide for me', subtitle: 'A task asks you something · answers as you would, as far as each kind goes' },
  { key: 'quietFinishes', title: 'Quiet finishes', subtitle: 'A task ends with nothing for you · sends no alert' },
];

const DECISION_KINDS: Record<string, string> = {
  PUSH: 'Pushes', PR_DESCRIPTION: 'PR title and description edits', REVIEW_REPLIES: 'Review replies', CLOSE: 'Closing the task’s PR', REPLACE: 'Moving the task’s PR',
  QUESTION: 'Question cards', GO_ON: 'Questions to go on', CHOICE: 'Choices at a turn’s end', COMMAND: 'Commands', FILE_CHANGE: 'File changes', OTHER: 'Other cards',
};
const DECISION_LEVELS: SegmentedOption<AssistantDecisionLevel>[] = [{ value: 'WATCH', label: 'Watch' }, { value: 'SUGGEST', label: 'Suggest' }, { value: 'ACT', label: 'Act' }];

/** The levels a kind can stand at; one the Assistant cannot carry out stops at Suggest. */
export function decisionLevels(cap: AssistantDecisionLevel): SegmentedOption<AssistantDecisionLevel>[] {
  return DECISION_LEVELS.slice(0, DECISION_LEVELS.findIndex(level => level.value === cap) + 1);
}

/** What happened for a kind, as counts with their sentence on hover; nothing for what has not happened. */
export function decisionCounts(record: AssistantDecisionRecordDto): { mark?: 'acted' | 'wrong'; text: string; title: string }[] {
  return [
    ...record.acted > 0 ? [{ mark: 'acted' as const, text: `${record.acted}`, title: `Decided for you ${plural(record.acted, 'time')}` }] : [],
    ...record.wrong > 0 ? [{ mark: 'wrong' as const, text: `${record.wrong}`, title: `You marked ${plural(record.wrong, 'answer')} wrong` }] : [],
    ...record.compared > 0 ? [{ text: `${record.agreed}/${record.compared}`, title: `Its pick matched your own answer ${record.agreed} of ${plural(record.compared, 'time')}` }] : [],
  ];
}

const RULE_AGREEMENTS: Record<AgentRuleAgreement, string> = {
  REVIEWED: 'you review it',
  STARTED_TASK: 'you start a task on it',
  UPDATED_BRANCH: 'you update its branch',
  OPENED_BACKPORT: 'you open its backport',
  ALLOWED: 'you allow the request',
  MERGED: 'you merge the pull request',
  ASKED_FOR_CHANGES: 'you ask it for changes',
};

/** A rule's level as its drop-down offers it, with what each means; the same levels Decide for me uses, so every rule reads alike. */
type RuleLevel = 'OFF' | AgentRuleMode;
const LEVELS: Record<RuleLevel, { label: string; means: string }> = {
  OFF: { label: 'Off', means: 'Paused: records nothing, does nothing' },
  OBSERVE: { label: 'Watch', means: 'Only records what it would have done' },
  SUGGEST: { label: 'Suggest', means: 'Prepares the work for you to check' },
  AUTO: { label: 'Act', means: 'Does it on its own; you confirm first' },
};
/** The actions a rule can be activated for. */
const ACTIVATABLE: AgentRuleAction[] = ['REVIEW', 'MERGE', 'ALLOW', 'FIX', 'CHECK'];
const MOVE_UP_RUNS = 10;

/**
 * The levels a rule can reach: Suggest when its work stops before publishing, Act when its action can be authorized. While it watches,
 * Suggest opens once its record earns it, and until then says how far along it is.
 */
export function ruleLevels(rule: AgentRuleDto): PillOption[] {
  const suggests = rule.rule.action === 'REVIEW' || rule.rule.action === 'TASK' && rule.rule.event === 'ISSUE_ASSIGNED';
  const levels: RuleLevel[] = ['OFF', 'OBSERVE', ...suggests ? ['SUGGEST' as const] : [], ...ACTIVATABLE.includes(rule.rule.action) ? ['AUTO' as const] : []];
  const answered = rule.agreed + rule.edited + rule.disagreed;
  const progress = rule.answeredSince < MOVE_UP_RUNS ? `${rule.answeredSince} of ${MOVE_UP_RUNS} so far` : `${Math.round(rule.agreed * 100 / Math.max(answered, 1))}% agree so far`;
  return levels.map(level => level === 'SUGGEST' && !rule.suggestable
    ? { value: level, label: LEVELS[level].label, disabled: true, description: `After ${MOVE_UP_RUNS} answered runs, 80% agreeing · ${progress}` }
    : { value: level, label: LEVELS[level].label, description: LEVELS[level].means });
}

const VERDICTS: Record<AgentRuleVerdict, { label: string; icon: typeof Check }> = {
  AGREED: { label: 'You agreed', icon: Check },
  EDITED: { label: 'You changed it first', icon: PencilLine },
  DISAGREED: { label: 'You did not, in time', icon: Minus },
  PENDING: { label: 'Waiting for you', icon: Clock },
};

/** How a run shows in the record: what the user did, or why a suggestion had nothing to judge; a run that only watched says why beside it. */
const shown = (run: AgentRuleRunDto): { label: string; icon: typeof Check; tone: string } => run.authorization !== null
  ? { label: `${run.outcome?.toLowerCase().replaceAll('_', ' ') ?? (run.skipped === null ? 'Recorded' : 'Skipped')}${run.skipped === null ? '' : `: ${run.skipped}`} under ${run.authorization.ruleName}`,
    icon: ShieldCheck, tone: 'automatic' }
  : run.skipped !== null && run.suggestion
  ? { label: run.skipped, icon: CircleSlash, tone: 'skipped' }
  // A suggestion is turned down by Dismiss or by leaving it, not only by its time passing.
  : { ...VERDICTS[run.verdict], ...(run.suggestion && run.verdict === 'DISAGREED' ? { label: 'You did not take it' } : {}),
    ...(run.skipped !== null ? { label: `${VERDICTS[run.verdict].label} · ${run.skipped}` } : {}), tone: run.verdict.toLowerCase() };

// Narrower than the built-in Prepare reviews, so the example is a rule worth adding beside it.
const EXAMPLE = `---
name: Review storage changes
when: review-requested
paths: src/storage/**
does: review
agrees-when: reviewed
---
Check migrations and locking first. Draft comments only.`;

/** Where a rule applies beyond its event, in the order its header names them. */
function filters(rule: AgentRuleDefinitionDto): string {
  return [
    rule.repositories.length > 0 ? `in ${rule.repositories.join(', ')}` : '',
    rule.paths.length > 0 ? `touching ${rule.paths.join(', ')}` : '',
    rule.labels.length > 0 ? `labeled ${rule.labels.join(', ')}` : '',
    rule.authors.length > 0 ? `by ${rule.authors.join(', ')}` : '',
    rule.hosts.length > 0 ? `hosts ${rule.hosts.join(', ')}` : '',
    rule.operations.length > 0 ? `operations ${rule.operations.join(', ')}` : '',
    rule.ownedLines ? 'your changed lines only' : '',
  ].filter(part => part !== '').join(' · ');
}

/** "12 runs · 83% agree", out of the runs you answered; nothing before the first run. */
function record(rule: AgentRuleDto): string {
  if (rule.runs === 0) return '';
  if (rule.mode === 'AUTO') return plural(rule.runs, 'run');
  const answered = rule.agreed + rule.edited + rule.disagreed;
  return answered === 0 ? plural(rule.runs, 'run') : `${plural(rule.runs, 'run')} · ${Math.round(rule.agreed * 100 / answered)}% agree`;
}

/** The rule an Assistant card's Review and activate opened this page for: `#/settings/agents/rules?activate=<id>`. */
function askedToActivate(): string | null {
  return new URLSearchParams(window.location.hash.split('?')[1] ?? '').get('activate');
}

/**
 * Every rule the user gives Shifting, by what it is for: jobs the Assistant does when something happens, what makes a pull request good,
 * and how agents should work. One Add a rule dialog adds each kind.
 */
export default function RulesPage({ rules, skills, workspaces, busy, error, onCheck, onRecord, onSave, onActivate, onLevel, onRemove, onSkillSave, onSkillToggle,
  onSkillRemove, onAdded }: {
  rules: AgentRuleDto[];
  skills: AgentSkillDto[];
  /** The watched repositories, which a pull request rule can apply to alone; keep the array stable, since a new one reads the rules again. */
  workspaces: RuleWorkspace[];
  busy: boolean;
  error: string | null;
  /** What a text says as a rule, or a rejection saying why it is not one. */
  onCheck: (text: string) => Promise<AgentRuleDefinitionDto>;
  onRecord: (id: string) => Promise<AgentRuleRunDto[]>;
  onSave: (text: string, id: string | null) => Promise<void>;
  onActivate: (rule: AgentRuleDto) => Promise<void>;
  /** Off, Watch or Suggest as picked; Act opens the Activate dialog instead. */
  onLevel: (rule: AgentRuleDto, level: AgentRuleLevel) => void;
  onRemove: (rule: AgentRuleDto) => void;
  onSkillSave: (input: AgentSkillInput, id: string) => Promise<void>;
  onSkillToggle: (skill: AgentSkillDto) => void;
  onSkillRemove: (skill: AgentSkillDto) => void;
  /** A rule of this kind was added, so its list is read again. */
  onAdded: (kind: RuleKind) => void;
}) {
  const [adding, setAdding] = useState<RuleKind | null>(null);
  const [standardsRead, setStandardsRead] = useState(0);
  const [instruction, setInstruction] = useState<AgentSkillDto | null>(null);
  const [activating, setActivating] = useState<AgentRuleDto | null>(null);
  const [asked, setAsked] = useState(askedToActivate);
  useEffect(() => {
    const read = () => setAsked(askedToActivate());
    window.addEventListener('hashchange', read);
    return () => window.removeEventListener('hashchange', read);
  }, []);
  // A rule a card asked about opens once the rules are read, unless it is active already.
  const reviewing = activating ?? rules.find(rule => rule.id === asked && rule.mode !== 'AUTO') ?? null;
  const closeActivation = () => {
    setActivating(null);
    if (asked === null) return;
    setAsked(null);
    // Without the request in the address, the card's next Review and activate opens the dialog again.
    window.history.replaceState(null, '', settingsRoute('rules'));
  };
  const [editing, setEditing] = useState<AgentRuleDto | 'new' | null>(null);
  const [runs, setRuns] = useState<AgentRuleRunDto[]>([]);
  // The record of the rule whose box is open, so a slow read for a box since closed does not fill the next one.
  const opened = useRef<string | null>(null);
  const edit = (rule: AgentRuleDto) => {
    opened.current = rule.id;
    setRuns([]);
    setEditing(rule);
    onRecord(rule.id).then(read => { if (opened.current === rule.id) setRuns(read); }, () => undefined);
  };
  const close = () => {
    opened.current = null;
    setEditing(null);
  };
  // Act is never one click: from any other level, Off included, it opens the dialog that shows what the rule may do.
  const pick = (rule: AgentRuleDto, level: string) => {
    if (level === (rule.paused ? 'OFF' : rule.mode)) return;
    if (level === 'AUTO') setActivating(rule);
    else onLevel(rule, level === 'OBSERVE' ? 'WATCH' : level === 'SUGGEST' ? 'SUGGEST' : 'OFF');
  };
  const row = (rule: AgentRuleDto) => {
    const level: RuleLevel = rule.paused ? 'OFF' : rule.mode;
    return <SettingsRow key={rule.id} title={rule.rule.name} badge={rule.builtIn ? <Badge>Built in</Badge> : undefined}
      subtitle={[RULE_EVENTS[rule.rule.event], rule.builtIn ? BUILT_IN_DOES[rule.rule.action] ?? '' : '', record(rule)].filter(part => part !== '').join(' · ')}>
      <Button variant="ghost" type="button" className="setw-btn is-quiet" aria-label={`${rule.builtIn ? 'View' : 'Edit'} ${rule.rule.name}`} disabled={busy} onClick={() => edit(rule)}>
        {rule.builtIn ? <Eye size={12} /> : <Pencil size={12} />}<span>{rule.builtIn ? 'View' : 'Edit'}</span>
      </Button>
      <SelectPill quiet wide ariaLabel={`${rule.rule.name} level`} value={level} label={LEVELS[level].label} disabled={busy}
        icon={level === 'AUTO' ? <ShieldCheck size={12} aria-hidden="true" /> : undefined} options={ruleLevels(rule)} onSelect={choice => pick(rule, choice)} />
    </SettingsRow>;
  };

  return (
    <div className="setw-page">
      <h1>Rules</h1>
      {error !== null && <div className="setw-error" role="alert">{error}</div>}

      <section aria-label={RULE_KINDS.act.title}>
        <div className="setw-section"><span className="setw-section-title">{RULE_KINDS.act.title}</span>
          <span className="setw-section-note">When something happens, it does a job</span></div>
        <SettingsCard footer={<AddAction label="Add a rule" onClick={() => setAdding('act')} />}>
          <BuiltInBehaviors />
          {rules.filter(rule => rule.builtIn).map(row)}
          {rules.filter(rule => !rule.builtIn).map(row)}
        </SettingsCard>
        <div className="setw-footnote">New rules start at Watch. Suggestions never activate themselves; only you can authorize a rule.</div>
      </section>

      <section aria-label={RULE_KINDS.good.title}>
        <div className="setw-section"><span className="setw-section-title">{RULE_KINDS.good.title}</span>
          <span className="setw-section-note">The Brief checks each one</span></div>
        <SettingsCard footer={<AddAction label="Add a rule" onClick={() => setAdding('good')} />}>
          <Standards workspaces={workspaces} read={standardsRead} busy={busy} />
        </SettingsCard>
        <div className="setw-footnote">A pull request that breaks one is Not good. Counts from the next brief you write.</div>
      </section>

      <section aria-label={RULE_KINDS.work.title}>
        <div className="setw-section"><span className="setw-section-title">{RULE_KINDS.work.title}</span>
          <span className="setw-section-note">Agents and the Assistant follow these</span></div>
        <SettingsCard footer={<AddAction label="Add a rule" onClick={() => setAdding('work')} />}>
          {skills.map(skill => <SettingsRow key={skill.id} title={skill.name} badge={skill.builtIn ? <Badge>Built in</Badge> : undefined}
            subtitle={FOLLOWERS[skill.scope].row}>
            <Button variant="ghost" type="button" className="setw-btn is-quiet" aria-label={`${skill.builtIn ? 'View' : 'Edit'} ${skill.name}`} disabled={busy}
              onClick={() => setInstruction(skill)}>
              {skill.builtIn ? <Eye size={12} /> : <Pencil size={12} />}<span>{skill.builtIn ? 'View' : 'Edit'}</span>
            </Button>
            <Toggle on={skill.enabled} label={`Enable ${skill.name}`} disabled={busy} onChange={() => onSkillToggle(skill)} />
          </SettingsRow>)}
        </SettingsCard>
        <div className="setw-footnote">Applies from the next turn · a running turn keeps its instructions</div>
      </section>

      {adding !== null && <AddRuleDialog kind={adding} workspaces={workspaces} onClose={() => setAdding(null)}
        onPaste={() => { setAdding(null); setEditing('new'); }}
        onSaved={kind => { if (kind === 'good') setStandardsRead(count => count + 1); else onAdded(kind); }} />}
      {instruction !== null && <InstructionDialog skill={instruction} onCancel={() => setInstruction(null)}
        onSave={async input => { await onSkillSave(input, instruction.id); setInstruction(null); }}
        onRemove={() => { setInstruction(null); onSkillRemove(instruction); }} />}
      {reviewing !== null && <ActivateRule rule={reviewing} onCancel={closeActivation}
        onActivate={async () => { await onActivate(reviewing); closeActivation(); }} />}

      {editing !== null && (
        <RuleDialog
          rule={editing === 'new' ? null : editing}
          runs={editing === 'new' ? [] : runs}
          onCheck={onCheck}
          onCancel={close}
          onSave={async text => { await onSave(text, editing === 'new' ? null : editing.id); close(); }}
          onRemove={editing === 'new' || editing.builtIn ? undefined : () => { close(); onRemove(editing); }}
        />
      )}
    </div>
  );
}

/** Today's picks, Read what people ask, Decide for me and Quiet finishes: the Assistant's own switches, read and saved here. */
function BuiltInBehaviors() {
  const [value, setValue] = useState<AssistantPermissionsDto | null>(null);
  const [records, setRecords] = useState<AssistantDecisionRecordDto[]>([]);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const fail = useCallback((failure: unknown) => setProblem(errorMessage(failure)), []);

  useEffect(() => {
    let current = true;
    void window.bridge.getAssistantPermissions().then(next => { if (current) setValue(next); }).catch(fail);
    void window.bridge.getAssistantDecisions?.().then(next => { if (current) setRecords(next); }).catch((): void => undefined);
    return () => { current = false; };
  }, [fail]);

  if (value === null) return problem === null ? <div className="setw-row-empty">Loading the built-in rules…</div> : <div className="setw-error" role="alert">{problem}</div>;
  const save = (next: AssistantPermissionsDto) => {
    setBusy(true);
    setProblem(null);
    window.bridge.saveAssistantPermissions(next).then(setValue).catch(fail).finally(() => setBusy(false));
  };
  const move = (kind: string, level: AssistantDecisionLevel) => {
    const moving = window.bridge.moveAssistantDecision;
    if (moving === undefined || busy) return;
    setBusy(true);
    moving(kind, level).then(setRecords).catch(fail).finally(() => setBusy(false));
  };
  return <>
    {problem !== null && <div className="setw-error" role="alert">{problem}</div>}
    {BEHAVIORS.map(behavior => <Fragment key={behavior.key}>
      <SettingsRow title={behavior.title} badge={<Badge>Built in</Badge>} subtitle={behavior.subtitle}>
        <SelectPill quiet wide ariaLabel={`Run ${behavior.title}`} value={value[behavior.key] ? 'on' : 'off'} label={value[behavior.key] ? 'On' : 'Off'}
          disabled={busy} options={[{ value: 'on', label: 'On', description: 'Runs as described' }, { value: 'off', label: 'Off', description: 'Turned off' }]}
          onSelect={choice => save({ ...value, [behavior.key]: choice === 'on' })} />
      </SettingsRow>
      {behavior.key === 'decideForMe' && value.decideForMe && records.length > 0 && <div className="setw-decide-kinds">
        {records.map(record => {
          const name = DECISION_KINDS[record.kind] ?? record.kind;
          const counts = decisionCounts(record);
          return <SettingsRow key={record.kind} title={name} badge={record.ready ? <Badge>Ready to move up</Badge> : undefined}
            subtitle={counts.length === 0 ? undefined : <span className="setw-decide-counts">
              {counts.map(count => <span key={count.title} title={count.title}>
                {count.mark === 'acted' ? <Check size={12} aria-hidden="true" /> : count.mark === 'wrong' ? <X size={12} aria-hidden="true" /> : null}{count.text}</span>)}
            </span>}>
            <Segmented label={`${name}: how far the Assistant goes`} value={record.level} options={decisionLevels(record.cap)} onChange={level => move(record.kind, level)} />
          </SettingsRow>;
        })}
      </div>}
    </Fragment>)}
  </>;
}

function RuleDialog({ rule, runs, onCheck, onSave, onCancel, onRemove }: {
  rule: AgentRuleDto | null;
  runs: AgentRuleRunDto[];
  onCheck: (text: string) => Promise<AgentRuleDefinitionDto>;
  onSave: (text: string) => Promise<void>;
  onCancel: () => void;
  onRemove?: () => void;
}) {
  // A built-in rule's text is Shifting's, so its box shows what the rule says and its record, and saves nothing.
  const fixed = rule !== null && rule.builtIn;
  const [text, setText] = useState(rule?.text ?? '');
  const [checked, setChecked] = useState<AgentRuleDefinitionDto | null>(rule !== null && rule.builtIn ? rule.rule : null);
  const [problem, setProblem] = useState<string | null>(null);
  // A reply to an older text would describe what is no longer in the box, so only the latest text's reply is shown.
  const latest = useRef(text);
  const { busy, error, run } = useAsyncAction();
  const ready = !busy && text.trim() !== '';
  const check = () => {
    setProblem(null);
    const asked = text;
    onCheck(asked).then(
      definition => { if (latest.current === asked) setChecked(definition); },
      (cause: unknown) => { if (latest.current === asked) { setChecked(null); setProblem(errorMessage(cause)); } },
    );
  };

  return (
    <Dialog
      title={fixed ? 'Built-in rule' : rule === null ? 'Paste a rule' : 'Edit rule'}
      confirmLabel={fixed ? 'Done' : 'Save rule'}
      confirmDisabled={!fixed && !ready}
      destructive={onRemove === undefined ? undefined : (
        <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy} onClick={onRemove}>Remove rule</Button>
      )}
      onConfirm={() => { if (fixed) onCancel(); else if (ready) void run(() => onSave(text)); }}
      onCancel={() => { if (!busy) onCancel(); }}
    >
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
      <textarea
        className="setw-rule-text"
        rows={12}
        value={text}
        disabled={busy}
        readOnly={fixed}
        aria-label="Rule text"
        maxLength={20000}
        placeholder={EXAMPLE}
        onChange={event => { latest.current = event.target.value; setText(event.target.value); setChecked(null); setProblem(null); }}
      />
      <div className="setw-rule-actions">
        {!fixed && <Button variant="outline" type="button" className="setw-btn" disabled={!ready} onClick={check}>Check rule</Button>}
      </div>
      {problem !== null && <div className="setw-error" role="alert">{problem}</div>}
      {checked !== null && (
        <div className="setw-rule-check" role="status" aria-label="What the rule says">
          <div className="setw-rule-name">{checked.name}</div>
          <div>When: {RULE_EVENTS[checked.event]}{filters(checked) === '' ? '' : ` · ${filters(checked)}`}</div>
          <div>Does: {RULE_ACTIONS[checked.action]}</div>
          <div>Agrees when {RULE_AGREEMENTS[checked.agreement]} within {checked.withinDays} days</div>
        </div>
      )}
      {rule !== null && runs.length > 0 && (
        <div className="setw-rule-record" aria-label="Record">
          <div className="setw-rule-record-title">Record since {shortDate(rule.recordSince)}</div>
          {runs.map(run => {
            const verdict = shown(run);
            return (
              <div key={`${run.subject} ${run.occurredAt}`} className="setw-rule-run">
                <span className={`setw-rule-run-verdict is-${verdict.tone}`} role="img" aria-label={verdict.label} title={verdict.label}>
                  <verdict.icon size={12} />
                </span>
                <span className="setw-rule-run-subject">{run.subject}</span>
                <span className="setw-rule-run-title">{run.title}{run.authorization !== null && <span className="setw-rule-run-outcome">{verdict.label}</span>}</span>
                <span className="setw-rule-run-date">{shortDate(run.occurredAt)}</span>
              </div>
            );
          })}
        </div>
      )}
      <div className="setw-dialog-hint">
        {fixed ? 'Shifting ships this rule. Set its level to Off to stop it; to change what it does, write your own rule.'
          : rule === null ? 'A saved rule starts at Watch' : rule.mode === 'AUTO' ? 'Editing an active rule returns it to Watch. Review and activate the saved revision again.' : 'A changed header starts a new record at Watch; a new name or new instructions keep it'}
      </div>
    </Dialog>
  );
}

function ActivateRule({ rule, onActivate, onCancel }: { rule: AgentRuleDto; onActivate: () => Promise<void>; onCancel: () => void }) {
  const { busy, error, run } = useAsyncAction();
  return <Dialog title="Activate rule" confirmLabel={busy ? 'Activating…' : 'Activate rule'} confirmDisabled={busy}
    onConfirm={() => { if (!busy) void run(onActivate); }} onCancel={() => { if (!busy) onCancel(); }}>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <div className="setw-rule-check" aria-label="Authorization scope">
      <div className="setw-rule-name">{rule.rule.name}</div>
      <div>When: {RULE_EVENTS[rule.rule.event]}</div>
      <div>Scope: {filters(rule.rule) || 'All matching repositories'}</div>
      <div>Authorizes: {RULE_ACTIONS[rule.rule.action]}</div>
      {rule.rule.body.trim() !== '' && <div className="setw-rule-instructions">
        <div className="setw-rule-name">{rule.rule.action === 'REVIEW' ? 'Review instructions' : rule.rule.action === 'FIX' || rule.rule.action === 'CHECK' ? 'Fix instructions'
          : 'Notes (not enforced)'}</div>
        {rule.rule.body}
      </div>}
      {rule.rule.action !== 'REVIEW' && <div>Only the event and scope shown here control automatic actions. Conditions written in notes are not enforced.</div>}
      {rule.rule.action === 'REVIEW' && <div>Prepares a review. Posting or approving still requires a separate action.</div>}
      {rule.rule.action === 'MERGE' && <div>Rechecks ownership, approval, checks and the current head before merging.</div>}
      {rule.rule.action === 'ALLOW' && <div>Allows only the listed operation and exact hosts for each matching request.</div>}
      {rule.rule.action === 'FIX' && <div>Rechecks the chore before sending it. The task still asks before it pushes, unless Decide for me allows pushes.</div>}
      {rule.rule.action === 'CHECK' && <div>Writes the task’s brief by your pull request rules and sends back the rules it breaks, twice at most for each task.
        The task still asks before it pushes, unless Decide for me allows pushes.</div>}
    </div>
    <div className="setw-dialog-hint">Matching actions run without another approval card. Their results include this rule’s name. Set it to Off at any time.</div>
  </Dialog>;
}

/** One rule a brief judges by, and the list it is kept in. */
type Standard = { text: string; workspaceId: string; everywhere: boolean; scope: string };

/** The rules a brief judges pull requests by: those for every repository first, then each watched repository's own. */
function Standards({ workspaces, read, busy }: { workspaces: RuleWorkspace[]; read: number; busy: boolean }) {
  const [lists, setLists] = useState<Record<string, BriefRulesDto> | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [editing, setEditing] = useState<Standard | null>(null);
  const [changed, setChanged] = useState(0);
  const { busy: switching, error: switchFailure, run } = useAsyncAction();
  useEffect(() => {
    let current = true;
    setProblem(null);
    Promise.all(workspaces.map(async each => [each.id, await window.bridge.getBriefRules(each.id)] as const)).then(
      found => { if (current) setLists(Object.fromEntries(found)); },
      (failure: unknown) => { if (current) setProblem(errorMessage(failure)); });
    return () => { current = false; };
  }, [workspaces, read, changed]);

  if (problem !== null) return <div className="setw-error" role="alert">{problem}</div>;
  if (workspaces.length === 0) return <div className="setw-row-empty">Watch a repository to judge its pull requests</div>;
  if (lists === null) return <div className="setw-row-empty">Loading the rules…</div>;
  // Every workspace reads the same list for every repository, and the same built-in rules.
  const first = workspaces[0].id;
  // The request names only this rule, so the lists and the other switches stay as saved now.
  const flip = (rule: BuiltInRuleDto) => void run(async () => {
    const saved = await window.bridge.getBriefRules(first);
    await window.bridge.saveBriefRules(first, { ...saved, builtIn: [{ ...rule, on: !rule.on }] });
    setChanged(count => count + 1);
  });
  const standards: Standard[] = [
    ...ruleLines(lists[first]?.everywhere ?? '').map(text => ({ text, workspaceId: first, everywhere: true, scope: 'Every repository' })),
    ...workspaces.flatMap(each => ruleLines(lists[each.id]?.repository ?? '').map(text => ({ text, workspaceId: each.id, everywhere: false, scope: `${each.repo} only` }))),
  ];
  return <>
    {switchFailure !== null && <div className="setw-error" role="alert">{switchFailure}</div>}
    {(lists[first]?.builtIn ?? []).map(rule => <SettingsRow key={rule.id} title={rule.text} badge={<Badge>Built in</Badge>} subtitle="Every repository">
      <Toggle on={rule.on} label={`Enable ${rule.text}`} disabled={busy || switching} onChange={() => flip(rule)} />
    </SettingsRow>)}
    {standards.map(standard => <SettingsRow key={`${standard.everywhere ? '' : standard.workspaceId}:${standard.text}`} title={standard.text} subtitle={standard.scope}>
      <Button variant="ghost" type="button" className="setw-btn is-quiet" aria-label={`Edit ${standard.text}`} disabled={busy} onClick={() => setEditing(standard)}>
        <Pencil size={12} /><span>Edit</span>
      </Button>
    </SettingsRow>)}
    {editing !== null && <StandardDialog standard={editing} onClose={() => setEditing(null)}
      onChanged={() => { setEditing(null); setChanged(count => count + 1); }} />}
  </>;
}

function StandardDialog({ standard, onChanged, onClose }: { standard: Standard; onChanged: () => void; onClose: () => void }) {
  const [text, setText] = useState(standard.text);
  const { busy, error, run } = useAsyncAction();
  const ready = !busy && text.trim() !== '';
  const change = (lines: (saved: string[]) => string[]) => run(async () => { await changeStandards(standard.workspaceId, standard.everywhere, lines); onChanged(); });
  const save = () => { if (ready) void change(lines => ruleLines(lines.map(line => line === standard.text ? text.trim() : line).join('\n'))); };
  return <Dialog title="Edit rule" confirmLabel="Save rule" confirmDisabled={!ready} onConfirm={save} onCancel={() => { if (!busy) onClose(); }}
    destructive={<Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy}
      onClick={() => { void change(lines => lines.filter(line => line !== standard.text)); }}>Remove rule</Button>}>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <div className="setw-field-label">Rule</div>
    <input aria-label="Rule" value={text} disabled={busy} maxLength={1000} onChange={event => setText(event.target.value)}
      onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); save(); } }} />
    <div className="setw-dialog-hint">Applies to {standard.everywhere ? 'every repository' : standard.scope}. Counts from the next brief you write.</div>
  </Dialog>;
}

function InstructionDialog({ skill, onSave, onCancel, onRemove }: {
  skill: AgentSkillDto;
  onSave: (input: AgentSkillInput) => Promise<void>;
  onCancel: () => void;
  onRemove: () => void;
}) {
  const [text, setText] = useState(skill.instructions);
  const [scope, setScope] = useState<AgentSkillScope>(skill.scope);
  const { busy, error, run } = useAsyncAction();
  const ready = !busy && text.trim() !== '';
  // A name the user gave keeps; one taken from the instruction follows it.
  const name = skill.name === instructionName(skill.instructions) ? instructionName(text) : skill.name;
  // A built-in instruction's words are Shifting's, so its box shows them and saves nothing.
  if (skill.builtIn) return <Dialog title="Built-in rule" confirmLabel="Done" onConfirm={onCancel} onCancel={onCancel}>
    <div className="setw-field-label">{skill.name}</div>
    <textarea aria-label="Instruction" rows={5} value={skill.instructions} readOnly />
    <div className="setw-dialog-hint">{FOLLOWERS[skill.scope].hint} while it’s on. To change its words, switch it off and add your own.</div>
  </Dialog>;
  return <Dialog title="Edit rule" confirmLabel="Save rule" confirmDisabled={!ready} onCancel={() => { if (!busy) onCancel(); }}
    onConfirm={() => { if (ready) void run(() => onSave({ name, instructions: text.trim(), enabled: skill.enabled, scope })); }}
    destructive={<Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy} onClick={onRemove}>Remove rule</Button>}>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <div className="setw-field-label">Instruction</div>
    <textarea aria-label="Instruction" rows={5} maxLength={20000} value={text} disabled={busy} onChange={event => setText(event.target.value)} />
    <div className="setw-field-label">Who follows it</div>
    <Segmented<AgentSkillScope> label="Who follows it" value={scope} onChange={setScope}
      options={(['GLOBAL', 'DEVELOPMENT', 'REVIEW'] as const).map(value => ({ value, label: FOLLOWERS[value].label, disabled: busy }))} />
    <div className="setw-dialog-hint">{FOLLOWERS[scope].hint}, from the next turn.</div>
  </Dialog>;
}
