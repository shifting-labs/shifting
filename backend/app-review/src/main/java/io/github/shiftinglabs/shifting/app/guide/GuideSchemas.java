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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.util.Map;

import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.object;

/** Narrow tool signatures. The server rechecks shape, bounds and cross-references before accepting any submission. */
final class GuideSchemas
{
    private static final Map<String, Object> TEXT = ImmutableMap.of("type", "string");
    private static final Map<String, Object> ID = ImmutableMap.of("type", "string", "pattern", "^[a-z][a-z0-9-]{0,47}$");
    private static final Map<String, Object> SOURCES = array(ID, 1, 5);
    private static final Map<String, Object> CHAPTER = object(ImmutableMap.of("key", ID, "title", TEXT), "key", "title");
    private static final Map<String, Object> NODE = object(ImmutableMap.of(
            "id", ID, "role", oneOf("input", "step", "decision", "output", "check"), "label", TEXT), "id", "role", "label");
    private static final Map<String, Object> EDGE = object(ImmutableMap.of("id", ID, "from", ID, "to", ID, "label", TEXT), "id", "from", "to");
    private static final Map<String, Object> VALUE = object(ImmutableMap.of("node", ID, "text", TEXT), "node", "text");
    private static final Map<String, Object> CHOICE = object(ImmutableMap.of("id", ID, "label", TEXT, "feedback", TEXT), "id", "label", "feedback");
    private static final Map<String, Object> PREDICT = object(ImmutableMap.of(
            "question", TEXT, "choices", array(CHOICE, 2, 4), "expected", ID), "question", "choices", "expected");
    private static final Map<String, Object> CUE = object(ImmutableMap.of(
            "id", ID,
            "title", ImmutableMap.of("type", "string", "maxLength", 60),
            "caption", ImmutableMap.of("type", "string", "maxLength", 280),
            "basis", oneOf("author", "code", "test-source", "example", "counterfactual", "opinion"),
            "sources", SOURCES,
            "values", array(VALUE, 0, 9),
            "edges", array(EDGE, 0, 12),
            "focus", array(ID, 1, 5),
            "travel", array(ID, 0, 6),
            "predict", PREDICT),
            "id", "title", "caption", "basis", "sources", "values", "edges", "focus", "travel");
    private static final Map<String, Object> SCENE = object(ImmutableMap.of(
            "key", ID, "title", TEXT, "layout", oneOf("comparison", "flow", "sequence"), "nodes", array(NODE, 1, 9), "cues", array(CUE, 1, 8)),
            "key", "title", "layout", "nodes", "cues");

    private GuideSchemas() {}

    static Map<String, Object> read()
    {
        return object(ImmutableMap.of("sources", SOURCES), "sources");
    }

    static Map<String, Object> submit(String action)
    {
        return switch (action) {
            case "open" -> object(ImmutableMap.of("question", TEXT, "chapters", array(CHAPTER, 1, 8), "scene", SCENE), "question", "chapters", "scene");
            case "teach" -> SCENE;
            case "ask" -> object(ImmutableMap.of(
                    "answer", TEXT, "action", oneOf("answer", "replay", "detour"), "sources", SOURCES, "focus", array(ID, 0, 5), "scene", SCENE, "takeaway", TEXT),
                    "answer", "action", "sources", "focus", "takeaway");
            default -> throw new IllegalArgumentException("Unknown guide action");
        };
    }

    private static Map<String, Object> array(Map<String, Object> items, int minimum, int maximum)
    {
        return ImmutableMap.of("type", "array", "items", items, "minItems", minimum, "maxItems", maximum);
    }

    private static Map<String, Object> oneOf(String... choices)
    {
        return ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(choices));
    }
}
