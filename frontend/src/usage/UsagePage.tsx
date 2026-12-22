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
import { Fragment, useEffect, useState, type CSSProperties } from 'react';
import { RefreshCw } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import type { ModelOptionDto, ProviderUsageDto, TokenUsageDto, UsageAccountDto } from '../types';
import { modelName } from '../agents/AgentConversation';
import { settingsRoute } from '../settings/routes';
import { ProviderIcon } from '../agents/ProviderIcon';
import { LimitChart } from './LimitChart';
import { ModelSquares, Punchcard, tokenCount } from './TokenCharts';
import DailyLearning from './DailyLearning';
import './usage.css';

// Claude's command line leaves out the limit resets an account holds and points here for them, so the page can only link to them.
const CLAUDE_USAGE = 'https://claude.ai/settings/usage';

type Loaded = { accounts: UsageAccountDto[]; usage: (ProviderUsageDto | null)[]; tokens: TokenUsageDto | null };

/** Plan limits and token counts, a page of the Account window. It reads while it shows, every minute. */
export default function UsagePage() {
  const [data, setData] = useState<Loaded | null>(null);
  const [models, setModels] = useState<ModelOptionDto[]>([]);
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true);
  const [revision, setRevision] = useState(0);
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 15_000);
    const poll = window.setInterval(() => setRevision(value => value + 1), 60_000);
    void window.bridge.getModelSettings().then(settings => setModels(settings.providers.flatMap(provider => provider.models))).catch(() => undefined);
    return () => { window.clearInterval(timer); window.clearInterval(poll); };
  }, []);
  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    void (async () => {
      try {
        const accounts = await window.bridge.getUsageAccounts();
        const [usage, tokens] = await Promise.all([
          Promise.all(accounts.map(account => window.bridge.getProviderUsage(account.id)
            .then(result => result.accountId === account.id ? result : null).catch(() => null))),
          window.bridge.getTokenUsage(Intl.DateTimeFormat().resolvedOptions().timeZone).catch(() => null),
        ]);
        if (!cancelled) {
          // A failed background read keeps the last good one, which turns stale after a minute and a half.
          setData(previous => ({
            accounts,
            usage: usage.map((fresh, index) => fresh ?? previous?.usage[previous.accounts.findIndex(account => account.id === accounts[index].id)] ?? null),
            tokens: tokens ?? previous?.tokens ?? null,
          }));
          setError(false);
          setNow(Date.now());
        }
      }
      catch {
        if (!cancelled) setError(true);
      }
      finally {
        if (!cancelled) setLoading(false);
      }
    })();
    return () => { cancelled = true; };
  }, [revision]);
  const checked = data?.usage.reduce((latest, usage) => Math.max(latest, usage === null ? 0 : Date.parse(usage.checkedAt)), 0) ?? 0;
  return <div className="setw-page usage-page">
    <div className="usage-head">
      <h1>Usage</h1>
      {checked > 0 && <span className="usage-muted">Checked {new Date(checked).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}</span>}
      <button type="button" className="usage-icon-button" aria-label="Refresh usage" title="Refresh usage (cached for up to a minute)" disabled={loading}
        onClick={() => setRevision(value => value + 1)}><span className={`sh-spinner${loading ? ' is-spinning' : ''}`}><RefreshCw size={16} aria-hidden="true" /></span></button>
    </div>
    {data === null ? (error
      ? <div className="usage-empty" role="status">Couldn’t load usage.
        <Button variant="outline" size="sm" type="button" disabled={loading} onClick={() => setRevision(value => value + 1)}>Try again</Button>
      </div>
      : <p className="usage-empty" role="status">Loading usage…</p>)
      : <>
        <Limits data={data} now={now} failed={error} />
        <Tokens tokens={data.tokens} models={models} />
      </>}
    <DailyLearning />
  </div>;
}

