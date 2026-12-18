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
package io.github.shiftinglabs.shifting.agent.spi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Tool;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Makes Shifting's own session tools.
 *
 * <p>A tool's handler receives the arguments as one JSON object text and returns tool text. It
 * never throws for an invalid call: field-specific validation errors are tool text the model can
 * repair from, so a provider adapter never sees a review failure.
 */
public final class ReviewTool
{
    public static final String NAME_PREFIX = "review_";
    private static final ObjectMapper SCHEMAS = new ObjectMapper();
    private static final Set<String> CONTEXT_TOOLS = ImmutableSet.of(
            "repository_context_read",
            "repository_context_spec_search",
            "repository_context_spec_candidates",
            "repository_context_spec_result",
            "repository_context_harvest_threads",
            "repository_context_harvest_save",
            "repository_context_guides_save",
            "repository_context_fold_rules",
            "repository_context_fold_save",
            "artifact_offer",
            "artifact_save",
            "guide_context",
            "guide_emit",
            "agenda_context",
            "assistant_context",
            "assistant_act",
            "assistant_show",
            "assistant_rules",
            "assistant_slack",
            "assistant_calendar",
            "assistant_handoff");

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
}
