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
import { Fragment, useCallback, useEffect, useState } from 'react';
import type { HostingConnectionDto, HostingContributionsDto, TokenActivityDto, UserProfileDto } from '../types';
import Avatar from '../Avatar';
import YearInCodeHeatmap from '../YearInCodeHeatmap';
import { getCached, getCachedFresh, setCached } from '../dataCache';
import { countLevel, quartileLevel, readStored, writeStored, yearWeeks } from './calendar';
import HeatmapGrid, { levelColor, type HeatmapTone } from './HeatmapGrid';

type Props = {
  profile: UserProfileDto | null;
  /** True until the profile read settles; without a profile afterwards, GitHub isn't connected. */
  profileLoading: boolean;
  onSelectDay?: (date: string) => void;
};

type Source = { key: string; tone: HeatmapTone; name: string; connection?: HostingConnectionDto };

const FRONT_KEY = 'home:contribution-deck:front';
const GITLAB_ACCOUNTS_KEY = 'home:contribution-deck:gitlab-accounts';
const TOKENS_KEY = 'home:contribution-deck:tokens';
const GITLAB_CACHE_TTL_MS = 8 * 60 * 60 * 1000;
const compact = new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 });

function storedFront(): string | null {
  try {
    return window.localStorage.getItem(FRONT_KEY);
  }
  catch {
    return null;
  }
}

function plural(count: number, noun: string): string {
  return `${noun}${count === 1 ? '' : 's'}`;
}

/**
 * The home page's lead card: a deck with one heatmap per source the user set up — GitHub contributions, each connected GitLab
 * account, and the tokens ByteQuay's agents used. The other cards peek out above the front one; clicking an edge brings it forward.
 */
function ContributionCard({ profile, profileLoading, onSelectDay }: Props) {
  const [gitlab, setGitlab] = useState<HostingConnectionDto[]>(() => getCached<HostingConnectionDto[]>(GITLAB_ACCOUNTS_KEY) ?? []);
  const [tokens, setTokens] = useState<TokenActivityDto | null>(() => getCached<TokenActivityDto>(TOKENS_KEY) ?? null);
  const [front, setFront] = useState<string | null>(storedFront);
  const [totals, setTotals] = useState<Record<string, string>>({});

  useEffect(() => {
    let active = true;
    // A failed read keeps the last known sources; an absent card is the quiet failure for a background read.
    void window.bridge.listHostingAccounts().then(accounts => {
      if (!active) return;
      const connected = accounts.filter(account => account.instance.provider === 'GITLAB' && account.connected);
      setCached(GITLAB_ACCOUNTS_KEY, connected);
      setGitlab(connected);
    }).catch(() => {});
    void window.bridge.getTokenActivity().then(activity => {
      if (!active) return;
      setCached(TOKENS_KEY, activity);
      setTokens(activity);
    }).catch(() => {});
    return () => { active = false; };
  }, []);

  const report = useCallback((key: string, label: string) => {
    setTotals(previous => previous[key] === label ? previous : { ...previous, [key]: label });
  }, []);
  const reportGitHub = useCallback((total: number) => report('github', total.toLocaleString()), [report]);

  const sources: Source[] = [
    ...(profile || profileLoading ? [{ key: 'github', tone: 'github' as const, name: 'GitHub' }] : []),
    ...gitlab.map(connection => ({ key: `gitlab:${connection.account.id}`, tone: 'gitlab' as const, name: 'GitLab', connection })),
    ...(tokens && tokens.days.length > 0 ? [{ key: 'tokens', tone: 'tokens' as const, name: 'Tokens' }] : []),
  ];
  if (sources.length === 0) return null;
  const top = sources.find(source => source.key === front) ?? sources[0];
  // Nearest card first: the deck keeps its order and only the front changes.
  const behind = sources.filter(source => source !== top);
  const twoGitLab = gitlab.length > 1;

  const bringForward = (key: string) => {
    setFront(key);
    try {
      window.localStorage.setItem(FRONT_KEY, key);
    }
    catch {
      // The front card is a convenience; it resets to the first source.
    }
  };

  return (
    <div className="home-deck">
      {behind.length > 0 && (
        <div className="home-deck__edges">
          {[...behind].reverse().map((source, index) => (
            <button
              key={source.key}
              type="button"
              className="home-deck__edge"
              style={{ marginInline: (behind.length - index) * 12 }}
              onClick={() => bringForward(source.key)}
              title={`Show ${source.name}`}
            >
              <span className="home-deck__dot" style={{ background: levelColor(source.tone, 3) }} aria-hidden="true" />
              <span>{twoGitLab && source.connection ? `${source.name} · ${source.connection.account.login}` : source.name}</span>
              {totals[source.key] && <span className="home-deck__total">{totals[source.key]}</span>}
            </button>
          ))}
        </div>
      )}
      <div className="home-card home-contrib">
        {sources.map(source => (
          // Every card stays laid out in one grid cell, so the deck keeps the tallest card's height and nothing below jumps.
          <div key={source.key} className="home-deck__face" inert={source !== top} aria-hidden={source !== top}>
            {source.key === 'github' && <GitHubFace profile={profile} onSelectDay={onSelectDay} onTotal={reportGitHub} />}
            {source.connection && <GitLabFace connection={source.connection} onSelectDay={onSelectDay} report={report} />}
            {source.key === 'tokens' && tokens && <TokensFace activity={tokens} onSelectDay={onSelectDay} report={report} />}
          </div>
        ))}
      </div>
    </div>
  );
}

