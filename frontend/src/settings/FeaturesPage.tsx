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
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import type { GoogleStatus } from '@bytequay/google/contracts';
import { useAgentAvailability } from '../agents/availability';
import type { VoiceLanguages, VoiceSettings, VoiceState, VoiceSupport, VoiceToggle } from '../dictation/contracts';
import { AUTO_SEND_SECONDS, saveAutoSend, useAutoSend } from '../dictation/useDictation';
import { SETUP_CHANGED } from '../onboarding/setup';
import { errorMessage } from '../errorMessage';
import { plural } from '@bytequay/ui/displayText';
import type { AgendaDay, AgendaScheduleDto, AssistantDecisionLevel, AssistantDecisionRecordDto, AssistantPermissionsDto, SetupPreferencesDto } from '../types';
import { Badge, Segmented, SelectPill, SettingsCard, SettingsRow, Toggle, type SegmentedOption } from './primitives';
import { settingsRoute } from './routes';

const DAYS: { day: AgendaDay; letter: string; name: string }[] = [
  { day: 'MONDAY', letter: 'M', name: 'Monday' },
  { day: 'TUESDAY', letter: 'T', name: 'Tuesday' },
  { day: 'WEDNESDAY', letter: 'W', name: 'Wednesday' },
  { day: 'THURSDAY', letter: 'T', name: 'Thursday' },
  { day: 'FRIDAY', letter: 'F', name: 'Friday' },
  { day: 'SATURDAY', letter: 'S', name: 'Saturday' },
  { day: 'SUNDAY', letter: 'S', name: 'Sunday' },
];

function useFeatureError() {
  const [error, setError] = useState<string | null>(null);
  const fail = useCallback((failure: unknown) => setError(errorMessage(failure)), []);
  return { error, fail, clear: () => setError(null) };
}

/**
 * A feature that runs on the global Development agent: off until the user turns it on, its own settings only while on.
 * Without a usable Development agent it can still be turned off, never on.
 */
export function FeatureCard({ section, title, subtitle, error, on, busy, footer, onChange, children }: {
  section: string;
  title: string;
  subtitle?: string;
  error: string | null;
  on: boolean;
  busy: boolean;
  footer?: ReactNode;
  onChange: (on: boolean) => void;
  children: ReactNode;
}) {
  const agent = useAgentAvailability();
  const note = !agent.loading && !agent.development
    ? <>Choose an available global Development model in <a href={settingsRoute('models')}>Models</a>.</> : footer;
  return <>
    <div className="setw-section">
      <span className="setw-section-title">{section}</span>
      <span className="setw-section-note">runs on your Development agent</span>
    </div>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <SettingsCard footer={note === undefined ? undefined : <div className="setw-foot-row"><span>{note}</span></div>}>
      <SettingsRow title={title} subtitle={subtitle}>
        <Toggle label={title} on={on} disabled={busy || !on && !agent.development} onChange={onChange} />
      </SettingsRow>
      {on && children}
    </SettingsCard>
  </>;
}

