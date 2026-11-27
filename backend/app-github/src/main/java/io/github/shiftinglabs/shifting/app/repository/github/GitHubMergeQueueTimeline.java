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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.core.domain.PrMergeQueueRemoval;
import io.github.shiftinglabs.shifting.core.domain.PrMergeQueueRemoval.FailedCheck;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.nonBlank;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.presentNodes;
import static java.util.Objects.requireNonNull;

/** Optional enrichment: REST timeline events remain usable when GraphQL details are unavailable. */
final class GitHubMergeQueueTimeline
{
    private static final String QUERY = """
            query($ids:[ID!]!,$after:String) {
              nodes(ids:$ids) { ... on RemovedFromMergeQueueEvent {
                id reason beforeCommit { url statusCheckRollup { contexts(first:100,after:$after) {
                  nodes {
                    ... on CheckRun { name conclusion detailsUrl }
                    ... on StatusContext { context state targetUrl }
                  }
                  pageInfo { hasNextPage endCursor }
                } } }
              } }
            }
            """;
    private static final Set<String> FAILED_CONCLUSIONS = ImmutableSet.of("FAILURE", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED", "STARTUP_FAILURE", "STALE");
    private final RestClient client;

    GitHubMergeQueueTimeline(RestClient client)
    {
        this.client = requireNonNull(client, "client is null");
    }

    Map<String, PrMergeQueueRemoval> read(String pat, List<String> ids)
    {
        Map<String, PrMergeQueueRemoval> result = new LinkedHashMap<>();
        for (List<String> batch : Lists.partition(ids, 50)) {
            for (RemovalEvent event : fetch(pat, batch, Optional.empty())) {
                nonBlank(event.id()).filter(batch::contains).ifPresent(id -> result.put(id, removal(pat, id, event)));
            }
        }
        return ImmutableMap.copyOf(result);
    }

    private PrMergeQueueRemoval removal(String pat, String id, RemovalEvent event)
    {
        Optional<String> commitUrl = event.commitUrl();
        List<FailedCheck> checks = new ArrayList<>();
        Optional<RemovalEvent> page = Optional.of(event);
        Optional<String> cursor = Optional.empty();
        for (int index = 0; index < 10; index++) {
            // A missing later page must not erase the reason or links already retrieved.
            if (!commitUrl.equals(page.flatMap(RemovalEvent::commitUrl))) {
                break;
            }
            Optional<CheckContexts> contexts = page.flatMap(RemovalEvent::beforeCommit).flatMap(RemovedCommit::statusCheckRollup).flatMap(Rollup::contexts);
            contexts.map(CheckContexts::nodes).orElse(ImmutableList.of()).forEach(check -> check.failure().ifPresent(checks::add));
            Optional<PageInfo> pageInfo = contexts.flatMap(CheckContexts::pageInfo);
            Optional<String> next = nonBlank(pageInfo.flatMap(PageInfo::endCursor));
            if (!pageInfo.map(PageInfo::hasNextPage).orElse(false) || next.isEmpty() || next.equals(cursor)) {
                break;
            }
            cursor = next;
            page = fetch(pat, ImmutableList.of(id), cursor).stream().findFirst();
        }
        return new PrMergeQueueRemoval(nonBlank(event.reason()), commitUrl, checks.stream().distinct().toList());
    }

    private List<RemovalEvent> fetch(String pat, List<String> ids, Optional<String> cursor)
    {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("ids", ids);
        cursor.ifPresent(value -> variables.put("after", value));
        try {
            return graphqlData(graphql(client, pat, QUERY, variables), RemovalNodes.class).data().map(RemovalNodes::nodes).orElse(ImmutableList.of());
        }
        catch (RestClientException ignored) {
            return ImmutableList.of();
        }
    }

    private record RemovalNodes(List<RemovalEvent> nodes)
    {
        private RemovalNodes
        {
            nodes = presentNodes(nodes);
        }
    }

    /** A node of another type matches none of the query's fields, so it reads as an event without an id. */
    private record RemovalEvent(Optional<String> id, Optional<String> reason, Optional<RemovedCommit> beforeCommit)
    {
        Optional<String> commitUrl()
        {
            return nonBlank(beforeCommit.flatMap(RemovedCommit::url));
        }
    }

    private record RemovedCommit(Optional<String> url, Optional<Rollup> statusCheckRollup) {}

    private record Rollup(Optional<CheckContexts> contexts) {}

    private record CheckContexts(List<CheckContext> nodes, Optional<PageInfo> pageInfo)
    {
        private CheckContexts
        {
            nodes = presentNodes(nodes);
        }
    }

    /** A check run, which always has a name, or a commit status. */
    private record CheckContext(Optional<String> name, Optional<String> conclusion, Optional<String> detailsUrl, Optional<String> context, Optional<String> state,
            Optional<String> targetUrl)
    {
        Optional<FailedCheck> failure()
        {
            boolean checkRun = name.isPresent();
            String result = (checkRun ? conclusion : state).orElse("");
            if (checkRun ? !FAILED_CONCLUSIONS.contains(result) : !result.equals("FAILURE") && !result.equals("ERROR")) {
                return Optional.empty();
            }
            return nonBlank(checkRun ? name : context).map(label -> new FailedCheck(label, nonBlank(checkRun ? detailsUrl : targetUrl)));
        }
    }

    private record PageInfo(boolean hasNextPage, Optional<String> endCursor) {}
}