function GitHubFace({ profile, onSelectDay, onTotal }: { profile: UserProfileDto | null; onSelectDay?: (date: string) => void; onTotal: (total: number) => void }) {
  return (
    <div className="home-contrib__top">
      <div className="home-contrib__graph">
        {profile
          ? <YearInCodeHeatmap login={profile.login} onSelectDay={onSelectDay} onTotal={onTotal} />
          : <div className="hp-loading">Loading…</div>}
      </div>
      {profile && (
        <div className="home-contrib__bio">
          <div className="home-contrib__bio-id">
            <button
              type="button"
              className="hp-avatar-btn"
              onClick={() => { void window.bridge.openInAppBrowser(profile.htmlUrl); }}
              title="Open GitHub profile"
            >
              <Avatar login={profile.login} avatarUrl={profile.avatarUrl} size={40} className="avatar--profile" />
            </button>
            <div className="home-contrib__bio-names">
              <span className="home-contrib__bio-name">{profile.name ?? profile.login}</span>
              <span className="home-contrib__bio-login">@{profile.login}</span>
            </div>
          </div>
          {profile.bio && <p className="home-contrib__bio-text">{profile.bio}</p>}
          <div className="home-contrib__bio-stats">
            <b>{profile.followers}</b> followers
            <b>{profile.following}</b> following
          </div>
          <div className="home-contrib__bio-meta">
            <b>{profile.publicRepos}</b> public repos
          </div>
        </div>
      )}
    </div>
  );
}