/** Today needs no switch or model: it keeps the working days, on which it picks from everything, and the calendar that sizes the list. */
function TodayFeature() {
  const [schedule, setSchedule] = useState<AgendaScheduleDto | null>(null);
  const [google, setGoogle] = useState<GoogleStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const saving = useRef(false);
  const { error, fail, clear } = useFeatureError();

  useEffect(() => {
    let current = true;
    void window.bridge.getAgendaSchedule().then(value => { if (current) setSchedule(value); }).catch(fail);
    // Without Google Apps the calendar row stays hidden; there is nothing to nudge toward here.
    void window.bridge.getGoogleStatus().then(value => { if (current) setGoogle(value); }).catch((): void => undefined);
    return () => { current = false; };
  }, [fail]);
  const account = google?.snapshot ?? null;

  const save = (next: AgendaScheduleDto) => {
    if (saving.current) return;
    saving.current = true;
    setBusy(true);
    clear();
    window.bridge.saveAgendaSchedule(next).then(setSchedule).catch(fail).finally(() => { saving.current = false; setBusy(false); });
  };

  return <>
    <div className="setw-section"><span className="setw-section-title">Today</span></div>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {schedule !== null && (
      <SettingsCard>
        <SettingsRow title="Working days" subtitle="Other days keep only what people ask of you">
          <span className="setw-days" role="group" aria-label="Working days">
            {DAYS.map(({ day, letter, name }) => {
              const on = schedule.days.includes(day);
              return (
                <button key={day} type="button" className={`setw-day${on ? ' is-on' : ''}`} aria-pressed={on} aria-label={name} title={name} disabled={busy}
                  onClick={() => save({ ...schedule, days: on ? schedule.days.filter(value => value !== day) : [...schedule.days, day] })}>
                  {letter}
                </button>
              );
            })}
          </span>
        </SettingsRow>
        {account !== null && (
          <SettingsRow title="Use my calendar's busy times" subtitle={account.email}>
            <Toggle on={schedule.calendarAccountId === account.accountId} label="Use my calendar's busy times to size Today" disabled={busy}
              onChange={on => save({ ...schedule, calendarAccountId: on ? account.accountId : null })} />
          </SettingsRow>
        )}
      </SettingsCard>
    )}
  </>;
}

function AssistantFeature() {
  const [setup, setSetup] = useState<SetupPreferencesDto | null>(null);
  const [busy, setBusy] = useState(false);
  const { error, fail, clear } = useFeatureError();

  useEffect(() => {
    let current = true;
    void window.bridge.getSetupPreferences?.().then(value => { if (current) setSetup(value); }).catch(fail);
    return () => { current = false; };
  }, [fail]);

  return (
    <FeatureCard section="Assistant" title="Enable Assistant" subtitle="Task notices stay on when it’s off."
      error={error} on={setup?.assistantEnabled === true} busy={busy || setup === null}
      onChange={assistantEnabled => {
        if (setup === null) return;
        setBusy(true);
        clear();
        window.bridge.saveSetupPreferences({ ...setup, assistantEnabled }).then(value => {
          setSetup(value);
          window.dispatchEvent(new Event(SETUP_CHANGED));
        }).catch(fail).finally(() => setBusy(false));
      }}>
      <AssistantPermissionRows onError={fail} />
    </FeatureCard>
  );
}

