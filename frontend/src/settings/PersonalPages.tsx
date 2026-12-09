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
import { TriangleAlert } from 'lucide-react';
import { useEffect, useState } from 'react';
import { OPEN_SETUP } from '../onboarding/setup';
import { readBrowserDisplayMode, saveBrowserDisplayMode, type BrowserDisplayMode } from '../browserPreferences';
import type { AppPreferencesDto, AppThemeDto, QuietHoursDto } from '../types';
import { FocusBreakSettings } from '../focus/FocusBreakSettings';
import { BrowserSpacesCard } from './BrowserSpacesCard';
import { DefaultBrowserCard } from './DefaultBrowserCard';
import { DownloadsCard } from './DownloadsCard';
import { SitePermissionsCard } from './SitePermissionsCard';
import { HistoryDataCard } from './HistoryDataCard';
import { LidClosedCard } from './LidClosedCard';
import { PasswordsCard, PasswordsPage } from './PasswordsPages';
import { ZOOM_STEPS, zoomLabel } from '../zoomSteps';
import { Segmented, SelectPill, SettingsCard, SettingsRow, TimePill, Toggle } from './primitives';
import { SidebarRowPreview } from '../agents/RunningTasks';
import { saveSidebarRowStyle, useSidebarRowStyle, type SidebarRowStyle } from '../agents/sidebarRowStyle';

const ROW_STYLES: { value: SidebarRowStyle; label: string }[] = [{ value: 'full', label: 'Full' }, { value: 'compact', label: 'Single line' }];

const RETENTION_DAYS = [3, 7, 14, 30, 90];
const RECENT_DAYS = [7, 14, 30, 90];

function dayLabel(days: number): string {
  return days === 1 ? '1 day' : `${days} days`;
}

export function daysPill(value: number, choices: number[], ariaLabel: string, onSelect: (days: number) => void) {
  return (
    <SelectPill
      quiet
      ariaLabel={ariaLabel}
      value={String(value)}
      label={dayLabel(value)}
      options={choices.map(days => ({ value: String(days), label: dayLabel(days) }))}
      onSelect={next => onSelect(Number(next))}
    />
  );
}

export function GeneralPage({ preferences, quietHours, quietHoursBusy, version, clearing, error, onChange, onQuietHours, onClearRecent }: {
  preferences: AppPreferencesDto;
  quietHours: QuietHoursDto | null;
  quietHoursBusy: boolean;
  version: string;
  clearing: boolean;
  error: string | null;
  onChange: (next: AppPreferencesDto) => void;
  onQuietHours: (next: QuietHoursDto) => void;
  onClearRecent: () => void;
}) {
  const [confirming, setConfirming] = useState(false);
  const [lidError, setLidError] = useState<string | null>(null);

  return (
    <div className="setw-page">
      <h1>General</h1>
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
      {lidError !== null && <div className="setw-error setw-note" role="alert"><TriangleAlert size={14} aria-hidden />{lidError}</div>}
      <SettingsCard>
        <SettingsRow title="Setup guide" subtitle="Revisit appearance, agents, automation, and feature previews.">
          <Button variant="outline" type="button" className="setw-btn" onClick={() => window.dispatchEvent(new Event(OPEN_SETUP))}>Open setup</Button>
        </SettingsRow>
      </SettingsCard>

      <FocusBreakSettings />

      <div className="setw-section"><span className="setw-section-title">Background refresh</span></div>
      <SettingsCard>
        {quietHours === null ? <div className="setw-row-empty">Loading quiet hours…</div> : <div className="setw-quiet-hours">
          <SettingsRow title="Quiet hours" subtitle="Code hosting and Jira · this Mac’s local time">
            <TimePill ariaLabel="Quiet hours start" minute={quietHours.startMinute} disabled={!quietHours.enabled || quietHoursBusy}
              onSelect={startMinute => onQuietHours({ ...quietHours, startMinute })} />
            <span className="setw-row-sub">to</span>
            <TimePill ariaLabel="Quiet hours end" minute={quietHours.endMinute} disabled={!quietHours.enabled || quietHoursBusy}
              onSelect={endMinute => onQuietHours({ ...quietHours, endMinute })} />
            <Toggle on={quietHours.enabled} label="Pause background refresh during quiet hours" disabled={quietHoursBusy} onChange={enabled => onQuietHours({ ...quietHours, enabled })} />
          </SettingsRow>
        </div>}
        <div className="setw-foot-row"><span>Manual refresh and desktop notifications remain available during quiet hours.</span></div>
      </SettingsCard>

      <div className="setw-section"><span className="setw-section-title">Tasks</span></div>
      <SettingsCard>
        <SettingsRow title="Keep detailed task runtime">
          {daysPill(
            preferences.taskRetentionDays,
            RETENTION_DAYS,
            'Keep detailed task runtime',
            days => onChange({ ...preferences, taskRetentionDays: days }),
          )}
        </SettingsRow>
      </SettingsCard>

      <LidClosedCard onError={setLidError} />

      <div className="setw-section">
        <span className="setw-section-title">Recent</span>
        <span className="setw-section-note">this Mac only — never synced</span>
      </div>
      <SettingsCard>
        <SettingsRow title="Keep what you touched">
          {daysPill(
            preferences.recentRetentionDays,
            RECENT_DAYS,
            'Keep what you touched',
            days => onChange({ ...preferences, recentRetentionDays: days }),
          )}
        </SettingsRow>
        <SettingsRow title="Clear history">
          {confirming ? (
            <>
              <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={clearing} onClick={onClearRecent}>
                {clearing ? 'Clearing…' : 'Clear everything'}
              </Button>
              <Button variant="outline" type="button" className="setw-btn" onClick={() => setConfirming(false)}>Cancel</Button>
            </>
          ) : (
            <Button variant="destructive" type="button" className="setw-btn is-danger" onClick={() => setConfirming(true)}>Clear…</Button>
          )}
        </SettingsRow>
      </SettingsCard>

      <div className="setw-version">Shifting {version}</div>
    </div>
  );
}

