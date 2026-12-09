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
package io.github.shiftinglabs.shifting.app.slack;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.support.JsonContracts;

import java.util.Map;

/**
 * Reads what Slack's MCP tools return: a JSON object whose one text field holds fixed-field lines, such as {@code User ID: U123}.
 * ponytail: the fields are Slack's own words, not a published format; a renamed field reads as absent, which the callers report.
 */
final class SlackResults
{
    private static final ObjectMapper JSON = JsonContracts.mapper();

    private SlackResults() {}

    /** The text in {@code field} of Slack's JSON result, or the result itself when it is plain text. */
    static String body(String result, String field)
    {
        String trimmed = result.strip();
        if (!trimmed.startsWith("{")) {
            return result;
        }
        try {
            JsonNode node = JSON.readTree(trimmed);
            return node.path(field).isTextual() ? node.path(field).asText() : result;
        }
        catch (JsonProcessingException _) {
            return result;
        }
    }

    /** {@code value} as JSON, for a tool call's arguments. */
    static String json(Object value)
    {
        try {
            return JSON.writeValueAsString(value);
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Each {@code Name: value} line of a block, by name; a later line with the same name is ignored. */
    static Map<String, String> fields(String block)
    {
        Map<String, String> fields = Maps.newLinkedHashMap();
        for (String line : block.split("\n")) {
            int colon = line.indexOf(": ");
            if (colon > 0 && !line.startsWith(">")) {
                fields.putIfAbsent(line.substring(0, colon).strip(), line.substring(colon + 2).strip());
            }
        }
        return ImmutableMap.copyOf(fields);
    }
}
