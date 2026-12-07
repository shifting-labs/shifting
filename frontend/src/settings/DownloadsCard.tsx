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
import { useEffect, useState } from 'react';
import { SettingsCard, SettingsRow, Toggle } from './primitives';

/** Settings → Browser → Downloads: where web pages save files. */
export function DownloadsCard() {
  const [settings, setSettings] = useState<{ folder: string; ask: boolean } | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getDownloadSettings().then(next => { if (current) setSettings(next); }, () => {});
    return () => { current = false; };
  }, []);
  if (settings === null) return null;
  const fail = (cause: unknown) => setError(cause instanceof Error ? cause.message : 'Unable to save this setting.');
  return <>
    <div className="setw-section"><span className="setw-section-title">Downloads</span></div>
    <SettingsCard>
      <SettingsRow title="Save files to" subtitle={<span className="setw-mono">{settings.folder.replace(/^\/Users\/[^/]+/, '~')}</span>}>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => {
          setError(null);
          void window.bridge.chooseDownloadsFolder().then(folder => { if (folder !== null) setSettings({ ...settings, folder }); }, fail);
        }}>Change…</Button>
      </SettingsRow>
      <SettingsRow title="Ask where to save each file">
        <Toggle on={settings.ask} label="Ask where to save each file" onChange={ask => {
          setError(null);
          void window.bridge.setDownloadsAsk(ask).then(() => setSettings({ ...settings, ask }), fail);
        }} />
      </SettingsRow>
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
  </>;
}
