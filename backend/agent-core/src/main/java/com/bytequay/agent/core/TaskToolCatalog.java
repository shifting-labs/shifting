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
package com.bytequay.agent.core;

import com.bytequay.agent.Tool;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.BridgeResolver;
import com.bytequay.agent.spi.GoogleWorkspaceBridge;
import com.bytequay.agent.spi.IssueContextBridge;
import com.bytequay.agent.spi.PullRequestContextBridge;
import com.bytequay.agent.spi.ReviewBridge;
import com.bytequay.agent.spi.ToolSchemas;
import com.bytequay.agent.spi.WorkItemBridge;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import lombok.Builder;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * ByteQuay's own tools and instructions for a task's provider session, from what the task's bridges find.
 *
 * <p>Each tool resolves its bridge again on every call, so a task whose source context changed or went away
 * answers for its current state rather than the state when its session started.
 */
public final class TaskToolCatalog
{
    public static final TaskToolCatalog NONE = builder().build();

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String NO_ARGUMENTS = json(ToolSchemas.object(ImmutableMap.of()));
    private static final String ISSUE_CONTEXT_DESCRIPTION = "Read this task's local source context: its accepted issue or ticket snapshot with cached observations, "
            + "and the Epic, its work list and this task's work item when the task is Epic work; missing or stale context is marked. Read-only; no remote fetch";
    private static final String PULL_REQUEST_CONTEXT_DESCRIPTION =
            "Read the assigned PR snapshot, cached description or discussion in pages. Read-only; no remote fetch. Use CI tools for checks and logs";
    private static final String PULL_REQUEST_CONTEXT_SCHEMA = json(ToolSchemas.object(ImmutableMap.of(
            "section", ImmutableMap.of("type", "string", "enum", ImmutableList.of("snapshot", "description", "discussion")),
            "offset", ImmutableMap.of("type", "integer", "minimum", 0, "maximum", Integer.MAX_VALUE)), "section"));
    private static final String GOOGLE_WORKSPACE_DESCRIPTION = "Read the user's saved Gmail and Calendar snapshots. LIST then READ; no live sync or remote writes";
    private static final String GOOGLE_WORKSPACE_SCHEMA = json(ToolSchemas.object(ImmutableMap.of(
            "action", ImmutableMap.of("type", "string", "enum", ImmutableList.of("LIST", "READ")),
            "source", ImmutableMap.of("type", "string", "enum", ImmutableList.of("MAIL", "CALENDAR")),
            "id", ImmutableMap.of("type", "string"), "query", ImmutableMap.of("type", "string")), "action", "source"));
    private static final String WORK_ITEMS_DESCRIPTION =
            "LIST/READ workspace work; CREATE local items; MARK_EPIC/ASSIGN_EPIC; LINK_CONTEXT/UNLINK_CONTEXT by id and targetId. Never publishes";
    private static final String WORK_ITEMS_SCHEMA = json(ToolSchemas.object(ImmutableMap.of(
            "action", ImmutableMap.of("type", "string", "enum",
                    ImmutableList.of("LIST", "READ", "CREATE", "MARK_EPIC", "ASSIGN_EPIC", "LINK_CONTEXT", "UNLINK_CONTEXT")),
            "id", ImmutableMap.of("type", "string"), "query", ImmutableMap.of("type", "string"),
            "offset", ImmutableMap.of("type", "integer", "minimum", 0), "operationKey", ImmutableMap.of("type", "string"),
            "title", ImmutableMap.of("type", "string", "maxLength", 500),
            "description", ImmutableMap.of("type", "string", "maxLength", 65536), "epicId", ImmutableMap.of("type", "string"),
            "targetId", ImmutableMap.of("type", "string", "maxLength", 200)), "action"));

