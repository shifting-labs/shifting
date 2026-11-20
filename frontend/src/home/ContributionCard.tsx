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
import { useEffect, useState } from 'react';
import type { HostingConnectionDto, UserProfileDto } from '../types';
import Avatar from '../Avatar';
import YearInCodeHeatmap from '../YearInCodeHeatmap';
import { getCached, setCached } from '../dataCache';
import { countLevel, useStoredRead, yearWeeks } from './calendar';
import HeatmapGrid from './HeatmapGrid';

const PROFILE_KEY = 'circles:contribution:profile';
const GITLAB_CACHE_TTL_MS = 8 * 60 * 60 * 1000;

/**
 * One account's contributions over the last year, on its Circles page: GitHub's calendar on the account of the signed-in GitHub login,
 * GitLab's on each GitLab account. An account with nothing to show draws no card.
 */
export default function ContributionCard({ provider, accountId, login }: { provider: 'GITHUB' | 'GITLAB'; accountId: number; login: string }) {
  const [profile, setProfile] = useState<UserProfileDto | null>(() => getCached<UserProfileDto>(PROFILE_KEY) ?? null);
  const [gitlab, setGitlab] = useState<HostingConnectionDto | null>(null);

  useEffect(() => {
    let active = true;
    // A failed read draws no card; contributions are a quiet extra on the page.
    if (provider === 'GITHUB') {
      void Promise.resolve().then(() => window.bridge.getUserProfile()).then(value => {
        setCached(PROFILE_KEY, value);
        if (active) setProfile(value);
      }, () => undefined);
    }
    else {
      void Promise.resolve().then(() => window.bridge.listHostingAccounts()).then(accounts => {
        if (active) setGitlab(accounts.find(account => account.instance.provider === 'GITLAB' && account.connected && account.account.id === accountId) ?? null);
      }, () => undefined);
    }
    return () => { active = false; };
  }, [provider, accountId]);

  if (provider === 'GITHUB') {
    return profile !== null && profile.login.toLowerCase() === login.toLowerCase() ? <div className="home-card home-contrib"><GitHubFace profile={profile} /></div> : null;
  }
  return gitlab === null ? null : <div className="home-card home-contrib"><GitLabFace connection={gitlab} /></div>;
}

function GitHubFace({ profile }: { profile: UserProfileDto }) {
  return (
    <div className="home-contrib__top">
      <div className="home-contrib__graph">
        <YearInCodeHeatmap login={profile.login} />
      </div>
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
    </div>
  );
}

function GitLabFace({ connection }: { connection: HostingConnectionDto }) {
  const id = connection.account.id;
  const { data, failed, retry: refetch } = useStoredRead(`home:gitlab-contributions:${id}`, GITLAB_CACHE_TTL_MS, () => window.bridge.getHostingContributions(id));

  const total = data ? Object.values(data.days).reduce((sum, count) => sum + count, 0) : null;

  const login = connection.account.login;
  const host = new URL(connection.instance.webBaseUrl).host;
  const retry = <button type="button" className="home-heatmap__retry" onClick={refetch}>Retry</button>;
  return (
    <div className="home-contrib__top">
      <div className="home-contrib__graph">
        {data && total !== null ? (
          <HeatmapGrid
            weeks={yearWeeks(data.days, countLevel)}
            tone="gitlab"
            total={total}
            status={failed && <div className="home-heatmap__status"><span>Contribution refresh failed. Showing the last successful graph.</span>{retry}</div>}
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
