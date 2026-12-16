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
import { clock } from '@shifting/ui/displayText';
import { Button } from '@shifting/ui/slate';
import { useEffect, useState, type ReactNode } from 'react';
import { Download, LogIn, RefreshCw } from 'lucide-react';
import { ProviderIcon } from '../agents/ProviderIcon';
import ProviderSignInDialog from '../agents/ProviderSignInDialog';
import { bytes } from '../resources/model';
import type { ModelProviderDto, PartProgress } from '../types';
import { isAntigravityAccount, isCodexAccount, isDeepSeekKeyLane, providerAvailable, providerStatusLabel, runsOnCodex } from './model';
import { SettingsRow, StatusDot, dotTone } from './primitives';

/** Codex as work on this Mac gets it, the first time it's picked: whether it's still to come, and its download. None when the app carries it. */
function useCodexPart(missing: boolean): { offered: boolean; progress: PartProgress | null } {
  const [offered, setOffered] = useState(false);
  const [progress, setProgress] = useState<PartProgress | null>(null);
  useEffect(() => {
    const parts = window.bridge?.parts;
    if (!missing || parts === undefined) return;
    let live = true;
    void parts.list().then(list => {
      const codex = list.find(part => part.name === 'codex');
      if (live && codex !== undefined) { setOffered(!codex.ready); setProgress(codex.progress); }
    }).catch(() => { /* no parts here */ });
    const stop = parts.onChanged(next => { if (next.name === 'codex') setProgress(next); });
    return () => { live = false; stop(); };
  }, [missing]);
  return { offered: missing && offered, progress };
}

/** Where Codex's download is, in the row's words. */
function codexDownload(progress: PartProgress | null): string | null {
  if (progress?.state === 'downloading') return `Downloading Codex${progress.total > 0 ? ` · ${bytes(progress.received) || '0 MB'} of ${bytes(progress.total)}` : '…'}`;
  if (progress?.state === 'checking') return 'Checking Codex…';
  return progress?.state === 'failed' ? progress.error ?? 'The download stopped.' : null;
}

/** A check refreshes every provider and login in the current scope. */
export function ProvidersHeading({ checkedAt, checking, onCheck }: {
  checkedAt?: string | null;
  checking: boolean;
  onCheck: () => void;
}) {
  return <div className="setw-section">
    <span className="setw-section-title">Providers</span>
    {checkedAt && <span className="setw-section-note">Last checked {clock(new Date(checkedAt))}</span>}
    <Button variant="outline" size="sm" type="button" disabled={checking} onClick={onCheck}>
      <RefreshCw aria-hidden="true" /><span>{checking ? 'Checking…' : 'Check all'}</span>
    </Button>
  </div>;
}

export default function ProviderRow({ provider, checking, account = false, onSignIn, onCheck, children }: {
  provider: ModelProviderDto;
  checking: boolean;
  account?: boolean;
  onSignIn?: (providerId: string) => void;
  onCheck: () => void;
  children?: ReactNode;
}) {
  const [installing, setInstalling] = useState(false);
  const codex = useCodexPart(runsOnCodex(provider.id) && provider.readiness === 'CLI_MISSING');
  const downloading = codex.progress?.state === 'downloading' || codex.progress?.state === 'checking';
  const status = providerStatusLabel(provider.readiness, checking, provider.id);
  // Accounts share the one agy, which the Antigravity CLI row installs.
  const canInstall = provider.id === 'antigravity' && provider.readiness === 'CLI_MISSING';
  const available = providerAvailable(provider.readiness);
  const title = provider.id === 'claude' ? `Claude Code${account ? '' : ' CLI'} · Default account`
    : account || isDeepSeekKeyLane(provider.id) ? provider.label : `${provider.label} CLI`;
  return <SettingsRow title={<><ProviderIcon id={provider.id} />{title}</>} subtitle={
    <span className="setw-status">
      <StatusDot tone={dotTone(status.tone)} />
      <span>{codex.offered && codexDownload(codex.progress) !== null ? codexDownload(codex.progress)
        : account && provider.readiness === 'AUTHENTICATION_REQUIRED' && provider.diagnostic ? provider.diagnostic : status.label}
        {codex.offered && codexDownload(codex.progress) === null
          ? isDeepSeekKeyLane(provider.id) ? ' · Runs through Codex, so it downloads with it' : ' · Downloads first, then you sign in' : ''}
        {(account || provider.id === 'claude') && available && provider.diagnostic ? ` · ${provider.diagnostic}` : ''}
        {isAntigravityAccount(provider.id) && provider.readiness === 'CLI_MISSING' && !checking ? ' · Install agy, then check again' : ''}
        {provider.readiness === 'UNSUPPORTED' && provider.diagnostic ? ` · ${provider.diagnostic}` : ''}
        {provider.version ? ` · v${provider.version}` : ''}</span>
    </span>
  }>
    {onSignIn !== undefined && provider.readiness === 'AUTHENTICATION_REQUIRED' && (!isCodexAccount(provider.id) || provider.signInCommand) && (
      <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={() => onSignIn(provider.id)}>
        <LogIn size={12} color="var(--muted-foreground)" /><span>Sign in</span>
      </Button>
    )}
    {canInstall && <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={() => setInstalling(true)}>
      <Download size={12} color="var(--muted-foreground)" /><span>Install</span>
    </Button>}
    {codex.offered && <Button variant="outline" type="button" className="setw-btn" disabled={checking || downloading}
      onClick={() => { window.bridge.parts.fetch('codex').then(() => onCheck(), () => { /* the row says why */ }); }}>
      <Download size={12} color="var(--muted-foreground)" /><span>{downloading ? 'Downloading…' : 'Download'}</span>
    </Button>}
    {children}
    {installing && <ProviderSignInDialog laneId={provider.id} providerName={title} install bridge={window.bridge}
      onClose={installed => { setInstalling(false); if (installed) onCheck(); }} />}
  </SettingsRow>;
}
