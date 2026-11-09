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
package com.bytequay.agent.sdk.impl;

import com.bytequay.agent.Approval;
import com.bytequay.agent.ApprovalHandler;
import com.bytequay.agent.Decision;
import com.bytequay.agent.Source;
import com.bytequay.agent.spi.AgentApprovalHandler;
import com.bytequay.agent.spi.ProviderApprovalDecision;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.Comparators;
import com.google.common.collect.ImmutableList;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** Asks a session's {@link ApprovalHandler} about each driver request, on the callback executor; no answer in time, or any failure, denies. */
final class Approvals
        implements AgentApprovalHandler
{
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ApprovalHandler handler;
    private final Duration timeout;
    private final Path workingDirectory;
    private final Executor callbacks;

    Approvals(ApprovalHandler handler, Duration timeout, Path workingDirectory, Executor callbacks)
    {
        this.handler = requireNonNull(handler, "handler is null");
        this.timeout = requireNonNull(timeout, "timeout is null");
        this.workingDirectory = requireNonNull(workingDirectory, "workingDirectory is null");
        this.callbacks = requireNonNull(callbacks, "callbacks is null");
    }

    @Override
    public CompletionStage<ProviderApprovalDecision> request(ProviderApprovalRequest request, Duration driverTimeout)
    {
        if (request.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)) {
            // The session has no question handler, so its agent was told it cannot ask.
            return CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
        }
        Approval approval = approval(request);
        // The driver's own wait bounds the session's: past it, the provider stops listening for this answer.
        Duration wait = Comparators.min(timeout, driverTimeout);
        return CompletableFuture.supplyAsync(() -> handler.decide(approval), callbacks)
                .thenCompose(stage -> stage)
                .completeOnTimeout(Decision.DENY, wait.toMillis(), TimeUnit.MILLISECONDS)
                .exceptionally(_ -> Decision.DENY)
                .thenApply(decision -> approval.choices().contains(decision) && decision != Decision.DENY
                        ? ProviderApprovalDecision.allow(Optional.empty())
                        : ProviderApprovalDecision.deny());
    }

    private Approval approval(ProviderApprovalRequest request)
    {
        Source source = TurnEvents.source(request.source());
        String reason = request.title();
        Set<Decision> choices = request.availableDecisions().stream()
                .map(decision -> switch (decision) {
                    case ALLOW_ONCE -> Decision.ALLOW_ONCE;
                    // ponytail: no driver offers a task-wide grant yet; one that does needs the session to remember what it allowed.
                    case ALLOW_FOR_TASK -> Decision.ALLOW_ONCE;
                    case DENY -> Decision.DENY;
                })
                .collect(toImmutableSet());
        return switch (request.kind()) {
            case COMMAND -> new Approval.Command(source, reason, choices, request.command().orElse(request.detail()), workingDirectory);
            case FILE_CHANGE -> new Approval.FileChange(source, reason, choices, filePath(request.detail()).map(ImmutableList::of).orElse(ImmutableList.of()));
            case TOOL -> new Approval.ToolUse(source, reason, choices, tool(request.requestedPermissions()), request.detail());
            case OTHER -> new Approval.Other(source, reason, choices, request.detail());
        };
    }

    private static String tool(List<String> requested)
    {
        return requested.isEmpty() ? "" : requested.getFirst();
    }

    /** Claude asks to edit or write with its tool's input, which names the file. */
    private static Optional<Path> filePath(String detail)
    {
        try {
            JsonNode input = JSON.readTree(detail);
            return Optional.ofNullable(input).map(node -> node.path("file_path")).filter(JsonNode::isTextual).map(JsonNode::asText).map(Path::of);
        }
        catch (JsonProcessingException failure) {
            return Optional.empty();
        }
    }
}
