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
import MergeButton from '../pulls/MergeBox';
import { remotePullRequest } from '../pulls/model';
import PullDetails, { PullColumns, usePullDetails, type PullWork } from '../pulls/PullDetails';
import PullOverview from '../pulls/PullOverview';
import PullRequestHeader from '../pulls/PullRequestHeader';
import { usePullRequestWorkspace } from '../pulls/PullRequestWorkspace';
import { usePullRequestDetail } from '../pulls/usePullRequestDetail';
import { DetailsButton, useScrolled } from '../WorkHeader';

/** Another pull request, whole, in a tab beside the task: its header, its conversation and, when asked for, its details. */
export default function RelatedPrView({ repo, number, work }: {
  repo: string;
  number: number;
  work: PullWork;
}): React.JSX.Element {
  const workspaceId = usePullRequestWorkspace();
  const { detail, error, loading, refresh, update, replace } = usePullRequestDetail({ repo, number });
  const details = usePullDetails('overview', `${repo}#${number}`);
  const { scrolled, onScrollCapture } = useScrolled('overview');
  if (detail === null) return error === null ? <div className="agt-panel__empty" role="status">Loading #{number}…</div>
    : <div className="agt-panel__empty" role="alert">{error}
      <Button variant="outline" size="sm" type="button" className="agt-action" disabled={loading} onClick={() => { void refresh(); }}>Retry</Button></div>;
  const pr = remotePullRequest(detail);
  return <div className="rel-view" onScrollCapture={onScrollCapture}>
    <PullRequestHeader pr={pr} detail={detail} workspaceId={workspaceId} beside compact={scrolled} details={details} actions={<DetailsButton shown={details.shown} onToggle={details.onToggle} />} refreshing={loading} onRefresh={refresh} onDetailUpdate={update}
      act={<MergeButton pr={pr} detail={detail} onRefresh={refresh} onDetailUpdate={update} />} />
    <PullColumns details={details} aside={<PullDetails pr={pr} detail={detail} work={work} over={details.over} contributorsWorkspaceId={workspaceId} workspaceId={workspaceId}
      onRefresh={refresh} onDetailUpdate={update} />}>
      <div className="pull-detail__body"><PullOverview pr={pr} detail={detail} contributorsWorkspaceId={workspaceId} onRefresh={refresh}
        onDetailUpdate={update} onDetailChange={replace} /></div>
    </PullColumns>
  </div>;
}
