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
package com.bytequay.core.domain;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;

import java.util.Map;
import java.util.Optional;

import static com.bytequay.core.domain.Checks.checkText;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Durable admission, original authorization and outcome; display cleanup never discards unresolved execution. */
public record CompanionRequest(String id, String grantId, String phoneId, String macId, String accountScope, String wireHash, String request,
        long requestExpiresAt, long acceptedAt, long updatedAt, long revision, State state, String message, Optional<Result> result, Map<String, String> actions,
        long cloudRevision, long cloudLeaseExpiresAt, long cloudPublishedAt)
{
    public enum State
    {
        ACCEPTED, EXECUTING, COMPLETED, REJECTED, UNCERTAIN
    }

    public record Result(String kind, String id, Optional<String> workspaceId, Optional<String> outcome)
    {
        public Result(String kind, String id, Optional<String> workspaceId)
        {
            this(kind, id, workspaceId, Optional.empty());
        }

        public Result
        {
            checkText(kind, "kind", 64);
            checkText(id, "id", 256);
            requireNonNull(workspaceId, "workspaceId is null");
            requireNonNull(outcome, "outcome is null");
            checkArgument(outcome.isEmpty() || kind.equals("pullRequest") && workspaceId.isPresent()
                    && ImmutableSet.of("merged", "mergeQueued", "autoMergeEnabled", "closed", "approved").contains(outcome.orElseThrow()), "Invalid pull request outcome");
        }
    }

    public CompanionRequest
    {
        checkText(id, "id", 36);
        checkText(grantId, "grantId", 36);
        checkText(phoneId, "phoneId", 36);
        checkText(macId, "macId", 36);
        checkText(accountScope, "accountScope", 64);
        checkText(wireHash, "wireHash", 64);
        checkText(request, "request", 90_000);
        checkArgument(acceptedAt >= 0 && updatedAt >= acceptedAt && revision > 0, "Invalid request lifecycle");
        requireNonNull(state, "state is null");
        checkText(message, "message", 2048);
        requireNonNull(result, "result is null");
        checkArgument(result.flatMap(Result::outcome).isEmpty() || state == State.COMPLETED, "Only a completed request has a confirmed PR outcome");
        actions = ImmutableMap.copyOf(actions);
        checkArgument(cloudRevision >= 0 && cloudRevision <= revision && cloudLeaseExpiresAt >= 0 && cloudPublishedAt >= 0, "Invalid cloud receipt acknowledgement");
    }

    public boolean protectedOutcome()
    {
        return state == State.ACCEPTED || state == State.EXECUTING || state == State.UNCERTAIN || actions.containsValue("uncertain") || actions.containsValue("executing");
    }

    public CompanionRequest outcome(State next, String text, Optional<Result> value, long now)
    {
        return new CompanionRequest(id, grantId, phoneId, macId, accountScope, wireHash, request, requestExpiresAt, acceptedAt, Math.max(now, updatedAt),
                Math.addExact(revision, 1), next, text, value, actions, cloudRevision, cloudLeaseExpiresAt, cloudPublishedAt);
    }

    public CompanionRequest published(long expiresAt, long now)
    {
        return new CompanionRequest(id, grantId, phoneId, macId, accountScope, wireHash, request, requestExpiresAt, acceptedAt, updatedAt,
                revision, state, message, result, actions, revision, Math.max(cloudLeaseExpiresAt, expiresAt), now);
    }

    public CompanionRequest actions(Map<String, String> next, long now)
    {
        return new CompanionRequest(id, grantId, phoneId, macId, accountScope, wireHash, request, requestExpiresAt, acceptedAt, Math.max(now, updatedAt),
                Math.addExact(revision, 1), state, message, result, next, cloudRevision, cloudLeaseExpiresAt, cloudPublishedAt);
    }
}
