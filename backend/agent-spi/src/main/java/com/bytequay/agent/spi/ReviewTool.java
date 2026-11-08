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
package com.bytequay.agent.spi;

import com.bytequay.agent.Tool;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.bytequay.core.domain.Checks.checkText;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Makes ByteQuay's own session tools, and checks which of them a one-shot session may carry.
 *
 * <p>A tool's handler receives the arguments as one JSON object text and returns tool text. It
 * never throws for an invalid call: field-specific validation errors are tool text the model can
 * repair from, so a provider adapter never sees a review failure.
 */
public final class ReviewTool
{
    public static final String NAME_PREFIX = "review_";
    private static final ObjectMapper SCHEMAS = new ObjectMapper();
    /** The reads a read-only one-shot session may carry: a review pass's captured context, or the user's day for an agenda. */
    private static final Set<String> SESSION_CONTEXT_TOOLS = ImmutableSet.of("review_get_context", "agenda_context");
    /** The writes a read-only session may carry, kept from its children: the artifact writer's offer of a page, and the page. */
    private static final Set<String> SESSION_SAVE_TOOLS = ImmutableSet.of("artifact_offer", "artifact_save");
    /** The tools a tools-only session may carry: the assistant's read, its action, what it shows the user, and the rules it offers. */
    private static final Set<String> ASSISTANT_TOOLS = ImmutableSet.of("assistant_context", "assistant_act", "assistant_show", "assistant_rules");
    private static final Set<String> CONTEXT_TOOLS = ImmutableSet.of(
            "repository_context_read",
            "repository_context_spec_search",
            "repository_context_spec_candidates",
            "repository_context_spec_result",
            "repository_context_harvest_threads",
            "repository_context_harvest_save",
            "artifact_offer",
            "artifact_save",
            "agenda_context",
            "assistant_context",
            "assistant_act",
            "assistant_show",
            "assistant_rules");

    private ReviewTool() {}

    /**
     * A tool only the root agent may call, which is every tool that saves or changes review state. A tool that only reads may add
     * {@link Tool#forSubagents()}, so an exploration child the root agent starts can call it too.
     */
    public static Tool of(String name, String description, Map<String, Object> inputSchema, Function<String, String> call)
    {
        checkText(name, "name");
        checkText(description, "description");
        requireNonNull(inputSchema, "inputSchema is null");
        requireNonNull(call, "call is null");
        checkArgument(name.startsWith(NAME_PREFIX) || CONTEXT_TOOLS.contains(name), "Unknown review capability tool name: %s", name);
        try {
            return Tool.withSchema(name, description, SCHEMAS.writeValueAsString(inputSchema), call::apply);
        }
        catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Tool schema is not JSON: " + name, failure);
        }
    }

    /**
     * Checks the tools a session carries. A task's own session gets whatever ByteQuay's task catalog offers. A one-shot read-only
     * session may start exploration children, so it carries context reads a child may also call, and the artifact writer's offer and
     * save, which only its root agent may call; a tools-only session has no children; a text-only session has no tools.
     */
    public static void checkSessionTools(SessionAccess access, List<Tool> tools)
    {
        if (access == SessionAccess.FULL || access == SessionAccess.REVIEW_READ_ONLY) {
            return;
        }
        checkArgument(tools.isEmpty() || access != SessionAccess.TEXT_ONLY, "A text-only session has no tools");
        for (Tool tool : tools) {
            if (access == SessionAccess.TOOLS_ONLY) {
                checkArgument(ASSISTANT_TOOLS.contains(tool.name()), "Only assistant tools are allowed in a tools-only session");
            }
            else {
                checkArgument(SESSION_CONTEXT_TOOLS.contains(tool.name()) && tool.subagents()
                        || SESSION_SAVE_TOOLS.contains(tool.name()) && !tool.subagents(), "Only context reads and root-only artifact writes are allowed");
            }
        }
    }
}