/** What the Assistant panel may do from the user's words. Every switch starts off. */
function AssistantPermissionRows({ onError }: { onError: (failure: unknown) => void }) {
  const [value, setValue] = useState<AssistantPermissionsDto | null>(null);
  const [records, setRecords] = useState<AssistantDecisionRecordDto[]>([]);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let current = true;
    void window.bridge.getAssistantPermissions().then(next => { if (current) setValue(next); }).catch(onError);
    void window.bridge.getAssistantDecisions?.().then(next => { if (current) setRecords(next); }).catch((): void => undefined);
    return () => { current = false; };
  }, [onError]);

  if (value === null) return <div className="setw-row-empty">Loading the Assistant’s switches…</div>;
  const save = (next: AssistantPermissionsDto) => {
    setBusy(true);
    window.bridge.saveAssistantPermissions(next).then(setValue).catch(onError).finally(() => setBusy(false));
  };
  const move = (kind: string, level: AssistantDecisionLevel) => {
    const moving = window.bridge.moveAssistantDecision;
    if (moving === undefined || busy) return;
    setBusy(true);
    moving(kind, level).then(setRecords).catch(onError).finally(() => setBusy(false));
  };
  return <>
    <SettingsRow title="Assistant can start tasks" subtitle={<>Uses your <a href={settingsRoute('workflow')}>Workflow</a> automation.</>}>
      <Toggle label="Assistant can start tasks" on={value.startTasks} disabled={busy} onChange={startTasks => save({ ...value, startTasks })} />
    </SettingsRow>
    <SettingsRow title="Assistant can answer tasks"
      subtitle="Allow once or deny sandboxed commands, answer questions, and send your replies.">
      <Toggle label="Assistant can answer tasks" on={value.answerTasks} disabled={busy} onChange={answerTasks => save({ ...value, answerTasks })} />
    </SettingsRow>
    <SettingsRow title="Assistant can change Epics and work items" subtitle="Nothing is pushed.">
      <Toggle label="Assistant can change Epics and work items" on={value.changeWork} disabled={busy} onChange={changeWork => save({ ...value, changeWork })} />
    </SettingsRow>
    <SettingsRow title="Assistant can acknowledge and snooze items">
      <Toggle label="Assistant can acknowledge and snooze items" on={value.markAttention} disabled={busy}
        onChange={markAttention => save({ ...value, markAttention })} />
    </SettingsRow>
    <SettingsRow title="Assistant can change pull requests" subtitle="Close, comment, label, approve and more when you ask. Merging stays your click.">
      <Toggle label="Assistant can change pull requests" on={value.changePullRequests} disabled={busy}
        onChange={changePullRequests => save({ ...value, changePullRequests })} />
    </SettingsRow>
    <SettingsRow title="Decide for me" subtitle="Reads each card a task raises against what you asked for in that task. Act decides for you, Suggest
      shows its pick on the card, Watch only keeps it.">
      <Toggle label="Decide for me" on={value.decideForMe} disabled={busy} onChange={decideForMe => save({ ...value, decideForMe })} />
    </SettingsRow>
    {value.decideForMe && records.length > 0 && <div className="setw-decide-kinds">
      {records.map(record => {
        const name = DECISION_KINDS[record.kind] ?? record.kind;
        const counts = decisionCounts(record);
        return <SettingsRow key={record.kind} title={name} badge={record.ready ? <Badge>Ready to move up</Badge> : undefined}
          subtitle={counts.length === 0 ? undefined : <span className="setw-decide-counts">
            {counts.map(count => <span key={count.title} title={count.title}>{count.text}</span>)}
          </span>}>
          <Segmented label={`${name}: how far the Assistant goes`} value={record.level} options={decisionLevels(record.cap)} onChange={level => move(record.kind, level)} />
        </SettingsRow>;
      })}
    </div>}
  </>;
}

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
export function decisionCounts(record: AssistantDecisionRecordDto): { text: string; title: string }[] {
  return [
    ...record.acted > 0 ? [{ text: `✓ ${record.acted}`, title: `Decided for you ${plural(record.acted, 'time')}` }] : [],
    ...record.wrong > 0 ? [{ text: `✗ ${record.wrong}`, title: `You marked ${plural(record.wrong, 'answer')} wrong` }] : [],
    ...record.compared > 0 ? [{ text: `${record.agreed}/${record.compared}`, title: `Its pick matched your own answer ${record.agreed} of ${plural(record.compared, 'time')}` }] : [],
  ];
}

