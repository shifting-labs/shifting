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
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/** The JSON arguments an agent passes a native or MCP tool. Each tool words its own refusal, which the agent reads to fix its call. */
public final class ToolArguments
{
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ToolArguments() {}

    /** The arguments when they are one JSON object; empty for any other JSON value and for text that is not JSON. */
    public static Optional<ObjectNode> object(String arguments)
    {
        try {
            return MAPPER.readTree(arguments) instanceof ObjectNode object ? Optional.of(object) : Optional.empty();
        }
        catch (JsonProcessingException notJson) {
            return Optional.empty();
        }
    }
}
