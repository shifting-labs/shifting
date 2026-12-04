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
import { useState, type ReactNode } from 'react';
import { Download, LogIn, RefreshCw } from 'lucide-react';
import { ProviderIcon } from '../agents/ProviderIcon';
import ProviderSignInDialog from '../agents/ProviderSignInDialog';
import type { ModelProviderDto } from '../types';
import { isAntigravityAccount, isCodexAccount, isDeepSeekKeyLane, providerAvailable, providerStatusLabel } from './model';
import { SettingsRow, StatusDot, dotTone } from './primitives';

export default function ProviderRow({ provider, checking, account = false, onSignIn, onCheck, children }: {
  provider: ModelProviderDto;
  checking: boolean;
  account?: boolean;
  onSignIn?: (providerId: string) => void;
  onCheck?: () => void;
  children?: ReactNode;
}) {
  const [installing, setInstalling] = useState(false);
  const status = providerStatusLabel(provider.readiness, checking, provider.id);
  // Accounts share the one agy, which the Antigravity CLI row installs.
  const canInstall = provider.id === 'antigravity' && provider.readiness === 'CLI_MISSING';
  const available = providerAvailable(provider.readiness);
  const title = provider.id === 'claude' ? `Claude Code${account ? '' : ' CLI'} · Default account`
    : account || isDeepSeekKeyLane(provider.id) ? provider.label : `${provider.label} CLI`;
  return <SettingsRow title={<><ProviderIcon id={provider.id} />{title}</>} subtitle={
    <span className="setw-status">
      <StatusDot tone={dotTone(status.tone)} />
      <span>{account && provider.readiness === 'AUTHENTICATION_REQUIRED' && provider.diagnostic ? provider.diagnostic : status.label}
        {(account || provider.id === 'claude') && available && provider.diagnostic ? ` · ${provider.diagnostic}` : ''}
        {isAntigravityAccount(provider.id) && provider.readiness === 'CLI_MISSING' && !checking ? ' · Install agy, then check again' : ''}
        {provider.readiness === 'UNSUPPORTED' && provider.diagnostic ? ` · ${provider.diagnostic}` : ''}
        {provider.version ? ` · v${provider.version}` : ''}</span>
    </span>
  }>
    {onSignIn !== undefined && provider.readiness === 'AUTHENTICATION_REQUIRED' && (!isCodexAccount(provider.id) || provider.signInCommand) && (
      <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={() => onSignIn(provider.id)}>
        <LogIn size={12} strokeWidth={2.2} color="var(--muted-foreground)" /><span>Sign in</span>
      </Button>
    )}
    {canInstall && <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={() => setInstalling(true)}>
      <Download size={12} strokeWidth={2.2} color="var(--muted-foreground)" /><span>Install</span>
    </Button>}
    {onCheck !== undefined && <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={onCheck}>
      <RefreshCw size={12} strokeWidth={2.2} color="var(--muted-foreground)" /><span>{checking ? 'Checking…' : 'Check'}</span>
    </Button>}
    {children}
    {installing && <ProviderSignInDialog laneId={provider.id} providerName={title} install bridge={window.bridge}
      onClose={installed => { setInstalling(false); if (installed) onCheck?.(); }} />}
  </SettingsRow>;
}
