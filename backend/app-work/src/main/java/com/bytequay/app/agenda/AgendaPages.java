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
package com.bytequay.app.agenda;

import com.bytequay.app.agenda.AgendaRefs.Kind;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/**
 * Pages of one snapshot of the user's day, as the Assistant's context tool reads them, and the refs they have handed out, so an answer
 * can keep only a ref some page returned and the agent cannot invent a link.
 */
public final class AgendaPages
{
    public static final List<String> KINDS = ImmutableList.of("overview", "changes", "mine", "tasks", "asks", "epics", "history");
    private static final Set<Kind> REF_KINDS = ImmutableSet.of(Kind.PR, Kind.ISSUE, Kind.JIRA, Kind.TASK, Kind.REVIEW, Kind.WORK, Kind.EPIC);
    public static final int PAGE = 20;
    private static final int MAXIMUM_ARGUMENTS = 4096;

    private final AgendaSnapshot snapshot;
    private final ObjectMapper mapper;
    private final Map<String, String> served = new LinkedHashMap<>();

    public AgendaPages(AgendaSnapshot snapshot, ObjectMapper mapper)
    {
        this.snapshot = requireNonNull(snapshot, "snapshot is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    /** Each ref handed out so far, with the kind of page that handed it out first. */
    public synchronized Map<String, String> served()
    {
        return ImmutableMap.copyOf(served);
    }

    public synchronized String call(String arguments)
    {
        try {
            if (arguments.length() > MAXIMUM_ARGUMENTS) {
                throw new IllegalArgumentException("arguments are too long");
            }
            JsonNode request = mapper.readTree(arguments.isBlank() ? "{}" : arguments);
            if (request == null || !request.isObject()) {
                throw new IllegalArgumentException("Expected an object with kind and page");
            }
            for (Iterator<String> fields = request.fieldNames(); fields.hasNext(); ) {
                String field = fields.next();
                if (!field.equals("kind") && !field.equals("page")) {
                    throw new IllegalArgumentException("Unknown field: " + field);
                }
            }
            String kind = request.path("kind").asText("");
            if (!KINDS.contains(kind)) {
                throw new IllegalArgumentException("kind must be one of " + String.join(", ", KINDS));
            }
            JsonNode pageNode = request.path("page");
            if (!pageNode.isMissingNode() && !pageNode.isNull() && (!pageNode.canConvertToInt() || pageNode.asInt() < 0)) {
                throw new IllegalArgumentException("page must be a non-negative integer");
            }
            ObjectNode body = page(kind, pageNode.asInt(0));
            remember(body, kind);
            return mapper.writeValueAsString(body);
        }
        catch (JsonProcessingException | IllegalArgumentException invalid) {
            String message = invalid instanceof JsonProcessingException ? "arguments are not JSON" : invalid.getMessage();
            return "{\"error\":{\"message\":" + quote(message) + "}}";
        }
    }

    private ObjectNode page(String kind, int page)
    {
        return switch (kind) {
            case "overview" -> withNext(mapper.valueToTree(snapshot.overview()), Optional.empty());
            case "history" -> history();
            case "changes" -> list(kind, snapshot.changes(), page);
            case "mine" -> list(kind, snapshot.mine(), page);
            case "tasks" -> list(kind, snapshot.tasks(), page);
            case "asks" -> list(kind, snapshot.asks(), page);
            case "epics" -> list(kind, snapshot.epics(), page);
            default -> throw new IllegalArgumentException("Unknown kind " + kind);
        };
    }

    private ObjectNode history()
    {
        ObjectNode body = mapper.createObjectNode();
        body.set("days", mapper.valueToTree(snapshot.history()));
        return withNext(body, Optional.empty());
    }

    private ObjectNode list(String kind, List<?> entries, int page)
    {
        int from = Math.min(entries.size(), page * PAGE);
        int to = Math.min(entries.size(), from + PAGE);
        ObjectNode body = mapper.createObjectNode();
        body.put("kind", kind);
        body.put("page", page);
        body.set("entries", mapper.valueToTree(entries.subList(from, to)));
        return withNext(body, to < entries.size() ? Optional.of(page + 1) : Optional.empty());
    }

    private static ObjectNode withNext(ObjectNode body, Optional<Integer> next)
    {
        if (next.isPresent()) {
            body.put("nextPage", next.orElseThrow());
        }
        else {
            body.putNull("nextPage");
        }
        return body;
    }

    /** Records every ref a page names, nested ones too, under the first kind that named it. */
    private void remember(JsonNode node, String kind)
    {
        if (node.isTextual()) {
            String text = node.asText();
            if (REF_KINDS.contains(AgendaRefs.kind(text)) && snapshot.refs().containsKey(text)) {
                served.putIfAbsent(text, kind);
            }
            return;
        }
        node.elements().forEachRemaining(child -> remember(child, kind));
    }

    private String quote(String message)
    {
        try {
            return mapper.writeValueAsString(message);
        }
        catch (JsonProcessingException impossible) {
            return "\"invalid request\"";
        }
    }
}