    private final BridgeResolver<ReviewBridge> reviews;
    private final BridgeResolver<IssueContextBridge> issueContexts;
    private final BridgeResolver<PullRequestContextBridge> pullRequestContexts;
    private final BridgeResolver<WorkItemBridge> workItems;
    private final BridgeResolver<GoogleWorkspaceBridge> googleWorkspace;

    public static TaskToolCatalogBuilder builder()
    {
        return new TaskToolCatalogBuilder();
    }

    /** Every bridge a test or a partial setup leaves out finds nothing. */
    public static class TaskToolCatalogBuilder
    {
        private BridgeResolver<ReviewBridge> reviews = BridgeResolver.none();
        private BridgeResolver<IssueContextBridge> issueContexts = BridgeResolver.none();
        private BridgeResolver<PullRequestContextBridge> pullRequestContexts = BridgeResolver.none();
        private BridgeResolver<WorkItemBridge> workItems = BridgeResolver.none();
        private BridgeResolver<GoogleWorkspaceBridge> googleWorkspace = BridgeResolver.none();

        private TaskToolCatalogBuilder() {}
    }

    @Builder(builderMethodName = "")
    private TaskToolCatalog(BridgeResolver<ReviewBridge> reviews, BridgeResolver<IssueContextBridge> issueContexts,
            BridgeResolver<PullRequestContextBridge> pullRequestContexts, BridgeResolver<WorkItemBridge> workItems, BridgeResolver<GoogleWorkspaceBridge> googleWorkspace)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.issueContexts = requireNonNull(issueContexts, "issueContexts is null");
        this.pullRequestContexts = requireNonNull(pullRequestContexts, "pullRequestContexts is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.googleWorkspace = requireNonNull(googleWorkspace, "googleWorkspace is null");
    }

    /** Whether ByteQuay runs this task as a review. */
    public boolean review(String taskId)
    {
        return reviews.resolve(taskId).isPresent();
    }

    /** Whether this task is bound to an issue or ticket, so ByteQuay protects its publication. */
    public boolean issueBound(String taskId)
    {
        return issueContexts.resolve(taskId).isPresent();
    }

    /** The tools and instructions a session of this task gets; a restricted session gets none. */
    public SessionTools forSession(String taskId, AgentPermissionScope scope)
    {
        if (scope.access().restricted()) {
            return SessionTools.NONE;
        }
        Optional<IssueContextBridge> issueContext = issueContexts.resolve(taskId);
        ImmutableList.Builder<Tool> tools = ImmutableList.builder();
        ImmutableList.Builder<String> instructions = ImmutableList.builder();
        issueContext.ifPresent(bridge -> {
            tools.add(issueContextTool(taskId));
            instructions.add(bridge.instruction());
        });
        pullRequestContexts.resolve(taskId).ifPresent(ignored -> {
            tools.add(pullRequestContextTool(taskId));
            instructions.add(PullRequestContextBridge.INSTRUCTION);
        });
        // A review reads the code under review, not the user's mail and calendar.
        Optional<GoogleWorkspaceBridge> google = scope.review() ? Optional.empty() : googleWorkspace.resolve(taskId);
        Optional<WorkItemBridge> work = workItems.resolve(taskId);
        google.ifPresent(bridge -> tools.add(googleWorkspaceTool(bridge)));
        work.ifPresent(bridge -> {
            tools.add(workItemsTool(bridge));
            instructions.add(WorkItemBridge.INSTRUCTION);
        });
        google.ifPresent(ignored -> instructions.add(GoogleWorkspaceBridge.INSTRUCTION));
        return new SessionTools(tools.build(), String.join("\n\n", instructions.build()));
    }

    // The root agent and the task's native subagents read the same task-bound context.
    private Tool issueContextTool(String taskId)
    {
        return Tool.withSchema(IssueContextBridge.TOOL_NAME, ISSUE_CONTEXT_DESCRIPTION, NO_ARGUMENTS, arguments -> {
            checkArgument(noArguments(arguments), "read_issue_context accepts no arguments");
            try {
                return issueContexts.resolve(taskId)
                        .orElseThrow(() -> new IllegalStateException("Issue context is no longer available for this task"))
                        .read().get();
            }
            catch (RuntimeException failure) {
                throw new IllegalStateException("Unable to read local issue context: " + failure.getMessage(), failure);
            }
        }).forSubagents();
    }