/** What the Voice card says under its switch: the first check this Mac fails, and the one thing the user can do about it. */
export function voiceFooter({ support, on, fraction, written, translating, onCheck, onPrivacy, onDownload, onTranslate }: {
  support: VoiceSupport | null;
  on: boolean;
  /** Download progress while ByteQuay fetches the speech model. */
  fraction: number | null;
  /** The name of the language the draft is written in, when it differs from the spoken one. */
  written?: string;
  /** Apple's translation download window is open. */
  translating: boolean;
  onCheck: () => void;
  onPrivacy: () => void;
  onDownload: () => void;
  onTranslate: () => void;
}): ReactNode {
  const row = (text: string, action?: [string, () => void]) => <div className="setw-foot-row">
    <span>{text}</span>
    {action !== undefined && <button type="button" onClick={action[1]}>{action[0]}</button>}
  </div>;
  if (support === null) return row('Checking this Mac…');
  if (translating) return row('Finish the download in the window Apple opened.');
  const language = support.language ?? 'this Mac’s language';
  if (fraction !== null || support.state === 'downloading') {
    const percent = fraction === null ? null : Math.round(fraction * 100);
    return <div className="setw-foot-row">
      <span>Downloading the {language} speech model</span>
      <progress max={100} value={percent ?? undefined} aria-label="Speech model download" />
      {percent !== null && <span className="setw-foot-percent">{percent}%</span>}
    </div>;
  }
  switch (support.state) {
    case 'macos-too-old': return row(`Needs macOS 26 or later. This Mac has ${support.macos}. Update macOS first.`);
    case 'unavailable': return row('This Mac can’t run on-device dictation.');
    case 'language-unsupported': return row(`Dictation doesn’t support ${language} yet.`);
    case 'no-microphone': return row('No microphone found. Connect one, then check again.', ['Check again', onCheck]);
    case 'microphone-denied': return row('ByteQuay can’t use the microphone.', ['Open Privacy settings', onPrivacy]);
    case 'needs-model': return row(`${language} speech model needed.`, ['Download', onDownload]);
    case 'needs-translation': return row(`${language} to ${written ?? 'the chosen language'} translation needed.`, ['Download', onTranslate]);
    case 'ready': return on ? row('Hold right ⌥ in any composer to talk.') : undefined;
  }
}

/**
 * Progress moves only a download this card started, because only that download's end clears the bar. Turning dictation on
 * or choosing a language also reports progress while it reserves a model already on disk, and nothing would clear that.
 */
export function downloadProgress(current: number | null, fraction: number): number | null {
  return current === null ? null : fraction;
}

/** The switch always turns off; it turns on only on a Mac that passes every check. */
export function voiceSwitchDisabled(on: boolean, state: VoiceState | undefined, busy: boolean): boolean {
  return busy || state === undefined || !on && state !== 'ready';
}

