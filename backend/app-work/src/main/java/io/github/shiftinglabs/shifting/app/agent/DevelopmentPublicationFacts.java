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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Empty remote HEAD proves absence; failed or incomplete reads throw instead. */
public record DevelopmentPublicationFacts(Optional<String> remoteHeadSha, List<PullRequestIdentity> matchingPullRequests)
{
    public DevelopmentPublicationFacts
    {
        requireNonNull(remoteHeadSha, "remoteHeadSha is null");
        matchingPullRequests = ImmutableList.copyOf(matchingPullRequests);
    }
}