    private Tool pullRequestContextTool(String taskId)
    {
        return Tool.withSchema(PullRequestContextBridge.TOOL_NAME, PULL_REQUEST_CONTEXT_DESCRIPTION, PULL_REQUEST_CONTEXT_SCHEMA, arguments -> {
            PullRequestContextBridge.Query query = pullRequestQuery(arguments);
            try {
                return pullRequestContexts.resolve(taskId)
                        .orElseThrow(() -> new IllegalStateException("PR context is no longer available"))
                        .read().apply(query);
            }
            catch (RuntimeException failure) {
                throw new IllegalStateException(Optional.ofNullable(failure.getMessage()).orElse("Saved context is unavailable"), failure);
            }
        }).forSubagents();
    }

    private static Tool googleWorkspaceTool(GoogleWorkspaceBridge bridge)
    {
        return Tool.withSchema(GoogleWorkspaceBridge.TOOL_NAME, GOOGLE_WORKSPACE_DESCRIPTION, GOOGLE_WORKSPACE_SCHEMA, arguments -> {
            try {
                return bridge.call().apply(arguments);
            }
            catch (RuntimeException failure) {
                throw new IllegalStateException("Google data could not be read. Check access in Settings or list saved items again.", failure);
            }
        }).forSubagents();
    }

    private static Tool workItemsTool(WorkItemBridge bridge)
    {
        return Tool.withSchema(WorkItemBridge.TOOL_NAME, WORK_ITEMS_DESCRIPTION, WORK_ITEMS_SCHEMA, arguments -> {
            try {
                return bridge.call().apply(arguments);
            }
            catch (RuntimeException failure) {
                throw new IllegalStateException("Work item call failed: " + Optional.ofNullable(failure.getMessage()).orElse(failure.getClass().getSimpleName()), failure);
            }
        }).forSubagents();
    }

    private static PullRequestContextBridge.Query pullRequestQuery(String arguments)
    {
        try {
            Optional<JsonNode> input = parse(arguments);
            checkArgument(input.filter(value -> value.isObject() && value.path("section").isTextual()).isPresent(), "section is required");
            JsonNode query = input.orElseThrow();
            checkArgument(query.size() == (query.has("offset") ? 2 : 1), "Unexpected arguments");
            checkArgument(!query.has("offset") || query.get("offset").isIntegralNumber() && query.get("offset").canConvertToInt(), "offset must be an integer");
            return new PullRequestContextBridge.Query(query.get("section").textValue(), query.path("offset").asInt(0));
        }
        catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("Invalid read_pull_request_context arguments", failure);
        }
    }

    private static boolean noArguments(String arguments)
    {
        return parse(arguments).filter(input -> input.isObject() && input.isEmpty()).isPresent();
    }

    private static Optional<JsonNode> parse(String arguments)
    {
        try {
            return Optional.ofNullable(MAPPER.readTree(arguments));
        }
        catch (JsonProcessingException failure) {
            return Optional.empty();
        }
    }

    private static String json(Object schema)
    {
        try {
            return MAPPER.writeValueAsString(schema);
        }
        catch (JsonProcessingException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * What a task's session gets from the catalog.
     *
     * @param tools ByteQuay's tools for the session
     * @param instructions their guidance for the session's instructions; empty when there is none
     */
    public record SessionTools(List<Tool> tools, String instructions)
    {
        public static final SessionTools NONE = new SessionTools(ImmutableList.of(), "");

        public SessionTools
        {
            tools = ImmutableList.copyOf(tools);
            requireNonNull(instructions, "instructions is null");
        }
    }
}