function VoiceFeature() {
  const [settings, setSettings] = useState<VoiceSettings | null>(null);
  const [support, setSupport] = useState<VoiceSupport | null>(null);
  const [fraction, setFraction] = useState<number | null>(null);
  const [languages, setLanguages] = useState<VoiceLanguages | null>(null);
  const [translating, setTranslating] = useState(false);
  const [busy, setBusy] = useState(false);
  const autoSend = useAutoSend();
  const { error, fail, clear } = useFeatureError();
  const loaded = settings !== null;
  const spoken = settings?.spoken ?? null;
  const check = useCallback(() => {
    void window.bridge.checkVoice().then(setSupport).catch(fail);
  }, [fail]);

  useEffect(() => {
    let current = true;
    void window.bridge.getVoiceSettings().then(value => { if (current) setSettings(value); }).catch(fail);
    check();
    const offChanged = window.bridge.onVoiceChanged(setSettings);
    const offProgress = window.bridge.onVoiceInstallProgress(progress => setFraction(current => downloadProgress(current, progress.fraction)));
    // Coming back from System Settings, where the microphone may just have been allowed.
    window.addEventListener('focus', check);
    return () => {
      current = false;
      offChanged();
      offProgress();
      window.removeEventListener('focus', check);
    };
  }, [check, fail]);

  useEffect(() => {
    if (!loaded) return;
    let current = true;
    void window.bridge.getVoiceLanguages(spoken).then(value => { if (current) setLanguages(value); }).catch(fail);
    return () => { current = false; };
  }, [loaded, spoken, fail]);

  const on = settings?.enabled === true;
  const apply = (result: VoiceToggle) => {
    setSettings({ enabled: result.enabled, spoken: result.spoken, written: result.written });
    setSupport(result.support);
  };
  const choose = (next: { spoken: string | null; written: string | null }) => {
    setBusy(true);
    clear();
    window.bridge.setVoiceLanguages(next).then(apply).catch(fail).finally(() => setBusy(false));
  };
  const translate = () => {
    setTranslating(true);
    clear();
    // Closing Apple's window is the user's answer, not a failure.
    window.bridge.downloadVoiceTranslation().catch(failure => { if (!errorMessage(failure).includes('cancelled')) fail(failure); }).finally(() => {
      setTranslating(false);
      check();
    });
  };
  const toggle = (enabled: boolean) => {
    setBusy(true);
    clear();
    window.bridge.setVoiceEnabled(enabled).then(apply).catch(fail).finally(() => setBusy(false));
  };
  const download = () => {
    setFraction(0);
    clear();
    window.bridge.installVoiceModel().catch(fail).finally(() => {
      setFraction(null);
      check();
    });
  };
  const written = settings?.written ?? null;
  const writtenName = languages?.written.find(language => language.id === written)?.name;
  const footer = voiceFooter({
    support, on, fraction, written: writtenName, translating, onCheck: check,
    onPrivacy: () => void window.bridge.openMicrophonePrivacy().catch(fail), onDownload: download, onTranslate: translate,
  });
  // Without on-device speech there is nothing to choose between.
  const choosing = settings !== null && languages !== null && support !== null && support.state !== 'macos-too-old' && support.state !== 'unavailable';
  const spokenName = languages?.spoken.find(language => language.id === spoken)?.name;

  return <>
    <div className="setw-section">
      <span className="setw-section-title">Voice</span>
    </div>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <SettingsCard footer={footer ?? undefined}>
      <SettingsRow title="Enable dictation" subtitle="Speech stays on this Mac.">
        <Toggle label="Enable dictation" on={on}
          disabled={voiceSwitchDisabled(on, fraction === null ? support?.state : 'downloading', busy || translating || settings === null)} onChange={toggle} />
      </SettingsRow>
      {on && <SettingsRow title="Send when I stop talking">
        <Toggle label="Send when I stop talking" on={autoSend.on} onChange={value => saveAutoSend({ ...autoSend, on: value })} />
      </SettingsRow>}
      {on && autoSend.on && <SettingsRow title="Countdown">
        <SelectPill quiet ariaLabel="Countdown before sending" value={String(autoSend.seconds)} label={plural(autoSend.seconds, 'second')}
          options={AUTO_SEND_SECONDS.map(seconds => ({ value: String(seconds), label: plural(seconds, 'second') }))}
          onSelect={value => saveAutoSend({ ...autoSend, seconds: Number(value) })} />
      </SettingsRow>}
      {choosing && <>
        <SettingsRow title="I speak">
          <SelectPill quiet ariaLabel="Spoken language" value={spoken ?? ''} label={spokenName ?? 'This Mac’s language'} disabled={busy || translating}
            options={[{ value: '', label: 'This Mac’s language' }, ...languages.spoken.map(language => ({ value: language.id, label: language.name }))]}
            onSelect={value => choose({ spoken: value === '' ? null : value, written })} />
        </SettingsRow>
        <SettingsRow title="Write it in">
          <SelectPill quiet ariaLabel="Written language" value={written ?? ''} label={writtenName ?? 'Same as I speak'} disabled={busy || translating}
            options={[{ value: '', label: 'Same as I speak' }, ...languages.written.map(language => ({ value: language.id, label: language.name }))]}
            onSelect={value => choose({ spoken, written: value === '' ? null : value })} />
        </SettingsRow>
      </>}
    </SettingsCard>
  </>;
}

/** Today and Assistant need the user's opt-in and a usable Development agent; Voice needs the opt-in and a Mac that supports it. */
export default function FeaturesPage() {
  return <div className="setw-page">
    <h1>Features</h1>
    <TodayFeature />
    <AssistantFeature />
    <VoiceFeature />
  </div>;
}
