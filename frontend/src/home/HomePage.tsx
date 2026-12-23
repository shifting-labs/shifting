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
import { jiraIssueLocation } from '../jira/contracts';
import { useEffect, useMemo, useState } from 'react';
import HomeComposer from '../assistant/HomeComposer';
import { useMedalMoment } from '../assistant/Growth';
import { useGrowth } from '../assistant/useGrowth';
import { useRecap } from '../assistant/useRecap';
import { pullReferenceRoute, pullRoute, type AttentionItem } from './attention';
import UpFront, { showGrowth } from './UpFront';
import { AskProvider } from './askInCard';
import type { AppNotice } from '../notices/contracts';
import { useMyWork } from './useMyWork';
import { useTodayAgenda } from './useTodayAgenda';
import { zoomReference } from '../githubReference';
import { workspaceAgentTaskRoute } from '../workspaces/model';

type Props = {
  onSelectRepo: (owner: string, repo: string, prNumber?: number) => void;
  /** The Assistant can be messaged from Home. */
  assistantChat?: boolean;
  /** What waits on the user, for the Up front window's Decide; null until the first read. */
  notices?: AppNotice[] | null;
};

function HomePage({
  onSelectRepo,
  assistantChat = false,
  notices = null,
}: Props) {
  const { profile, workspaceError, candidates, work, jira, prs, attentionError, issueAttentionError } = useMyWork();
  const viewer = useMemo(() => profile === null ? null : { login: profile.login, avatarUrl: profile.avatarUrl }, [profile]);
  const today = useTodayAgenda();
  const { recap, rate } = useRecap(today.agenda);
  const { growth, see } = useGrowth();
  const moment = useMedalMoment(growth, see, showGrowth);
  // UpFront draws its tabs into the top row, which stays put while the page scrolls.
  const [tabsSlot, setTabsSlot] = useState<HTMLDivElement | null>(null);
  // What stays at the top of a card stops right under that row, which wraps to two lines in a narrow window.
  useEffect(() => {
    const top = tabsSlot?.parentElement;
    const column = top?.parentElement;
    if (top == null || column == null) return;
    const sized = new ResizeObserver(() => column.style.setProperty('--home-top', `${top.offsetHeight}px`));
    sized.observe(top);
    return () => sized.disconnect();
  }, [tabsSlot]);

  const openUpdate = (item: AttentionItem) => {
    if (item.task) { window.location.hash = workspaceAgentTaskRoute(item.task.dto.workspaceId, item.task.dto.id); return; }
    if (item.jira) { zoomReference({ kind: 'jira', ...jiraIssueLocation(item.jira) }); return; }
    if (item.type === 'issue' && item.workspaceId !== null) {
      zoomReference({ kind: 'issue', repo: item.repo, number: item.number, workspaceId: item.workspaceId });
      return;
    }
    if (item.type === 'pr' && pullRoute(item) !== undefined) {
      zoomReference({ kind: 'pull', repo: item.repo, number: item.number, ...pullReferenceRoute(item) });
      return;
    }
    const slash = item.repo.indexOf('/');
    onSelectRepo(item.repo.slice(0, slash), item.repo.slice(slash + 1), item.number);
  };
  return (
    <div className="home-page">
      <main className="home-main is-window">
      <div className="home-top">
        <div className="home-top__tabs" ref={setTabsSlot} />
      </div>
      {jira.error && <div className="ws-error" role="alert">{jira.error}</div>}
      <AskProvider enabled={assistantChat} viewer={viewer}>
      <div className="mw-home">
        {moment.node}
        <UpFront notices={notices} today={today} recap={recap} rate={rate} work={work} attention={candidates} prs={prs} tabsHost={tabsSlot}
          onOpenUpdate={openUpdate} />
        <HomeComposer />
      </div>
      </AskProvider>

      {attentionError && <div className="ws-error" role="alert">Unable to load PR attention: {attentionError}</div>}
      {issueAttentionError && <div className="ws-error" role="alert">{issueAttentionError}</div>}

      {workspaceError && <div className="ws-error" role="alert">{workspaceError}</div>}
      </main>
    </div>
  );
}

export default HomePage;
