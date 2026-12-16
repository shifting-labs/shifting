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
import type { AppPreferencesDto, AutomationLevel, DevelopmentAutomationDto, ModelProviderDto } from '../types';
import { AUTOMATION_STEPS, includesLevel, levelIndex } from '../agents/developmentAutomation';
import { AutomationSlider, CiProviderSelect } from '../agents/AutomationControl';
import { SelectPill, SettingsCard, SettingsRow } from './primitives';

const MERGE_DELAYS = [0, 10, 30, 60, 120, 1440];

function delayLabel(minutes: number): string {
  return minutes === 0 ? 'No delay' : minutes < 60 ? `${minutes} minutes` : minutes === 60 ? '1 hour' : `${minutes / 60} hours`;
}

const STOP_LABELS: Record<AutomationLevel, string> = {
  COMMIT: 'Commit', DRAFT_PR: 'Draft PR', CI_FIX: 'Fix CI', REVIEW_FIX: 'Fix reviews', MERGE: 'Merge',
};

export function AutomationLevelRow({ value, onChange }: { value: AutomationLevel; onChange?: (level: AutomationLevel) => void }) {
  const step = AUTOMATION_STEPS[levelIndex(value)];
  const stops = value === 'COMMIT' ? AUTOMATION_STEPS : AUTOMATION_STEPS.slice(1);
  return <SettingsRow title={step.title} subtitle={step.description}>
    <div className="agt-auto-inline">
      <AutomationSlider value={value} onChange={onChange} />
      <div className="setw-automation-labels" aria-hidden="true">
        {stops.map(({ level }) => <span key={level} className={level === value ? 'is-current' : undefined}>{STOP_LABELS[level]}</span>)}
      </div>
    </div>
  </SettingsRow>;
}

export default function WorkflowPage({ value, providers, preferences, error, onChange, onPreferences }: {
  value: DevelopmentAutomationDto | null;
  providers: ModelProviderDto[];
  preferences: AppPreferencesDto | null;
  onPreferences: (value: AppPreferencesDto) => void;
  error: string | null;
  onChange: (value: DevelopmentAutomationDto) => void;
}) {
  return <div className="setw-page">
    <h1>Workflow</h1>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {value === null ? <div className="setw-row-empty">Loading automation settings…</div> : <>
      <SettingsCard>
        <AutomationLevelRow value={value.level} onChange={level => onChange({ ...value, level })} />
        {includesLevel(value.level, 'CI_FIX') && <div className="setw-row">
          <CiProviderSelect value={value.ciLaneId} providers={providers} onChange={ciLaneId => onChange({ ...value, ciLaneId })} />
        </div>}
        {includesLevel(value.level, 'MERGE') && preferences !== null && <SettingsRow title="Auto-merge delay"
          subtitle="Time to stop an eligible merge. Also applies to merges already waiting.">
          <SelectPill quiet ariaLabel="Auto-merge delay" value={String(preferences.autoMergeDelayMinutes)} label={delayLabel(preferences.autoMergeDelayMinutes)}
            options={MERGE_DELAYS.map(minutes => ({ value: String(minutes), label: delayLabel(minutes) }))}
            onSelect={minutes => onPreferences({ ...preferences, autoMergeDelayMinutes: Number(minutes) })} />
        </SettingsRow>}
      </SettingsCard>
      <p className="setw-footnote">Each step includes the ones before it. You can override this default before a new task starts.</p>
      {includesLevel(value.level, 'CI_FIX') && <p className="setw-footnote">CI monitoring has no time limit. It allows up to 3 repairs per run and 3 reruns per revision.</p>}
    </>}
  </div>;
}