function GitLabFace({ connection, onSelectDay, report }: {
  connection: HostingConnectionDto;
  onSelectDay?: (date: string) => void;
  report: (key: string, label: string) => void;
}) {
  const id = connection.account.id;
  const cacheKey = `home:gitlab-contributions:${id}`;
  const [data, setData] = useState<HostingContributionsDto | null>(
    () => getCached<HostingContributionsDto>(cacheKey) ?? readStored<HostingContributionsDto>(cacheKey)?.value ?? null,
  );
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setFailed(false);
    const stored = readStored<HostingContributionsDto>(cacheKey);
    const fresh = getCachedFresh(cacheKey, GITLAB_CACHE_TTL_MS) || stored && Date.now() - stored.storedAt <= GITLAB_CACHE_TTL_MS;
    if (attempt === 0 && fresh) return;
    void window.bridge.getHostingContributions(id).then(result => {
      if (cancelled) return;
      setCached(cacheKey, result);
      writeStored(cacheKey, result);
      setData(result);
    }).catch(() => { if (!cancelled) setFailed(true); });
    return () => { cancelled = true; };
  }, [id, cacheKey, attempt]);

  const total = data ? Object.values(data.days).reduce((sum, count) => sum + count, 0) : null;
  useEffect(() => {
    if (total !== null) report(`gitlab:${id}`, total.toLocaleString());
  }, [id, total, report]);

  const login = connection.account.login;
  const host = new URL(connection.instance.webBaseUrl).host;
  const retry = <button type="button" className="home-heatmap__retry" onClick={() => setAttempt(value => value + 1)}>Retry</button>;
  return (
    <div className="home-contrib__top">
      <div className="home-contrib__graph">
        {data && total !== null ? (
          <HeatmapGrid
            weeks={yearWeeks(data.days, countLevel)}
            tone="gitlab"
            totalLabel={`${total.toLocaleString()} ${plural(total, 'contribution')} in the last year`}
            tip={day => <><strong className="home-heatmap__tip-count">{day.count}</strong> {plural(day.count, 'contribution')}</>}
            cellTitle={day => `${day.count} ${plural(day.count, 'contribution')} on ${day.date}`}
            status={failed && <div className="home-heatmap__status"><span>Contribution refresh failed. Showing the last successful graph.</span>{retry}</div>}
            onCellClick={day => onSelectDay?.(day.date)}
          />
        ) : failed ? (
          <div className="home-heatmap home-heatmap--empty home-heatmap--error"><span>Contributions temporarily unavailable.</span>{retry}</div>
        ) : <div className="home-heatmap home-heatmap--loading" aria-hidden="true" />}
      </div>
      <div className="home-contrib__bio">
        <div className="home-contrib__bio-id">
          <button
            type="button"
            className="hp-avatar-btn"
            disabled={!data?.profileUrl}
            onClick={() => { if (data?.profileUrl) void window.bridge.openInAppBrowser(data.profileUrl); }}
            title="Open GitLab profile"
          >
            <Avatar login={login} avatarUrl={data?.avatarUrl || null} allowGitHubFallback={false} size={40} className="avatar--profile" />
          </button>
          <div className="home-contrib__bio-names">
            <span className="home-contrib__bio-name">{data?.name || login}</span>
            <span className="home-contrib__bio-login">@{login}</span>
          </div>
        </div>
        <div className="home-contrib__bio-meta">{host}</div>
      </div>
    </div>
  );
}

function TokensFace({ activity, onSelectDay, report }: {
  activity: TokenActivityDto;
  onSelectDay?: (date: string) => void;
  report: (key: string, label: string) => void;
}) {
  const byDate = Object.fromEntries(activity.days.map(day => [day.date, day]));
  const totals = Object.fromEntries(activity.days.map(day => [day.date, day.inputTokens + day.outputTokens]));
  const total = Object.values(totals).reduce((sum, value) => sum + value, 0);
  const busiest = activity.days.reduce<{ date: string; tokens: number } | null>(
    (best, day) => day.inputTokens + day.outputTokens > (best?.tokens ?? 0) ? { date: day.date, tokens: day.inputTokens + day.outputTokens } : best, null);
  const providers = [['Codex', activity.codexTokens], ['Claude', activity.claudeTokens], ['Other', activity.otherTokens]] as const;
  const label = compact.format(total);

  useEffect(() => { report('tokens', label); }, [label, report]);

  return (
    <div className="home-contrib__top">
      <div className="home-contrib__graph">
        <HeatmapGrid
          weeks={yearWeeks(totals, quartileLevel(Object.values(totals)))}
          tone="tokens"
          totalLabel={`${label} tokens in the last year`}
          tip={day => {
            const usage = byDate[day.date];
            return (
              <>
                <strong className="home-heatmap__tip-count">{compact.format(day.count)}</strong> tokens
                {usage && (
                  <span className="home-heatmap__tip-date">
                    Input {compact.format(usage.inputTokens)} · Cached {compact.format(usage.cachedInputTokens)} · Output {compact.format(usage.outputTokens)}
                  </span>
                )}
              </>
            );
          }}
          cellTitle={day => `${compact.format(day.count)} tokens on ${day.date}`}
          onCellClick={day => onSelectDay?.(day.date)}
        />
      </div>
      <div className="home-contrib__bio">
        <div className="home-contrib__bio-names">
          <span className="home-contrib__bio-name">{label} tokens</span>
          <span className="home-contrib__bio-login">ByteQuay tasks</span>
        </div>
        <div className="home-contrib__bio-stats">
          {providers.filter(([, tokens]) => tokens > 0).map(([name, tokens]) => (
            <Fragment key={name}><b>{Math.round(tokens / total * 100)}%</b> {name}</Fragment>
          ))}
        </div>
        {busiest && <div className="home-contrib__bio-meta"><b>{compact.format(busiest.tokens)}</b> busiest day</div>}
      </div>
    </div>
  );
}

export default ContributionCard;