function Limits({ data, now, failed }: { data: Loaded; now: number; failed: boolean }) {
  const rows = data.accounts.map((account, index) => ({ account, usage: data.usage[index] }));
  const plans = rows.filter(row => !row.account.id.startsWith('api-key-'));
  const keys = rows.filter(row => row.account.id.startsWith('api-key-'));
  const hasLimits = plans.some(row => (row.usage?.windows.length ?? 0) > 0);
  const columns = Math.max(2, ...plans.map(row => row.usage?.windows.length ?? 0));
  // A failed refresh or a read older than a minute and a half no longer says where use is heading.
  const stale = (usage: ProviderUsageDto) => failed || now - Date.parse(usage.checkedAt) > 90_000;
  return <section aria-label="Plan limits">
    <div className="setw-section">
      <span className="setw-section-title">Plan limits</span>
      {hasLimits && <span className="setw-section-note">Projected at the current rate</span>}
    </div>
    <div className="setw-card usage-card">
      {rows.length === 0 && <p className="usage-empty">No accounts to report yet. <a className="setw-link" href={settingsRoute('models')}>Manage model accounts</a></p>}
      <div className="usage-lim" style={{ '--usage-columns': columns } as CSSProperties}>
        {plans.map(({ account, usage }) => <Fragment key={account.id}>
          <div className="usage-acct">
            <ProviderIcon id={account.id} />
            <div className="usage-cut"><div className="usage-aname usage-cut" title={account.label}>{account.label}</div>
              {usage?.plan != null && <div className="usage-muted usage-plan">{usage.plan.replaceAll('_', ' ')} plan</div>}</div>
            {account.id.startsWith('claude') && (usage?.windows.length ?? 0) > 0 && <Button variant="outline" size="sm" type="button"
              title="Open Claude’s usage page in the browser" onClick={() => void window.bridge.openInAppBrowser(CLAUDE_USAGE)}>Check resets</Button>}
          </div>
          {usage === null ? <p className="usage-note">Couldn’t read this account. Try again.</p>
            : usage.windows.length === 0 ? <p className="usage-note">{usage.message ?? 'This account shows no limits.'}</p>
            : usage.windows.map(window => <LimitChart key={window.id} window={window} now={now} stale={stale(usage)} />)}
        </Fragment>)}
      </div>
      {hasLimits && <div className="usage-key">
        <span><i />Used so far</span><span><i className="is-lead" />At this rate</span><span><i className="is-pace" />Even pace</span><span><i className="is-out" />Out until reset</span>
      </div>}
      {keys.map(({ account, usage }) => {
        const [provider, alias] = account.label.split(' · ');
        return <div key={account.id} className="usage-krow">
          <ProviderIcon id={provider} />
          <span className="usage-cut usage-grow">{provider}{alias !== undefined && <span className="usage-muted"> · {alias}</span>}</span>
          {usage === null ? <span className="usage-muted">Couldn’t read balance</span>
            : usage.balances.length > 0 ? <span>{usage.balances.map(balance => new Intl.NumberFormat(undefined, { style: 'currency', currency: balance.currency }).format(balance.amount)).join(' · ')}
              <span className="usage-muted"> balance</span></span>
            : <span className="usage-muted usage-cut" title={usage.message ?? undefined}>{usage.message ?? 'No balance to show'}</span>}
        </div>;
      })}
    </div>
  </section>;
}

function Tokens({ tokens, models }: { tokens: TokenUsageDto | null; models: ModelOptionDto[] }) {
  if (tokens === null) {
    return <section aria-label="Tokens">
      <div className="setw-section"><span className="setw-section-title">Tokens</span></div>
      <div className="setw-card usage-card"><p className="usage-empty">Couldn’t read token counts.</p></div>
    </section>;
  }
  const total = (days: TokenUsageDto['days']) => days.reduce((sum, day) => sum + day.tokens.reduce((a, b) => a + b, 0), 0);
  const perModel = tokens.days.reduce((sums, day) => sums.map((sum, index) => sum + day.tokens[index]), new Array<number>(tokens.models.length + 1).fill(0));
  const periods = [['today', tokens.days.slice(-1)], ['last 7 days', tokens.days.slice(-7)], ['last 30 days', tokens.days]] as const;
  return <section aria-label="Tokens">
    <div className="setw-section"><span className="setw-section-title">Tokens</span><span className="setw-section-note">Shifting tasks on this Mac</span></div>
    <div className="setw-card usage-card">
      {total(tokens.days) === 0 ? <p className="usage-empty">No agent tasks ran in the last 30 days.</p> : <>
        <div className="usage-totals">
          {periods.map(([label, days]) => <span key={label}><span className="usage-tnum">{tokenCount(total(days))}</span>{label}</span>)}
        </div>
        <div className="usage-tokrow">
          <div className="usage-tokpunch"><div className="usage-muted usage-sub">When agents ran, last 7 days</div><Punchcard hours={tokens.hours} /></div>
          <div className="usage-tokmodels"><div className="usage-muted usage-sub">By model, last 30 days</div>
            <ModelSquares names={tokens.models.map(id => modelName(models, id))} totals={perModel} /></div>
        </div>
      </>}
    </div>
  </section>;
}
