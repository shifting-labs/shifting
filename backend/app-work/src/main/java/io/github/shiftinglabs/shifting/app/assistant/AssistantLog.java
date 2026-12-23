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
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.app.assistant.AssistantLogLine.Kind;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.Objects.requireNonNull;

/** What one reply does as it happens: its calls to Shifting's tools and what the agent writes. It goes with the reply's run and is never stored. */
final class AssistantLog
{
    private static final int LINES = 20;
    private static final int CALL = 300;
    private static final int WORDS = 2000;

    private final ObjectMapper mapper;
    private final Map<String, AssistantLogLine> lines = new LinkedHashMap<>();
    private int added;

    AssistantLog(ObjectMapper mapper)
    {
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    synchronized List<AssistantLogLine> lines()
    {
        return ImmutableList.copyOf(lines.values());
    }

    /** The tool with each call logged here, since a provider's own event of a call leaves out its arguments. */
    Tool logged(Tool tool)
    {
        Tool logged = Tool.withSchema(tool.name(), tool.description(), tool.inputSchema(), arguments -> {
            String call = clip(tool.name() + arguments(arguments), CALL);
            String id = add(new AssistantLogLine(Kind.CALLING, call));
            Kind ended = Kind.FAILED;
            try {
                String result = tool.call(arguments);
                // Shifting's tools answer a call they refuse with an error the model can repair from.
                ended = result.startsWith("{\"error\":") ? Kind.FAILED : Kind.CALLED;
                return result;
            }
            finally {
                put(id, new AssistantLogLine(ended, call));
            }
        });
        return tool.subagents() ? logged.forSubagents() : logged;
    }

    void accept(AgentEvent event)
    {
        if (!event.source().isRoot()) {
            return;
        }
        switch (event) {
            case AgentEvent.MessageDelta delta -> write(delta.id(), delta.kind(), delta.delta(), true);
            case AgentEvent.Message message -> write(message.id(), message.kind(), message.text(), false);
            case AgentEvent.Notice notice -> add(new AssistantLogLine(Kind.NOTICE, clip(notice.text(), CALL)));
            default -> {}
        }
    }

    private synchronized void write(String id, AgentEvent.MessageKind kind, String text, boolean append)
    {
        String key = "message:" + id;
        String words = append && lines.containsKey(key) ? lines.get(key).text() + text : text;
        put(key, new AssistantLogLine(kind == AgentEvent.MessageKind.REASONING_SUMMARY ? Kind.THINKING : Kind.WRITING, end(words)));
    }

    private synchronized String add(AssistantLogLine line)
    {
        String id = "line:" + added++;
        put(id, line);
        return id;
    }

    private synchronized void put(String id, AssistantLogLine line)
    {
        lines.put(id, line);
        if (lines.size() > LINES) {
            lines.remove(lines.keySet().iterator().next());
        }
    }

    /** The arguments as {@code name=value}, since JSON's quotes and braces fill a narrow log. */
    private String arguments(String json)
    {
        try {
            JsonNode arguments = mapper.readTree(json);
            return arguments.properties().stream()
                    .map(field -> " " + field.getKey() + "=" + (field.getValue().isTextual() ? field.getValue().textValue() : field.getValue().toString()))
                    .collect(Collectors.joining());
        }
        catch (JsonProcessingException invalid) {
            return " " + json;
        }
    }

    /** The last of a long text; it never starts on half a character, which JSON can't carry. */
    private static String end(String text)
    {
        if (text.length() <= WORDS) {
            return text;
        }
        int start = text.length() - WORDS;
        return text.substring(Character.isLowSurrogate(text.charAt(start)) ? start + 1 : start);
    }
}
