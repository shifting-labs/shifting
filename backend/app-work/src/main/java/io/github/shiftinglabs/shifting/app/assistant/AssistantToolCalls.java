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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

/** What the Assistant's op-based tools share: reading a call's arguments, and the outcome line each call answers with. */
final class AssistantToolCalls
{
    private static final ObjectMapper JSON = new ObjectMapper();

    private AssistantToolCalls() {}

    /** One JSON object of at most {@code maximumLength} characters whose op is a key of {@code fields}, holding only that op's fields. */
    static JsonNode read(ObjectMapper mapper, String arguments, int maximumLength, Map<String, Set<String>> fields)
            throws JsonProcessingException
    {
        checkArgument(arguments.length() <= maximumLength, "arguments are too long");
        JsonNode body = mapper.readTree(arguments.isBlank() ? "{}" : arguments);
        checkArgument(body.isObject(), "arguments must be an object");
        String op = body.path("op").asText("");
        checkArgument(fields.containsKey(op), "op must be one of %s", String.join(", ", fields.keySet()));
        body.fieldNames().forEachRemaining(field -> checkArgument(fields.get(op).contains(field), "%s takes no %s", op, field));
        return body;
    }

    static String reply(String outcome, String message)
    {
        return reply(outcome, message, ImmutableList.of());
    }

    /** The outcome and message, and the refs the call dropped when there are any. */
    static String reply(String outcome, String message, List<String> dropped)
    {
        try {
            return JSON.writeValueAsString(dropped.isEmpty() ? ImmutableMap.of("outcome", outcome, "message", message)
                    : ImmutableMap.of("outcome", outcome, "message", message, "dropped", dropped));
        }
        catch (JsonProcessingException impossible) {
            return "{\"outcome\":\"" + outcome + "\"}";
        }
    }
}