export function AppearancePage({ preferences, error, onChange }: {
  preferences: AppPreferencesDto;
  error: string | null;
  onChange: (next: AppPreferencesDto) => void;
}) {
  const rowStyle = useSidebarRowStyle();
  return (
    <div className="setw-page">
      <h1>Appearance</h1>
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
      <SettingsCard>
        <SettingsRow title="Theme">
          <Segmented<AppThemeDto>
            label="Theme"
            value={preferences.theme}
            options={[
              { value: 'SYSTEM', label: 'System' },
              { value: 'LIGHT', label: 'Light' },
              { value: 'DARK', label: 'Dark' },
            ]}
            onChange={theme => onChange({ ...preferences, theme })}
          />
        </SettingsRow>
      </SettingsCard>
      <div className="setw-footnote">System follows your Mac’s appearance, including automatic changes.</div>
      <SettingsCard>
        <SettingsRow title="Sidebar rows" />
        <div className="setw-rowstyles" role="radiogroup" aria-label="Sidebar rows">
          {ROW_STYLES.map(option => (
            <button key={option.value} type="button" role="radio" aria-checked={rowStyle === option.value}
              className={`setw-rowstyle${rowStyle === option.value ? ' is-current' : ''}`} onClick={() => saveSidebarRowStyle(option.value)}>
              <SidebarRowPreview rowStyle={option.value} />
              <span className="setw-rowstyle__name">{option.label}</span>
            </button>
          ))}
        </div>
      </SettingsCard>
      <div className="setw-footnote">Full adds each task’s time, model, and pull request, issue or ticket on a second line.</div>
    </div>
  );
}

export function BrowserPage() {
  const [mode, setMode] = useState(readBrowserDisplayMode);
  const [zoom, setZoom] = useState<number | null>(null);
  const [zoomError, setZoomError] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getDefaultPageZoom().then(level => { if (current) setZoom(level); }, () => {});
    return () => { current = false; };
  }, []);
  // Passwords is a page under Browser: #/settings/personal/browser/passwords.
  const [hash, setHash] = useState(window.location.hash);
  useEffect(() => {
    const changed = () => setHash(window.location.hash);
    window.addEventListener('hashchange', changed);
    return () => window.removeEventListener('hashchange', changed);
  }, []);
  if (hash.split('?')[0].endsWith('/browser/passwords')) return <PasswordsPage />;

  return (
    <div className="setw-page">
      <h1>Browser</h1>
      <DefaultBrowserCard />
      <BrowserSpacesCard />
      <PasswordsCard />
      <SitePermissionsCard />
      <DownloadsCard />
      <div className="setw-section"><span className="setw-section-title">Pages</span></div>
      <SettingsCard>
        <SettingsRow title="Full screen behavior"
          subtitle="Zoom opens a centered view at about 80% of the window size. Full screen fills the window.">
          <Segmented<BrowserDisplayMode>
            label="Full screen behavior"
            value={mode}
            options={[
              { value: 'zoom', label: 'Zoom' },
              { value: 'fullscreen', label: 'Full screen' },
            ]}
            onChange={next => { saveBrowserDisplayMode(next); setMode(next); }}
          />
        </SettingsRow>
        {zoom !== null && <SettingsRow title="Page zoom" subtitle="For sites you haven't zoomed yourself. Sites you zoom keep their own size.">
          <SelectPill ariaLabel="Page zoom" value={String(zoom)} label={zoomLabel(zoom)}
            options={ZOOM_STEPS.map(level => ({ value: String(level), label: zoomLabel(level) }))}
            onSelect={value => {
              setZoomError(null);
              void window.bridge.setDefaultPageZoom(Number(value)).then(() => setZoom(Number(value)),
                cause => setZoomError(cause instanceof Error ? cause.message : 'Unable to save the zoom.'));
            }} />
        </SettingsRow>}
      </SettingsCard>
      {zoomError !== null && <div className="setw-error" role="alert">{zoomError}</div>}
      <div className="setw-footnote">Saved on this Mac. Applies when you open the browser.</div>
      <HistoryDataCard />
    </div>
  );
}
