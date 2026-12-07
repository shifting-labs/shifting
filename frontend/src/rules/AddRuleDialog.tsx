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
import { Button, Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from '@shifting/ui/slate';
import { Check, CircleCheck, CircleHelp, CircleX, Lightbulb, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type { BriefRulesDto } from '../artifacts/contracts';
import { Dialog, Segmented } from '../settings/primitives';
import type { AgentRuleAction, AgentRuleAgreement, AgentRuleEvent, AgentSkillScope } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import '../css/settings-window.css';

/** The three kinds of rule, as the Rules page groups them. */
export type RuleKind = 'act' | 'good' | 'work';
/** A watched repository a pull request rule can apply to alone. */
export type RuleWorkspace = { id: string; repo: string };

export const RULE_KINDS: Record<RuleKind, { title: string; tab: string; what: string }> = {
  act: { title: 'What the Assistant does', tab: 'Do something when…',
    what: 'When something happens, the Assistant does a job. A new rule starts at Watch: it only records what it would have done, until its record lets you move it up.' },
  good: { title: 'What makes a pull request good', tab: 'A pull request is good if…',
    what: 'When you write a brief, it checks each rule and says Good or Not good. One broken rule makes it Not good; a rule it can’t tell doesn’t count against it.' },
  work: { title: 'How you work', tab: 'How you work', what: 'An instruction in your own words. Agents and the Assistant follow it from their next turn.' },
};

/** Each event in the words a rule's row and its check show. */
export const RULE_EVENTS: Record<AgentRuleEvent, string> = {
  REVIEW_REQUESTED: 'A review is requested from you',
  PULL_REQUEST_UPDATED: 'A pull request gets new commits',
  ISSUE_ASSIGNED: 'An issue is assigned to you',
  PULL_REQUEST_BEHIND: 'Your pull request falls behind its base',
  PULL_REQUEST_MERGED: 'Your pull request is merged',
  PERMISSION_REQUESTED: 'A task requests permission',
  PULL_REQUEST_READY: 'Your pull request is approved and checks pass',
  CHORE_WAITING: 'Your pull request has failing checks or a conflict',
  TASK_READY: 'A task says its work is ready',
};

type Job = Exclude<AgentRuleAction, 'ALLOW'>;
// Twin of RuleDefinition.Event: the jobs each event allows and the user's action that agrees. Permission rules need exact hosts and
// operations, so they stay with Paste a rule file.
const EVENTS: { event: AgentRuleEvent; jobs: Job[]; agrees: AgentRuleAgreement; pullRequest: boolean }[] = [
  { event: 'REVIEW_REQUESTED', jobs: ['REVIEW', 'TASK'], agrees: 'REVIEWED', pullRequest: true },
  { event: 'PULL_REQUEST_UPDATED', jobs: ['REVIEW', 'TASK'], agrees: 'REVIEWED', pullRequest: true },
  { event: 'ISSUE_ASSIGNED', jobs: ['TASK'], agrees: 'STARTED_TASK', pullRequest: false },
  { event: 'PULL_REQUEST_BEHIND', jobs: ['REBASE', 'TASK'], agrees: 'UPDATED_BRANCH', pullRequest: true },
  { event: 'PULL_REQUEST_MERGED', jobs: ['BACKPORT', 'TASK'], agrees: 'OPENED_BACKPORT', pullRequest: true },
  { event: 'PULL_REQUEST_READY', jobs: ['MERGE'], agrees: 'MERGED', pullRequest: true },
  { event: 'CHORE_WAITING', jobs: ['FIX'], agrees: 'UPDATED_BRANCH', pullRequest: true },
  { event: 'TASK_READY', jobs: ['CHECK'], agrees: 'ASKED_FOR_CHANGES', pullRequest: false },
];

/** What each job is called in the form, and the instructions a rule gets when its own are left blank. */
const JOBS: Record<Job, { label: string; how: string }> = {
  REVIEW: { label: 'Review it', how: 'Review it for correctness first, then tests and naming.' },
  TASK: { label: 'Start a task', how: 'Find where the change belongs and make it, with tests.' },
  REBASE: { label: 'Rebase the branch', how: 'Rebase onto the base branch. Stop if there is a conflict.' },
  BACKPORT: { label: 'Prepare the backport', how: 'Prepare the backport. Stop if it does not apply cleanly.' },
  MERGE: { label: 'Merge it', how: 'Merge it once it is approved and its checks pass.' },
  FIX: { label: 'Send the fix to its task', how: 'Change only what the fix needs.' },
  CHECK: { label: 'Check it against your rules', how: 'Fix what makes each rule fail, then finish. If a rule does not fit this work, say why instead of changing it.' },
};

type ActForm = { name: string; event: AgentRuleEvent; job: Job; repositories: string; paths: string; labels: string; how: string };

// Narrower than the built-in rules, so each is worth adding beside them.
const ACT_SUGGESTIONS: (Partial<ActForm> & { name: string; event: AgentRuleEvent; job: Job; folders?: true })[] = [
  { name: 'Review changes to my folders', event: 'PULL_REQUEST_UPDATED', job: 'REVIEW', how: 'Look for correctness bugs first.', folders: true },
  { name: 'Rebase my pull requests when they fall behind', event: 'PULL_REQUEST_BEHIND', job: 'REBASE' },
  { name: 'Prepare backports of merged fixes', event: 'PULL_REQUEST_MERGED', job: 'BACKPORT', labels: 'backport' },
  { name: 'Start on bugs assigned to me', event: 'ISSUE_ASSIGNED', job: 'TASK', labels: 'bug', how: 'Reproduce it with a failing test first, then fix it.' },
];
// Each is something the brief can settle from the checks, threads, comments and changed lines it is given, and adds to the built-in rules.
const GOOD_SUGGESTIONS = ['At least one approval', 'Under 500 changed lines', 'A new setting comes with a docs change', 'The changelog is updated'];
// Each adds to the built-in instructions rather than repeating one.
const WORK_SUGGESTIONS = ['Ask before adding a dependency', 'Keep review comments short and plain', 'Keep commit subjects under 50 characters'];

/** Who follows an instruction, as the form and the Rules page say it. */
export const FOLLOWERS: Record<AgentSkillScope, { label: string; row: string; hint: string }> = {
  GLOBAL: { label: 'Every agent', row: 'Every agent and the Assistant', hint: 'Every agent turn and the Assistant follow it' },
  DEVELOPMENT: { label: 'Development', row: 'Development tasks', hint: 'Development tasks and CI Autofix follow it' },
  REVIEW: { label: 'Reviews', row: 'Reviews', hint: 'Review runs and discussions follow it' },
};

const EMPTY_ACT: ActForm = { name: '', event: 'REVIEW_REQUESTED', job: 'REVIEW', repositories: '', paths: '', labels: '', how: '' };
const key = (value: string) => value.toLowerCase().replaceAll('_', '-');
const list = (value: string) => [...new Set(value.split(',').map(item => item.trim()).filter(item => item !== ''))];
const sentence = (words: string) => words.charAt(0).toLowerCase() + words.slice(1);

/** The name a rule gets when the form's is left blank: its job and its event. */
export function defaultName(form: Pick<ActForm, 'event' | 'job'>): string {
  return `${JOBS[form.job].label} when ${sentence(RULE_EVENTS[form.event])}`;
}

/** The rule file the form stands for, in the format Paste a rule file takes; filters that do not fit the event are left out. */
export function ruleText(form: ActForm): string {
  const event = EVENTS.find(each => each.event === form.event) ?? EVENTS[0];
  const filter = (name: string, values: string[]) => values.length === 0 ? [] : [`${name}: [${values.join(', ')}]`];
  return ['---', `name: ${form.name.trim() || defaultName(form)}`, `when: ${key(form.event)}`,
    ...filter('repositories', list(form.repositories)), ...filter('paths', event.pullRequest ? list(form.paths) : []), ...filter('labels', list(form.labels)),
    `does: ${key(form.job)}`, `agrees-when: ${key(event.agrees)}`, '---', form.how.trim() || JOBS[form.job].how].join('\n');
}

/** A list's rules, one a line: blank lines and repeats left out. */
export function ruleLines(text: string): string[] {
  return [...new Set(text.split('\n').map(line => line.trim()).filter(line => line !== ''))];
}

/** The rules a brief checks in every repository: the built-in ones that are on, then the user's own. */
export function everywhereRules(rules: BriefRulesDto): string[] {
  return ruleLines([...rules.builtIn.filter(rule => rule.on).map(rule => rule.text), rules.everywhere].join('\n'));
}

/** Rewrites one of a workspace's two lists from what is saved now, so a change made elsewhere since it was read is kept. */
export async function changeStandards(workspaceId: string, everywhere: boolean, change: (lines: string[]) => string[]): Promise<BriefRulesDto> {
  const saved = await window.bridge.getBriefRules(workspaceId);
  const field = everywhere ? 'everywhere' : 'repository';
  return window.bridge.saveBriefRules(workspaceId, { ...saved, [field]: change(ruleLines(saved[field])).join('\n') });
}

/** An instruction's name: its first line, without the closing period, at most 100 characters. */
export function instructionName(text: string): string {
  const first = (text.split('\n').map(line => line.trim()).find(line => line !== '') ?? '').replace(/\.$/, '');
  return first.length <= 100 ? first : `${first.slice(0, 99)}…`;
}

/**
 * Adds one rule of any kind, with what the kind does, suggestions that fill the form, and a check of what is typed. Each kind saves
 * where it always has: rule files for the Assistant, the brief's two lists, and the instructions agents read.
 */
export default function AddRuleDialog({ kind: initial, workspaces, workspaceId, onPaste, onOpenRules, onSaved, onClose }: {
  kind: RuleKind;
  workspaces: RuleWorkspace[];
  /** The repository a pull request rule starts at; without one it applies to every repository. */
  workspaceId?: string;
  /** Opens the box that takes a whole rule file; without it the form is the only way. */
  onPaste?: () => void;
  /** Opens the Rules page, from places that only show a count of the rules. */
  onOpenRules?: () => void;
  onSaved: (kind: RuleKind) => void;
  onClose: () => void;
}) {
  const [kind, setKind] = useState(initial);
  const [act, setAct] = useState(EMPTY_ACT);
  const [standards, setStandards] = useState<string[]>([]);
  const [standard, setStandard] = useState('');
  const [scope, setScope] = useState(workspaceId ?? '');
  const [saved, setSaved] = useState<Record<string, BriefRulesDto>>({});
  const [instruction, setInstruction] = useState('');
  const [followers, setFollowers] = useState<AgentSkillScope>('GLOBAL');
  const { busy, error, setError, run } = useAsyncAction();
  const folders = useRef<HTMLInputElement>(null);
  const [askFolders, setAskFolders] = useState(false);
  useEffect(() => { if (askFolders) folders.current?.focus(); }, [askFolders]);

  // The lists a pull request rule joins, read for the repositories the form offers so suggestions already counted show as added.
  const target = scope === '' ? workspaces[0]?.id : scope;
  useEffect(() => {
    if (kind !== 'good' || target === undefined || saved[target] !== undefined) return;
    let current = true;
    window.bridge.getBriefRules(target).then(rules => { if (current) setSaved(all => ({ ...all, [target]: rules })); }, () => undefined);
    return () => { current = false; };
  }, [kind, target, saved]);
  const counted = target === undefined || saved[target] === undefined ? [] : scope === '' ? everywhereRules(saved[target]) : ruleLines(saved[target].repository);
  // What Save adds: the listed rules, and one still being typed.
  const adding = ruleLines([...standards, standard].join('\n'));
  const repo = workspaces.find(each => each.id === scope)?.repo;

  const event = EVENTS.find(each => each.event === act.event) ?? EVENTS[0];
  const ready = !busy && (kind === 'act' || kind === 'good' && adding.length > 0 && target !== undefined || kind === 'work' && instruction.trim() !== '');
  const save = () => {
    if (!ready) return;
    void run(async () => {
      if (kind === 'act') await window.bridge.addAgentRule(ruleText(act));
      else if (kind === 'good' && target !== undefined) await changeStandards(target, scope === '', lines => ruleLines([...lines, ...adding].join('\n')));
      else await window.bridge.addAgentSkill({ name: instructionName(instruction), instructions: instruction.trim(), enabled: true, scope: followers });
      onSaved(kind);
      onClose();
    });
  };
  const change = (next: Partial<ActForm>) => {
    setError(null);
    setAct(form => {
      const merged = { ...form, ...next };
      const fits = EVENTS.find(each => each.event === merged.event)?.jobs ?? [];
      return fits.includes(merged.job) ? merged : { ...merged, job: fits[0] };
    });
  };
  const chip = (label: string, added: boolean, pick: () => void, picked?: boolean) => <button key={label} type="button"
    className={`setw-chip${added ? ' is-added' : ''}${picked === true ? ' is-picked' : ''}`} aria-pressed={picked} disabled={busy || added}
    title={added ? 'Already counted' : undefined} onClick={pick}>
    {added && <Check size={12} strokeWidth={2} aria-hidden="true" />}{label}</button>;

  return (
    <Dialog wide title="Add a rule" confirmLabel={kind === 'good' && adding.length > 1 ? `Save ${adding.length} rules` : 'Save rule'} confirmDisabled={!ready}
      onConfirm={save} onCancel={() => { if (!busy) onClose(); }} destructive={kind === 'act' && onPaste !== undefined
        ? <button type="button" className="setw-link" disabled={busy} onClick={onPaste}>Paste a rule file</button> : undefined}>
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
      <div className="setw-field-label">What should it do?</div>
      <Segmented<RuleKind> label="Kind of rule" value={kind} onChange={next => { setKind(next); setError(null); }}
        options={(['act', 'good', 'work'] as const).map(value => ({ value, label: RULE_KINDS[value].tab, disabled: busy }))} />
      <p className="setw-rule-what">{RULE_KINDS[kind].what}</p>

      {kind === 'act' && <>
        <div className="setw-field-label">Suggestions</div>
        <div className="setw-chips">{ACT_SUGGESTIONS.map(({ folders: ask, ...suggestion }) => chip(suggestion.name, false, () => {
          change({ ...EMPTY_ACT, ...suggestion });
          setAskFolders(ask === true);
        }))}</div>
        <div className="setw-field-label">When</div>
        <select aria-label="When" value={act.event} disabled={busy} onChange={next => change({ event: next.target.value as AgentRuleEvent })}>
          {EVENTS.map(each => <option key={each.event} value={each.event}>{RULE_EVENTS[each.event]}</option>)}
        </select>
        <div className="setw-field-label">Do</div>
        <select aria-label="Do" value={act.job} disabled={busy || event.jobs.length === 1} onChange={next => change({ job: next.target.value as Job })}>
          {event.jobs.map(job => <option key={job} value={job}>{JOBS[job].label}</option>)}
        </select>
        <div className="setw-field-label">Only where <span className="setw-field-optional">optional</span></div>
        <div className="setw-rule-where">
          <label>Repositories
            <input aria-label="Repositories" value={act.repositories} disabled={busy} placeholder="owner/repo" onChange={next => change({ repositories: next.target.value })} />
          </label>
          {event.pullRequest && <label>Folders
            <input ref={folders} aria-label="Folders" value={act.paths} disabled={busy} placeholder="src/storage/**" onChange={next => change({ paths: next.target.value })} />
          </label>}
          <label>Labels
            <input aria-label="Labels" value={act.labels} disabled={busy} placeholder="bug" onChange={next => change({ labels: next.target.value })} />
          </label>
        </div>
        <div className="setw-field-label">How, in your words <span className="setw-field-optional">optional</span></div>
        <textarea aria-label="How" rows={2} maxLength={10000} value={act.how} disabled={busy} placeholder={JOBS[act.job].how} onChange={next => change({ how: next.target.value })} />
        <div className="setw-field-label">Name <span className="setw-field-optional">optional</span></div>
        <input aria-label="Name" maxLength={100} value={act.name} disabled={busy} placeholder={defaultName(act)} onChange={next => change({ name: next.target.value })} />
        <div className="setw-dialog-hint">Starts at Watch. Separate several repositories, folders or labels with commas.</div>
      </>}

      {kind === 'good' && <>
        <div className="setw-rule-example" aria-label="What the brief then shows">
          <span className="setw-rule-example-verdict"><CircleX size={12} strokeWidth={2} aria-hidden="true" />Not good</span>
          <span><CircleCheck size={12} strokeWidth={2} className="is-pass" aria-hidden="true" />All CI checks pass <span className="setw-dim">· 14 of 14 green</span></span>
          <span><CircleX size={12} strokeWidth={2} className="is-fail" aria-hidden="true" />No review thread is left open <span className="setw-dim">· 2 open threads</span></span>
          <span><CircleHelp size={12} strokeWidth={2} aria-hidden="true" />New behavior and bug fixes come with tests <span className="setw-dim">· can’t tell, doesn’t count</span></span>
        </div>
        <div className="setw-field-label">Suggestions</div>
        <div className="setw-chips">{GOOD_SUGGESTIONS.map(suggestion => chip(suggestion, counted.includes(suggestion), () => {
          setStandards(list => list.includes(suggestion) ? list.filter(rule => rule !== suggestion) : [...list, suggestion]);
          setError(null);
        }, standards.includes(suggestion)))}</div>
        <div className="setw-field-label">Rules</div>
        {standards.length > 0 && <ItemGroup className="setw-rule-items" aria-label="Rules to add">
          {standards.map(rule => <Item key={rule} role="listitem" variant="outline" size="sm">
            <ItemContent><ItemTitle>{rule}</ItemTitle></ItemContent>
            <ItemActions>
              <Button variant="ghost" size="icon-xs" type="button" aria-label={`Remove ${rule}`} disabled={busy}
                onClick={() => setStandards(list => list.filter(each => each !== rule))}><X aria-hidden="true" /></Button>
            </ItemActions>
          </Item>)}
        </ItemGroup>}
        <input aria-label="Rule" value={standard} disabled={busy} placeholder="Write your own, then press Enter" maxLength={1000}
          onChange={next => { setStandard(next.target.value); setError(null); }} onKeyDown={next => {
            const typed = standard.trim();
            // Enter that picks an input method's word is still typing.
            if (next.key !== 'Enter' || next.nativeEvent.isComposing || typed === '') return;
            next.preventDefault();
            setStandards(list => list.includes(typed) ? list : [...list, typed]);
            setStandard('');
          }} />
        <div className="setw-field-label">Applies to</div>
        <select aria-label="Applies to" value={scope} disabled={busy} onChange={next => setScope(next.target.value)}>
          <option value="">Every repository</option>
          {workspaces.map(each => <option key={each.id} value={each.id}>{each.repo} only</option>)}
        </select>
        {target === undefined
          ? <div className="setw-error" role="alert">Watch a repository first: a brief belongs to a watched repository.</div>
          : <div className="setw-dialog-hint is-text">
            <Lightbulb size={12} strokeWidth={2} aria-hidden="true" /> Works best: what the checks, review threads, comments or changed lines can show. Hard to check:
            “clean code”, or code outside the diff. {counted.length > 0 && <>{counted.length === 1 ? '1 rule counts' : `${counted.length} rules count`} for {repo ?? 'every repository'} now.</>}
            {onOpenRules !== undefined && <> <button type="button" className="setw-link" onClick={onOpenRules}>See all rules</button></>}
          </div>}
      </>}

      {kind === 'work' && <>
        <div className="setw-field-label">Suggestions</div>
        <div className="setw-chips">{WORK_SUGGESTIONS.map(suggestion => chip(suggestion, false, () => { setInstruction(suggestion); setError(null); }))}</div>
        <div className="setw-field-label">Instruction</div>
        <textarea aria-label="Instruction" rows={3} maxLength={20000} value={instruction} disabled={busy} placeholder="Ask before adding a dependency"
          onChange={next => { setInstruction(next.target.value); setError(null); }} />
        <div className="setw-field-label">Who follows it</div>
        <Segmented<AgentSkillScope> label="Who follows it" value={followers} onChange={setFollowers}
          options={(['GLOBAL', 'DEVELOPMENT', 'REVIEW'] as const).map(value => ({ value, label: FOLLOWERS[value].label, disabled: busy }))} />
        <div className="setw-dialog-hint">{FOLLOWERS[followers].hint}, from the next turn.</div>
      </>}
    </Dialog>
  );
}
